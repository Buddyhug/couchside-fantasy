package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.SpotifyPlaylists
import com.buddyhug.couchside.core.karaoke.SpotifySong
import com.buddyhug.couchside.core.karaoke.SpotifySongs
import com.buddyhug.couchside.core.karaoke.SpotifyStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Song names from Spotify playlists, as the bridge gives them. */
class KaraokeSpotifyTests {
    @Test
    fun `reads the sign-in, playlists and songs`() {
        assertTrue(SpotifyStatus.decode("""{"state":"ready"}""")!!.ready)
        assertTrue(SpotifyStatus.decode("""{"state":"off","problem":"Not set up"}""")!!.off)
        assertEquals(
            listOf("David · 42 songs", "1 song"),
            SpotifyPlaylists.decode("""{"playlists":[{"id":"a","name":"Road trip","owner":"David","songs":42},{"id":"b","name":"One","owner":"","songs":1}]}""")!!.playlists.map { it.line },
        )
        assertEquals("Neon Harbor", SpotifySongs.decode("""{"songs":[{"title":"Neon Harbor","artist":"The Midnight Fleet"}]}""")!!.songs.single().title)
    }

    @Test
    fun `searches for the plain title and the first singer`() {
        fun search(title: String, artist: String = "Ivy Marlow, Someone Else") = SpotifySong(title, artist).search
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor"))
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor - 2011 Remaster"))
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor - Remastered 2009"))
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor (feat. Bo Reed) [Live at the Pier]"))
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor - Radio Edit"))
        assertEquals("Neon Harbor Ivy Marlow", search("Neon Harbor (with Bo Reed)"))
        // Words that belong to the title stay.
        assertEquals("Dance (Alone with Myself) Ivy Marlow", search("Dance (Alone with Myself)"))
        assertEquals("Live Forever Ivy Marlow", search("Live Forever"))
        assertEquals("Olive Tree - Part 2 Ivy Marlow", search("Olive Tree - Part 2"))
        assertEquals("Neon (Harbor Song) Ivy Marlow", search("Neon (Harbor Song)"))
        assertEquals("Neon", search("Neon", ""))
    }
}
