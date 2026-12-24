package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.Availability
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.StarterOutWatch
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class StarterOutTest {
    private val now = Instant.parse("2026-12-27T16:40:00Z")
    private val zone = ZoneId.of("America/New_York")

    private fun p(id: String, name: String, status: String?, slot: String = "WR", state: PlayerState = PlayerState.Pre, pid: String? = null) =
        FantasyPlayer(id = id, name = name, pos = "WR", slot = slot, nflTeam = "CHI", gameId = "gb-chi", state = state, injuryStatus = status, pid = pid)

    private fun team(key: String, name: String, vararg roster: FantasyPlayer, week: Int = 16) =
        FollowedTeam(key, "l", matchup = Matchup(week = week, me = FantasyTeam(key, name, roster = roster.toList()), opp = FantasyTeam("o", "Taco Co", roster = listOf(p("x", "Their Guy", "O")))))

    private fun state(vararg teams: FollowedTeam) = FantasyState(
        teams = teams.toList(),
        games = mapOf("gb-chi" to Game(id = "gb-chi", week = 16, home = TeamRef("CHI", "CHI"), away = TeamRef("GB", "GB"), kickoff = "2026-12-27T18:00:00Z")),
    )

    @Test
    fun `tells of a starter on any followed team once, with the time to swap by`() {
        val watch = StarterOutWatch()
        val state = state(team("a", "Couch Potatoes", p("1", "Fit Guy", "Q")), team("b", "Night Shift", p("2", "DJ Moore", "O")))
        val notice = watch.next(state, now, zone)!!
        assertEquals("DJ Moore is out", notice.alert.title)
        assertEquals("Night Shift · Swap before 1:00 PM in your league's app", notice.alert.subtitle)
        // Not shown yet, so it's still waiting; once shown, it's done.
        assertNotNull(watch.next(state, now, zone))
        watch.shown(notice)
        assertNull(watch.next(state, now, zone))
    }

    @Test
    fun `speaks up again when doubtful becomes out, not when out becomes doubtful`() {
        val watch = StarterOutWatch()
        fun say(status: String?) = watch.next(state(team("a", "Mine", p("1", "DJ Moore", status))), now, zone)?.also(watch::shown)?.alert?.title
        assertNull(say("Q"))
        assertEquals("DJ Moore is doubtful", say("D"))
        assertEquals("DJ Moore is out", say("O"))
        assertNull(say("D"))
        assertNull(say(null))
        assertNull(say("O"))
    }

    @Test
    fun `leaves out the bench, the opponent, and games already started`() {
        val lineup = team("a", "Mine", p("1", "Benched", "O", slot = "BN"), p("2", "Stashed", "IR", slot = "IR"), p("3", "Left Early", "O", state = PlayerState.Live), p("4", "Done", "O", state = PlayerState.Final))
        assertNull(StarterOutWatch().next(state(lineup), now, zone))
    }

    @Test
    fun `one player on two teams is one line, and several players are one alert, out first`() {
        val watch = StarterOutWatch()
        val both = watch.next(state(team("a", "Mine", p("470.p.1", "DJ Moore", "IR", pid = "4983")), team("b", "Night Shift", p("espn.p.9", "D.J. Moore", "O", pid = "4983"))), now, zone)!!
        assertEquals("DJ Moore is on injured reserve", both.alert.title)
        assertEquals("Mine, Night Shift · Swap before 1:00 PM in your league's app", both.alert.subtitle)

        val two = watch.next(state(team("a", "Mine", p("1", "Maybe Man", "D"), p("2", "DJ Moore", "SUSP"))), now, zone)!!
        assertEquals("2 of your starters may not play", two.alert.title)
        assertEquals("DJ Moore (suspended), Maybe Man (doubtful) · Swap before 1:00 PM in your league's app", two.alert.subtitle)
    }

    @Test
    fun `works with an older bridge that sends one matchup, and tells again next week`() {
        val watch = StarterOutWatch()
        fun week(n: Int) = FantasyState(matchup = team("a", "Mine", p("1", "DJ Moore", "O"), week = n).matchup)
        watch.shown(watch.next(week(16), now, zone)!!)
        assertNull(watch.next(week(16), now, zone))
        assertNotNull(watch.next(week(17), now, zone))
    }

    @Test
    fun `reads every site's codes`() {
        for (code in listOf("O", "Out", "IR", "IR-R", "PUP-P", "NFI-R", "NA", "SUSP", "inactive")) assertEquals(Availability.Out, Availability.of(code), code)
        for (code in listOf("D", "Doubtful")) assertEquals(Availability.Doubtful, Availability.of(code), code)
        for (code in listOf(null, "", "Q", "DTD", "P")) assertEquals(Availability.Fine, Availability.of(code), code ?: "null")
    }
}
