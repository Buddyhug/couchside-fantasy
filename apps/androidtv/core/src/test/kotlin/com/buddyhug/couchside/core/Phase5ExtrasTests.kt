package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.LeagueStandings
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.MondayRecap
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.RecapOutcome
import com.buddyhug.couchside.core.fantasy.SideBetsFeed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class Phase5ExtrasTest {
    private val at = Instant.parse("2026-12-21T14:00:00Z")

    private fun matchup(status: MatchupStatus, mePts: Double, oppPts: Double, roster: List<FantasyPlayer>) = Matchup(
        week = 15,
        status = status,
        leagueName = "Main League",
        me = FantasyTeam("t1", "Couch Potatoes", mePts, mePts, roster),
        opp = FantasyTeam("t2", "Taco Co", oppPts, oppPts, emptyList()),
    )

    @Test
    fun `builds Monday Recap with MVP, Dud, and Bench Regret only when matchup is final`() {
        val roster = listOf(
            FantasyPlayer("1", "Ja'Marr Chase", "WR", "WR", "CIN", points = 28.4, state = PlayerState.Final),
            FantasyPlayer("2", "Cold Receiver", "WR", "WR", "NYJ", points = 2.1, state = PlayerState.Final),
            FantasyPlayer("3", "Bench Hero", "WR", "BN", "KC", points = 19.6, state = PlayerState.Final),
        )
        assertNull(MondayRecap.of(matchup(MatchupStatus.Live, 110.0, 95.0, roster)))

        val recap = MondayRecap.of(matchup(MatchupStatus.Final, 112.5, 98.3, roster))
        assertNotNull(recap)
        assertEquals(RecapOutcome.Won, recap!!.outcome)
        assertTrue(recap.headline.contains("14.2"))
        assertEquals("Ja'Marr Chase", recap.mvp?.name)
        assertEquals("Cold Receiver", recap.dud?.name)
        assertEquals("Bench Hero", recap.benchRegret?.benchPlayer?.name)
        assertEquals(17.5, recap.benchRegret?.extraPoints ?: 0.0, 0.05)
    }

    @Test
    fun `flags pregame inactive starters and ignores healthy or bench players`() {
        val roster = listOf(
            FantasyPlayer("1", "Healthy QB", "QB", "QB", "KC", state = PlayerState.Pre, injuryStatus = "Q"),
            FantasyPlayer("2", "Hurt WR", "WR", "WR", "CIN", state = PlayerState.Pre, injuryStatus = "O"),
            FantasyPlayer("3", "Hurt Bench", "RB", "BN", "BUF", state = PlayerState.Pre, injuryStatus = "IR"),
        )
        val alert = AlertCenter.inactivesAlert(matchup(MatchupStatus.Pre, 0.0, 0.0, roster), at)
        assertNotNull(alert)
        assertTrue(alert!!.subtitle.contains("Hurt WR (O)"))
        assertTrue(!alert.subtitle.contains("Hurt Bench"))

        val clean = AlertCenter.inactivesAlert(matchup(MatchupStatus.Pre, 0.0, 0.0, listOf(roster[0], roster[2])), at)
        assertNull(clean)
    }

    @Test
    fun `decodes SideBetsFeed and LeagueStandings isDemo flag`() {
        val feed = SideBetsFeed.fromJson(
            """{"bets":[{"id":"b1","title":"Highest Flex wins","stakes":"Wings","proposer":"David","opponent":"Mike","status":"accepted","winner":""}]}""",
        )
        assertEquals(1, feed.bets.size)
        assertEquals("Wings", feed.bets.first().stakes)
        assertEquals("accepted", feed.bets.first().status)

        val demo = LeagueStandings.fromJson("""{"leagueId":"demo","leagueName":"Demo","week":14,"playoffTeams":4,"isDemo":true,"standings":[]}""")
        assertTrue(demo!!.isDemo)

        val live = LeagueStandings.fromJson("""{"leagueId":"470.l.1","leagueName":"Live","week":14,"playoffTeams":4,"isDemo":false,"standings":[]}""")
        assertFalse(live!!.isDemo)
    }
}
