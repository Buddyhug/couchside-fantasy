package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.sports.GameCard
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsChannels
import com.buddyhug.couchside.core.sports.SportsDay
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGamePage
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsShelf
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.rightNow
import com.buddyhug.couchside.core.sports.shelves
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/** The 2×2 Live Multiview's tiles. A source's own stream limit can lower it when it opens. */
private const val MULTIVIEW_MAX = 4

private fun List<SportsShelf>.rowByKey(key: String): SportsRow? = firstNotNullOfOrNull { shelf -> shelf.rows.firstOrNull { it.key == key } }

/**
 * The Sports tab: day buttons, then a row of big game cards for the followed and fantasy teams'
 * games and one for each league, after AnyTV's sports screen (design:
 * https://claude.ai/artifact/P8jM8i7jHiomg2KSHcHHkN). The games, their channels, the order and
 * the words on the cards all come from the core ([SportsBoard.view], [shelves], [GameCard]);
 * this only lays them out and plays a game's channel.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SportsScreen(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    focus: FocusMemory,
    tabKey: String,
    onOpenSettings: () -> Unit,
    /** A game to open the page of, by row key, such as one picked on Home. */
    openGame: String? = null,
    onGameOpened: () -> Unit = {},
) {
    val settings = fantasy.settings
    val hidden = fantasy.hiddenSportsKeys
    val today = rememberTodaysGames(model, fantasy)
    val shown = today.shown
    val sports = today.sports
    val cards = today.cards
    val view = today.view
    val own = model.sportsChannels
    val fantasyState by fantasy.store.state.collectAsState()
    val hasSources = model.sources.any { it.kind != SourceKind.APP }
    var picking by remember { mutableStateOf<SportsRow?>(null) }
    var standingsOpen by remember { mutableStateOf(false) }
    var leaguesOpen by remember { mutableStateOf(false) }
    var dayOffset by rememberSaveable { mutableIntStateOf(0) }
    val day = SportsDay(dayOffset)
    /** The other day's games, as the bridge gave them. Null while they're read, or if it couldn't. */
    var otherDay by remember { mutableStateOf<SportsState?>(null) }
    var otherDayFailed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** Games picked for Multiview, by row key, in the order picked. At most [MULTIVIEW_MAX]. */
    var picks by remember { mutableStateOf(emptyList<String>()) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val bridgeAddress = fantasy.bridge?.toString()
    /** Whether the last `GET /sports` worked, for a TV with a bridge address that isn't paired. */
    val openRead = readScoresUnpaired(fantasy)
    val shelves = remember(view) { view.shelves() }
    /** The game the hero is about: the first one on now, else the next one. */
    val top = remember(view) { view.rightNow(1).firstOrNull() }
    LaunchedEffect(day, settings.sportsLeagues, bridgeAddress) {
        otherDay = null
        otherDayFailed = false
        if (day.isToday) return@LaunchedEffect
        val read = fantasy.sportsDay(day.date(Instant.now(), zone))
        otherDay = read
        otherDayFailed = read == null
    }
    val dayShelves = remember(otherDay, hidden, cards, fantasyState.matches, own, settings.followedTeams) {
        otherDay?.let {
            val filled = SportsChannels.fill(SportsFollows.mask(it, hidden), own)
            SportsBoard.view(filled, cards, SportsChannels.fillNfl(filled, fantasyState.matches, own), followed = settings.followedTeams).shelves()
        }
    }
    // Looks for the games' channels on this TV's own sources, again when the games, a network or the sources change.
    val games = remember(shown, otherDay) { (otherDay ?: shown).leagues.flatMap { it.games } }
    val finding = findChannels(model, games)
    LaunchedEffect(openGame, shelves) {
        val row = shelves.rowByKey(openGame ?: return@LaunchedEffect) ?: return@LaunchedEffect
        picking = row
        onGameOpened()
    }

    fun watch(row: SportsRow, first: ChannelMatch? = null) {
        scope.launch { notice = watchGame(row, model, navigator, first) }
    }

    /** OK on a card: plays a game that's on, and opens the page of one that isn't or has no channel, so a press always does something. */
    fun open(row: SportsRow) {
        if (row.game.isOn && row.channels.isNotEmpty()) watch(row) else picking = row
    }

    /** Adds [row] to the Multiview picks, or takes it off. */
    fun togglePick(row: SportsRow) {
        picks = when {
            row.key in picks -> picks - row.key
            row.channels.isEmpty() -> {
                notice = "No channel on your sources shows ${SportsBoard.scoreLine(row.game)}, so it can't go in Multiview."
                picks
            }
            picks.size >= MULTIVIEW_MAX -> {
                notice = "Multiview shows up to $MULTIVIEW_MAX games. Take one off first."
                picks
            }
            else -> picks + row.key
        }
    }

    /** Opens the 2×2 Live Multiview with each picked game's best channel on one source. */
    fun openMultiview() {
        val rows = picks.mapNotNull { key -> shelves.rowByKey(key) }
        if (rows.isEmpty()) return
        scope.launch {
            val found = rows.mapNotNull { model.resolveFirst(it.channels) }
            if (found.isEmpty()) {
                notice = "Couldn't find the picked games' channels on your sources."
                return@launch
            }
            // The player plays one source: the one most picked games are on.
            val sourceId = found.groupingBy { it.first.id }.eachCount().maxBy { it.value }.key
            val channels = found.filter { it.first.id == sourceId }.map { it.second }.distinctBy { it.id }
            val left = rows.size - channels.size
            notice = if (left > 0) "$left picked game${if (left == 1) " is" else "s are"} on another source and left out of Multiview." else null
            navigator.push(Screen.Player(sourceId, channels, 0, onChannel = {}, multiview = channels.size >= 2))
        }
    }

    Box(Modifier.fillMaxSize().padding(top = 80.dp)) {
        when {
            !fantasy.paired && bridgeAddress == null -> SportsEmpty(
                "Every game today, with your fantasy players first",
                "The Sports tab reads its games from your Couchside bridge. Add the bridge's address in Settings, then pair this TV for your fantasy players.",
                action = "Open Settings" to onOpenSettings,
                modifier = Modifier.remembersFocus(focus, tabKey),
            )
            !fantasy.paired && openRead == false && sports.leagues.isEmpty() -> SportsEmpty(
                "Can't get scores from the bridge yet",
                "This TV isn't paired, and the bridge at $bridgeAddress didn't answer with scores. Check that it's running and up to date, or pair this TV in Settings.",
                action = "Open Settings" to onOpenSettings,
                modifier = Modifier.remembersFocus(focus, tabKey),
            )
            sports.leagues.isEmpty() -> SportsEmpty(
                "Waiting for the bridge's scores",
                "They come in a few seconds after the bridge connects. An older bridge doesn't send them: update it to see the Sports tab.",
            )
            else -> Column(
                Modifier.onPreviewKeyEvent { event ->
                    // Play opens the picked games from anywhere on the tab.
                    if (picks.size < 2 || (event.key != Key.MediaPlay && event.key != Key.MediaPlayPause)) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp) openMultiview()
                    true
                },
            ) {
                Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    notice?.let { Banner(it) }
                    if (picks.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${picks.size} of $MULTIVIEW_MAX picked for Multiview" + if (picks.size >= 2) " · press Play to open" else " · press OK twice on another game",
                                color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            )
                            PillButton(if (picks.size >= 2) "Open Multiview" else "Watch", { openMultiview() }, primary = true)
                            PillButton("Clear", { picks = emptyList() })
                        }
                    }
                }
                // The minute it is, for "Tonight" and the days' names: a time read anew with every score would
                // look like a change to each row of games, and all of them would compose again.
                val now by rememberMinuteClock()
                LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item("days") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LazyRow(Modifier.weight(1f).focusRestorer(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
                                items(SportsDay.all, key = { it.offset }) { choice ->
                                    PillButton(
                                        choice.label(now, zone),
                                        { dayOffset = choice.offset },
                                        if (choice.isToday) Modifier.remembersFocus(focus, tabKey) else Modifier,
                                        selected = choice == day,
                                    )
                                }
                            }
                            Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton("Leagues", { leaguesOpen = true })
                                PillButton("Standings", { standingsOpen = true })
                            }
                        }
                    }
                    val hints = buildList {
                        if (view.stale.isNotEmpty()) add("Scores may be behind for ${view.stale.joinToString(", ")}: the bridge can't reach ESPN right now.")
                        if (!fantasy.paired) add("Pair this TV in Settings to put your fantasy players' games first.")
                        if (!hasSources) add("Add your TV source in Settings to get each game's channel.")
                    }
                    items(hints, key = { it }) { Box(Modifier.padding(horizontal = 48.dp)) { Banner(it) } }

                    // A row that holds only the game in the hero would show it twice in a row.
                    val shownShelves = if (day.isToday) shelves.filterNot { it.isForYou && it.rows.singleOrNull()?.key == top?.key } else dayShelves
                    val name = day.label(now, zone).let { if (day.offset in -1..1) it.lowercase() else it }
                    when {
                        !day.isToday && otherDayFailed -> item("failed") { SportsEmpty("No games for $name yet", "The bridge couldn't get them from ESPN, or it needs an update.") }
                        shownShelves == null -> item("loading") { SportsEmpty("Getting games for $name…", "") }
                        shownShelves.isEmpty() && (top == null || !day.isToday) -> item("empty") { SportsEmpty("No games $name", "Nothing in your leagues that day. Pick more under Leagues.") }
                        else -> {
                            if (day.isToday && top != null) {
                                item("top") {
                                    TopGameCard(
                                        top,
                                        GameCard.of(top, now, zone, finding),
                                        picked = top.key in picks,
                                        onOpen = { open(top) },
                                        onPage = { picking = top },
                                        onMultiview = { togglePick(top) },
                                        modifier = Modifier.padding(horizontal = 48.dp),
                                    )
                                }
                            }
                            items(shownShelves, key = { "${day.offset}:${it.key}" }) { shelf ->
                                Shelf(
                                    shelf, now, zone, finding, picks,
                                    onOpen = ::open,
                                    onPage = { picking = it },
                                    onMultiview = if (day.isToday) ::togglePick else null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (leaguesOpen) LeaguesDialog(settings.sportsLeagues, fantasy::toggleSportsLeague) { leaguesOpen = false }

    if (standingsOpen && sports.leagues.isNotEmpty()) {
        SportsStandingsDialog(
            leagues = sports.leagues.map { it.league to it.label },
            initial = sports.leagues.firstOrNull { it.games.isNotEmpty() }?.league ?: sports.leagues.first().league,
            followed = settings.followedTeams,
            hidden = hidden,
            load = fantasy::sportsStandings,
            onFollow = fantasy::toggleFollowedTeam,
            onDismiss = { standingsOpen = false },
        )
    }

    picking?.let { opened ->
        // The game as it is now, so the page keeps up while it's open.
        val row = (if (day.isToday) shelves else dayShelves.orEmpty()).rowByKey(opened.key) ?: opened
        val page = remember(row.game, settings.showLines) { SportsGamePage.build(row.game, zone, settings.showLines) }
        SportsGameScreen(
            row,
            page,
            GameCard.of(row, Instant.now(), zone, finding),
            picked = row.key in picks,
            pickedCount = picks.size,
            followed = settings.followedTeams,
            hidden = hidden,
            onFollow = fantasy::toggleFollowedTeam,
            onHide = fantasy::toggleHiddenSportsTeam,
            loadDrives = fantasy::sportsDrives,
            onWatch = { match ->
                picking = null
                watch(row, match)
            },
            onMultiview = if (day.isToday && !row.game.isDone) ({ togglePick(row) }) else null,
            onOpenMultiview = {
                picking = null
                openMultiview()
            },
            onDismiss = { picking = null },
        )
    }
}

/** One row of the tab: its title, and its games' cards. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Shelf(
    shelf: SportsShelf,
    now: Instant,
    zone: ZoneId,
    finding: Boolean,
    picks: List<String>,
    onOpen: (SportsRow) -> Unit,
    onPage: (SportsRow) -> Unit,
    onMultiview: ((SportsRow) -> Unit)?,
) {
    Column {
        ShelfLabel(shelf.title, Modifier.padding(horizontal = 48.dp))
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(shelf.rows, key = { it.key }) { row ->
                SportsGameCard(
                    row,
                    GameCard.of(row, now, zone, finding, forYou = shelf.isForYou),
                    picked = row.key in picks,
                    onOpen = { onOpen(row) },
                    onPage = { onPage(row) },
                    onMultiview = onMultiview?.takeIf { !row.game.isDone }?.let { pick -> { pick(row) } },
                )
            }
        }
    }
}

/** The leagues the tab shows, as in Settings. The NFL always does. */
@Composable
private fun LeaguesDialog(saved: List<String>?, onToggle: (String) -> Unit, onDismiss: () -> Unit) {
    val picked = SportsLeagueChoices.picked(saved)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(420.dp).heightIn(max = 480.dp).background(Palette.panel, RoundedCornerShape(18.dp)).border(1.dp, Palette.line, RoundedCornerShape(18.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Leagues", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("The NFL always shows.", color = Palette.mute, fontSize = 13.sp)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(2.dp)) {
                items(SportsLeagueChoices.all, key = { it.id }) { choice ->
                    ListRow(title = choice.label, trailing = if (choice.id in picked) "✓" else "", onClick = { onToggle(choice.id) })
                }
            }
        }
    }
}

@Composable
private fun SportsEmpty(title: String, body: String, modifier: Modifier = Modifier, action: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = Palette.mute, fontSize = 15.sp, modifier = Modifier.widthIn(max = 560.dp))
        if (action != null) ActionButton(action.first, action.second, modifier = modifier, primary = true)
    }
}

@Composable
private fun Banner(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Palette.gold.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .border(1.dp, Palette.gold.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
