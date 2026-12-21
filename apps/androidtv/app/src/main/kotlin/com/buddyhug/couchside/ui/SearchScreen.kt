package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.ChannelSearchResult
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.FolderSearchResult
import com.buddyhug.couchside.core.channels.SearchMatch
import com.buddyhug.couchside.core.channels.SearchQuery
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.channels.search
import com.buddyhug.couchside.core.channels.searchFolders
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.xtream.CastParser
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import com.buddyhug.couchside.data.ActorSummary
import com.buddyhug.couchside.data.MediaInsights
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The search field's row. */
internal const val SEARCH_FIELD = "field"

/** Focus goes to the best match once the results show. */
private const val FIRST_RESULT = "first"

private const val RETRY = "retry"

/** The most rows shown at once, which keeps a long list quick. Typing more of a name finds the others. */
private const val LIMIT = 200

private fun channelKey(sourceId: String, channelId: String) = "channel:$sourceId:$channelId"

private fun folderKey(sourceId: String, folderId: String) = "folder:$sourceId:$folderId"

/** Opens the unified Search screen, and starts loading every channel there is to search. */
internal fun openSearch(navigator: Navigator, model: AppModel) {
    model.prefetchWholeLists()
    navigator.push(Screen.Search())
}

private enum class SearchScope(val label: String) {
    ALL("All"),
    LIVE("Live TV"),
    MOVIES("Movies"),
    SHOWS("Shows"),
    ACTORS("Actors"),
    FANTASY("Fantasy"),
}

/** Typing what to search for. */
private fun searchEntry(screen: Screen.Search) = TextEntry(
    "Search Live TV, Movies, Shows, Actors & Fantasy",
    screen.query.value,
    hint = "Channel, movie, show, actor, or fantasy player (e.g. espn, batman, tom hanks)",
) {
    screen.query.value = it.trim()
    screen.focusKey.value = FIRST_RESULT
}

/** A row of results: a channel to play, or a folder to open. */
internal sealed interface Found {
    val key: String
    val source: SourceConfig

    class Channel(override val source: SourceConfig, val channel: LiveChannel, val result: ChannelSearchResult) : Found {
        override val key = channelKey(source.id, channel.id)
    }

    class Folder(override val source: SourceConfig, val result: FolderSearchResult) : Found {
        override val key = folderKey(source.id, result.folder.id)
    }
}

/**
 * What a search found: the rows to show, and how many there were in all.
 * [searched] holds the sources whose channels it looked through.
 */
internal class SearchResults(val query: String, val rows: List<Found>, val total: Int, val searched: Set<String>)

/**
 * Finds channels by name or number, and folders by name, in every source,
 * as Live TV shows them. Selecting a channel plays it, and up and down then
 * move through the channels found in its source; selecting a folder opens
 * it. Holding OK on a channel offers to favorite it or go to its folder.
 */
@Composable
fun SearchScreen(screen: Screen.Search, model: AppModel, fantasy: FantasyModel, navigator: Navigator) {
    val query by screen.query
    val sources = model.sources
    val fantasyState by fantasy.store.state.collectAsState()
    val uiScope = rememberCoroutineScope()
    var scopeFilter by remember { mutableStateOf(SearchScope.ALL) }
    var vodVersion by remember { mutableIntStateOf(0) }
    // Shown at once when they loaded a moment ago, such as on the way back from a channel.
    val lists = remember {
        mutableStateMapOf<String, LoadedChannels>().apply {
            for (source in sources) model.cachedWholeList(source)?.let { put(source.id, it) }
        }
    }
    val folders = remember {
        mutableStateMapOf<String, List<SourceFolder>>().apply {
            for (source in sources) model.cachedFolders(source)?.let { put(source.id, it) }
        }
    }
    val problems = remember { mutableStateMapOf<String, String>() }
    var attempt by remember { mutableIntStateOf(0) }
    var playProblem by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<Found.Channel?>(null) }
    val focus = remember { FocusMemory(screen.focusKey) }
    val listState = rememberLazyListState()
    val clock = rememberMinuteClock()

    LaunchedEffect(sources, attempt) {
        for (source in sources) {
            if (lists.containsKey(source.id) || problems.containsKey(source.id)) continue
            // Each source on its own, so a slow one doesn't hold up the rest. Folders come first: they're quicker.
            launch {
                try {
                    if (!folders.containsKey(source.id)) folders[source.id] = model.folders(source)
                    lists[source.id] = model.wholeList(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problems[source.id] = problemText(e)
                }
            }
            if (source.kind == SourceKind.XTREAM) {
                launch {
                    try {
                        if (model.cachedVodMovies(source.id).isEmpty()) {
                            val cats = model.vodCategories(source).take(3)
                            for (c in cats) model.vodStreams(source, c.id)
                            vodVersion += 1
                        }
                        if (model.cachedSeriesList(source.id).isEmpty()) {
                            val scats = model.seriesCategories(source).take(3)
                            for (c in scats) model.series(source, c.id)
                            vodVersion += 1
                        }
                    } catch (_: Exception) {
                        // VOD search is best-effort alongside Live TV.
                    }
                }
            }
        }
    }

    val edits = sources.associate { it.id to model.edits(it) }
    val loadedLists = lists.toMap()
    val loadedFolders = folders.toMap()
    // Starts with the last results, so they're there at once on the way back from a channel.
    val results by produceState(screen.results.value, query, sources, edits, loadedLists, loadedFolders) {
        val found = withContext(Dispatchers.Default) { find(query, sources, loadedLists, loadedFolders, edits) }
        value = found
        screen.results.value = found
    }
    val current = results?.takeIf { it.query == query }
    // A list that just loaded is searched a moment later: until then, the results are missing its channels.
    val upToDate = current != null && current.searched == loadedLists.keys
    val rows = current?.rows.orEmpty()
    val loading = sources.filter { !lists.containsKey(it.id) && !problems.containsKey(it.id) }
    val several = sources.size > 1

    val keys = remember(rows, problems.isEmpty()) {
        buildSet {
            add(SEARCH_FIELD)
            if (problems.isNotEmpty()) add(RETRY)
            rows.forEach { add(it.key) }
        }
    }
    FocusFallback(
        focus,
        keys,
        fallback = rows.firstOrNull()?.key ?: if (problems.isEmpty()) SEARCH_FIELD else RETRY,
        settled = query.isEmpty() || (upToDate && loading.isEmpty()),
    )

    // Back from a channel played from here: bring it into view, so it can take focus.
    LaunchedEffect(rows) {
        val index = rows.indexOfFirst { it.key == focus.key }
        if (index < 0) return@LaunchedEffect
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(maxOf(0, index - 2))
        }
    }

    val movieMatches: List<Pair<SourceConfig, XtreamVodStream>> = remember(query, sources, vodVersion) {
        if (query.length < 2) emptyList()
        else sources.filter { it.kind == SourceKind.XTREAM }.flatMap { src ->
            model.cachedVodMovies(src.id)
                .filter { it.name.contains(query, ignoreCase = true) }
                .take(15)
                .map { src to it }
        }
    }
    val showMatches: List<Pair<SourceConfig, XtreamSeries>> = remember(query, sources, vodVersion) {
        if (query.length < 2) emptyList()
        else sources.filter { it.kind == SourceKind.XTREAM }.flatMap { src ->
            model.cachedSeriesList(src.id)
                .filter { it.name.contains(query, ignoreCase = true) || CastParser.matches(it.cast, query) }
                .take(15)
                .map { src to it }
        }
    }
    var actorMatches by remember { mutableStateOf<List<ActorSummary>>(emptyList()) }
    LaunchedEffect(query, scopeFilter) {
        if (query.length < 2 || (scopeFilter != SearchScope.ALL && scopeFilter != SearchScope.ACTORS)) {
            actorMatches = emptyList()
            return@LaunchedEffect
        }
        delay(320)
        actorMatches = MediaInsights.searchActors(query)
    }
    val fantasyMatches: List<Pair<Boolean, FantasyPlayer>> = remember(query, fantasyState.matchup) {
        val m = fantasyState.matchup
        if (query.length < 2 || m == null) emptyList()
        else (m.me.roster.map { true to it } + m.opp.roster.map { false to it })
            .filter { (_, p) -> p.name.contains(query, ignoreCase = true) || p.nflTeam.equals(query, ignoreCase = true) }
            .take(12)
    }

    val showLive = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.LIVE
    val showMovies = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.MOVIES
    val showShows = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.SHOWS
    val showActors = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.ACTORS
    val showFantasy = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.FANTASY
    val hasAnyResults = (showLive && rows.isNotEmpty()) ||
        (showMovies && movieMatches.isNotEmpty()) ||
        (showShows && showMatches.isNotEmpty()) ||
        (showActors && actorMatches.isNotEmpty()) ||
        (showFantasy && fantasyMatches.isNotEmpty())

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Palette.panel.copy(alpha = 0.72f), Color(0xFF060910), Color(0xFF04060A)),
                ),
            ),
    ) {
    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle("Search", subtitle = "Live TV · Movies · Shows · Actors · Fantasy")
        Column(Modifier.widthIn(max = 900.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldRow(
                "Search Live TV, Movies, Shows, Actors & Fantasy",
                query,
                onClick = { navigator.push(Screen.EnterText(searchEntry(screen))) },
                modifier = Modifier.remembersFocus(focus, SEARCH_FIELD),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchScope.entries, key = { it.name }) { sc ->
                    val selected = scopeFilter == sc
                    Surface(
                        onClick = { scopeFilter = sc },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (selected) Palette.accent else Color(0x99121826),
                            focusedContainerColor = Color.White,
                            contentColor = if (selected) Color.Black else Color.White,
                            focusedContentColor = Color.Black,
                        ),
                    ) {
                        Text(
                            sc.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            playProblem?.let { ProblemText(it) }
            if (sources.isEmpty()) Message("Add a source to search its channels.")
            for (source in sources) {
                problems[source.id]?.let { Message("Couldn't search ${source.label}: $it") }
            }
            if (problems.isNotEmpty()) {
                ActionButton(
                    "Try again",
                    onClick = {
                        problems.clear()
                        attempt += 1
                        focus.moveTo(FIRST_RESULT)
                    },
                    modifier = Modifier.remembersFocus(focus, RETRY),
                )
            }
            when {
                query.isEmpty() -> Message("Type a channel, movie, show, or fantasy player to search everywhere at once.")
                loading.isNotEmpty() && !hasAnyResults -> Loading("Loading channels from ${loading.joinToString { it.label }}…")
                !upToDate && !hasAnyResults -> Loading("Searching…")
                !hasAnyResults -> when {
                    problems.isEmpty() -> Message("Nothing matches “$query”.")
                    problems.size < sources.size -> Message("Nothing matches “$query” in your other sources.")
                }
                else -> {
                    val total = (if (showLive) current?.total ?: rows.size else 0) +
                        (if (showMovies) movieMatches.size else 0) +
                        (if (showShows) showMatches.size else 0) +
                        (if (showActors) actorMatches.size else 0) +
                        (if (showFantasy) fantasyMatches.size else 0)
                    SectionHeader(if (total == 1) "1 match" else "$total matches")
                }
            }
        }
        if (hasAnyResults) {
            val numbered = remember(rows) { rows.any { it is Found.Channel && it.channel.number != null } }
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 900.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 27.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showActors && actorMatches.isNotEmpty()) {
                    item(key = "hdr:actors") { SectionHeader("🎭 Actors (${actorMatches.size})") }
                    item(key = "row:actors") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(actorMatches, key = { "act:${it.name.lowercase()}" }) { actor ->
                                ActorPortraitCard(
                                    actor = actor,
                                    onClick = { navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId)) },
                                )
                            }
                        }
                    }
                }
                if (showFantasy && fantasyMatches.isNotEmpty()) {
                    item(key = "hdr:fantasy") { SectionHeader("🏈 Fantasy Players (${fantasyMatches.size})") }
                    items(fantasyMatches, key = { (mine, p) -> "fp:$mine:${p.id}" }) { (mine, p) ->
                        val canWatch = p.gameId != null && fantasyState.matchesFor(p.gameId!!).isNotEmpty()
                        ListRow(
                            "${p.name} (${p.pos} · ${p.nflTeam})",
                            onClick = {
                                val gId = p.gameId ?: return@ListRow
                                val match = fantasyState.matchesFor(gId).firstOrNull() ?: return@ListRow
                                uiScope.launch {
                                    val (src, ch) = model.resolveMatch(match) ?: return@launch
                                    navigator.push(Screen.Player(src.id, listOf(ch), 0, onChannel = {}))
                                }
                            },
                            subtitle = buildString {
                                append(if (mine) "Your team" else "Opponent")
                                if (!p.line.isNullOrBlank()) append(" · ${p.line}")
                                if (canWatch) append(" · OK to watch game")
                            },
                            trailing = "${FantasyText.points(p.points)} pts",
                        )
                    }
                }
                if (showMovies && movieMatches.isNotEmpty()) {
                    item(key = "hdr:movies") { SectionHeader("🎬 Movies (${movieMatches.size})") }
                    items(movieMatches, key = { (src, m) -> "mv:${src.id}:${m.id}" }) { (src, movie) ->
                        ListRow(
                            movie.name,
                            onClick = { navigator.push(Screen.MovieDetail(src.id, movie)) },
                            subtitle = "Movie · ${src.label}",
                            trailing = movie.rating?.let { "★ $it" } ?: "Open",
                        )
                    }
                }
                if (showShows && showMatches.isNotEmpty()) {
                    item(key = "hdr:shows") { SectionHeader("📺 Shows (${showMatches.size})") }
                    items(showMatches, key = { (src, s) -> "sh:${src.id}:${s.id}" }) { (src, show) ->
                        ListRow(
                            show.name,
                            onClick = { navigator.push(Screen.SeriesDetail(src.id, show)) },
                            subtitle = "TV Show · ${src.label}",
                            trailing = show.rating?.let { "★ $it" } ?: "Open",
                        )
                    }
                }
                if (showLive && rows.isNotEmpty()) {
                    if (scopeFilter == SearchScope.ALL && (fantasyMatches.isNotEmpty() || movieMatches.isNotEmpty() || showMatches.isNotEmpty())) {
                        item(key = "hdr:live") { SectionHeader("📡 Live TV (${current?.total ?: rows.size})") }
                    }
                    items(rows, key = { it.key }) { row ->
                        when (row) {
                            is Found.Channel -> ChannelRow(
                                row.channel,
                                row.source,
                                model,
                                clock,
                                numbered,
                                onClick = {
                                    if (model.streamUrl(row.channel, row.source) == null) {
                                        playProblem = "Couldn't make a stream address for this channel."
                                    } else {
                                        playProblem = null
                                        play(row, rows, navigator, screen)
                                    }
                                },
                                onLongClick = { menuFor = row },
                                // Double press OK: Favorites on or off.
                                onDoubleClick = {
                                    val favorite = row.result.channel.isFavorite
                                    playProblem = applyEdit(model, row.source) { it.withFavorite(row.channel.id, !favorite) }
                                },
                                modifier = Modifier.remembersFocus(focus, row.key),
                                detail = channelDetail(row, several),
                            )
                            is Found.Folder -> ListRow(
                                row.result.folder.name,
                                onClick = {
                                    val folder = row.result.folder
                                    navigator.push(Screen.Channels(row.source.id, ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName))))
                                },
                                subtitle = if (several) "Folder · ${row.source.label}" else "Folder",
                                modifier = Modifier.remembersFocus(focus, row.key),
                            )
                        }
                    }
                    val total = current?.total ?: 0
                    if (total > rows.size) {
                        item(key = "more") { Footnote("Showing ${rows.size} of $total. Type more of the name to find the others.") }
                    }
                }
            }
        }
    }
    }

    menuFor?.let { row ->
        val source = row.source
        val favorite = row.result.channel.isFavorite
        val folder = row.result.folder
        ActionMenu(
            row.channel.name,
            listOf(
                MenuAction(if (favorite) "Remove from Favorites" else "Add to Favorites") {
                    playProblem = applyEdit(model, source) { it.withFavorite(row.channel.id, !favorite) }
                },
                if (folder == null || folder.isHidden) {
                    MenuAction("Go to Favorites") {
                        navigator.push(Screen.Channels(source.id, ChannelListContent.Favorites).focusOn(row.channel.id))
                    }
                } else {
                    MenuAction("Go to ${folder.name}") {
                        val content = ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName))
                        navigator.push(Screen.Channels(source.id, content).focusOn(row.channel.id))
                    }
                },
            ),
            onDismiss = { menuFor = null },
        )
    }
}

/** Where a channel was found: its folder, and its source when there are several. A star marks a favorite. */
private fun channelDetail(row: Found.Channel, several: Boolean): String =
    channelPlace(row.result.folder, row.result.channel.isFavorite, row.source, several)

/** Plays a channel found, with the others found in its source for up and down. */
private fun play(row: Found.Channel, rows: List<Found>, navigator: Navigator, screen: Screen.Search) {
    val source = row.source
    val channels = rows.filterIsInstance<Found.Channel>().filter { it.source.id == source.id }.map { it.channel }
    val index = channels.indexOfFirst { it.id == row.channel.id }
    navigator.push(
        Screen.Player(source.id, channels, maxOf(index, 0), onChannel = { screen.focusKey.value = channelKey(source.id, it) }),
    )
}

/** A channel list that shows [channelId] with focus. */
internal fun Screen.Channels.focusOn(channelId: String) = apply { focusKey.value = channelId }

/**
 * Searches every source's channels and folders for [text]. Matches of each
 * kind come best first; channels come before folders that match as well,
 * and sources in their order.
 */
private suspend fun find(
    text: String,
    sources: List<SourceConfig>,
    lists: Map<String, LoadedChannels>,
    folders: Map<String, List<SourceFolder>>,
    edits: Map<String, ChannelEdits>,
): SearchResults {
    val query = SearchQuery(text)
    if (query.isEmpty) return SearchResults(text, emptyList(), 0, lists.keys)
    // Each match with what to sort it by, before anything is made for it to show.
    class Hit(val match: SearchMatch, val isFolder: Boolean, val sourceIndex: Int, val make: () -> Found?)
    val hits = ArrayList<Hit>()
    sources.forEachIndexed { sourceIndex, source ->
        currentCoroutineContext().ensureActive()
        val sourceEdits = edits[source.id] ?: ChannelEdits.NONE
        val loaded = lists[source.id]
        if (loaded != null) {
            for (result in EditedChannelList(loaded.list, sourceEdits).search(query)) {
                hits += Hit(result.match, isFolder = false, sourceIndex) {
                    loaded.channel(result.channel.id)?.withEdits(result.channel)?.let { Found.Channel(source, it, result) }
                }
            }
        }
        val folderList = loaded?.list ?: folders[source.id]?.let { ChannelList(it) }
        if (folderList != null) {
            for (result in EditedChannelList(folderList, sourceEdits).searchFolders(query)) {
                hits += Hit(result.match, isFolder = true, sourceIndex) { Found.Folder(source, result) }
            }
        }
    }
    // A stable sort, so each source's matches keep their order.
    val sorted = hits.sortedWith(compareBy<Hit>({ it.match }, { it.isFolder }, { it.sourceIndex }))
    return SearchResults(text, sorted.asSequence().mapNotNull { it.make() }.take(LIMIT).toList(), hits.size, lists.keys)
}
