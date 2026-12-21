package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** One team's line in a table: a cell for each of its group's columns. */
@Serializable
data class StandingsRow(val id: String = "", val abbr: String, val name: String = "", val cells: List<String> = emptyList())

/** One table: "AFC East", "Eastern Conference". Rows come best first. */
@Serializable
data class StandingsGroup(val name: String = "", val columns: List<String> = emptyList(), val rows: List<StandingsRow> = emptyList())

/** A league's standings, as `GET /sports/standings` gives them (docs/bridge-api.md, Sports tab). */
@Serializable
data class SportsStandings(
    val league: String,
    val label: String = league.uppercase(),
    val season: String? = null,
    val groups: List<StandingsGroup> = emptyList(),
    val updatedAt: String? = null,
) {
    /**
     * These standings for this TV: tables with a [followed] team first, and the numbers of
     * [hidden] teams blanked, since a new win or loss gives a game away. Keys as [SportsFollows] keeps them.
     */
    fun forTv(followed: Set<String>, hidden: Set<String>): SportsStandings = copy(
        groups = groups
            .sortedByDescending { g -> g.rows.any { SportsFollows.key(league, it.abbr) in followed } }
            .map { g ->
                g.copy(rows = g.rows.map { r -> if (SportsFollows.key(league, r.abbr) in hidden) r.copy(cells = r.cells.map { "" }) else r })
            },
    )

    companion object {
        fun decode(body: String): SportsStandings? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
