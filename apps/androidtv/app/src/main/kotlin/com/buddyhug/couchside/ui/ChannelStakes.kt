package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.model.LiveChannel

/** What the week's games mean to the followed teams, one card a game, worked out again only when one of them changes. */
@Composable
internal fun rememberGameCards(state: FantasyState): List<FantasyGuideCard> =
    remember(state.games, state.matches, state.matchup, state.teams, state.activeTeamKey) {
        FantasyGuide.cards(state.games.values, state.matchup, state.matches, state.teams, state.activeTeamKey)
    }

/** The games on now or later that matter to the followed teams, and which of a source's channels show them. */
@Immutable
internal class ChannelStakes(cards: List<FantasyGuideCard>, matches: List<ChannelMatch>) {
    companion object {
        val Empty = ChannelStakes(emptyList(), emptyList())
    }

    val byGame: Map<String, GameStakes> =
        GuideStakes.byGame(cards).filterValues { it.matters && it.game.status != GameStatus.Final }

    val games: List<Game> = byGame.values.map(GameStakes::game)

    /** The games and when each kicks off: equal until one is added, dropped or moved, whatever the scores do. */
    val slots: List<Pair<String, String?>> = games.map { it.id to it.kickoff }

    /** Only the channels of those games, so a list of channels doesn't look through every game's. */
    private val matches = matches.filter { it.gameId in byGame }

    /** The game the bridge matched to [channel] that matters most, if any. */
    fun on(source: SourceConfig, channel: LiveChannel): GameStakes? {
        if (matches.isEmpty()) return null
        return matches
            .filter { FantasyGuide.sourceMatches(it.sourceId, source.kind, source.id) && channel.matchesBridge(it) }
            .mapNotNull { byGame[it.gameId] }
            .maxByOrNull { it.yours * 3 + it.theirs + if (it.game.redZone) 4 else 0 }
    }
}

@Composable
internal fun rememberChannelStakes(cards: List<FantasyGuideCard>, state: FantasyState): ChannelStakes =
    remember(cards, state.matches) { ChannelStakes(cards, state.matches) }
