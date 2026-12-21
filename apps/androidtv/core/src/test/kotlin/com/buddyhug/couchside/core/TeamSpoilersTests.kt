package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Play
import com.buddyhug.couchside.core.fantasy.PointsChange
import com.buddyhug.couchside.core.fantasy.TeamRef
import com.buddyhug.couchside.core.fantasy.TeamSpoilers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class TeamSpoilersTest {
    private fun game(id: String, away: String, home: String) = Game(
        id = id, home = TeamRef(home, home), away = TeamRef(away, away),
        status = GameStatus.Live, redZone = true, homeScore = 17, awayScore = 14,
    )

    private val state = FantasyState(
        games = mapOf("g1" to game("g1", "BUF", "NYJ"), "g2" to game("g2", "KC", "DEN")),
        plays = listOf(
            Play(id = "p1", gameId = "g1", wallTime = "2026-12-21T18:00:00Z"),
            Play(id = "p2", gameId = "g2", wallTime = "2026-12-21T18:00:00Z"),
        ),
        changes = listOf(
            PointsChange("a", "A", "WR", "NYJ", true, 6.0, 6.0, Instant.EPOCH),
            PointsChange("b", "B", "RB", "KC", true, 2.0, 2.0, Instant.EPOCH),
        ),
    )

    @Test
    fun `nothing hidden hands the same state back`() {
        assertSame(state, TeamSpoilers.apply(state, emptySet()))
        assertSame(state, TeamSpoilers.apply(state, setOf("MIA")))
    }

    @Test
    fun `a hidden team blanks its game, plays and scoring alerts`() {
        val out = TeamSpoilers.apply(state, setOf("NYJ"))
        val g1 = out.games.getValue("g1")
        assertTrue(g1.scoreHidden)
        assertEquals("–", g1.homeScoreText)
        assertEquals("–", g1.awayScoreText)
        assertFalse(g1.redZone)
        assertEquals(listOf("p2"), out.plays.map { it.id })
        assertEquals(listOf("KC"), out.changes.map { it.nflTeam })
        val g2 = out.games.getValue("g2")
        assertFalse(g2.scoreHidden)
        assertEquals("17", g2.homeScoreText)
    }

    @Test
    fun `either side of the game hides it`() {
        assertTrue(TeamSpoilers.hides(state.games.getValue("g1"), setOf("BUF")))
        assertTrue(TeamSpoilers.hides(state.games.getValue("g1"), setOf("NYJ")))
        assertFalse(TeamSpoilers.hides(state.games.getValue("g1"), setOf("KC")))
    }
}
