package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.sports.GamePageTeam
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsChannels
import com.buddyhug.couchside.core.sports.SportsDay
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsGamePage
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.core.sports.all
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

private val OPP = Color(0xFFFF8FA3)
private val SECTION = Color(0xFF9AA8BE)

/** How often a TV that isn't paired reads the scores, here and in the player. */
internal const val UNPAIRED_REFRESH_MS = 30_000L

/** How often the open tab looks through this TV's guide again for games' channels. */
private const val FIND_CHANNELS_MS = 30 * 60_000L

/** The same when a source didn't load. */
private const val FIND_CHANNELS_AGAIN_MS = 60_000L

/** The 2×2 Live Multiview's tiles. A source's own stream limit can lower it when it opens. */
private const val MULTIVIEW_MAX = 4

private fun com.buddyhug.couchside.core.sports.SportsView.rowByKey(key: String): SportsRow? =
    (listOfNotNull(spotlight) + live + upcoming + finals).firstOrNull { it.key == key }

/**
 * The Sports tab (step 4 of the Sports tab plan, design/ Sports tab mockup): every game today
 * in the leagues the bridge serves, ranked by what's at stake for the followed teams. The
 * games, their channels and the stakes all come from the core ([SportsBoard.view]); this
 * only lays them out and plays a game's channel.
 */
@Composable
fun SportsScreen(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    focus: FocusMemory,
    tabKey: String,
    onOpenSettings: () -> Unit,
) {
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
    /** This TV's sources are being looked through for games' channels. */
    var finding by remember { mutableStateOf(false) }
    val hasSources = model.sources.any { it.kind != SourceKind.APP }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<SportsRow?>(null) }
    var standingsOpen by remember { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf(SportsDay.Today) }
    /** The other day's games, as the bridge gave them. Null while they're read, or if it couldn't. */
    var otherDay by remember { mutableStateOf<SportsState?>(null) }
    var otherDayFailed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    /** Games picked for Multiview, by row key, in the order picked. At most [MULTIVIEW_MAX]. */
    var picks by remember { mutableStateOf(emptyList<String>()) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val bridgeAddress = fantasy.bridge?.toString()
    /** Whether the last `GET /sports` worked, for a TV with a bridge address that isn't paired. Null before the first. */
    var openRead by remember { mutableStateOf<Boolean?>(null) }

    // A paired TV gets its scores on the bridge's socket. One that isn't paired yet has no socket,
    // so it reads the scores every 30 seconds while the tab is open.
    LaunchedEffect(fantasy.paired, bridgeAddress) {
        if (fantasy.paired || bridgeAddress == null) return@LaunchedEffect
        while (true) {
            openRead = fantasy.refreshSportsWithoutPairing()
            delay(UNPAIRED_REFRESH_MS)
        }
    }

    val cards = remember(fantasyState.games, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey) {
        FantasyGuide.cards(fantasyState.games.values, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey)
    }
    val view = remember(sports, cards, nflMatches, selected, settings.followedTeams) {
        SportsBoard.view(sports, cards, nflMatches, selected, settings.followedTeams)
    }
    LaunchedEffect(day, settings.sportsLeagues, bridgeAddress) {
        otherDay = null
        otherDayFailed = false
        if (day == SportsDay.Today) return@LaunchedEffect
        val read = fantasy.sportsDay(day.date(Instant.now(), zone))
        otherDay = read
        otherDayFailed = read == null
    }
    val dayRows = remember(otherDay, hidden, cards, fantasyState.matches, own, selected, settings.followedTeams) {
        otherDay?.let {
            val filled = SportsChannels.fill(SportsFollows.mask(it, hidden), own)
            SportsBoard.view(filled, cards, SportsChannels.fillNfl(filled, fantasyState.matches, own), selected, settings.followedTeams).all()
        }
    }
    // Looks for the games' channels on this TV's own sources, again when the games, a network or the sources change.
    val games = remember(shown, otherDay) { (otherDay ?: shown).leagues.flatMap { it.games } }
    val toFind = remember(games) { SportsChannels.signature(games) }
    LaunchedEffect(toFind, model.sources, model.channelFilter) {
        if (toFind.isEmpty() || !hasSources) return@LaunchedEffect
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
    /** Every league's games, for Multiview picks made under another league's button and an open game page. Worked out only when one asks. */
    val everything = remember(sports, cards, nflMatches) { lazy(LazyThreadSafetyMode.NONE) { SportsBoard.view(sports, cards, nflMatches) } }

    /** Plays [row]'s channel, [first] when given, with its other channels on the same source a press of up or down away. */
    fun watch(row: SportsRow, first: ChannelMatch? = null) {
        val ordered = listOfNotNull(first) + row.channels.filter { it != first }
        if (ordered.isEmpty()) {
            notice = "No channel on your sources shows ${SportsBoard.scoreLine(row.game)} yet."
            return
        }
        scope.launch {
            val found = ordered.mapNotNull { model.resolveMatch(it) }
            val (source, _) = found.firstOrNull() ?: run {
                notice = "Couldn't find ${row.bestChannel?.channelName ?: "its channel"} on your sources."
                return@launch
            }
            val channels: List<LiveChannel> = found.filter { it.first.id == source.id }.map { it.second }.distinctBy { it.id }
            notice = null
            navigator.push(Screen.Player(source.id, channels, 0, onChannel = {}))
        }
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
        val rows = picks.mapNotNull { key -> everything.value.rowByKey(key) }
        if (rows.isEmpty()) return
        scope.launch {
            val found = rows.mapNotNull { row -> row.channels.firstNotNullOfOrNull { model.resolveMatch(it) } }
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

    Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp, bottom = 24.dp)) {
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
            else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp)) {
                    items(SportsDay.entries, key = { "day:${it.name}" }) { choice ->
                        FocusSurface(
                            onClick = { day = choice },
                            shape = RoundedCornerShape(999.dp),
                            color = if (choice == day) Palette.accent2.copy(alpha = 0.22f) else Palette.panel,
                        ) {
                            Text(
                                choice.label,
                                color = Palette.text, fontSize = 14.sp,
                                fontWeight = if (choice == day) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    items(view.pills, key = { it.league ?: "all" }) { pill ->
                        val isOn = pill.league == selected
                        FocusSurface(
                            onClick = { selected = pill.league },
                            shape = RoundedCornerShape(999.dp),
                            color = if (isOn) Palette.accent.copy(alpha = 0.22f) else Palette.panel,
                            modifier = if (pill.league == null) Modifier.remembersFocus(focus, tabKey) else Modifier,
                        ) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(pill.label, fontSize = 14.sp, fontWeight = if (isOn) FontWeight.Bold else FontWeight.Medium, color = Palette.text)
                                Text("${pill.live}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (pill.live > 0) Palette.accent else Palette.mute)
                            }
                        }
                    }
                    item("standings") {
                        FocusSurface(onClick = { standingsOpen = true }, shape = RoundedCornerShape(999.dp)) {
                            Text("Standings", color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
                if (view.stale.isNotEmpty()) {
                    Banner("Scores may be behind for ${view.stale.joinToString(", ")}: the bridge can't reach ESPN right now.")
                }
                if (!fantasy.paired) {
                    Banner("Pair this TV in Settings to put your fantasy players' games first.")
                }
                if (!hasSources) {
                    Banner("Add your TV source in Settings to get each game's channel.")
                }
                notice?.let { Banner(it) }
                if (picks.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${picks.size} game${if (picks.size == 1) "" else "s"} picked for Multiview",
                            color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        )
                        ActionButton(if (picks.size >= 2) "Open Multiview" else "Watch", { openMultiview() }, primary = true)
                        ActionButton("Clear", { picks = emptyList() })
                    }
                }
                if (day != SportsDay.Today) {
                    val rows = dayRows
                    when {
                        otherDayFailed -> SportsEmpty("No games for ${day.label.lowercase()} yet", "The bridge couldn't get them from ESPN, or it needs an update.")
                        rows == null -> SportsEmpty("Getting ${day.label.lowercase()}'s games…", "")
                        rows.isEmpty() -> SportsEmpty("No games ${day.label.lowercase()}", "Nothing in ${view.pills.firstOrNull { it.league == selected }?.takeIf { it.league != null }?.label ?: "these leagues"} that day.")
                        else -> Panel(day.label, Modifier.fillMaxWidth().weight(1f)) {
                            items(rows, key = { it.key }) { row -> GameRow(row, zone, finding, picked = false, onWatch = { watch(row) }, onPick = { picking = row }, onMultiview = {}) }
                        }
                    }
                } else if (view.isEmpty) {
                    SportsEmpty("No games today", "Nothing is on or coming up in ${view.pills.firstOrNull { it.league == selected }?.label ?: "these leagues"} today.")
                } else {
                    Row(Modifier.weight(1.15f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.weight(1.3f)) {
                            view.spotlight?.let { Spotlight(it, zone, finding, picked = it.key in picks, onWatch = { watch(it) }, onPick = { picking = it }, onMultiview = { togglePick(it) }) }
                        }
                        Panel("Live now", Modifier.weight(1f)) {
                            if (view.live.isEmpty()) {
                                item("none") { Text("Nothing else is on right now.", color = Palette.mute, fontSize = 13.sp) }
                            }
                            items(view.live, key = { it.key }) { row -> GameRow(row, zone, finding, picked = row.key in picks, onWatch = { watch(row) }, onPick = { picking = row }, onMultiview = { togglePick(row) }) }
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Panel("Coming up", Modifier.weight(1.3f)) {
                            items(view.upcoming, key = { it.key }) { row -> GameRow(row, zone, finding, picked = row.key in picks, onWatch = { watch(row) }, onPick = { picking = row }, onMultiview = { togglePick(row) }) }
                        }
                        Panel("Finals", Modifier.weight(1f)) {
                            items(view.finals, key = { it.key }) { row -> GameRow(row, zone, finding, picked = row.key in picks, onWatch = { watch(row) }, onPick = { picking = row }, onMultiview = { togglePick(row) }) }
                        }
                    }
                }
            }
        }
    }

    if (standingsOpen && sports.leagues.isNotEmpty()) {
        SportsStandingsDialog(
            leagues = sports.leagues.map { it.league to it.label },
            initial = selected?.takeIf { id -> sports.leagues.any { it.league == id } } ?: sports.leagues.first().league,
            followed = settings.followedTeams,
            hidden = hidden,
            load = fantasy::sportsStandings,
            onFollow = fantasy::toggleFollowedTeam,
            onDismiss = { standingsOpen = false },
        )
    }

    picking?.let { opened ->
        // The game as it is now, so the page keeps up while it's open.
        val row = everything.value.rowByKey(opened.key) ?: opened
        val page = remember(row.game, settings.showLines) { SportsGamePage.build(row.game, zone, settings.showLines) }
        GamePage(
            row,
            page,
            followed = settings.followedTeams,
            hidden = hidden,
            onFollow = fantasy::toggleFollowedTeam,
            onHide = fantasy::toggleHiddenSportsTeam,
            onPick = { match ->
                picking = null
                watch(row, match)
            },
            onDismiss = { picking = null },
        )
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
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.gold.copy(alpha = 0.12f))
            .border(1.dp, Palette.gold.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier, content: LazyListScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.panel.copy(alpha = 0.78f))
            .border(1.dp, Palette.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title.uppercase(), color = SECTION, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(2.dp), content = content)
    }
}

/** "2 YOURS", "1 OPP", "RED ZONE" tags. */
@Composable
private fun Tags(row: SportsRow) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (row.followed) Tag("★", Palette.gold)
        if (row.redZone) Tag("RED ZONE", Palette.hot)
        if (row.yours.isNotEmpty()) Tag("${row.yours.size} YOURS", Palette.accent)
        if (row.theirs.isNotEmpty()) Tag("${row.theirs.size} OPP", OPP)
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        color = Color(0xFF0A0D14),
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

private fun showsScore(game: SportsGame): Boolean = game.status != SportsStatus.Pre && !game.scoreHidden

@Composable
private fun Spotlight(row: SportsRow, zone: ZoneId, finding: Boolean, picked: Boolean, onWatch: () -> Unit, onPick: () -> Unit, onMultiview: () -> Unit) {
    val game = row.game
    Column(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.panel.copy(alpha = 0.78f))
            .border(1.dp, if (row.redZone) Palette.hot.copy(alpha = 0.6f) else Palette.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (row.followed) "SPOTLIGHT · A TEAM YOU FOLLOW" else if (row.hasStakes) "SPOTLIGHT · MOST AT STAKE FOR YOU" else if (game.isOn) "SPOTLIGHT · ON NOW" else "SPOTLIGHT · UP NEXT"),
                color = SECTION, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f),
            )
            Tags(row)
        }
        TeamLine(row.leagueLabel, game.away.displayName.ifBlank { game.away.abbr }, game.away.rank, game.away.score, showScore = showsScore(game), strong = true)
        TeamLine("", "@ " + game.home.displayName.ifBlank { game.home.abbr }, game.home.rank, game.home.score, showScore = showsScore(game), strong = false)
        Text(SportsBoard.statusLine(game, zone), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (row.yours.isNotEmpty()) PlayersLine("Yours: ", row.yours.map { FantasyGuide.shortName(it.player.name) }, Palette.accent)
        if (row.theirs.isNotEmpty()) PlayersLine("Opponent: ", row.theirs.map { FantasyGuide.shortName(it.player.name) }, OPP)
        Text(
            row.bestChannel?.let { best ->
                val more = row.channels.size - 1
                "On ${best.channelName}" + if (more > 0) " · $more other channel${if (more == 1) "" else "s"}" else ""
            } ?: (if (finding) "Finding its channel…" else "No channel on your sources yet") + (game.broadcasts.firstOrNull()?.let { " · ESPN lists ${it.name}" } ?: ""),
            color = Palette.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("▶ Watch", onWatch, primary = true, enabled = row.channels.isNotEmpty())
            ActionButton("Game page", onPick)
            ActionButton(if (picked) "✓ In Multiview" else "Add to Multiview", onMultiview, enabled = row.channels.isNotEmpty())
        }
    }
}

@Composable
private fun TeamLine(league: String, name: String, rank: Int?, score: Int, showScore: Boolean, strong: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(league, color = Palette.mute, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp), maxLines = 1)
        if (rank != null) Text("#$rank", color = Palette.mute, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(name, color = if (strong) Palette.text else Palette.mute, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (showScore) Text("$score", color = if (strong) Palette.text else Palette.mute, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun PlayersLine(prefix: String, names: List<String>, color: Color) {
    Text(
        prefix + names.joinToString(" · "),
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** One game: OK plays it, holding OK opens its page (scores, leaders, channels, follow, hide scores), pressing OK twice adds it to Multiview or takes it off. */
@Composable
private fun GameRow(row: SportsRow, zone: ZoneId, finding: Boolean, picked: Boolean, onWatch: () -> Unit, onPick: () -> Unit, onMultiview: () -> Unit) {
    val game = row.game
    FocusSurface(
        onClick = onWatch,
        onLongClick = onPick,
        onDoubleClick = onMultiview,
        color = if (picked) Palette.accent2.copy(alpha = 0.16f) else Palette.panel,
        modifier = Modifier.fillMaxWidth(),
    ) { focused ->
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(row.leagueLabel.take(6), color = Palette.mute, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp), maxLines = 1)
            Column(Modifier.weight(1f)) {
                Text(SportsBoard.scoreLine(game), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val where = row.bestChannel?.channelName ?: when {
                    game.isDone -> null
                    finding -> "finding its channel…"
                    else -> "no channel found"
                }
                Text(
                    listOfNotNull(SportsBoard.statusLine(game, zone).ifBlank { null }, where).joinToString(" · "),
                    color = Palette.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (picked) Tag("MULTIVIEW", Palette.accent2)
            Tags(row)
            if (focused && row.channels.isNotEmpty()) {
                Text(if (picked) "OK twice: take off" else "OK twice: Multiview", color = Palette.mute, fontSize = 10.sp)
            }
        }
    }
}

/** A game's page: what's known about it on the left; its channels, following either team and hiding their scores on the right. */
@Composable
private fun GamePage(
    row: SportsRow,
    page: SportsGamePage,
    followed: Set<String>,
    hidden: Set<String>,
    onFollow: (String) -> Unit,
    onHide: (String) -> Unit,
    onPick: (ChannelMatch) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(
            Modifier
                .width(860.dp)
                .heightIn(max = 480.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0E121A))
                .border(1.dp, Palette.line, RoundedCornerShape(18.dp))
                .padding(22.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            GameFacts(row, page, Modifier.weight(1.35f))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (row.channels.isEmpty()) "No channel on your sources shows this game." else "Pick a channel",
                    color = Palette.mute, fontSize = 13.sp,
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(2.dp)) {
                    items(row.channels, key = { "${it.sourceId}:${it.channelId}" }) { match ->
                        ListRow(
                            title = match.channelName,
                            subtitle = listOfNotNull(
                                FantasyGuide.channelNumber(match.channelNumber)?.let { "Ch $it" },
                                if (match.confidence < 0.5) "from the network ESPN lists" else "in the guide",
                            ).joinToString(" · "),
                            onClick = { onPick(match) },
                        )
                    }
                    for (team in listOf(row.game.away, row.game.home)) {
                        val key = SportsFollows.key(row.game.league, team.abbr)
                        val name = team.name.ifBlank { team.abbr }
                        item("follow:$key") {
                            val on = key in followed
                            ListRow(
                                title = if (on) "★ Following $name" else "☆ Follow $name",
                                subtitle = if (on) "OK to stop" else "First on this tab, and a toast when their games start",
                                trailing = null,
                                onClick = { onFollow(key) },
                            )
                        }
                        item("hide:$key") {
                            val on = key in hidden
                            ListRow(
                                title = if (on) "Show $name scores" else "Hide $name scores",
                                subtitle = if (on) "Hidden until you turn it back on" else "For games you haven't watched yet",
                                trailing = null,
                                onClick = { onHide(key) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GameFacts(row: SportsRow, page: SportsGamePage, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            listOfNotNull(row.leagueLabel, page.status.ifBlank { null }).joinToString(" · "),
            color = if (row.game.isOn) Palette.accent else Palette.mute, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (page.periods.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                for (heading in page.periods) PeriodCell(heading, Palette.mute)
                Spacer(Modifier.width(48.dp))
            }
        }
        GameFactsTeam(page.away)
        GameFactsTeam(page.home)
        if (page.leaders.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(page.leadersTitle.uppercase(), color = SECTION, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
            for (leader in page.leaders) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(leader.abbr, color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(40.dp))
                    Text(leader.label, color = Palette.mute, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(52.dp))
                    Text(leader.name, color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(leader.stat, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        page.networks?.let { Fact("TV", it) }
        page.line?.let { Fact("Line", it) }
        page.place?.let { Fact("Where", it) }
    }
}

@Composable
private fun GameFactsTeam(team: GamePageTeam) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(team.name, color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            team.record?.let { Text(it, color = Palette.mute, fontSize = 12.sp) }
        }
        for (points in team.periods) PeriodCell(points, Palette.mute)
        team.score?.let {
            Text("$it", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
        }
    }
}

@Composable
private fun PeriodCell(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.width(26.dp))
}

@Composable
private fun Fact(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = Palette.mute, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        Text(value, color = Palette.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
