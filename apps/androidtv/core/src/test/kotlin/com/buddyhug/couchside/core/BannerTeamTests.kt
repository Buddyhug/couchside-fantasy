package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.profile.TeamList
import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BannerTeamTest {
    private val me = ViewerProfiles.FIRST_ID
    private val book = ViewerProfiles.starting("Me").addingColombia(me)
    private fun ViewerProfiles.banners() = find(me)!!.pages.single().banners
    private val nacional = BannerTeam(BannerTeam.CLUB, "Atlético Nacional", "5264")

    @Test
    fun `a page starts with Colombia and Richard Ríos, also one saved before teams could be picked`() {
        assertEquals(listOf("Selección Colombia", "Richard Ríos · Benfica"), book.banners().map { it.title("Benfica") })
        val old = """{"profiles":[{"id":"main","name":"Me","pages":[{"slot":1,"title":"Colombia","words":["colombia"],"club":"Porto"}]}],"activeId":"main"}"""
        assertEquals(BannerTeam.STARTING, ViewerProfiles.fromJson(old)!!.banners())
    }

    @Test
    fun `a page that was never given a club moves with Richard Ríos`() {
        val saved = book.toJson()
        assertEquals(false, "club" in saved)
        assertEquals("Al Ittihad", ViewerProfiles.fromJson(saved)!!.find(me)!!.pages.single().club)
    }

    @Test
    fun `teams go on and off, are kept, and four is the most`() {
        val on = book.togglingBanner(me, 1, nacional)
        assertEquals(BannerTeam.STARTING + nacional, ViewerProfiles.fromJson(on.toJson())!!.banners())
        assertEquals(BannerTeam.STARTING, on.togglingBanner(me, 1, nacional).banners())
        val full = on.togglingBanner(me, 1, BannerTeam(BannerTeam.LEAGUE, "Liga BetPlay", "col.1"))
        assertEquals(4, full.banners().size)
        assertEquals(full, full.togglingBanner(me, 1, BannerTeam(BannerTeam.CLUB, "Millonarios", "5484")))
        val none = BannerTeam.STARTING.fold(book) { b, team -> b.togglingBanner(me, 1, team) }
        assertEquals(emptyList<BannerTeam>(), ViewerProfiles.fromJson(none.toJson())!!.banners())
    }

    @Test
    fun `Colombia out of the picker's list is the Colombia that's there already`() {
        assertEquals(listOf(BannerTeam.RIOS_CLUB), book.togglingBanner(me, 1, BannerTeam(BannerTeam.NATIONAL, "Colombia", "208")).banners())
    }

    @Test
    fun `the bridge's list reads, and nonsense doesn't`() {
        val list = TeamList.decode("""{"leagues":[{"id":"col.1","name":"Liga BetPlay"}],"league":"col.1","teams":[{"id":"5264","name":"Atlético Nacional","logo":"https://x/1.png"}]}""")!!
        assertEquals("col.1", list.leagues.single().id)
        assertEquals("Atlético Nacional", list.teams.single().name)
        assertNull(TeamList.decode("nope"))
    }
}
