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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyText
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
private const val ADD_XTREAM = "add:xtream"
private const val ADD_M3U = "add:m3u"
private const val SEARCH = "search"

private fun folderKey(source: SourceConfig, folderId: String) = "folder:${source.id}:$folderId"

private fun favoritesKey(source: SourceConfig) = "favorites:${source.id}"

private fun editKey(source: SourceConfig) = "edit:${source.id}"

private fun retryKey(source: SourceConfig) = "retry:${source.id}"

private fun sourceKey(source: SourceConfig) = "source:${source.id}"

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

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Wordmark()
            Spacer(Modifier.weight(1f))
            // Chillio-style floating frosted-glass navigation capsule.
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x18FFFFFF))
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .focusRestorer(
                        when (tab) {
                            LIVE_TV -> liveTab
                            MOVIES -> moviesTab
                            SHOWS -> showsTab
                            SOURCES -> sourcesTab
                            else -> fantasyTab
                        },
                    ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
            }
            Spacer(Modifier.weight(1f))
            if (liveMatchup != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xD90B0E14))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF3CF0A0)))
                    Text(
                        "${FantasyText.points(liveMatchup.me.points)} – ${FantasyText.points(liveMatchup.opp.points)}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "${liveMatchup.winChance}%",
                        color = Color(0xFF3CF0A0),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        when (tab) {
            LIVE_TV -> LiveTvList(
                model,
                navigator,
                focus,
                onSearch = { openSearch(navigator, model) },
                onOpen = { source, content -> navigator.push(Screen.Channels(source.id, content)) },
                onEdit = { navigator.push(Screen.SourceEditor(it.id)) },
            )
            MOVIES -> MoviesTab(model, navigator)
            SHOWS -> ShowsTab(model, navigator)
            FANTASY -> FantasyList(fantasy, focus, TAB_FANTASY, navigator)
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

/** A tab: selected when the remote lands on it, as on other TV apps. */
@Composable
private fun TabChip(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(
        onClick = onSelect,
        onFocused = onSelect,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (selected) Palette.panelFocused else Palette.background,
    ) {
        Text(
            label,
            color = if (selected) Palette.text else Palette.mute,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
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
    navigator: Navigator,
    focus: FocusMemory,
    onSearch: () -> Unit,
    onOpen: (SourceConfig, ChannelListContent) -> Unit,
    onEdit: (SourceConfig) -> Unit,
) {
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
    val keys by remember {
        derivedStateOf {
            buildSet {
                add(TAB_LIVE)
                add(TAB_SOURCES)
                add(TAB_FANTASY)
                add(SEARCH)
                recent.rows.forEach { add(it.key) }
                for (source in model.sources) {
                    if (model.edits(source).favorites.isNotEmpty()) add(favoritesKey(source))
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
        modifier = Modifier.widthIn(max = 760.dp).focusRestorer(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        editProblem?.let { item(key = "edit-problem") { ProblemText(it) } }
        item(key = SEARCH) {
            ListRow(
                "Search",
                onClick = onSearch,
                subtitle = "Find a channel by name or number, in every source",
                modifier = Modifier.remembersFocus(focus, SEARCH),
            )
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
        derivedStateOf { setOf(TAB_LIVE, TAB_SOURCES, TAB_FANTASY, ADD_XTREAM, ADD_M3U) + model.sources.map(::sourceKey) }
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
