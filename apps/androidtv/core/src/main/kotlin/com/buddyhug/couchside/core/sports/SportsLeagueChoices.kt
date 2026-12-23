package com.buddyhug.couchside.core.sports

/**
 * The leagues a TV can pick for the Sports tab, besides the NFL, which always shows. The ids
 * are the bridge's (bridge/src/sports/leagues.ts); the bridge reads a picked league even when
 * its SPORTS_LEAGUES leaves it out (docs/bridge-api.md, `sports.leagues`).
 */
object SportsLeagueChoices {
    data class Choice(val id: String, val label: String)

    val all: List<Choice> = listOf(
        Choice("nba", "NBA"),
        Choice("nhl", "NHL"),
        Choice("mlb", "MLB"),
        Choice("ncaaf", "College Football"),
        Choice("ncaab", "Men's College Basketball"),
        Choice("epl", "Premier League"),
        Choice("mls", "MLS"),
        Choice("ucl", "Champions League"),
    )

    /** What the bridge reads when nothing was picked (its default SPORTS_LEAGUES). */
    val bridgeDefault: List<String> = listOf("nba", "nhl", "ncaaf", "epl", "mls")

    /** The picked leagues, or the bridge's default when none were picked yet. */
    fun picked(saved: List<String>?): List<String> = saved ?: bridgeDefault

    /** [id] on or off, kept in [all]'s order. The NFL and unknown ids change nothing. */
    fun toggle(saved: List<String>?, id: String): List<String> {
        if (all.none { it.id == id }) return picked(saved)
        val now = picked(saved).toSet()
        val next = if (id in now) now - id else now + id
        return all.map { it.id }.filter { it in next }
    }

    /**
     * The leagues to show: the NFL and the picked ones, in the order the bridge sent them. With
     * nothing picked ([saved] null), every league the bridge sends.
     */
    fun shown(state: SportsState, saved: List<String>?): SportsState =
        if (saved == null) state else state.copy(leagues = state.leagues.filter { it.league == "nfl" || it.league in saved })
}
