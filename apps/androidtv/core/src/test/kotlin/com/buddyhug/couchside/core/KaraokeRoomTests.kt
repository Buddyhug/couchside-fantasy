package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeRoom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The TV's side of docs/bridge-api.md's Karaoke room. */
class KaraokeRoomTests {
    private val body = """{"code":"4821","joinUrl":"http://192.168.1.234:8787/sing?room=4821","singers":2,
        "current":{"id":"a","singerId":"s1","singerName":"Ana Lopez","singerColor":2,"song":{"title":"Neon Harbor","artist":"The Midnight Fleet","source":"request"},"addedAt":1},
        "queue":[{"id":"b","singerId":"s2","singerName":"jess","singerColor":9,"song":{"title":"Paper Lanterns","artist":"","source":"request"},"addedAt":2,"new":true}]}"""

    @Test
    fun `reads the room, who sings now and who is next`() {
        val room = KaraokeRoom.decode(body)!!
        assertEquals("4821", room.code)
        assertEquals("Neon Harbor · The Midnight Fleet", room.current?.song?.line)
        assertEquals("AL", room.current?.initials)
        assertEquals("Paper Lanterns", room.upNext?.song?.line)
        assertEquals("J", room.upNext?.initials)
        assertEquals(KaraokeRoom.COLORS[1], KaraokeRoom.color(9))
    }

    @Test
    fun `a song a guest only typed can't play until it's found, and says what to search for`() {
        val typed = KaraokeRoom.decode(body)!!.current!!.song
        assertFalse(typed.playable)
        assertEquals("Neon Harbor The Midnight Fleet", typed.search)
        assertEquals("Paper Lanterns", KaraokeRoom.decode(body)!!.upNext!!.song.search)
        // Found in the songs folder or on YouTube, it plays. One with nothing to play doesn't, whatever it says it is.
        assertTrue(typed.copy(source = "library", ref = "abc").playable)
        assertTrue(typed.copy(source = "youtube", ref = "dQw4w9WgXcQ").playable)
        assertFalse(typed.copy(source = "library", ref = null).playable)
        assertFalse(typed.copy(source = "library", ref = " ").playable)
    }

    @Test
    fun `gives nothing for an answer that is not a room`() {
        assertNull(KaraokeRoom.decode("not json"))
        assertNull(KaraokeRoom.decode("""{"error":"unauthorized"}"""))
    }
}
