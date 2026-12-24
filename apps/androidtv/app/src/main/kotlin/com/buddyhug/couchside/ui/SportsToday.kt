package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsChannels
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsView
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.delay

/** How often a TV that isn't paired reads the scores, here and in the player. */
internal const val UNPAIRED_REFRESH_MS = 30_000L

/** How often an open screen looks through this TV's guide again for games' channels. */
private const val FIND_CHANNELS_MS = 30 * 60_000L

/** The same when a source didn't load. */
private const val FIND_CHANNELS_AGAIN_MS = 60_000L

/** Today's games, for the Sports tab and Home. */
internal class TodaysGames(
    /** The leagues picked in Settings, with the scores of hidden teams left out. */
    val shown: SportsState,
    /** The same, with channels. */
    val sports: SportsState,
    /** The followed fantasy teams' stakes in the NFL games. */
    val cards: List<FantasyGuideCard>,
    val view: SportsView,
)

@Composable
internal fun rememberTodaysGames(model: AppModel, fantasy: FantasyModel): TodaysGames {
    val allSports by fantasy.sports.state.collectAsState()
    // The NFL and the leagues picked in Settings; the bridge may still hold others another TV picked.
    val settings = fantasy.settings
    val hidden = fantasy.hiddenSportsKeys
    val shown = remember(allSports, settings.sportsLeagues, hidden) {
        SportsFollows.mask(SportsLeagueChoices.shown(allSports, settings.sportsLeagues), hidden)
    }
    // The bridge's channels come first; games it sent none for get this TV's own (all of them when it isn't paired).
    val own = model.sportsChannels
    val sports = remember(shown, own) { SportsChannels.fill(shown, own) }
    val fantasyState by fantasy.store.state.collectAsState()
    val nflMatches = remember(shown, fantasyState.matches, own) { SportsChannels.fillNfl(shown, fantasyState.matches, own) }
    val cards = remember(fantasyState.games, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey) {
        FantasyGuide.cards(fantasyState.games.values, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey)
    }
    val view = remember(sports, cards, nflMatches, settings.followedTeams) {
        SportsBoard.view(sports, cards, nflMatches, followed = settings.followedTeams)
    }
    return remember(shown, sports, cards, view) { TodaysGames(shown, sports, cards, view) }
}

/**
 * Keeps the scores coming while a screen with games is open. A paired TV gets them on the
 * bridge's socket. One that isn't paired yet has no socket, so it reads them every 30 seconds.
 * Gives whether the last read worked, null before the first and for a TV that doesn't need them.
 */
@Composable
internal fun readScoresUnpaired(fantasy: FantasyModel): Boolean? {
    val bridgeAddress = fantasy.bridge?.toString()
    var worked by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(fantasy.paired, bridgeAddress) {
        if (fantasy.paired || bridgeAddress == null) return@LaunchedEffect
        while (true) {
            worked = fantasy.refreshSportsWithoutPairing()
            delay(UNPAIRED_REFRESH_MS)
        }
    }
    return worked
}

/**
 * Looks for [games]' channels on this TV's own sources, [after] a while, and again when the
 * games, a network, the sources or their channels change. Gives whether it's looking now.
 */
@Composable
internal fun findChannels(model: AppModel, games: List<SportsGame>, after: Long = 0): Boolean {
    var finding by remember { mutableStateOf(false) }
    val toFind = remember(games) { SportsChannels.signature(games) }
    LaunchedEffect(toFind, model.sources, model.channelFilter, model.wholeListChanges) {
        if (toFind.isEmpty() || model.sources.none { it.kind != SourceKind.APP }) return@LaunchedEffect
        delay(after)
        while (true) {
            finding = true
            val complete = try {
                model.findSportsChannels(games)
            } finally {
                finding = false
            }
            delay(if (complete) FIND_CHANNELS_MS else FIND_CHANNELS_AGAIN_MS)
        }
    }
    return finding
}

/**
 * Plays [row]'s channel, [first] when given, with its other channels on the same source a press
 * of up or down away. Gives what went wrong when it can't.
 */
internal suspend fun watchGame(row: SportsRow, model: AppModel, navigator: Navigator, first: ChannelMatch? = null): String? {
    val ordered = listOfNotNull(first) + row.channels.filter { it != first }
    if (ordered.isEmpty()) return "No channel on your sources shows ${SportsBoard.scoreLine(row.game)} yet."
    val found = model.resolveMatches(ordered)
    val (source, _) = found.firstOrNull()
        ?: return "Couldn't find ${row.bestChannel?.channelName ?: "its channel"} on your sources."
    val channels: List<LiveChannel> = found.filter { it.first.id == source.id }.map { it.second }.distinctBy { it.id }
    navigator.push(Screen.Player(source.id, channels, 0, onChannel = {}))
    return null
}
