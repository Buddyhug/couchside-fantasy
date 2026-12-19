package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.BridgeSettings
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.ServerMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class AlertCenterTest {
    private val at = Instant.parse("2026-12-13T22:45:00Z")

    private fun baseState(): FantasyState {
        val snap = Snapshot.message
        val state = Fantasy.reduce(FantasyState(), snap, at)
        val match = ChannelMatch("990011", "xtream", "104", 104.0, "CBS HD", 0.83)
        return Fantasy.reduce(state, ServerMessage.MatchesChanged(listOf(match)), at)
    }

    @Test
    fun `fires a red-zone alert with Watch when my starter enters the red zone on another game`() {
        val before = baseState()
        val lane = before.matchup!!.me.starters.first { it.gameId == "990011" }
        val updatedMatchup = before.matchup!!.copy(
            me = before.matchup!!.me.copy(
                roster = before.matchup!!.me.roster.map {
                    if (it.id == lane.id) it.copy(state = PlayerState.RedZone) else it
                },
            ),
        )
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(updatedMatchup), at)

        val decision = AlertCenter.evaluate(before, after, gameOnScreen = "other-game", autoFollow = false, now = at)
        assertNotNull(decision.alert)
        assertTrue(decision.alert!!.isRedZone)
        assertEquals("990011", decision.alert!!.watchGameId)
        assertNull(decision.autoTuneGameId)
        assertTrue(decision.alert!!.title.contains(lane.name))

        // No duplicate alert on the next identical tick.
        val repeat = AlertCenter.evaluate(after, after, gameOnScreen = "other-game", autoFollow = false, now = at.plusSeconds(5))
        assertNull(repeat.alert)
    }

    @Test
    fun `auto-follows when enabled and the red-zone game has a playable match`() {
        val before = baseState()
        val lane = before.matchup!!.me.starters.first { it.gameId == "990011" }
        val updatedMatchup = before.matchup!!.copy(
            me = before.matchup!!.me.copy(
                roster = before.matchup!!.me.roster.map {
                    if (it.id == lane.id) it.copy(state = PlayerState.RedZone) else it
                },
            ),
        )
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(updatedMatchup), at)

        val decision = AlertCenter.evaluate(before, after, gameOnScreen = "other-game", autoFollow = true, now = at)
        assertEquals("990011", decision.autoTuneGameId)
        assertNull(decision.alert?.watchGameId)
        assertTrue(decision.alert!!.title.startsWith("Auto-followed:"))

        // Does not auto-tune if already watching that game.
        val alreadyOn = AlertCenter.evaluate(before, after, gameOnScreen = "990011", autoFollow = true, now = at)
        assertNull(alreadyOn.autoTuneGameId)
        assertNull(alreadyOn.alert?.watchGameId)
        assertTrue(alreadyOn.alert!!.subtitle.contains("on screen now"))
    }

    @Test
    fun `fires a score toast on a big points jump`() {
        val before = baseState()
        val starter = before.matchup!!.me.starters.first()
        val afterMatchup = before.matchup!!.withPoints(starter.name to starter.points + 6.5)
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(afterMatchup), at)

        val decision = AlertCenter.evaluate(before, after, gameOnScreen = starter.gameId, autoFollow = false, now = at)
        assertNotNull(decision.alert)
        assertEquals("+6.5", decision.alert!!.badge)
        assertFalse(decision.alert!!.isOpponent)
        assertFalse(decision.alert!!.isRedZone)
    }

    @Test
    fun `persists autoFollow in BridgeSettings`() {
        val saved = BridgeSettings(autoFollow = true).toJson()
        assertTrue(BridgeSettings.fromJson(saved).autoFollow)
        assertFalse(BridgeSettings.fromJson("{}").autoFollow)
    }
}
