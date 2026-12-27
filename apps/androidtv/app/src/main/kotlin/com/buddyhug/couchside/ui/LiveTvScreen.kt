package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.problemText
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.time.Instant

private const val RAIL_RECENT = "recent"
private const val RAIL_NFL = "nfl"

/** While the rail is scrolled, only the folder it stops on loads. */
private const val LOAD_AFTER_MS = 200L

private val RAIL_WIDTH = 176.dp
private val LIST_WIDTH = 424.dp
private val GAP = 16.dp

private fun railKey(category: String) = "rail:$category"

private fun rowKey(category: String, id: String) = "row:$category:$id"

private fun channelsKey(source: SourceConfig, content: ChannelListContent): String = when (content) {
    ChannelListContent.Favorites -> "fav:${source.id}"
    is ChannelListContent.Folder -> "folder:${source.id}:${content.folder.id}"
}

private fun headerKey(source: SourceConfig) = "rail-header:${source.id}"

private fun editRailKey(source: SourceConfig) = "rail:edit:${source.id}"

private fun retryRailKey(source: SourceConfig) = "rail:retry:${source.id}"

/** One of a source's folders, or its favorites, in the rail. */
private class ChannelsCategory(val source: SourceConfig, val content: ChannelListContent, val title: String) {
    val key: String = channelsKey(source, content)
}

/**
 * Live TV, as one screen in the manner of TV-guide apps such as AnyTV and
 * TiviMate: categories down the left (Recent, Live NFL, and each
 * source's Favorites and folders), the focused category's channels in the
 * middle with what's on now, and on the right a muted live preview of the
 * selected channel with now and next. OK previews, then expands. Holding OK on a
 * channel opens its menu (favorite, hide, edit, the full guide), and on a
 * folder, the folder's.
 */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LiveTvHub(
    model: AppModel,
    fantasyState: FantasyState?,
    navigator: Navigator,
    http: OkHttpClient,
    focus: FocusMemory,
    tabKeys: Set<String>,
    fallbackKey: String,
) {
    if (model.sources.isEmpty()) {
        EmptyState("Every source is off for ${model.profiles.active.name}. Turn one on in Settings, Sources & Channels.")
        return
    }
    val uiScope = rememberCoroutineScope()
    val background = LocalBackground.current ?: error("No background player")
    val watching = LocalWatching.current
    PreviewHost(background)
    // Sliding across the top bar shows this page without starting any video: that waits for focus to come down into it.
    // Derived, as is all this page reads of the focus: it changes with every press, and the whole page would compose again.
    val inPage by remember(focus, tabKeys) { derivedStateOf { focus.key !in tabKeys } }
    // The preview starts on the channel being watched, and stays there until another is picked.
    LaunchedEffect(inPage) {
        if (inPage && background.tuned == null) watching?.liveTuned(model)?.let(background::tune)
    }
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

    LaunchedEffect(model.sources, attempt, model.channelChanges) {
        for (source in model.sources) {
            if (problems.containsKey(source.id)) continue
            launch {
                try {
                    folders[source.id] = model.folders(source)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!folders.containsKey(source.id)) problems[source.id] = problemText(e)
                }
            }
        }
    }

    // Each source's categories, as its edits show them.
    val categories: Map<String, List<ChannelsCategory>> by remember(model, folders) {
        derivedStateOf {
            model.sources.associate { source ->
                val edits = model.edits(source)
                val shown = folders[source.id]?.let { EditedChannelList(ChannelList(it), edits).shownFolders }
                source.id to buildList {
                    if (shown != null && edits.favorites.isNotEmpty() && source.kind != SourceKind.APP) {
                        add(ChannelsCategory(source, ChannelListContent.Favorites, "Favorites"))
                    }
                    shown?.forEach { folder: EditedFolder ->
                        add(ChannelsCategory(source, ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName)), folder.name))
                    }
                }
            }
        }
    }
    val allCategories = remember(categories) { categories.values.flatten() }

    val cards = if (IPTV_ONLY || fantasyState == null) emptyList() else rememberGameCards(fantasyState)
    val quickTune = remember(cards) {
        cards.filter { it.matches.isNotEmpty() && it.game.status != GameStatus.Final }
            .sortedWith(compareByDescending<FantasyGuideCard> { it.game.redZone }.thenByDescending { it.game.isOn })
            .take(12)
    }
    val cardsByGame = remember(cards) { cards.associateBy { it.game.id } }
    val stakes = if (IPTV_ONLY || fantasyState == null) ChannelStakes.Empty else rememberChannelStakes(cards, fantasyState)

    val showsRecent = recent.rows.isNotEmpty()
    val showsNfl = quickTune.isNotEmpty()
    val railCategoryKeys = remember(showsRecent, showsNfl, allCategories) {
        buildSet {
            if (showsRecent) add(RAIL_RECENT)
            if (showsNfl) add(RAIL_NFL)
            allCategories.forEach { add(it.key) }
        }
    }
    val collapsed = model.profiles.active.collapsedLiveSources
    val railState = rememberLazyListState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    // A fold affects the sidebar only. Keep the chosen channel list, even while its folder is folded away.
    val shownCategory = selected?.takeIf { it in railCategoryKeys } ?: when {
        showsRecent -> RAIL_RECENT
        showsNfl -> RAIL_NFL
        else -> allCategories.firstOrNull { it.source.id !in collapsed }?.key
    }
    var preview by remember { mutableStateOf<Tuned?>(null) }
    var menuFor by remember { mutableStateOf<Pair<ChannelsCategory, LiveChannel>?>(null) }
    var folderMenuFor by remember { mutableStateOf<ChannelsCategory?>(null) }
    fun openFullGuide(category: ChannelsCategory) {
        navigator.push(
            Screen.Guide(category.source.id, category.content).also {
                it.focusKey.value = preview?.takeIf { t -> t.source.id == category.source.id }?.channel?.id
            },
        )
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

    val settled = recent.settled && model.sources.all { folders.containsKey(it.id) || problems.containsKey(it.id) }
    val firstRailKey = when {
        showsRecent -> railKey(RAIL_RECENT)
        showsNfl -> railKey(RAIL_NFL)
        else -> model.sources.firstOrNull()?.let(::headerKey) ?: fallbackKey
    }
    FocusFallback(focus, firstRailKey, settled) { key ->
        key in tabKeys ||
            (showsRecent && key == railKey(RAIL_RECENT)) ||
            (showsNfl && key == railKey(RAIL_NFL)) ||
            model.sources.any { source ->
                when {
                    key == headerKey(source) -> true
                    source.id in collapsed -> false
                    key == editRailKey(source) -> !folders[source.id].isNullOrEmpty()
                    key == retryRailKey(source) -> problems.containsKey(source.id)
                    else -> categories[source.id].orEmpty().any { railKey(it.key) == key }
                }
            } ||
            when (shownCategory) {
                RAIL_RECENT -> recent.rows.any { rowKey(RAIL_RECENT, it.key) == key }
                RAIL_NFL -> quickTune.any { rowKey(RAIL_NFL, it.game.id) == key }
                else -> load?.list?.any { rowKey(shownCategory.orEmpty(), it.id) == key } == true
            }
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(bottom = 18.dp)
            .sidewaysStaysInside()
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
            state = railState,
            modifier = Modifier.width(RAIL_WIDTH).fillMaxHeight().focusRestorer(),
            contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (recent.rows.isNotEmpty()) {
                item(key = railKey(RAIL_RECENT)) {
                    RailItem(
                        "Recent",
                        RECENT_ICON,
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
                        "Live NFL",
                        FOOTBALL_ICON,
                        selected = shownCategory == RAIL_NFL,
                        hot = quickTune.any { it.game.redZone },
                        onFocused = { selected = RAIL_NFL },
                        onClick = { selected = RAIL_NFL },
                        modifier = Modifier.remembersFocus(focus, railKey(RAIL_NFL)),
                    )
                }
            }
            for (source in model.sources) {
                val header = headerKey(source)
                val folded = source.id in collapsed
                item(key = header) {
                    RailHeader(source.label, folded, Modifier.remembersFocus(focus, header)) {
                        model.toggleLiveSource(source.id)
                    }
                }
                if (folded) continue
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
                                RECENT_ICON,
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
                        itemsIndexed(sourceCategories, key = { _, item -> railKey(item.key) }) { index, category ->
                            val key = railKey(category.key)
                            RailItem(
                                category.title,
                                if (category.content == ChannelListContent.Favorites) STAR_ICON else FOLDER_ICON,
                                selected = shownCategory == category.key,
                                onFocused = { selected = category.key },
                                onClick = { selected = category.key },
                                onLongClick = (category.content as? ChannelListContent.Folder)?.let { { folderMenuFor = category } },
                                modifier = Modifier.railChild(focus, railState, header, key, index),
                            )
                        }
                        item(key = editRailKey(source)) {
                            RailItem(
                                "Edit folders",
                                PENCIL_ICON,
                                selected = false,
                                dim = true,
                                onClick = { navigator.push(Screen.SourceEditor(source.id)) },
                                modifier = Modifier.railChild(focus, railState, header, editRailKey(source), sourceCategories.size),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.width(GAP))

        Column(Modifier.fillMaxSize()) {
            editProblem?.let { ProblemText(it) }
            Row(Modifier.fillMaxSize()) {
                // Channels.
                Box(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
                    when (shownCategory) {
                        null -> when {
                            model.sources.all { it.id in collapsed } -> Message("Press OK on a provider to show its folders.")
                            !settled -> Loading()
                            else -> Message("No live folders available. Check your sources or edit folders.")
                        }
                        RAIL_RECENT -> RecentList(
                            recent.rows,
                            model,
                            clock,
                            focus,
                            onFocused = {
                                selected = RAIL_RECENT
                                preview = Tuned(it.source, it.channel)
                            },
                            onPick = { row ->
                                background.pick(row.source, recentPlayer(row, recent.rows), watching, navigator::push)
                            },
                            // Hold OK: Favorites on or off.
                            onHold = { row ->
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
                                    val found = model.resolveFirst(card.matches)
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
                                    stakes,
                                    onFocused = {
                                        // Stay here when Recent or Favorites appears above, as after a first channel.
                                        selected = channelsCategory.key
                                        preview = Tuned(channelsCategory.source, it)
                                    },
                                    onPick = { index ->
                                        if (model.streamUrl(list[index], channelsCategory.source) == null) {
                                            editProblem = "Couldn't make a stream address for this channel."
                                        } else {
                                            editProblem = null
                                            val route = Screen.Player(
                                                channelsCategory.source.id, list, index,
                                                onChannel = { focus.moveTo(rowKey(channelsCategory.key, it)) },
                                            )
                                            background.pick(channelsCategory.source, route, watching, navigator::push)
                                        }
                                    },
                                    onMenu = { menuFor = channelsCategory to it },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(GAP))
                // Preview, and now and next.
                val pinned = background.tuned
                val pinnedStakes = remember(pinned, stakes) { pinned?.let { stakes.on(it.source, it.channel) } }
                PreviewPanel(
                    pinned?.takeIf { shownCategory != RAIL_NFL },
                    background,
                    model,
                    clock,
                    stakes = pinnedStakes,
                    card = pinnedStakes?.let { cardsByGame[it.game.id] },
                    nfl = if (shownCategory == RAIL_NFL) quickTune.firstOrNull() else null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    folderMenuFor?.let { category ->
        FolderMenu(
            category,
            categories[category.source.id].orEmpty(),
            model,
            focus,
            onGuide = { openFullGuide(category) },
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
                MenuAction("Show in the guide") { openFullGuide(category) },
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
    onGuide: () -> Unit,
    onProblem: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val folder = category.content as? ChannelListContent.Folder ?: return
    ActionMenu(
        category.title,
        listOf(
            MenuAction("Show in the guide") { onGuide() },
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
    val load = rememberChannels(model, source, content, attempt, rest = LOAD_AFTER_MS)
    val loaded = load.channels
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
    return CategoryChannels(loaded, list, load.problem)
}

/** Left jumps to the provider even when its header is hundreds of rows above the composed window. */
@Composable
private fun Modifier.railChild(
    focus: FocusMemory,
    state: LazyListState,
    header: String,
    key: String,
    childIndex: Int,
): Modifier = remembersFocus(focus, key).onPreviewKeyEvent { event ->
    if (event.key != Key.DirectionLeft) return@onPreviewKeyEvent false
    if (event.type == KeyEventType.KeyDown) {
        val row = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@onPreviewKeyEvent false
        val headerIndex = row.index - childIndex - 1
        if (headerIndex < state.firstVisibleItemIndex) state.requestScrollToItem(headerIndex.coerceAtLeast(0))
        focus.moveTo(header)
    }
    true
}

/** A category, or an action, in the rail. */
@Composable
private fun RailItem(
    title: String,
    icon: String,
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
        shape = CircleShape,
        color = if (selected) Palette.selected else Color.Transparent,
        onFocused = onFocused,
        onLongClick = onLongClick,
    ) {
        val color = when {
            hot -> RowInk.hot
            dim -> RowInk.mute
            else -> RowInk.text
        }
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            LineIcon(icon, 14.dp, color)
            Text(title, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private const val RECENT_ICON = "M4 5v5h5M4.6 10a8 8 0 1 1-.5 4M12 8v4l3 2"
private const val STAR_ICON = "M12 3.5l2.6 5.4 5.9.8-4.3 4.1 1 5.9-5.2-2.8-5.2 2.8 1-5.9L3.5 9.7l5.9-.8z"
private const val FOLDER_ICON = "M3 7a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
private const val PENCIL_ICON = "M4 20l1-4.5L16.5 4l3.5 3.5L8.5 19z"
private const val FOOTBALL_ICON = "M4 20C3 11 11 3 20 4c1 9-7 17-16 16zM9 15l6-6M10.5 11l2.5 2.5"

@Composable
private fun RailHeader(text: String, folded: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().semantics {
            role = Role.Button
            stateDescription = if (folded) "Collapsed" else "Expanded"
        },
        shape = CircleShape,
        color = Color.Transparent,
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text, color = RowInk.mute, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            LineIcon(if (folded) "M9 5l7 7-7 7" else "M5 9l7 7 7-7", 15.dp, RowInk.text)
        }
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
    stakes: ChannelStakes,
    onFocused: (LiveChannel) -> Unit,
    onPick: (Int) -> Unit,
    onMenu: (LiveChannel) -> Unit,
) {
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
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        itemsIndexed(list, key = { _, channel -> channel.id }) { index, channel ->
            HubChannelRow(
                channel,
                category.source,
                model,
                clock,
                stakes = remember(stakes, category, channel) { stakes.on(category.source, channel) },
                onFocused = { onFocused(channel) },
                onClick = { onPick(index) },
                onLongClick = { onMenu(channel) },
                modifier = Modifier.remembersFocus(focus, rowKey(category.key, channel.id)),
            )
        }
    }
}

/** A channel in the middle list: its logo on a tile, then what's on now, how far in it is, and the channel's name. */
@Composable
private fun HubChannelRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    clock: State<Instant>,
    stakes: GameStakes?,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val guide by rememberGuide(model, source, channel)
    val times = rememberTimeFormatter()
    val now = clock.value
    val program = guide?.nowNext(now)?.now
    val name = listOfNotNull(channel.number?.ifBlank { null }, channel.name, detail).joinToString(" · ")
    val shape = RoundedCornerShape(10.dp)
    // The tile and the card are apart, so each shows the focus its own way.
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = Color.Transparent,
        focusedColor = Color.Transparent,
        ring = false,
        onFocused = onFocused,
        onLongClick = onLongClick,
    ) { focused ->
        Row(Modifier.fillMaxWidth().height(43.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            LogoTile(channel.iconUrl, focused, Modifier.width(70.dp).fillMaxHeight())
            CompositionLocalProvider(LocalOnCream provides focused) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(if (focused) Palette.cream else Palette.card, shape)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            // The name takes the first line until the guide is in, or when there's none.
                            program?.title ?: channel.name,
                            color = RowInk.text,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                program != null -> name
                                guide == null -> " "
                                else -> "No guide for now"
                            },
                            color = RowInk.mute,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StakesPill(stakes)
                    if (program != null) {
                        Column(Modifier.width(100.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "${times.format(program.start)} – ${times.format(program.end)}",
                                color = RowInk.mute,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                maxLines = 1,
                            )
                            LiveProgress(program.progress(now).toFloat(), Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

/** A channel's logo on a dark tile, with a cream ring while the remote is on its row. */
@Composable
internal fun LogoTile(url: String?, focused: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .background(Color(0x8C11141B), shape)
            .then(if (focused) Modifier.border(2.dp, Palette.cream, shape) else Modifier)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        ChannelLogo(url, Modifier.fillMaxSize())
    }
}

/** How many of the followed teams' players are in the game on this channel, red in the red zone. */
@Composable
internal fun StakesPill(stakes: GameStakes?, modifier: Modifier = Modifier) {
    if (stakes == null || !stakes.matters) return
    val hot = stakes.game.redZone
    Text(
        listOfNotNull(if (hot) "Red zone" else null, GuideStakes.counts(stakes)).joinToString(" · "),
        color = Color.White,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .background(if (hot) Color(0xFFB4173A) else Color(0xFF0F6B47), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun LiveProgress(progress: Float, modifier: Modifier = Modifier) {
    Spacer(modifier.height(3.dp).bar(progress, RowInk.line, RowInk.text))
}

@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RecentList(
    rows: List<RecentShown>,
    model: AppModel,
    clock: State<Instant>,
    focus: FocusMemory,
    onFocused: (RecentShown) -> Unit,
    onPick: (RecentShown) -> Unit,
    onHold: (RecentShown) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().focusRestorer(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        items(rows, key = { it.key }) { row ->
            HubChannelRow(
                row.channel,
                row.source,
                model,
                clock,
                stakes = null,
                detail = row.source.label,
                onFocused = { onFocused(row) },
                onClick = { onPick(row) },
                onLongClick = { onHold(row) },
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
        verticalArrangement = Arrangement.spacedBy(5.dp),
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
                            game.redZone -> "Red zone · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                            game.status == GameStatus.Live -> "Live · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                            game.status == GameStatus.Half -> "Halftime"
                            else -> "Later"
                        },
                        color = if (game.redZone) RowInk.hot else if (game.isOn) RowInk.accent else RowInk.mute,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        FantasyGuide.matchupLine(game),
                        color = RowInk.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        listOfNotNull(counts, FantasyGuide.sourceBadge(card.bestMatch)).joinToString(" · "),
                        color = RowInk.mute,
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
@Composable
private fun PreviewPanel(
    tuned: Tuned?,
    background: BackgroundPlayer,
    model: AppModel,
    clock: State<Instant>,
    stakes: GameStakes?,
    card: FantasyGuideCard?,
    nfl: FantasyGuideCard?,
    modifier: Modifier = Modifier,
) {
    val times = rememberTimeFormatter()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PreviewVideo(background, Modifier.fillMaxWidth()) {
            when {
                nfl != null -> {
                    Text("🏈", fontSize = 30.sp)
                    Text(FantasyGuide.matchupLine(nfl.game), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                tuned != null -> {
                    ChannelLogo(tuned.channel.iconUrl, Modifier.size(width = 120.dp, height = 70.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (background.playback?.state is LivePlayback.State.Failed && background.playingKey == tuned.key) "Preview unavailable" else "Preview…",
                        color = Palette.mute,
                        fontSize = 12.sp,
                    )
                }
                else -> Text("Press OK on a channel to preview it", color = Palette.mute, fontSize = 13.sp)
            }
        }
        if (nfl == null) {
            Text(
                if (tuned == null) "OK to preview" else "OK on this channel for full screen · Hold Back to return",
                color = Palette.dim,
                fontSize = 11.sp,
            )
        }

        if (tuned != null) {
            val guide by rememberGuide(model, tuned.source, tuned.channel)
            val now = clock.value
            val nowNext = guide?.nowNext(now)
            val current = nowNext?.now
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    listOfNotNull(
                        tuned.channel.name,
                        current?.let { "${times.format(it.start)} – ${times.format(it.end)}" },
                    ).joinToString(" · "),
                    color = Palette.mute,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (current != null) {
                    Text(current.title, color = Palette.text, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    current.summary?.let {
                        Text(it, color = Palette.text, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(
                        if (guide == null) "Loading what's on…" else "No guide for this channel right now",
                        color = Palette.mute,
                        fontSize = 13.sp,
                    )
                }
            }
            if (card != null && card.yours.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        if (stakes?.game?.redZone == true) "Your players here · red zone" else "Your players here",
                        color = if (stakes?.game?.redZone == true) Palette.hot else Palette.mute,
                        fontSize = 11.sp,
                    )
                    card.yours.take(4).forEach { (player) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(player.name, color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(FantasyText.points(player.points), color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            nowNext?.next?.let { next ->
                Column {
                    Text("Next at ${times.format(next.start)}", color = Palette.mute, fontSize = 11.sp, lineHeight = 14.sp)
                    Text(next.title, color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
