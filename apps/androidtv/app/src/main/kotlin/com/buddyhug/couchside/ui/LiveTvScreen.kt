package com.buddyhug.couchside.ui

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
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
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.problemText
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.time.Instant

private const val RAIL_SEARCH = "rail:search"
private const val RAIL_RECENT = "recent"
private const val RAIL_NFL = "nfl"
private const val VIEW_CHANNELS = "channels"
private const val VIEW_GUIDE = "guide"
private const val CHIP_CHANNELS = "chip:channels"
private const val CHIP_GUIDE = "chip:guide"

/** How long the focus rests on a channel before its preview opens, so flicking past channels doesn't open each. */
private const val PREVIEW_AFTER_MS = 900L

/** While the rail is scrolled, only the folder it stops on loads. */
private const val LOAD_AFTER_MS = 200L

private val RAIL_WIDTH = 214.dp
private val LIST_WIDTH = 340.dp
private val GAP = 14.dp

private fun railKey(category: String) = "rail:$category"

private fun rowKey(category: String, id: String) = "row:$category:$id"

private fun channelsKey(source: SourceConfig, content: ChannelListContent): String = when (content) {
    ChannelListContent.Favorites -> "fav:${source.id}"
    is ChannelListContent.Folder -> "folder:${source.id}:${content.folder.id}"
}

private fun editRailKey(source: SourceConfig) = "rail:edit:${source.id}"

private fun retryRailKey(source: SourceConfig) = "rail:retry:${source.id}"

/** One of a source's folders, or its favorites, in the rail. */
private class ChannelsCategory(val source: SourceConfig, val content: ChannelListContent, val title: String) {
    val key: String = channelsKey(source, content)
}

/** A channel and the source it plays from. */
private class Tuned(val source: SourceConfig, val channel: LiveChannel) {
    val key: String = "${source.id}:${channel.id}"
}

/**
 * Live TV, as one screen in the manner of TV-guide apps such as AnyTV and
 * TiviMate: categories down the left (Search, Recent, Live NFL, and each
 * source's Favorites and folders), the focused category's channels in the
 * middle with what's on now, and on the right a muted live preview of the
 * focused channel with now and next. A Channels | Guide switch over the
 * channels turns the middle and right into the timeline grid for the same
 * category, with the categories still on the left. OK plays full screen;
 * holding OK on a channel opens its menu (favorite, hide, edit).
 */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LiveTvHub(
    model: AppModel,
    fantasyState: FantasyState,
    navigator: Navigator,
    http: OkHttpClient,
    focus: FocusMemory,
    tabKeys: Set<String>,
    fallbackKey: String,
    onSearch: () -> Unit,
) {
    val uiScope = rememberCoroutineScope()
    val folders = remember {
        mutableStateMapOf<String, List<SourceFolder>>().apply {
            for (source in model.sources) model.cachedFolders(source)?.let { put(source.id, it) }
        }
    }
    val problems = remember { mutableStateMapOf<String, String>() }
    var attempt by remember { mutableIntStateOf(0) }
    var editProblem by remember { mutableStateOf<String?>(null) }
    val recent = rememberRecent(model)
    val clock = rememberMinuteClock()

    LaunchedEffect(model.sources, attempt) {
        for (source in model.sources) {
            if (folders.containsKey(source.id) || problems.containsKey(source.id)) continue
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

    // Each source's categories, as its edits show them.
    val categories: Map<String, List<ChannelsCategory>> = model.sources.associate { source ->
        val shown = folders[source.id]?.let { EditedChannelList(ChannelList(it), model.edits(source)).shownFolders }
        source.id to buildList {
            if (shown != null && model.edits(source).favorites.isNotEmpty() && source.kind != SourceKind.APP) {
                add(ChannelsCategory(source, ChannelListContent.Favorites, "★  Favorites"))
            }
            shown?.forEach { folder: EditedFolder ->
                add(ChannelsCategory(source, ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName)), folder.name))
            }
        }
    }
    val allCategories = categories.values.flatten()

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
            .take(12)
    }
    // What each game means to the followed teams, for the channels' tags.
    val stakesByGame = remember(
        fantasyState.games,
        fantasyState.matchup,
        fantasyState.matches,
        fantasyState.teams,
        fantasyState.activeTeamKey,
    ) {
        GuideStakes.byGame(
            FantasyGuide.cards(
                fantasyState.games.values,
                fantasyState.matchup,
                fantasyState.matches,
                fantasyState.teams,
                fantasyState.activeTeamKey,
            ),
        ).filterValues { it.matters && it.game.status != GameStatus.Final }
    }
    fun stakesOf(source: SourceConfig, channel: LiveChannel): GameStakes? =
        fantasyState.matches
            .filter { FantasyGuide.sourceMatches(it.sourceId, source.kind, source.id) && channel.matchesBridge(it) }
            .mapNotNull { stakesByGame[it.gameId] }
            .maxByOrNull { it.yours * 3 + it.theirs + if (it.game.redZone) 4 else 0 }

    val railCategoryKeys = buildList {
        if (recent.rows.isNotEmpty()) add(RAIL_RECENT)
        if (quickTune.isNotEmpty()) add(RAIL_NFL)
        allCategories.forEach { add(it.key) }
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val shownCategory = selected?.takeIf { it in railCategoryKeys } ?: railCategoryKeys.firstOrNull()
    var view by rememberSaveable { mutableStateOf(VIEW_CHANNELS) }
    var preview by remember { mutableStateOf<Tuned?>(null) }
    var menuFor by remember { mutableStateOf<Pair<ChannelsCategory, LiveChannel>?>(null) }
    var folderMenuFor by remember { mutableStateOf<ChannelsCategory?>(null) }
    // The guide's focused channel, kept while the player is open.
    val guideFocus = rememberSaveable { mutableStateOf<String?>(null) }
    // The guide takes the focus when it's switched on, or on the way back from a channel played from it,
    // but not as the categories are moved through beside it.
    var guideWantsFocus by rememberSaveable { mutableStateOf(false) }
    fun openFullGuide(category: ChannelsCategory) {
        navigator.push(
            Screen.Guide(category.source.id, category.content).also {
                it.focusKey.value = preview?.takeIf { t -> t.source.id == category.source.id }?.channel?.id ?: guideFocus.value
            },
        )
    }
    fun switchView(to: String) {
        view = to
    }

    // Another category: the preview waits for one of its channels to be focused.
    var previewCategory by remember { mutableStateOf(shownCategory) }
    if (previewCategory != shownCategory) {
        previewCategory = shownCategory
        preview = null
    }
    val channelsCategory = allCategories.firstOrNull { it.key == shownCategory }
    val guideCategory = channelsCategory ?: allCategories.firstOrNull()
    val load = channelsCategory?.let { rememberCategoryChannels(model, it.source, it.content, attempt) }
    val guideOn = view == VIEW_GUIDE && channelsCategory != null

    val keys = buildSet {
        addAll(tabKeys)
        add(RAIL_SEARCH)
        railCategoryKeys.forEach { add(railKey(it)) }
        for (source in model.sources) {
            if (!folders[source.id].isNullOrEmpty()) add(editRailKey(source))
            if (problems.containsKey(source.id)) add(retryRailKey(source))
        }
        if (shownCategory != null) {
            add(CHIP_CHANNELS)
            if (guideCategory != null) add(CHIP_GUIDE)
        }
        when (shownCategory) {
            RAIL_RECENT -> recent.rows.forEach { add(rowKey(RAIL_RECENT, it.key)) }
            RAIL_NFL -> quickTune.forEach { add(rowKey(RAIL_NFL, it.game.id)) }
            else -> load?.list?.forEach { add(rowKey(shownCategory.orEmpty(), it.id)) }
        }
    }
    val settled = recent.settled && model.sources.all { folders.containsKey(it.id) || problems.containsKey(it.id) }
    FocusFallback(focus, keys, railCategoryKeys.firstOrNull()?.let(::railKey) ?: fallbackKey, settled)

    Row(
        Modifier
            .fillMaxSize()
            .padding(bottom = 18.dp)
            .onPreviewKeyEvent { event ->
                // The remote's Guide or Menu key opens the full-screen TV guide.
                if (event.type == KeyEventType.KeyUp && (event.key == Key.Guide || event.key == Key.Menu) && guideCategory != null) {
                    openFullGuide(guideCategory)
                    true
                } else {
                    false
                }
            },
    ) {
        // Categories.
        LazyColumn(
            modifier = Modifier.width(RAIL_WIDTH).fillMaxHeight().focusRestorer(),
            contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = RAIL_SEARCH) {
                RailItem("⌕  Search", selected = false, onClick = onSearch, modifier = Modifier.remembersFocus(focus, RAIL_SEARCH))
            }
            if (recent.rows.isNotEmpty()) {
                item(key = railKey(RAIL_RECENT)) {
                    RailItem(
                        "↺  Recent",
                        selected = shownCategory == RAIL_RECENT,
                        onFocused = { selected = RAIL_RECENT },
                        onClick = { selected = RAIL_RECENT },
                        modifier = Modifier.remembersFocus(focus, railKey(RAIL_RECENT)),
                    )
                }
            }
            if (quickTune.isNotEmpty()) {
                item(key = railKey(RAIL_NFL)) {
                    RailItem(
                        "🏈  Live NFL",
                        selected = shownCategory == RAIL_NFL,
                        hot = quickTune.any { it.game.redZone },
                        onFocused = { selected = RAIL_NFL },
                        onClick = { selected = RAIL_NFL },
                        modifier = Modifier.remembersFocus(focus, railKey(RAIL_NFL)),
                    )
                }
            }
            for (source in model.sources) {
                item(key = "rail-header:${source.id}") { RailHeader(source.label) }
                val problem = problems[source.id]
                val list = folders[source.id]
                when {
                    problem != null -> {
                        item(key = "rail-problem:${source.id}") {
                            Text(problem, color = Palette.mute, fontSize = 12.sp, maxLines = 3, modifier = Modifier.padding(horizontal = 10.dp))
                        }
                        item(key = retryRailKey(source)) {
                            RailItem(
                                "Try again",
                                selected = false,
                                onClick = {
                                    problems.remove(source.id)
                                    attempt += 1
                                },
                                modifier = Modifier.remembersFocus(focus, retryRailKey(source)),
                            )
                        }
                    }
                    list == null -> item(key = "rail-loading:${source.id}") {
                        Text("Loading…", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    list.isEmpty() -> item(key = "rail-empty:${source.id}") {
                        Text("No live TV here.", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    else -> {
                        val sourceCategories = categories[source.id].orEmpty()
                        items(sourceCategories, key = { railKey(it.key) }) { category ->
                            RailItem(
                                category.title,
                                selected = shownCategory == category.key,
                                onFocused = { selected = category.key },
                                onClick = { selected = category.key },
                                onLongClick = (category.content as? ChannelListContent.Folder)?.let { { folderMenuFor = category } },
                                modifier = Modifier.remembersFocus(focus, railKey(category.key)),
                            )
                        }
                        item(key = editRailKey(source)) {
                            RailItem(
                                "✎  Edit folders",
                                selected = false,
                                dim = true,
                                onClick = { navigator.push(Screen.SourceEditor(source.id)) },
                                modifier = Modifier.remembersFocus(focus, editRailKey(source)),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.width(GAP))

        Column(Modifier.fillMaxSize()) {
            // Channels | Guide, and what's shown.
            if (shownCategory != null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).focusRestorer(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ViewChip(
                        "Channels",
                        selected = !guideOn,
                        onClick = { switchView(VIEW_CHANNELS) },
                        modifier = Modifier.remembersFocus(focus, CHIP_CHANNELS),
                    )
                    ViewChip(
                        "Full Guide",
                        selected = false,
                        enabled = guideCategory != null,
                        onClick = { guideCategory?.let(::openFullGuide) },
                        modifier = Modifier.remembersFocus(focus, CHIP_GUIDE),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (shownCategory) {
                            RAIL_RECENT -> "Recent"
                            RAIL_NFL -> "Live NFL · games on your sources"
                            else -> channelsCategory?.let { "${it.title.removePrefix("★  ")}  ·  ${it.source.label}" }.orEmpty()
                        },
                        color = Palette.mute,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (guideOn) "◀ Categories · OK Watch" else "OK Watch · Hold OK for options",
                        color = Palette.dim,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
            editProblem?.let { ProblemText(it) }

            if (guideOn && channelsCategory != null && load != null) {
                val list = load.list
                when {
                    load.problem != null -> Message(load.problem)
                    list == null -> Loading("Loading the guide…")
                    list.isEmpty() -> Message("No channels here.")
                    else -> {
                        val guideScreen = remember(channelsCategory.key) {
                            Screen.Guide(channelsCategory.source.id, channelsCategory.content).also { it.focusKey.value = guideFocus.value }
                        }
                        GuideGridView(
                            guideScreen,
                            model,
                            fantasyState,
                            channelsCategory.source,
                            list,
                            onPlay = { index ->
                                if (model.streamUrl(list[index], channelsCategory.source) == null) {
                                    editProblem = "Couldn't make a stream address for this channel."
                                } else {
                                    editProblem = null
                                    guideFocus.value = list[index].id
                                    guideWantsFocus = true
                                    navigator.push(
                                        Screen.Player(channelsCategory.source.id, list, index, onChannel = { guideFocus.value = it }),
                                    )
                                }
                            },
                            embedded = true,
                            takeFocus = guideWantsFocus,
                            onFocusTaken = { guideWantsFocus = false },
                        )
                    }
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    // Channels.
                    Box(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
                        when (shownCategory) {
                            null -> if (settled) Message("Add a source on the Sources tab to watch live TV.") else Loading()
                            RAIL_RECENT -> RecentList(
                                recent.rows,
                                model,
                                clock,
                                focus,
                                onFocused = { preview = Tuned(it.source, it.channel) },
                                onPlay = { row ->
                                    val rows = recent.rows.filter { it.source.id == row.source.id }
                                    navigator.push(
                                        Screen.Player(row.source.id, rows.map { it.channel }, maxOf(0, rows.indexOf(row)), onChannel = {}),
                                    )
                                },
                                // Double press OK: Favorites on or off.
                                onDoubleClick = { row ->
                                    val favorite = row.edited.isFavorite
                                    editProblem = applyEdit(model, row.source) { it.withFavorite(row.channel.id, !favorite) }
                                },
                            )
                            RAIL_NFL -> NflList(
                                quickTune,
                                focus,
                                onFocused = { preview = null },
                                onPlay = { card ->
                                    uiScope.launch {
                                        val found = card.matches.firstNotNullOfOrNull { model.resolveMatch(it) }
                                        if (found == null) {
                                            editProblem = "Couldn't find ${card.game.away.abbr} @ ${card.game.home.abbr} on this TV's sources."
                                        } else {
                                            editProblem = null
                                            navigator.push(Screen.Player(found.first.id, listOf(found.second), 0, onChannel = {}))
                                        }
                                    }
                                },
                            )
                            else -> if (channelsCategory != null && load != null) {
                                val list = load.list
                                when {
                                    load.problem != null -> Column {
                                        Message(load.problem)
                                        ActionButton("Try again", onClick = { attempt += 1 })
                                    }
                                    list == null -> Loading("Loading channels…")
                                    list.isEmpty() -> Message(
                                        if (channelsCategory.content == ChannelListContent.Favorites) {
                                            "No favorites yet. Hold OK on a channel to add it."
                                        } else {
                                            "No channels here."
                                        },
                                    )
                                    else -> ChannelColumn(
                                        channelsCategory,
                                        list,
                                        model,
                                        clock,
                                        focus,
                                        stakesOf = { stakesOf(channelsCategory.source, it) },
                                        onFocused = { preview = Tuned(channelsCategory.source, it) },
                                        onPlay = { index ->
                                            if (model.streamUrl(list[index], channelsCategory.source) == null) {
                                                editProblem = "Couldn't make a stream address for this channel."
                                            } else {
                                                editProblem = null
                                                navigator.push(
                                                    Screen.Player(
                                                        channelsCategory.source.id,
                                                        list,
                                                        index,
                                                        onChannel = { focus.moveTo(rowKey(channelsCategory.key, it)) },
                                                    ),
                                                )
                                            }
                                        },
                                        onMenu = { menuFor = channelsCategory to it },
                                        // Double press OK: Favorites on or off.
                                        onDoubleClick = { channel ->
                                            val source = channelsCategory.source
                                            val favorite = channel.id in model.edits(source).favorites
                                            editProblem = applyEdit(model, source) { it.withFavorite(channel.id, !favorite) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(GAP))
                    // Preview, and now and next.
                    PreviewPanel(
                        preview?.takeIf { shownCategory != RAIL_NFL },
                        model,
                        http,
                        clock,
                        stakes = preview?.let { stakesOf(it.source, it.channel) },
                        nfl = if (shownCategory == RAIL_NFL) quickTune.firstOrNull() else null,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    folderMenuFor?.let { category ->
        FolderMenu(
            category,
            categories[category.source.id].orEmpty(),
            model,
            focus,
            onProblem = { editProblem = it },
            onDismiss = { folderMenuFor = null },
        )
    }

    menuFor?.let { (category, channel) ->
        val source = category.source
        val edits = model.edits(source)
        val favorite = channel.id in edits.favorites
        val shown = load?.list.orEmpty()
        val position = shown.indexOfFirst { it.id == channel.id }
        val neighbor = shown.getOrNull(position + 1) ?: shown.getOrNull(position - 1)
        ActionMenu(
            channel.name,
            listOfNotNull(
                MenuAction(if (favorite) "Remove from Favorites" else "Add to Favorites") {
                    if (favorite && category.content == ChannelListContent.Favorites) neighbor?.let { focus.moveTo(rowKey(category.key, it.id)) }
                    editProblem = applyEdit(model, source) { it.withFavorite(channel.id, !favorite) }
                },
                MenuAction("Hide this channel") {
                    neighbor?.let { focus.moveTo(rowKey(category.key, it.id)) }
                    editProblem = applyEdit(model, source) { it.withChannelHidden(channel.id, true) }
                },
                load?.loaded?.list?.channel(channel.id)?.let { sourceChannel ->
                    MenuAction("Edit this channel") { navigator.push(Screen.ChannelEditor(source.id, sourceChannel)) }
                },
            ),
            onDismiss = { menuFor = null },
        )
    }
}

/** Folder actions, from holding OK on a folder in the rail. */
@Composable
private fun FolderMenu(
    category: ChannelsCategory,
    siblings: List<ChannelsCategory>,
    model: AppModel,
    focus: FocusMemory,
    onProblem: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val folder = category.content as? ChannelListContent.Folder ?: return
    ActionMenu(
        category.title,
        listOf(
            MenuAction("Hide this folder") {
                // Its row goes away: focus goes to the next one.
                val position = siblings.indexOfFirst { it.key == category.key }
                val next = siblings.getOrNull(position + 1) ?: siblings.getOrNull(position - 1)
                focus.moveTo(next?.let { railKey(it.key) } ?: editRailKey(category.source))
                onProblem(applyEdit(model, category.source) { it.withFolderHidden(folder.folder.id, true) })
            },
        ),
        onDismiss = onDismiss,
    )
}

/** A category's channels as they load, with the person's edits, or why they couldn't load. */
private class CategoryChannels(val loaded: LoadedChannels?, val list: List<LiveChannel>?, val problem: String?)

@Composable
private fun rememberCategoryChannels(
    model: AppModel,
    source: SourceConfig,
    content: ChannelListContent,
    attempt: Int,
): CategoryChannels {
    val needsWhole = model.needsWholeList(source, content)
    var loaded by remember(source.id, content) { mutableStateOf(model.cachedChannels(source, content)) }
    var problem by remember(source.id, content) { mutableStateOf<String?>(null) }
    LaunchedEffect(source.id, content, attempt, needsWhole) {
        val current = loaded
        if (current != null && (current.isWhole || !needsWhole)) return@LaunchedEffect
        delay(LOAD_AFTER_MS)
        try {
            loaded = model.channels(source, content)
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }
    val edits = model.edits(source)
    val list = remember(loaded, edits, content) {
        loaded?.let { channels ->
            val edited = EditedChannelList(channels.list, edits)
            channels.live(
                when (content) {
                    ChannelListContent.Favorites -> edited.shownFavorites
                    is ChannelListContent.Folder -> edited.shownChannels(content.folder.id)
                },
            )
        }
    }
    return CategoryChannels(loaded, list, problem)
}

/** A category, or an action, in the rail. */
@Composable
private fun RailItem(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    hot: Boolean = false,
    dim: Boolean = false,
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Palette.panel else Color.Transparent,
        onFocused = onFocused,
        onLongClick = onLongClick,
    ) { focused ->
        Row(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Palette.accent else Color.Transparent),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                color = when {
                    hot -> Palette.hot
                    focused || selected -> Color.White
                    dim -> Palette.mute
                    else -> Palette.text
                },
                fontSize = 15.sp,
                fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RailHeader(text: String) {
    Text(
        text.uppercase(),
        color = Palette.dim,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 2.dp),
    )
}

/** Channels or Guide, over the list. */
@Composable
private fun ViewChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) Palette.accent.copy(alpha = 0.22f) else Palette.panel.copy(alpha = 0.6f),
    ) { focused ->
        Text(
            label,
            color = when {
                !enabled -> Palette.dim
                selected || focused -> Color.White
                else -> Palette.mute
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelColumn(
    category: ChannelsCategory,
    list: List<LiveChannel>,
    model: AppModel,
    clock: State<Instant>,
    focus: FocusMemory,
    stakesOf: (LiveChannel) -> GameStakes?,
    onFocused: (LiveChannel) -> Unit,
    onPlay: (Int) -> Unit,
    onMenu: (LiveChannel) -> Unit,
    onDoubleClick: (LiveChannel) -> Unit,
) {
    val numbered = remember(list) { list.any { !it.number.isNullOrBlank() } }
    val listState = rememberLazyListState()
    // Back from the player on another channel: bring it into view so it can take focus.
    LaunchedEffect(list, category.key) {
        val position = list.indexOfFirst { rowKey(category.key, it.id) == focus.key }
        if (position >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == position }) {
            listState.scrollToItem(maxOf(0, position - 2))
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(list, key = { _, channel -> channel.id }) { index, channel ->
            HubChannelRow(
                channel,
                category.source,
                model,
                clock,
                numbered,
                stakes = stakesOf(channel),
                onFocused = { onFocused(channel) },
                onClick = { onPlay(index) },
                onLongClick = { onMenu(channel) },
                onDoubleClick = { onDoubleClick(channel) },
                modifier = Modifier.remembersFocus(focus, rowKey(category.key, channel.id)),
            )
        }
    }
}

/** A channel in the middle list: number, logo, name, and what's on now with how far in it is. */
@Composable
private fun HubChannelRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    clock: State<Instant>,
    numbered: Boolean,
    stakes: GameStakes?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onDoubleClick: (() -> Unit)? = null,
) {
    val guide by rememberGuide(model, source, channel)
    val now = clock.value
    val program = guide?.nowNext(now)?.now
    val tag = GuideStakes.label(stakes)
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        onFocused = onFocused,
        onLongClick = onLongClick,
        onDoubleClick = onDoubleClick,
    ) { focused ->
        Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (numbered) {
                Text(
                    channel.number.orEmpty(),
                    color = if (focused) Palette.accent else Palette.mute,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(38.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Box(
                Modifier
                    .size(width = 54.dp, height = 36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x66060910))
                    .padding(3.dp),
                contentAlignment = Alignment.Center,
            ) {
                ChannelLogo(channel.iconUrl, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        channel.name,
                        color = if (focused) Color.White else Palette.text,
                        fontSize = 15.sp,
                        fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (detail != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(detail, color = Palette.dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    program?.title ?: if (guide == null) " " else "No guide for now",
                    color = Palette.mute,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (program != null) {
                    LiveProgress(program.progress(now).toFloat(), Modifier.padding(top = 3.dp).fillMaxWidth(0.9f))
                }
                if (tag != null) {
                    Text(
                        tag,
                        color = if (stakes?.game?.redZone == true) Palette.hot else Palette.gold,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveProgress(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x2EFFFFFF))) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .clip(RoundedCornerShape(999.dp))
                .background(Palette.accent),
        )
    }
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RecentList(
    rows: List<RecentShown>,
    model: AppModel,
    clock: State<Instant>,
    focus: FocusMemory,
    onFocused: (RecentShown) -> Unit,
    onPlay: (RecentShown) -> Unit,
    onDoubleClick: ((RecentShown) -> Unit)? = null,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(rows, key = { it.key }) { row ->
            HubChannelRow(
                row.channel,
                row.source,
                model,
                clock,
                numbered = false,
                stakes = null,
                detail = row.source.label,
                onFocused = { onFocused(row) },
                onClick = { onPlay(row) },
                onLongClick = {},
                onDoubleClick = onDoubleClick?.let { handler -> { handler(row) } },
                modifier = Modifier.remembersFocus(focus, rowKey(RAIL_RECENT, row.key)),
            )
        }
    }
}

/** The week's games that a source carries, red zone first, then live ones, by what they mean to the followed teams. */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NflList(
    cards: List<FantasyGuideCard>,
    focus: FocusMemory,
    onFocused: (FantasyGuideCard) -> Unit,
    onPlay: (FantasyGuideCard) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(cards, key = { it.game.id }) { card ->
            val game = card.game
            val counts = GuideStakes.counts(GameStakes(game, card.yours.size, card.theirs.size))
            FocusSurface(
                onClick = { onPlay(card) },
                modifier = Modifier.fillMaxWidth().remembersFocus(focus, rowKey(RAIL_NFL, game.id)),
                shape = RoundedCornerShape(12.dp),
                onFocused = { onFocused(card) },
            ) { focused ->
                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        when {
                            game.redZone -> "🔴 RED ZONE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                            game.status == GameStatus.Live -> "● LIVE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                            game.status == GameStatus.Half -> "HALFTIME"
                            else -> "UPCOMING"
                        },
                        color = if (game.redZone) Palette.hot else if (game.isOn) Palette.accent else Palette.mute,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text(
                        FantasyGuide.matchupLine(game),
                        color = if (focused) Color.White else Palette.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        listOfNotNull(counts, FantasyGuide.sourceBadge(card.bestMatch)).joinToString(" · "),
                        color = Palette.accent2,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The focused channel, muted, once the focus has rested on it a moment,
 * and what's on now and next. With the Live NFL category, the top game
 * instead, since its channel is found only when it's played.
 */
@OptIn(UnstableApi::class)
@Composable
private fun PreviewPanel(
    tuned: Tuned?,
    model: AppModel,
    http: OkHttpClient,
    clock: State<Instant>,
    stakes: GameStakes?,
    nfl: FantasyGuideCard?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val playback = remember {
        LivePlayback(
            context,
            http,
            model.trackPreferences,
            handleAudioFocus = false,
            maxVideoHeight = 720,
            disableTextTracks = true,
        )
    }
    DisposableEffect(playback) { onDispose { playback.release() } }
    LifecycleStartEffect(playback) {
        playback.start()
        onStopOrDispose { playback.stop() }
    }
    var playing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tuned?.key) {
        playing = null
        playback.player.stop()
        playback.player.clearMediaItems()
        val target = tuned ?: return@LaunchedEffect
        delay(PREVIEW_AFTER_MS)
        val url = model.streamUrl(target.channel, target.source) ?: return@LaunchedEffect
        playback.setMuted(true)
        playback.play(url, userAgent = target.source.player?.userAgent)
        playing = target.key
    }

    val times = rememberTimeFormatter()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        isFocusable = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        player = playback.player
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            val live = tuned != null && playing == tuned.key && playback.state == LivePlayback.State.Playing
            if (!live) {
                Column(
                    Modifier.fillMaxSize().background(Color(0xF0060910)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    when {
                        nfl != null -> {
                            Text("🏈", fontSize = 30.sp)
                            Text(FantasyGuide.matchupLine(nfl.game), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        tuned != null -> {
                            ChannelLogo(tuned.channel.iconUrl, Modifier.size(width = 120.dp, height = 70.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (playback.state is LivePlayback.State.Failed && playing == tuned.key) "Preview unavailable" else "Preview…",
                                color = Palette.mute,
                                fontSize = 12.sp,
                            )
                        }
                        else -> Text("Pick a channel to preview it", color = Palette.mute, fontSize = 13.sp)
                    }
                }
            } else {
                Row(
                    Modifier.align(Alignment.TopStart).padding(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x99000000))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.hot))
                    Spacer(Modifier.width(5.dp))
                    Text("LIVE · MUTED", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (tuned != null) {
            val guide by rememberGuide(model, tuned.source, tuned.channel)
            val now = clock.value
            val nowNext = guide?.nowNext(now)
            Text(
                listOfNotNull(tuned.channel.number, tuned.channel.name).joinToString("  ·  "),
                color = Palette.mute,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            GuideStakes.label(stakes)?.let { tag ->
                Text(
                    tag,
                    color = if (stakes?.game?.redZone == true) Color.White else Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (stakes?.game?.redZone == true) Palette.hot else Palette.gold)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            val current = nowNext?.now
            if (current != null) {
                Text(current.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${times.format(current.start)} – ${times.format(current.end)}",
                    color = Palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                LiveProgress(current.progress(now).toFloat(), Modifier.fillMaxWidth())
                current.summary?.let {
                    Text(it, color = Color(0xFFB8C4D6), fontSize = 12.sp, lineHeight = 17.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(
                    if (guide == null) "Loading what's on…" else "No guide for this channel right now",
                    color = Palette.mute,
                    fontSize = 14.sp,
                )
            }
            nowNext?.next?.let { next ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NEXT  ", color = Palette.dim, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${times.format(next.start)}  ${next.title}",
                        color = Palette.text,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (nfl != null) {
            Text(
                "Pick a game to watch it on the channel the bridge matched.",
                color = Palette.mute,
                fontSize = 13.sp,
            )
        }
    }
}
