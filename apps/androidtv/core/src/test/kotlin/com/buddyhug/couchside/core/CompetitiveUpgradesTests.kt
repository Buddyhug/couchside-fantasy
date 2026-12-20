package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.BridgeSettings
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.ChatKind
import com.buddyhug.couchside.core.fantasy.ChatMessage
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.LiveRecap
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.PointsChange
import com.buddyhug.couchside.core.fantasy.RootingRadar
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.SpoilerBuffer
import com.buddyhug.couchside.core.fantasy.SpoilerShield
import com.buddyhug.couchside.core.fantasy.StreamGuardian
import com.buddyhug.couchside.core.fantasy.StreamGuardianMode
import com.buddyhug.couchside.core.fantasy.TeamRef
import com.buddyhug.couchside.core.fantasy.TeamSide
import com.buddyhug.couchside.core.fantasy.WinPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class CompetitiveUpgradesTest {
    private val t0 = Instant.parse("2026-12-20T18:30:00Z")

    @Test
    fun `Universal SpoilerBuffer holds matchup scores, games, and plain GroupMe chat until delay elapses`() {
        val buffer = SpoilerBuffer()
        val initial = Fantasy.reduce(FantasyState(), Snapshot.message, t0)
        buffer.record(initial, t0)

        // Initial snapshot is shown immediately (no blank startup).
        assertEquals(initial.matchup?.me?.points, buffer.displayed(initial, delaySec = 35, now = t0).matchup?.me?.points)

        // At t0 + 10s, a TD jumps points +6.0 and a GroupMe user posts "TD!!" without refPlayId.
        val t10 = t0.plusSeconds(10)
        val initialMatchup = initial.matchup!!
        val starter = initialMatchup.me.starters.first()
        val bumpedMatchup = initialMatchup.withPoints(starter.name to starter.points + 6.0)
        val groupMeMsg = ChatMessage(
            id = "gm1",
            leagueId = "L1",
            userId = "groupme:mike",
            userName = "Mike",
            teamName = "Mike",
            text = "BOOM TOUCHDOWN!!",
            wallTime = t10.toString(),
            kind = ChatKind.Text,
            refPlayId = null,
        )
        var updated = Fantasy.reduce(initial, ServerMessage.MatchupChanged(bumpedMatchup), t10)
        updated = Fantasy.reduce(updated, ServerMessage.ChatArrived(groupMeMsg), t10)
        buffer.record(updated, t10)

        // At t0 + 25s (only 15s since TD, delay is 35s): score and GroupMe message stay shielded.
        val shielded = buffer.displayed(updated, delaySec = 35, now = t0.plusSeconds(25))
        assertEquals(initialMatchup.me.points, shielded.matchup!!.me.points, 0.01)
        assertTrue(shielded.chat.none { it.id == "gm1" })
        assertEquals(0, shielded.unreadChat)

        // At t0 + 46s (36s since TD): both release cleanly.
        val released = buffer.displayed(updated, delaySec = 35, now = t0.plusSeconds(46))
        assertEquals(bumpedMatchup.me.points, released.matchup!!.me.points, 0.01)
        assertTrue(released.chat.any { it.id == "gm1" })
        assertEquals(1, released.unreadChat)

        // Snap calibration clamps to 0..180s.
        assertEquals(28, SpoilerShield.calibrateSnap(t0, t0.plusSeconds(28)))
        assertEquals(0, SpoilerShield.calibrateSnap(t0.plusSeconds(5), t0))
        assertEquals(180, SpoilerShield.calibrateSnap(t0, t0.plusSeconds(300)))
    }

    @Test
    fun `SpoilerBuffer hands back the same view while nothing new is released, so the overlay isn't redrawn every second`() {
        val buffer = SpoilerBuffer()
        val initial = Fantasy.reduce(FantasyState(), Snapshot.message, t0)
        buffer.record(initial, t0)
        val first = buffer.displayed(initial, delaySec = 35, now = t0)
        assertSame(first, buffer.displayed(initial, delaySec = 35, now = t0.plusSeconds(1)))
        assertSame(first, buffer.displayed(initial, delaySec = 35, now = t0.plusSeconds(2)))

        // A score arrives: held back, the view is still the same object.
        val t10 = t0.plusSeconds(10)
        val starter = initial.matchup!!.me.starters.first()
        val bumped = Fantasy.reduce(initial, ServerMessage.MatchupChanged(initial.matchup!!.withPoints(starter.name to starter.points + 6.0)), t10)
        buffer.record(bumped, t10)
        val held = buffer.displayed(bumped, delaySec = 35, now = t0.plusSeconds(20))
        assertEquals(first.matchup, held.matchup)
        assertSame(first.matchup, held.matchup)
        assertSame(first.games, held.games)

        // Released: a new view with the new matchup, kept the same from then on.
        val released = buffer.displayed(bumped, delaySec = 35, now = t0.plusSeconds(46))
        assertNotSame(first.matchup, released.matchup)
        assertEquals(starter.points + 6.0, released.matchup!!.me.starters.first().points, 0.01)
        assertSame(released, buffer.displayed(bumped, delaySec = 35, now = t0.plusSeconds(47)))
        assertSame(first.games, released.games)
    }

    @Test
    fun `Smart Director ranks goal-to-go ahead of 1st-and-10 at the 19, supports opponent threats, and enforces cooldown`() {
        val gFar = Game("gFar", 16, home = TeamRef("BUF", "Bills"), away = TeamRef("NYJ", "Jets"), offense = TeamSide.Home, status = GameStatus.Live, down = 1, distance = 10, yardLine = "NYJ 19", redZone = true)
        val gGoal = Game("gGoal", 16, home = TeamRef("KC", "Chiefs"), away = TeamRef("DEN", "Broncos"), offense = TeamSide.Home, status = GameStatus.Live, down = 4, distance = 2, yardLine = "DEN 2", redZone = true)
        val pFar = FantasyPlayer("p1", "Josh Allen", "QB", "QB", "BUF", gameId = "gFar", state = PlayerState.Live)
        val pGoal = FantasyPlayer("p2", "Travis Kelce", "TE", "TE", "KC", gameId = "gGoal", state = PlayerState.Live)
        val oppThreat = FantasyPlayer("o1", "Patrick Mahomes", "QB", "QB", "KC", gameId = "gGoal", state = PlayerState.Live)

        val beforeMatchup = Matchup(
            week = 16,
            status = MatchupStatus.Live,
            me = FantasyTeam("m", "Me", 80.0, 110.0, listOf(pFar, pGoal)),
            opp = FantasyTeam("o", "Opp", 79.0, 108.0, listOf(oppThreat)),
            winChance = 52,
        )
        val matches = listOf(
            ChannelMatch("gFar", "xtream", "1", 1.0, "CBS HD", 0.9),
            ChannelMatch("gGoal", "xtream", "2", 2.0, "FOX HD", 0.9),
        )
        val before = FantasyState(
            matchup = beforeMatchup,
            games = mapOf("gFar" to gFar, "gGoal" to gGoal),
            matches = matches,
        )

        // Both enter red zone on the same tick: Smart Director must pick Kelce on 4th & Goal at the 2!
        val bothRz = before.copy(
            matchup = beforeMatchup.copy(
                me = beforeMatchup.me.copy(roster = listOf(pFar.copy(state = PlayerState.RedZone), pGoal.copy(state = PlayerState.RedZone))),
            ),
        )
        val decision = AlertCenter.evaluate(before, bothRz, gameOnScreen = "other", autoFollow = true, now = t0)
        assertEquals("gGoal", decision.autoTuneGameId)
        val alert = decision.alert!!
        assertTrue(alert.title.contains("Travis Kelce"))
        assertTrue(alert.subtitle.contains("4th & Goal"))

        // Within 45s cooldown, auto-follow does NOT ping-pong; it shows a Watch prompt instead.
        val cooled = AlertCenter.evaluate(before, bothRz, gameOnScreen = "other", autoFollow = true, now = t0.plusSeconds(15), lastAutoTuneAt = t0)
        assertNull(cooled.autoTuneGameId)
        assertEquals("gGoal", cooled.alert?.watchGameId)

        // Opponent red-zone threat triggers when includeOpponents = true.
        val oppRz = before.copy(
            matchup = beforeMatchup.copy(opp = beforeMatchup.opp.copy(roster = listOf(oppThreat.copy(state = PlayerState.RedZone)))),
        )
        assertNull(AlertCenter.evaluate(before, oppRz, gameOnScreen = "other", autoFollow = false, now = t0, includeOpponents = false).alert)
        val oppDecision = AlertCenter.evaluate(before, oppRz, gameOnScreen = "other", autoFollow = false, now = t0, includeOpponents = true)
        val oppAlert = oppDecision.alert
        assertNotNull(oppAlert)
        assertTrue(oppAlert!!.isOpponent)
        assertTrue(oppAlert.title.contains("Patrick Mahomes"))
    }

    @Test
    fun `RootingRadar spots same-team QB vs opponent WR conflicts and defense matchups`() {
        val game = Game("g1", 16, home = TeamRef("CIN", "Bengals"), away = TeamRef("PIT", "Steelers"), status = GameStatus.Live)
        val matchup = Matchup(
            week = 16,
            status = MatchupStatus.Live,
            me = FantasyTeam("m", "Me", 80.0, 110.0, listOf(FantasyPlayer("1", "Joe Burrow", "QB", "QB", "CIN", gameId = "g1", state = PlayerState.Live))),
            opp = FantasyTeam("o", "Opp", 75.0, 105.0, listOf(FantasyPlayer("2", "Ja'Marr Chase", "WR", "WR", "CIN", gameId = "g1", state = PlayerState.Live))),
        )
        val call = RootingRadar.forGame(matchup, game)
        assertNotNull(call)
        assertTrue(call!!.isConflict)
        assertTrue(call.headline.contains("Burrow"))
        assertTrue(call.headline.contains("Chase"))
    }

    @Test
    fun `StreamGuardian detects rebuffer spikes and picks a healthy backup feed`() {
        val guardian = StreamGuardian(rebufferThreshold = 3, windowSec = 60, unhealthyPenaltySec = 600, alertCooldownSec = 45)
        assertFalse(guardian.recordRebuffer("xtream", "101", t0))
        assertFalse(guardian.recordRebuffer("xtream", "101", t0.plusSeconds(10)))
        assertTrue(guardian.recordRebuffer("xtream", "101", t0.plusSeconds(20)))
        // Cooldown prevents spamming on immediate 4th rebuffer.
        assertFalse(guardian.recordRebuffer("xtream", "101", t0.plusSeconds(25)))

        val candidates = listOf(
            ChannelMatch("g1", "xtream", "101", 101.0, "CBS Main", 0.9),
            ChannelMatch("g1", "app", "paramount", null, "Paramount+", 0.8),
            ChannelMatch("g1", "m3u", "4.1", 4.1, "CBS Antenna HD", 0.7),
        )
        val backup = guardian.pickBackup("xtream", SourceKind.XTREAM, "101", candidates, t0.plusSeconds(21))
        assertEquals("4.1", backup?.channelId)

        val ranked = guardian.rankByHealth(candidates, t0.plusSeconds(21))
        assertEquals("paramount", ranked.first().channelId)
        assertEquals("101", ranked.last().channelId)
    }

    @Test
    fun `decodes phone remote commands, builds mid-Sunday LiveRecap, translates need stats, and detects RedZone channels`() {
        val remote = BridgeProtocol.decode("""{"t":"remote","v":1,"action":"tune_game","gameId":"g99"}""") as ServerMessage.RemoteCommand
        assertEquals("tune_game", remote.action)
        assertEquals("g99", remote.gameId)

        val adjust = BridgeProtocol.decode("""{"t":"remote","v":1,"action":"adjust_delay","delayDeltaSec":5}""") as ServerMessage.RemoteCommand
        assertEquals(5, adjust.delayDeltaSec)

        val matchup = Matchup(
            week = 15,
            status = MatchupStatus.Live,
            scoring = "½-PPR Superflex",
            me = FantasyTeam("m", "Me", 85.0, 110.0),
            opp = FantasyTeam("o", "Opp", 90.0, 99.2),
            need = 14.2,
            myRemaining = 25.0,
            winHistory = listOf(
                WinPoint(t0.toString(), 42, "Kickoff"),
                WinPoint(t0.plusSeconds(60).toString(), 61, "Chase +8.5"),
                WinPoint(t0.plusSeconds(120).toString(), 48, "Opp TD"),
            ),
        )
        val recap = LiveRecap.of(
            matchup,
            listOf(PointsChange("p1", "Ja'Marr Chase", "WR", "CIN", mine = true, delta = 8.5, points = 16.0, at = t0)),
        )
        assertNotNull(recap)
        assertEquals(2, recap!!.leadChanges)
        assertEquals(19, recap.biggestSwing?.deltaPct)
        assertEquals("Chase +8.5", recap.biggestSwing?.reason)

        val equiv = FantasyText.needEquivalents(matchup)
        assertNotNull(equiv)
        assertTrue(equiv!!.contains("TD"))
        assertTrue(equiv.contains("rec"))

        assertTrue(FantasyGuide.isRedZoneChannel("NFL RedZone 4K"))
        assertTrue(FantasyGuide.isRedZoneChannel("Red Zone HD"))
        assertFalse(FantasyGuide.isRedZoneChannel("College RedZone"))

        val saved = BridgeSettings(
            autoFollowOpponents = true,
            streamGuardian = StreamGuardianMode.Auto,
            floatingIslandOverApps = true,
        ).toJson()
        val loaded = BridgeSettings.fromJson(saved)
        assertTrue(loaded.autoFollowOpponents)
        assertEquals(StreamGuardianMode.Auto, loaded.streamGuardian)
        assertTrue(loaded.floatingIslandOverApps)
    }
}
