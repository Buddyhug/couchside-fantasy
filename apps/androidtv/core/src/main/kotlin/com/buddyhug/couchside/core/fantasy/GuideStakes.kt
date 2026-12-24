package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.guide.GuideProgram
import java.time.Duration

/**
 * What a game means to this TV's followed teams, for a tag in the TV guide
 * and on Live TV's Quick-Tune cards: how many of their starters are in it,
 * and how many of their opponents'.
 */
data class GameStakes(
    val game: Game,
    /** Every followed team's starters in the game, each player once. */
    val yours: Int,
    /** The same for the followed teams' opponents. */
    val theirs: Int,
) {
    /** Worth a tag: someone's starters are in it, or it's in the red zone. */
    val matters: Boolean get() = yours > 0 || theirs > 0 || game.redZone
}

/**
 * The TV guide's fantasy tags (HANDOFF 4.2, 4.10). Counts come from
 * [FantasyGuide.cards], so every followed team counts, a player on two of
 * them counts once, and the guide agrees with the Fantasy Guide strip.
 */
object GuideStakes {
    /**
     * How far before kickoff a program can start and still be the game.
     * Broadcasters often start the listing at the pregame show's end, a
     * little before the snap.
     */
    val EARLY: Duration = Duration.ofMinutes(30)

    /** Each game's stakes, by game ID, from the Fantasy Guide's cards. */
    fun byGame(cards: List<FantasyGuideCard>): Map<String, GameStakes> =
        cards.associate { it.game.id to GameStakes(it.game, it.yours.size, it.theirs.size) }

    /**
     * The game a guide [program] is airing: its title or description names
     * both teams of one of [games] ([GameMatch]), and the game kicks off
     * while it's on, or up to [EARLY] after it starts. A replay of the same
     * matchup later in the week isn't the game. A game without a kickoff
     * time matches on the words alone.
     */
    fun gameFor(program: GuideProgram, games: Collection<Game>): Game? {
        // The guide asks for every program on its rows, and few of them are on at a kickoff: only those need their words read.
        if (games.none { airs(program, it) }) return null
        return GameMatch.gameFor(program.title, program.summary, games)?.takeIf { airs(program, it) }
    }

    /** Whether [game] kicks off in time for [program] to be it, or might, when nobody says when it does. */
    private fun airs(program: GuideProgram, game: Game): Boolean {
        val kickoff = game.kickoffTime ?: return true
        return kickoff >= program.start.minus(EARLY) && kickoff < program.end
    }

    /**
     * A short tag for a channel or a program: "🔴 RZ · 2 YOURS · 1 OPP",
     * "🏈 2 YOURS", or null when the game doesn't matter to any followed team.
     */
    fun label(stakes: GameStakes?): String? {
        if (stakes == null || !stakes.matters) return null
        val parts = buildList {
            if (stakes.yours > 0) add("${stakes.yours} YOURS")
            if (stakes.theirs > 0) add("${stakes.theirs} OPP")
        }
        val counts = parts.joinToString(" · ")
        return when {
            !stakes.game.redZone -> "🏈 $counts"
            counts.isEmpty() -> "🔴 RZ"
            else -> "🔴 RZ · $counts"
        }
    }

    /** Short count for a Quick-Tune card: "2 yours · 1 opp", or null when neither side has anyone in it. */
    fun counts(stakes: GameStakes?): String? {
        if (stakes == null) return null
        val parts = buildList {
            if (stakes.yours > 0) add("${stakes.yours} yours")
            if (stakes.theirs > 0) add("${stakes.theirs} opp")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
