package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.sports.EspnSportsParser
import com.buddyhug.couchside.core.sports.MatchableChannel
import com.buddyhug.couchside.core.sports.SportFilter
import com.buddyhug.couchside.core.sports.SportGame
import com.buddyhug.couchside.core.sports.SportGameStatus
import com.buddyhug.couchside.core.sports.SportLeague
import com.buddyhug.couchside.core.sports.SportTeam
import com.buddyhug.couchside.core.sports.SportsCardModel
import com.buddyhug.couchside.core.sports.SportsChannelMatch
import com.buddyhug.couchside.core.sports.SportsMatchReason
import com.buddyhug.couchside.core.sports.SportsRanking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SportsCoreTests {

    @Test
    fun `parses ESPN multi-sport scoreboard leniently`() {
        val sample = """
            {
              "events": [
                {
                  "id": "401671801",
                  "date": "2026-12-20T21:25:00Z",
                  "competitions": [
                    {
                      "competitors": [
                        {
                          "homeAway": "home",
                          "score": "24",
                          "team": { "id": "12", "abbreviation": "KC", "shortDisplayName": "Chiefs", "displayName": "Kansas City Chiefs", "color": "E31837" },
                          "records": [{ "summary": "13-1" }]
                        },
                        {
                          "homeAway": "away",
                          "score": "21",
                          "team": { "id": "2", "abbreviation": "BUF", "shortDisplayName": "Bills", "displayName": "Buffalo Bills", "color": "00338D" },
                          "records": [{ "summary": "11-3" }]
                        }
                      ],
                      "status": {
                        "displayClock": "4:12",
                        "period": 3,
                        "type": { "name": "STATUS_IN_PROGRESS", "state": "in", "shortDetail": "4:12 - 3rd" }
                      },
                      "broadcasts": [{ "names": ["CBS"] }],
                      "situation": {
                        "isRedZone": true,
                        "possession": "2",
                        "shortDownDistanceText": "2nd & 7"
                      }
                    }
                  ]
                },
                {
                  "id": "broken-event"
                }
              ]
            }
        """.trimIndent()

        val parsed = EspnSportsParser.parse(sample, SportLeague.NFL)
        assertEquals(1, parsed.games.size)
        assertEquals(1, parsed.skipped)

        val g = parsed.games.first()
        assertEquals("401671801", g.id)
        assertEquals(SportGameStatus.LIVE, g.status)
        assertEquals("BUF", g.away.abbr)
        assertEquals(21, g.away.score)
        assertEquals("KC", g.home.abbr)
        assertEquals(24, g.home.score)
        assertEquals("13-1", g.home.record)
        assertTrue(g.redZone)
        assertEquals("2", g.possessionTeamId)
        assertEquals("2nd & 7", g.situationText)
        assertEquals(listOf("CBS"), g.broadcasts)
    }

    @Test
    fun `matches channels across bridge, EPG teams, and broadcast network with exclusions`() {
        val game = SportGame(
            id = "nba-1",
            league = SportLeague.NBA,
            status = SportGameStatus.LIVE,
            statusDetail = "Q4 2:15",
            startTimeEpochMs = 1_700_000_000_000L,
            away = SportTeam("13", "LAL", "Lakers", "Los Angeles Lakers", 104),
            home = SportTeam("2", "BOS", "Celtics", "Boston Celtics", 106),
            broadcasts = listOf("ESPN", "FOX"),
        )

        val channels = listOf(
            MatchableChannel("src1", "ch-news", "US: FOX News HD", isFavorite = true),
            MatchableChannel("src1", "ch-espn2", "US: ESPN2 HD"),
            MatchableChannel("src1", "ch-espn", "US: ESPN 4K 60FPS", isFavorite = true),
            MatchableChannel(
                "src1",
                "ch-epg",
                "NBA Pass 04",
                currentProgramTitle = "NBA Basketball: Lakers at Celtics",
            ),
        )

        val matches = SportsChannelMatch.match(game, channels)
        assertEquals(2, matches.size)
        // EPG both-teams match outranks network fallback
        assertEquals("ch-epg", matches[0].channelId)
        assertEquals(SportsMatchReason.EPG_TEAMS, matches[0].reason)
        // Broadcast fallback finds ESPN 4K and excludes FOX News and ESPN2
        assertEquals("ch-espn", matches[1].channelId)
        assertEquals(SportsMatchReason.BROADCAST_NETWORK, matches[1].reason)
        assertFalse(matches.any { it.channelId == "ch-news" || it.channelId == "ch-espn2" })
    }

    @Test
    fun `bridge match takes top priority for NFL games`() {
        val nflGame = SportGame(
            id = "401671801",
            league = SportLeague.NFL,
            status = SportGameStatus.LIVE,
            statusDetail = "Q3 4:12",
            startTimeEpochMs = 1_700_000_000_000L,
            away = SportTeam("2", "BUF", "Bills", "Buffalo Bills", 21),
            home = SportTeam("12", "KC", "Chiefs", "Kansas City Chiefs", 24),
            broadcasts = listOf("CBS"),
        )
        val channels = listOf(
            MatchableChannel("xt1", "ch-cbs", "US: CBS HD"),
            MatchableChannel("xt1", "ch-cbs-local", "WCBS Local 2 HD"),
        )
        val bridgeMatches = listOf(
            ChannelMatch(
                gameId = "401671801",
                sourceId = "xt1",
                channelId = "ch-cbs-local",
                channelName = "WCBS Local 2 HD",
                channelNumber = 2.0,
                confidence = 0.98,
            ),
        )
        val matches = SportsChannelMatch.match(nflGame, channels, bridgeMatches)
        assertNotNull(matches.firstOrNull())
        assertEquals("ch-cbs-local", matches.first().channelId)
        assertEquals(SportsMatchReason.BRIDGE, matches.first().reason)
    }

    @Test
    fun `ranks Red Zone fantasy games first and groups soccer leagues under Soccer filter`() {
        val rzNfl = SportsCardModel(
            game = SportGame(
                id = "nfl-1",
                league = SportLeague.NFL,
                status = SportGameStatus.LIVE,
                statusDetail = "Q3 4:12",
                startTimeEpochMs = 1000L,
                away = SportTeam("2", "BUF", "Bills", "Buffalo Bills", 21),
                home = SportTeam("12", "KC", "Chiefs", "Kansas City Chiefs", 24),
                redZone = true,
            ),
            myStarters = listOf(
                FantasyPlayer(
                    id = "p1",
                    name = "Josh Allen",
                    pos = "QB",
                    nflTeam = "BUF",
                    gameId = "nfl-1",
                    points = 22.4,
                    projected = 25.0,
                    state = PlayerState.RedZone,
                    slot = "QB",
                ),
            ),
            myRedZone = true,
        )
        val nbaLive = SportsCardModel(
            game = SportGame(
                id = "nba-1",
                league = SportLeague.NBA,
                status = SportGameStatus.LIVE,
                statusDetail = "Q4 1:05",
                startTimeEpochMs = 1000L,
                away = SportTeam("13", "LAL", "Lakers", "Los Angeles Lakers", 104),
                home = SportTeam("2", "BOS", "Celtics", "Boston Celtics", 105),
            ),
        )
        val eplLive = SportsCardModel(
            game = SportGame(
                id = "epl-1",
                league = SportLeague.EPL,
                status = SportGameStatus.LIVE,
                statusDetail = "67'",
                startTimeEpochMs = 1000L,
                away = SportTeam("ars", "ARS", "Arsenal", "Arsenal", 2),
                home = SportTeam("liv", "LIV", "Liverpool", "Liverpool", 2),
            ),
        )

        val all = SportsRanking.filterAndSection(listOf(nbaLive, eplLive, rzNfl), SportFilter.ALL_LIVE)
        assertEquals("nfl-1", all.featured?.game?.id)
        assertEquals(listOf("nfl-1", "epl-1", "nba-1"), all.live.map { it.game.id })

        val soccer = SportsRanking.filterAndSection(listOf(nbaLive, eplLive, rzNfl), SportFilter.SOCCER)
        assertEquals(1, soccer.live.size)
        assertEquals("epl-1", soccer.live.first().game.id)

        val counts = SportsRanking.liveCounts(listOf(nbaLive, eplLive, rzNfl))
        assertEquals(3, counts[SportFilter.ALL_LIVE])
        assertEquals(1, counts[SportFilter.NFL])
        assertEquals(1, counts[SportFilter.NBA])
        assertEquals(1, counts[SportFilter.SOCCER])
        assertEquals(0, counts[SportFilter.MLB])
    }
}
