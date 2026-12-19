package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.ChannelQuality
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyLayout
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.TeamRef
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class FantasyGuideTest {
    private val at = Instant.parse("2026-12-20T18:30:00Z")

    private fun game(
        id: String,
        away: String,
        home: String,
        status: GameStatus = GameStatus.Live,
        awayScore: Int = 14,
        homeScore: Int = 10,
        kickoff: String = "2026-12-20T18:00:00Z",
    ) = Game(
        id = id,
        week = 16,
        kickoff = kickoff,
        home = TeamRef(home, home),
        away = TeamRef(away, away),
        status = status,
        homeScore = homeScore,
        awayScore = awayScore,
    )

    @Test
    fun `decodes matches in snapshot and matches messages`() {
        val matchesJson = """
            {
              "t": "matches",
              "v": 1,
              "matches": [
                {
                  "gameId": "g1",
                  "sourceId": "m3u",
                  "channelId": "4.1",
                  "channelNumber": 4.1,
                  "channelName": "KBBB Sports 4",
                  "confidence": 0.67,
                  "isManual": false
                },
                {
                  "gameId": "g2",
                  "sourceId": "xtream",
                  "channelId": "104",
                  "channelNumber": 104,
                  "channelName": "FOX 4K UHD",
                  "confidence": 1.0,
                  "isManual": true,
                  "quality": "uhd"
                }
              ]
            }
        """.trimIndent()

        val message = BridgeProtocol.decode(matchesJson) as ServerMessage.MatchesChanged
        assertEquals(2, message.matches.size)
        assertEquals(
            ChannelMatch("g1", "m3u", "4.1", 4.1, "KBBB Sports 4", 0.67, false, null),
            message.matches[0],
        )
        assertEquals(
            ChannelMatch("g2", "xtream", "104", 104.0, "FOX 4K UHD", 1.0, true, ChannelQuality.Uhd),
            message.matches[1],
        )

        val state = Fantasy.reduce(FantasyState(), message, at)
        assertEquals(listOf(message.matches[0]), state.matchesFor("g1"))
        assertEquals(listOf(message.matches[1]), state.matchesFor("g2"))
        assertEquals(emptyList<ChannelMatch>(), state.matchesFor("g9"))
    }

    @Test
    fun `encodes match override pick and clear`() {
        val pick = BridgeProtocol.json.parseToJsonElement(
            BridgeProtocol.matchOverride("g1", "m3u", "6070"),
        ) as JsonObject
        assertEquals("match.override", pick["t"]?.jsonPrimitive?.content)
        assertEquals(1, pick["v"]?.jsonPrimitive?.int)
        assertEquals("g1", pick["gameId"]?.jsonPrimitive?.content)
        assertEquals("m3u", pick["sourceId"]?.jsonPrimitive?.content)
        assertEquals("6070", pick["channelId"]?.jsonPrimitive?.content)

        val clear = BridgeProtocol.json.parseToJsonElement(
            BridgeProtocol.matchOverride("g1", null, null),
        ) as JsonObject
        assertEquals("match.override", clear["t"]?.jsonPrimitive?.content)
        assertEquals("g1", clear["gameId"]?.jsonPrimitive?.content)
        assertNull(clear["sourceId"])
        assertEquals(JsonNull, clear["channelId"])
    }

    @Test
    fun `ranks games by your live players first, then opponent players, with pre and final below`() {
        val snapshot = Snapshot.message
        val matchup = snapshot.matchup!!
        val games = snapshot.games
        val matches = listOf(
            ChannelMatch("990011", "xtream", "101", 101.0, "CBS HD", 0.83, false, ChannelQuality.Hd),
        )

        val cards = FantasyGuide.cards(games, matchup, matches)
        assertEquals(games.size, cards.size)

        // Every live game with your starters ranks above final/pregame games without enough starters to overtake them.
        val first = cards.first()
        assertTrue(first.game.isOn)
        assertTrue(first.mine.isNotEmpty())

        // Matches attach to their game card.
        val kcDen = cards.first { it.game.id == "990011" }
        assertEquals("101", kcDen.bestMatch?.channelId)
    }

    @Test
    fun `formats player short names, channel numbers, source badges, and matchup lines`() {
        assertEquals("Chase", FantasyGuide.shortName("Ja'Marr Chase"))
        assertEquals("Harrison Jr.", FantasyGuide.shortName("Marvin Harrison Jr."))
        assertEquals("Ravens", FantasyGuide.shortName("Ravens"))

        assertEquals("6070", FantasyGuide.channelNumber(6070.0))
        assertEquals("4.1", FantasyGuide.channelNumber(4.1))
        assertNull(FantasyGuide.channelNumber(null))

        assertEquals("No channel", FantasyGuide.sourceBadge(null))
        assertEquals(
            "🌐 IPTV · CH 104",
            FantasyGuide.sourceBadge(ChannelMatch("g1", "xtream", "104", 104.0, "FOX HD")),
        )
        assertEquals(
            "📡 TV · CH 4.1",
            FantasyGuide.sourceBadge(ChannelMatch("g1", "m3u", "4.1", 4.1, "KBBB Sports 4")),
        )
        assertEquals(
            "↗ App · Peacock",
            FantasyGuide.sourceBadge(ChannelMatch("g1", "app", "peacock", null, "Peacock")),
        )

        assertEquals("BUF vs NYJ", FantasyGuide.matchupLine(game("g1", "BUF", "NYJ", GameStatus.Pre)))
        assertEquals("BUF 14 vs NYJ 10", FantasyGuide.matchupLine(game("g1", "BUF", "NYJ", GameStatus.Live)))
        assertEquals("● LIVE", FantasyGuide.statusLabel(game("g1", "BUF", "NYJ", GameStatus.Live)))
        assertEquals("FINAL", FantasyGuide.statusLabel(game("g1", "BUF", "NYJ", GameStatus.Final)))
        assertEquals("LATER", FantasyGuide.statusLabel(game("g1", "BUF", "NYJ", GameStatus.Pre)))
    }

    @Test
    fun `maps bridge source ids to local source kinds`() {
        assertTrue(FantasyGuide.sourceMatches("xtream", SourceKind.XTREAM, "uuid-1"))
        assertFalse(FantasyGuide.sourceMatches("xtream", SourceKind.M3U, "uuid-2"))
        assertTrue(FantasyGuide.sourceMatches("m3u", SourceKind.M3U, "uuid-2"))
        assertTrue(FantasyGuide.sourceMatches("uuid-2", SourceKind.M3U, "uuid-2"))
    }

    @Test
    fun `places guide strip full width in overlay and between open columns in side by side`() {
        val overlay = FantasyLayout.guideStrip(side = false, leftOpen = true, rightOpen = true)
        assertEquals(FantasyLayout.MARGIN, overlay.x)
        assertEquals(FantasyLayout.WIDTH - 2 * FantasyLayout.MARGIN, overlay.width)
        assertEquals(FantasyLayout.HEIGHT - FantasyLayout.BOTTOM - FantasyLayout.GUIDE_HEIGHT, overlay.y)

        val docked = FantasyLayout.guideStrip(side = true, leftOpen = true, rightOpen = true)
        val expectedLeft = FantasyLayout.MARGIN + FantasyLayout.COLUMN + FantasyLayout.GAP
        val expectedRight = FantasyLayout.WIDTH - FantasyLayout.MARGIN - FantasyLayout.COLUMN - FantasyLayout.GAP
        assertEquals(expectedLeft, docked.x)
        assertEquals(expectedRight - expectedLeft, docked.width)
    }
}
