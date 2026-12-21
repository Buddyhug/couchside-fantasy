package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameReminders
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant

class GameRemindersTest {
    private fun stateWith(status: GameStatus, away: String = "BUF", home: String = "NYJ") = FantasyState(
        games = mapOf("g1" to Game(id = "g1", home = TeamRef(home, home), away = TeamRef(away, away), status = status)),
    )

    private val now = Instant.parse("2026-12-21T18:00:00Z")

    @Test
    fun `a favorite team's kickoff gives a Watch toast`() {
        val alert = GameReminders.kickoff(stateWith(GameStatus.Pre), stateWith(GameStatus.Live), setOf("NYJ"), now)!!
        assertEquals("g1", alert.watchGameId)
        assertEquals("NYJ kickoff", alert.title)
    }

    @Test
    fun `no toast for other teams, for a game already live, or without a before state`() {
        assertNull(GameReminders.kickoff(stateWith(GameStatus.Pre), stateWith(GameStatus.Live), setOf("KC"), now))
        assertNull(GameReminders.kickoff(stateWith(GameStatus.Live), stateWith(GameStatus.Live), setOf("NYJ"), now))
        assertNull(GameReminders.kickoff(null, stateWith(GameStatus.Live), setOf("NYJ"), now))
        assertNull(GameReminders.kickoff(stateWith(GameStatus.Pre), stateWith(GameStatus.Live), emptySet(), now))
    }

    @Test
    fun `either side of the game counts`() {
        val alert = GameReminders.kickoff(stateWith(GameStatus.Pre), stateWith(GameStatus.Live), setOf("BUF"), now)!!
        assertEquals("BUF kickoff", alert.title)
    }
}
