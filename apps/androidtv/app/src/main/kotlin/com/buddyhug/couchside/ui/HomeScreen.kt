package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val LIVE_TV = 0
private const val MOVIES = 1
private const val SHOWS = 2
private const val SOURCES = 3
private const val FANTASY = 4
private const val TAB_LIVE = "tab:live"
private const val TAB_MOVIES = "tab:movies"
private const val TAB_SHOWS = "tab:shows"
private const val TAB_SOURCES = "tab:sources"
private const val TAB_FANTASY = "tab:fantasy"
private const val TAB_SEARCH = "tab:search"
private const val ADD_XTREAM = "add:xtream"
private const val ADD_M3U = "add:m3u"
private const val SEARCH = "search"

private fun folderKey(source: SourceConfig, folderId: String) = "folder:${source.id}:$folderId"

private fun favoritesKey(source: SourceConfig) = "favorites:${source.id}"

private fun editKey(source: SourceConfig) = "edit:${source.id}"

private fun retryKey(source: SourceConfig) = "retry:${source.id}"

private fun sourceKey(source: SourceConfig) = "source:${source.id}"

private fun guideKey(source: SourceConfig) = "guide:${source.id}"

private fun quickTuneKey(gameId: String) = "nfl:$gameId"

/** What a source's TV guide row opens: its favorites when it has some, or else its first folder shown. */
private fun guideContent(favorites: Boolean, folders: List<EditedFolder>): Pair<ChannelListContent, String>? = when {
    favorites -> ChannelListContent.Favorites to "Favorites"
    else -> folders.firstOrNull()?.let { ChannelListContent.Folder(SourceFolder(it.id, it.sourceName)) to it.name }
}

/** Live TV, Sources and Fantasy, as tabs along the top. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(model: AppModel, fantasy: FantasyModel, navigator: Navigator) {
    var tab by rememberSaveable { mutableIntStateOf(LIVE_TV) }
    val focus = rememberFocusMemory(TAB_LIVE)
    val liveTab = remember { FocusRequester() }
    val moviesTab = remember { FocusRequester() }
    val showsTab = remember { FocusRequester() }
    val sourcesTab = remember { FocusRequester() }
    val fantasyTab = remember { FocusRequester() }
    val fantasyState by fantasy.store.state.collectAsState()
    val liveMatchup = if (fantasy.paired) fantasyState.matchup else null

    val isFullBleed = tab == MOVIES || tab == SHOWS || tab == FANTASY

    Box(
        Modifier
            .fillMaxSize()
            .background(
                if (isFullBleed) Brush.verticalGradient(listOf(Color(0xFF04060A), Color(0xFF04060A)))
                else Brush.verticalGradient(
                    listOf(Palette.panel.copy(alpha = 0.68f), Color(0xFF060910), Color(0xFF04060A)),
                ),
            ),
    ) {
        // Content layer: Movies, Shows, and Fantasy Hub bleed edge-to-edge behind the floating top bar.
        if (isFullBleed) {
            when (tab) {
                MOVIES -> MoviesTab(model, navigator)
                SHOWS -> ShowsTab(model, navigator)
                else -> FantasyHubScreen(model, fantasy, focus, TAB_FANTASY, navigator)
            }
        } else {
            Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp)) {
                when (tab) {
                    LIVE_TV -> LiveTvList(
                        model,
                        fantasyState,
                        navigator,
                        focus,
                        onSearch = { openSearch(navigator, model) },
                        onOpen = { source, content -> navigator.push(Screen.Channels(source.id, content)) },
                        onGuide = { source, content -> navigator.push(Screen.Guide(source.id, content)) },
                        onEdit = { navigator.push(Screen.SourceEditor(it.id)) },
                    )
                    else -> SourcesList(
                        model,
                        focus,
                        onOpen = { navigator.push(Screen.SourceDetail(it.id)) },
                        onAddXtream = { navigator.push(Screen.AddXtream()) },
                        onAddM3U = { navigator.push(Screen.AddM3U()) },
                    )
                }
            }
        }

        // Subtle top gradient scrim on full-bleed tabs so the floating bar reads clearly over bright art.
        if (isFullBleed) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(Brush.verticalGradient(listOf(Color(0x9904060A), Color.Transparent))),
            )
        }

        // Floating Chillio-style top bar: COUCHSIDE wordmark, frosted glass tab capsule, Fantasy pill.
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 48.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                TopBrandMark()
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x661A202C))
                    .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .focusRestorer(
                        when (tab) {
                            LIVE_TV -> liveTab
                            MOVIES -> moviesTab
                            SHOWS -> showsTab
                            SOURCES -> sourcesTab
                            else -> fantasyTab
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TabChip(
                    "Live TV",
                    selected = tab == LIVE_TV,
                    onSelect = { tab = LIVE_TV },
                    Modifier.focusRequester(liveTab).remembersFocus(focus, TAB_LIVE),
                )
                TabChip(
                    "Movies",
                    selected = tab == MOVIES,
                    onSelect = { tab = MOVIES },
                    Modifier.focusRequester(moviesTab).remembersFocus(focus, TAB_MOVIES),
                )
                TabChip(
                    "Shows",
                    selected = tab == SHOWS,
                    onSelect = { tab = SHOWS },
                    Modifier.focusRequester(showsTab).remembersFocus(focus, TAB_SHOWS),
                )
                TabChip(
                    "Sources",
                    selected = tab == SOURCES,
                    onSelect = { tab = SOURCES },
                    Modifier.focusRequester(sourcesTab).remembersFocus(focus, TAB_SOURCES),
                )
                TabChip(
                    "Fantasy",
                    selected = tab == FANTASY,
                    onSelect = { tab = FANTASY },
                    Modifier.focusRequester(fantasyTab).remembersFocus(focus, TAB_FANTASY),
                )
                NavSearchButton(
                    onClick = { openSearch(navigator, model) },
                    modifier = Modifier.remembersFocus(focus, TAB_SEARCH),
                )
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (liveMatchup != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x5A222B3A))
                            .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF3CF0A0)))
                        Text(
                            "${FantasyText.points(liveMatchup.me.points)} – ${FantasyText.points(liveMatchup.opp.points)} · ${liveMatchup.winChance}%",
                            color = Color(0xF2FFFFFF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** Uppercase COUCHSIDE brand mark with a soft glowing live dot. */
@Composable
private fun TopBrandMark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(0x403CF0A0)),
            )
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3CF0A0)),
            )
        }
        Spacer(Modifier.width(9.dp))
        Text(
            "COUCHSIDE",
            color = Color.White,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 2.4.sp,
        )
    }
}

/** A tab inside the frosted glass navbar: crisp white pill when active, clear glass when inactive. */
@Composable
private fun TabChip(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    val container = when {
        selected -> Color.White
        focused -> Color(0x30FFFFFF)
        else -> Color.Transparent
    }
    val content = if (selected) Color(0xFF0A0D14) else Color(0xEBFFFFFF)
    val border = when {
        focused && selected -> Border(BorderStroke(2.dp, Color(0x993CF0A0)), shape = shape)
        focused -> Border(BorderStroke(1.5.dp, Color(0xCCFFFFFF)), shape = shape)
        else -> Border.None
    }
    Surface(
        onClick = onSelect,
        modifier = modifier.onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onSelect()
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = container,
            focusedContentColor = content,
            pressedContainerColor = container,
            pressedContentColor = content,
        ),
        scale = ClickableSurfaceDefaults.scale(
            scale = 1f,
            focusedScale = 1.03f,
            pressedScale = 0.99f,
        ),
        border = ClickableSurfaceDefaults.border(
            border = border,
            focusedBorder = border,
        ),
    ) {
        Text(
            label,
            color = content,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
        )
    }
}

/** Compact magnifying glass icon button at the right end of the nav capsule. */
@Composable
private fun NavSearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    val container = if (focused) Color.White else Color.Transparent
    val iconColor = if (focused) Color(0xFF0A0D14) else Color(0xEBFFFFFF)
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = iconColor,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0A0D14),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0A0D14),
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.08f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(2.dp, Color(0x993CF0A0)), shape = shape),
        ),
    ) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(15.dp)) {
                val stroke = 1.8.dp.toPx()
                val radius = size.minDimension * 0.34f
                val center = Offset(size.width * 0.42f, size.height * 0.42f)
                drawCircle(color = iconColor, radius = radius, center = center, style = Stroke(width = stroke))
                val handleStart = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f)
                val handleEnd = Offset(size.width * 0.90f, size.height * 0.90f)
                drawLine(color = iconColor, start = handleStart, end = handleEnd, strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

/**
 * Search, the channels played lately, then each source's favorites and
 * folders, which are Xtream categories or M3U groups, as the person has
 * edited them, and the way into the editor. Selecting a folder opens its
 * channels. Holding OK on one offers to hide it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun LiveTvList(
    model: AppModel,
    fantasyState: FantasyState,
    navigator: Navigator,
    focus: FocusMemory,
    onSearch: () -> Unit,
    onOpen: (SourceConfig, ChannelListContent) -> Unit,
    onGuide: (SourceConfig, ChannelListContent) -> Unit,
    onEdit: (SourceConfig) -> Unit,
) {
    val uiScope = rememberCoroutineScope()
    // Shown at once when they loaded a moment ago, such as on the way back from a channel list.
    val folders = remember {
        mutableStateMapOf<String, List<SourceFolder>>().apply {
            for (source in model.sources) model.cachedFolders(source)?.let { put(source.id, it) }
        }
    }
    val problems = remember { mutableStateMapOf<String, String>() }
    var attempt by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<Pair<SourceConfig, EditedFolder>?>(null) }
    var editProblem by remember { mutableStateOf<String?>(null) }
    val recent = rememberRecent(model)
    var recentMenuFor by remember { mutableStateOf<RecentShown?>(null) }
    val clock = rememberMinuteClock()

    // Back from a channel played from Recent: focus goes to the channel watched last, which is first now.
    var backFromRecent by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!backFromRecent) return@LaunchedEffect
        backFromRecent = false
        recent.rows.firstOrNull()?.let { focus.moveTo(it.key) }
    }

    LaunchedEffect(model.sources, attempt) {
        for (source in model.sources) {
            if (folders.containsKey(source.id) || problems.containsKey(source.id)) continue
            // Each source on its own, so a slow one doesn't hold up the rest.
            launch {
                try {
                    folders[source.id] = model.folders(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problems[source.id] = problemText(e)
                }
            }
        }
    }

    // Each source's folders with its edits: shown ones in their order, with their names.
    val shown by remember {
        derivedStateOf {
            model.sources.associate { source ->
                source.id to folders[source.id]?.let { EditedChannelList(ChannelList(it), model.edits(source)).shownFolders }
            }
        }
    }
    // Quick-Tune: games a source carries, red zone first, then live ones, then by what they mean
    // to every followed team, as the Fantasy Guide ranks them.
    val quickTune = remember(
        fantasyState.games,
        fantasyState.matches,
        fantasyState.matchup,
        fantasyState.teams,
        fantasyState.activeTeamKey,
    ) {
        FantasyGuide.cards(
            fantasyState.games.values,
            fantasyState.matchup,
            fantasyState.matches,
            fantasyState.teams,
            fantasyState.activeTeamKey,
        )
            .filter { it.matches.isNotEmpty() && it.game.status != GameStatus.Final }
            .sortedWith(compareByDescending<FantasyGuideCard> { it.game.redZone }.thenByDescending { it.game.isOn })
            .take(8)
    }
    val keys by remember(quickTune) {
        derivedStateOf {
            buildSet {
                add(TAB_LIVE)
                quickTune.forEach { add(quickTuneKey(it.game.id)) }
                add(TAB_MOVIES)
                add(TAB_SHOWS)
                add(TAB_SOURCES)
                add(TAB_FANTASY)
                add(TAB_SEARCH)
                add(SEARCH)
                recent.rows.forEach { add(it.key) }
                for (source in model.sources) {
                    if (model.edits(source).favorites.isNotEmpty()) add(favoritesKey(source))
                    if (problems[source.id] == null && !folders[source.id].isNullOrEmpty() && source.kind != SourceKind.APP &&
                        guideContent(model.edits(source).favorites.isNotEmpty(), shown[source.id].orEmpty()) != null
                    ) {
                        add(guideKey(source))
                    }
                    shown[source.id]?.forEach { add(folderKey(source, it.id)) }
                    if (!folders[source.id].isNullOrEmpty()) add(editKey(source))
                    if (problems.containsKey(source.id)) add(retryKey(source))
                }
            }
        }
    }
    val settled by remember {
        derivedStateOf { recent.settled && model.sources.all { folders.containsKey(it.id) || problems.containsKey(it.id) } }
    }
    FocusFallback(focus, keys, TAB_LIVE, settled)

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.fillMaxWidth().focusRestorer(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        editProblem?.let { item(key = "edit-problem") { ProblemText(it) } }
        item(key = SEARCH) {
            Box(Modifier.widthIn(max = 760.dp)) {
                ListRow(
                    "Search",
                    onClick = onSearch,
                    subtitle = "Find Live TV channels, movies, shows, or fantasy players",
                    modifier = Modifier.remembersFocus(focus, SEARCH),
                )
            }
        }
        if (quickTune.isNotEmpty()) {
            item(key = "header:nfl-live") { SectionHeader("🏈 Live NFL & Fantasy Quick-Tune") }
            item(key = "nfl-live-strip") {
                LazyRow(
                    modifier = Modifier.focusRestorer(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(quickTune, key = { quickTuneKey(it.game.id) }) { card ->
                        val game = card.game
                        val match = card.bestMatch
                        val counts = GuideStakes.counts(GameStakes(game, card.yours.size, card.theirs.size))
                        Surface(
                            onClick = {
                                if (match != null) {
                                    uiScope.launch {
                                        // The bridge's best channel first, then its others, on this TV's sources.
                                        val found = card.matches.firstNotNullOfOrNull { model.resolveMatch(it) }
                                        if (found == null) {
                                            editProblem = "Couldn't find ${game.away.abbr} @ ${game.home.abbr} on this TV's sources."
                                            return@launch
                                        }
                                        editProblem = null
                                        val (src, ch) = found
                                        navigator.push(Screen.Player(src.id, listOf(ch), 0, onChannel = {}))
                                    }
                                }
                            },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = Palette.panel.copy(alpha = 0.88f),
                                focusedContainerColor = Palette.panelFocused,
                                contentColor = Palette.text,
                                focusedContentColor = Color.White,
                            ),
                            border = ClickableSurfaceDefaults.border(
                                border = Border(
                                    BorderStroke(
                                        1.dp,
                                        if (game.redZone) Palette.hot.copy(alpha = 0.75f) else Color(0x28FFFFFF),
                                    ),
                                ),
                                focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
                            ),
                            modifier = Modifier.width(236.dp).remembersFocus(focus, quickTuneKey(game.id)),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    when {
                                        game.redZone -> "🔴 RED ZONE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                                        game.status == GameStatus.Live -> "● LIVE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                                        game.status == GameStatus.Half -> "HALFTIME"
                                        game.status == GameStatus.Final -> "FINAL"
                                        else -> "UPCOMING"
                                    },
                                    color = if (game.redZone) Palette.hot else if (game.isOn) Palette.accent else Palette.mute,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                )
                                Text(
                                    "${game.away.abbr} ${game.awayScore}  @  ${game.home.abbr} ${game.homeScore}",
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                Text(
                                    listOfNotNull(counts, match?.channelName?.takeIf { it.isNotBlank() })
                                        .joinToString(" · ")
                                        .ifEmpty { "▶ Watch live" },
                                    color = Palette.accent2,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        val recentRows = recent.rows
        if (recentRows.isNotEmpty()) {
            item(key = "header:recent") { SectionHeader("Recent") }
            item(key = "recent") {
                RecentCards(
                    recentRows,
                    model,
                    focus,
                    clock,
                    onPlay = { row ->
                        // Up and down in the player move through the source's other channels in Recent.
                        val rows = recentRows.filter { it.source.id == row.source.id }
                        backFromRecent = true
                        navigator.push(
                            Screen.Player(row.source.id, rows.map { it.channel }, maxOf(0, rows.indexOf(row)), onChannel = {}),
                        )
                    },
                    onMenu = { recentMenuFor = it },
                )
            }
        }
        for (source in model.sources) {
            item(key = "header:${source.id}") { SectionHeader(source.label) }
            val problem = problems[source.id]
            val list = folders[source.id]
            val shownFolders = shown[source.id].orEmpty()
            if (list != null && problem == null && model.edits(source).favorites.isNotEmpty()) {
                item(key = favoritesKey(source)) {
                    ListRow(
                        "★  Favorites",
                        onClick = { onOpen(source, ChannelListContent.Favorites) },
                        modifier = Modifier.remembersFocus(focus, favoritesKey(source)),
                    )
                }
            }
            val guide = guideContent(model.edits(source).favorites.isNotEmpty(), shownFolders)
            if (list != null && list.isNotEmpty() && problem == null && source.kind != SourceKind.APP && guide != null) {
                item(key = guideKey(source)) {
                    ListRow(
                        "▦  TV guide",
                        onClick = { onGuide(source, guide.first) },
                        subtitle = "What's on now and next · ${guide.second}",
                        modifier = Modifier.remembersFocus(focus, guideKey(source)),
                    )
                }
            }
            when {
                problem != null -> {
                    item(key = "problem:${source.id}") { Message(problem) }
                    item(key = retryKey(source)) {
                        ActionButton(
                            "Try again",
                            onClick = {
                                problems.remove(source.id)
                                attempt += 1
                                focus.moveTo(TAB_LIVE)
                            },
                            modifier = Modifier.remembersFocus(focus, retryKey(source)),
                        )
                    }
                }
                list == null -> item(key = "loading:${source.id}") { Loading("Loading channels…") }
                list.isEmpty() -> item(key = "empty:${source.id}") { Message("This source has no live TV channels.") }
                else -> {
                    if (shownFolders.isEmpty()) {
                        item(key = "all-hidden:${source.id}") {
                            Message("Every folder is hidden. Edit folders and channels to show some.")
                        }
                    }
                    items(shownFolders, key = { folderKey(source, it.id) }) { folder ->
                        ListRow(
                            folder.name,
                            onClick = { onOpen(source, ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName))) },
                            onLongClick = { menuFor = source to folder },
                            modifier = Modifier.remembersFocus(focus, folderKey(source, folder.id)),
                        )
                    }
                    item(key = editKey(source)) {
                        ListRow(
                            "Edit folders and channels",
                            onClick = { onEdit(source) },
                            titleColor = Palette.mute,
                            modifier = Modifier.remembersFocus(focus, editKey(source)),
                        )
                    }
                }
            }
        }
    }

    recentMenuFor?.let { row ->
        ActionMenu(
            row.channel.name,
            recentMenu(
                row,
                model,
                navigator,
                onProblem = { editProblem = it },
                onForget = {
                    // Its card goes away: focus goes to the next one.
                    val rows = recent.rows
                    val position = rows.indexOfFirst { it.key == row.key }
                    val next = rows.getOrNull(position + 1) ?: rows.getOrNull(position - 1)
                    focus.moveTo(next?.key ?: SEARCH)
                },
            ),
            onDismiss = { recentMenuFor = null },
        )
    }

    menuFor?.let { (source, folder) ->
        ActionMenu(
            folder.name,
            listOf(
                MenuAction("Open in TV guide") {
                    onGuide(source, ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName)))
                },
                MenuAction("Hide this folder") {
                    // Its row goes away: focus goes to the next one.
                    val rows = shown[source.id].orEmpty()
                    val position = rows.indexOfFirst { it.id == folder.id }
                    val next = rows.getOrNull(position + 1) ?: rows.getOrNull(position - 1)
                    focus.moveTo(next?.let { folderKey(source, it.id) } ?: editKey(source))
                    editProblem = applyEdit(model, source) { it.withFolderHidden(folder.id, true) }
                },
            ),
            onDismiss = { menuFor = null },
        )
    }
}

/** The saved sources, with a way to add another or remove one. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SourcesList(
    model: AppModel,
    focus: FocusMemory,
    onOpen: (SourceConfig) -> Unit,
    onAddXtream: () -> Unit,
    onAddM3U: () -> Unit,
) {
    val keys by remember {
        derivedStateOf {
            setOf(TAB_LIVE, TAB_MOVIES, TAB_SHOWS, TAB_SOURCES, TAB_FANTASY, TAB_SEARCH, ADD_XTREAM, ADD_M3U) +
                model.sources.map(::sourceKey)
        }
    }
    FocusFallback(focus, keys, TAB_SOURCES)

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.widthIn(max = 760.dp).focusRestorer(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header:sources") { SectionHeader("Your sources") }
        items(model.sources, key = ::sourceKey) { source ->
            ListRow(
                source.label,
                onClick = { onOpen(source) },
                subtitle = summary(source),
                modifier = Modifier.remembersFocus(focus, sourceKey(source)),
            )
        }
        item(key = "header:add") { SectionHeader("Add a source") }
        item(key = ADD_XTREAM) {
            ListRow("Add an Xtream login", onAddXtream, Modifier.remembersFocus(focus, ADD_XTREAM), trailing = "+")
        }
        item(key = ADD_M3U) {
            ListRow("Add an M3U playlist", onAddM3U, Modifier.remembersFocus(focus, ADD_M3U), trailing = "+")
        }
    }
}

/** What kind of source it is, how many streams it allows, and who its server is asked as when that isn't Couchside. */
internal fun summary(source: SourceConfig): String {
    val parts = mutableListOf(
        when (source.kind) {
            SourceKind.XTREAM -> "IPTV (Xtream)"
            SourceKind.M3U -> if (source.m3u?.guide == null) "M3U playlist, no guide" else "M3U playlist with a guide"
            SourceKind.APP -> "Streaming app"
        },
    )
    source.maxStreams?.let { parts += if (it == 1) "1 stream at a time" else "$it streams at a time" }
    source.player?.let { parts += "asks as ${it.label}" }
    return parts.joinToString(" · ")
}
