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
        val matchup = before.matchup!!
        val lane = matchup.me.starters.first { it.gameId == "990011" }
        val updatedMatchup = matchup.copy(
            me = matchup.me.copy(
                roster = matchup.me.roster.map {
                    if (it.id == lane.id) it.copy(state = PlayerState.RedZone) else it
                },
            ),
        )
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(updatedMatchup), at)

        val decision = AlertCenter.evaluate(before, after, gameOnScreen = "other-game", autoFollow = false, now = at)
        val alert = decision.alert
        assertNotNull(alert)
        assertTrue(alert!!.isRedZone)
        assertEquals("990011", alert.watchGameId)
        assertNull(decision.autoTuneGameId)
        assertTrue(alert.title.contains(lane.name))

        // No duplicate alert on the next identical tick.
        val repeat = AlertCenter.evaluate(after, after, gameOnScreen = "other-game", autoFollow = false, now = at.plusSeconds(5))
        assertNull(repeat.alert)
    }

    @Test
    fun `auto-follows when enabled and the red-zone game has a playable match`() {
        val before = baseState()
        val matchup = before.matchup!!
        val lane = matchup.me.starters.first { it.gameId == "990011" }
        val updatedMatchup = matchup.copy(
            me = matchup.me.copy(
                roster = matchup.me.roster.map {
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
        val matchup = before.matchup!!
        val starter = matchup.me.starters.first()
        val afterMatchup = matchup.withPoints(starter.name to starter.points + 6.5)
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(afterMatchup), at)

        val decision = AlertCenter.evaluate(before, after, gameOnScreen = starter.gameId, autoFollow = false, now = at)
        val alert = decision.alert
        assertNotNull(alert)
        assertEquals("+6.5", alert!!.badge)
        assertFalse(alert.isOpponent)
        assertFalse(alert.isRedZone)
    }

    @Test
    fun `a score in the same update as a red-zone drive still reaches the score card`() {
        val before = baseState()
        val matchup = before.matchup!!
        val scorer = matchup.me.starters.first()
        val lane = matchup.me.starters.first { it.gameId == "990011" && it.id != scorer.id }
        val scored = matchup.withPoints(scorer.name to scorer.points + 6.0)
        val both = scored.copy(
            me = scored.me.copy(roster = scored.me.roster.map { if (it.id == lane.id) it.copy(state = PlayerState.RedZone) else it }),
        )
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(both), at)

        // The player's toast shows the drive first...
        assertTrue(AlertCenter.evaluate(before, after, gameOnScreen = null, autoFollow = false, now = at).alert!!.isRedZone)
        // ...but the score is still there for the score card to find.
        val score = AlertCenter.scoringPlay(before, after, gameOnScreen = null, now = at)
        assertNotNull(score)
        assertEquals("+6.0", score!!.badge)
        assertTrue(score.id.startsWith("score-"))
        assertNull(AlertCenter.scoringPlay(after, after, gameOnScreen = null, now = at))
        assertNull(AlertCenter.scoringPlay(null, after, gameOnScreen = null, now = at))
    }

    @Test
    fun `persists autoFollow in BridgeSettings`() {
        val saved = BridgeSettings(autoFollow = true).toJson()
        assertTrue(BridgeSettings.fromJson(saved).autoFollow)
        assertFalse(BridgeSettings.fromJson("{}").autoFollow)
    }
}

class RedZonePopupTest {
    private val at = Instant.parse("2026-12-13T22:45:00Z")

    private fun states(): Pair<FantasyState, FantasyState> {
        val state = Fantasy.reduce(FantasyState(), Snapshot.message, at)
        val match = ChannelMatch("990011", "xtream", "104", 104.0, "CBS HD", 0.83)
        val before = Fantasy.reduce(state, ServerMessage.MatchesChanged(listOf(match)), at)
        val matchup = before.matchup!!
        val lane = matchup.me.starters.first { it.gameId == "990011" }
        val hot = matchup.copy(
            me = matchup.me.copy(roster = matchup.me.roster.map { if (it.id == lane.id) it.copy(state = PlayerState.RedZone) else it }),
        )
        return before to Fantasy.reduce(before, ServerMessage.MatchupChanged(hot), at)
    }

    @Test
    fun `a starter entering the red zone makes a card that watches that game`() {
        val (before, after) = states()
        val card = com.buddyhug.couchside.core.fantasy.RedZonePopup.detect(before, after, at)
        assertNotNull(card)
        assertEquals("990011", card!!.watchGameId)
        assertTrue(card.isRedZone)
        assertEquals(com.buddyhug.couchside.core.fantasy.RedZonePopup.SHOW_MS, card.durationMs)
    }

    @Test
    fun `no card for the same state twice, for the first state, or for a score`() {
        val (before, after) = states()
        assertNull(com.buddyhug.couchside.core.fantasy.RedZonePopup.detect(after, after, at))
        assertNull(com.buddyhug.couchside.core.fantasy.RedZonePopup.detect(null, after, at))
        assertNull(com.buddyhug.couchside.core.fantasy.RedZonePopup.detect(before, before, at))
    }

    @Test
    fun `says why Watch can't work`() {
        val (_, after) = states()
        assertEquals("That channel isn't in your TV's sources", com.buddyhug.couchside.core.fantasy.RedZonePopup.noChannel(after, "no-such-game"))
    }
}
