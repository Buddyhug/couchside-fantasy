package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamCategory
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VodPicksTest {
    private fun categories(vararg names: String) = names.mapIndexed { i, name -> XtreamCategory("$i", name) }

    private fun top(vararg names: String, filter: ChannelFilter = ChannelFilter()) = VodPicks.topCategory(categories(*names), filter)?.name

    @Test
    fun `takes the top ten from the source's trending category, wherever it is`() {
        assertEquals("Trending right now", top("New Releases", "Popular", "Trending right now", "Action"))
        assertEquals("EN | TOP 250 IMDB", top("Action", "EN | TOP 250 IMDB", "Popular"))
        assertEquals("Most Watched", top("Action", "Most Watched"))
    }

    @Test
    fun `falls back to the first category, and never an adult one`() {
        assertEquals("New Releases", top("XXX Adults", "New Releases", "Action"))
        assertEquals("Action", top("Adult Trending", "Action", filter = ChannelFilter.OFF))
        assertNull(top("XXX"))
        assertNull(top())
    }

    @Test
    fun `skips the countries the person's filter leaves out`() {
        val english = ChannelFilter(keepCountries = ChannelFilter.ENGLISH)
        assertEquals("EN | Trending", top("DE | Trending", "EN | Trending", filter = english))
    }

    @Test
    fun `a category's label drops the marks in front of it`() {
        fun label(name: String) = XtreamCategory("1", name).label
        assertEquals("Our Movie Of The Week", label("| Our Movie Of The Week"))
        assertEquals("Top 100", label("★ Top 100"))
        assertEquals("Trending Right Now", label(" - Trending Right Now"))
        assertEquals("4K UHD", label("▎4K UHD"))
        assertEquals("2026", label("|2026"))
        assertEquals("Action | Thriller", label("Action | Thriller"))
        assertEquals("|||", label("|||"))
    }

    @Test
    fun `only a ranking's own order counts as one`() {
        assertTrue(VodPicks.isRanked(XtreamCategory("1", "Trending right now")))
        assertFalse(VodPicks.isRanked(XtreamCategory("1", "Top Gear")))
        assertFalse(VodPicks.isRanked(XtreamCategory("1", "New Releases")))
    }

    @Test
    fun `a ranked list keeps its order and any other goes by rating, each title once`() {
        val items = listOf("Low Tide" to "6.1", "Undertow" to null, "low tide" to "6.1", "Redline" to "8.4", "Glass City" to "85")
        fun top(ranked: Boolean) = VodPicks.top(items, ranked, count = 3, title = { it.first }, rating = { it.second }).map { it.first }
        assertEquals(listOf("Low Tide", "Undertow", "Redline"), top(ranked = true))
        assertEquals(listOf("Redline", "Low Tide", "Undertow"), top(ranked = false))
    }

    @Test
    fun `a title listed twice counts with its better rating, and no adult one gets in`() {
        val items = listOf("Low Tide" to "6.1", "Redline" to "7", "XXX Nights" to "9.9", "LOW TIDE" to " 8.2 ", "Undertow" to "n/a")
        val top = VodPicks.top(items, ranked = false, title = { it.first }, rating = { it.second }).map { it.first }
        assertEquals(listOf("LOW TIDE", "Redline", "Undertow"), top)
    }

    @Test
    fun `new is the last two weeks, and at most twenty titles`() {
        val now = Instant.parse("2026-12-22T04:00:00Z")
        fun daysAgo(days: Long) = now.epochSecond - days * 86_400
        assertEquals(setOf(1, 2), VodPicks.newIds(listOf(1 to daysAgo(0), 2 to daysAgo(13), 3 to daysAgo(15), 4 to null, 5 to daysAgo(-2)), now))
        val reloaded = (1..500).map { it to now.epochSecond - it }
        assertEquals((1..20).toSet(), VodPicks.newIds(reloaded, now))
    }
}
