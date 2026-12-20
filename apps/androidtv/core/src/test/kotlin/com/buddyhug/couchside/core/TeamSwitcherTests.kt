package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.ChatMessage
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyStore
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Following
import com.buddyhug.couchside.core.fantasy.Play
import com.buddyhug.couchside.core.fantasy.PlayKind
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.TeamSwitcher
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Following several teams (HANDOFF 4.10): the snapshot's teams, teamKey routing, and switching. */
class TeamSwitcherTest {
    private val main = "470.l.10001.t.3"
    private val work = "sleeper:987654.r.4"
    private val now = Snapshot.at

    /** The bridge's snapshot, following a Sleeper team too, whose matchup is the made-up one renamed. */
    private fun twoTeams(): FantasyState {
        val snapshot = Snapshot.message
        val workMatchup = snapshot.matchup!!.let { it.copy(leagueName = "Dynasty", me = it.me.copy(teamName = "Night Shift")) }
        val teams = snapshot.teams + FollowedTeam(work, "sleeper:987654", work, workMatchup)
        return Fantasy.reduce(FantasyState(), snapshot.copy(teams = teams), now)
    }

    @Test
    fun `reads every followed team from the bridge's snapshot`() {
        val teams = Snapshot.message.teams
        assertEquals(listOf(main), teams.map { it.teamKey })
        assertEquals("470.l.10001", teams.single().leagueId)
        assertEquals(85.9, teams.single().matchup!!.me.points)
    }

    @Test
    fun `an older bridge's snapshot, without teams, follows its one team`() {
        val state = Fantasy.reduce(FantasyState(), Snapshot.message.copy(teams = emptyList()), now)
        assertEquals(listOf(main), state.teams.map { it.teamKey })
        assertEquals(state.matchup, state.teams.single().matchup)
    }

    @Test
    fun `reads teamKey on matchup, play, team and error messages`() {
        val matchup = BridgeProtocol.decode("""{"t":"matchup","v":1,"teamKey":"$work","matchup":null}""")
        assertEquals(ServerMessage.MatchupChanged(null, work), matchup)
        val play = BridgeProtocol.decode(
            """{"t":"play","v":1,"play":{"id":"p1","gameId":"g1","wallTime":"2026-12-13T22:41:00Z","kind":"score","side":"me","teamKey":"$work","text":"Stone +6.5"}}""",
        ) as ServerMessage.PlayArrived
        assertEquals(work, play.play.teamKey)
        val team = BridgeProtocol.decode(
            """{"t":"team","v":1,"teamKey":"$work","following":{"leagueId":"sleeper:987654","teamId":"$work"},"chat":{"recent":[]},"presence":[]}""",
        )
        assertEquals(ServerMessage.TeamSelected(Following("sleeper:987654", work)), team)
        assertEquals(
            ServerMessage.Error("yahoo_unavailable", "Out", work),
            BridgeProtocol.decode("""{"t":"error","v":1,"code":"yahoo_unavailable","message":"Out","teamKey":"$work"}"""),
        )
    }

    @Test
    fun `hello says the app reads teamKey, and team select names the team`() {
        val hello = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.hello("1.0")) as JsonObject
        assertEquals("true", hello["teams"]!!.jsonPrimitive.content)
        val select = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.teamSelect(work)) as JsonObject
        assertEquals("team.select", select["t"]!!.jsonPrimitive.content)
        assertEquals(work, select["teamKey"]!!.jsonPrimitive.content)
    }

    @Test
    fun `another team's matchup updates the switcher, not the panel`() {
        val state = twoTeams()
        val moved = state.team(work)!!.matchup!!.withPoints("Avery Stone" to 30.0)
        val after = Fantasy.reduce(state, ServerMessage.MatchupChanged(moved, work), now)
        assertSame(state.matchup, after.matchup)
        assertEquals(moved, after.team(work)!!.matchup)
        assertTrue(after.changes.isEmpty())
    }

    @Test
    fun `the active team's matchup updates the panel and its card`() {
        val state = twoTeams()
        val moved = state.matchup!!.withPoints("Avery Stone" to 30.0)
        val after = Fantasy.reduce(state, ServerMessage.MatchupChanged(moved, main), now)
        assertEquals(moved, after.matchup)
        assertEquals(moved, after.team(main)!!.matchup)
        assertFalse(after.changes.isEmpty())
    }

    @Test
    fun `switching shows the other team at once, and the bridge's answer brings its chat`() {
        val store = FantasyStore { now }
        store.apply(twoTeams().let { Snapshot.message.copy(teams = it.teams) })
        assertTrue(store.switchTeam(work))
        val state = store.state.value
        assertEquals(Following("sleeper:987654", work), state.following)
        assertEquals("Night Shift", state.matchup!!.me.teamName)
        assertTrue(state.chat.isEmpty())
        assertFalse(store.switchTeam(work))
        assertFalse(store.switchTeam("470.l.99999.t.1"))

        val hi = chat("c1", "sleeper:987654", "Hi night shift")
        store.apply(ServerMessage.TeamSelected(Following("sleeper:987654", work), listOf(hi)))
        assertEquals(listOf(hi), store.state.value.chat)
    }

    @Test
    fun `chat from another followed league counts on the switcher until the TV switches to it`() {
        var state = twoTeams()
        state = Fantasy.reduce(state, ServerMessage.ChatArrived(chat("c1", "sleeper:987654", "psst")), now)
        state = Fantasy.reduce(state, ServerMessage.ChatArrived(chat("c2", "sleeper:987654", "psst again")), now)
        assertTrue(state.chat.none { it.id == "c1" })
        assertEquals(0, state.unreadChat)
        assertEquals(2, TeamSwitcher.unread(state, state.team(work)!!))
        assertEquals(0, TeamSwitcher.unread(state, state.team(main)!!))
        state = Fantasy.switchTeam(state, work)
        assertEquals(0, TeamSwitcher.unread(state, state.team(work)!!))
    }

    @Test
    fun `another team's problem leaves the panel alone`() {
        val state = Fantasy.reduce(twoTeams(), ServerMessage.Error("yahoo_unavailable", "Out", work), now)
        assertNull(state.problem)
        assertEquals("yahoo_unavailable", Fantasy.reduce(twoTeams(), ServerMessage.Error("yahoo_unavailable", "Out", main), now).problem?.code)
    }

    @Test
    fun `the switcher's cards, steps and alert labels`() {
        val state = twoTeams()
        val sleeper = state.team(work)!!
        assertEquals("Sleeper", TeamSwitcher.provider(sleeper))
        assertEquals("Yahoo", TeamSwitcher.provider(state.team(main)!!))
        assertEquals("Night Shift", TeamSwitcher.name(sleeper))
        assertEquals("Sleeper · Dynasty", TeamSwitcher.header(sleeper))
        assertEquals("85.9 – 79.4", TeamSwitcher.score(sleeper))
        assertTrue(TeamSwitcher.leading(sleeper))
        assertEquals("No matchup", TeamSwitcher.score(sleeper.copy(matchup = null)))

        assertEquals(work, TeamSwitcher.step(state, 1))
        assertEquals(work, TeamSwitcher.step(state, -1))
        assertNull(TeamSwitcher.step(Fantasy.reduce(FantasyState(), Snapshot.message, now), 1))

        val play = Play("p1", "g1", now.toString(), PlayKind.Score, teamKey = work, text = "Stone +6.5")
        assertEquals("Night Shift", TeamSwitcher.alertLabel(state, play))
        assertNull(TeamSwitcher.alertLabel(state, play.copy(teamKey = main)))
        assertNull(TeamSwitcher.alertLabel(state, play.copy(teamKey = null)))
    }

    private fun chat(id: String, leagueId: String, text: String) =
        ChatMessage(id = id, leagueId = leagueId, userId = "u", userName = "U", text = text, wallTime = now.toString())
}

class OtherTeamAlertsTest {
    private val work = "sleeper:987654.r.4"
    private val now = Snapshot.at

    private fun twoTeams(): com.buddyhug.couchside.core.fantasy.FantasyState {
        val snapshot = Snapshot.message
        val workMatchup = snapshot.matchup!!.let { it.copy(leagueName = "Dynasty", me = it.me.copy(teamName = "Night Shift")) }
        val teams = snapshot.teams + FollowedTeam(work, "sleeper:987654", work, workMatchup)
        return Fantasy.reduce(com.buddyhug.couchside.core.fantasy.FantasyState(), snapshot.copy(teams = teams), now)
    }

    @Test
    fun `labels a score for another followed team with that team`() {
        val before = twoTeams()
        val starter = before.team(work)!!.matchup!!.me.starters.first()
        val moved = before.team(work)!!.matchup!!.withPoints(starter.name to starter.points + 6.5)
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(moved, work), now)
        val alert = com.buddyhug.couchside.core.fantasy.AlertCenter.otherTeams(before, after, now)!!
        assertTrue(alert.title.startsWith("Night Shift: ${starter.name}"))
        assertEquals("+6.5", alert.badge)
    }

    @Test
    fun `says nothing for the active team, a switch, or a first snapshot`() {
        val before = twoTeams()
        val moved = before.matchup!!.withPoints(before.matchup!!.me.starters.first().let { it.name to it.points + 6.5 })
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(moved, "470.l.10001.t.3"), now)
        assertNull(com.buddyhug.couchside.core.fantasy.AlertCenter.otherTeams(before, after, now))
        assertNull(com.buddyhug.couchside.core.fantasy.AlertCenter.otherTeams(null, after, now))
        assertNull(com.buddyhug.couchside.core.fantasy.AlertCenter.otherTeams(before, Fantasy.switchTeam(before, work), now))
    }
}

class TeamSpoilerShieldTest {
    @Test
    fun `holds another team's score back by the stream delay too`() {
        val work = "sleeper:987654.r.4"
        val t0 = Snapshot.at
        val snapshot = Snapshot.message
        val teams = snapshot.teams + FollowedTeam(work, "sleeper:987654", work, snapshot.matchup)
        val before = Fantasy.reduce(com.buddyhug.couchside.core.fantasy.FantasyState(), snapshot.copy(teams = teams), t0)
        val buffer = com.buddyhug.couchside.core.fantasy.SpoilerBuffer()
        buffer.record(before, t0)
        val starter = snapshot.matchup!!.me.starters.first()
        val moved = before.team(work)!!.matchup!!.withPoints(starter.name to starter.points + 6.0)
        val after = Fantasy.reduce(before, ServerMessage.MatchupChanged(moved, work), t0.plusSeconds(10))
        buffer.record(after, t0.plusSeconds(10))
        val held = buffer.displayed(after, delaySec = 35, now = t0.plusSeconds(20))
        assertEquals(starter.points, held.team(work)!!.matchup!!.me.player(starter.name).points, 0.01)
        val shown = buffer.displayed(after, delaySec = 35, now = t0.plusSeconds(50))
        assertEquals(starter.points + 6.0, shown.team(work)!!.matchup!!.me.player(starter.name).points, 0.01)
    }
}

class IslandTeamFocusTest {
    @Test
    fun `left opens the island, focuses an open one with several teams, then closes it`() {
        assertEquals(TeamSwitcher.IslandLeft.Open, TeamSwitcher.islandLeft(open = false, focused = false, teamCount = 3))
        assertEquals(TeamSwitcher.IslandLeft.Focus, TeamSwitcher.islandLeft(open = true, focused = false, teamCount = 3))
        assertEquals(TeamSwitcher.IslandLeft.Close, TeamSwitcher.islandLeft(open = true, focused = true, teamCount = 3))
    }

    @Test
    fun `with one team, left opens and closes as before`() {
        assertEquals(TeamSwitcher.IslandLeft.Open, TeamSwitcher.islandLeft(open = false, focused = false, teamCount = 1))
        assertEquals(TeamSwitcher.IslandLeft.Close, TeamSwitcher.islandLeft(open = true, focused = false, teamCount = 1))
    }

    @Test
    fun `up and down step through teams, anything else ends the focus`() {
        assertEquals(-1, TeamSwitcher.islandStep(up = true, down = false))
        assertEquals(1, TeamSwitcher.islandStep(up = false, down = true))
        assertNull(TeamSwitcher.islandStep(up = false, down = false))
    }
}

class CycleTeamsTest {
    private val now = Snapshot.at

    private fun quiet(m: com.buddyhug.couchside.core.fantasy.Matchup) = m.copy(
        me = m.me.copy(roster = m.me.roster.map { it.copy(state = com.buddyhug.couchside.core.fantasy.PlayerState.Pre) }),
        opp = m.opp.copy(roster = m.opp.roster.map { it.copy(state = com.buddyhug.couchside.core.fantasy.PlayerState.Pre) }),
    )

    private fun teams(vararg live: Boolean): com.buddyhug.couchside.core.fantasy.FantasyState {
        val snapshot = Snapshot.message
        val main = snapshot.teams.single().let { if (live[0]) it else it.copy(matchup = quiet(it.matchup!!)) }
        val others = live.drop(1).mapIndexed { i, on ->
            val m = if (on) snapshot.matchup!! else quiet(snapshot.matchup!!)
            FollowedTeam("sleeper:$i.r.1", "sleeper:$i", "sleeper:$i.r.1", m)
        }
        return Fantasy.reduce(com.buddyhug.couchside.core.fantasy.FantasyState(), snapshot.copy(teams = listOf(main) + others), now)
    }

    @Test
    fun `moves on to the next team that's playing, going round`() {
        assertTrue(TeamSwitcher.isLive(Snapshot.message.teams.single()))
        // main (live), sleeper:0 (quiet), sleeper:1 (live)
        val state = teams(true, false, true)
        assertEquals("sleeper:1.r.1", TeamSwitcher.nextLive(state))
        assertEquals("470.l.10001.t.3", TeamSwitcher.nextLive(Fantasy.switchTeam(state, "sleeper:1.r.1")))
    }

    @Test
    fun `stays put unless two or more teams are playing`() {
        assertNull(TeamSwitcher.nextLive(teams(true, false, false)))
        assertNull(TeamSwitcher.nextLive(teams(false, false, false)))
        assertNull(TeamSwitcher.nextLive(teams(true)))
    }

    @Test
    fun `is off unless turned on`() {
        assertFalse(com.buddyhug.couchside.core.fantasy.BridgeSettings().cycleTeams)
        assertEquals("ON", TeamSwitcher.cycleToggle(true, now).badge)
    }
}
