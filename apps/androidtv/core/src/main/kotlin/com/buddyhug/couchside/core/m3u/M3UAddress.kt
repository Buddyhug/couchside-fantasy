package com.buddyhug.couchside.core.m3u

import com.buddyhug.couchside.core.hostOf
import com.buddyhug.couchside.core.nonEmpty
import com.buddyhug.couchside.core.webUrl
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Objects

/**
 * Where an M3U source's playlist and guide are.
 *
 * Either address can carry a login (some servers put one in the query), so
 * neither shows up in [toString], only their hosts. Don't log them either.
 *
 * Unlike the Apple TV app, this doesn't ask Channels DVR for HLS: the
 * Shield plays its MPEG-TS streams as they come.
 */
@Serializable
class M3UAddress private constructor(
    val playlist: String,
    /** The XMLTV guide, when the source has one. */
    val guide: String? = null,
) {
    /** The same playlist with another guide, or none. */
    fun withGuide(guide: String?) = M3UAddress(playlist, guide)

    /** The playlist's host, for showing which server a source uses. */
    val host: String get() = hostOf(playlist, "unknown server")

    /** The guide's host, if there's a guide. */
    val guideHost: String? get() = guide?.let { hostOf(it, "unknown server") }

    /**
     * Where Channels DVR serves the guide for one of its playlists:
     * `/devices/ANY/guide/xmltv` for `/devices/ANY/channels.m3u`. Null for
     * other playlists.
     */
    val channelsDvrGuide: String?
        get() {
            val url = playlist.toHttpUrlOrNull() ?: return null
            val parts = url.encodedPathSegments.filter { it.isNotEmpty() }
            if (parts.size != 3 || !parts[0].equals("devices", true) || !parts[2].equals("channels.m3u", true)) {
                return null
            }
            return url.newBuilder()
                .encodedPath("/devices/${parts[1]}/guide/xmltv")
                .query(null)
                .fragment(null)
                .build()
                .toString()
        }

    override fun toString() = "M3UAddress(playlist: $host, guide: ${guideHost ?: "none"})"

    override fun equals(other: Any?) = other is M3UAddress && playlist == other.playlist && guide == other.guide

    override fun hashCode() = Objects.hash(playlist, guide)

    companion object {
        /**
         * Checks and tidies addresses as someone typed them: `http://` is
         * added when there's no scheme, and an empty guide means none.
         */
        fun create(playlist: String, guide: String? = null): M3UAddress {
            val playlistUrl = webUrl(playlist) ?: throw M3UException.InvalidPlaylistAddress
            val guideUrl = if (guide != null && nonEmpty(guide) != null) {
                webUrl(guide) ?: throw M3UException.InvalidGuideAddress
            } else {
                null
            }
            return M3UAddress(playlistUrl.toString(), guideUrl?.toString())
        }
    }
}
