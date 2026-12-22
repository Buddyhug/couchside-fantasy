package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.sports.GameCard
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsColors
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsShelf
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.core.sports.rightNow
import com.buddyhug.couchside.core.sports.shelves
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

/** The Sports tab's rows of game cards, on the real Dec 21 games. */
class SportsShelvesTests {
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-12-21T19:05:00Z")
    private val knicks = "401910160"

    private fun row(id: String = knicks, followed: Set<String> = emptySet()): SportsRow =
        SportsBoard.view(SportsState(listOf(SportsFixture.nba, SportsFixture.ncaaf)), followed = followed).shelves().flatMap { it.rows }.first { it.game.id == id }

    @Test
    fun `a row for each league in the bridge's order, games on first and over last`() {
        val shelves = SportsBoard.view(SportsState(listOf(SportsFixture.nba, SportsFixture.ncaaf))).shelves()
        assertEquals(listOf("NBA", "College Football"), shelves.map { it.title })
        assertEquals(SportsFixture.nba.games.size, shelves[0].rows.size)
        val college = shelves[1].rows.map { it.game }
        assertEquals(SportsFixture.ncaaf.games.size, college.size)
        assertTrue(college.first().isOn)
        assertTrue(college.last().isDone)
        assertTrue(college.dropWhile { !it.isDone }.all { it.isDone })
    }

    @Test
    fun `followed teams' games come first in a row of their own, and stay in their league's`() {
        val shelves = SportsBoard.view(SportsState(listOf(SportsFixture.nba, SportsFixture.ncaaf)), followed = setOf("nba:NY", "ncaaf:APP")).shelves()
        assertEquals(SportsShelf.FOR_YOU, shelves.first().key)
        assertEquals(listOf("401874407", knicks), shelves.first().rows.map { it.game.id })
        assertEquals(knicks, shelves[1].rows.first().game.id)
    }

    @Test
    fun `fantasy starters' games are for you too`() {
        val message = Snapshot.message
        val cards = FantasyGuide.cards(message.games, message.matchup, message.matches)
        val shelves = SportsBoard.view(SportsState(listOf(SportsFixture.nfl)), cards).shelves()
        val mine = shelves.first()
        assertTrue(mine.isForYou)
        assertTrue(mine.rows.isNotEmpty() && mine.rows.all { it.hasStakes })
        val card = GameCard.of(mine.rows.first { it.yours.isNotEmpty() }, now, zone, forYou = true)
        assertTrue(card.yours!!.isNotBlank())
    }

    @Test
    fun `Home gets the games on now, then those to come, a followed team's first, and none that are over`() {
        val view = SportsBoard.view(SportsState(listOf(SportsFixture.nba, SportsFixture.ncaaf)), followed = setOf("ncaaf:APP"))
        val every = view.rightNow(100).map { it.game }
        assertTrue(every.none { it.isDone })
        assertTrue(every.dropWhile { it.isOn }.none { it.isOn })
        assertEquals("401874407", every.first().id)
        assertEquals(every.take(2), view.rightNow(2).map { it.game })
    }

    @Test
    fun `a league with no games has no row`() {
        assertTrue(SportsBoard.view(SportsState(listOf(SportsFixture.nba.copy(games = emptyList())))).shelves().isEmpty())
    }

    @Test
    fun `a card before the start has the time and the channels`() {
        val card = GameCard.of(row(), now, zone)
        assertNull(card.pill)
        assertNull(card.score)
        assertEquals("7:00 PM", card.middle)
        assertEquals("Tonight at 7:00 PM", card.line)
        assertEquals("US: MSG 4K and 1 more", card.where)
        val mine = GameCard.of(row(followed = setOf("nba:NY")), now, zone, forYou = true)
        assertEquals("You follow the Knicks", mine.line)
        val other = row("401910161")
        assertEquals("Finding its channel…", GameCard.of(other, now, zone, finding = true).where)
        assertEquals("Not in your guide", GameCard.of(other, now, zone).where)
        assertEquals("Tomorrow at 7:00 PM", GameCard.of(other, now.minusSeconds(86_400), zone).line)
        assertEquals("Mon, Dec 21 at 7:00 PM", GameCard.of(other, now.minusSeconds(4 * 86_400), zone).line)
    }

    @Test
    fun `a card for a game on, over, or with hidden scores`() {
        val live = row("401874407")
        val card = GameCard.of(live, now, zone)
        assertTrue(card.isLive)
        assertEquals("1:55 - 4th", card.pill)
        assertEquals(live.game.away.score to live.game.home.score, card.score)
        assertEquals("Started 11:00 AM", card.line)
        assertEquals("RED ZONE · 1:55 - 4th", GameCard.of(live.copy(game = live.game.copy(redZone = true)), now, zone).pill)

        val hidden = GameCard.of(live.copy(game = live.game.copy(scoreHidden = true)), now, zone)
        assertNull(hidden.score)
        assertEquals("Hidden", hidden.middle)

        val over = GameCard.of(live.copy(game = live.game.copy(status = SportsStatus.Final, detail = "Final/OT")), now, zone)
        assertEquals("Final/OT", over.pill)
        assertNull(over.where)
        assertEquals("Today at 11:00 AM", over.line)
    }

    @Test
    fun `card colors stay dark enough for white text, whatever the team's color`() {
        fun parts(color: Long) = listOf(16, 8, 0).map { ((color shr it) and 0xFF).toInt() }
        for (hex in listOf("ffffff", "000000", "fdb927", "1d428a", "860038", "00ff00")) {
            val card = SportsColors.card(hex)!!
            assertEquals(0xFFL, card ushr 24)
            val rgb = parts(card)
            assertTrue((rgb.max() + rgb.min()) / 2 <= 44, "$hex became $rgb")
        }
        val cavs = parts(SportsColors.card("860038")!!)
        assertTrue(cavs[0] > cavs[1] && cavs[0] > cavs[2], "a wine team stays red: $cavs")
        assertNotEquals(SportsColors.card("860038"), SportsColors.backdrop("860038"))
        assertNull(SportsColors.card(null))
        assertNull(SportsColors.card("red"))
    }
}
