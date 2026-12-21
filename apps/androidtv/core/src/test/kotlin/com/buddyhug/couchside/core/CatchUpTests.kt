package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.CatchUp
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameSheet
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Play
import com.buddyhug.couchside.core.fantasy.PlayKind
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class CatchUpTest {
    private val now = Instant.parse("2026-12-21T18:30:00Z")

    private fun sheet(status: GameStatus, plays: Int): GameSheet {
        val game = Game(id = "g1", home = TeamRef("NYJ", "Jets"), away = TeamRef("BUF", "Bills"), status = status)
        val list = (1..plays).map { Play(id = "p$it", gameId = "g1", wallTime = "2026-12-21T18:%02d:00Z".format(it), kind = PlayKind.Score, text = "TD $it") }
        return GameSheet.build(FantasyState(games = mapOf("g1" to game), plays = list), "g1", now, ZoneId.of("UTC"))!!
    }

    @Test
    fun `a live game with plays gets a toast with the count and the latest play`() {
        val alert = CatchUp.alert(sheet(GameStatus.Live, 3), now)!!
        assertEquals("Catch up: 3 key plays so far", alert.title)
        assertEquals(true, alert.subtitle.startsWith("Latest: TD 3"))
        assertEquals("Catch up: 1 key play so far", CatchUp.alert(sheet(GameStatus.Half, 1), now)!!.title)
    }

    @Test
    fun `no toast before kickoff, after the game, or with nothing to say`() {
        assertNull(CatchUp.alert(sheet(GameStatus.Pre, 2), now))
        assertNull(CatchUp.alert(sheet(GameStatus.Final, 2), now))
        assertNull(CatchUp.alert(sheet(GameStatus.Live, 0), now))
    }
}
