package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A public ESPN league this TV added (`GET /device/espn`, docs/bridge-api.md), with its team
 * in it. Keys look like `espn:123456` and `espn:123456.t.4`, as in `GET /leagues`. [name] and
 * [teamName] are user-written, and null when ESPN won't show the league now: [problem] says why.
 */
@Serializable
data class EspnLeague(
    val leagueId: String,
    val teamId: String,
    val name: String? = null,
    val teamName: String? = null,
    val problem: String? = null,
) {
    /** ESPN's own number for the league, such as "123456". */
    val espnId: String get() = leagueId.removePrefix("espn:")

    /** ESPN's number for this TV's team in it: 4 for `espn:123456.t.4`. */
    val teamNumber: Int? get() = teamId.substringAfterLast(".t.", "").toIntOrNull()

    /** "Sofa Kings · Couch & Co. League", or why ESPN won't show it. Show as text, never markup. */
    val label: String
        get() {
            val league = name?.ifBlank { null } ?: "ESPN league $espnId"
            val team = teamName?.ifBlank { null }
            return when {
                problem != null -> "$league · ${EspnLeagueHttp.problemText(problem)}"
                team != null -> "$team · $league"
                else -> league
            }
        }
}

@Serializable
data class EspnLeagues(val leagues: List<EspnLeague> = emptyList(), val max: Int = 8)

/** A team to pick in an ESPN league (`GET /device/espn/teams`): [team] is ESPN's number for it. */
@Serializable
data class EspnTeam(val teamId: String, val team: Int, val name: String = "", val owner: String? = null) {
    /** "Sofa Kings (manager9)". */
    val label: String
        get() {
            val shown = name.ifBlank { "Team $team" }
            return if (owner.isNullOrBlank()) shown else "$shown ($owner)"
        }
}

/** `GET /device/espn/teams?league=`: the league's name, season and teams. */
@Serializable
data class EspnLeagueTeams(
    val leagueId: String,
    val name: String? = null,
    val season: String = "",
    val teams: List<EspnTeam> = emptyList(),
) {
    val espnId: String get() = leagueId.removePrefix("espn:")
}

/** What was typed for an ESPN league: its number, and the team when a team page's link was pasted. */
data class EspnLeagueRef(val league: String, val team: Int? = null)

/** The TV's side of `/device/espn`: public ESPN leagues, which need no sign-in. */
object EspnLeagueHttp {
    const val PATH = "device/espn"
    const val TEAMS_PATH = "device/espn/teams"

    private val leagueNumber = Regex("^[0-9]{1,12}$")

    /**
     * The league in [typed]: a bare number such as "123456", or a link from ESPN's site such as
     * `https://fantasy.espn.com/football/team?leagueId=123456&teamId=4&seasonId=2026`.
     * Null when it's neither. The bridge reads the same, and has the last word.
     */
    fun ref(typed: String): EspnLeagueRef? {
        val text = typed.trim()
        if (leagueNumber.matches(text)) return EspnLeagueRef(text)
        if (text.any { it.isWhitespace() }) return null
        val withScheme = if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
        val url = withScheme.toHttpUrlOrNull() ?: return null
        val league = url.queryParameter("leagueId")?.takeIf { leagueNumber.matches(it) } ?: return null
        val team = url.queryParameter("teamId")?.toIntOrNull()?.takeIf { it > 0 }
        return EspnLeagueRef(league, team)
    }

    /** Why [typed] isn't an ESPN league, said before asking the bridge; null when it is one. */
    fun problem(typed: String): String? = when {
        typed.isBlank() -> "Type the league's ID, or paste its link from ESPN."
        ref(typed) == null -> "That isn't an ESPN league. Its ID is the number after leagueId= in the league's link."
        else -> null
    }

    /** What a saved league's `problem` code means, in a few words. */
    fun problemText(code: String): String = when (code) {
        "espn_private" -> "private now"
        "unknown_league" -> "gone from ESPN"
        "espn_unavailable" -> "ESPN isn't answering"
        else -> "ESPN couldn't read it"
    }

    fun leagues(body: String): EspnLeagues = BridgeProtocol.json.decodeFromString(EspnLeagues.serializer(), body)

    fun teams(body: String): EspnLeagueTeams = BridgeProtocol.json.decodeFromString(EspnLeagueTeams.serializer(), body)

    /** `PUT /device/espn`'s body: ESPN's league number and team number. */
    fun follow(league: String, team: Int): String = buildJsonObject {
        put("league", league)
        put("team", team)
    }.toString()

    /** `DELETE /device/espn/:league`'s path, with ESPN's number. */
    fun leaguePath(leagueId: String): String = "$PATH/" + leagueId.removePrefix("espn:").filter { it.isDigit() }

    /** Where to start in the team list: the team already picked or from a pasted link, else the first. */
    fun startAt(teams: List<EspnTeam>, team: Int?): Int = teams.indexOfFirst { it.team == team }.coerceAtLeast(0)

    /** `POST /device/teams`'s body, to follow the team just added. */
    fun followTeam(league: EspnLeague): String = BridgeHttp.addTeam(league.leagueId, league.teamId)
}
