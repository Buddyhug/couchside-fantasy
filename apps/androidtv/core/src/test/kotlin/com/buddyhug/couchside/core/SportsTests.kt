package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.sports.DriveChart
import com.buddyhug.couchside.core.sports.Sports
import com.buddyhug.couchside.core.sports.SportsDrives
import com.buddyhug.couchside.core.sports.ScoreBar
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsDay
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsGamePage
import com.buddyhug.couchside.core.sports.SportsLeague
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsStandings
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.core.sports.all
import com.buddyhug.couchside.core.sports.SportsStore
import com.buddyhug.couchside.core.sports.SportsTeam
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The `sports` messages the bridge's tests write (bridge/test/fixtures/protocol): real ESPN
 * games from Dec 21 2026, with channels from a made-up guide.
 */
object SportsFixture {
    fun league(name: String): SportsLeague =
        (BridgeProtocol.decode(Fixture.text("protocol/$name")) as ServerMessage.SportsChanged).league

    val nba: SportsLeague get() = league("sports-nba.json")
    val ncaaf: SportsLeague get() = league("sports-ncaaf.json")

    /** The snapshot's NFL week as the bridge's `sports` message carries it (bridge/src/sports/nfl.ts). */
    val nfl: SportsLeague
        get() = SportsLeague("nfl", "NFL", Snapshot.message.games.map { it.asSports() })

    private fun Game.asSports() = SportsGame(
        id = id,
        league = "nfl",
        start = kickoff,
        status = when (status) {
            GameStatus.Pre -> SportsStatus.Pre
            GameStatus.Live -> SportsStatus.Live
            GameStatus.Half -> SportsStatus.Half
            GameStatus.Final -> SportsStatus.Final
            GameStatus.Unknown -> SportsStatus.Unknown
        },
        home = SportsTeam(abbr = home.abbr, name = home.name, score = homeScore),
        away = SportsTeam(abbr = away.abbr, name = away.name, score = awayScore),
        redZone = redZone,
    )
}

class SportsProtocolTests {
    @Test
    fun `reads the bridge's sports message, games, channels and all`() {
        val nba = SportsFixture.nba
        assertEquals("nba", nba.league)
        assertEquals("NBA", nba.label)
        assertEquals(10, nba.games.size)
        assertNull(nba.staleSince)
        val knicks = nba.games.first { it.id == "401910160" }
        assertEquals("New York Knicks", knicks.away.displayName)
        assertEquals("CLE", knicks.home.abbr)
        assertEquals(SportsStatus.Pre, knicks.status)
        assertEquals(Instant.parse("2026-12-22T00:00:00Z"), knicks.startTime)
        assertEquals("NBCSN", knicks.broadcasts.single().name)
        assertEquals(listOf("US: MSG 4K", "US: NBCSN HD"), nba.matches.map { it.channelName })
        assertEquals(210.0, nba.matches.first().channelNumber)
    }

    @Test
    fun `reads a live college game with its down and distance, and a stale league`() {
        val ncaaf = SportsFixture.ncaaf
        assertEquals("College Football", ncaaf.label)
        assertEquals("2026-12-21T19:03:30.000Z", ncaaf.staleSince)
        val live = ncaaf.games.single { it.isOn }
        assertEquals("4th & 1 at MTSU 14", live.downDistance)
        assertFalse(live.redZone)
        assertEquals(6, ncaaf.games.count { it.status == SportsStatus.Final })
    }

    @Test
    fun `a status or field this app doesn't know doesn't lose the league`() {
        val text = """{"t":"sports","v":1,"league":"cricket","label":"Cricket","games":[{"id":"1","league":"cricket","status":"rain-delay","home":{"abbr":"A"},"away":{"abbr":"B"},"newField":1}],"updatedAt":null,"staleSince":null,"matches":[]}"""
        val league = (BridgeProtocol.decode(text) as ServerMessage.SportsChanged).league
        assertEquals("Cricket", league.label)
        assertEquals(SportsStatus.Unknown, league.games.single().status)
    }

    @Test
    fun `says hello with sports only when asked`() {
        val plain = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.hello("1.0")) as JsonObject
        assertFalse("sports" in plain)
        val sports = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.hello("1.0", sports = true)) as JsonObject
        assertEquals("true", sports["sports"]!!.jsonPrimitive.content)
    }

    @Test
    fun `the fantasy store leaves sports messages alone`() {
        val before = FantasyState()
        assertEquals(before, Fantasy.reduce(before, ServerMessage.SportsChanged(SportsFixture.nba), Snapshot.at))
    }
}

class SportsStoreTests {
    @Test
    fun `keeps each league in the order the bridge first sent it, replacing it whole`() {
        val store = SportsStore()
        store.apply(ServerMessage.SportsChanged(SportsFixture.nfl))
        store.apply(ServerMessage.SportsChanged(SportsFixture.nba))
        store.apply(ServerMessage.SportsChanged(SportsFixture.ncaaf))
        val fewer = SportsFixture.nba.copy(games = SportsFixture.nba.games.take(2))
        store.apply(ServerMessage.SportsChanged(fewer))
        val state = store.state.value
        assertEquals(listOf("nfl", "nba", "ncaaf"), state.leagues.map { it.league })
        assertEquals(2, state.league("nba")!!.games.size)
        assertEquals("Knicks", state.game("nba", "401910160")!!.away.name)
        assertNull(state.game("nhl", "401910160"))
        store.clear()
        assertTrue(store.state.value.isEmpty)
    }

    @Test
    fun `other messages change nothing`() {
        val state = SportsState(listOf(SportsFixture.nba))
        assertEquals(state, Sports.reduce(state, ServerMessage.MatchesChanged(emptyList())))
    }
}

class SportsBoardTests {
    private val state = SportsState(listOf(SportsFixture.nfl, SportsFixture.nba, SportsFixture.ncaaf))
    private val cards = FantasyGuide.cards(Snapshot.message.games, Snapshot.matchup, Snapshot.message.matches)

    @Test
    fun `puts the game with most at stake in the spotlight, then live games by stakes, fantasy first`() {
        val view = SportsBoard.view(state, cards)
        // PHI @ DAL: your QB in the red zone and their QB: 3 + 1 + 4.
        assertEquals("nfl:990008", view.spotlight!!.key)
        assertTrue(view.spotlight!!.redZone)
        assertEquals(8, view.spotlight!!.stakes)
        assertEquals(listOf("Avery Stone"), view.spotlight!!.yours.map { it.player.name })
        assertEquals(listOf("Blake Turner"), view.spotlight!!.theirs.map { it.player.name })
        // KC @ DEN (yours 1, theirs 1: 4), SF @ LAR at the half (yours 1: 3), JAX @ TB (theirs 2: 2), then the college game nobody's in.
        assertEquals(listOf("nfl:990011", "nfl:990010", "nfl:990009"), view.live.take(3).map { it.key })
        assertEquals("ncaaf", view.live.last().game.league)
        assertEquals(listOf(4, 3, 2, 0), view.live.map { it.stakes })
    }

    @Test
    fun `lists games to come soonest first and finished ones latest first`() {
        val view = SportsBoard.view(state, cards)
        val starts = view.upcoming.map { it.game.startTime!! }
        assertEquals(starts.sorted(), starts)
        assertTrue(view.upcoming.any { it.key == "nba:401910160" })
        val ended = view.finals.map { it.game.startTime!! }
        assertEquals(ended.sortedDescending(), ended)
        assertTrue(view.finals.all { it.game.isDone })
    }

    @Test
    fun `counts only games on now in each league's button`() {
        val view = SportsBoard.view(state, cards)
        assertEquals(listOf(null, "nfl", "nba", "ncaaf"), view.pills.map { it.league })
        assertEquals(listOf("All", "NFL", "NBA", "College Football"), view.pills.map { it.label })
        // NFL: two live and one at the half; NBA: none yet; college: one.
        assertEquals(listOf(5, 4, 0, 1), view.pills.map { it.live })
    }

    @Test
    fun `shows one league, with its channels and whether its scores are behind`() {
        val nba = SportsBoard.view(state, cards, selected = "nba")
        assertTrue(nba.live.isEmpty())
        // Nothing on and no stakes: the first game to start leads.
        assertEquals(Instant.parse("2026-12-22T00:00:00Z"), nba.spotlight!!.game.startTime)
        val knicks = (listOfNotNull(nba.spotlight) + nba.upcoming).first { it.game.id == "401910160" }
        assertEquals("US: MSG 4K", knicks.bestChannel!!.channelName)
        assertTrue(nba.stale.isEmpty())

        val college = SportsBoard.view(state, cards, selected = "ncaaf")
        assertEquals(listOf("College Football"), college.stale)
        assertEquals("ncaaf", college.spotlight!!.game.league)
        assertTrue(college.spotlight!!.game.isOn)
    }

    @Test
    fun `takes NFL channels from the fantasy cards or the snapshot's matches`() {
        val match = com.buddyhug.couchside.core.fantasy.ChannelMatch("990012", "iptv", "5", channelName = "FOX 5 New York")
        val view = SportsBoard.view(SportsState(listOf(SportsFixture.nfl)), emptyList(), listOf(match))
        val seaWsh = view.upcoming.single { it.key == "nfl:990012" }
        assertEquals("FOX 5 New York", seaWsh.bestChannel!!.channelName)
        // With no matchup, nobody's in anything: the live games rank by red zone, then start.
        assertEquals("nfl:990008", view.spotlight!!.key)
        assertEquals(1, view.spotlight!!.stakes)
    }

    @Test
    fun `is empty with no leagues, as before the bridge sends any`() {
        val view = SportsBoard.view(SportsState())
        assertTrue(view.isEmpty)
        assertEquals(listOf(0), view.pills.map { it.live })
    }

    @Test
    fun `writes scores and status for the TV`() {
        val ny = ZoneId.of("America/New_York")
        val knicks = SportsFixture.nba.games.first { it.id == "401910160" }
        assertEquals("NY @ CLE", SportsBoard.scoreLine(knicks))
        assertEquals("7:00 PM", SportsBoard.statusLine(knicks, ny))
        val live = SportsFixture.ncaaf.games.single { it.isOn }
        assertEquals("${live.away.abbr} ${live.away.score} @ ${live.home.abbr} ${live.home.score}", SportsBoard.scoreLine(live))
        assertEquals("${live.detail} · 4th & 1 at MTSU 14", SportsBoard.statusLine(live, ny))
        val ranked = live.copy(home = live.home.copy(rank = 12))
        assertTrue(SportsBoard.scoreLine(ranked).contains("#12 ${live.home.abbr}"))
    }

    @Test
    fun `says a league is behind once its staleSince has passed`() {
        val ncaaf = SportsFixture.ncaaf
        assertTrue(SportsBoard.isStale(ncaaf, Instant.parse("2026-12-21T19:05:00Z")))
        assertFalse(SportsBoard.isStale(ncaaf, Instant.parse("2026-12-21T19:03:00Z")))
        assertFalse(SportsBoard.isStale(SportsFixture.nba, Instant.parse("2026-12-21T19:05:00Z")))
    }

    @Test
    fun `decodes a GET sports answer into one message per league`() {
        val nba = Fixture.text("protocol/sports-nba.json")
        val ncaaf = Fixture.text("protocol/sports-ncaaf.json")
        val messages = Sports.decodeLeagues("""{"leagues":[$nba,$ncaaf]}""")
        assertEquals(listOf("nba", "ncaaf"), messages.map { it.league.league })
        val state = messages.fold(SportsState()) { acc, m -> Sports.reduce(acc, m) }
        assertEquals(SportsFixture.nba, state.league("nba"))
        assertEquals(emptyList<Any>(), Sports.decodeLeagues("not json"))
        assertEquals(emptyList<Any>(), Sports.decodeLeagues("""{"error":"unauthorized"}"""))
    }
}

class SportsLeagueChoicesTests {
    @Test
    fun `toggling starts from the bridge default and keeps the list order`() {
        assertEquals(listOf("nba", "nhl", "ncaaf", "epl", "mls"), SportsLeagueChoices.picked(null))
        assertEquals(listOf("nba", "nhl", "mlb", "ncaaf", "epl", "mls"), SportsLeagueChoices.toggle(null, "mlb"))
        assertEquals(listOf("nhl", "ncaaf", "epl", "mls"), SportsLeagueChoices.toggle(null, "nba"))
        assertEquals(listOf("nba", "nhl", "ncaaf", "epl", "mls"), SportsLeagueChoices.toggle(null, "nfl"))
        assertEquals(listOf("epl"), SportsLeagueChoices.toggle(emptyList(), "epl"))
    }

    @Test
    fun `shows the NFL and the picked leagues, or everything when nothing was picked`() {
        val state = SportsState(listOf(SportsFixture.nfl, SportsFixture.nba, SportsFixture.ncaaf))
        assertEquals(listOf("nfl", "nba", "ncaaf"), SportsLeagueChoices.shown(state, null).leagues.map { it.league })
        assertEquals(listOf("nfl", "ncaaf"), SportsLeagueChoices.shown(state, listOf("ncaaf", "mlb")).leagues.map { it.league })
    }

    @Test
    fun `hello carries the picked leagues and sports dot leagues changes them`() {
        val hello = BridgeProtocol.hello("1.0", sports = true, sportsLeagues = listOf("nba", "epl"))
        assertTrue(hello.contains("\"sportsLeagues\":[\"nba\",\"epl\"]"))
        assertFalse(BridgeProtocol.hello("1.0", sports = true).contains("sportsLeagues"))
        assertEquals("""{"t":"sports.leagues","v":1,"leagues":["mlb"]}""", BridgeProtocol.sportsLeagues(listOf("mlb")))
    }
}

class SportsFollowsTests {
    private val now = Instant.parse("2026-12-22T00:05:00Z")
    private val state = SportsState(listOf(SportsFixture.nba, SportsFixture.ncaaf))
    private val pre = SportsFixture.nba.games.first { it.status == SportsStatus.Pre }
    private val cha = SportsFollows.key("nba", pre.home.abbr)

    private fun with(league: SportsLeague, id: String, change: (SportsGame) -> SportsGame) =
        SportsState(listOf(league.copy(games = league.games.map { if (it.id == id) change(it) else it })))

    @Test
    fun `a followed team's game comes first and takes the spotlight when nothing is on`() {
        val last = SportsFixture.nba.games.filter { it.status == SportsStatus.Pre }.maxBy { it.startTime!! }
        val key = SportsFollows.key("nba", last.away.abbr)
        val quiet = SportsState(listOf(SportsFixture.nba.copy(games = SportsFixture.nba.games.filter { !it.isOn })))
        val view = SportsBoard.view(quiet, followed = setOf(key))
        assertEquals(last.id, view.spotlight?.game?.id)
        assertTrue(view.spotlight!!.followed)
        assertTrue(view.upcoming.none { it.followed })
    }

    @Test
    fun `the same abbreviation in another league isn't followed`() {
        assertTrue(SportsFollows.has(pre, setOf(cha)))
        assertFalse(SportsFollows.has(pre, setOf(cha.replace("nba", "nhl"))))
        assertEquals(setOf("nfl:KC"), SportsFollows.nfl(setOf("kc")))
        assertEquals("NYK (NBA)", SportsFollows.label("nba:NYK"))
    }

    @Test
    fun `a hidden team's finished game gives nothing away on its page`() {
        val bowl = SportsFixture.ncaaf.games.first { it.status == SportsStatus.Final && it.leaders.isNotEmpty() }
        val key = SportsFollows.key("ncaaf", bowl.home.abbr)
        val masked = SportsFollows.mask(SportsState(listOf(SportsFixture.ncaaf)), setOf(key)).game("ncaaf", bowl.id)!!
        val page = SportsGamePage.build(masked, ZoneId.of("America/New_York"), showLines = true)
        assertTrue(page.periods.isEmpty())
        assertTrue(page.leaders.isEmpty())
        assertNull(page.home.score)
        assertNull(page.home.record)
        assertNull(page.away.record)
    }

    @Test
    fun `a game's page before the start has season leaders, and the line only when lines are on`() {
        val zone = ZoneId.of("America/New_York")
        val page = SportsGamePage.build(pre, zone, showLines = true)
        assertEquals("Season leaders", page.leadersTitle)
        assertEquals("PHI -1.5 · O/U 214.5", page.line)
        assertEquals("Spectrum Center, Charlotte", page.place)
        assertEquals(listOf("PHI", "PHI", "PHI", "CHA", "CHA", "CHA"), page.leaders.map { it.abbr })
        assertEquals("19-9", page.away.record)
        assertNull(page.away.score)
        assertNull(SportsGamePage.build(pre, zone, showLines = false).line)
    }

    @Test
    fun `a game's page while it's on has each quarter and the top performers`() {
        val live = SportsFixture.ncaaf.games.single { it.isOn }
        val page = SportsGamePage.build(live, ZoneId.of("America/New_York"), showLines = true)
        assertEquals(listOf("1", "2", "3", "4"), page.periods)
        assertEquals(listOf("10", "21", "7", "7"), page.away.periods)
        assertEquals(45, page.away.score)
        assertEquals("Top performers", page.leadersTitle)
        assertEquals("Myrtle Beach Bowl · Brooks Stadium (SC), Conway", page.place)
        assertNull(page.line)
        assertEquals("ESPN", page.networks)
    }

    @Test
    fun `names extra periods the way each sport does`() {
        assertEquals(listOf("4", "OT", "2OT"), (4..6).map { SportsGamePage.period("ncaaf", it) })
        assertEquals(listOf("3", "OT", "SO"), (3..5).map { SportsGamePage.period("nhl", it) })
        assertEquals("11", SportsGamePage.period("mlb", 11))
        assertEquals(listOf("2", "OT"), (2..3).map { SportsGamePage.period("ncaab", it) })
        assertEquals(listOf("2", "ET"), (2..3).map { SportsGamePage.period("epl", it) })
    }

    @Test
    fun `hidden teams lose their score everywhere, other games keep theirs`() {
        val final = with(SportsFixture.nba, pre.id) {
            it.copy(status = SportsStatus.Final, detail = "Final/OT", home = it.home.copy(score = 101), away = it.away.copy(score = 99))
        }
        val masked = SportsFollows.mask(final, setOf(cha)).game("nba", pre.id)!!
        assertEquals("${pre.away.abbr} @ ${pre.home.abbr}", SportsBoard.scoreLine(masked))
        assertEquals("Final · score hidden", SportsBoard.statusLine(masked, ZoneId.of("America/New_York")))
        assertEquals(0, masked.home.score)
        assertEquals(final, SportsFollows.mask(final, setOf("nba:ZZZ")))
    }

    @Test
    fun `a followed team's game starting gives one toast with its channels`() {
        val started = with(SportsFixture.nba, pre.id) { it.copy(status = SportsStatus.Live) }
        val before = SportsState(listOf(SportsFixture.nba))
        val kickoff = SportsFollows.kickoff(before, started, setOf(cha), emptyList(), now)!!
        assertEquals("${pre.home.name} game starting", kickoff.alert.title)
        assertEquals(SportsFixture.nba.matches.filter { it.gameId == pre.id }, kickoff.channels)
        assertEquals(kickoff.channels.isNotEmpty(), kickoff.alert.watchGameId != null)
        assertNull(SportsFollows.kickoff(started, started, setOf(cha), emptyList(), now))
        assertNull(SportsFollows.kickoff(null, started, setOf(cha), emptyList(), now))
        assertNull(SportsFollows.kickoff(before, started, setOf("nba:ZZZ"), emptyList(), now))
    }
}

class SportsStandingsTests {
    private val nba = SportsStandings.decode(Fixture.text("protocol/sports-standings-nba.json"))!!

    @Test
    fun `reads the bridge's standings`() {
        assertEquals("NBA", nba.label)
        assertEquals(listOf("W", "L", "PCT", "GB", "L10", "STRK"), nba.groups.first().columns)
        assertEquals("BOS", nba.groups.first().rows.first().abbr)
        assertNull(SportsStandings.decode("<html>"))
    }

    @Test
    fun `a followed team's table comes first, and a hidden team's record is blank`() {
        val tv = nba.forTv(followed = setOf("nba:SA"), hidden = setOf("nba:BOS"))
        assertEquals("Western Conference", tv.groups.first().name)
        val east = tv.groups.last()
        assertTrue(east.rows.first { it.abbr == "BOS" }.cells.all { it.isEmpty() })
        assertEquals("19", east.rows.first { it.abbr == "PHI" }.cells.first())
        assertEquals(nba, nba.forTv(setOf("nhl:BOS"), emptySet()))
    }
}

class ScoreBarTests {
    private val nba = SportsFixture.nba
    private val knicks = nba.games.first { it.id == "401910160" }

    /** The Knicks and the 76ers on, and the rest of the evening still to come. */
    private val evening = SportsState(
        listOf(
            nba.copy(games = nba.games.map { if (it.id == knicks.id || it.away.abbr == "PHI") it.copy(status = SportsStatus.Live, period = 2) else it }),
            SportsFixture.ncaaf,
        ),
    )

    private fun find(state: SportsState = evening, vararg texts: String, current: String? = null, channel: String? = null) =
        ScoreBar.game(state, emptyList(), texts.toList(), current) { it.channelName == channel }

    @Test
    fun `finds the game by the bridge's channel match`() {
        assertEquals(knicks.id, find(channel = "US: MSG 4K")?.id)
        assertNull(find(channel = "US: Food"))
        assertNull(find(SportsState(listOf(nba)), channel = "US: MSG 4K"), "a game that hasn't started")
    }

    @Test
    fun `finds the game by the guide's words when there are no matches`() {
        assertEquals(knicks.id, find(evening, "MSG", "NBA Basketball", "New York Knicks at Cleveland Cavaliers")?.id)
        assertEquals(knicks.id, find(evening, "NBA 04: New York @ Cleveland")?.id)
        assertNull(find(evening, "ESPN", "SportsCenter", "Highlights of the Knicks"), "one team isn't a game")
    }

    @Test
    fun `picks none when the words fit two games`() {
        val hockey = SportsLeague("nhl", games = listOf(knicks.copy(id = "9", league = "nhl", home = knicks.home.copy(name = "Barons", displayName = "Cleveland Barons"), away = knicks.away.copy(name = "Rangers", displayName = "New York Rangers"))))
            .let { it.copy(games = it.games.map { g -> g.copy(status = SportsStatus.Live) }) }
        val both = SportsState(evening.leagues + hockey)
        assertNull(find(both, "New York at Cleveland"))
        assertEquals("nhl", find(both, "New York Rangers at Cleveland Barons")?.league)
    }

    @Test
    fun `keeps the game it was showing once it ends, and never one with hidden scores`() {
        val over = SportsState(listOf(nba.copy(games = listOf(knicks.copy(status = SportsStatus.Final)))))
        assertNull(find(over, channel = "US: MSG 4K"))
        assertEquals(knicks.id, find(over, channel = "US: MSG 4K", current = "nba:${knicks.id}")?.id)
        assertNull(find(SportsFollows.mask(evening, setOf("nba:NY", "nba:NYK")), channel = "US: MSG 4K"))
    }
}

class SportsDayTests {
    @Test
    fun `yesterday and tomorrow follow the TV's own date`() {
        val lateEvening = Instant.parse("2026-12-22T03:30:00Z") // 10:30 PM on the 21st in New York
        val zone = ZoneId.of("America/New_York")
        assertEquals(listOf("2026-12-20", "2026-12-21", "2026-12-22"), SportsDay.all.take(3).map { it.date(lateEvening, zone) })
        assertEquals(
            listOf("Yesterday", "Today", "Tomorrow", "Wed 23", "Thu 24", "Fri 25", "Sat 26", "Sun 27"),
            SportsDay.all.map { it.label(lateEvening, zone) },
        )
    }

    @Test
    fun `a day lists games on now, then to come, then over, each once`() {
        val rows = SportsBoard.view(SportsState(listOf(SportsFixture.ncaaf))).all()
        assertEquals(SportsFixture.ncaaf.games.map { it.id }.toSet(), rows.map { it.game.id }.toSet())
        assertEquals(SportsFixture.ncaaf.games.size, rows.size)
        assertTrue(rows.first().game.isOn)
        assertTrue(rows.last().game.isDone)
    }
}

class SportsDrivesTests {
    private val drives = SportsDrives.decode(Fixture.text("protocol/sports-drives-nfl.json"))!!

    @Test
    fun `reads the bridge's drives`() {
        assertEquals(5, drives.drives.size)
        assertTrue(drives.live)
        assertNull(SportsDrives.decode("<html>"))
    }

    @Test
    fun `draws each team from its own end, newest first`() {
        val chart = DriveChart.build(drives, awayAbbr = "KC", homeAbbr = "PHI")
        assertEquals(listOf("4015", "4014", "4013", "4012", "4011"), chart.bars.map { it.id })
        val td = chart.bars.last()
        assertEquals(25 to 100, td.from to td.to)
        assertTrue(td.scoring)
        assertEquals("Touchdown", td.headline)
        assertEquals("Q1 15:00 · 8 plays · 75 yds · 4:10", td.detail)
        // PHI is the home team: its drive from its own 25 starts 75 yards from the away goal and goes toward it.
        val punt = chart.bars[3]
        assertEquals(75 to 70, punt.from to punt.to)
        assertFalse(punt.isAway)
    }

    @Test
    fun `puts the ball where the live drive is`() {
        val chart = DriveChart.build(drives, "KC", "PHI")
        assertEquals(32, chart.ball?.to)
        assertNull(DriveChart.build(drives.copy(live = false), "KC", "PHI").ball)
    }

    @Test
    fun `keeps only the latest and skips a team it doesn't know`() {
        assertEquals(2, DriveChart.build(drives, "KC", "PHI", limit = 2).bars.size)
        assertEquals(3, DriveChart.build(drives, "KC", "DAL").bars.size)
    }
}
