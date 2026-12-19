package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.SourceKind
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** One card in the Fantasy Guide strip: a game, the starters in it, and the channels carrying it. */
data class FantasyGuideCard(
    val game: Game,
    /** Your starters in this game. */
    val mine: List<FantasyPlayer>,
    /** Your opponent's starters in this game. */
    val opp: List<FantasyPlayer>,
    /** Matched channels from the bridge, best first. Empty when no source matched. */
    val matches: List<ChannelMatch>,
) {
    val bestMatch: ChannelMatch? get() = matches.firstOrNull()
}

/**
 * The Fantasy Guide strip's ranking and labels (HANDOFF §1, §4.2, §4.3; mockup's `renderChips()`).
 * Pure logic so both the UI and tests read the same answers.
 */
object FantasyGuide {
    private val suffixes = setOf("jr", "jr.", "sr", "sr.", "ii", "iii", "iv", "v")

    /**
     * Every game in [games], ranked by how many of your starters are in it (and your
     * opponent's), with live games ahead of pregame and final ones — matching the mockup's
     * `(pre || final ? -10 : 0) + mine * 3 + opp` score, with deterministic tie-breakers.
     */
    fun cards(
        games: Collection<Game>,
        matchup: Matchup?,
        matches: List<ChannelMatch>,
    ): List<FantasyGuideCard> {
        val byGame = matches.groupBy { it.gameId }
        return games.map { game ->
            val mine = matchup?.me?.startersIn(game.id) ?: emptyList()
            val opp = matchup?.opp?.startersIn(game.id) ?: emptyList()
            FantasyGuideCard(game, mine, opp, byGame[game.id].orEmpty())
        }.sortedWith(
            compareByDescending<FantasyGuideCard> { score(it) }
                .thenBy { statusOrder(it.game.status) }
                .thenBy { it.game.kickoffTime ?: Instant.MAX }
                .thenBy { it.game.id },
        )
    }

    private fun score(card: FantasyGuideCard): Int {
        val base = (if (card.game.isOn) 0 else -10) + card.mine.size * 3 + card.opp.size
        if (!card.game.isOn) return base
        val myRz = card.mine.any { it.state == PlayerState.RedZone }
        val oppRz = card.opp.any { it.state == PlayerState.RedZone }
        return base + (if (myRz) 4 else 0) + (if (oppRz) 2 else 0)
    }

    private fun statusOrder(status: GameStatus): Int = when (status) {
        GameStatus.Live, GameStatus.Half -> 0
        GameStatus.Pre -> 1
        GameStatus.Final -> 2
        GameStatus.Unknown -> 3
    }

    /** Short player name for a guide card chip ("Ja'Marr Chase" → "Chase", "Marvin Harrison Jr." → "Harrison Jr."). */
    fun shortName(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size <= 1) return parts.firstOrNull().orEmpty()
        val last = parts.last()
        return if (parts.size >= 3 && last.lowercase(Locale.US) in suffixes) {
            "${parts[parts.size - 2]} $last"
        } else {
            last
        }
    }

    /** Whole numbers without `.0` ("6070"), subchannels kept ("4.1"). */
    fun channelNumber(number: Double?): String? {
        if (number == null || !number.isFinite()) return null
        val rounded = number.roundToLong()
        return if (abs(number - rounded) < 1e-6) rounded.toString() else number.toString()
    }

    /** Source badge for a guide card ("🌐 IPTV · CH 104", "📡 TV · CH 4.1", "↗ App", or "No channel"). */
    fun sourceBadge(match: ChannelMatch?): String {
        if (match == null) return "No channel"
        val prefix = when (match.sourceId.lowercase(Locale.US)) {
            "xtream" -> "🌐 IPTV"
            "m3u" -> "📡 TV"
            "app" -> "↗ App"
            else -> "📺 ${match.sourceId}"
        }
        val num = channelNumber(match.channelNumber)
        return when {
            num != null -> "$prefix · CH $num"
            match.channelName.isNotBlank() -> "$prefix · ${match.channelName}"
            else -> prefix
        }
    }

    /** Whether a bridge [sourceId] ("xtream", "m3u", "app", or a UUID) matches a local source of [kind] and [localId]. */
    fun sourceMatches(sourceId: String, kind: SourceKind, localId: String): Boolean {
        if (sourceId == localId) return true
        return when (sourceId.lowercase(Locale.US)) {
            "xtream" -> kind == SourceKind.XTREAM
            "m3u" -> kind == SourceKind.M3U
            "app" -> kind == SourceKind.APP
            else -> false
        }
    }

    /** Game state pill in the top-right of a guide card. */
    fun statusLabel(game: Game): String = when (game.status) {
        GameStatus.Live, GameStatus.Half -> "● LIVE"
        GameStatus.Final -> "FINAL"
        GameStatus.Pre, GameStatus.Unknown -> "LATER"
    }

    /** Compact score line for a guide card ("BUF 17 vs NYJ 14", or "BUF vs NYJ" before kickoff). */
    fun matchupLine(game: Game): String = if (game.status == GameStatus.Pre) {
        "${game.away.abbr} vs ${game.home.abbr}"
    } else {
        "${game.away.abbr} ${game.awayScore} vs ${game.home.abbr} ${game.homeScore}"
    }

    private val redZoneNameRe = Regex("""\b(?:NFL\s*)?Red\s*Zone\b""", RegexOption.IGNORE_CASE)
    private val collegeNameRe = Regex("""\b(?:college|NCAA)\b""", RegexOption.IGNORE_CASE)

    /** True when a channel name represents NFL RedZone (never college). */
    fun isRedZoneChannel(name: String): Boolean =
        redZoneNameRe.containsMatchIn(name) && !collegeNameRe.containsMatchIn(name)
}
