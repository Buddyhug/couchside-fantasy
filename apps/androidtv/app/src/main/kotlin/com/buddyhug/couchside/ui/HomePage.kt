package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.sports.GameCard
import com.buddyhug.couchside.core.sports.SportsColors
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsTeam
import com.buddyhug.couchside.core.sports.rightNow
import com.buddyhug.couchside.data.WatchlistItem
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Games in the first row, after the matchup. */
private const val GAMES = 8

/** Home reads whole channel lists to find the games' channels, so it lets what's on screen load first. */
private const val FIND_AFTER_MS = 4_000L

private const val MATCHUP = "home:matchup"
private const val START_LIVE = "home:live"
private const val START_MOVIES = "home:movies"
private const val START_FANTASY = "home:pair"

private fun gameKey(row: SportsRow) = "home:game:${row.key}"

private fun savedKey(item: WatchlistItem) = "home:saved:${item.key}"

/**
 * The first screen (design: the Home page of https://claude.ai/artifact/MSHaJQYPYqTviiUEDUj1GX):
 * the fantasy matchup and today's games, then what was being watched, the last channels, and the
 * watchlist, from every source. A row with nothing in it is left out.
 */
@Composable
internal fun HomePage(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    focus: FocusMemory,
    tabKeys: Set<String>,
    tabKey: String,
    onFantasy: () -> Unit,
    onGame: (String) -> Unit,
    onLiveTv: () -> Unit,
    onMovies: () -> Unit,
) {
    val fantasyState by fantasy.store.state.collectAsState()
    val matchup = if (fantasy.paired) fantasyState.matchup else null
    val today = rememberTodaysGames(model, fantasy)
    readScoresUnpaired(fantasy)
    val games = remember(today.view) { today.view.rightNow(GAMES) }
    val finding = findChannels(model, remember(games) { games.map { it.game } }, after = FIND_AFTER_MS)
    val recent = rememberRecent(model)
    val clock = rememberMinuteClock()
    val zone = remember { ZoneId.systemDefault() }
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }

    val sources = model.sources
    val watching = remember(model.watchProgress, sources) { model.watchProgress.filter { item -> sources.any { it.id == item.sourceId } } }
    val saved = remember(model.watchlist, sources) {
        model.watchlist.mapNotNull { item -> sources.firstOrNull { it.id == item.sourceId }?.let { item to savedPoster(it, item) } }
    }
    val keys = buildSet {
        addAll(tabKeys)
        if (matchup != null) add(MATCHUP)
        games.forEach { add(gameKey(it)) }
        watching.forEach { add(watchingKey(it)) }
        recent.rows.forEach { add(it.key) }
        saved.forEach { add(savedKey(it.first)) }
        addAll(listOf(START_LIVE, START_MOVIES, START_FANTASY))
    }
    FocusFallback(focus, keys, tabKey, settled = recent.settled)

    LazyColumn(
        // It starts under the top bar, so Down from a tab goes into it.
        modifier = Modifier.fillMaxSize().padding(top = 72.dp).sidewaysStaysInside(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        notice?.let { text -> item("notice") { Box(Modifier.padding(horizontal = 48.dp)) { ProblemText(text) } } }
        if (matchup != null || games.isNotEmpty()) {
            item("now") {
                // The matchup is the null one, first.
                val cards: List<SportsRow?> = if (matchup != null) listOf(null) + games else games
                TileShelf("Right now", cards, { if (it == null) MATCHUP else gameKey(it) }, focus) { row, modifier ->
                    if (row != null) {
                        HomeGameCard(row, GameCard.of(row, clock.value, zone, finding), modifier) {
                            if (row.game.isOn && row.channels.isNotEmpty()) {
                                scope.launch { notice = watchGame(row, model, navigator) }
                            } else {
                                onGame(row.key)
                            }
                        }
                    } else if (matchup != null) {
                        MatchupCard(matchup, modifier, onFantasy)
                    }
                }
            }
        }
        if (watching.isNotEmpty()) {
            item("watching") {
                TileShelf("Continue watching", watching, ::watchingKey, focus) { item, modifier ->
                    WatchingCard(item, modifier) {
                        model.source(item.sourceId)?.let { resume(item, it, model) }?.let(navigator::push)
                    }
                }
            }
        }
        if (recent.rows.isNotEmpty()) {
            item("recent") {
                TileShelf("Recent channels", recent.rows, { it.key }, focus) { row, modifier ->
                    RecentCard(row, model, clock, modifier) { playRecent(row, recent.rows, navigator) }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item("watchlist") {
                TileShelf("My watchlist", saved, { savedKey(it.first) }, focus) { (_, poster), modifier ->
                    PosterTile(poster.title, poster.imageUrl, modifier) { navigator.push(poster.screen) }
                }
            }
        }
        // Nothing watched or saved yet, or not much: ways in, so the page is never bare.
        if (recent.settled && watching.isEmpty() && recent.rows.isEmpty() && saved.isEmpty()) {
            item("start") {
                Column(Modifier.padding(horizontal = 48.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("What you watch shows up here", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Channels you've played, movies and shows you're partway through, and your watchlist.",
                        color = Palette.mute,
                        fontSize = 14.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("Live TV", onLiveTv, Modifier.remembersFocus(focus, START_LIVE))
                        PillButton("Movies", onMovies, Modifier.remembersFocus(focus, START_MOVIES))
                        if (!fantasy.paired) PillButton("Set up fantasy", onFantasy, Modifier.remembersFocus(focus, START_FANTASY))
                    }
                }
            }
        }
    }
}

private val CARD_HEIGHT = 125.dp

/** This week's matchup: both scores, the win chance, and who's playing now. */
@Composable
private fun MatchupCard(matchup: Matchup, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(13.dp), modifier = modifier.width(336.dp).height(CARD_HEIGHT)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row {
                Text(
                    "${matchup.leagueName.ifBlank { "Your league" }} · Week ${matchup.week}",
                    color = RowInk.mute,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                )
                Text("${matchup.winChance}% to win", color = RowInk.mute, fontSize = 12.sp, lineHeight = 15.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MatchupSide(matchup.me, RowInk.text, Alignment.Start, Modifier.weight(1f))
                MatchupSide(matchup.opp, RowInk.mute, Alignment.End, Modifier.weight(1f))
            }
            ProgressBar(matchup.winChance / 100f, Modifier.fillMaxWidth())
            Text(
                FantasyText.playingNow(matchup.me),
                color = RowInk.mute,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MatchupSide(team: FantasyTeam, color: Color, side: Alignment.Horizontal, modifier: Modifier) {
    Column(modifier, horizontalAlignment = side) {
        Text(
            team.teamName,
            color = RowInk.text,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(FantasyText.points(team.points), color = color, fontSize = 30.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold)
    }
}

/** A game in the home team's color: its clock and channel, and the score between the teams. */
@Composable
private fun HomeGameCard(row: SportsRow, card: GameCard, modifier: Modifier, onClick: () -> Unit) {
    val game = row.game
    val color = argb(SportsColors.card(game.home.color) ?: SportsColors.card(game.away.color)) ?: Palette.panel
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = color,
        focusedColor = color,
        modifier = modifier.width(250.dp).height(CARD_HEIGHT),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 13.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                card.pill?.let { text ->
                    Text(
                        text,
                        color = if (card.isLive) Color(0xFF1C0007) else Palette.text,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 130.dp)
                            .clip(CircleShape)
                            .background(if (card.isLive) Palette.hot else Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 8.dp, vertical = 1.dp),
                    )
                }
                Text(
                    listOfNotNull(row.bestChannel?.channelName, if (row.yours.isEmpty()) null else "${row.yours.size} of yours").joinToString(" · "),
                    color = Palette.text,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GameSide(game.away)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CardMiddle(card) }
                GameSide(game.home)
            }
        }
    }
}

@Composable
private fun GameSide(team: SportsTeam) {
    Column(Modifier.width(66.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TeamCrest(team, 42.dp)
        Text(
            team.name.ifBlank { team.abbr },
            color = Palette.text,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
