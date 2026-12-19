package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Multiview
import com.buddyhug.couchside.core.fantasy.MultiviewAudio
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class MultiviewTest {
    private val at = Instant.parse("2026-12-20T18:30:00Z")

    private fun game(id: String, status: GameStatus = GameStatus.Live, redZone: Boolean = false) = Game(
        id = id,
        week = 16,
        kickoff = "2026-12-20T18:00:00Z",
        home = TeamRef("H$id", "Home$id"),
        away = TeamRef("A$id", "Away$id"),
        status = status,
        redZone = redZone,
        homeScore = 10,
        awayScore = 7,
    )

    @Test
    fun `respects stream limit and never consumes streams for pregame placeholders`() {
        val sources = listOf(
            SourceConfig(kind = SourceKind.XTREAM, label = "IPTV", maxStreams = 2),
            SourceConfig(kind = SourceKind.APP, label = "Peacock", maxStreams = 4),
        )
        assertEquals(2, Multiview.streamLimit(sources))

        val games = listOf(
            game("1", GameStatus.Live),
            game("2", GameStatus.Live),
            game("3", GameStatus.Live),
            game("4", GameStatus.Pre),
        )
        val matches = games.map { ChannelMatch(it.id, "xtream", it.id, it.id.toDouble(), "CH ${it.id}") }

        val tiles = Multiview.tiles(games, matchup = null, matches = matches, maxStreams = 2)
        assertEquals(4, tiles.size)
        assertEquals(2, tiles.count { it.usesStream })
        val preTile = tiles.first { it.game.id == "4" }
        assertFalse(preTile.usesStream)
        assertNull(preTile.match)
    }

    @Test
    fun `moves audio to red zone unless a 30-second manual hold is active`() {
        val g1 = game("1", GameStatus.Live, redZone = false)
        val g2 = game("2", GameStatus.Live, redZone = true)
        val matches = listOf(
            ChannelMatch("1", "xtream", "1", 1.0, "CH 1"),
            ChannelMatch("2", "xtream", "2", 2.0, "CH 2"),
        )
        val tiles = Multiview.tiles(listOf(g1, g2), matchup = null, matches = matches, maxStreams = 4)

        // Auto-follow picks the red-zone tile.
        val auto = Multiview.pickAudio(MultiviewAudio(), tiles, at)
        assertEquals("2", auto.activeGameId)

        // Manual click on tile 1 holds audio for 30s even while tile 2 is in red zone.
        val manual = Multiview.selectManually("1", at)
        assertEquals("1", Multiview.pickAudio(manual, tiles, at.plusSeconds(15)).activeGameId)

        // After 30s, auto-switch resumes and moves audio back to the red-zone tile.
        val expired = Multiview.pickAudio(manual, tiles, at.plusSeconds(31))
        assertEquals("2", expired.activeGameId)
        assertTrue(expired.manualHoldUntil == null)
    }
}
