package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.lenientBool
import com.buddyhug.couchside.core.lenientDate
import com.buddyhug.couchside.core.lenientInt
import com.buddyhug.couchside.core.lenientString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
    companion object {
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
) {
    companion object {
        /** Null for a stream without a stream id. */
        internal fun fromJson(json: JsonObject): XtreamLiveStream? {
            val id = json.lenientInt("stream_id") ?: return null
            return XtreamLiveStream(
                id = id,
                name = json.lenientString("name") ?: "Channel $id",
                number = json.lenientInt("num"),
                iconUrl = json.lenientString("stream_icon")?.toHttpUrlOrNull()?.toString(),
                epgChannelId = json.lenientString("epg_channel_id"),
                categoryId = json.lenientString("category_id"),
            )
        }
    }
}
