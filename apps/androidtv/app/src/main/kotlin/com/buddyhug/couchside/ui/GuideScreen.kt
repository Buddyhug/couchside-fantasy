package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.DoublePressDetector
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.core.guide.GuideCell
import com.buddyhug.couchside.core.guide.GuideFocus
import com.buddyhug.couchside.core.guide.GuideGrid
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.problemText
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Where the guide starts, under the top bar. */
private val BAR_HEIGHT = 82.dp

/** The strip over the grid: the focused program, and the preview of the channel picked with OK. */
private val PREVIEW_HEIGHT = 116.dp

private val CHANNEL_WIDTH = 190.dp
private val CHANNEL_GAP = 6.dp
private val ROW_HEIGHT = 40.dp
private val ROW_GAP = 5.dp
private val CELL_GAP = 4.dp

/** How much of the timeline shows at once. */
private val SPAN: Duration = Duration.ofMinutes(150)

/** How far Rewind and Fast-forward move along the timeline. */
private val JUMP: Duration = Duration.ofHours(1)

/**
 * The guide: a folder's channels, or a source's favorites, as they were
 * edited, down the side, and their programs along a timeline from the half
 * hour that's on now to [GuideGrid.HOURS] later. The D-pad moves between
 * programs, and the grid moves itself: its cells are as wide as their
 * programs, so Compose's own focus search would wander between rows. The
 * focused program's details show at the top, and OK plays its channel.
 * Channel Up/Down (or Page Up/Down, or the shoulder buttons) page through
 * the channels, and Rewind/Fast-forward jump an hour along the timeline.
 * Channels showing a game, and the game's program cells, are tagged with
 * how many of the followed teams' starters are in it ([GuideStakes]).
 */
private sealed interface GuideCategory {
    val key: String
    val label: String

    data object Recent : GuideCategory {
        override val key = "cat:recent"
        override val label = "Recent"
    }

    data object Favorites : GuideCategory {
        override val key = "cat:favorites"
        override val label = "Favorites"
    }

    data object All : GuideCategory {
        override val key = "cat:all"
        override val label = "All Channels"
    }

    data class Folder(val folder: SourceFolder, override val label: String) : GuideCategory {
        override val key = "cat:folder:${folder.id}"
    }
}

@Composable
fun GuideScreen(
    screen: Screen.Guide,
    model: AppModel,
    fantasy: FantasyModel,
    onPlay: (List<LiveChannel>, Int) -> Unit,
    onSearch: () -> Unit,
    onTab: (HomeTab) -> Unit,
    onClose: () -> Unit,
    /** A channel's past shows. */
    onCatchup: (sourceId: String, channel: LiveChannel) -> Unit = { _, _ -> },
) {
    val fantasyState by fantasy.store.state.collectAsState()
    val background = LocalBackground.current
    PreviewHost(background)
    val watching = LocalWatching.current
    val source = model.source(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val edits = model.edits(source)
    val initialCategory: GuideCategory = remember(screen.content, screen.startAll, edits) {
        if (screen.startAll) {
            GuideCategory.All
        } else {
            when (val c = screen.content) {
                ChannelListContent.Favorites -> GuideCategory.Favorites
                is ChannelListContent.Folder -> GuideCategory.Folder(
                    c.folder,
                    edits.folderNames[c.folder.id] ?: c.folder.name,
                )
            }
        }
    }
    var activeCategory by remember { mutableStateOf(initialCategory) }
    var drawerOpen by remember { mutableStateOf(false) }
    var folders by remember(source.id) { mutableStateOf(model.cachedFolders(source)) }
    val recent = rememberRecent(model)

    LaunchedEffect(source.id) {
        if (folders == null) {
            folders = try {
                model.folders(source)
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    val drawerCategories: List<GuideCategory> = remember(folders, edits) {
        buildList {
            add(GuideCategory.Recent)
            add(GuideCategory.Favorites)
            add(GuideCategory.All)
            val shown = folders?.let { EditedChannelList(ChannelList(it), edits).shownFolders }.orEmpty()
            shown.forEach { f ->
                add(GuideCategory.Folder(SourceFolder(f.id, f.sourceName), f.name))
            }
        }
    }

    val contentForLoad: ChannelListContent? = when (val cat = activeCategory) {
        GuideCategory.Recent -> null
        GuideCategory.Favorites -> ChannelListContent.Favorites
        GuideCategory.All -> null
        is GuideCategory.Folder -> ChannelListContent.Folder(cat.folder)
    }
    val needsWhole = when (activeCategory) {
        GuideCategory.All -> true
        GuideCategory.Recent -> false
        else -> contentForLoad?.let { model.needsWholeList(source, it) } ?: false
    }
    var loaded by remember(activeCategory.key) {
        mutableStateOf(
            when (activeCategory) {
                GuideCategory.Recent -> null
                GuideCategory.All -> model.cachedWholeList(source)
                else -> contentForLoad?.let { model.cachedChannels(source, it) }
            },
        )
    }
    var problem by remember(activeCategory.key) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var playProblem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeCategory.key, attempt, needsWhole) {
        if (activeCategory == GuideCategory.Recent) return@LaunchedEffect
        val current = loaded
        if (current != null && (current.isWhole || !needsWhole)) return@LaunchedEffect
        try {
            loaded = when (activeCategory) {
                GuideCategory.All -> model.wholeList(source)
                else -> contentForLoad?.let { model.channels(source, it) }
            }
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    // Every channel a source has can be tens of thousands, so that list isn't put together on the main thread.
    val all by produceState<List<LiveChannel>?>(null, loaded.takeIf { activeCategory == GuideCategory.All }, edits) {
        val channels = loaded.takeIf { activeCategory == GuideCategory.All }
        value = channels?.let {
            withContext(Dispatchers.Default) {
                val edited = EditedChannelList(it.list, edits)
                it.live(edited.shownFolders.flatMap { folder -> edited.shownChannels(folder.id) }.distinctBy { channel -> channel.id })
            }
        }
    }
    val list: List<LiveChannel>? = if (activeCategory == GuideCategory.All) all else remember(activeCategory, loaded, edits, recent.rows, recent.settled) {
        when (val cat = activeCategory) {
            GuideCategory.Recent -> {
                if (!recent.settled && recent.rows.isEmpty()) null
                else recent.rows.filter { it.source.id == source.id }.map { it.channel }
            }
            GuideCategory.Favorites -> loaded?.let { channels ->
                channels.live(EditedChannelList(channels.list, edits).shownFavorites)
            }
            GuideCategory.All -> null
            is GuideCategory.Folder -> loaded?.let { channels ->
                channels.live(EditedChannelList(channels.list, edits).shownChannels(cat.folder.id))
            }
        }
    }
    val title = activeCategory.label

    // The preview starts on the channel being watched, and stays there until another is picked.
    LaunchedEffect(Unit) {
        if (background != null && background.tuned == null) watching?.liveTuned(model)?.let(background::tune)
    }

    // The grid takes focus as the guide opens, so the bar starts with nothing remembered.
    val barFocus = rememberFocusMemory(if (screen.barFirst) HomeTab.GUIDE.key else null)
    // Opened from the bar: the grid doesn't take focus, so the remote can slide on along the bar.
    var barFirst by remember { mutableStateOf(screen.barFirst) }
    LaunchedEffect(drawerOpen) { if (drawerOpen) barFirst = false }

    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    // Back from the grid goes up to the Guide pill first; Back from the bar leaves the guide.
    val barRequesters = remember { HomeTab.entries.associateWith { FocusRequester() } }
    var gridFocused by remember { mutableStateOf(false) }
    BackHandler(enabled = gridFocused && !drawerOpen) {
        try {
            barRequesters.getValue(HomeTab.GUIDE).requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    Box(
        Modifier
            .fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 24.dp, top = BAR_HEIGHT).onFocusChanged { gridFocused = it.hasFocus }) {
            playProblem?.let { ProblemText(it) }
            val shownProblem = problem
            when {
                shownProblem != null -> {
                    val retry = remember { FocusRequester() }
                    LaunchedEffect(shownProblem, drawerOpen) {
                        if (drawerOpen) return@LaunchedEffect
                        withFrameNanos { }
                        try {
                            retry.requestFocus()
                        } catch (_: IllegalStateException) {
                        }
                    }
                    Message(shownProblem)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ActionButton("Categories", onClick = { drawerOpen = true })
                        ActionButton(
                            "Try again",
                            onClick = {
                                problem = null
                                attempt += 1
                            },
                            modifier = Modifier.focusRequester(retry),
                        )
                    }
                }
                list == null -> Loading()
                list.isEmpty() -> {
                    val openCatsFocus = remember { FocusRequester() }
                    LaunchedEffect(activeCategory.key, drawerOpen) {
                        if (drawerOpen) return@LaunchedEffect
                        withFrameNanos { }
                        try {
                            openCatsFocus.requestFocus()
                        } catch (_: IllegalStateException) {
                        }
                    }
                    Message(
                        when (activeCategory) {
                            GuideCategory.Recent -> "No recent channels yet. Watch a channel and it will appear here."
                            GuideCategory.Favorites -> "No favorites to show. Hold down OK on a channel to add it."
                            else -> "No channels here."
                        },
                    )
                    ActionButton(
                        "Categories",
                        onClick = { drawerOpen = true },
                        modifier = Modifier.focusRequester(openCatsFocus),
                    )
                }
                else -> GuideGridView(
                    screen,
                    model,
                    fantasyState,
                    source,
                    list,
                    title = "$title · ${source.label}",
                    onPlay = { index ->
                        if (model.streamUrl(list[index], source) == null) {
                            playProblem = "Couldn't make a stream address for this channel."
                        } else {
                            playProblem = null
                            onPlay(list, index)
                        }
                    },
                    takeFocus = !drawerOpen && !barFirst,
                    onLeftAtStart = { drawerOpen = true },
                    onUpAtTop = { barFocus.moveTo(HomeTab.GUIDE.key) },
                    onClose = onClose,
                    onCatchup = { onCatchup(source.id, it) },
                )
            }
        }

        if (drawerOpen) {
            GuideCategoriesDrawer(
                categories = drawerCategories,
                activeKey = activeCategory.key,
                onSelect = { picked ->
                    if (picked.key != activeCategory.key) {
                        activeCategory = picked
                        screen.focusKey.value = null
                    }
                    drawerOpen = false
                },
                onDismiss = { drawerOpen = false },
            )
        }

        // Over the categories too, so it's always there.
        TopBar(
            HomeTab.GUIDE,
            model,
            fantasy,
            barFocus,
            onSearch = onSearch,
            onTab = { if (it == HomeTab.GUIDE) drawerOpen = !drawerOpen else onTab(it) },
            requesters = barRequesters,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun GuideCategoriesDrawer(
    categories: List<GuideCategory>,
    activeKey: String,
    onSelect: (GuideCategory) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeIndex = remember(categories, activeKey) {
        categories.indexOfFirst { it.key == activeKey }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (activeIndex - 3).coerceAtLeast(0))
    val activeFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        // Until the list has laid out its rows there's nothing to give focus to.
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index == activeIndex } }.first { it }
        try {
            activeFocus.requestFocus()
        } catch (_: IllegalStateException) {
            // The drawer closed first.
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99121419))
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
    ) {
        Column(
            modifier = Modifier
                .width(276.dp)
                .fillMaxHeight()
                .background(Palette.panel)
                .padding(start = 16.dp, end = 16.dp, top = BAR_HEIGHT + 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Categories", color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp))
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(categories, key = { it.key }) { cat ->
                    val isSelected = cat.key == activeKey
                    FocusSurface(
                        onClick = { onSelect(cat) },
                        modifier = Modifier.fillMaxWidth().then(if (isSelected) Modifier.focusRequester(activeFocus) else Modifier),
                        shape = CircleShape,
                        color = if (isSelected) Palette.selected else Color.Transparent,
                    ) {
                        Text(
                            cat.label,
                            color = RowInk.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The guide grid itself. It takes the focus as it shows only when
 * [takeFocus], so it doesn't pull it out of the categories.
 */
@Composable
private fun GuideGridView(
    screen: Screen.Guide,
    model: AppModel,
    fantasyState: FantasyState,
    source: SourceConfig,
    channels: List<LiveChannel>,
    /** The category and source, at the right over the grid. */
    title: String,
    onPlay: (Int) -> Unit,
    takeFocus: Boolean = true,
    onLeftAtStart: (() -> Unit)? = null,
    onUpAtTop: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onCatchup: (LiveChannel) -> Unit = {},
) {
    val background = LocalBackground.current
    // Two presses of OK close together: the first picked the preview, the second goes live.
    val doublePress = remember { DoublePressDetector() }
    // The program whose menu is open, from holding OK.
    var menuFor by remember { mutableStateOf<Pair<LiveChannel, GuideProgram?>?>(null) }
    // OK went down here and hasn't opened the menu: letting go plays.
    val okDown = remember { booleanArrayOf(false) }
    val span = SPAN
    val zone = remember { ZoneId.systemDefault() }
    val times = rememberTimeFormatter()
    val clock = rememberMinuteClock()
    val now = clock.value
    // Kept, not made again each time the grid redraws: a new Instant, though equal, would
    // make every row on screen redraw on each press of the D-pad.
    val from = remember(now, zone) { GuideGrid.slotStart(now, zone) }
    val numbered = remember(channels) { channels.any { it.number != null } }
    // Where the focus is lives there, and each part of the grid reads the part it shows, so a
    // press on the D-pad redraws the two rows it changes and the details, not the whole grid.
    val place = remember(screen, channels, from, zone) { GridPlace(screen, channels, from, zone, clock) }

    fun move(next: GuideFocus?, sideways: Boolean) {
        next ?: return
        if (sideways) {
            val cells = place.cellsOf(next.row)
            cells.getOrNull(GuideGrid.cellAt(cells, next.time))?.let { cell ->
                screen.viewStart.value = GuideGrid.view(place.viewStart, span, cell, from, zone)
            }
        }
        screen.focusKey.value = channels[next.row].id
        screen.focusTime.value = next.time
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (place.focus.row - 2).coerceAtLeast(0))

    // A page is the rows on screen less one, so the row focused last stays in sight.
    fun pageRows(): Int = (listState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)

    fun jump(by: Duration) = place.focus.let { move(GuideGrid.jump(place.cellsOf(it.row), it, by, from, place.to), sideways = true) }

    fun handle(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        when (event.key) {
            Key.ChannelUp, Key.PageUp, Key.ButtonL1 -> if (down) move(GuideGrid.page(place.focus, -pageRows(), channels.size), sideways = false)
            Key.ChannelDown, Key.PageDown, Key.ButtonR1 -> if (down) move(GuideGrid.page(place.focus, pageRows(), channels.size), sideways = false)
            Key.MediaRewind -> if (down) jump(JUMP.negated())
            Key.MediaFastForward -> if (down) jump(JUMP)
            Key.DirectionLeft -> if (down) {
                place.focus.let {
                    val next = GuideGrid.left(place.cellsOf(it.row), it)
                    when {
                        next != null -> move(next, sideways = true)
                        onLeftAtStart != null -> onLeftAtStart()
                    }
                }
            }
            Key.DirectionRight -> if (down) place.focus.let { move(GuideGrid.right(place.cellsOf(it.row), it), sideways = true) }
            Key.DirectionUp -> if (down) {
                val next = GuideGrid.vertical(place.focus, -1, channels.size)
                when {
                    next != null -> move(next, sideways = false)
                    // A held Up stops at the first channel, and the next press goes to the top bar.
                    event.nativeKeyEvent.repeatCount == 0 -> onUpAtTop?.invoke()
                }
            }
            Key.DirectionDown -> if (down) move(GuideGrid.vertical(place.focus, 1, channels.size), sideways = false)
            // On release, as a click is, so the player doesn't see the press end. Held, it opens the menu.
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (down) {
                if (event.nativeKeyEvent.repeatCount == 0) {
                    okDown[0] = true
                } else if (okDown[0]) {
                    okDown[0] = false
                    menuFor = channels[place.focus.row] to place.focusedCell?.program
                }
            } else if (okDown[0]) {
                okDown[0] = false
                val row = place.focus.row
                if (background == null || doublePress.press(Key.DirectionCenter.keyCode.toInt(), event.nativeKeyEvent.eventTime)) {
                    onPlay(row)
                } else {
                    background.tune(Tuned(source, channels[row]))
                }
            }
            Key.Guide -> if (event.type == KeyEventType.KeyUp && onClose != null) onClose() else return false
            else -> return false
        }
        return true
    }

    val requester = remember { FocusRequester() }
    // Off while the remote is on the top bar, so only one thing on screen is cream. The grid is about to take it as it opens.
    var hasFocus by remember { mutableStateOf(takeFocus) }
    LaunchedEffect(takeFocus) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        try {
            requester.requestFocus()
        } catch (e: IllegalStateException) {
            // Gone before it could take focus.
        }
    }
    // The focused row stays third from the top, where it can.
    LaunchedEffect(place, listState) {
        snapshotFlow { place.focus.row }.collect { listState.scrollToItem((it - 2).coerceAtLeast(0)) }
    }

    val stakes = rememberChannelStakes(rememberGameCards(fantasyState), fantasyState)

    menuFor?.let { (channel, program) ->
        ProgramMenu(
            model,
            source,
            channel,
            program,
            now,
            onWatch = { channels.indexOfFirst { it.id == channel.id }.takeIf { it >= 0 }?.let(onPlay) },
            onCatchup = { onCatchup(channel) },
            onDismiss = { menuFor = null },
        )
    }

    Column(Modifier.fillMaxSize().focusRequester(requester).onFocusChanged { hasFocus = it.isFocused }.focusable().onKeyEvent(::handle)) {
        Row(Modifier.fillMaxWidth().height(PREVIEW_HEIGHT), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            FocusedProgram(place, source, stakes, title, now, times, Modifier.weight(1f))
            if (background != null) {
                PreviewVideo(background, Modifier.height(PREVIEW_HEIGHT - 6.dp)) {
                    val tuned = background.tuned
                    if (tuned != null) {
                        Text(tuned.channel.name, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                        Text("Preview…", color = Palette.mute, fontSize = 11.sp)
                    } else {
                        Text("Press OK on a program to preview its channel", color = Palette.mute, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val timeline = maxWidth - CHANNEL_WIDTH - CHANNEL_GAP
            val minute = timeline / span.toMinutes().toFloat()
            val viewStart = place.viewStart
            Column {
                Ruler(viewStart, span, minute, now, times)
                LazyColumn(
                    state = listState,
                    userScrollEnabled = false,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                ) {
                    itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
                        val focusedTime by remember(place, index) {
                            derivedStateOf { place.focus.takeIf { hasFocus && it.row == index }?.time }
                        }
                        GuideRow(
                            channel,
                            source,
                            model,
                            place,
                            focusedTime = focusedTime,
                            viewStart = viewStart,
                            span = span,
                            minute = minute,
                            now = now,
                            numbered = numbered,
                            times = times,
                            stakes = stakes,
                        )
                    }
                }
            }
            // NOW, as a line down the whole grid, under the ruler's mark.
            if (now >= viewStart && now < viewStart.plus(span)) {
                Box(
                    Modifier
                        .padding(top = 26.dp)
                        .offset(x = CHANNEL_WIDTH + CHANNEL_GAP + minute * minutes(viewStart, now) - 1.dp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Color(0xB3FFFFFF)),
                )
            }
        }
    }
}

/**
 * Where the guide grid's focus is, and the cells of each row it has loaded. The focus itself
 * lives on the screen, so it's where it was after the player.
 */
@Stable
private class GridPlace(
    private val screen: Screen.Guide,
    val channels: List<LiveChannel>,
    val from: Instant,
    val zone: ZoneId,
    clock: State<Instant>,
) {
    val to: Instant = from.plus(Duration.ofHours(GuideGrid.HOURS))

    /** Each channel's cells, as the rows on screen load their programs. */
    val cells = mutableStateMapOf<String, List<GuideCell>>()

    /** The cells of a row with no programs, or none yet. */
    private val blank = GuideGrid.cells(emptyList(), from, to, zone)

    /** The focused row when it was last looked up. It's asked for several times a press, and "All Channels" is a long way to look. */
    private var lastRow = 0

    val focus: GuideFocus by derivedStateOf { GuideFocus(focusedRow(), maxOf(from, screen.focusTime.value ?: clock.value)) }

    val focusedCell: GuideCell? by derivedStateOf {
        val row = cellsOf(focus.row)
        row.getOrNull(GuideGrid.cellAt(row, focus.time))
    }

    val viewStart: Instant by derivedStateOf { maxOf(from, screen.viewStart.value ?: from) }

    fun cellsOf(row: Int): List<GuideCell> = cells[channels[row].id] ?: blank

    private fun focusedRow(): Int {
        val key = screen.focusKey.value ?: return 0
        if (channels.getOrNull(lastRow)?.id != key) lastRow = channels.indexOfFirst { it.id == key }.coerceAtLeast(0)
        return lastRow
    }
}

/** [ProgramDetails] of the program with the focus. */
@Composable
private fun FocusedProgram(
    place: GridPlace,
    source: SourceConfig,
    stakes: ChannelStakes,
    title: String,
    now: Instant,
    times: DateTimeFormatter,
    modifier: Modifier,
) {
    val channel = place.channels[place.focus.row]
    val cell = place.focusedCell
    val here = remember(cell, channel, stakes) {
        cell?.program?.let { GuideStakes.gameFor(it, stakes.games) }?.let { stakes.byGame[it.id] } ?: stakes.on(source, channel)
    }
    ProgramDetails(channel, cell, title, now, times, place.zone, here, modifier)
}

/** The focused program over the grid: its channel and times, title and description. */
@Composable
private fun ProgramDetails(
    channel: LiveChannel,
    cell: GuideCell?,
    place: String,
    now: Instant,
    times: DateTimeFormatter,
    zone: ZoneId,
    stakes: GameStakes?,
    modifier: Modifier,
) {
    val program = cell?.program
    // The same height whatever's in it, so the grid under it stays put.
    Column(modifier.height(92.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(
                    listOfNotNull(channel.number?.ifBlank { null }, channel.name, cell?.let { whenText(it, now, times, zone) }).joinToString(" · "),
                    color = Palette.mute,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StakesPill(stakes)
            }
            Text(
                "$place · Left for categories",
                color = Palette.dim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 24.dp).widthIn(max = 300.dp),
            )
        }
        Text(
            program?.title ?: "No guide data for this time",
            color = if (program != null) Palette.text else Palette.mute,
            fontSize = 25.sp,
            lineHeight = 31.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        program?.summary?.let {
            Text(it, color = Palette.text, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The half hours across the top of the timeline, and the time now on a pill where the line under it starts. */
@Composable
private fun Ruler(viewStart: Instant, span: Duration, minute: Dp, now: Instant, times: DateTimeFormatter) {
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(CHANNEL_WIDTH + CHANNEL_GAP))
        Box(Modifier.fillMaxSize()) {
            val end = viewStart.plus(span)
            val showsNow = now >= viewStart && now < end
            var mark = viewStart
            while (mark < end) {
                // Not under the pill.
                if (!showsNow || minutes(now, mark) !in -11f..14f) {
                    Text(
                        times.format(mark),
                        color = Palette.mute,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.CenterStart).offset(x = minute * minutes(viewStart, mark)),
                    )
                }
                mark = mark.plus(GuideGrid.SLOT)
            }
            if (showsNow) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = minute * minutes(viewStart, now) - NOW_PILL / 2)
                        .width(NOW_PILL)
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(times.format(now), color = Palette.ink, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

private val NOW_PILL = 62.dp

/** One channel: its logo, number and name, then its programs where the timeline shows them. */
@Composable
private fun GuideRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    place: GridPlace,
    focusedTime: Instant?,
    viewStart: Instant,
    span: Duration,
    minute: Dp,
    now: Instant,
    numbered: Boolean,
    times: DateTimeFormatter,
    stakes: ChannelStakes,
) {
    val guide by rememberGuide(model, source, channel)
    val programs = guide?.programs
    val rowCells = remember(programs, place) { GuideGrid.cells(programs.orEmpty(), place.from, place.to, place.zone) }
    SideEffect { if (programs != null && place.cells[channel.id] !== rowCells) place.cells[channel.id] = rowCells }
    val focusedIndex = focusedTime?.let { GuideGrid.cellAt(rowCells, it) } ?: -1
    val channelStakes = remember(stakes, channel) { stakes.on(source, channel) }
    // Which cells are a game that matters, by the guide's words and the game's kickoff: worked out
    // again when the games change, not each time one of them scores.
    val cellGames = remember(rowCells, stakes.slots) {
        rowCells.map { cell -> cell.program?.let { GuideStakes.gameFor(it, stakes.games) }?.id }
    }
    val rowFocused = focusedTime != null

    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(Modifier.width(CHANNEL_WIDTH).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            LogoTile(channel.iconUrl, rowFocused, Modifier.width(66.dp).fillMaxHeight())
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    channel.name,
                    color = Palette.text,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = if (rowFocused) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val counts = GuideStakes.counts(channelStakes)
                val hot = channelStakes?.game?.redZone == true
                val under = listOfNotNull(channel.number?.takeIf { numbered && it.isNotBlank() }, if (hot) "Red zone" else null, counts).joinToString(" · ")
                if (under.isNotEmpty()) {
                    Text(
                        under,
                        color = if (hot) Palette.hot else if (counts != null) Palette.accent else Palette.mute,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(CHANNEL_GAP))
        Box(Modifier.fillMaxSize().clipToBounds()) {
            val viewEnd = viewStart.plus(span)
            rowCells.forEachIndexed { index, cell ->
                if (cell.end <= viewStart || cell.start >= viewEnd) return@forEachIndexed
                val x = minute * minutes(viewStart, cell.start)
                val width = (minute * minutes(cell.start, cell.end) - CELL_GAP).coerceAtLeast(1.dp)
                ProgramCell(
                    cell,
                    focused = index == focusedIndex,
                    stakes = cellGames.getOrNull(index)?.let { stakes.byGame[it] },
                    now = now,
                    times = times,
                    inset = (-x).coerceAtLeast(0.dp),
                    modifier = Modifier
                        .offset(x = x)
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .width(width)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

/** A program in the grid: brighter while it's on, and cream with the remote on it. */
@Composable
private fun ProgramCell(
    cell: GuideCell,
    focused: Boolean,
    stakes: GameStakes?,
    now: Instant,
    times: DateTimeFormatter,
    inset: Dp,
    modifier: Modifier,
) {
    val program = cell.program
    val isLive = program != null && cell.start <= now && now < cell.end
    val fill = when {
        focused -> Palette.cream
        program == null -> Color(0x0DFFFFFF)
        isLive -> Color(0x30FFFFFF)
        else -> Color(0x17FFFFFF)
    }
    CompositionLocalProvider(LocalOnCream provides focused) {
        Row(
            modifier.clip(RoundedCornerShape(10.dp)).background(fill).padding(start = 10.dp + inset, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (program != null) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        program.title,
                        color = RowInk.text,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${times.format(program.start)} – ${times.format(program.end)}",
                        color = RowInk.mute,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StakesPill(stakes)
            }
        }
    }
}

private fun minutes(from: Instant, to: Instant): Float = Duration.between(from, to).seconds / 60f

/**
 * When a program is on: "8:00 PM – 9:30 PM", with the day when it's not
 * today, and how far off it is. A program's own times, not its cell's,
 * which the grid's start or a short gap can move.
 */
private fun whenText(cell: GuideCell, now: Instant, times: DateTimeFormatter, zone: ZoneId): String {
    val start = cell.program?.start ?: cell.start
    val end = cell.program?.end ?: cell.end
    val today = ZonedDateTime.ofInstant(now, zone).toLocalDate()
    val day = ZonedDateTime.ofInstant(start, zone).toLocalDate()
    val dayName = when (day) {
        today -> null
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
    val range = "${times.format(start)} – ${times.format(end)}"
    val status = when {
        // Nothing starts or ends in a stretch without a program.
        cell.program == null -> null
        start <= now && now < end -> "On now, ${length(Duration.between(now, end))} left"
        start > now && Duration.between(now, start) < Duration.ofHours(3) ->
            "In ${length(Duration.between(now, start))}"
        else -> null
    }
    return listOfNotNull(listOfNotNull(dayName, range).joinToString(", "), status).joinToString("  ·  ")
}

/** "45 min", "1 hr" or "2 hr 15 min", rounded up to the minute. */
private fun length(duration: Duration): String {
    val total = (duration.seconds + 59) / 60
    val hours = total / 60
    val minutes = total % 60
    return when {
        hours == 0L -> "$minutes min"
        minutes == 0L -> "$hours hr"
        else -> "$hours hr $minutes min"
    }
}
