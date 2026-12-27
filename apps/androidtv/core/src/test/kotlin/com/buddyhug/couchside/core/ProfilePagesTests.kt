package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProfilePagesTest {
    private val book = ViewerProfiles.starting("David").adding("Wife")
    private val wife = book.profiles.last().id

    @Test
    fun `player tabs retain provider pages and leave connected settings intact`() {
        val original = book.addingKaraoke(wife).addingColombia(wife).settingHidden(wife, "SPORTS", true)
        val profile = original.find(wife)!!
        val tabs = HomePages.TABS + listOf("CUSTOM_1", "CUSTOM_2", "CUSTOM_3", "SETTINGS")
        assertEquals(
            listOf("HOME", "LIVE_TV", "GUIDE", "MOVIES", "SHOWS", "CUSTOM_2", "SETTINGS"),
            tabs.filter { HomePages.playerTab(it, profile.pages) },
        )
        assertTrue(profile.pages.first().isKaraoke)
        assertTrue(profile.pages.last().banners.isNotEmpty())
        assertEquals(listOf("SPORTS"), profile.hiddenTabs)
        assertFalse(HomePages.playerTab("CUSTOM_2", book.active.pages))
    }

    @Test
    fun `hiding a tab is for one profile and Settings can't be hidden`() {
        val hidden = book.settingHidden(wife, "SPORTS", true).settingHidden(wife, "SETTINGS", true)
        assertEquals(listOf("SPORTS"), hidden.find(wife)!!.hiddenTabs)
        assertTrue(hidden.find(ViewerProfiles.FIRST_ID)!!.hiddenTabs.isEmpty())
        assertTrue(hidden.settingHidden(wife, "SPORTS", false).find(wife)!!.hiddenTabs.isEmpty())
    }

    @Test
    fun `the Colombia page takes the first free place and stops at the limit`() {
        var b = book.addingColombia(wife)
        assertEquals(1, b.find(wife)!!.pages.single().slot)
        assertEquals("CUSTOM_1", b.find(wife)!!.pages.single().tabName)
        b = b.addingPage(wife, "Anime", listOf("anime")).addingPage(wife, "Kids", listOf("kids")).addingPage(wife, "More", listOf("x"))
        assertEquals(3, b.find(wife)!!.pages.size)
        b = b.removingPage(wife, 1).addingPage(wife, "Back", listOf("y"))
        assertEquals(1, b.find(wife)!!.pages.first { it.title == "Back" }.slot)
        assertTrue(book.find(ViewerProfiles.FIRST_ID)!!.pages.isEmpty())
    }

    @Test
    fun `the karaoke page is added once, for one profile, and survives saving`() {
        val b = book.addingKaraoke(wife).addingKaraoke(wife)
        val page = b.find(wife)!!.pages.single()
        assertTrue(page.isKaraoke)
        assertEquals("Karaoke", page.title)
        assertTrue(page.topics.isEmpty())
        assertTrue(b.find(ViewerProfiles.FIRST_ID)!!.pages.isEmpty())
        val json = kotlinx.serialization.json.Json.encodeToString(ViewerProfiles.serializer(), b)
        assertTrue(kotlinx.serialization.json.Json.decodeFromString(ViewerProfiles.serializer(), json).find(wife)!!.pages.single().isKaraoke)
        assertFalse(book.addingColombia(wife).find(wife)!!.pages.single().isKaraoke)
    }

    @Test
    fun `a page with no words is not added and removing one forgets its hidden mark`() {
        assertEquals(book, book.addingPage(wife, "Empty", listOf(" ", "")))
        val b = book.addingColombia(wife).settingHidden(wife, "CUSTOM_1", true).removingPage(wife, 1)
        assertTrue(b.find(wife)!!.hiddenTabs.isEmpty())
    }

    @Test
    fun `words find categories whatever the accents, case or provider marks`() {
        val page = book.addingColombia(wife).find(wife)!!.pages.single()
        assertTrue(page.matches("| COLOMBIA Novelas"))
        assertTrue(page.matches("★ Películas en Español"))
        assertTrue(page.matches("LATINO | Series"))
        assertFalse(page.matches("NFL Sunday Ticket"))
        assertEquals(listOf("a", "b c"), HomePages.parseWords(" a, b c ;a\n"))
    }

    @Test
    fun `provider names like USA Latin match, and a short word needs a whole word`() {
        val page = book.addingColombia(wife).find(wife)!!.pages.single()
        assertTrue(page.matches("USA| Latin"))
        assertTrue(page.matches("USA| Latino Cinema"))
        assertTrue(page.matches("Cine Clasico"))
        assertTrue(page.matches("Telemundo HD"))
        assertFalse(page.matches("USA| Cinema Hits"))
        assertFalse(page.matches("USA| Drama Series"))
    }

    @Test
    fun `a Colombia page saved with the first word list gets the new words`() {
        val old = com.buddyhug.couchside.core.profile.CustomPage(1, "Colombia", listOf("colombia", "colombiano", "colombiana", "latino"))
        assertTrue(old.matches("Mexico | Peliculas"))
        assertFalse(com.buddyhug.couchside.core.profile.CustomPage(1, "Mine", listOf("anime")).matches("Latino"))
    }

    @Test
    fun `the Colombia page picks cooking, singing, competition and national team rows by name`() {
        val topics = book.addingColombia(wife).find(wife)!!.pages.single().topics.associateBy { it.title }
        assertTrue(topics.getValue("Cooking shows").matchesTitle("MasterChef Colombia S03E01"))
        assertTrue(topics.getValue("Cooking shows").matchesTitle("Top Chef VIP"))
        assertFalse(topics.getValue("Cooking shows").matchesTitle("Chefs Table of Death"))
        assertTrue(topics.getValue("Singing and talent shows").matchesTitle("La Voz Kids"))
        assertTrue(topics.getValue("Competition and celebrity shows").matchesTitle("Desafío The Box"))
        assertFalse(topics.containsKey("Seleccion Colombia and football"))
        assertTrue(book.addingPage(wife, "Mine", listOf("anime")).find(wife)!!.pages.single().topics.isEmpty())
    }

    @Test
    fun `only names that are surely Spanish shows are looked for in English libraries`() {
        val row = HomePages.COLOMBIA_TOPICS.single { it.reality }
        for (name in listOf("La Casa de los Famosos (US)", "ES - Supervivientes 2026", "Exatlón Estados Unidos", "Mira quién baila")) {
            assertTrue(row.inShowNames.areIn(com.buddyhug.couchside.core.profile.NameWords.plain(name)), name)
        }
        for (name in listOf("Survivor", "Big Brother", "Celebrity Family Feud", "Hell's Kitchen", "The Challenge")) {
            assertFalse(row.inShowNames.areIn(com.buddyhug.couchside.core.profile.NameWords.plain(name)), name)
        }
        assertTrue(row.matchesTitle("El Desafío"))
    }

    @Test
    fun `Spanish only is for one profile and finds Latin category names`() {
        val on = book.settingSpanish(wife, true)
        assertTrue(on.find(wife)!!.spanishOnly)
        assertFalse(on.find(ViewerProfiles.FIRST_ID)!!.spanishOnly)
        assertTrue(HomePages.isSpanish("ES| Peliculas Estrenos"))
        assertTrue(HomePages.isSpanish("USA| Latino Cinema"))
        assertFalse(HomePages.isSpanish("USA| Action Movies"))
    }

    @Test
    fun `the club of the player a page follows can change, and is never blank`() {
        val b = book.addingColombia(wife)
        assertEquals("Al Ittihad", b.find(wife)!!.pages.single().club)
        assertEquals("Palmeiras", b.settingClub(wife, 1, " Palmeiras ").find(wife)!!.pages.single().club)
        assertEquals("Al Ittihad", b.settingClub(wife, 1, " ").find(wife)!!.pages.single().club)
    }

    @Test
    fun `profiles saved before pages still read`() {
        val old = """{"profiles":[{"id":"main","name":"Me","color":0}],"activeId":"main"}"""
        val read = ViewerProfiles.fromJson(old)!!
        assertTrue(read.active.pages.isEmpty())
        val round = ViewerProfiles.fromJson(book.addingColombia(wife).toJson())!!
        assertEquals("Colombia", round.find(wife)!!.pages.single().title)
    }
}
