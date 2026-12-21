package com.buddyhug.couchside.core.sports

import java.time.ZoneId

/** One team's line on the game page: its score by period, then the total. */
data class GamePageTeam(
    val name: String,
    val record: String?,
    /** One per [SportsGamePage.periods] heading; "" for a period it hasn't played. */
    val periods: List<String>,
    /** Null before the start and while scores are hidden. */
    val score: Int?,
)

data class GamePageLeader(val abbr: String, val label: String, val name: String, val stat: String)

/** What a game's page on the Sports tab shows, for any league. Whatever the bridge didn't send is left out. */
data class SportsGamePage(
    val status: String,
    /** "Myrtle Beach Bowl · Brooks Stadium, Conway". */
    val place: String?,
    val away: GamePageTeam,
    val home: GamePageTeam,
    /** Column headings: "1", "2", "OT". Empty when there's no score by period. */
    val periods: List<String>,
    /** "Season leaders" before the start, "Top performers" after. */
    val leadersTitle: String,
    val leaders: List<GamePageLeader>,
    /** "ESPN, MSG", the networks as ESPN lists them. */
    val networks: String?,
    /** "PHI -1.5 · O/U 214.5", only before the start and with lines turned on. */
    val line: String?,
) {
    companion object {
        /** Extra innings can go on: the last this many periods fit the page. */
        private const val MAX_PERIODS = 12

        fun build(game: SportsGame, zone: ZoneId, showLines: Boolean): SportsGamePage {
            val started = game.status != SportsStatus.Pre && game.status != SportsStatus.Unknown && game.status != SportsStatus.Postponed
            val showScore = started && !game.scoreHidden
            val played = if (showScore) maxOf(game.away.periods.size, game.home.periods.size) else 0
            val from = maxOf(0, played - MAX_PERIODS)
            fun team(t: SportsTeam) = GamePageTeam(
                name = (t.rank?.let { "#$it " } ?: "") + t.displayName.ifBlank { t.name.ifBlank { t.abbr } },
                record = t.record?.takeIf { it.isNotBlank() },
                periods = (from until played).map { t.periods.getOrNull(it)?.toString().orEmpty() },
                score = t.score.takeIf { showScore },
            )
            return SportsGamePage(
                status = SportsBoard.statusLine(game, zone),
                place = listOfNotNull(game.note, game.venue).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
                away = team(game.away),
                home = team(game.home),
                periods = (from until played).map { period(game.league, it + 1) },
                leadersTitle = if (started) "Top performers" else "Season leaders",
                leaders = game.leaders.filter { it.name.isNotBlank() }.sortedBy { it.team != "away" }.map {
                    GamePageLeader(if (it.team == "away") game.away.abbr else game.home.abbr, it.label, it.name, it.stat)
                },
                networks = game.broadcasts.map { it.name }.distinct().joinToString(", ").ifBlank { null },
                line = if (showLines && game.status == SportsStatus.Pre) lineText(game) else null,
            )
        }

        private fun lineText(game: SportsGame): String? {
            val total = game.overUnder?.let { "O/U " + if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
            return listOfNotNull(game.line?.takeIf { it.isNotBlank() }, total).joinToString(" · ").ifBlank { null }
        }

        /** Period [n]'s heading: its number, then "OT", "2OT". Baseball keeps counting; hockey's fifth is the shootout, soccer has "ET". */
        fun period(league: String, n: Int): String {
            if (league == "mlb") return "$n"
            val regular = when (league) {
                "nhl" -> 3
                "nfl", "nba", "ncaaf" -> 4
                else -> 2
            }
            val extra = n - regular
            if (extra <= 0) return "$n"
            if (league == "nhl" && extra == 2) return "SO"
            val word = if (league in SOCCER) "ET" else "OT"
            return if (extra == 1) word else "$extra$word"
        }

        private val SOCCER = setOf("epl", "mls", "ucl")
    }
}
