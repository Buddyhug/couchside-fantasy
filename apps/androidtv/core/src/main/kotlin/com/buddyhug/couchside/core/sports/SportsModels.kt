package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.format.DateTimeParseException

// The Sports tab's models, as the bridge's `sports` message has them (docs/bridge-api.md,
// Sports tab). Every league comes from the bridge: the NFL from its game feed, the others
// from ESPN's public scoreboards. Team names are ESPN's, shown as plain text.
//
// A league is its id as a string ("nba", "ncaaf"), so a league a newer bridge adds still
// shows, under the label the bridge gives it.

@Serializable
enum class SportsStatus {
    @SerialName("pre") Pre,
    @SerialName("live") Live,

    /** Halftime, or a soccer break. */
    @SerialName("half") Half,
    @SerialName("final") Final,

    /** Postponed, suspended or canceled: listed today, not being played. */
    @SerialName("postponed") Postponed,
    Unknown,
}

@Serializable
data class SportsTeam(
    val id: String = "",
    val abbr: String,
    /** The nickname or club name: "Knicks". */
    val name: String = "",
    /** "New York Knicks". */
    val displayName: String = "",
    val location: String? = null,
    val score: Int = 0,
    /** College poll rank, 1 to 25. */
    val rank: Int? = null,
    /** "15-13". */
    val record: String? = null,
    /** Six hex digits, no #. */
    val color: String? = null,
    /** An https link to its logo on ESPN's picture host. Null from an older bridge. */
    val logo: String? = null,
    /** Points in each period so far, first to last. */
    val periods: List<Int> = emptyList(),
)

/** One of a game's top players, as ESPN lists them: "PASS", "M. Singleton", "18/22, 243 YDS, 1 TD". [team]: "home" or "away". */
@Serializable
data class SportsLeader(val team: String, val label: String = "", val name: String = "", val stat: String = "")

/** Where a game is on TV, as ESPN names the network. [market]: "national", "home" or "away". */
@Serializable
data class Broadcast(val name: String, val market: String = "national")

@Serializable
data class SportsGame(
    /** ESPN's event id (the NFL's are the game feed's ids). Unique within a league only. */
    val id: String,
    val league: String,
    /** ISO-8601 UTC. */
    val start: String? = null,
    val status: SportsStatus = SportsStatus.Unknown,
    /** ESPN's short status: "4:12 - 3rd", "Halftime", "Final/OT", "12/21 - 7:00 PM EST". */
    val detail: String = "",
    val period: Int? = null,
    val clock: String? = null,
    val home: SportsTeam,
    val away: SportsTeam,
    val broadcasts: List<Broadcast> = emptyList(),
    val neutralSite: Boolean = false,
    /** Football, while it's on: "home" or "away". */
    val possession: String? = null,
    val redZone: Boolean = false,
    /** Football, while it's on: "4th & 1 at MTSU 14". */
    val downDistance: String? = null,
    /** "Spectrum Center, Charlotte". */
    val venue: String? = null,
    /** What the game is, when ESPN says: "Myrtle Beach Bowl". */
    val note: String? = null,
    /** Top players, up to three per team: the season's before the start, the game's after. */
    val leaders: List<SportsLeader> = emptyList(),
    /** The betting line and total before the start. Shown only when lines are turned on in Settings. */
    val line: String? = null,
    val overUnder: Double? = null,
    /** Set on this TV, never by the bridge: a team's scores are hidden ([SportsFollows.mask]). */
    val scoreHidden: Boolean = false,
) {
    val startTime: Instant?
        get() = start?.let {
            try {
                Instant.parse(it)
            } catch (e: DateTimeParseException) {
                null
            }
        }

    /** On, or at a break. */
    val isOn: Boolean get() = status == SportsStatus.Live || status == SportsStatus.Half

    /** Over, or not being played today. */
    val isDone: Boolean get() = status == SportsStatus.Final || status == SportsStatus.Postponed
}

/** One league as the bridge has it now: a whole `sports` message. */
@Serializable
data class SportsLeague(
    val league: String,
    val label: String = league.uppercase(),
    val games: List<SportsGame> = emptyList(),
    val updatedAt: String? = null,
    /** Set while the bridge's reads of this league have failed with games on: scores may be behind. */
    val staleSince: String? = null,
    /** Each game's channels, best first. Empty for the NFL, whose channels come in `matches`. */
    val matches: List<ChannelMatch> = emptyList(),
)
