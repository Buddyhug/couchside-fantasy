package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/** Where a source's channels come from (HANDOFF 4.2). */
@Serializable
enum class SourceKind {
    /** An Xtream Codes login. */
    @SerialName("xtream") XTREAM,

    /** An M3U playlist, usually with an XMLTV guide, such as Channels DVR. */
    @SerialName("m3u") M3U,

    /** A streaming app that keeps its video to itself: listed, never played. Not built yet. */
    @SerialName("app") APP,
}

/**
 * One place channels come from, as the app saves it. It holds the login, so
 * the app keeps the whole list encrypted.
 */
@Serializable
data class SourceConfig(
    val id: String = UUID.randomUUID().toString(),
    val kind: SourceKind,
    /** What the app shows for this source. */
    val label: String,
    /** How many streams the source allows at once (for Xtream, `max_connections`). */
    val maxStreams: Int? = null,
    /** Which source wins when several carry the same game. Lower goes first. */
    val priority: Int = 0,
    /** The login, for an Xtream source. */
    val xtream: XtreamCredentials? = null,
    /** The playlist and guide addresses, for an M3U source. */
    val m3u: M3UAddress? = null,
    /**
     * How an Xtream source's live streams are asked for, from the formats
     * its account allows. Null means MPEG-TS. Android only: the Apple TV
     * always asks for HLS.
     */
    val liveFormat: XtreamStreamFormat? = null,
    /**
     * Who the source's server is asked as, for its lists, guide and streams:
     * null for Couchside itself, or the player the server answered when it
     * turned Couchside away as the source was added ([PlayerAgent]). Android
     * only.
     */
    val player: PlayerAgent? = null,
)
