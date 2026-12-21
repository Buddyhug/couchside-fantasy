package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PregameLineTest {
    private fun game(status: GameStatus, line: String? = null, total: Double? = null) = Game(
        id = "g", home = TeamRef("CIN", "Bengals"), away = TeamRef("KC", "Chiefs"), status = status, line = line, overUnder = total,
    )

    @Test
    fun `a game that hasn't started reads its line and total`() {
        assertEquals("KC -2.5 · O/U 46.5", FantasyText.lineText(game(GameStatus.Pre, "KC -2.5", 46.5)))
        assertEquals("O/U 47", FantasyText.lineText(game(GameStatus.Pre, null, 47.0)))
    }

    @Test
    fun `nothing once it's on, or with no line`() {
        assertNull(FantasyText.lineText(game(GameStatus.Live, "KC -2.5", 46.5)))
        assertNull(FantasyText.lineText(game(GameStatus.Pre)))
    }
}
