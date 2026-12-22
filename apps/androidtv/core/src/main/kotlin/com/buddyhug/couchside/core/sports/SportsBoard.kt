package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.GuidePlayer
import com.buddyhug.couchside.core.fantasy.PlayerState
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One game on the Sports tab, with what it means to the followed teams and where it's on. */
data class SportsRow(
    val game: SportsGame,
    /** The league's label: "NBA", "College Football". */
    val leagueLabel: String,
    /** Every followed team's starters in it (NFL games only), each player once. */
    val yours: List<GuidePlayer> = emptyList(),
    /** The same for their opponents. */
    val theirs: List<GuidePlayer> = emptyList(),
    /** Its channels on the bridge's sources, best first. */
    val channels: List<ChannelMatch> = emptyList(),
    /** The teams followed on this TV that play in it. */
    val followedTeams: List<SportsTeam> = emptyList(),
) {
    val followed: Boolean get() = followedTeams.isNotEmpty()

    /** A key unique across leagues, for lists and focus. */
    val key: String get() = "${game.league}:${game.id}"

    val bestChannel: ChannelMatch? get() = channels.firstOrNull()

    /** Inside the 20 now, by the scoreboard or a followed player's state. */
    val redZone: Boolean
        get() = game.isOn && !game.scoreHidden && (game.redZone || (yours + theirs).any { it.player.state == PlayerState.RedZone })

    /** Someone's starters are in it. */
    val hasStakes: Boolean get() = yours.isNotEmpty() || theirs.isNotEmpty()

    /**
     * How much it matters right now: the Fantasy Guide's count (yours 3, theirs 1), plus 4
     * when yours are in the red zone, 2 when theirs are, 1 for a red zone with nobody in it.
     */
    val stakes: Int
        get() {
            val base = yours.size * 3 + theirs.size
            if (!redZone) return base
            val mineIn = yours.any { it.player.state == PlayerState.RedZone } || (game.redZone && yours.isNotEmpty())
            val theirsIn = theirs.any { it.player.state == PlayerState.RedZone } || (game.redZone && theirs.isNotEmpty())
            return base + when {
                mineIn -> 4
                theirsIn -> 2
                else -> 1
            }
        }
}

/** A league button: [league] null is All. [live] counts games on now, nothing else. */
data class SportsPill(val league: String?, val label: String, val live: Int)

/** Everything the Sports tab shows for one choice of league. */
data class SportsView(
    val pills: List<SportsPill>,
    /** The game that matters most now: the top live game, else the next one to start. */
    val spotlight: SportsRow?,
    /** Games on now, spotlight left out: followed teams' first, then most at stake. */
    val live: List<SportsRow>,
    /** Not started yet: followed teams' first, then soonest. */
    val upcoming: List<SportsRow>,
    /** Over or postponed: followed teams' first, then most recent. */
    val finals: List<SportsRow>,
    /** Labels of the shown leagues whose scores may be behind. */
    val stale: List<String>,
) {
    val isEmpty: Boolean get() = spotlight == null && live.isEmpty() && upcoming.isEmpty() && finals.isEmpty()
}

/**
 * The Sports tab's ranking (step 3 of the Sports tab plan). Fantasy stakes come from
 * [FantasyGuideCard]s, so every followed team counts, their opponents too, and the tab
 * agrees with the Fantasy Guide strip and the TV guide's tags. Only NFL games have stakes.
 */
object SportsBoard {
    const val NFL = "nfl"

    /**
     * [state]'s games as the tab shows them, for [selected] league (null: all). [cards] are
     * FantasyGuide.cards for the NFL week; [nflMatches] the snapshot's `matches`, for NFL
     * games no card covers. [followed] are the teams followed on this TV ([SportsFollows]).
     */
    fun view(
        state: SportsState,
        cards: List<FantasyGuideCard> = emptyList(),
        nflMatches: List<ChannelMatch> = emptyList(),
        selected: String? = null,
        followed: Set<String> = emptySet(),
    ): SportsView {
        val cardsById = cards.associateBy { it.game.id }
        val nflByGame = nflMatches.groupBy { it.gameId }
        val order = state.leagues.mapIndexed { i, l -> l.league to i }.toMap()
        val shown = state.leagues.filter { selected == null || it.league == selected }

        val rows = shown.flatMap { league ->
            val byGame = league.matches.groupBy { it.gameId }
            league.games.map { game ->
                if (league.league == NFL) {
                    val card = cardsById[game.id]
                    SportsRow(
                        game, league.label,
                        yours = card?.yours.orEmpty(),
                        theirs = card?.theirs.orEmpty(),
                        channels = card?.matches?.takeIf { it.isNotEmpty() } ?: nflByGame[game.id].orEmpty(),
                        followedTeams = SportsFollows.teams(game, followed),
                    )
                } else {
                    SportsRow(game, league.label, channels = byGame[game.id].orEmpty(), followedTeams = SportsFollows.teams(game, followed))
                }
            }
        }
        val leagueOrder = compareBy<SportsRow> { order[it.game.league] ?: Int.MAX_VALUE }
        val live = rows.filter { it.game.isOn }.sortedWith(
            compareByDescending<SportsRow> { it.followed }
                .thenByDescending { it.stakes }
                .then(compareByDescending { it.redZone })
                .then(leagueOrder)
                .thenBy { it.game.startTime ?: Instant.MAX }
                .thenBy { it.game.id },
        )
        val upcoming = rows.filter { !it.game.isOn && !it.game.isDone }.sortedWith(
            compareByDescending<SportsRow> { it.followed }
                .thenBy { it.game.startTime ?: Instant.MAX }
                .thenByDescending { it.stakes }
                .then(leagueOrder)
                .thenBy { it.game.id },
        )
        val finals = rows.filter { it.game.isDone }.sortedWith(
            compareByDescending<SportsRow> { it.followed }
                .thenByDescending { it.game.startTime ?: Instant.MIN }
                .then(leagueOrder)
                .thenBy { it.game.id },
        )
        val spotlight = live.firstOrNull() ?: upcoming.firstOrNull { it.followed } ?: upcoming.firstOrNull { it.hasStakes } ?: upcoming.firstOrNull()

        val pills = buildList {
            add(SportsPill(null, "All", state.leagues.sumOf { l -> l.games.count { it.isOn } }))
            for (l in state.leagues) add(SportsPill(l.league, l.label, l.games.count { it.isOn }))
        }
        return SportsView(
            pills = pills,
            spotlight = spotlight,
            live = live.filter { it !== spotlight },
            upcoming = upcoming.filter { it !== spotlight },
            finals = finals,
            stale = shown.filter { it.staleSince != null }.map { it.label },
        )
    }

    /** "NY 17 @ CLE 13", away first, as the bridge lists teams. Before the start, no scores: "NY @ CLE". */
    fun scoreLine(game: SportsGame): String {
        val away = game.away.rankedAbbr()
        val home = game.home.rankedAbbr()
        return if (game.status == SportsStatus.Pre || game.status == SportsStatus.Unknown || game.scoreHidden) "$away @ $home"
        else "$away ${game.away.score} @ $home ${game.home.score}"
    }

    private fun SportsTeam.rankedAbbr(): String = if (rank != null) "#$rank $abbr" else abbr

    /**
     * What's happening: ESPN's status, and the down and distance while a football game is on
     * ("4:12 - 4th · 4th & 1 at MTSU 14"). Before the start: the start time in [zone] ("7:00 PM").
     */
    fun statusLine(game: SportsGame, zone: ZoneId): String {
        if (game.status == SportsStatus.Pre) game.startTime?.let { return startTime(it, zone) }
        val down = game.downDistance?.takeIf { game.isOn && it.isNotBlank() }
        return listOfNotNull(game.detail.takeIf { it.isNotBlank() }, down, "score hidden".takeIf { game.scoreHidden && game.status != SportsStatus.Unknown }).joinToString(" · ")
    }

    private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    fun startTime(at: Instant, zone: ZoneId): String = TIME.format(at.atZone(zone))

    /** Whether a league's scores have been behind long enough to say so on the tab. */
    fun isStale(league: SportsLeague, now: Instant, after: Duration = Duration.ZERO): Boolean {
        val since = league.staleSince?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return false
        return !now.isBefore(since.plus(after))
    }
}
