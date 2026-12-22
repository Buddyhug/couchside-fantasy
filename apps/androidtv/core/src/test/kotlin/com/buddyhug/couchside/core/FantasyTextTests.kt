package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyLayout
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameMatch
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.IslandColumn
import com.buddyhug.couchside.core.fantasy.IslandSpot
import com.buddyhug.couchside.core.fantasy.Lineup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.Move
import com.buddyhug.couchside.core.fantasy.PointsChange
import com.buddyhug.couchside.core.fantasy.Tag
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class FantasyTextTest {
    private val zone = ZoneId.of("America/New_York")
    private val games = Snapshot.games
    private val now = Snapshot.at

    @Test
    fun `points have one decimal`() {
        assertEquals("85.9", FantasyText.points(85.9))
        assertEquals("12.0", FantasyText.points(12.0))
        assertEquals("0.0", FantasyText.points(-0.01))
        assertEquals("+6.5", FantasyText.delta(6.5))
        assertEquals("−1.0", FantasyText.delta(-1.0))
    }

    @Test
    fun ordinals() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 22).map(FantasyText::ordinal))
    }

    @Test
    fun `where a game stands`() {
        val live = games.getValue("990008")
        assertEquals("Q2 · 1:48", FantasyText.clock(live, now, zone))
        assertEquals("OT · 3:12", FantasyText.clock(live.copy(quarter = 5, clock = "3:12"), now, zone))
        assertEquals("2OT · 0:30", FantasyText.clock(live.copy(quarter = 6, clock = "0:30"), now, zone))
        assertEquals("Half", FantasyText.clock(games.getValue("990010"), now, zone))
        assertEquals("Final", FantasyText.clock(games.getValue("990001"), now, zone))
        assertEquals("Final/OT", FantasyText.clock(games.getValue("990005"), now, zone))
        // Sunday night's game is 8:20 PM in New York, the same day.
        assertEquals("8:20 PM", FantasyText.clock(games.getValue("990012"), now, zone))
        assertEquals("Mon 8:15 PM", FantasyText.clock(games.getValue("990012").copy(kickoff = "2026-12-15T01:15:00Z"), now, zone))
        assertEquals("Later", FantasyText.clock(games.getValue("990012").copy(kickoff = null), now, zone))
    }

    @Test
    fun `down and distance, with goal to go`() {
        assertEquals("1st & Goal · DAL 6", FantasyText.down(games.getValue("990008")))
        assertEquals("2nd & 7 · TB 38", FantasyText.down(games.getValue("990009")))
        assertEquals("3rd & 4 · KC 41", FantasyText.down(games.getValue("990011")))
        assertNull(FantasyText.down(games.getValue("990010")))
        assertNull(FantasyText.down(games.getValue("990012")))
    }

    @Test
    fun scores() {
        assertEquals("PHI 14 · DAL 10", FantasyText.score(games.getValue("990008")))
        assertEquals("SEA at WSH", FantasyText.score(games.getValue("990012")))
    }

    @Test
    fun `the line under a player's name`() {
        val me = Snapshot.matchup.me
        fun line(name: String) = me.player(name).let { FantasyText.playerLine(it, games[it.gameId], now, zone) }
        assertEquals("PHI · Q2 · 1:48", line("Avery Stone"))
        assertEquals("WSH · 8:20 PM", line("Casey Ford"))
        assertEquals("DET · Final", line("Morgan Hale"))
        assertEquals("SF · Half", line("Riley Brooks"))
        assertEquals("Bye", FantasyText.playerLine(me.player("Cameron Wells").copy(nflTeam = ""), null, now, zone))
    }

    @Test
    fun `what you need`() {
        val matchup = Snapshot.matchup
        assertEquals("Week 14 · ½-PPR Superflex", FantasyText.header(matchup))
        assertEquals("Playoffs · Week 14 · ½-PPR Superflex", FantasyText.header(matchup.copy(isPlayoffs = true)))
        assertEquals("You need 2.8 more to pass Taco <Tuesday> & Co's projected 88.7", FantasyText.need(matchup))
        assertEquals("Your remaining players project 12.0 → on pace to win by 9.2", FantasyText.pace(matchup))
        assertEquals("Your remaining players project 1.5 → 1.3 short", FantasyText.pace(matchup.copy(myRemaining = 1.5)))
        assertEquals("You're past Taco <Tuesday> & Co's projected 88.7", FantasyText.need(matchup.copy(need = 0.0)))
        assertEquals("Need 2.8 · your remaining players project 12.0", FantasyText.islandNeed(matchup))
        assertEquals("Past their projection · you have 12.0 more to come", FantasyText.islandNeed(matchup.copy(need = 0.0)))
        val final = matchup.copy(status = MatchupStatus.Final)
        assertEquals("Final: you beat Taco <Tuesday> & Co by 6.5", FantasyText.need(final))
        assertNull(FantasyText.pace(final))
        assertEquals("3 playing · 1 yet to play", FantasyText.progress(matchup.me))
        assertEquals("4 playing · 0 yet to play", FantasyText.progress(matchup.opp))

        val on = matchup.me.starters.filter { it.isPlaying }.sortedByDescending { it.points }
        fun line(count: Int) = FantasyText.playingNow(matchup.me.copy(roster = on.take(count)))
        assertEquals("${on[0].name}, ${on[1].name} and 1 more are playing now", line(3))
        assertEquals("${on[0].name} and ${on[1].name} are playing now", line(2))
        assertEquals("${on[0].name} is playing now", line(1))
        assertEquals("All played", line(0))
        assertEquals("1 of yours · 1 of your opponent's on screen", FantasyText.onScreen(1, 1))
        assertEquals("2 of yours on screen", FantasyText.onScreen(2, 0))
    }
}

class LineupTest {
    private val matchup = Snapshot.matchup

    @Test
    fun `my lineup is playing, yet to play, finished, then the bench`() {
        val sections = Lineup.sections(matchup.me, withBench = true)
        assertEquals(listOf("Playing now", "Yet to play", "Finished", "Bench"), sections.map { it.title })
        assertEquals(listOf("Avery Stone", "Jordan Lane", "Riley Brooks"), sections[0].players.map { it.name })
        assertEquals("3", sections[0].note)
        assertEquals(listOf("Casey Ford"), sections[1].players.map { it.name })
        assertEquals(6, sections[2].players.size)
        assertEquals("7.3 pts", sections[3].note)
        assertEquals(listOf("Jesse Park", "Robin Hart", "Cameron Wells"), sections[3].players.map { it.name })
    }

    @Test
    fun `the opponent's lineup has no bench, and no empty sections`() {
        val sections = Lineup.sections(matchup.opp, withBench = false)
        assertEquals(listOf("Playing now", "Finished"), sections.map { it.title })
        assertEquals(4, sections[0].players.size)
    }

    @Test
    fun `the island lists my starters playing now, most points first`() {
        assertEquals(listOf("Avery Stone", "Jordan Lane", "Riley Brooks"), Lineup.playing(matchup.me).map { it.name })
    }

    @Test
    fun tags() {
        val me = matchup.me
        val opp = matchup.opp
        assertEquals(Tag.RedZone, Lineup.tag(me.player("Avery Stone"), mine = true, gameOnScreen = "990008"))
        assertEquals(Tag.OnScreen, Lineup.tag(me.player("Jordan Lane"), mine = true, gameOnScreen = "990011"))
        assertNull(Lineup.tag(me.player("Jordan Lane"), mine = true, gameOnScreen = null))
        assertNull(Lineup.tag(me.player("Casey Ford"), mine = true, gameOnScreen = "990012"))
        assertEquals(Tag.RootAgainst, Lineup.tag(opp.player("Blake Turner"), mine = false, gameOnScreen = null))
        assertEquals(Tag.OnScreen, Lineup.tag(opp.player("Blake Turner"), mine = false, gameOnScreen = "990008"))
        assertNull(Lineup.tag(opp.player("Emery Quinn"), mine = false, gameOnScreen = null))
    }

    @Test
    fun `who's in a game`() {
        val (mine, theirs) = Lineup.inGame(matchup, "990008")
        assertEquals(listOf("Avery Stone"), mine.map { it.name })
        assertEquals(listOf("Blake Turner"), theirs.map { it.name })
        assertEquals(emptyList<Any>(), Lineup.inGame(matchup, null).first)
    }

    @Test
    fun `points that just went up stay lit for a while`() {
        val at = Instant.parse("2026-12-20T18:00:00Z")
        fun change(id: String, delta: Double, secondsAgo: Long) =
            PointsChange(id, id, "WR", "PHI", mine = true, delta = delta, points = 10.0, at = at.minusSeconds(secondsAgo))
        val changes = listOf(
            change("fresh", 6.0, secondsAgo = 3),
            change("old", 6.0, secondsAgo = 12),
            change("down", -2.0, secondsAgo = 1),
            change("fresh", 0.1, secondsAgo = 30),
        )
        assertEquals(setOf("fresh"), Lineup.freshScorers(changes, at))
        // The same answer each second until one goes out, so the island redraws only then.
        assertEquals(Lineup.freshScorers(changes, at), Lineup.freshScorers(changes, at.plusSeconds(8)))
        assertEquals(emptySet<String>(), Lineup.freshScorers(changes, at.plusSeconds(9)))
        assertEquals(emptySet<String>(), Lineup.freshScorers(emptyList(), at))
    }
}

class GameMatchTest {
    private val games = Snapshot.games.values

    private fun match(title: String?, description: String? = null) = GameMatch.gameFor(title, description, games)?.id

    @Test
    fun `a title with both nicknames`() {
        assertEquals("990008", match("NFL Football: Eagles at Cowboys"))
        assertEquals("990010", match("49ers @ Rams"))
        assertEquals("990012", match("SUNDAY NIGHT FOOTBALL: SEAHAWKS VS. COMMANDERS"))
    }

    @Test
    fun `a title with both places`() {
        assertEquals("990008", match("Philadelphia at Dallas"))
        assertEquals("990011", match("NFL: Kansas City Chiefs at Denver Broncos"))
    }

    @Test
    fun `the description when the title doesn't say`() {
        assertEquals("990012", match("Sunday Night Football", "The Seahawks visit the Commanders."))
        assertNull(match("Sunday Night Football", "Highlights from around the league."))
    }

    @Test
    fun `one team, or a word inside another, isn't a match`() {
        assertNull(match("Eagles Postgame Live"))
        assertNull(match("NFL RedZone"))
        assertNull(match(null))
        assertNull(match("The Ramsbottom Cowboys"))
    }

    @Test
    fun `places that fit two games are none`() {
        val rams = game("1", "LAR", "Rams", "NYG", "Giants")
        val chargers = game("2", "LAC", "Chargers", "NYJ", "Jets")
        assertNull(GameMatch.gameFor("Los Angeles at New York", null, listOf(rams, chargers)))
        assertEquals("2", GameMatch.gameFor("Chargers at Jets", null, listOf(rams, chargers))?.id)
        assertEquals("1", GameMatch.gameFor("Los Angeles at New York", null, listOf(rams))?.id)
    }

    private fun game(id: String, away: String, awayName: String, home: String, homeName: String) =
        Game(id = id, home = TeamRef(home, homeName), away = TeamRef(away, awayName), status = GameStatus.Live)
}

class FantasyLayoutTest {
    @Test
    fun `side by side with both columns open, centered vertically`() {
        assertEquals(FantasyLayout.Box(440f, 243f, 1040f, 585f), FantasyLayout.picture(leftOpen = true, rightOpen = true, under = 76f))
    }

    @Test
    fun `the picture grows into a column that's empty, as far as the rows under it allow`() {
        assertEquals(FantasyLayout.Box(36f, 129f, 1444f, 812f), FantasyLayout.picture(leftOpen = false, rightOpen = true, under = 76f))
        assertEquals(FantasyLayout.Box(180f, 96f, 1561f, 878f), FantasyLayout.picture(leftOpen = false, rightOpen = false, under = 76f))
    }

    @Test
    fun `the columns`() {
        assertEquals(FantasyLayout.Box(36f, 96f, 380f, 70f), FantasyLayout.dockedIsland(IslandColumn.Left, 70f))
        assertEquals(FantasyLayout.Box(1504f, 96f, 380f, 954f), FantasyLayout.dockedPanel(islandHeight = null))
        assertEquals(FantasyLayout.Box(1504f, 182f, 380f, 868f), FantasyLayout.dockedPanel(islandHeight = 70f))
        assertEquals(FantasyLayout.Box(1324f, 96f, 560f, 948f), FantasyLayout.overlayPanel(guideVisible = false))
        // Clear of the Fantasy Guide strip while it's open.
        assertEquals(FantasyLayout.Box(1324f, 96f, 560f, 722f), FantasyLayout.overlayPanel(guideVisible = true))
    }

    @Test
    fun `the island's nine spots`() {
        assertEquals(FantasyLayout.Box(760f, 36f, 400f, 60f), FantasyLayout.island(IslandSpot.TopCenter, 400f, 60f))
        assertEquals(FantasyLayout.Box(36f, 96f, 400f, 60f), FantasyLayout.island(IslandSpot.TopLeft, 400f, 60f, topBarVisible = true))
        assertEquals(FantasyLayout.Box(760f, 510f, 400f, 60f), FantasyLayout.island(IslandSpot.MiddleCenter, 400f, 60f))
        assertEquals(FantasyLayout.Box(1484f, 984f, 400f, 60f), FantasyLayout.island(IslandSpot.BottomRight, 400f, 60f))
        assertEquals(FantasyLayout.Box(1484f, 758f, 400f, 60f), FantasyLayout.island(IslandSpot.BottomRight, 400f, 60f, guideVisible = true))
    }

    @Test
    fun `moving the island`() {
        assertEquals(IslandSpot.TopLeft, FantasyLayout.move(IslandSpot.TopLeft, Move.Left))
        assertEquals(IslandSpot.TopRight, FantasyLayout.move(IslandSpot.TopCenter, Move.Right))
        assertEquals(IslandSpot.MiddleRight, FantasyLayout.move(IslandSpot.TopRight, Move.Down))
        assertEquals(IslandSpot.BottomRight, FantasyLayout.move(IslandSpot.MiddleRight, Move.Down))
        assertEquals(IslandSpot.BottomRight, FantasyLayout.move(IslandSpot.BottomRight, Move.Down))
        assertEquals(IslandSpot.MiddleCenter, FantasyLayout.move(IslandSpot.BottomCenter, Move.Up))
        assertEquals(IslandSpot.TopCenter, FantasyLayout.move(IslandSpot.MiddleCenter, Move.Up))
    }
}
