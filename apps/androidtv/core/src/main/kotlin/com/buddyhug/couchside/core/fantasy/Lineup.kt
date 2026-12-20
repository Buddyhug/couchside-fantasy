package com.buddyhug.couchside.core.fantasy

import java.time.Duration
import java.time.Instant

/** Where a player stands today: the status dot beside their name. */
enum class Standing { Playing, RedZone, Yet, Done }

/** The tag after a player's name, as the mockup has them. */
enum class Tag { RedZone, OnScreen, RootAgainst }

/** A part of the panel's lineup, such as "Playing now · 2". */
data class LineupSection(val title: String, val note: String, val players: List<FantasyPlayer>)

object Lineup {
    fun standing(player: FantasyPlayer): Standing = when (player.state) {
        PlayerState.RedZone -> Standing.RedZone
        PlayerState.Live -> Standing.Playing
        PlayerState.Pre -> Standing.Yet
        PlayerState.Final, PlayerState.Bye, PlayerState.Unknown -> Standing.Done
    }

    /**
     * The panel's lineup: the starters playing now, then those yet to play, then
     * those finished, each in lineup order. Your own team's bench and IR follow,
     * with what they scored.
     */
    fun sections(team: FantasyTeam, withBench: Boolean): List<LineupSection> {
        val starters = team.starters.groupBy { standing(it) }
        val playing = starters[Standing.RedZone].orEmpty() + starters[Standing.Playing].orEmpty()
        val inOrder = team.starters.filter { it in playing }
        val sections = listOf(
            section("Playing now", inOrder),
            section("Yet to play", starters[Standing.Yet].orEmpty()),
            section("Finished", starters[Standing.Done].orEmpty()),
        ).filter { it.players.isNotEmpty() }
        val bench = team.bench
        if (!withBench || bench.isEmpty()) return sections
        return sections + LineupSection("Bench", "${FantasyText.points(bench.sumOf { it.points })} pts", bench)
    }

    private fun section(title: String, players: List<FantasyPlayer>) = LineupSection(title, players.size.toString(), players)

    /** The island's rows: your starters playing now, most points first. */
    fun playing(team: FantasyTeam): List<FantasyPlayer> =
        team.starters.filter { it.isPlaying }.sortedByDescending { it.points }

    /** A starter playing in the game on screen. */
    fun isOnScreen(player: FantasyPlayer, gameOnScreen: String?): Boolean =
        gameOnScreen != null && player.gameId == gameOnScreen && player.isPlaying

    /** RED ZONE first, then ON SCREEN, then, for your opponent's starters still to score, ROOT AGAINST. */
    fun tag(player: FantasyPlayer, mine: Boolean, gameOnScreen: String?): Tag? = when {
        player.state == PlayerState.RedZone -> Tag.RedZone
        isOnScreen(player, gameOnScreen) -> Tag.OnScreen
        !mine && player.isStarter && player.isYetToPlay -> Tag.RootAgainst
        else -> null
    }

    /** Your starters and your opponent's in [gameId]: the scorebug's "on screen". */
    fun inGame(matchup: Matchup, gameId: String?): Pair<List<FantasyPlayer>, List<FantasyPlayer>> =
        matchup.me.startersIn(gameId) to matchup.opp.startersIn(gameId)

    /** How long a player's points stay lit on the island after they go up. */
    val FRESH: Duration = Duration.ofSeconds(12)

    /**
     * The players whose points went up less than [FRESH] before [now]: the island lights
     * their points. A set, so the island redraws when one goes in or out of it, not each second.
     */
    fun freshScorers(changes: List<PointsChange>, now: Instant): Set<String> =
        changes.asSequence()
            .filter { it.delta > 0 && Duration.between(it.at, now) < FRESH }
            .mapTo(HashSet()) { it.playerId }
}
