package com.buddyhug.couchside.core.fantasy

/**
 * Rooting guidance for a single NFL game, highlighting same-game fantasy conflicts
 * (e.g., your QB throwing to your opponent's WR, or your offense facing their DEF).
 */
data class RootingCall(
    val gameId: String,
    /** Short punchy line for the Guide card or Panel header. */
    val headline: String,
    /** Optional secondary explanation. */
    val detail: String = "",
    /** True when both you and your opponent have starters in this game. */
    val isConflict: Boolean = false,
)

object RootingRadar {
    private val passCatchers = setOf("WR", "TE")
    private val offense = setOf("QB", "RB", "WR", "TE", "K")

    /** Builds rooting guidance for [game], or null if neither team has starters in it. */
    fun forGame(matchup: Matchup?, game: Game?): RootingCall? {
        if (matchup == null || game == null) return null
        val mine = matchup.me.startersIn(game.id)
        val opp = matchup.opp.startersIn(game.id)
        if (mine.isEmpty() && opp.isEmpty()) return null

        if (mine.isNotEmpty() && opp.isEmpty()) {
            val names = mine.joinToString(", ") { FantasyGuide.shortName(it.name) }
            return RootingCall(
                gameId = game.id,
                headline = "Cheer $names",
                detail = "${mine.size} of yours in ${game.away.abbr} vs ${game.home.abbr}",
                isConflict = false,
            )
        }

        if (mine.isEmpty()) {
            val names = opp.joinToString(", ") { FantasyGuide.shortName(it.name) }
            return RootingCall(
                gameId = game.id,
                headline = "Root against $names",
                detail = "${opp.size} opponent starter${if (opp.size == 1) "" else "s"}",
                isConflict = false,
            )
        }

        // Both sides have starters in this game: surface the sharpest tactical rooting call.
        val myQbSameTeamOppPassCatcher = mine.firstOrNull { it.pos.equals("QB", ignoreCase = true) }?.let { qb ->
            opp.firstOrNull { it.nflTeam.equals(qb.nflTeam, ignoreCase = true) && it.pos.uppercase() in passCatchers }
                ?.let { catcher -> qb to catcher }
        }
        if (myQbSameTeamOppPassCatcher != null) {
            val (qb, catcher) = myQbSameTeamOppPassCatcher
            return RootingCall(
                gameId = game.id,
                headline = "Root for ${FantasyGuide.shortName(qb.name)} TD to anyone but ${FantasyGuide.shortName(catcher.name)}",
                detail = "Conflict: your QB vs opponent's ${catcher.pos}",
                isConflict = true,
            )
        }

        val oppQbSameTeamMyPassCatcher = opp.firstOrNull { it.pos.equals("QB", ignoreCase = true) }?.let { qb ->
            mine.firstOrNull { it.nflTeam.equals(qb.nflTeam, ignoreCase = true) && it.pos.uppercase() in passCatchers }
                ?.let { catcher -> qb to catcher }
        }
        if (oppQbSameTeamMyPassCatcher != null) {
            val (qb, catcher) = oppQbSameTeamMyPassCatcher
            return RootingCall(
                gameId = game.id,
                headline = "Root for ${FantasyGuide.shortName(catcher.name)} catches · fade ${FantasyGuide.shortName(qb.name)} rush TDs",
                detail = "Conflict: your ${catcher.pos} vs opponent's QB",
                isConflict = true,
            )
        }

        val oppDef = opp.firstOrNull { it.pos.equals("DEF", ignoreCase = true) }
        val myOffVsOppDef = if (oppDef != null) {
            mine.firstOrNull { !it.nflTeam.equals(oppDef.nflTeam, ignoreCase = true) && it.pos.uppercase() in offense }
        } else {
            null
        }
        if (oppDef != null && myOffVsOppDef != null) {
            return RootingCall(
                gameId = game.id,
                headline = "Root for shootout · fade ${oppDef.nflTeam} DEF",
                detail = "Cheer ${FantasyGuide.shortName(myOffVsOppDef.name)} against opponent's defense",
                isConflict = true,
            )
        }

        val myDef = mine.firstOrNull { it.pos.equals("DEF", ignoreCase = true) }
        val oppOffVsMyDef = if (myDef != null) {
            opp.firstOrNull { !it.nflTeam.equals(myDef.nflTeam, ignoreCase = true) && it.pos.uppercase() in offense }
        } else {
            null
        }
        if (myDef != null && oppOffVsMyDef != null) {
            return RootingCall(
                gameId = game.id,
                headline = "Root for stops & sacks by ${myDef.nflTeam} DEF",
                detail = "Fade ${FantasyGuide.shortName(oppOffVsMyDef.name)}",
                isConflict = true,
            )
        }

        val myNames = mine.take(2).joinToString(", ") { FantasyGuide.shortName(it.name) }
        val oppNames = opp.take(2).joinToString(", ") { FantasyGuide.shortName(it.name) }
        return RootingCall(
            gameId = game.id,
            headline = "Cheer $myNames · Fade $oppNames",
            detail = "Conflict: ${mine.size} yours vs ${opp.size} opp",
            isConflict = true,
        )
    }

    /** All games in [games] where both you and your opponent have active starters. */
    fun conflicts(matchup: Matchup?, games: Collection<Game>): List<RootingCall> =
        games.mapNotNull { forGame(matchup, it)?.takeIf { call -> call.isConflict } }
}
