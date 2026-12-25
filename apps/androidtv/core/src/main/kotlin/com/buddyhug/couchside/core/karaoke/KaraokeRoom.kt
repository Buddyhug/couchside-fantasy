package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** A queued song, as the bridge's karaoke room gives it (docs/bridge-api.md, Karaoke). */
@Serializable
data class KaraokeSong(
    val title: String,
    val artist: String = "",
    /** `request` (a typed song name), `library` or `youtube`. */
    val source: String = "request",
    val ref: String? = null,
) {
    /** "Neon Harbor · The Midnight Fleet", or just the title. */
    val line: String get() = if (artist.isBlank()) title else "$title · $artist"

    /** False for a song a guest only typed: it has to be found in the songs folder or on YouTube first. */
    val playable: Boolean get() = source != "request" && !ref.isNullOrBlank()

    /** What to search for to find it: "Neon Harbor The Midnight Fleet". */
    val search: String get() = listOf(title, artist).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
}

@Serializable
data class KaraokeEntry(
    val id: String,
    val singerId: String,
    val singerName: String,
    val singerColor: Int = 0,
    val song: KaraokeSong,
) {
    /** One or two letters for the singer's dot: "AL" for Ana Lopez, "J" for Jess. */
    val initials: String
        get() = singerName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }
}

/** The TV's karaoke room: its code, who's singing, and everyone waiting in turn order. */
@Serializable
data class KaraokeRoom(
    val code: String,
    val joinUrl: String? = null,
    /** The phone page that fixes lyrics on the PC. */
    val wordsUrl: String? = null,
    val current: KaraokeEntry? = null,
    val queue: List<KaraokeEntry> = emptyList(),
    val singers: Int = 0,
) {
    /** Who sings after the current song: the head of the queue. */
    val upNext: KaraokeEntry? get() = queue.firstOrNull()

    companion object {
        /** Null when the answer isn't a room. */
        fun decode(body: String): KaraokeRoom? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        /** The eight singer colors the guest page also uses, as 0xRRGGBB. */
        val COLORS = longArrayOf(0xd9644a, 0x3f8fd8, 0xa35cc9, 0x3aa676, 0xc9833a, 0xc94f7c, 0x4fb0b8, 0x8a8f3a)

        fun color(index: Int): Long = COLORS[Math.floorMod(index, COLORS.size)]
    }
}
