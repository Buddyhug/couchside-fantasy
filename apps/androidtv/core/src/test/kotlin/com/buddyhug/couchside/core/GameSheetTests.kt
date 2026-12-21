package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameSheet
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Play
import com.buddyhug.couchside.core.fantasy.PlayKind
import com.buddyhug.couchside.core.fantasy.PlaySide
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class GameSheetTest {
    private val now = Instant.parse("2026-12-21T18:30:00Z")
    private val game = Game(
        id = "g1", home = TeamRef("NYJ", "Jets"), away = TeamRef("BUF", "Bills"),
        status = GameStatus.Live, quarter = 2, clock = "4:12", homeScore = 7, awayScore = 14,
    )

    private fun play(id: String, time: String, gameId: String = "g1", kind: PlayKind = PlayKind.Score, pts: Double? = 6.0, side: PlaySide? = PlaySide.Me) =
        Play(id = id, gameId = gameId, wallTime = time, kind = kind, side = side, text = "Play $id", fantasyPoints = pts)

    @Test
    fun `no sheet for a game the bridge doesn't have`() {
        assertNull(GameSheet.build(FantasyState(), "nope", now, ZoneId.of("UTC")))
    }

    @Test
    fun `the sheet lists only this game's plays, oldest first, with the last eight`() {
        val plays = (1..10).map { play("p$it", "2026-12-21T18:%02d:00Z".format(it)) } +
            play("other", "2026-12-21T18:20:00Z", gameId = "g2")
        val state = FantasyState(games = mapOf("g1" to game), plays = plays.reversed())
        val sheet = GameSheet.build(state, "g1", now, ZoneId.of("UTC"))!!
        assertEquals(GameSheet.MAX_PLAYS, sheet.plays.size)
        assertEquals("Play p3", sheet.plays.first().text)
        assertEquals("Play p10", sheet.plays.last().text)
        assertEquals("+6.0", sheet.plays.first().points)
        assertEquals(true, sheet.plays.first().mine)
    }

    @Test
    fun `the score line uses the hidden-score text when a team is hidden`() {
        val hidden = game.copy(scoreHidden = true)
        val sheet = GameSheet.build(FantasyState(games = mapOf("g1" to hidden)), "g1", now, ZoneId.of("UTC"))!!
        assertEquals("BUF – · NYJ –", sheet.scoreLine)
    }
}
