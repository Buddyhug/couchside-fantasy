package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArtworkTests {
    private fun tmdb(size: String, file: String = "aBc-1_2.jpg") = "https://image.tmdb.org/t/p/$size/$file"

    @Test
    fun `a poster comes in the smallest size that fills its place`() {
        assertEquals(tmdb("w342"), Artwork.fitting(tmdb("w600_and_h900_bestv2"), 223, 334))
        assertEquals(tmdb("w342"), Artwork.fitting(tmdb("original"), 223, 334))
        assertEquals(tmdb("w500"), Artwork.fitting(tmdb("w600_and_h900_bestv2"), 400, 600))
        assertEquals(tmdb("w185"), Artwork.fitting(tmdb("w500"), 124, 124))
        assertEquals("http://image.tmdb.org/t/p/w342/a.jpg", Artwork.fitting("http://image.tmdb.org/t/p/w780/a.jpg", 223, 334))
    }

    @Test
    fun `a poster too small for its place comes larger`() {
        assertEquals(tmdb("w342"), Artwork.fitting(tmdb("w154"), 223, 334))
        assertEquals(tmdb("w780"), Artwork.fitting(tmdb("w500"), 900, 1350))
    }

    @Test
    fun `a wide picture comes in the smallest size that fills its place`() {
        assertEquals(tmdb("w1280"), Artwork.fitting(tmdb("original"), 1070, 460))
        assertEquals(tmdb("w780"), Artwork.fitting(tmdb("w1280"), 420, 236))
        // Cut to a wide strip, it's its width that counts. In a place that's nearly square, its height is.
        assertEquals(tmdb("w1280"), Artwork.fitting(tmdb("original"), 800, 100))
        assertEquals(tmdb("w1280"), Artwork.fitting(tmdb("original"), 500, 480))
    }

    @Test
    fun `a picture keeps its own shape in a place of another`() {
        // A poster cut to a wide tile only has to be as wide as it.
        assertEquals(tmdb("w185"), Artwork.fitting(tmdb("w600_and_h900_bestv2"), 168, 94))
        // A wide picture cut to a poster's place has to be as tall as it.
        assertEquals(tmdb("w780"), Artwork.fitting(tmdb("w1280"), 223, 334))
        assertEquals(tmdb("w780"), Artwork.fitting(tmdb("w1000_and_h563_face"), 223, 334))
    }

    @Test
    fun `a picture that already fits is asked for as it is`() {
        assertNull(Artwork.fitting(tmdb("w342"), 223, 334))
        assertNull(Artwork.fitting(tmdb("w1280"), 1070, 460))
        // 600 is nearer to what this place needs than the next size up.
        assertNull(Artwork.fitting(tmdb("w600_and_h900_bestv2"), 560, 840))
        // The whole screen takes the largest there is.
        assertNull(Artwork.fitting(tmdb("original"), 1920, 1080))
        assertNull(Artwork.fitting(tmdb("w1280"), 1920, 1080))
    }

    @Test
    fun `an address it can't read stays as it is`() {
        for (url in listOf(
            "",
            "http://iptv.example.com/images/a.jpg",
            "https://example.com/?u=https://image.tmdb.org/t/p/w500/a.jpg",
            "https://image.tmdb.org/t/p/w500",
            "https://image.tmdb.org/t/p/w500/more/a.jpg",
            tmdb("h632"),
            tmdb("w"),
            "https://a.espncdn.com/i/headshots/nfl/players/full/1.png",
            "https://a.espncdn.com/i/teamlogos/nfl/500/min.png?w=80",
        )) assertNull(Artwork.fitting(url, 223, 334), url)
    }

    @Test
    fun `a team logo comes in a size of ESPN's own pages`() {
        val logo = "https://a.espncdn.com/i/teamlogos/nfl/500/scoreboard/min.png"
        assertEquals(
            "https://a.espncdn.com/combiner/i?img=/i/teamlogos/nfl/500/scoreboard/min.png&cquality=80&h=80&scale=crop&w=80",
            Artwork.fitting(logo, 65, 65),
        )
        assertTrue(Artwork.fitting(logo, 95, 95)!!.endsWith("&h=160&scale=crop&w=160"))
        assertNull(Artwork.fitting(logo, 400, 400))
    }

    @Test
    fun `it knows the hosts that send many at once`() {
        assertTrue(Artwork.isPictureHost("image.tmdb.org"))
        assertTrue(Artwork.isPictureHost("a.espncdn.com"))
        assertFalse(Artwork.isPictureHost("iptv.example.com"))
    }
}
