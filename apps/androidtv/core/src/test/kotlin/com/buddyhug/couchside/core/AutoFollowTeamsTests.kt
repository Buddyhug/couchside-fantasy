package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Following
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.TeamRef
import com.buddyhug.couchside.core.fantasy.TeamSide
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** HANDOFF 4.10: auto-follow prefers the active team's players, then your other teams', then opponents'. */
class AutoFollowTeamsTest {
    private val t0 = Instant.parse("2026-12-13T18:30:00Z")
    private val home = "470.l.10001.t.3"
    private val work = "sleeper:987654.r.4"

    // The other team's drive is the more urgent one (4th & goal at the 2), so only the tier
    // can put the active team's first.
    private val gActive = Game("gA", 15, home = TeamRef("BUF", "Bills"), away = TeamRef("NYJ", "Jets"), offense = TeamSide.Home, status = GameStatus.Live, down = 1, distance = 10, yardLine = "NYJ 19", redZone = true)
    private val gWork = Game("gW", 15, home = TeamRef("KC", "Chiefs"), away = TeamRef("DEN", "Broncos"), offense = TeamSide.Home, status = GameStatus.Live, down = 4, distance = 2, yardLine = "DEN 2", redZone = true)
    private val gOpp = Game("gO", 15, home = TeamRef("DET", "Lions"), away = TeamRef("GB", "Packers"), offense = TeamSide.Home, status = GameStatus.Live, down = 4, distance = 1, yardLine = "GB 1", redZone = true)

    private val allen = FantasyPlayer("p1", "Josh Allen", "QB", "QB", "BUF", gameId = "gA", state = PlayerState.Live)
    private val kelce = FantasyPlayer("p2", "Travis Kelce", "TE", "TE", "KC", gameId = "gW", state = PlayerState.Live)
    private val goff = FantasyPlayer("o1", "Jared Goff", "QB", "QB", "DET", gameId = "gO", state = PlayerState.Live)

    private fun matchup(me: String, player: FantasyPlayer, opp: FantasyPlayer? = null) = Matchup(
        week = 15,
        status = MatchupStatus.Live,
        me = FantasyTeam(me, me, 80.0, 110.0, listOf(player)),
        opp = FantasyTeam("$me-opp", "Opp", 79.0, 108.0, listOfNotNull(opp)),
        winChance = 52,
    )

    private fun state(active: Matchup, other: Matchup) = FantasyState(
        following = Following("470.l.10001", home),
        matchup = active,
        teams = listOf(FollowedTeam(home, "470.l.10001", home, active), FollowedTeam(work, "sleeper:987654", work, other)),
        games = mapOf("gA" to gActive, "gW" to gWork, "gO" to gOpp),
        matches = listOf(
            ChannelMatch("gA", "xtream", "1", 1.0, "CBS HD", 0.9),
            ChannelMatch("gW", "xtream", "2", 2.0, "FOX HD", 0.9),
            ChannelMatch("gO", "xtream", "3", 3.0, "NBC HD", 0.9),
        ),
    )

    private val activeBefore = matchup(home, allen, goff)
    private val workBefore = matchup(work, kelce).copy(me = FantasyTeam(work, "Night Shift", 60.0, 90.0, listOf(kelce)))
    private val before = state(activeBefore, workBefore)
    private val workInRz = workBefore.copy(me = workBefore.me.copy(roster = listOf(kelce.copy(state = PlayerState.RedZone))))

    @Test
    fun `auto-follows another followed team's starter, labeled with that team`() {
        val after = state(activeBefore, workInRz)
        val decision = AlertCenter.evaluate(before, after, gameOnScreen = "gA", autoFollow = true, now = t0)
        assertEquals("gW", decision.autoTuneGameId)
        assertEquals("Auto-followed: Night Shift: Travis Kelce in the red zone", decision.alert!!.title)

        val prompt = AlertCenter.evaluate(before, after, gameOnScreen = "gA", autoFollow = false, now = t0)
        assertNull(prompt.autoTuneGameId)
        assertEquals("Night Shift: Travis Kelce is in the red zone", prompt.alert!!.title)
        assertEquals("gW", prompt.alert!!.watchGameId)
    }

    @Test
    fun `prefers the active team's starter even when the other drive is more urgent`() {
        val activeInRz = activeBefore.copy(me = activeBefore.me.copy(roster = listOf(allen.copy(state = PlayerState.RedZone))))
        val decision = AlertCenter.evaluate(before, state(activeInRz, workInRz), gameOnScreen = "other", autoFollow = true, now = t0)
        assertEquals("gA", decision.autoTuneGameId)
        assertTrue(decision.alert!!.title.contains("Josh Allen"))
    }

    @Test
    fun `prefers your other team's starter over the active team's opponent`() {
        val oppInRz = activeBefore.copy(opp = activeBefore.opp.copy(roster = listOf(goff.copy(state = PlayerState.RedZone))))
        val decision = AlertCenter.evaluate(before, state(oppInRz, workInRz), gameOnScreen = "other", autoFollow = true, now = t0, includeOpponents = true)
        assertEquals("gW", decision.autoTuneGameId)

        val oppOnly = AlertCenter.evaluate(before, state(oppInRz, workBefore), gameOnScreen = "other", autoFollow = true, now = t0, includeOpponents = true)
        assertEquals("gO", oppOnly.autoTuneGameId)
    }

    @Test
    fun `says nothing about other teams right after a switch`() {
        val switched = state(workInRz, activeBefore).copy(
            following = Following("sleeper:987654", work),
            teams = listOf(FollowedTeam(home, "470.l.10001", home, activeBefore), FollowedTeam(work, "sleeper:987654", work, workInRz)),
        )
        assertNull(AlertCenter.evaluate(before, switched, gameOnScreen = "gA", autoFollow = true, now = t0).alert)
    }
}
