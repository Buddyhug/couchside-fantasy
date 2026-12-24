package com.buddyhug.couchside.core.profile

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable

/** Whose games one of a page's banners shows: a national team's, a club's, all of a league's, or Richard Ríos's club's. */
@Serializable
data class BannerTeam(
    /** [NATIONAL], [CLUB], [LEAGUE] or [RIOS]. */
    val kind: String,
    /** The name to show. */
    val name: String,
    /** ESPN's id for the team, or the league's path ("col.1"). Null goes by the name. */
    val id: String? = null,
) {
    /** The same team or league as [other], whatever it's called now. */
    fun isSameAs(other: BannerTeam): Boolean = key == other.key

    val key: String get() = when {
        kind == RIOS -> RIOS
        this.isColombia -> "$NATIONAL:colombia"
        else -> "$kind:${id ?: name.lowercase()}"
    }

    /** What the banner is headed, on a page that follows [club] for Richard Ríos. */
    fun title(club: String): String = when {
        kind == RIOS -> "Richard Ríos · $club"
        isColombia -> "Selección Colombia"
        else -> name
    }

    private val isColombia: Boolean get() = kind == NATIONAL && name == "Colombia"

    companion object {
        const val NATIONAL = "national"
        const val CLUB = "club"
        const val LEAGUE = "league"
        const val RIOS = "rios"

        /** The most on a page: two rows of two. */
        const val MOST = 4

        val COLOMBIA = BannerTeam(NATIONAL, "Colombia")
        val RIOS_CLUB = BannerTeam(RIOS, "Richard Ríos's club")
        val STARTING = listOf(COLOMBIA, RIOS_CLUB)
    }
}

/** What the bridge offers to pick banner teams from (`GET /sports/teams`, docs/bridge-api.md). */
@Serializable
data class TeamList(val leagues: List<League> = emptyList(), val teams: List<Team> = emptyList()) {
    @Serializable
    data class League(val id: String, val name: String)

    @Serializable
    data class Team(val id: String, val name: String, val logo: String? = null)

    companion object {
        /** The league that stands for national teams. */
        const val NATIONAL = "national"

        fun decode(body: String): TeamList? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: Exception) {
            null
        }
    }
}
