package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.authority
import com.buddyhug.couchside.core.hostOf
import com.buddyhug.couchside.core.percentDecode
import com.buddyhug.couchside.core.percentEncode
import com.buddyhug.couchside.core.webUrl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Objects

/**
 * An Xtream Codes login: the server's address plus a username and password.
 *
 * Neither the username nor the password shows up in [toString], so a login
 * can't leak into a log by accident. Stream and API URLs carry both, so never
 * log those either.
 */
@Serializable
class XtreamCredentials private constructor(
    /** `scheme://host[:port][/path]`, with no query and no trailing slash. */
    val server: String,
    val username: String,
    val password: String,
) {
    /** The server's host name, for showing which server a source uses. */
    val host: String get() = hostOf(server, server)

    /** The address of a live channel's stream. It carries the login: don't log it. */
    fun liveStreamUrl(streamId: Int, format: XtreamStreamFormat): String =
        "$server/live/${percentEncode(username)}/${percentEncode(password)}/$streamId.${format.extension}"

    /** VOD movie stream URL. Carries the login: never log it. */
    fun vodStreamUrl(streamId: Int, extension: String? = null): String {
        val ext = extension?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() } ?: "mp4"
        return "$server/movie/${percentEncode(username)}/${percentEncode(password)}/$streamId.$ext"
    }

    /** Series episode stream URL. Carries the login: never log it. */
    fun seriesEpisodeUrl(episodeId: String, extension: String? = null): String {
        val ext = extension?.trim()?.trimStart('.')?.takeIf { it.isNotEmpty() } ?: "mp4"
        return "$server/series/${percentEncode(username)}/${percentEncode(password)}/${percentEncode(episodeId)}.$ext"
    }

    /**
     * A past show from the server's archive: [minutes] from [stamp] ([com.buddyhug.couchside.core.guide.Catchup.stamp]).
     * Carries the login: never log it.
     */
    fun timeshiftUrl(streamId: Int, stamp: String, minutes: Int, format: XtreamStreamFormat): String =
        "$server/timeshift/${percentEncode(username)}/${percentEncode(password)}/$minutes/$stamp/$streamId.${format.extension}"

    /** The whole guide as XMLTV. It carries the login: don't log it. */
    internal fun guideUrl(): String = "$server/xmltv.php?username=${percentEncode(username)}&password=${percentEncode(password)}"

    /** `player_api.php` with the login and the given query. It carries the login: don't log it. */
    internal fun apiUrl(query: List<Pair<String, String>>): String {
        val items = listOf("username" to username, "password" to password) + query
        return "$server/player_api.php?" + items.joinToString("&") { (name, value) ->
            percentEncode(name) + "=" + percentEncode(value)
        }
    }

    override fun toString() = "XtreamCredentials(server: $host, login: <redacted>)"

    override fun equals(other: Any?) =
        other is XtreamCredentials && server == other.server && username == other.username && password == other.password

    override fun hashCode() = Objects.hash(server, username, password)

    companion object {
        /**
         * Checks and tidies a login as someone typed it. The server may come
         * without a scheme (`example.com:8080` means http) and may be a whole
         * link from the provider; the endpoint and query are dropped.
         */
        fun create(server: String, username: String, password: String): XtreamCredentials {
            val url = normalizedServer(server) ?: throw XtreamException.InvalidServer
            val user = username.trim()
            val pass = password.trim()
            if (user.isEmpty() || pass.isEmpty()) throw XtreamException.MissingLogin
            return XtreamCredentials(url, user, pass)
        }

        /**
         * Reads a login out of a link from the provider. Most links carry it in
         * the query, as `http://host:port/get.php?username=…&password=…&type=m3u_plus`
         * does. Some panels hand out a short form with it in the path instead:
         * `http://host:port/playlist/<username>/<password>/m3u_plus`.
         * Returns null unless the link carries both a username and a password.
         */
        fun fromLink(text: String): XtreamCredentials? {
            var link = text.trim()
            if (!link.contains("://")) link = "http://$link"
            val url = link.toHttpUrlOrNull() ?: return null
            return try {
                loginInQuery(link, url) ?: loginInPath(url)
            } catch (e: XtreamException) {
                null
            }
        }

        private fun loginInQuery(link: String, url: HttpUrl): XtreamCredentials? {
            // Read by hand: a + in a password is a plus, not a space.
            val items = url.encodedQuery?.split('&')?.map { item ->
                val equals = item.indexOf('=')
                if (equals < 0) percentDecode(item) to null
                else percentDecode(item.substring(0, equals)) to percentDecode(item.substring(equals + 1))
            } ?: return null
            fun queryValue(name: String): String? =
                items.firstOrNull { it.first.lowercase() == name }?.second?.takeIf { it.isNotEmpty() }
            val username = queryValue("username") ?: return null
            val password = queryValue("password") ?: return null
            return create(link, username, password)
        }

        /** `…/playlist/<username>/<password>`, then at most the playlist's type, such as `m3u_plus`. */
        private fun loginInPath(url: HttpUrl): XtreamCredentials? {
            val segments = url.encodedPathSegments.dropLastWhile { it.isEmpty() }
            val at = segments.indexOfFirst { it.equals("playlist", ignoreCase = true) }
            if (at < 0) return null
            val rest = segments.drop(at + 1)
            if (rest.size !in 2..3 || (rest.size == 3 && !rest[2].lowercase().startsWith("m3u"))) return null
            val prefix = segments.take(at).joinToString("") { "/$it" }
            return create("${url.scheme}://${authority(url)}$prefix", percentDecode(rest[0]), percentDecode(rest[1]))
        }

        internal fun normalizedServer(text: String): String? {
            val url = webUrl(text) ?: return null
            var path = url.encodedPath
            val lowered = path.lowercase()
            for (endpoint in listOf("/get.php", "/player_api.php", "/xmltv.php", "/panel_api.php")) {
                if (lowered.endsWith(endpoint)) {
                    path = path.dropLast(endpoint.length)
                    break
                }
            }
            return "${url.scheme}://${authority(url)}${path.trimEnd('/')}"
        }
    }
}

/**
 * How a live stream is delivered. The Shield plays both; MPEG-TS is the one
 * providers serve first.
 */
@Serializable
enum class XtreamStreamFormat(val extension: String) {
    @SerialName("m3u8") HLS("m3u8"),
    @SerialName("ts") MPEG_TS("ts"),
}
