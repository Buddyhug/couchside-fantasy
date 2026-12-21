package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.sports.Broadcast
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsChannel
import com.buddyhug.couchside.core.sports.SportsChannelIndex
import com.buddyhug.couchside.core.sports.SportsChannels
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsLeague
import com.buddyhug.couchside.core.sports.SportsListing
import com.buddyhug.couchside.core.sports.SportsSource
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.core.sports.SportsTeam
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** Real NBA games from ESPN on Dec 21 2026 (the bridge's own message); the channels and guides are made up, as in bridge/test/match-sports.test.ts. */
class SportsChannelsTests {
    private val nba = SportsFixture.nba
    /** Knicks @ Cavaliers, 7:00 PM ET, national on NBCSN. */
    private val knicks = nba.games.first { it.id == "401910160" }
    private val tip: Instant = Instant.parse("2026-12-22T00:00:00Z")

    private fun channel(id: String, name: String, group: String? = null, number: String? = null) = SportsChannel(id, name, number, group)
    private fun program(title: String, summary: String? = null, start: Instant = tip, minutes: Long = 150) = GuideProgram(title, summary, start, start + Duration.ofMinutes(minutes))
    private fun source(channels: List<SportsChannel>, vararg on: Pair<String, GuideProgram>, id: String = "iptv") =
        SportsSource(SportsChannelIndex(id, channels), on.map { (channel, program) -> SportsListing(listOf(channel), listOf(program)) })

    private fun matches(game: SportsGame, vararg sources: SportsSource, others: List<SportsGame> = emptyList()): List<ChannelMatch> =
        runBlocking { SportsChannels.find(listOf(game) + others, sources.toList()) }["${game.league}:${game.id}"].orEmpty()

    private fun names(game: SportsGame, vararg sources: SportsSource) = matches(game, *sources).map { it.channelName }

    @Test
    fun `finds the network ESPN lists by the channel's name alone, with no guide`() {
        val tv = source(listOf(channel("1", "US: NBCSN HD", number = "206"), channel("2", "US: NBC Sports Boston"), channel("3", "Cooking")))
        val match = matches(knicks, tv).single()
        assertEquals("US: NBCSN HD", match.channelName)
        assertEquals("iptv", match.sourceId)
        assertEquals("1", match.channelId)
        assertEquals(206.0, match.channelNumber)
        assertEquals(0.35, match.confidence)
    }

    @Test
    fun `puts a channel whose guide lists the game before the network, and finds the teams in the summary`() {
        val channels = listOf(channel("n", "US: NBCSN HD"), channel("a", "Sports 7"), channel("b", "Sports 8"))
        val tv = source(
            channels,
            "a" to program("NBA Basketball: New York Knicks at Cleveland Cavaliers"),
            "b" to program("NBA Basketball", "The Knicks visit the Cavaliers."),
        )
        assertEquals(listOf("Sports 7", "Sports 8", "US: NBCSN HD"), names(knicks, tv))
    }

    @Test
    fun `turns down pregame shows, talk shows, other levels, another time and games that are over`() {
        val channels = listOf(channel("a", "One"))
        fun with(program: GuideProgram, game: SportsGame = knicks) = names(game, source(channels, "a" to program))
        val listed = program("NBA: Knicks at Cavaliers")
        assertEquals(listOf("One"), with(listed))
        assertEquals(emptyList<String>(), with(program("NBA Pregame: Knicks at Cavaliers")))
        assertEquals(emptyList<String>(), with(program("NBA Today", "Knicks, Cavaliers and more.")))
        assertEquals(emptyList<String>(), with(program("College Basketball: Knicks at Cavaliers")))
        assertEquals(emptyList<String>(), with(program("Knicks at Cavaliers")))
        assertEquals(emptyList<String>(), with(program("NBA: Knicks at Cavaliers", start = tip - Duration.ofHours(7))))
        assertEquals(emptyList<String>(), with(listed, knicks.copy(status = SportsStatus.Final)))
    }

    @Test
    fun `drops a network whose own listing is something else, copies of it with no listing too`() {
        val channels = listOf(channel("1", "NBCSN HD"), channel("2", "NBCSN 4K"))
        assertEquals(emptyList<String>(), names(knicks, source(channels, "1" to program("Premier League Darts"))))
        assertEquals(emptyList<String>(), names(knicks, source(channels, "1" to program("NBA Basketball: Heat at Bulls"))))
        // A listing that only says the sport can be the game.
        assertEquals(listOf("NBCSN 4K", "NBCSN HD"), names(knicks, source(channels, "1" to program("NBA Basketball"))))
    }

    @Test
    fun `matches a channel named for the game unless its time is another`() {
        val tv = source(
            listOf(
                channel("1", "NBA 04: Knicks @ Cavaliers 7:00 PM ET"),
                channel("2", "NBA 05: Knicks @ Cavaliers 1:00 PM ET"),
                channel("3", "NBA 06: Knicks vs Cavaliers (12/14)"),
                channel("4", "Knicks @ Cavaliers", group = "Movies"),
                channel("5", "NY vs CLE 4PM PT", group = "NBA Events"),
            ),
        )
        assertEquals(setOf("NBA 04: Knicks @ Cavaliers 7:00 PM ET", "NY vs CLE 4PM PT"), names(knicks, tv).toSet())
    }

    @Test
    fun `reads the ways providers write a network's name`() {
        assertEquals("espn", SportsChannels.bareName("US: ESPN 4K 60FPS"))
        assertEquals("espn", SportsChannels.bareName("US ★ ESPN ᴴᴰ").removePrefix("us "))
        assertEquals("nhl network", SportsChannels.bareName("[US] NHL Network HD"))
        assertEquals("espn+", SportsChannels.bareName("ESPN+"))
        val espn = knicks.copy(broadcasts = listOf(Broadcast("ESPN")))
        val tv = source(listOf("US ★ ESPN ᴴᴰ", "USA ESPN (H)", "US| ESPN FHD", "ESPN2 HD", "ESPN+ 14", "UK: TNT Sports 1").mapIndexed { i, n -> channel("$i", n) })
        assertEquals(setOf("US ★ ESPN ᴴᴰ", "USA ESPN (H)", "US| ESPN FHD"), names(espn, tv).toSet())
        val usa = knicks.copy(broadcasts = listOf(Broadcast("USA Net")))
        assertEquals(listOf("US: USA Network HD"), names(usa, source(listOf(channel("1", "US: USA Network HD")))))
    }

    private fun nfl(id: String, away: String, home: String, start: String = "2026-12-20T18:00:00Z") = SportsGame(
        id, "nfl", start, SportsStatus.Pre,
        home = SportsTeam(abbr = home.take(3).uppercase(), name = home, displayName = home), away = SportsTeam(abbr = away.take(3).uppercase(), name = away, displayName = away),
        broadcasts = listOf(Broadcast("FOX")),
    )

    @Test
    fun `takes your market's station for a network's only game, and needs a listing when it has several`() {
        val tv = listOf(channel("1", "FOX 5 New York WNYW"), channel("2", "FOX 29 Philadelphia"), channel("3", "US: FOX HD"), channel("4", "FOX News"))
        val giants = nfl("1", "Giants", "Eagles")
        val bears = nfl("2", "Bears", "Lions")
        assertEquals(listOf("FOX 5 New York WNYW", "US: FOX HD"), names(giants, source(tv)))
        assertEquals(emptyList<ChannelMatch>(), matches(giants, source(tv), others = listOf(bears)))
        val listed = source(tv, "1" to program("NFL Football: Giants at Eagles", start = Instant.parse(giants.start!!)))
        assertEquals(listOf("FOX 5 New York WNYW"), matches(giants, listed, others = listOf(bears)).map { it.channelName })
        assertEquals(listOf("FOX 5 New York WNYW", "US: FOX HD"), matches(giants, source(tv), others = listOf(bears.copy(start = "2026-12-20T21:25:00Z"))).map { it.channelName })
    }

    @Test
    fun `asks the guide about networks of games on soon first, then the league's channels, up to a limit`() {
        val index = SportsChannelIndex("iptv", listOf(channel("a", "Cooking"), channel("l", "NBA 01"), channel("n", "NBCSN HD")) + (1..100).map { channel("x$it", "NBA Pass $it") })
        val worth = SportsChannels.worthListing(listOf(knicks), index, tip - Duration.ofHours(2))
        assertEquals(listOf("n", "l", "x1"), worth.take(3))
        assertEquals(60, worth.size)
        assertEquals(emptyList<String>(), SportsChannels.worthListing(listOf(knicks), index, tip - Duration.ofHours(12)))
    }

    @Test
    fun `fills in only the games the bridge sent no channel for`() {
        val mine = matches(knicks, source(listOf(channel("1", "NBCSN"))))
        val found = mapOf("nba:${knicks.id}" to mine)
        val unpaired = SportsState(listOf(nba.copy(matches = emptyList())))
        val row = SportsBoard.view(SportsChannels.fill(unpaired, found)).let { listOfNotNull(it.spotlight) + it.live + it.upcoming }.first { it.game.id == knicks.id }
        assertEquals("NBCSN", row.bestChannel?.channelName)
        // The bridge's own channels for it stay as they are.
        assertTrue(nba.matches.any { it.gameId == knicks.id })
        assertEquals(nba.matches, SportsChannels.fill(SportsState(listOf(nba)), found).leagues.single().matches)

        val game = nfl("9", "Giants", "Eagles")
        val state = SportsState(listOf(SportsLeague("nfl", games = listOf(game))))
        assertEquals(mine, SportsChannels.fillNfl(state, emptyList(), mapOf("nfl:9" to mine)))
        val bridge = listOf(ChannelMatch("9", "xtream", "7", channelName = "Seven"))
        assertEquals(bridge, SportsChannels.fillNfl(state, bridge, mapOf("nfl:9" to mine)))
    }

    @Test
    fun `looks again when a game or its network changes, not when a score does`() {
        val before = SportsChannels.signature(listOf(knicks))
        assertEquals(before, SportsChannels.signature(listOf(knicks.copy(status = SportsStatus.Live, home = knicks.home.copy(score = 2)))))
        assertTrue(before != SportsChannels.signature(listOf(knicks.copy(broadcasts = listOf(Broadcast("TNT"))))))
    }

    @Test
    fun `reads a big source and a full guide quickly`() {
        val channels = (0 until 30_000).map { channel("$it", if (it % 50 == 0) "US: NBCSN HD" else "Channel $it HD", group = "Sports") }
        val listings = (0 until 3_000).map { i -> SportsListing(listOf("$i"), (0..10).map { h -> program(if (h % 3 == 0) "NBA Basketball: Heat at Bulls" else "Show $h", "A long summary of what happens in this program.", tip + Duration.ofHours(h - 5L), 60) }) }
        val started = System.nanoTime()
        val found = runBlocking { SportsChannels.find(nba.games, listOf(SportsSource(SportsChannelIndex("iptv", channels), listings))) }
        val ms = (System.nanoTime() - started) / 1_000_000
        println("30,000 channels, 33,000 programs, ${nba.games.size} games: $ms ms")
        assertTrue(found.isNotEmpty())
        assertTrue(ms < 10_000, "$ms ms")
    }
}
