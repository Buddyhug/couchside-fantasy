package com.buddyhug.couchside.core.fantasy

/**
 * Text for the Android TV Home Screen ("Top Shelf") matchup card and the
 * multi-league switcher (HANDOFF §7 Phase 5). Pure logic, unit-tested.
 */
object HomeChannelText {
    /** Main card title on the Shield Home Screen, e.g. "Couch Potatoes 85.9 – 79.4 Taco Co". */
    fun title(matchup: Matchup): String =
        "${matchup.me.teamName} ${FantasyText.points(matchup.me.points)} – ${FantasyText.points(matchup.opp.points)} ${matchup.opp.teamName}"

    /** Secondary line on the Shield Home Screen card. */
    fun subtitle(matchup: Matchup): String {
        val recap = MondayRecap.of(matchup)
        if (recap != null) return "${matchup.leagueName} · ${recap.headline}"
        val parts = buildList {
            if (matchup.leagueName.isNotBlank()) add(matchup.leagueName)
            add("Wk ${matchup.week}")
            add("${matchup.winChance}% win")
            val left = matchup.me.yetToPlay
            if (left > 0) add("$left left")
        }
        return parts.joinToString(" · ")
    }

    /** Distinguishes Sleeper leagues from Yahoo leagues in the multi-league picker. */
    fun leagueLabel(league: LeagueInfo): String {
        val source = if (league.leagueId.startsWith("sleeper:")) "Sleeper" else "Yahoo"
        val scoring = league.scoring.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        return "${league.name} ($source$scoring)"
    }
}
