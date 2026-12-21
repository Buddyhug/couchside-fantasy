package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.FantasyPlayer

/** A sport game enriched with optional NFL fantasy stakes and matched IPTV channels. */
data class SportsCardModel(
    val game: SportGame,
    val matches: List<MatchedSportsChannel> = emptyList(),
    val myStarters: List<FantasyPlayer> = emptyList(),
    val oppStarters: List<FantasyPlayer> = emptyList(),
    val myRedZone: Boolean = false,
) {
    val bestMatch: MatchedSportsChannel? get() = matches.firstOrNull()
    val hasFantasyStakes: Boolean get() = myStarters.isNotEmpty() || oppStarters.isNotEmpty()
    val fantasyWeight: Int get() = myStarters.size * 3 + oppStarters.size
}

data class SportsBoardSections(
    val featured: SportsCardModel?,
    val live: List<SportsCardModel>,
    val upcoming: List<SportsCardModel>,
    val finals: List<SportsCardModel>,
)

/** Pure sorting, filtering, and spotlight selection for the Sports page. */
object SportsRanking {
    fun filterAndSection(
        cards: List<SportsCardModel>,
        filter: SportFilter,
    ): SportsBoardSections {
        val filtered = when (filter) {
            SportFilter.ALL_LIVE -> cards
            else -> cards.filter { it.game.league.filter == filter }
        }

        val live = filtered
            .filter { it.game.isLive }
            .sortedWith(
                compareByDescending<SportsCardModel> { it.myRedZone }
                    .thenByDescending { it.game.redZone }
                    .thenByDescending { it.myStarters.size }
                    .thenByDescending { it.oppStarters.size }
                    .thenByDescending { it.bestMatch != null }
                    .thenBy { it.game.scoreDiff }
                    .thenBy { it.game.startTimeEpochMs },
            )

        val upcoming = filtered
            .filter { it.game.status == SportGameStatus.PREGAME }
            .sortedWith(
                compareBy<SportsCardModel> { it.game.startTimeEpochMs }
                    .thenByDescending { it.fantasyWeight }
                    .thenByDescending { it.bestMatch != null },
            )

        val finals = filtered
            .filter { it.game.status == SportGameStatus.FINAL }
            .sortedWith(
                compareByDescending<SportsCardModel> { it.fantasyWeight }
                    .thenByDescending { it.game.startTimeEpochMs },
            )

        val featured = live.firstOrNull()
            ?: upcoming.firstOrNull { it.hasFantasyStakes }
            ?: upcoming.firstOrNull()

        return SportsBoardSections(
            featured = featured,
            live = live,
            upcoming = upcoming,
            finals = finals,
        )
    }

    /** Live game count per filter pill (for badge counts). */
    fun liveCounts(cards: List<SportsCardModel>): Map<SportFilter, Int> {
        val counts = LinkedHashMap<SportFilter, Int>()
        val liveGames = cards.filter { it.game.isLive }
        counts[SportFilter.ALL_LIVE] = liveGames.size
        for (f in SportFilter.entries) {
            if (f == SportFilter.ALL_LIVE) continue
            counts[f] = liveGames.count { it.game.league.filter == f }
        }
        return counts
    }
}
