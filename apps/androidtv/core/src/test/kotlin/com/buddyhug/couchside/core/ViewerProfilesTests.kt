package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ViewerProfilesTest {
    @Test
    fun `the first profile takes the name already typed and keeps the old data places`() {
        val book = ViewerProfiles.starting("  David ")
        assertEquals("David", book.active.name)
        assertEquals(ViewerProfiles.FIRST_ID, book.activeId)
        assertEquals("couchside_watchlist", ViewerProfiles.scoped("couchside_watchlist", book.activeId))
        assertEquals("Me", ViewerProfiles.starting("").active.name)
    }

    @Test
    fun `other profiles get places of their own`() {
        val book = ViewerProfiles.starting("A").adding("B")
        val other = book.profiles.last()
        assertEquals("couchside_watchlist_p2", ViewerProfiles.scoped("couchside_watchlist", other.id))
        assertEquals("channel-edits_p2", ViewerProfiles.scoped("channel-edits", other.id))
    }

    @Test
    fun `adding gives new ids and colors, names a blank one, and stops at the limit`() {
        var book = ViewerProfiles.starting("A")
        book = book.adding("B").adding("")
        assertEquals(listOf("main", "p2", "p3"), book.profiles.map { it.id })
        assertEquals(listOf(0, 1, 2), book.profiles.map { it.color })
        assertEquals("Viewer 3", book.profiles.last().name)
        repeat(10) { book = book.adding("X") }
        assertEquals(ViewerProfiles.MAX, book.profiles.size)
        assertFalse(book.canAdd)
    }

    @Test
    fun `a removed id is not handed out while another still has it`() {
        val book = ViewerProfiles.starting("A").adding("B").adding("C").removing("p2").adding("D")
        assertEquals(listOf("main", "p3", "p2"), book.profiles.map { it.id })
    }

    @Test
    fun `switching, renaming and removing`() {
        var book = ViewerProfiles.starting("A").adding("B")
        book = book.switchedTo("p2")
        assertEquals("B", book.active.name)
        assertEquals("p2", book.switchedTo("nope").activeId)
        assertEquals("Bee", book.renaming("p2", "Bee").active.name)
        assertEquals("B", book.renaming("p2", "   ").active.name)
        val left = book.removing("p2")
        assertEquals(listOf("main"), left.profiles.map { it.id })
        assertEquals("main", left.activeId)
        assertEquals(left, left.removing("main"))
    }

    @Test
    fun `a source can be off for one profile and on for the others`() {
        val saved = listOf("us", "es")
        val book = ViewerProfiles.starting("A").adding("B").settingSourceHidden("p2", "us", true, saved)
        assertEquals(listOf("us", "es"), saved.filter { book.find("main")!!.showsSource(it) })
        assertEquals(listOf("es"), saved.filter { book.find("p2")!!.showsSource(it) })
        // A source added later shows.
        assertTrue(book.find("p2")!!.showsSource("new"))
        assertTrue(book.settingSourceHidden("p2", "us", false, saved).find("p2")!!.showsSource("us"))
    }

    @Test
    fun `the last source that shows stays on`() {
        val saved = listOf("us", "es")
        val book = ViewerProfiles.starting("A").settingSourceHidden("main", "us", true, saved)
        assertEquals(book, book.settingSourceHidden("main", "es", true, saved))
        // A source that's gone from the TV doesn't count as one that shows.
        assertEquals(ViewerProfiles.starting("A"), ViewerProfiles.starting("A").settingSourceHidden("main", "us", true, listOf("us")))
    }

    @Test
    fun `searching sources that are off is each profile's own choice, and off at first`() {
        val book = ViewerProfiles.starting("A").adding("B").settingSearchHidden("p2", true)
        assertFalse(book.find("main")!!.searchesHidden)
        assertTrue(ViewerProfiles.fromJson(book.toJson())!!.find("p2")!!.searchesHidden)
    }

    @Test
    fun `AI search is each profile's own choice, and on at first`() {
        val book = ViewerProfiles.starting("A").adding("B").settingAsksAi("p2", false)
        assertTrue(book.find("main")!!.asksAi)
        assertFalse(ViewerProfiles.fromJson(book.toJson())!!.find("p2")!!.asksAi)
    }

    @Test
    fun `each provider folds independently without disabling even the last source`() {
        val old = ViewerProfiles.fromJson("""{"profiles":[{"id":"main","name":"A"}],"activeId":"main"}""")!!
        assertTrue(old.active.collapsedLiveSources.isEmpty())
        val all = old.togglingLiveSource("one").togglingLiveSource("two")
        assertEquals(setOf("one", "two"), all.active.collapsedLiveSources)
        assertTrue(all.active.showsSource("one") && all.active.showsSource("two"))
        val one = all.togglingLiveSource("two")
        assertEquals(setOf("one"), one.active.collapsedLiveSources)
        assertEquals(old, one.togglingLiveSource("one"))
    }

    @Test
    fun `live folds survive a reload and belong to one viewer and source ID`() {
        val book = ViewerProfiles.starting("A").togglingLiveSource("one").adding("B").switchedTo("p2")
        assertTrue(book.active.collapsedLiveSources.isEmpty())
        val saved = book.togglingLiveSource("two").togglingLiveSource("one")
        val loaded = ViewerProfiles.fromJson(saved.toJson())!!
        assertEquals(saved, loaded)
        assertEquals(setOf("one"), loaded.switchedTo("main").active.collapsedLiveSources)
        val left = loaded.withoutSource("one")
        assertTrue(left.switchedTo("main").active.collapsedLiveSources.isEmpty())
        assertEquals(setOf("two"), left.active.collapsedLiveSources)
    }

    @Test
    fun `a removed source is forgotten in every profile`() {
        val saved = listOf("us", "es")
        val book = ViewerProfiles.starting("A").adding("B")
            .settingSourceHidden("main", "es", true, saved).settingSourceHidden("p2", "es", true, saved)
        assertTrue(book.withoutSource("es").profiles.all { it.hiddenSources.isEmpty() })
    }

    @Test
    fun `it survives being written and read`() {
        val book = ViewerProfiles.starting("A").adding("B").switchedTo("p2").settingSourceHidden("p2", "us", true, listOf("us", "es"))
        assertEquals(book, ViewerProfiles.fromJson(book.toJson()))
        // Saved before sources could be turned off.
        assertTrue(ViewerProfiles.fromJson("""{"profiles":[{"id":"main","name":"A"}],"activeId":"main"}""")!!.active.showsSource("us"))
        assertNull(ViewerProfiles.fromJson("nonsense"))
        assertNull(ViewerProfiles.fromJson("""{"profiles":[],"activeId":"x"}"""))
        assertTrue(ViewerProfiles.fromJson(null) == null)
    }
}
