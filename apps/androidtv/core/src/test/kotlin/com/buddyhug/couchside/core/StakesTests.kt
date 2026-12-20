package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Following
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.PointsChange
import com.buddyhug.couchside.core.fantasy.Stakes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** HANDOFF 4.10: one play, every followed team's side of it, each by its own league's scoring. */
class StakesTest {
    private val t0 = Instant.parse("2026-12-13T18:30:00Z")
    private val home = "470.l.10001.t.3"
    private val work = "sleeper:987654.r.4"

    // Ja'Marr Chase is yours at home (Yahoo id) and your opponent's at work (Sleeper id):
    // the same player, matched by name and NFL team.
    private fun chase(id: String, pts: Double) = FantasyPlayer(id, "Ja'Marr Chase", "WR", "WR", "CIN", gameId = "g1", points = pts, state = PlayerState.Live)

    private fun homeMatchup(pts: Double) = Matchup(
        week = 15, status = MatchupStatus.Live,
        me = FantasyTeam("t3", "Saquon Dis", 80.0, 110.0, listOf(chase("y1", pts))),
        opp = FantasyTeam("t4", "Rival", 70.0, 100.0, emptyList()),
    )

    private fun workMatchup(pts: Double) = Matchup(
        week = 15, status = MatchupStatus.Live,
        me = FantasyTeam("r4", "Night Shift", 60.0, 90.0, emptyList()),
        opp = FantasyTeam("r5", "Boss", 65.0, 95.0, listOf(chase("s1", pts))),
    )

    private fun state(homePts: Double, workPts: Double, changes: List<PointsChange> = emptyList()) = FantasyState(
        following = Following("470.l.10001", home),
        matchup = homeMatchup(homePts),
        teams = listOf(FollowedTeam(home, "470.l.10001", home, homeMatchup(homePts)), FollowedTeam(work, "sleeper:987654", work, workMatchup(workPts))),
        changes = changes,
    )

    @Test
    fun `an alert shows both sides once both leagues have scored the play`() {
        val stakes = Stakes()
        val s0 = state(10.0, 8.0)
        // Yahoo answers first: only one side so far.
        val change = PointsChange("y1", "Ja'Marr Chase", "WR", "CIN", mine = true, delta = 6.6, points = 16.6, at = t0)
        val s1 = state(16.6, 8.0, listOf(change))
        stakes.record(s0, s1, t0)
        val first = AlertCenter.evaluate(s0, s1, gameOnScreen = null, autoFollow = false, now = t0, stakes = stakes).alert!!
        assertEquals("+6.6", first.badge)
        assertTrue("Saquon Dis" !in first.subtitle)

        // Sleeper, 20 seconds later, scores the same play by its own rules.
        val t1 = t0.plusSeconds(20)
        val s2 = state(16.6, 14.0, listOf(change))
        stakes.record(s1, s2, t1)
        assertNull(AlertCenter.evaluate(s1, s2, gameOnScreen = null, autoFollow = false, now = t1, stakes = stakes).alert)
        val both = AlertCenter.otherTeams(s1, s2, t1, stakes)!!
        assertEquals("+6.6 Saquon Dis · −6.0 Night Shift", both.subtitle)
        assertEquals("−6.0", both.badge)
    }

    @Test
    fun `forgets a side after the window`() {
        val stakes = Stakes()
        stakes.record(state(10.0, 8.0), state(16.6, 8.0), t0)
        val late = t0.plusSeconds(Stakes.WINDOW_SEC + 5)
        stakes.record(state(16.6, 8.0), state(16.6, 14.0), late)
        assertNull(stakes.line(chase("s1", 14.0), late))
        // Without a second side, another team's opponent scoring isn't an alert.
        assertNull(AlertCenter.otherTeams(state(16.6, 8.0), state(16.6, 14.0), late, stakes))
    }

    @Test
    fun `ignores the first snapshot and a switch to another week`() {
        val stakes = Stakes()
        stakes.record(null, state(10.0, 8.0), t0)
        assertTrue(stakes.of(chase("y1", 10.0), t0).isEmpty())
        val nextWeek = state(16.6, 8.0).let { it.copy(teams = it.teams.map { t -> t.copy(matchup = t.matchup!!.copy(week = 16)) }) }
        stakes.record(state(10.0, 8.0), nextWeek, t0)
        assertTrue(stakes.of(chase("y1", 16.6), t0).isEmpty())
    }
}

class PlayerKeyTest {
    private fun player(id: String, name: String, team: String, pid: String?) =
        com.buddyhug.couchside.core.fantasy.FantasyPlayer(id, name, "RB", "RB", team, pid = pid)

    @Test
    fun `matches by the bridge's crosswalk id when both have one, even if the names differ`() {
        val yahoo = player("470.p.35552", "Kenneth Walker III", "SEA", "8151")
        val sleeper = player("sleeper.p.8151", "Kenneth Walker", "SEA", "8151")
        assertEquals(Stakes.playerKey(yahoo), Stakes.playerKey(sleeper))
        // Same name and team, but the crosswalk says they're two players.
        assertTrue(Stakes.playerKey(player("a", "Josh Allen", "BUF", "4984")) != Stakes.playerKey(player("b", "Josh Allen", "BUF", "9999")))
    }

    @Test
    fun `falls back to name and team without one`() {
        assertEquals(Stakes.playerKey(player("a", "Ja'Marr Chase", "CIN", null)), Stakes.playerKey(player("b", "ja'marr chase ", "cin", null)))
    }
}
