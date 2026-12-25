package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.Repeated
import com.buddyhug.couchside.core.RowFormat
import com.buddyhug.couchside.core.lenientBool
import com.buddyhug.couchside.core.lenientDate
import com.buddyhug.couchside.core.lenientInt
import com.buddyhug.couchside.core.lenientString
import com.buddyhug.couchside.core.webAddress
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/** The account behind an Xtream login, from `player_api.php` with no action. */
data class XtreamAccount(
    /** `user_info.auth`: whether the server accepted the login. */
    val isAuthorized: Boolean,
    /** `user_info.status`, such as Active, Expired, Banned or Disabled. */
    val status: String?,
    /** `user_info.exp_date`. Null when the server gives no end date. */
    val expiresAt: Instant?,
    val isTrial: Boolean,
    val activeConnections: Int?,
    /** `user_info.max_connections`: how many streams can play at once. */
    val maxConnections: Int?,
    /** `user_info.allowed_output_formats`, such as m3u8 and ts. */
    val allowedOutputFormats: List<String>,
    /** `server_info.timezone`, which guide times are given in. */
    val serverTimeZone: String?,
) {
    /** Whether streams can come as HLS (.m3u8). A server that doesn't list its formats usually allows it. */
    val supportsHls: Boolean get() = allows("m3u8")

    /** Whether streams can come as MPEG-TS (.ts). A server that doesn't list its formats usually allows it. */
    val supportsMpegTs: Boolean get() = allows("ts")

    /**
     * The format to ask for live streams in: MPEG-TS when the account allows
     * it, since providers serve it first and the Shield plays it directly,
     * otherwise HLS.
     */
    val preferredFormat: XtreamStreamFormat
        get() = if (supportsMpegTs || !supportsHls) XtreamStreamFormat.MPEG_TS else XtreamStreamFormat.HLS

    private fun allows(format: String) =
        allowedOutputFormats.isEmpty() || allowedOutputFormats.any { it.equals(format, ignoreCase = true) }

    companion object {
        /** Reads the answer, or null when it has no `user_info`. */
        internal fun fromJson(root: JsonObject): XtreamAccount? {
            val user = root["user_info"] as? JsonObject ?: return null
            val formats = user["allowed_output_formats"] as? JsonArray
            val server = root["server_info"] as? JsonObject
            return XtreamAccount(
                isAuthorized = user.lenientBool("auth") ?: false,
                status = user.lenientString("status"),
                expiresAt = user.lenientDate("exp_date"),
                isTrial = user.lenientBool("is_trial") ?: false,
                activeConnections = user.lenientInt("active_cons"),
                maxConnections = user.lenientInt("max_connections"),
                // All strings, or none at all, as the Apple TV app reads it.
                allowedOutputFormats = if (formats != null && formats.all { it is JsonPrimitive && it.isString }) {
                    formats.map { (it as JsonPrimitive).content }
                } else {
                    emptyList()
                },
                serverTimeZone = server?.lenientString("timezone"),
            )
        }
    }
}

/** A live TV category, from `get_live_categories`. */
data class XtreamCategory(
    /** `category_id`. Kept as text: servers send it as either text or a number. */
    val id: String,
    val name: String,
) {
    /**
     * The name to show: without the marks providers put in front of it ("| Our Movie Of The Week",
     * "★ Top 100"), so a name that wraps lines up under its first word.
     */
    val label: String
        get() = name.replace(LEADING_MARKS, "").ifBlank { name.trim() }

    companion object {
        private val LEADING_MARKS = Regex("""^[^\p{L}\p{N}]+""")

        internal val ROWS = RowFormat(arrayOf("category_id", "category_name")) { json, _ -> fromJson(json) }

        /** Null for a category without an id. */
        internal fun fromJson(json: JsonObject): XtreamCategory? {
            val id = json.lenientString("category_id") ?: return null
            return XtreamCategory(id, json.lenientString("category_name") ?: "Untitled")
        }
    }
}

/** A live channel, from `get_live_streams`. */
data class XtreamLiveStream(
    /** `stream_id`, which goes into the stream's URL. */
    val id: Int,
    val name: String,
    /** `num`: the channel number the provider gives it. */
    val number: Int? = null,
    /** `stream_icon`, when it's an http(s) URL. */
    val iconUrl: String? = null,
    /** `epg_channel_id`: the channel's id in the XMLTV guide. */
    val epgChannelId: String? = null,
    val categoryId: String? = null,
    /** `tv_archive_duration`, when `tv_archive` says the server keeps past shows; else 0. */
    val archiveDays: Int = 0,
) {
    companion object {
        internal val ROWS = RowFormat(
            arrayOf("stream_id", "name", "num", "stream_icon", "epg_channel_id", "category_id", "tv_archive", "tv_archive_duration"),
            ::fromJson,
        )

        /** Null for a stream without a stream id. */
        internal fun fromJson(json: JsonObject, repeated: Repeated = Repeated()): XtreamLiveStream? {
            val id = json.lenientInt("stream_id") ?: return null
            return XtreamLiveStream(
                id = id,
                name = json.lenientString("name") ?: "Channel $id",
                number = json.lenientInt("num"),
                iconUrl = json.lenientString("stream_icon")?.let(::webAddress),
                epgChannelId = json.lenientString("epg_channel_id"),
                categoryId = repeated.once(json.lenientString("category_id")),
                archiveDays = if (json.lenientBool("tv_archive") == true) {
                    json.lenientInt("tv_archive_duration")?.takeIf { it > 0 } ?: 1
                } else {
                    0
                },
            )
        }
    }
}

/** A VOD movie from `get_vod_streams`. */
data class XtreamVodStream(
    val id: Int,
    val name: String,
    val iconUrl: String? = null,
    val rating: String? = null,
    val categoryId: String? = null,
    val containerExtension: String? = null,
    val added: Long? = null,
) {
    companion object {
        internal val ROWS = RowFormat(
            arrayOf("stream_id", "name", "stream_icon", "rating", "category_id", "container_extension", "added"),
            ::fromJson,
        )

        internal fun fromJson(json: JsonObject, repeated: Repeated = Repeated()): XtreamVodStream? {
            val id = json.lenientInt("stream_id") ?: return null
            return XtreamVodStream(
                id = id,
                name = json.lenientString("name") ?: "Movie $id",
                iconUrl = json.lenientString("stream_icon")?.let(::webAddress),
                rating = repeated.once(json.lenientString("rating")?.takeIf { it != "0" && it != "0.0" }),
                categoryId = repeated.once(json.lenientString("category_id")),
                containerExtension = repeated.once(json.lenientString("container_extension")),
                added = json.lenientString("added")?.toLongOrNull(),
            )
        }
    }
}

/** Movie details from `get_vod_info`. */
data class XtreamVodInfo(
    val plot: String? = null,
    val genre: String? = null,
    val cast: String? = null,
    val director: String? = null,
    val releaseDate: String? = null,
    val duration: String? = null,
    val backdropUrl: String? = null,
    val containerExtension: String? = null,
    /** A wide picture. [backdropUrl] can be the poster, for a source that sends nothing wider. */
    val wideUrl: String? = null,
) {
    companion object {
        internal fun fromJson(root: JsonObject): XtreamVodInfo {
            val info = root["info"] as? JsonObject
            val movieData = root["movie_data"] as? JsonObject
            return XtreamVodInfo(
                plot = info?.lenientString("plot") ?: info?.lenientString("description"),
                genre = info?.lenientString("genre"),
                cast = info?.lenientString("cast") ?: info?.lenientString("actors"),
                director = info?.lenientString("director"),
                releaseDate = info?.lenientString("releasedate") ?: info?.lenientString("release_date"),
                duration = info?.lenientString("duration"),
                backdropUrl = firstHttpUrl(info?.get("backdrop_path")) ?: info?.lenientString("movie_image")?.let(::webAddress),
                containerExtension = movieData?.lenientString("container_extension"),
                wideUrl = firstHttpUrl(info?.get("backdrop_path")),
            )
        }
    }
}

/** A TV series from `get_series`. */
data class XtreamSeries(
    val id: Int,
    val name: String,
    val coverUrl: String? = null,
    val backdropUrl: String? = null,
    val plot: String? = null,
    val genre: String? = null,
    val cast: String? = null,
    val director: String? = null,
    val rating: String? = null,
    val releaseDate: String? = null,
    val categoryId: String? = null,
    /** `last_modified`, in seconds: when the source last added to it, such as an episode. */
    val updated: Long? = null,
) {
    companion object {
        private val SHORT = arrayOf(
            "series_id", "name", "cover", "backdrop_path", "genre", "cast", "rating", "releaseDate", "release_date", "category_id", "last_modified",
        )

        internal val ROWS = RowFormat(SHORT + arrayOf("plot", "director")) { json, repeated -> fromJson(json, repeated) }

        /**
         * For everything a source has, tens of thousands of shows: each one without its [plot] and [director],
         * which are most of what a list says and nothing a search looks at. [XtreamSeriesInfo] has them for the
         * show a page is about.
         */
        internal val WHOLE_ROWS = RowFormat(SHORT) { json, repeated -> fromJson(json, repeated, whole = true) }

        internal fun fromJson(json: JsonObject, repeated: Repeated = Repeated(), whole: Boolean = false): XtreamSeries? {
            val id = json.lenientInt("series_id") ?: return null
            return XtreamSeries(
                id = id,
                name = json.lenientString("name") ?: "Series $id",
                coverUrl = json.lenientString("cover")?.let(::webAddress),
                backdropUrl = firstHttpUrl(json["backdrop_path"]),
                plot = if (whole) null else json.lenientString("plot"),
                genre = repeated.once(json.lenientString("genre")),
                cast = json.lenientString("cast"),
                director = if (whole) null else json.lenientString("director"),
                rating = repeated.once(json.lenientString("rating")?.takeIf { it != "0" && it != "0.0" }),
                releaseDate = repeated.once(json.lenientString("releaseDate") ?: json.lenientString("release_date")),
                categoryId = repeated.once(json.lenientString("category_id")),
                updated = json.lenientString("last_modified")?.toLongOrNull(),
            )
        }
    }
}

/** One episode of a TV series from `get_series_info`. */
data class XtreamEpisode(
    val id: String,
    val episodeNum: Int,
    val title: String,
    val season: Int,
    val containerExtension: String? = null,
    val plot: String? = null,
    val duration: String? = null,
    val coverUrl: String? = null,
)

/** Full series details and seasons/episodes from `get_series_info`. */
data class XtreamSeriesInfo(
    val plot: String? = null,
    val genre: String? = null,
    val cast: String? = null,
    val director: String? = null,
    val releaseDate: String? = null,
    val backdropUrl: String? = null,
    val episodesBySeason: Map<Int, List<XtreamEpisode>> = emptyMap(),
) {
    val seasons: List<Int> get() = episodesBySeason.keys.sorted()

    companion object {
        internal fun fromJson(root: JsonObject): XtreamSeriesInfo {
            val info = root["info"] as? JsonObject
            val seasonsMap = linkedMapOf<Int, MutableList<XtreamEpisode>>()
            val episodesEl = root["episodes"]
            if (episodesEl is JsonObject) {
                for ((seasonKey, listEl) in episodesEl) {
                    val seasonNum = seasonKey.toIntOrNull() ?: continue
                    val arr = listEl as? kotlinx.serialization.json.JsonArray ?: continue
                    for (item in arr) {
                        val obj = item as? JsonObject ?: continue
                        val epId = obj.lenientString("id") ?: continue
                        val epNum = obj.lenientInt("episode_num") ?: (seasonsMap[seasonNum]?.size?.plus(1) ?: 1)
                        val epInfo = obj["info"] as? JsonObject
                        seasonsMap.getOrPut(seasonNum) { mutableListOf() }.add(
                            XtreamEpisode(
                                id = epId,
                                episodeNum = epNum,
                                title = obj.lenientString("title") ?: "Episode $epNum",
                                season = seasonNum,
                                containerExtension = obj.lenientString("container_extension"),
                                plot = epInfo?.lenientString("plot"),
                                duration = epInfo?.lenientString("duration"),
                                coverUrl = epInfo?.lenientString("movie_image")?.let(::webAddress),
                            ),
                        )
                    }
                }
            }
            val sorted = seasonsMap.entries
                .sortedBy { it.key }
                .associate { (season, eps) -> season to eps.sortedBy { it.episodeNum } }
            return XtreamSeriesInfo(
                plot = info?.lenientString("plot"),
                genre = info?.lenientString("genre"),
                cast = info?.lenientString("cast"),
                director = info?.lenientString("director"),
                releaseDate = info?.lenientString("releaseDate") ?: info?.lenientString("release_date"),
                backdropUrl = firstHttpUrl(info?.get("backdrop_path")) ?: info?.lenientString("cover")?.let(::webAddress),
                episodesBySeason = sorted,
            )
        }
    }
}

/** Parses Xtream comma/semicolon-separated cast lists into clean, unique actor names. */
object CastParser {
    private val PLACEHOLDERS = setOf("n/a", "na", "none", "unknown", "tba", "-")
    private val SPACES = Regex("\\s+")

    fun parse(raw: String?, limit: Int = 20): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val seen = linkedSetOf<String>()
        val result = mutableListOf<String>()
        for (part in raw.split(',', ';', '|', '\n')) {
            val name = part.trim().replace(SPACES, " ")
            if (name.length < 2) continue
            val key = name.lowercase()
            if (key in PLACEHOLDERS) continue
            if (seen.add(key)) {
                result += name
                if (result.size >= limit) break
            }
        }
        return result
    }

    /** True when [raw] cast string mentions [actorQuery] (case-insensitive substring). */
    fun matches(raw: String?, actorQuery: String): Boolean {
        val q = actorQuery.trim()
        if (q.length < 2 || raw.isNullOrBlank()) return false
        return raw.contains(q, ignoreCase = true)
    }
}

private fun firstHttpUrl(element: kotlinx.serialization.json.JsonElement?): String? = when (element) {
    is kotlinx.serialization.json.JsonArray -> element.firstNotNullOfOrNull { firstHttpUrl(it) }
    is kotlinx.serialization.json.JsonPrimitive -> if (element.isString) webAddress(element.content.trim()) else null
    else -> null
}
