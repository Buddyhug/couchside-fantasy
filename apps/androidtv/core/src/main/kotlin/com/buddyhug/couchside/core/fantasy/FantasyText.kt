package com.buddyhug.couchside.core.fantasy

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

// The overlay's words and numbers, as the mockup has them. Team and player
// names go in as they come: the app shows them as plain text, never as markup.

object FantasyText {
    private val time = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val dayAndTime = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US)

    /** Points with one decimal: "85.9". */
    fun points(value: Double): String {
        val text = String.format(Locale.US, "%.1f", value)
        return if (text == "-0.0") "0.0" else text
    }

    /** "+6.5", or "−1.0" for points taken back. */
    fun delta(value: Double): String = if (value < 0) "−" + points(-value) else "+" + points(value)

    fun ordinal(n: Int): String = when {
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    /** "Week 14 · ½-PPR Superflex", with "Playoffs" in the playoffs. */
    fun header(matchup: Matchup): String =
        listOfNotNull(
            if (matchup.isPlayoffs) "Playoffs" else null,
            if (matchup.week > 0) "Week ${matchup.week}" else null,
            matchup.scoring.ifBlank { null },
        ).joinToString(" · ")

    /**
     * Where a game stands: "Q2 · 1:48", "OT · 3:12", "Half", "Final", "Final/OT",
     * or its kickoff, "8:20 PM", with the day when it isn't today.
     */
    fun clock(game: Game, now: Instant, zone: ZoneId): String = when (game.status) {
        GameStatus.Pre -> game.kickoffTime?.let { kickoff ->
            val sameDay = kickoff.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()
            (if (sameDay) time else dayAndTime).format(kickoff.atZone(zone))
        } ?: "Later"
        GameStatus.Live -> listOfNotNull(game.quarter?.let(::period), game.clock?.ifBlank { null }).joinToString(" · ").ifEmpty { "Live" }
        GameStatus.Half -> "Half"
        GameStatus.Final -> if ((game.quarter ?: 0) > 4) "Final/OT" else "Final"
        GameStatus.Unknown -> ""
    }

    private fun period(quarter: Int): String = when {
        quarter <= 4 -> "Q$quarter"
        quarter == 5 -> "OT"
        else -> "${quarter - 4}OT"
    }

    /** "1st & Goal · DAL 6" or "2nd & 7 · TB 38" while a down is on; null otherwise. */
    fun down(game: Game): String? {
        val down = game.down?.takeIf { game.status == GameStatus.Live && it in 1..4 } ?: return null
        val distance = game.distance ?: return null
        val spot = game.yardLine?.trim()?.ifEmpty { null }
        val toGo = if (spot != null && goalToGo(game, spot, distance)) "Goal" else distance.toString()
        return listOfNotNull("${ordinal(down)} & $toGo", spot).joinToString(" · ")
    }

    /** The ball is on the other team's side, as far from the goal line as the distance to go. */
    private fun goalToGo(game: Game, spot: String, distance: Int): Boolean {
        val offense = when (game.offense) {
            TeamSide.Home -> game.home.abbr
            TeamSide.Away -> game.away.abbr
            null -> return false
        }
        val parts = spot.split(' ')
        if (parts.size != 2) return false
        return !parts[0].equals(offense, ignoreCase = true) && parts[1].toIntOrNull() == distance
    }

    /** "KC -2.5 · O/U 46.5" for a game that hasn't started, or null when there's no line to show. */
    fun lineText(game: Game): String? {
        if (game.status != GameStatus.Pre) return null
        val total = game.overUnder?.let { "O/U " + (if (it % 1.0 == 0.0) it.toInt().toString() else it.toString()) }
        return listOfNotNull(game.line?.takeIf { it.isNotBlank() }, total).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** "PHI 14 · DAL 10", away first; "PHI at DAL" before kickoff. */
    fun score(game: Game): String =
        if (game.status == GameStatus.Pre) {
            "${game.away.abbr} at ${game.home.abbr}"
        } else {
            "${game.away.abbr} ${game.awayScoreText} · ${game.home.abbr} ${game.homeScoreText}"
        }

    /** Under a player's name: "PHI · Q2 · 1:48", "WSH · 8:20 PM", "DET · Final", or "Bye". */
    fun playerLine(player: FantasyPlayer, game: Game?, now: Instant, zone: ZoneId): String {
        if (player.state == PlayerState.Bye) return listOf(player.nflTeam, "Bye").filter { it.isNotBlank() }.joinToString(" · ")
        val parts = mutableListOf(player.nflTeam)
        if (game != null) parts += clock(game, now, zone)
        player.line?.let { parts += it }
        return parts.filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** "You need 2.8 more to pass Taco's projected 88.7", or how it ended. */
    fun need(matchup: Matchup): String {
        val opp = matchup.opp
        if (matchup.status == MatchupStatus.Final) {
            val margin = matchup.me.points - opp.points
            return when {
                abs(margin) < 0.05 -> "Final: a tie with ${opp.teamName}"
                margin > 0 -> "Final: you beat ${opp.teamName} by ${points(margin)}"
                else -> "Final: ${opp.teamName} won by ${points(-margin)}"
            }
        }
        if (matchup.need < 0.05) return "You're past ${opp.teamName}'s projected ${points(opp.projectedFinal)}"
        return "You need ${points(matchup.need)} more to pass ${opp.teamName}'s projected ${points(opp.projectedFinal)}"
    }

    /** "Your remaining players project 12.0 → on pace to win by 9.2", or "→ 1.3 short"; null once it's over. */
    fun pace(matchup: Matchup): String? {
        if (matchup.status == MatchupStatus.Final) return null
        val margin = matchup.myRemaining - matchup.need
        val verdict = if (margin >= 0) "on pace to win by ${points(margin)}" else "${points(-margin)} short"
        return "Your remaining players project ${points(matchup.myRemaining)} → $verdict"
    }

    /**
     * Translates `matchup.need` into concrete football stats for 10-foot glanceability
     * (using the league's PPR setting from `matchup.scoring`). Null when finished or already ahead.
     */
    fun needEquivalents(matchup: Matchup): String? {
        if (matchup.status == MatchupStatus.Final || matchup.need < 0.5) return null
        val need = matchup.need
        val ppr = parseReceptionPoints(matchup.scoring)
        if (need < 6.0) {
            val yds = kotlin.math.ceil(need * 10.0).toInt()
            return if (ppr > 0.0) {
                val recs = (need / (1.0 + ppr)).toInt().coerceAtLeast(1)
                val remYds = kotlin.math.ceil(((need - recs * ppr).coerceAtLeast(0.0)) * 10.0).toInt()
                "≈ $yds yds · or $recs rec + $remYds yds"
            } else {
                "≈ $yds rush/rec yds"
            }
        }
        val tds = (need / 6.0).toInt().coerceAtLeast(1)
        val afterTdYds = kotlin.math.ceil(((need - tds * 6.0).coerceAtLeast(0.0)) * 10.0).toInt()
        val tdPart = if (afterTdYds > 0) "$tds TD${if (tds > 1) "s" else ""} + $afterTdYds yds" else "$tds TD${if (tds > 1) "s" else ""}"
        return if (ppr > 0.0) {
            val recs = kotlin.math.round((need - 6.0).coerceAtLeast(1.0) / (1.5 + ppr)).toInt().coerceIn(2, 10)
            val altYds = kotlin.math.ceil(((need - 6.0 - recs * ppr).coerceAtLeast(0.0)) * 10.0).toInt()
            if (altYds > 0) "≈ $tdPart · or 1 TD + $recs rec + $altYds yds" else "≈ $tdPart · or 1 TD + $recs rec"
        } else {
            val yardsOnly = kotlin.math.ceil(need * 10.0).toInt()
            "≈ $tdPart · or $yardsOnly yds"
        }
    }

    private fun parseReceptionPoints(scoring: String): Double {
        val lower = scoring.lowercase(Locale.US)
        return when {
            "½" in scoring || "half" in lower || "0.5" in lower -> 0.5
            "ppr" in lower -> 1.0
            else -> 0.0
        }
    }

    /**
     * The island's short version: "Need 2.8 · your remaining players project 12.0",
     * or "Past their projection · you have 12.0 more to come" once you're over
     * it. Both fit on one line of the island.
     */
    fun islandNeed(matchup: Matchup): String {
        if (matchup.status == MatchupStatus.Final) return need(matchup)
        val remaining = points(matchup.myRemaining)
        if (matchup.need < 0.05) return "Past their projection · you have $remaining more to come"
        return "Need ${points(matchup.need)} · your remaining players project $remaining"
    }

    /** Home's line under the matchup: "Josh Allen and James Cook are playing now", else how far along the team is. */
    fun playingNow(team: FantasyTeam): String {
        val names = Lineup.playing(team).map { it.name }
        return when (names.size) {
            0 -> progress(team)
            1 -> "${names[0]} is playing now"
            2 -> "${names[0]} and ${names[1]} are playing now"
            else -> "${names[0]}, ${names[1]} and ${names.size - 2} more are playing now"
        }
    }

    /** "2 playing · 1 yet to play" for a team's starters. */
    fun progress(team: FantasyTeam): String {
        val playing = team.starters.count { it.isPlaying }
        val yet = team.starters.count { it.state == PlayerState.Pre }
        if (playing == 0 && yet == 0) return "All played"
        return "$playing playing · $yet yet to play"
    }

    /** The scorebug's: "1 of yours · 1 of your opponent's on screen". */
    fun onScreen(mine: Int, theirs: Int): String = when {
        mine == 0 && theirs == 0 -> "None of your matchup on screen"
        theirs == 0 -> "$mine of yours on screen"
        mine == 0 -> "$theirs of your opponent's on screen"
        else -> "$mine of yours · $theirs of your opponent's on screen"
    }
}
