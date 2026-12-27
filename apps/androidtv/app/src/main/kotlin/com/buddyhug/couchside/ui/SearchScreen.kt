package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.ChannelSearchResult
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.FolderSearchResult
import com.buddyhug.couchside.core.channels.SearchMatch
import com.buddyhug.couchside.core.channels.SearchQuery
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.channels.VoiceQuery
import com.buddyhug.couchside.core.channels.search
import com.buddyhug.couchside.core.channels.searchFolders
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.vod.AskedTitles
import com.buddyhug.couchside.core.xtream.CastParser
import com.buddyhug.couchside.data.ActorSummary
import com.buddyhug.couchside.data.MediaInsights
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.AskFound
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.ProgramHit
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.orNull
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The search field's row. */
internal const val SEARCH_FIELD = "field"

/** Focus goes to the best match once the results show. */
private const val FIRST_RESULT = "first"

private const val RETRY = "retry"

/** Asks AI for titles that fit what was typed. */
private const val ASK = "ask"

/** The Speak button, beside the search field. */
private const val MIC = "mic"

private const val MIC_ICON = "M12 15a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zM6 11.5a6 6 0 0 0 12 0M12 17.5V21"

private fun programKey(hit: ProgramHit) = "program:${hit.source.id}:${hit.channel.id}:${hit.program.start.epochSecond}"

/** The most rows shown at once, which keeps a long list quick. Typing more of a name finds the others. */
private const val LIMIT = 200

private fun channelKey(sourceId: String, channelId: String) = "channel:$sourceId:$channelId"

private fun folderKey(sourceId: String, folderId: String) = "folder:$sourceId:$folderId"

/** Opens the unified Search screen, and starts loading every channel there is to search. */
internal fun openSearch(navigator: Navigator, model: AppModel) {
    model.prefetchWholeLists()
    navigator.push(Screen.Search())
}

/** Opens Search with [text] already searched, such as words spoken to the Assistant. */
internal fun openSearchFor(navigator: Navigator, model: AppModel, text: String) {
    model.prefetchWholeLists()
    navigator.push(
        Screen.Search().apply {
            query.value = VoiceQuery.clean(text)
            focusKey.value = FIRST_RESULT
        },
    )
}

private enum class SearchScope(val label: String) {
    ALL("All"),
    LIVE("Live TV"),
    ON_TV("Shows on TV"),
    MOVIES("Movies"),
    SHOWS("Shows"),
    ACTORS("Actors"),
    FANTASY("Fantasy"),
}

/** Typing what to search for. */
private fun searchEntry(screen: Screen.Search) = TextEntry(
    if (IPTV_ONLY) "Search Live TV, Movies, Shows & Actors" else "Search Live TV, Movies, Shows, Actors & Fantasy",
    screen.query.value,
    hint = if (IPTV_ONLY) "Channel, movie, show or actor" else "Channel, movie, show, actor, or fantasy player (e.g. espn, batman, tom hanks), or what you feel like watching",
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
 * [searched] holds the sources whose channels it looked through, and
 * [titles] the movies and shows it found.
 */
internal class SearchResults(
    val query: String,
    val rows: List<Found>,
    val total: Int,
    val searched: Set<String>,
    val titles: Map<VodKind, List<PosterItem>> = emptyMap(),
)

/**
 * Finds channels by name or number, and folders by name, in every source,
 * as Live TV shows them. Selecting a channel plays it, and up and down then
 * move through the channels found in its source; selecting a folder opens
 * it. Holding OK on a channel offers to favorite it or go to its folder.
 */
@Composable
fun SearchScreen(screen: Screen.Search, model: AppModel, fantasy: FantasyModel?, navigator: Navigator) {
    val query by screen.query
    val sources = model.searchSources
    val fantasyState = if (IPTV_ONLY) null else fantasy?.store?.state?.collectAsState()?.value
    val uiScope = rememberCoroutineScope()
    var scopeFilter by rememberSaveable { mutableStateOf(SearchScope.ALL) }
    var vodVersion by remember { mutableIntStateOf(0) }
    // Shown at once when they're here already, such as on the way back from a channel.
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
    val times = rememberTimeFormatter()
    val voice = LocalVoiceInput.current

    LaunchedEffect(sources, attempt, model.channelChanges) {
        for (source in sources) {
            if (problems.containsKey(source.id)) continue
            // Each source on its own, so a slow one doesn't hold up the rest. Folders come first: they're quicker.
            launch {
                try {
                    folders[source.id] = model.folders(source)
                    lists[source.id] = model.wholeList(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!lists.containsKey(source.id)) problems[source.id] = problemText(e)
                }
            }
        }
    }
    LaunchedEffect(sources, attempt) {
        for (source in sources) {
            if (source.kind != SourceKind.XTREAM) continue
            launch {
                for (kind in VodKind.entries) {
                    if (model.vod.loaded(kind, source.id).isNotEmpty()) continue
                    // Finding movies and shows is best-effort alongside Live TV.
                    orNull {
                        for (category in model.vod.categories(kind, source).take(3)) model.vod.posters(kind, source, category.id)
                    }
                    vodVersion += 1
                }
            }
        }
    }
    // The collections under the field, while nothing is typed. They take the sources' whole libraries, which
    // is also more for a search to find.
    var findingCollections by remember { mutableStateOf(false) }
    LaunchedEffect(sources, query.isEmpty(), model.profiles.active.spanishOnly, model.spanishHome?.id, model.channelFilter, model.vod.changes) {
        if (IPTV_ONLY || query.isNotEmpty()) return@LaunchedEffect
        findingCollections = true
        model.themes.load()
        findingCollections = false
        vodVersion += 1
    }
    val foundCollections = model.themes.found
    val collections = remember(foundCollections, scopeFilter) {
        when (scopeFilter) {
            SearchScope.ALL -> foundCollections?.shown(null)
            SearchScope.MOVIES -> foundCollections?.shown(VodKind.MOVIES)
            SearchScope.SHOWS -> foundCollections?.shown(VodKind.SHOWS)
            else -> null
        }.orEmpty()
    }
    // What's loaded so far of each source's movies and shows.
    val libraries = remember(sources, vodVersion, model.vod.changes) {
        val from = sources.filter { it.kind == SourceKind.XTREAM }
        VodKind.entries.associateWith { kind -> from.map { model.vod.loaded(kind, it.id) } }
    }
    // Categories whose titles a search passes over: a whole library has the adult ones too.
    val hidden = remember(sources, vodVersion, model.vod.changes, model.channelFilter.hideAdult) {
        if (!model.channelFilter.hideAdult) return@remember emptySet()
        buildSet {
            for (source in sources) for (kind in VodKind.entries) {
                if (source.kind != SourceKind.XTREAM) continue
                model.vod.cachedCategories(kind, source).orEmpty().filter { ChannelFilter.isAdult(it.name) }.forEach { add(Triple(kind, source.id, it.id)) }
            }
        }
    }

    val edits = sources.associate { it.id to model.edits(it) }
    val loadedLists = lists.toMap()
    val loadedFolders = folders.toMap()
    // Starts with the last results, so they're there at once on the way back from a channel.
    val results by produceState(screen.results.value, query, sources, edits, loadedLists, loadedFolders, libraries, hidden) {
        val found = withContext(Dispatchers.Default) { find(query, sources, loadedLists, loadedFolders, edits, libraries, hidden) }
        value = found
        screen.results.value = found
    }
    val current = results?.takeIf { it.query == query }
    // A list that just loaded is searched a moment later: until then, the results are missing its channels.
    val upToDate = current != null && current.searched == loadedLists.keys
    val rows = current?.rows.orEmpty()
    val loading = sources.filter { !lists.containsKey(it.id) && !problems.containsKey(it.id) }
    val several = sources.size > 1

    val movieMatches = current?.titles?.get(VodKind.MOVIES).orEmpty()
    val showMatches = current?.titles?.get(VodKind.SHOWS).orEmpty()
    val titleKeys = remember(movieMatches, showMatches) { (movieMatches + showMatches).map(::titleKey) }
    // Shows in the sources' guides with this in their titles. It waits for typing to stop:
    // a source's guide can take a while to come the first time.
    var programHits by remember { mutableStateOf<List<ProgramHit>>(emptyList()) }
    var searchingGuide by remember { mutableStateOf(false) }
    var guideProblem by remember { mutableStateOf<String?>(null) }
    // The query whose shows on TV were all looked for.
    var guideSearched by remember { mutableStateOf<String?>(null) }
    var programMenu by remember { mutableStateOf<ProgramHit?>(null) }
    val wantsPrograms = scopeFilter == SearchScope.ALL || scopeFilter == SearchScope.ON_TV
    LaunchedEffect(query, sources, wantsPrograms) {
        programHits = emptyList()
        searchingGuide = false
        guideProblem = null
        guideSearched = null
        if (query.length < 3 || !wantsPrograms) return@LaunchedEffect
        delay(400)
        searchingGuide = true
        for (source in sources) {
            val found = try {
                model.searchPrograms(source, query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A source whose guide doesn't load is left out of this part of the search, and said so.
                guideProblem = "Couldn't search ${source.label}'s guide for shows."
                continue
            }
            programHits = (programHits + found).sortedBy { it.program.start }
        }
        searchingGuide = false
        screen.onPrograms?.invoke(programHits.size)
        guideSearched = query
    }

    // AI search: titles that fit a request in plain words. It's billed, so it asks by itself only for a few words
    // that nothing has in its name, once they've been looked for everywhere. Otherwise there's a button for it.
    val asksAi = !IPTV_ONLY && model.profiles.active.asksAi
    var askFor by remember { mutableStateOf<String?>(null) }
    var justAsked by remember { mutableStateOf(false) }
    val found = screen.asked.value?.takeIf { asksAi && it.text == query }
    val asking = asksAi && query.isNotEmpty() && askFor == query && found == null
    val nameless = scopeFilter == SearchScope.ALL && upToDate && loading.isEmpty() && guideSearched == query &&
        rows.isEmpty() && titleKeys.isEmpty() && programHits.isEmpty()
    LaunchedEffect(query, asksAi, nameless) {
        if (asksAi && nameless && found == null && AskedTitles.isRequest(query)) askFor = query
    }
    LaunchedEffect(askFor, query, asksAi) {
        if (!asking) return@LaunchedEffect
        screen.asked.value = model.ask(query)
        askFor = null
        justAsked = true
    }
    val canAsk = asksAi && query.length >= 3 && !asking && (found == null || (found.problem != null && found.items.isEmpty()))
    val askedItems = found?.items.orEmpty().filter {
        when (scopeFilter) {
            SearchScope.ALL -> true
            SearchScope.MOVIES -> it is PosterItem.Movie
            SearchScope.SHOWS -> it is PosterItem.Show
            else -> false
        }
    }

    val keys = remember(rows, titleKeys, programHits, problems.isEmpty(), voice.available, askedItems, canAsk, collections) {
        buildSet {
            add(SEARCH_FIELD)
            if (voice.available) add(MIC)
            if (problems.isNotEmpty()) add(RETRY)
            rows.forEach { add(it.key) }
            addAll(titleKeys)
            programHits.forEach { add(programKey(it)) }
            askedItems.forEach { add(askedKey(it)) }
            if (canAsk) add(ASK)
            if (query.isEmpty()) collections.forEach { add(themeKey(it.collection.id)) }
        }
    }
    FocusFallback(
        focus,
        keys,
        fallback = askedItems.firstOrNull()?.let(::askedKey) ?: rows.firstOrNull()?.key ?: titleKeys.firstOrNull() ?: if (problems.isEmpty()) SEARCH_FIELD else RETRY,
        settled = query.isEmpty() || (upToDate && loading.isEmpty()),
    )

    // Onto the first title AI search found once it's there, unless the viewer went somewhere else meanwhile.
    LaunchedEffect(justAsked, askedItems) {
        if (!justAsked) return@LaunchedEffect
        justAsked = false
        val first = askedItems.firstOrNull() ?: return@LaunchedEffect
        if (focus.key == SEARCH_FIELD || focus.key == ASK || focus.key == FIRST_RESULT) focus.moveTo(askedKey(first))
    }

    // Back from a channel played from here: bring it into view, so it can take focus.
    LaunchedEffect(rows) {
        val index = rows.indexOfFirst { it.key == focus.key }
        if (index < 0) return@LaunchedEffect
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(maxOf(0, index - 2))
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
    val fantasyMatches: List<Pair<Boolean, FantasyPlayer>> = if (IPTV_ONLY || fantasyState == null) emptyList() else remember(query, fantasyState.matchup) {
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
    val hasAnyResults = (wantsPrograms && (programHits.isNotEmpty() || searchingGuide)) ||
        (showLive && rows.isNotEmpty()) ||
        askedItems.isNotEmpty() ||
        (showMovies && movieMatches.isNotEmpty()) ||
        (showShows && showMatches.isNotEmpty()) ||
        (showActors && actorMatches.isNotEmpty()) ||
        (showFantasy && fantasyMatches.isNotEmpty())

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchField(
                    query,
                    onClick = { navigator.push(Screen.EnterText(searchEntry(screen))) },
                    modifier = Modifier.weight(1f).remembersFocus(focus, SEARCH_FIELD),
                )
                if (voice.available) {
                    FocusSurface(
                        onClick = {
                            voice.listen { words ->
                                screen.query.value = VoiceQuery.clean(words)
                                screen.focusKey.value = FIRST_RESULT
                            }
                        },
                        modifier = Modifier.remembersFocus(focus, MIC),
                        shape = CircleShape,
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LineIcon(MIC_ICON, 17.dp, RowInk.text)
                            Text("Speak", color = RowInk.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchScope.entries.filter { !IPTV_ONLY || it != SearchScope.FANTASY }, key = { it.name }) { sc ->
                    Pill(sc.label, onClick = { scopeFilter = sc }, selected = scopeFilter == sc)
                }
                // Only for a profile that has sources off (Settings, Sources & Channels).
                if (model.sources.size < model.savedSources.size) {
                    item(key = "off-sources") {
                        val on = model.profiles.active.searchesHidden
                        Pill(
                            if (on) "Sources that are off: included" else "Include sources that are off",
                            onClick = { model.setSearchesHidden(model.profiles.activeId, !on) },
                            selected = on,
                        )
                    }
                }
                if (!IPTV_ONLY) item(key = "ai") {
                    Pill(
                        if (asksAi) "AI search: on" else "AI search: off",
                        onClick = { model.setAsksAi(model.profiles.activeId, !asksAi) },
                        selected = asksAi,
                    )
                }
            }
            if (canAsk) {
                Pill("Ask AI for “$query”", onClick = {
                    screen.asked.value = null
                    askFor = query
                }, modifier = Modifier.remembersFocus(focus, ASK))
            }
            if (asking) Loading("Asking AI for movies and shows like that. It can take half a minute…")
            found?.problem?.let { Message(it) }
            if (found != null && found.problem == null && found.items.isEmpty()) {
                Message(
                    if (found.suggested.isEmpty()) "AI had no movies or shows for that."
                    else "AI suggested ${found.suggested.take(3).joinToString()}, but your sources have none of its ${found.suggested.size} titles.",
                )
            }
            playProblem?.let { ProblemText(it) }
            if (sources.isEmpty()) Message("Add a source to search its channels.")
            for (source in sources) {
                problems[source.id]?.let { Message("Couldn't search ${source.label}: $it") }
            }
            guideProblem?.let { Message(it) }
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
                query.isEmpty() && collections.isNotEmpty() -> Unit
                query.isEmpty() && findingCollections && foundCollections == null && sources.any { it.kind == SourceKind.XTREAM } ->
                    Loading("Looking for collections in your library…")
                query.isEmpty() -> Message(if (IPTV_ONLY) "Type a channel, movie, show or actor to search." else "Type a channel, movie, show, or fantasy player to search everywhere at once.")
                loading.isNotEmpty() && !hasAnyResults -> Loading("Loading channels from ${loading.joinToString { it.label }}…")
                !upToDate && !hasAnyResults -> Loading("Searching…")
                !hasAnyResults && !asking && found == null -> when {
                    problems.isEmpty() -> Message("Nothing matches “$query”.")
                    problems.size < sources.size -> Message("Nothing matches “$query” in your other sources.")
                }
            }
        }
        if (query.isEmpty() && collections.isNotEmpty()) {
            ThemeGrid(collections, focus) { picked ->
                navigator.push(Screen.Posters(picked.collection.title, picked.items, note = JUST_WATCH.takeIf { picked.collection.justWatch }))
            }
            return@Column
        }
        // Titles, people and players on the left and channels on the right, or one of them over the whole width.
        val showsTitles = askedItems.isNotEmpty() || (showMovies && movieMatches.isNotEmpty()) || (showShows && showMatches.isNotEmpty()) ||
            (showActors && actorMatches.isNotEmpty()) || (showFantasy && fantasyMatches.isNotEmpty()) ||
            (wantsPrograms && (programHits.isNotEmpty() || searchingGuide))
        val showsChannels = showLive && rows.isNotEmpty()
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(30.dp)) {
            if (showsTitles) {
                LazyColumn(
                    modifier = Modifier.weight(if (showsChannels) 0.45f else 1f),
                    contentPadding = PaddingValues(top = 14.dp, bottom = 27.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (askedItems.isNotEmpty()) {
                        item(key = "hdr:asked") { ShelfLabel("AI picks in your library (${askedItems.size})") }
                        item(key = "row:asked") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(askedItems, key = ::askedKey) { item ->
                                    PosterTile(item.title, item.imageUrl, Modifier.remembersFocus(focus, askedKey(item))) {
                                        navigator.push(item.screen)
                                    }
                                }
                            }
                        }
                    }
                    val titles = (if (showMovies) movieMatches else emptyList()) + (if (showShows) showMatches else emptyList())
                    if (titles.isNotEmpty()) {
                        item(key = "hdr:titles") {
                            ShelfLabel(
                                when {
                                    !showShows || showMatches.isEmpty() -> "Movies"
                                    !showMovies || movieMatches.isEmpty() -> "Shows"
                                    else -> "Movies and shows"
                                },
                            )
                        }
                        item(key = "row:titles") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(titles, key = ::titleKey) { found ->
                                    PosterTile(found.title, found.imageUrl, Modifier.remembersFocus(focus, titleKey(found))) {
                                        navigator.push(found.screen)
                                    }
                                }
                            }
                        }
                    }
                    if (showActors && actorMatches.isNotEmpty()) {
                        item(key = "hdr:actors") { ShelfLabel("Actors") }
                        item(key = "row:actors") {
                            LazyRow(
                                contentPadding = PaddingValues(vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(actorMatches, key = { "act:${it.name.lowercase()}" }) { actor ->
                                    ActorPortraitCard(
                                        actor,
                                        onClick = { navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId)) },
                                    )
                                }
                            }
                        }
                    }
                    if (wantsPrograms && (programHits.isNotEmpty() || searchingGuide)) {
                        item(key = "hdr:programs") { ShelfLabel("Shows on TV") }
                        items(programHits, key = { programKey(it) }) { hit ->
                            val onNow = hit.program.start <= clock.value
                            val day = hit.program.start.atZone(ZoneId.systemDefault()).toLocalDate()
                            val today = clock.value.atZone(ZoneId.systemDefault()).toLocalDate()
                            val whenText = when {
                                onNow -> "On now"
                                day == today -> times.format(hit.program.start)
                                else -> "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${times.format(hit.program.start)}"
                            }
                            val set = model.hasReminder(model.reminderFor(hit.source, hit.channel, hit.program))
                            ListRow(
                                hit.program.title,
                                onClick = {
                                    if (onNow) {
                                        navigator.push(Screen.Player(hit.source.id, listOf(hit.channel), 0, onChannel = {}))
                                    } else {
                                        programMenu = hit
                                    }
                                },
                                subtitle = listOfNotNull(whenText, hit.channel.name, "Reminder set".takeIf { set }).joinToString(" · "),
                                modifier = Modifier.remembersFocus(focus, programKey(hit)),
                            )
                        }
                        if (searchingGuide) item(key = "programs:loading") { Loading("Reading the guide…") }
                    }
                    if (!IPTV_ONLY && fantasyState != null && showFantasy && fantasyMatches.isNotEmpty()) {
                        item(key = "hdr:fantasy") { ShelfLabel("Fantasy players") }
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
                }
            }
            if (showsChannels) {
                val numbered = remember(rows) { rows.any { it is Found.Channel && it.channel.number != null } }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(if (showsTitles) 0.55f else 1f),
                    contentPadding = PaddingValues(top = 14.dp, bottom = 27.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "hdr:live") { ShelfLabel("Live TV (${current?.total ?: rows.size})") }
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

    programMenu?.let { hit ->
        ProgramMenu(
            model,
            hit.source,
            hit.channel,
            hit.program,
            clock.value,
            onWatch = { navigator.push(Screen.Player(hit.source.id, listOf(hit.channel), 0, onChannel = {})) },
            onCatchup = { navigator.push(Screen.Catchup(hit.source.id, hit.channel)) },
            onDismiss = { programMenu = null },
        )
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

private fun titleKey(item: PosterItem) = "${if (item is PosterItem.Movie) "mv" else "sh"}:${item.sourceId}:${item.id}"

/** A title AI search found, which can be among the ones found by name too. */
private fun askedKey(item: PosterItem) = "ai:${titleKey(item)}"

/** What's being searched for, in a wide pill. Clicking it opens the keyboard. */
@Composable
private fun SearchField(query: String, onClick: () -> Unit, modifier: Modifier) {
    FocusSurface(onClick, modifier.fillMaxWidth(), CircleShape) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LineIcon(SEARCH_ICON, 17.dp, RowInk.text)
            Text(
                query.ifEmpty { "Channels, movies, shows, actors and players" },
                color = if (query.isEmpty()) RowInk.mute else RowInk.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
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
    libraries: Map<VodKind, List<List<List<PosterItem>>>>,
    /** Categories to pass over: a kind, a source's ID and the category's. */
    hidden: Set<Triple<VodKind, String, String>>,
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
    return SearchResults(
        text,
        sorted.asSequence().mapNotNull { it.make() }.take(LIMIT).toList(),
        hits.size,
        lists.keys,
        libraries.mapValues { (kind, sources) ->
            sources.flatMap { lists -> titlesWith(text, lists) { hidden.isEmpty() || Triple(kind, it.sourceId, it.categoryId.orEmpty()) !in hidden } }
        },
    )
}

/** The first 15 titles in a source's [lists] with [text] in the name, or in a show's cast, of those that may be shown. */
private fun titlesWith(text: String, lists: List<List<PosterItem>>, shows: (PosterItem) -> Boolean): List<PosterItem> {
    if (text.length < 2) return emptyList()
    return lists.asSequence().flatten()
        .filter { it.name.contains(text, ignoreCase = true) || (it is PosterItem.Show && CastParser.matches(it.show.cast, text)) }
        .filter(shows)
        .distinctBy { it.id }
        .take(15)
        .toList()
}
