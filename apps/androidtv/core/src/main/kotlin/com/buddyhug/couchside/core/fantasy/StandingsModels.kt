package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class StandingRow(
    val rank: Int,
    val teamId: String,
    val teamName: String,
    val wins: Int = 0,
    val losses: Int = 0,
    val ties: Int = 0,
    val pointsFor: Double = 0.0,
    val pointsAgainst: Double = 0.0,
    val streak: String = "",
    val playoffSeed: Boolean = false,
)

@Serializable
data class LeagueMatchupSummary(
    val id: String,
    val week: Int = 1,
    val homeTeam: String,
    val awayTeam: String,
    val homePoints: Double = 0.0,
    val awayPoints: Double = 0.0,
    val status: String = "live",
)

@Serializable
data class LeagueStandings(
    val leagueId: String = "",
    val leagueName: String = "",
    val week: Int = 1,
    val playoffTeams: Int = 4,
    val isDemo: Boolean = false,
    val standings: List<StandingRow> = emptyList(),
    val matchups: List<LeagueMatchupSummary> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun fromJson(text: String): LeagueStandings? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            null
        }
    }
}
