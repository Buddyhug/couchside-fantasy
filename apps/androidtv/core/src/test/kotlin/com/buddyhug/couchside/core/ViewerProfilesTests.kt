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
    fun `it survives being written and read`() {
        val book = ViewerProfiles.starting("A").adding("B").switchedTo("p2")
        assertEquals(book, ViewerProfiles.fromJson(book.toJson()))
        assertNull(ViewerProfiles.fromJson("nonsense"))
        assertNull(ViewerProfiles.fromJson("""{"profiles":[],"activeId":"x"}"""))
        assertTrue(ViewerProfiles.fromJson(null) == null)
    }
}
