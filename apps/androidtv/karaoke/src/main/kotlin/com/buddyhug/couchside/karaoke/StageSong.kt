package com.buddyhug.couchside.karaoke

import android.content.Context
import com.buddyhug.couchside.core.karaoke.DemoVoice
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where the stage gets a song from: the songs folder on the PC, or the demo song inside the app. */
internal interface StageSong {
    /** Where the song plays from, and the header it needs. Null while there's no bridge to play it from. */
    val media: Pair<String, Map<String, String>>?

    /** The same with its music and its singer apart. Only there once [vocals] is ready. */
    val split: String?

    /** [split] has the music on its left and the singer on its right, not two channels of each. */
    val paired: Boolean get() = false

    suspend fun vocals(): KaraokeVocals

    suspend fun lyrics(durationMs: Long?): KaraokeLyrics

    /** The notes, written for two singers when [duet] and the song has them. */
    suspend fun notes(duet: Boolean): KaraokeNotes
}

/** The song [id] of the songs folder. */
internal class BridgeSong(private val bridge: KaraokeBridge, private val id: String) : StageSong {
    override val media = bridge.karaokeMedia(id)
    override val split = bridge.karaokeMedia(id, split = true)?.first

    override suspend fun vocals() = bridge.karaokeVocals(id)

    override suspend fun lyrics(durationMs: Long?) = bridge.karaokeLyrics(id, durationMs)

    override suspend fun notes(duet: Boolean) = bridge.karaokeNotes(id)
}

/** How the demo song is sung: by itself, to watch, or by whoever has the mic. */
enum class Demo { WATCH, SING }

/**
 * The demo song, inside the app, so it plays with no songs folder and no bridge. Words, tune, music and voice
 * were made for Couchside (project files, `shield-screens/karaoke/demo-song`): nobody else's song is in it.
 */
internal class DemoSong(private val context: Context) : StageSong {
    override val media = "asset:///$FOLDER/song.ogg" to emptyMap<String, String>()
    override val split = media.first
    override val paired = true

    override suspend fun vocals() = KaraokeVocals(state = "ready")

    override suspend fun lyrics(durationMs: Long?) = KaraokeLyrics.decode(read("lyrics.json")) ?: KaraokeLyrics()

    override suspend fun notes(duet: Boolean) = KaraokeNotes.decode(read(if (duet) "duet.json" else "notes.json")) ?: KaraokeNotes()

    /** What its own singer sings, for the demo that sings itself. */
    suspend fun voice(): DemoVoice? = DemoVoice.decode(read("voice.json"))

    private suspend fun read(file: String): String = withContext(Dispatchers.IO) {
        context.assets.open("$FOLDER/$file").bufferedReader().use { it.readText() }
    }

    companion object {
        private const val FOLDER = "demo"
        const val TITLE = "Living Room Lights"
        const val ARTIST = "Couchside's demo song"
        const val SINGER = "The demo singer"
    }
}
