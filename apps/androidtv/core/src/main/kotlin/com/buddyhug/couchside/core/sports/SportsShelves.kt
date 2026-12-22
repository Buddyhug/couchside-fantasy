package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.FantasyGuide
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One row of game cards on the Sports tab: "For you", then one per league. */
data class SportsShelf(val key: String, val title: String, val rows: List<SportsRow>) {
    val isForYou: Boolean get() = key == FOR_YOU

    companion object {
        const val FOR_YOU = "for-you"
    }
}

/**
 * The tab's rows: "For you" with every game a followed team or a fantasy starter is in, then
 * each league with games, in the bridge's order. A game "For you" has stays in its league's
 * row too. In each row: on now, then to come, then over.
 */
fun SportsView.shelves(): List<SportsShelf> {
    val every = all()
    val mine = every.filter { it.followed || it.hasStakes }
    val byLeague = every.groupBy { it.game.league }
    return buildList {
        if (mine.isNotEmpty()) add(SportsShelf(SportsShelf.FOR_YOU, "For you", mine))
        for (pill in pills) {
            val league = pill.league ?: continue
            byLeague[league]?.let { add(SportsShelf(league, pill.label, it)) }
        }
    }
}

/** The games for the Home screen: on now, then still to come today, in the tab's order. */
fun SportsView.rightNow(count: Int): List<SportsRow> = all().filterNot { it.game.isDone }.take(count)

/** The words on one game's card. The teams' names and logos come from the game itself. */
data class GameCard(
    /** On top: "4:12 - 3rd", "Final", a bowl's name before it starts. Null for nothing. */
    val pill: String?,
    /** The pill is a game on now. */
    val isLive: Boolean,
    /** Away and home, once there's a score to show. Null before the start and while scores are hidden. */
    val score: Pair<Int, Int>?,
    /** In the middle when there's no score: "7:00 PM", "Hidden". */
    val middle: String,
    /** "J. Allen, J. Cook": followed fantasy teams' starters in it, and their opponents'. */
    val yours: String?,
    val theirs: String?,
    /** Under the card: "You follow the Knicks", "Started 7:00 PM", "Tonight at 10:00 PM". */
    val line: String,
    /** Then where it's on: "US: ESPN 4K and 3 more", "Not in your guide". Null for a game that's over. */
    val where: String?,
) {
    companion object {
        /** [finding]: this TV is still looking for channels. [forYou]: the card is in the "For you" row. */
        fun of(row: SportsRow, now: Instant, zone: ZoneId, finding: Boolean = false, forYou: Boolean = false): GameCard {
            val game = row.game
            val start = game.startTime
            val scored = (game.isOn || game.status == SportsStatus.Final) && !game.scoreHidden
            val pill = when {
                game.isOn -> listOfNotNull("RED ZONE".takeIf { row.redZone }, game.detail.ifBlank { "Live" }).joinToString(" · ")
                game.status == SportsStatus.Final -> game.detail.ifBlank { "Final" }
                game.status == SportsStatus.Postponed -> game.detail.ifBlank { "Postponed" }
                else -> game.note?.takeIf { it.isNotBlank() }
            }
            val time = start?.let { SportsBoard.startTime(it, zone) }
            val best = row.bestChannel
            return GameCard(
                pill = pill,
                isLive = game.isOn,
                score = if (scored) game.away.score to game.home.score else null,
                middle = when {
                    scored -> ""
                    game.isOn || game.status == SportsStatus.Final -> "Hidden"
                    game.status == SportsStatus.Postponed -> "–"
                    else -> time ?: "TBD"
                },
                yours = names(row.yours.map { it.player.name }),
                theirs = names(row.theirs.map { it.player.name }),
                line = followedTeam(row).takeIf { forYou }?.let { "You follow the $it" }
                    ?: when {
                        start == null -> "Start time to be set"
                        game.isOn -> "Started $time"
                        else -> day(start, now, zone) + " at $time"
                    },
                where = when {
                    game.isDone -> null
                    best != null -> best.channelName + if (row.channels.size > 1) " and ${row.channels.size - 1} more" else ""
                    finding -> "Finding its channel…"
                    else -> "Not in your guide"
                },
            )
        }

        private fun names(players: List<String>): String? = players.takeIf { it.isNotEmpty() }?.joinToString(", ") { FantasyGuide.shortName(it) }

        private fun followedTeam(row: SportsRow): String? = row.followedTeams.firstOrNull()?.let { it.name.ifBlank { it.abbr } }

        private fun day(start: Instant, now: Instant, zone: ZoneId): String {
            val at = start.atZone(zone)
            return when (at.toLocalDate().toEpochDay() - now.atZone(zone).toLocalDate().toEpochDay()) {
                0L -> if (at.hour >= EVENING) "Tonight" else "Today"
                1L -> "Tomorrow"
                -1L -> "Yesterday"
                else -> DAY.format(at)
            }
        }

        private const val EVENING = 17
        private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
    }
}

/** Colors for a game's card and page, from ESPN's six-digit team colors. */
object SportsColors {
    /** [hex] as an opaque ARGB color, or null when it isn't six hex digits. */
    fun argb(hex: String?): Long? = hex?.takeIf { HEX.matches(it) }?.let { 0xFF000000L or it.toLong(16) }

    /** A deep shade of [hex], dark enough for white text whatever the team's color. */
    fun card(hex: String?): Long? = shade(hex, 0.17)

    /** The same, brighter, for a game page's backdrop. */
    fun backdrop(hex: String?): Long? = shade(hex, 0.26)

    /** [hex] with its lightness brought down to [lightness] at most, and its hue kept. */
    private fun shade(hex: String?, lightness: Double): Long? {
        val color = argb(hex) ?: return null
        val rgb = listOf(16, 8, 0).map { ((color shr it) and 0xFF) / 255.0 }
        val max = rgb.max()
        val min = rgb.min()
        val now = (max + min) / 2
        val saturation = if (max == min) 0.0 else (max - min) / (1 - kotlin.math.abs(2 * now - 1))
        val target = minOf(maxOf(now, FLOOR), lightness)
        val spread = minOf(saturation, MAX_SATURATION) * (1 - kotlin.math.abs(2 * target - 1))
        val low = target - spread / 2
        return rgb.fold(0xFFL) { out, c ->
            val part = if (max == min) target else low + (c - min) / (max - min) * spread
            (out shl 8) or (part * 255).toLong().coerceIn(0, 255)
        }
    }

    /** Black and navy teams still stand out from the page behind them. */
    private const val FLOOR = 0.13
    private const val MAX_SATURATION = 0.75
    private val HEX = Regex("[0-9a-fA-F]{6}")
}
