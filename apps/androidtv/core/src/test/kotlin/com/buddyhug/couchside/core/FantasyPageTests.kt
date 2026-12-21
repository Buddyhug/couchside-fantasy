package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyPage
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.StarterTag
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class FantasyPageTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-12-20T19:12:00Z") // 2:12 PM ET

    private fun game(id: String, away: String, home: String, status: GameStatus, kickoff: String, redZone: Boolean = false) = Game(
        id = id, week = 16, kickoff = kickoff, home = TeamRef(home, home), away = TeamRef(away, away),
        status = status, redZone = redZone, quarter = if (status == GameStatus.Live) 4 else null,
    )

    private fun p(id: String, name: String, slot: String, gameId: String?, state: PlayerState, points: Double = 0.0, injury: String? = null) =
        FantasyPlayer(id = id, name = name, pos = slot, slot = slot, nflTeam = "X", gameId = gameId, points = points, state = state, injuryStatus = injury)

    private val games = listOf(
        game("buf-mia", "BUF", "MIA", GameStatus.Live, "2026-12-20T18:00:00Z", redZone = true),
        game("kc-den", "KC", "DEN", GameStatus.Live, "2026-12-20T18:00:00Z"),
        game("sf-sea", "SF", "SEA", GameStatus.Half, "2026-12-20T18:00:00Z"),
        game("nyj-ne", "NYJ", "NE", GameStatus.Live, "2026-12-20T18:00:00Z"),
        game("dal-phi", "DAL", "PHI", GameStatus.Pre, "2026-12-20T21:25:00Z"),
        game("gb-chi", "GB", "CHI", GameStatus.Pre, "2026-12-21T01:20:00Z"),
        game("nyg-was", "NYG", "WAS", GameStatus.Final, "2026-12-20T18:00:00Z"),
        game("lv-lac", "LV", "LAC", GameStatus.Pre, "2026-12-22T01:15:00Z"),
    ).associateBy { it.id }

    private val me = FantasyTeam(
        teamId = "1", teamName = "Mine", points = 104.6, projectedFinal = 128.3,
        roster = listOf(
            p("allen", "Josh Allen", "QB", "buf-mia", PlayerState.RedZone, 21.4),
            p("cook", "James Cook", "RB", "buf-mia", PlayerState.RedZone, 14.2),
            p("hall", "Breece Hall", "RB", "nyg-was", PlayerState.Final, 16.8),
            p("lamb", "CeeDee Lamb", "WR", "dal-phi", PlayerState.Pre),
            p("kelce", "Travis Kelce", "TE", "kc-den", PlayerState.Live, 6.1),
            p("moore", "DJ Moore", "FLEX", "gb-chi", PlayerState.Pre, injury = "O"),
            p("aubrey", "Brandon Aubrey", "K", "dal-phi", PlayerState.Pre),
            p("walker", "Kenneth Walker III", "WR", "lv-lac", PlayerState.Pre, injury = "D"),
            p("bench", "Bench Guy", "BN", "nyj-ne", PlayerState.Live, 3.0),
        ),
    )
    private val opp = FantasyTeam(
        teamId = "2", teamName = "Theirs", points = 91.2, projectedFinal = 117.0,
        roster = listOf(
            p("waddle", "Jaylen Waddle", "WR", "buf-mia", PlayerState.Live, 9.8),
            p("cmc", "Christian McCaffrey", "RB", "sf-sea", PlayerState.Live, 17.3),
            p("love", "Jordan Love", "QB", "gb-chi", PlayerState.Pre),
            p("watson", "Christian Watson", "WR", "gb-chi", PlayerState.Pre),
        ),
    )
    private val matchup = Matchup(week = 16, status = MatchupStatus.Live, me = me, opp = opp, winChance = 64)
    private val state = FantasyState(
        matchup = matchup,
        games = games,
        matches = listOf(ChannelMatch("buf-mia", "src", "cbs", channelName = "CBS", confidence = 0.9)),
    )

    @Test
    fun `games that matter now are live games with matchup players, most at stake first, three at most`() {
        val view = FantasyPage.view(state, now, zone)
        assertEquals(listOf("buf-mia", "kc-den", "sf-sea"), view.focus.map { it.game.id })
        assertEquals("CBS", view.focus.first().bestMatch?.channelName)
    }

    @Test
    fun `starters skip the bench and carry a tag`() {
        val view = FantasyPage.view(state, now, zone)
        assertEquals(8, view.starters.size)
        val tags = view.starters.associate { it.player.id to (it.tag to it.label) }
        assertEquals(StarterTag.RedZone to "RED ZONE", tags["allen"])
        assertEquals(StarterTag.Final to "FINAL", tags["hall"])
        assertEquals(StarterTag.Later to "4:25", tags["lamb"])
        assertEquals(StarterTag.Live to "LIVE", tags["kelce"])
        assertEquals(StarterTag.Out to "OUT", tags["moore"])
    }

    @Test
    fun `heads up names out, doubtful and bye starters and never offers to change the lineup`() {
        val bye = me.copy(roster = me.roster + p("bye", "Bye Week", "TE", null, PlayerState.Bye))
        val view = FantasyPage.view(state.copy(matchup = matchup.copy(me = bye)), now, zone)
        assertEquals(
            listOf("FLEX DJ Moore is out", "WR Kenneth Walker III is doubtful", "TE Bye Week is on bye"),
            view.headsUp.map { it.title },
        )
        assertEquals("Change your lineup in your league's app before 8:20 PM. Couchside only reads your lineup.", view.headsUp[0].body)
        assertEquals("Change your lineup in your league's app before Mon 8:15 PM. Couchside only reads your lineup.", view.headsUp[1].body)
        assertTrue(view.headsUp.all { it.body.contains("only reads") })
    }

    @Test
    fun `still to play lists pregame games in kickoff order with who is in them`() {
        val view = FantasyPage.view(state, now, zone)
        assertEquals(listOf("dal-phi", "gb-chi", "lv-lac"), view.stillToPlay.map { it.card.game.id })
        assertEquals("4:25 PM", view.stillToPlay[0].time)
        assertEquals("Yours: Lamb, Aubrey", view.stillToPlay[0].who)
        assertEquals("Yours: Moore · Opponent: 2 players", view.stillToPlay[1].who)
        assertEquals("Mon 8:15 PM", view.stillToPlay[2].time)
        assertEquals("Yours: Walker", view.stillToPlay[2].who)
    }

    @Test
    fun `margin reads up, down, tied and final`() {
        assertEquals("Up 13.4", FantasyPage.margin(matchup))
        assertEquals("Down 13.4", FantasyPage.margin(matchup.copy(me = opp, opp = me)))
        assertEquals("Tied", FantasyPage.margin(matchup.copy(opp = opp.copy(points = 104.6))))
        assertEquals("Won by 13.4", FantasyPage.margin(matchup.copy(status = MatchupStatus.Final)))
    }

    @Test
    fun `no matchup gives an empty page`() {
        val view = FantasyPage.view(FantasyState(games = games), now, zone)
        assertTrue(view.focus.isEmpty() && view.starters.isEmpty() && view.headsUp.isEmpty() && view.stillToPlay.isEmpty())
        assertEquals(null, view.margin)
    }
}
