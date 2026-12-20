package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.TeamRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** HANDOFF 4.10: the Fantasy Guide counts every followed team, and tags the other teams' players. */
class GuideTeamsTest {
    private val home = "470.l.10001.t.3"
    private val work = "sleeper:987654.r.4"
    private val gA = Game("gA", 15, home = TeamRef("BUF", "Bills"), away = TeamRef("NYJ", "Jets"), status = GameStatus.Live)
    private val gB = Game("gB", 15, home = TeamRef("KC", "Chiefs"), away = TeamRef("DEN", "Broncos"), status = GameStatus.Live)

    private fun p(id: String, name: String, team: String, game: String) =
        FantasyPlayer(id, name, "WR", "WR", team, gameId = game, state = PlayerState.Live)

    private fun matchup(league: String, me: List<FantasyPlayer>, opp: List<FantasyPlayer> = emptyList()) = Matchup(
        week = 15,
        status = MatchupStatus.Live,
        leagueName = league,
        me = FantasyTeam("m-$league", "Me", 50.0, 100.0, me),
        opp = FantasyTeam("o-$league", "Opp", 50.0, 100.0, opp),
    )

    // Home league: one of yours in gA. Work league: two of yours in gB, and the home player
    // again (another provider's id, same name and team), so gB ranks first only by counting it.
    private val active = matchup("Doo Doo", listOf(p("y1", "Josh Allen", "BUF", "gA")))
    private val other = matchup(
        "Dynasty League",
        listOf(p("s1", "Travis Kelce", "KC", "gB"), p("s2", "Courtland Sutton", "DEN", "gB"), p("s9", "Josh Allen", "BUF", "gA")),
        listOf(p("s3", "Bo Nix", "DEN", "gB")),
    )
    private val teams = listOf(FollowedTeam(home, "470.l.10001", home, active), FollowedTeam(work, "sleeper:987654", work, other))

    @Test
    fun `ranks games by every followed team's distinct players`() {
        val alone = FantasyGuide.cards(listOf(gA, gB), active, emptyList())
        assertEquals("gA", alone.first().game.id)

        val cards = FantasyGuide.cards(listOf(gA, gB), active, emptyList(), teams, home)
        assertEquals(listOf("gB", "gA"), cards.map { it.game.id })
        val b = cards.first()
        assertEquals(2, b.yours.size)
        assertEquals(1, b.theirs.size)
        assertTrue(b.mine.isEmpty())
    }

    @Test
    fun `tags another team's players with its league, and counts a shared player once`() {
        val cards = FantasyGuide.cards(listOf(gA, gB), active, emptyList(), teams, home)
        val b = cards.first { it.game.id == "gB" }
        assertEquals(listOf("Dynasty Lea…"), b.yours.first().tags)
        assertTrue(b.yours.none { it.active })

        val a = cards.first { it.game.id == "gA" }
        assertEquals(1, a.yours.size)
        assertTrue(a.yours.single().active)
        assertTrue(a.yours.single().tags.isEmpty())
    }

    @Test
    fun `one team keeps the old chips`() {
        val cards = FantasyGuide.cards(listOf(gA), active, emptyList(), teams.take(1), home)
        assertEquals(listOf("Josh Allen"), cards.single().yours.map { it.player.name })
        assertTrue(cards.single().yours.single().active)
    }
}
