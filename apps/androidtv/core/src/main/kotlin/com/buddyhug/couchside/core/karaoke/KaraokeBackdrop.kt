package com.buddyhug.couchside.core.karaoke

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** What plays behind an audio song's words (docs/bridge-api.md, Karaoke): its [own] video, or [loops] for any song. */
@Serializable
data class KaraokeBackdrop(
    val own: Boolean = false,
    /** Where its own video is when the song starts. Below 0, the video starts that much later. */
    val startMs: Long = 0,
    /** Ids of videos that play one after another, over and over. */
    val loops: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = !own && loops.isEmpty()

    /** Where its own video belongs when the song is at [songMs], or null before it starts. */
    fun videoAt(songMs: Long): Long? = (songMs + startMs).takeIf { it >= 0 }

    companion object {
        /** A picture this far from the music looks wrong. Closer, a jump would be seen more than the gap. */
        private const val APART_MS = 500

        fun isApart(videoMs: Long, wantedMs: Long): Boolean = abs(videoMs - wantedMs) > APART_MS

        fun decode(body: String): KaraokeBackdrop? = decodeOrNull(serializer(), body)
    }
}
