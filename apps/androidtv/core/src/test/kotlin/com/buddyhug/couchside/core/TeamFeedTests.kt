package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.sports.TeamFeed
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TeamFeedTest {
    private val now = Instant.parse("2026-12-24T21:00:00Z")
    private fun item(at: String) = TeamFeed.Item("news", "Vuelve", "El Tiempo", "https://x/1", at)

    @Test
    fun `reads the bridge's answer, without what can't be opened`() {
        val feed = TeamFeed.decode(
            """{"about":"rios","items":[
            {"kind":"video","title":"Goles","source":"Gol Caracol","url":"https://www.youtube.com/watch?v=aaaaaaaaaaa","at":"2026-12-24T14:00:25.000Z","videoId":"aaaaaaaaaaa"},
            {"kind":"news","title":"Malo","source":"X","url":"javascript:1","at":"2026-12-24T14:00:25.000Z"},
            {"kind":"news","title":"Vuelve","source":"X","url":"https://x/1","at":"2026-12-24T14:00:25.000Z","videoId":"no"}]}""",
        )!!
        assertEquals(listOf("Goles", "Vuelve"), feed.items.map { it.title })
        assertEquals("aaaaaaaaaaa", feed.items[0].clip)
        assertNull(feed.items[1].clip)
        assertNull(TeamFeed.decode("nope"))
    }

    @Test
    fun `says who it's from and how long ago`() {
        assertEquals("El Tiempo · 5 min ago", item("2026-12-24T20:55:00Z").byline(now))
        assertEquals("El Tiempo · 3 h ago", item("2026-12-24T18:00:00Z").byline(now))
        assertEquals("El Tiempo · yesterday", item("2026-12-23T18:00:00Z").byline(now))
        assertEquals("El Tiempo · 4 days ago", item("2026-12-20T18:00:00Z").byline(now))
        assertEquals("El Tiempo", item("?").byline(now))
    }

    @Test
    fun `only Colombia and Ríos have a feed`() {
        assertEquals(listOf("colombia", "rios"), BannerTeam.STARTING.map { TeamFeed.aboutOf(it) })
        assertEquals("colombia", TeamFeed.aboutOf(BannerTeam(BannerTeam.NATIONAL, "Colombia", "208")))
        assertNull(TeamFeed.aboutOf(BannerTeam(BannerTeam.CLUB, "Millonarios", "5484")))
    }
}
