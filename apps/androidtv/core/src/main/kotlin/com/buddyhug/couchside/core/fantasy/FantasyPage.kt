package com.buddyhug.couchside.core.fantasy

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How a starter's game stands, for the tag beside their name on the Fantasy page. */
enum class StarterTag { Live, RedZone, Half, Final, Later, Out, Bye, None }

/** One row of "Your starters": the player, their tag and its text ("LIVE", "FINAL", "4:25", "OUT"). */
data class StarterLine(val player: FantasyPlayer, val tag: StarterTag, val label: String)

/** One "Heads up" card: something in your lineup to fix in your league's own app. */
data class HeadsUp(val id: String, val title: String, val body: String)

/** One "Still to play" row: a game not started yet that has players from this matchup. */
data class StillToPlay(val card: FantasyGuideCard, val time: String, val who: String)

/**
 * The Fantasy page from the Dec 21 mockup (its Fantasy artboard): the games that
 * matter now, your starters with their tags, heads-up alerts, and what's still to play.
 */
data class FantasyPageView(
    /** Live or halftime games with players from this matchup, most at stake first (at most [FantasyPage.FOCUS_MAX]). */
    val focus: List<FantasyGuideCard>,
    val starters: List<StarterLine>,
    val headsUp: List<HeadsUp>,
    val stillToPlay: List<StillToPlay>,
    /** "Up 13.4", "Down 2.1", "Tied", or how it ended. Null without a matchup. */
    val margin: String?,
)

object FantasyPage {
    const val FOCUS_MAX = 3
    private const val STILL_MAX = 4
    private val out = setOf("O", "OUT", "IR", "INACTIVE", "PUP", "SUSP")
    private val doubtful = setOf("D", "DOUBTFUL")
    private val shortTime = DateTimeFormatter.ofPattern("h:mm", Locale.US)
    private val longTime = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dayTime = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US)

    fun view(state: FantasyState, now: Instant, zone: ZoneId): FantasyPageView {
        val matchup = state.matchup
        val cards = FantasyGuide.cards(state.games.values, matchup, state.matches, state.teams, state.activeTeamKey)
        val involved = cards.filter { it.mine.isNotEmpty() || it.opp.isNotEmpty() }
        return FantasyPageView(
            focus = involved.filter { it.game.isOn }.take(FOCUS_MAX),
            starters = matchup?.me?.starters.orEmpty().map { starter(it, state.game(it.gameId), zone) },
            headsUp = matchup?.let { headsUp(it, state, now, zone) }.orEmpty(),
            stillToPlay = involved
                .filter { it.game.status == GameStatus.Pre }
                .sortedWith(compareBy<FantasyGuideCard> { it.game.kickoffTime ?: Instant.MAX }.thenBy { it.game.id })
                .take(STILL_MAX)
                .map { StillToPlay(it, kickoff(it.game, now, zone), who(it)) },
            margin = matchup?.let(::margin),
        )
    }

    /** The tag for one starter. Out beats everything before their game; a finished game says FINAL. */
    fun starter(player: FantasyPlayer, game: Game?, zone: ZoneId): StarterLine {
        val status = player.injuryStatus?.trim()?.uppercase()
        val notStarted = game == null || game.status == GameStatus.Pre || player.state == PlayerState.Pre
        return when {
            player.state == PlayerState.Bye -> StarterLine(player, StarterTag.Bye, "BYE")
            status in out && notStarted -> StarterLine(player, StarterTag.Out, "OUT")
            player.state == PlayerState.RedZone || (game?.redZone == true && game.isOn) -> StarterLine(player, StarterTag.RedZone, "RED ZONE")
            game?.status == GameStatus.Half -> StarterLine(player, StarterTag.Half, "HALF")
            game?.status == GameStatus.Live || player.state == PlayerState.Live -> StarterLine(player, StarterTag.Live, "LIVE")
            game?.status == GameStatus.Final || player.state == PlayerState.Final -> StarterLine(player, StarterTag.Final, "FINAL")
            game?.status == GameStatus.Pre -> StarterLine(
                player, StarterTag.Later, game.kickoffTime?.atZone(zone)?.format(shortTime) ?: "LATER",
            )
            else -> StarterLine(player, StarterTag.None, "")
        }
    }

    /**
     * Starters who won't play or might not: out before kickoff, doubtful, or on bye. Couchside
     * never changes a lineup (CLAUDE.md), so each card says to fix it in the league's own app.
     */
    fun headsUp(matchup: Matchup, state: FantasyState, now: Instant, zone: ZoneId): List<HeadsUp> =
        matchup.me.starters.mapNotNull { p ->
            val game = state.game(p.gameId)
            val status = p.injuryStatus?.trim()?.uppercase()
            val notStarted = game == null || game.status == GameStatus.Pre || p.state == PlayerState.Pre
            val slot = p.slot.ifBlank { p.pos }
            val before = game?.takeIf { it.status == GameStatus.Pre }?.let { " before ${kickoff(it, now, zone)}" }.orEmpty()
            val title = when {
                p.state == PlayerState.Bye -> "$slot ${p.name} is on bye"
                status in out && notStarted -> "$slot ${p.name} is out"
                status in doubtful && notStarted -> "$slot ${p.name} is doubtful"
                else -> return@mapNotNull null
            }
            HeadsUp(
                id = "heads-up:${p.id}",
                title = title,
                body = "Change your lineup in your league's app$before. Couchside only reads your lineup.",
            )
        }

    /** "4:25 PM" today, "Mon 8:15 PM" another day, "Later" with no kickoff time. */
    fun kickoff(game: Game, now: Instant, zone: ZoneId): String {
        val at = game.kickoffTime ?: return "Later"
        val sameDay = at.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()
        return at.atZone(zone).format(if (sameDay) longTime else dayTime)
    }

    /** "Yours: Lamb, Aubrey", "Opponent: 2 players", or both, joined with " · ". */
    fun who(card: FantasyGuideCard): String = listOfNotNull(
        card.mine.takeIf { it.isNotEmpty() }?.let { players -> "Yours: " + players.joinToString(", ") { lastName(it.name) } },
        card.opp.takeIf { it.isNotEmpty() }?.let { "Opponent: ${it.size} player${if (it.size == 1) "" else "s"}" },
    ).joinToString(" · ")

    /** "Up 13.4", "Down 2.1", "Tied"; once final, "Won by 4.0" or "Lost by 4.0". */
    fun margin(matchup: Matchup): String {
        val diff = matchup.me.points - matchup.opp.points
        val final = matchup.status == MatchupStatus.Final
        return when {
            kotlin.math.abs(diff) < 0.05 -> "Tied"
            diff > 0 -> (if (final) "Won by " else "Up ") + FantasyText.points(diff)
            else -> (if (final) "Lost by " else "Down ") + FantasyText.points(-diff)
        }
    }

    private val suffixes = setOf("jr", "jr.", "sr", "sr.", "ii", "iii", "iv", "v")

    /** "CeeDee Lamb" → "Lamb", "Kenneth Walker III" → "Walker"; a defense ("Denver") stays as it is. */
    fun lastName(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val kept = parts.dropLastWhile { it.lowercase() in suffixes }.ifEmpty { parts }
        return kept.lastOrNull() ?: name
    }
}
