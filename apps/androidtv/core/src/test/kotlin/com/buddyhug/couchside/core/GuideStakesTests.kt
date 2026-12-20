package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FollowedTeam
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.TeamRef
import com.buddyhug.couchside.core.guide.GuideProgram
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The TV guide's fantasy tags: every followed team counts, and a program is a game only around its kickoff. */
class GuideStakesTest {
    private val home = "470.l.10001.t.3"
    private val work = "sleeper:987654.r.4"
    private val kickoff = Sunday.at(18)
    private val gA = Game(
        "gA", 15, kickoff = kickoff.toString(),
        home = TeamRef("BUF", "Bills"), away = TeamRef("NYJ", "Jets"), status = GameStatus.Live,
    )
    private val gB = Game("gB", 15, home = TeamRef("KC", "Chiefs"), away = TeamRef("DEN", "Broncos"), status = GameStatus.Live, redZone = true)
    private val gC = Game("gC", 15, home = TeamRef("SEA", "Seahawks"), away = TeamRef("SF", "49ers"), status = GameStatus.Pre)

    private fun p(id: String, name: String, team: String, game: String) =
        FantasyPlayer(id, name, "WR", "WR", team, gameId = game, state = PlayerState.Live)

    private fun matchup(league: String, me: List<FantasyPlayer>, opp: List<FantasyPlayer> = emptyList()) = Matchup(
        week = 15,
        status = MatchupStatus.Live,
        leagueName = league,
        me = FantasyTeam("m-$league", "Me", 50.0, 100.0, me),
        opp = FantasyTeam("o-$league", "Opp", 50.0, 100.0, opp),
    )

    private val active = matchup("Doo Doo", listOf(p("y1", "Josh Allen", "BUF", "gA")), listOf(p("y2", "Garrett Wilson", "NYJ", "gA")))
    private val other = matchup(
        "Dynasty League",
        listOf(p("s1", "Travis Kelce", "KC", "gB"), p("s9", "Josh Allen", "BUF", "gA")),
    )
    private val teams = listOf(FollowedTeam(home, "470.l.10001", home, active), FollowedTeam(work, "sleeper:987654", work, other))

    private fun stakes() = GuideStakes.byGame(FantasyGuide.cards(listOf(gA, gB, gC), active, emptyList(), teams, home))

    @Test
    fun `every followed team counts, and a shared player counts once`() {
        val byGame = stakes()
        assertEquals(1, byGame.getValue("gA").yours)
        assertEquals(1, byGame.getValue("gA").theirs)
        // Only the other league has anyone in gB.
        assertEquals(1, byGame.getValue("gB").yours)
        assertFalse(byGame.getValue("gC").matters)
    }

    @Test
    fun `labels name the red zone and both sides, and skip games nobody has players in`() {
        val byGame = stakes()
        assertEquals("🏈 1 YOURS · 1 OPP", GuideStakes.label(byGame["gA"]))
        assertEquals("🔴 RZ · 1 YOURS", GuideStakes.label(byGame["gB"]))
        assertEquals("🔴 RZ", GuideStakes.label(GameStakes(gB, 0, 0)))
        assertEquals("🏈 2 OPP", GuideStakes.label(GameStakes(gA, 0, 2)))
        assertNull(GuideStakes.label(byGame["gC"]))
        assertNull(GuideStakes.label(null))
        assertEquals("1 yours · 1 opp", GuideStakes.counts(byGame["gA"]))
        assertNull(GuideStakes.counts(byGame["gC"]))
    }

    @Test
    fun `a program is the game only when it kicks off while it's on`() {
        val live = GuideProgram("NFL Football: Jets at Bills", start = Sunday.at(17, 45), end = Sunday.at(21))
        assertEquals("gA", GuideStakes.gameFor(live, listOf(gA, gB))?.id)

        // The listing starts a little after the snap: still the game.
        val late = live.copy(start = Sunday.at(18), end = Sunday.at(21))
        assertEquals("gA", GuideStakes.gameFor(late, listOf(gA))?.id)

        // A replay the next morning names the same teams, but isn't the game.
        val replay = live.copy(start = Sunday.at(30), end = Sunday.at(33))
        assertNull(GuideStakes.gameFor(replay, listOf(gA)))

        // A preview show that ends before kickoff isn't either.
        val preview = GuideProgram("Jets at Bills Preview", start = Sunday.at(16), end = Sunday.at(17))
        assertNull(GuideStakes.gameFor(preview, listOf(gA)))
    }

    @Test
    fun `a game without a kickoff time matches on the words alone`() {
        val program = GuideProgram("Broncos at Chiefs", start = Sunday.at(20), end = Sunday.at(23))
        assertEquals("gB", GuideStakes.gameFor(program, listOf(gA, gB))?.id)
        assertTrue(GuideStakes.gameFor(GuideProgram("Cooking Hour", start = Sunday.at(20), end = Sunday.at(21)), listOf(gA, gB)) == null)
    }
}
