package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeSongList
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The TV's side of docs/bridge-api.md's karaoke songs and lyrics. */
class KaraokeSongsTests {
    @Test
    fun `reads the songs folder and its problem`() {
        val list = KaraokeSongList.decode(
            """{"songs":[{"id":"abc","title":"Neon Harbor","artist":"The Midnight Fleet","kind":"video","lyrics":true,"notes":false}],
                "folder":"C:\\Users\\me\\Music\\Karaoke","problem":null}""",
        )!!
        assertEquals("Neon Harbor · The Midnight Fleet", list.songs.single().line)
        assertTrue(list.songs.single().isVideo)
        assertEquals("No such folder", KaraokeSongList.decode("""{"songs":[],"folder":"x","problem":"No such folder"}""")!!.problem)
    }

    @Test
    fun `says when the folder has more songs than the bridge sent`() {
        val song = """{"id":"abc","title":"Neon Harbor"}"""
        assertEquals("Showing 1 of 1,240. Search to find the rest.", KaraokeSongList.decode("""{"songs":[$song],"total":1240}""")!!.more)
        assertEquals(null, KaraokeSongList.decode("""{"songs":[$song],"total":1}""")!!.more)
        // A bridge from before the count says nothing about it.
        assertEquals(null, KaraokeSongList.decode("""{"songs":[$song]}""")!!.more)
    }

    @Test
    fun `finds the line being sung and how much of it is sung`() {
        val lyrics = KaraokeLyrics.decode(
            """{"found":true,"source":"file","synced":true,"lines":[
                {"startMs":1000,"endMs":3000,"text":"we left the lights on"},
                {"startMs":3000,"endMs":5000,"text":"ab cd","words":[{"startMs":3000,"text":"ab "},{"startMs":4000,"text":"cd"}]}]}""",
        )!!
        assertEquals(-1, lyrics.lineAt(500))
        assertEquals(0, lyrics.lineAt(1000))
        assertEquals(0, lyrics.lineAt(2999))
        assertEquals(1, lyrics.lineAt(9000))
        assertEquals(0.5f, lyrics.lines[0].sungShare(2000), 0.001f)
        // "ab " is 3 of 5 letters: done by 4000; halfway through "cd" at 4500.
        assertEquals(0.6f, lyrics.lines[1].sungShare(4000), 0.001f)
        assertEquals(0.8f, lyrics.lines[1].sungShare(4500), 0.001f)
        assertEquals(0f, lyrics.lines[1].sungShare(2000))
    }

    @Test
    fun `a line without word times follows the notes sung on it`() {
        val lyrics = KaraokeLyrics.decode("""{"found":true,"synced":true,"lines":[{"startMs":1000,"endMs":9000,"text":"carry me"},{"startMs":9000,"endMs":12000,"text":"home"}]}""")!!
        val notes = KaraokeNotes.decode("""{"found":true,"lines":[{"startMs":1200,"endMs":3000,"notes":[{"startMs":1200,"durMs":800,"pitch":60,"text":"carry"},{"startMs":2000,"durMs":1000,"pitch":62,"text":" me"}]}]}""")!!
        val timed = lyrics.following(notes)
        assertEquals(5f / 8, timed.lines[0].sungShare(2000), 0.001f)
        assertEquals(1f, timed.lines[0].sungShare(3000))
        assertEquals(lyrics.lines[1], timed.lines[1])
    }

    @Test
    fun `unsynced or missing lyrics follow no line`() {
        assertEquals(-1, KaraokeLyrics.decode("""{"found":true,"source":"lrclib","synced":false,"lines":[{"startMs":0,"endMs":0,"text":"hi"}]}""")!!.lineAt(5000))
        assertFalse(KaraokeLyrics.decode("""{"found":false}""")!!.found)
        assertTrue(KaraokeLyrics.decode("""{"found":false,"onVideo":true}""")!!.onVideo)
    }
}
