package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.ShowEpisode
import com.buddyhug.couchside.core.xtream.ShowFacts
import com.buddyhug.couchside.core.xtream.ShowTags
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShowTagsTest {
    // A Tuesday.
    private val today = LocalDate.of(2026, 12, 22)

    private fun next(season: Int, number: Int, inDays: Long, regular: Boolean = true) =
        ShowEpisode(season, number, today.plusDays(inDays), regular)

    private fun tag(facts: ShowFacts, seasons: Map<Int, Int> = emptyMap()) = ShowTags.tag(facts, seasons, today)?.label

    @Test
    fun `an episode this week gets the day`() {
        assertEquals("New episode Friday", tag(ShowFacts(false, next(2, 4, 3), null)))
        assertEquals("New episode tomorrow", tag(ShowFacts(false, next(2, 4, 1), null)))
        assertEquals("New episode today", tag(ShowFacts(false, next(2, 4, 0), null)))
    }

    @Test
    fun `an episode after this week gets nothing`() {
        assertNull(tag(ShowFacts(false, next(2, 4, 8), null)))
        assertNull(tag(ShowFacts(false, null, next(2, 3, -3))))
    }

    @Test
    fun `a first episode of a later season is a new season while it's within two months`() {
        assertEquals("New season soon", tag(ShowFacts(false, next(3, 1, 45), null)))
        assertEquals("New season soon", tag(ShowFacts(false, next(3, 1, 2), null)))
        assertNull(tag(ShowFacts(false, next(3, 1, 90), null)))
        // The first season of a show nobody's seen isn't a new season.
        assertNull(tag(ShowFacts(false, next(1, 1, 10), null)))
    }

    @Test
    fun `the last episode of a season is its finale`() {
        val facts = ShowFacts(false, next(2, 10, 4), null)
        assertEquals("Season finale", tag(facts, mapOf(2 to 10)))
        assertEquals("New episode Saturday", tag(facts, mapOf(2 to 12)))
        assertEquals("New episode Saturday", tag(facts))
    }

    @Test
    fun `a show that has ended says final season, and series finale at the end`() {
        assertEquals("Final season", tag(ShowFacts(true, next(5, 3, 20), null)))
        assertEquals("Final season", tag(ShowFacts(true, next(5, 3, 3), null), mapOf(5 to 8)))
        assertEquals("Series finale", tag(ShowFacts(true, next(5, 8, 3), null), mapOf(5 to 8)))
        assertNull(tag(ShowFacts(true, next(5, 1, 400), null)))
        assertNull(tag(ShowFacts(true, null, next(5, 8, -30))))
    }

    @Test
    fun `specials aren't episodes to announce`() {
        assertNull(tag(ShowFacts(false, next(2, 4, 3, regular = false), null)))
    }

    @Test
    fun `only a close regular episode is worth looking up the season for`() {
        assertTrue(ShowTags.needsSeasons(ShowFacts(false, next(2, 4, 3), null), today))
        assertFalse(ShowTags.needsSeasons(ShowFacts(false, next(2, 4, 30), null), today))
        assertFalse(ShowTags.needsSeasons(ShowFacts(false, null, null), today))
    }

    @Test
    fun `reads a TVmaze show answer`() {
        val facts = ShowTags.parseShow(
            """{"id":82,"name":"Game of Thrones","status":"Ended","_embedded":{
                "nextepisode":{"season":8,"number":6,"type":"regular","airdate":"2026-12-25"},
                "previousepisode":{"season":8,"number":5,"type":"regular","airdate":"2026-12-18"}}}""",
        )!!
        assertTrue(facts.ended)
        assertEquals(ShowEpisode(8, 6, LocalDate.of(2026, 12, 25), true), facts.next)
        assertEquals(5, facts.previous?.number)
    }

    @Test
    fun `a show with nothing coming reads as no episodes, and junk reads as nothing`() {
        val facts = ShowTags.parseShow("""{"name":"Quiet","status":"Running"}""")!!
        assertFalse(facts.ended)
        assertNull(facts.next)
        assertNull(ShowTags.parseShow("not json"))
        assertNull(ShowTags.parseShow("""{"status":404}"""))
    }

    @Test
    fun `reads the season lengths, skipping seasons whose length isn't known`() {
        val seasons = ShowTags.parseSeasons("""[{"number":1,"episodeOrder":10},{"number":2,"episodeOrder":null},{"number":3}]""")
        assertEquals(mapOf(1 to 10), seasons)
        assertEquals(emptyMap<Int, Int>(), ShowTags.parseSeasons("{}"))
    }
}
