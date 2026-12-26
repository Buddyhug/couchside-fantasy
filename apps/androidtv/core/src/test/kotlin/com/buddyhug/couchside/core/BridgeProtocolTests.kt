package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyStore
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.Following
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PairRequest
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.ScoresDelayed
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.TeamSide
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** The bridge's own snapshot of the made-up matchup (bridge/test/fixtures/protocol), which its tests write. */
object Snapshot {
    val text: String get() = Fixture.text("protocol/snapshot.json")
    val message: ServerMessage.Snapshot get() = BridgeProtocol.decode(text) as ServerMessage.Snapshot
    val matchup: Matchup get() = message.matchup!!
    val games: Map<String, Game> get() = message.games.associateBy { it.id }

    /** When the bridge's test took it: Sunday 2026-12-13, 5:40 PM in New York. */
    val at: Instant = Instant.parse("2026-12-13T22:40:00Z")
}

fun FantasyTeam.player(name: String) = roster.first { it.name == name }

fun Matchup.withPoints(vararg points: Pair<String, Double>): Matchup {
    val byName = points.toMap()
    fun FantasyTeam.moved() = copy(roster = roster.map { p -> byName[p.name]?.let { p.copy(points = it) } ?: p })
    return copy(me = me.moved(), opp = opp.moved())
}

class BridgeProtocolTest {
    @Test
    fun `reads the snapshot the bridge sends`() {
        val snapshot = Snapshot.message
        assertEquals(Following("470.l.10001", "470.l.10001.t.3"), snapshot.following)
        val matchup = snapshot.matchup!!
        assertEquals(14, matchup.week)
        assertEquals(MatchupStatus.Live, matchup.status)
        assertFalse(matchup.isPlayoffs)
        assertEquals("½-PPR Superflex", matchup.scoring)
        assertEquals("Couch Potatoes", matchup.me.teamName)
        assertEquals(85.9, matchup.me.points)
        assertEquals(97.9, matchup.me.projectedFinal)
        assertEquals(88.7, matchup.opp.projectedFinal)
        assertEquals(71, matchup.winChance)
        assertEquals(2.8, matchup.need)
        assertEquals(12.0, matchup.myRemaining)
        assertFalse(matchup.playerProjections)
        assertTrue(matchup.countingOn.isEmpty())
        assertEquals(listOf(71), matchup.winHistory.map { it.value })
        assertEquals(12, snapshot.games.size)
    }

    @Test
    fun `keeps user-written names as they come, for the app to show as plain text`() {
        assertEquals("Taco <Tuesday> & Co", Snapshot.matchup.opp.teamName)
    }

    @Test
    fun `reads rosters in Yahoo's order, starters then the bench and IR`() {
        val me = Snapshot.matchup.me
        assertEquals(13, me.roster.size)
        assertEquals(10, me.starters.size)
        assertEquals(listOf("Jesse Park", "Robin Hart", "Cameron Wells"), me.bench.map { it.name })
        assertEquals(4, me.yetToPlay)
        assertEquals(4, Snapshot.matchup.opp.yetToPlay)
        val stone = me.player("Avery Stone")
        assertEquals(PlayerState.RedZone, stone.state)
        assertEquals("990008", stone.gameId)
        assertNull(stone.projected)
        val wells = me.player("Cameron Wells")
        assertEquals(PlayerState.Bye, wells.state)
        assertNull(wells.gameId)
        assertFalse(wells.isStarter)
    }

    @Test
    fun `reads a game with the ball in the red zone`() {
        val game = Snapshot.games.getValue("990008")
        assertEquals(GameStatus.Live, game.status)
        assertEquals("PHI", game.away.abbr)
        assertEquals("Cowboys", game.home.name)
        assertEquals(TeamSide.Away, game.offense)
        assertTrue(game.redZone)
        assertEquals(2, game.quarter)
        assertEquals("1:48", game.clock)
        assertEquals(1, game.down)
        assertEquals(6, game.distance)
        assertEquals("DAL 6", game.yardLine)
        assertEquals(14, game.awayScore)
        assertEquals(Instant.parse("2026-12-13T21:05:00Z"), game.kickoffTime)
        assertEquals(GameStatus.Half, Snapshot.games.getValue("990010").status)
    }

    @Test
    fun `a value it doesn't know takes the field's default`() {
        val message = BridgeProtocol.decode(
            """{"t":"game","v":1,"game":{"id":"7","home":{"abbr":"NE","name":"Patriots"},"away":{"abbr":"MIN","name":"Vikings"},
              "status":"delayed","offense":"neutral","redZone":false,"homeScore":3,"awayScore":0,"weather":"snow"}}""",
        ) as ServerMessage.GameChanged
        assertEquals(GameStatus.Unknown, message.game.status)
        assertNull(message.game.offense)
        assertEquals(3, message.game.homeScore)
    }

    @Test
    fun `reads the deltas`() {
        assertEquals(ServerMessage.MatchupChanged(null), BridgeProtocol.decode("""{"t":"matchup","v":1,"matchup":null}"""))
        val matchup = BridgeProtocol.json.encodeToString(Matchup.serializer(), Snapshot.matchup)
        assertEquals(
            ServerMessage.MatchupChanged(Snapshot.matchup),
            BridgeProtocol.decode("""{"t":"matchup","v":1,"matchup":$matchup}"""),
        )
        assertEquals(ServerMessage.Paired("made-up-token"), BridgeProtocol.decode("""{"t":"paired","v":1,"deviceToken":"made-up-token"}"""))
        assertEquals(
            ServerMessage.Error("yahoo_unavailable", "Yahoo isn't answering."),
            BridgeProtocol.decode("""{"t":"error","v":1,"code":"yahoo_unavailable","message":"Yahoo isn't answering."}"""),
        )
        assertEquals(
            ServerMessage.FeedChanged("2026-12-20T18:20:00.000Z", "ESPN's scoreboard isn't answering."),
            BridgeProtocol.decode("""{"t":"feed","v":1,"staleSince":"2026-12-20T18:20:00.000Z","message":"ESPN's scoreboard isn't answering."}"""),
        )
        assertEquals(ServerMessage.FeedChanged(null), BridgeProtocol.decode("""{"t":"feed","v":1,"staleSince":null}"""))
        assertEquals("feed", (BridgeProtocol.decode("""{"t":"feed","v":1}""") as ServerMessage.Ignored).type)
    }

    @Test
    fun `passes over what it can't or doesn't read`() {
        assertEquals("chat", (BridgeProtocol.decode("""{"t":"chat","v":1,"message":{}}""") as ServerMessage.Ignored).type)
        assertEquals(ServerMessage.Unsupported("snapshot", 2), BridgeProtocol.decode("""{"t":"snapshot","v":2}"""))
        assertEquals(ServerMessage.Unsupported("snapshot", null), BridgeProtocol.decode("""{"t":"snapshot"}"""))
        assertEquals("game", (BridgeProtocol.decode("""{"t":"game","v":1,"game":{"id":"1"}}""") as ServerMessage.Ignored).type)
        assertEquals("game", (BridgeProtocol.decode("""{"t":"game","v":1}""") as ServerMessage.Ignored).type)
        assertNull((BridgeProtocol.decode("not json") as ServerMessage.Ignored).type)
        assertNull((BridgeProtocol.decode("[1,2]") as ServerMessage.Ignored).type)
        assertNull((BridgeProtocol.decode("""{"v":1}""") as ServerMessage.Ignored).type)
    }

    @Test
    fun `says hello as a TV`() {
        val hello = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.hello("0.3.0")) as JsonObject
        assertEquals("hello", hello["t"]!!.jsonPrimitive.content)
        assertEquals(1, hello["v"]!!.jsonPrimitive.content.toInt())
        assertEquals("tv", hello["device"]!!.jsonPrimitive.content)
        assertEquals("0.3.0", hello["appVersion"]!!.jsonPrimitive.content)
        assertFalse("delaySec" in hello)
        // It can ask "Let this device pair?".
        assertEquals("true", hello["approvals"]!!.jsonPrimitive.content)
    }

    @Test
    fun `reads the devices waiting for a yes`() {
        val message = BridgeProtocol.decode(
            """{"t":"pair.requests","v":1,"requests":[{"id":"p1","code":"ABCDEFGH","expiresAt":"2026-12-24T20:10:00.000Z"}]}""",
        ) as ServerMessage.PairRequests
        val request = message.requests.single()
        assertEquals("p1", request.id)
        assertEquals("ABCD EFGH", request.spaced)
        assertFalse(request.expired(java.time.Instant.parse("2026-12-24T20:09:59Z")))
        assertEquals(true, request.expired(java.time.Instant.parse("2026-12-24T20:10:00Z")))
        assertFalse(PairRequest("p2", "XY", "soon").expired(java.time.Instant.EPOCH))
        assertEquals(emptyList<PairRequest>(), (BridgeProtocol.decode("""{"t":"pair.requests","v":1,"requests":[]}""") as ServerMessage.PairRequests).requests)
        assertEquals(ServerMessage.PairWaiting, BridgeProtocol.decode("""{"t":"pair.waiting","v":1}"""))
        assertEquals("""{"allow":false}""", BridgeProtocol.pairAnswer(false))
    }
}

class FantasyStoreTest {
    private val now = Snapshot.at
    private fun live(): FantasyState = Fantasy.reduce(FantasyState(link = BridgeLink.Connecting), Snapshot.message, now)

    @Test
    fun `a snapshot replaces everything`() {
        val before = FantasyState(
            games = mapOf("old" to Snapshot.games.getValue("990001").copy(id = "old")),
            problem = com.buddyhug.couchside.core.fantasy.BridgeProblem("yahoo_unavailable", "Down"),
        )
        val state = Fantasy.reduce(before, Snapshot.message, now)
        assertEquals(BridgeLink.Live, state.link)
        assertEquals(Snapshot.message.following, state.following)
        assertEquals(12, state.games.size)
        assertFalse("old" in state.games)
        assertNull(state.problem)
    }

    @Test
    fun `a game replaces the one with its id, or joins the week`() {
        val kickoff = Snapshot.games.getValue("990012").copy(status = GameStatus.Live, quarter = 1, clock = "15:00")
        var state = Fantasy.reduce(live(), ServerMessage.GameChanged(kickoff), now)
        assertEquals(GameStatus.Live, state.games.getValue("990012").status)
        assertEquals(12, state.games.size)
        state = Fantasy.reduce(state, ServerMessage.GameChanged(kickoff.copy(id = "990013")), now)
        assertEquals(13, state.games.size)
    }

    @Test
    fun `points that move make the feed, newest first and mine first`() {
        val later = now.plusSeconds(30)
        var state = Fantasy.reduce(
            live(),
            ServerMessage.MatchupChanged(Snapshot.matchup.withPoints("Jordan Lane" to 18.8, "Blake Turner" to 19.2)),
            later,
        )
        assertEquals(listOf("Jordan Lane", "Blake Turner"), state.changes.map { it.name })
        val lane = state.changes.first()
        assertTrue(lane.mine)
        assertEquals(6.5, lane.delta, 1e-9)
        assertEquals(18.8, lane.points)
        assertEquals(later, lane.at)
        assertFalse(state.changes[1].mine)

        state = Fantasy.reduce(
            state,
            ServerMessage.MatchupChanged(state.matchup!!.withPoints("Avery Stone" to 24.5, "Jesse Park" to 9.0)),
            later.plusSeconds(30),
        )
        // The bench doesn't count.
        assertEquals(listOf("Avery Stone", "Jordan Lane", "Blake Turner"), state.changes.map { it.name })
    }

    @Test
    fun `a reconnect keeps the feed, and another matchup starts it over`() {
        var state = Fantasy.reduce(live(), ServerMessage.MatchupChanged(Snapshot.matchup.withPoints("Jordan Lane" to 18.8)), now)
        state = Fantasy.reduce(state.copy(link = BridgeLink.Connecting), Snapshot.message, now)
        assertEquals(1, state.changes.size)
        state = Fantasy.reduce(state, ServerMessage.MatchupChanged(Snapshot.matchup.copy(week = 15)), now)
        assertTrue(state.changes.isEmpty())
        state = Fantasy.reduce(state, ServerMessage.MatchupChanged(null), now)
        assertNull(state.matchup)
    }

    @Test
    fun `an error shows until a matchup comes`() {
        var state = Fantasy.reduce(live(), ServerMessage.Error("yahoo_unavailable", "Yahoo isn't answering."), now)
        assertEquals("yahoo_unavailable", state.problem!!.code)
        assertFalse(state.problem.needsPairing)
        state = Fantasy.reduce(state, ServerMessage.MatchupChanged(Snapshot.matchup), now)
        assertNull(state.problem)
        state = Fantasy.reduce(state, ServerMessage.Error("yahoo_reauth_required", "Pair again."), now)
        assertTrue(state.problem!!.needsPairing)
        assertEquals("Yahoo", state.problem.provider)
        state = Fantasy.reduce(state, ServerMessage.Error("sleeper_unavailable", "Sleeper can't be reached right now."), now)
        assertEquals("Sleeper", state.problem!!.provider)
        assertFalse(state.problem.needsPairing)
        state = Fantasy.reduce(state, ServerMessage.Unsupported("snapshot", 2), now)
        assertEquals("unsupported", state.problem!!.code)
    }

    @Test
    fun `scores show as delayed until the feed is back or a snapshot comes`() {
        var state = Fantasy.reduce(live(), ServerMessage.FeedChanged("2026-12-20T18:20:00.000Z", "ESPN is out."), now)
        assertEquals(ScoresDelayed("2026-12-20T18:20:00.000Z", "ESPN is out."), state.scoresDelayed)
        state = Fantasy.reduce(state, ServerMessage.MatchupChanged(Snapshot.matchup), now)
        assertEquals("ESPN is out.", state.scoresDelayed!!.message)
        state = Fantasy.reduce(state, ServerMessage.FeedChanged(null), now)
        assertNull(state.scoresDelayed)
        state = Fantasy.reduce(state, ServerMessage.FeedChanged("2026-12-20T18:20:00.000Z"), now)
        assertEquals(ScoresDelayed.DEFAULT_MESSAGE, state.scoresDelayed!!.message)
        state = Fantasy.reduce(state, Snapshot.message, now)
        assertNull(state.scoresDelayed)
    }

    @Test
    fun `the store applies messages and keeps the link`() {
        val store = FantasyStore { now }
        store.link(BridgeLink.Connecting)
        store.apply(Snapshot.message)
        assertEquals(BridgeLink.Live, store.state.value.link)
        store.apply(ServerMessage.Ignored("chat", "not read by this app yet"))
        assertEquals(Snapshot.matchup, store.state.value.matchup)
        store.clear(BridgeLink.Unpaired("The bridge doesn't know this TV."))
        assertNull(store.state.value.matchup)
        assertTrue(store.state.value.link is BridgeLink.Unpaired)
    }
}

class BridgeHttpTest {
    private fun address(text: String) = com.buddyhug.couchside.core.fantasy.BridgeHttp.address(text)?.toString()

    @Test
    fun `the bridge's address as typed`() {
        assertEquals("http://192.168.1.20:8787/", address("192.168.1.20:8787"))
        assertEquals("https://bridge.example.ts.net/", address("  https://bridge.example.ts.net "))
        assertEquals("http://example.com:8787/", address("http://example.com:8787/?x=1#top"))
        assertNull(address(""))
        assertNull(address("ftp://example.com"))
        assertNull(address("not an address"))
    }

    @Test
    fun `endpoints under the address, behind a path too`() {
        val http = com.buddyhug.couchside.core.fantasy.BridgeHttp
        assertEquals("http://example.com:8787/pair", http.endpoint(http.address("example.com:8787")!!, "pair").toString())
        assertEquals("https://example.com/bridge/ws", http.endpoint(http.address("https://example.com/bridge")!!, "ws").toString())
        assertEquals("https://example.com/bridge/ws", http.endpoint(http.address("https://example.com/bridge/")!!, "ws").toString())
        assertEquals("http://example.com:8787", http.display(http.address("example.com:8787")!!))
        assertEquals("ABCD-2345", http.spacedCode("abcd2345"))
    }

    @Test
    fun `reads what pairing and the leagues answer`() {
        val http = com.buddyhug.couchside.core.fantasy.BridgeHttp
        val start = http.pairStart(
            """{"code":"ABCD2345","url":"https://example.com/pair/ABCD2345","expiresAt":"2026-12-14T18:10:00.000Z","pairingToken":"made-up"}""",
        )
        assertEquals("ABCD2345", start.code)
        assertEquals(Instant.parse("2026-12-14T18:10:00Z"), start.expires)
        val leagues = http.leagues(
            """[{"leagueId":"470.l.10001","name":"Made-up Main League","season":"2026","scoring":"½-PPR Superflex","myTeamId":"470.l.10001.t.3"}]""",
        )
        assertEquals("470.l.10001.t.3", leagues.single().myTeamId)
        assertEquals("""{"leagueId":"470.l.10001","teamId":"470.l.10001.t.3"}""", http.follow("470.l.10001", "470.l.10001.t.3"))
    }

    @Test
    fun `a failed request says why`() {
        val http = com.buddyhug.couchside.core.fantasy.BridgeHttp
        val off = http.failure(503, """{"error":"pairing_unavailable","message":"Pairing is off until .env has the Yahoo settings."}""")
        assertEquals("pairing_unavailable", off.code)
        assertEquals("Pairing is off until .env has the Yahoo settings.", off.message)
        assertFalse(off.unpaired)
        assertTrue(http.failure(401, null).unpaired)
        assertTrue(http.failure(403, """{"error":"yahoo_reauth_required","message":"Pair it again."}""").unpaired)
        assertEquals("The bridge had a problem (HTTP 500). Try again soon.", http.failure(500, "<html>").message)
        // Tailscale's own answer when the bridge is down, not the bridge's.
        assertEquals("The bridge isn't running on your PC.", http.failure(502, "").message)
        assertEquals(0, http.failure(502, "<html>").status)
        assertEquals(502, http.failure(502, """{"error":"espn_unavailable","message":"Try again in a minute."}""").status)
        assertEquals("That address answers, but it isn't a Couchside bridge.", http.failure(404, """{"statusCode":404}""").message)
    }
}

class BridgeSettingsTest {
    @Test
    fun `settings come back as saved`() {
        val settings = com.buddyhug.couchside.core.fantasy.BridgeSettings(
            address = "http://192.168.1.20:8787",
            deviceToken = "made-up-token",
            layout = com.buddyhug.couchside.core.fantasy.OverlayLayout.SideBySide,
            leagueTheme = true,
            islandSpot = com.buddyhug.couchside.core.fantasy.IslandSpot.BottomRight,
            islandColumn = com.buddyhug.couchside.core.fantasy.IslandColumn.Right,
            islandOpen = true,
        )
        assertEquals(settings, com.buddyhug.couchside.core.fantasy.BridgeSettings.fromJson(settings.toJson()))
    }

    @Test
    fun `a later version's values take their defaults, and a damaged file all of them`() {
        val settings = com.buddyhug.couchside.core.fantasy.BridgeSettings.fromJson(
            """{"address":"http://example.com:8787","layout":"Floating","islandSpot":"SomewhereElse","chat":true}""",
        )
        assertEquals("http://example.com:8787", settings.address)
        assertEquals(com.buddyhug.couchside.core.fantasy.OverlayLayout.Overlay, settings.layout)
        assertEquals(com.buddyhug.couchside.core.fantasy.IslandSpot.TopCenter, settings.islandSpot)
        assertEquals(com.buddyhug.couchside.core.fantasy.BridgeSettings(), com.buddyhug.couchside.core.fantasy.BridgeSettings.fromJson("{"))
    }
}
