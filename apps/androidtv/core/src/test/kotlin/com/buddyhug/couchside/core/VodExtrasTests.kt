package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.vod.VodExtras
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The TV's side of docs/bridge-api.md's `GET /vod/extras`. */
class VodExtrasTests {
    private val body = """{"found":true,"kind":"movie","tmdbId":603,"title":"Heat","year":"1995","rating":7.9,"votes":9000,
        "certification":"R","trailer":{"youtubeKey":"abc123","name":"Official Trailer"},"somethingNew":1}"""

    @Test
    fun `reads the score, age rating and trailer`() {
        val extras = VodExtras.decode(body)!!
        assertEquals("7.9", extras.ratingText)
        assertEquals("★ 7.9 · 9.0k votes", extras.ratingLine)
        assertEquals("R", extras.certification)
        assertEquals("abc123", extras.trailer?.youtubeKey)
        assertEquals("vnd.youtube:abc123", VodExtras.appUri("abc123"))
        assertEquals("https://www.youtube.com/watch?v=abc123", VodExtras.watchUrl("abc123"))
    }

    @Test
    fun `writes big vote counts short`() {
        fun line(votes: Int) = VodExtras(found = true, rating = 8.0, votes = votes).ratingLine
        assertEquals("★ 8.0 · 42 votes", line(42))
        assertEquals("★ 8.0 · 12k votes", line(12_345))
        assertEquals("★ 8.0 · 1.2M votes", line(1_200_000))
    }

    @Test
    fun `gives nothing when there is no match, nothing to show, or it is not an answer`() {
        assertNull(VodExtras.decode("""{"found":false}"""))
        assertNull(VodExtras.decode("""{"found":true,"title":"X"}"""))
        assertNull(VodExtras.decode("not json"))
        assertNotNull(VodExtras.decode("""{"found":true,"trailer":{"youtubeKey":"k"}}"""))
    }

    @Test
    fun `takes a year only when it is four digits`() {
        assertEquals("1995", VodExtras.year("1995-12-15"))
        assertNull(VodExtras.year("95"))
        assertNull(VodExtras.year(null))
        assertNull(VodExtras.year("n/a"))
    }

    @Test
    fun `lists every score there is, Rotten Tomatoes first and TMDB last`() {
        val extras = VodExtras.decode(
            """{"found":true,"rating":7.9,"votes":9000,"scores":[{"source":"rottenTomatoes","value":84,"votes":102},
            {"source":"rottenTomatoesAudience","value":94},{"source":"imdb","value":8.3,"votes":673852},
            {"source":"metacritic","value":76},{"source":"somethingNew","value":5}]}""",
        )!!
        assertEquals(
            listOf("Rotten Tomatoes 84%", "RT audience 94%", "IMDb ★ 8.3 · 673k votes", "Metacritic 76 / 100", "TMDB ★ 7.9 · 9.0k votes"),
            extras.scoreFacts.map { "${it.label} ${it.value}" },
        )
        assertEquals(listOf("TMDB"), VodExtras(found = true, rating = 7.0).scoreFacts.map { it.label })
        assertEquals(emptyList<Any>(), VodExtras(found = true).scoreFacts)
    }
}
