package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** A song in the bridge's songs folder (docs/bridge-api.md, Karaoke songs). */
@Serializable
data class KaraokeLibrarySong(
    val id: String,
    val title: String,
    val artist: String = "",
    /** `audio` or `video`. */
    val kind: String = "audio",
    /** A `.lrc` file sits beside it. */
    val lyrics: Boolean = false,
    /** That file was written by the PC listening to the singer, so some words may be wrong. */
    val auto: Boolean = false,
    /** An UltraStar `.txt` with notes sits beside it. */
    val notes: Boolean = false,
) {
    val line: String get() = if (artist.isBlank()) title else "$title · $artist"
    val isVideo: Boolean get() = kind == "video"
}

/** The songs folder's answer: the songs found, the folder, and what's wrong with it when it can't be read. */
@Serializable
data class KaraokeSongList(
    val songs: List<KaraokeLibrarySong> = emptyList(),
    /** How many songs match in all: the bridge sends the first 300. 0 from a bridge older than that. */
    val total: Int = 0,
    val folder: String? = null,
    val problem: String? = null,
    /** The bridge has a YouTube key, so karaoke videos can be searched. */
    val youtube: Boolean = false,
    /** The bridge has a Spotify app, so songs can be picked from playlists. */
    val spotify: Boolean = false,
) {
    /** "Showing 300 of 1,240. Search to find the rest.", or null when every match is here. */
    val more: String? get() = if (total > songs.size) "Showing %,d of %,d. Search to find the rest.".format(java.util.Locale.US, songs.size, total) else null

    companion object {
        fun decode(body: String): KaraokeSongList? = decodeOrNull(serializer(), body)
    }
}

@Serializable
data class KaraokeLyricWord(val startMs: Long, val text: String)

@Serializable
data class KaraokeLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<KaraokeLyricWord>? = null,
) {
    /**
     * How much of the line is sung at [ms], 0 to 1, as a share of its letters: word by word when the
     * file timed each word, otherwise spread evenly over the line's time.
     */
    fun sungShare(ms: Long): Float {
        if (ms <= startMs) return 0f
        if (ms >= endMs) return 1f
        val timed = words.orEmpty()
        if (timed.isEmpty()) return (ms - startMs).toFloat() / (endMs - startMs).coerceAtLeast(1)
        val total = timed.sumOf { it.text.length }.coerceAtLeast(1)
        var done = 0
        timed.forEachIndexed { i, word ->
            val end = timed.getOrNull(i + 1)?.startMs ?: endMs
            when {
                ms >= end -> done += word.text.length
                ms > word.startMs -> {
                    val part = (ms - word.startMs).toFloat() / (end - word.startMs).coerceAtLeast(1)
                    return (done + word.text.length * part) / total
                }
                else -> return done.toFloat() / total
            }
        }
        return done.toFloat() / total
    }
}

/** A song's words, from the `.lrc` beside it or LRCLIB. Unsynced lyrics have no times worth following. */
@Serializable
data class KaraokeLyrics(
    val found: Boolean = false,
    /** `file`, `auto` (written by the PC listening to the singer) or `lrclib`. */
    val source: String? = null,
    val synced: Boolean = false,
    val lines: List<KaraokeLyricLine> = emptyList(),
    /** A YouTube karaoke video: the words are in its picture. */
    val onVideo: Boolean = false,
    /** None yet, but the PC is writing them. */
    val making: Boolean = false,
) {
    /** The line being sung at [ms]: the last one started, or -1 before the first. */
    fun lineAt(ms: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= ms) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /**
     * These lyrics filling in with the notes: a line with no word times of its own takes them from the
     * [notes] sung on it, so the line and the note bars go green together.
     */
    fun following(notes: KaraokeNotes): KaraokeLyrics {
        if (!synced || !notes.found) return this
        return copy(
            lines = lines.map { line ->
                if (!line.words.isNullOrEmpty()) return@map line
                val sung = notes.lines.firstOrNull { it.startMs >= line.startMs - 500 && it.startMs < line.endMs && it.text == line.text.trim().replace(SPACES, " ") }
                    ?: return@map line
                line.copy(endMs = sung.endMs, words = sung.notes.map { KaraokeLyricWord(it.startMs, it.text.replace("~", "")) })
            },
        )
    }

    companion object {
        private val SPACES = Regex("\\s+")

        fun decode(body: String): KaraokeLyrics? = decodeOrNull(serializer(), body)
    }
}

internal fun <T> decodeOrNull(serializer: KSerializer<T>, body: String): T? = try {
    BridgeProtocol.json.decodeFromString(serializer, body)
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
