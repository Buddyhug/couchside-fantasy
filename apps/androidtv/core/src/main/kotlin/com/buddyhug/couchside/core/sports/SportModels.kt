package com.buddyhug.couchside.core.sports

import kotlin.math.abs

/** Top-level league filter pills shown on the Sports page. */
enum class SportFilter(val id: String, val label: String) {
    ALL_LIVE("all", "All Live"),
    NFL("nfl", "NFL"),
    NBA("nba", "NBA"),
    MLB("mlb", "MLB"),
    NHL("nhl", "NHL"),
    NCAAF("ncaaf", "NCAAF"),
    NCAAB("ncaab", "NCAAB"),
    SOCCER("soccer", "Soccer"),
}

/** Concrete sports leagues polled from ESPN's public scoreboard endpoints. */
enum class SportLeague(
    val id: String,
    val badge: String,
    val displayName: String,
    val espnPath: String,
    val filter: SportFilter,
    val accentHex: Long,
) {
    NFL("nfl", "NFL", "NFL", "football/nfl", SportFilter.NFL, 0xFF3CF0A0),
    NBA("nba", "NBA", "NBA", "basketball/nba", SportFilter.NBA, 0xFFFF8A3D),
    MLB("mlb", "MLB", "MLB", "baseball/mlb", SportFilter.MLB, 0xFF4DA3FF),
    NHL("nhl", "NHL", "NHL", "hockey/nhl", SportFilter.NHL, 0xFF7DD3FC),
    NCAAF("ncaaf", "NCAAF", "College Football", "football/college-football", SportFilter.NCAAF, 0xFFFACC15),
    NCAAB("ncaab", "NCAAB", "Men's College Basketball", "basketball/mens-college-basketball", SportFilter.NCAAB, 0xFFC084FC),
    EPL("epl", "EPL", "Premier League", "soccer/eng.1", SportFilter.SOCCER, 0xFF34D399),
    MLS("mls", "MLS", "MLS", "soccer/usa.1", SportFilter.SOCCER, 0xFF38BDF8),
    UCL("ucl", "UCL", "Champions League", "soccer/uefa.champions", SportFilter.SOCCER, 0xFF818CF8),
    ;

    val scoreboardUrl: String
        get() = "https://site.api.espn.com/apis/site/v2/sports/$espnPath/scoreboard"
}

enum class SportGameStatus {
    PREGAME,
    LIVE,
    HALFTIME,
    FINAL,
}

data class SportTeam(
    val id: String,
    val abbr: String,
    val name: String,
    val displayName: String,
    val score: Int = 0,
    val colorHex: String? = null,
    val logoUrl: String? = null,
    val record: String? = null,
)

data class SportGame(
    val id: String,
    val league: SportLeague,
    val status: SportGameStatus,
    val statusDetail: String,
    val startTimeEpochMs: Long,
    val away: SportTeam,
    val home: SportTeam,
    val broadcasts: List<String> = emptyList(),
    val redZone: Boolean = false,
    val possessionTeamId: String? = null,
    val situationText: String? = null,
) {
    val isLive: Boolean
        get() = status == SportGameStatus.LIVE || status == SportGameStatus.HALFTIME

    val scoreDiff: Int
        get() = abs(home.score - away.score)

    /** Unique key across leagues (ESPN event IDs can overlap across different sports). */
    val key: String
        get() = "${league.id}:$id"

    val primaryBroadcast: String?
        get() = broadcasts.firstOrNull()
}
