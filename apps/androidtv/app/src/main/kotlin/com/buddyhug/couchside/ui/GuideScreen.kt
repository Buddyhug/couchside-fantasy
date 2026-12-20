package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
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
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val CHANNEL_WIDTH = 264.dp
private val CHANNEL_GAP = 10.dp
private val ROW_HEIGHT = 58.dp
private val ROW_GAP = 8.dp
private val CELL_GAP = 5.dp

/** How much of the timeline shows at once: 3 hours full-screen, 2 hours embedded. */
private val FULLSCREEN_SPAN: Duration = Duration.ofHours(3)
private val EMBEDDED_SPAN: Duration = Duration.ofHours(2)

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
    onClose: () -> Unit,
) {
    val fantasyState by fantasy.store.state.collectAsState()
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

    val list: List<LiveChannel>? = remember(activeCategory, loaded, edits, recent.rows, recent.settled) {
        when (val cat = activeCategory) {
            GuideCategory.Recent -> {
                if (!recent.settled && recent.rows.isEmpty()) null
                else recent.rows.filter { it.source.id == source.id }.map { it.channel }
            }
            GuideCategory.Favorites -> loaded?.let { channels ->
                channels.live(EditedChannelList(channels.list, edits).shownFavorites)
            }
            GuideCategory.All -> loaded?.let { channels ->
                val edited = EditedChannelList(channels.list, edits)
                val allShown = edited.shownFolders.flatMap { edited.shownChannels(it.id) }.distinctBy { it.id }
                channels.live(allShown)
            }
            is GuideCategory.Folder -> loaded?.let { channels ->
                channels.live(EditedChannelList(channels.list, edits).shownChannels(cat.folder.id))
            }
        }
    }
    val title = activeCategory.label

    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Palette.panel.copy(alpha = 0.72f),
                        Color(0xFF060910),
                        Color(0xFF04060A),
                    ),
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x88141B29))
                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.accent))
                    Text(
                        "TV GUIDE  ·  $title  ·  ${source.label}".uppercase(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "◀ Categories  ·  OK Watch  ·  ←/→ Timeline  ·  ↑/↓ Channels  ·  CH± Page",
                    color = Palette.mute,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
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
                        ActionButton("◀ Categories", onClick = { drawerOpen = true })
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
                        "◀ Categories",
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
                    onPlay = { index ->
                        if (model.streamUrl(list[index], source) == null) {
                            playProblem = "Couldn't make a stream address for this channel."
                        } else {
                            playProblem = null
                            onPlay(list, index)
                        }
                    },
                    takeFocus = !drawerOpen,
                    onLeftAtStart = { drawerOpen = true },
                    onClose = onClose,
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
        withFrameNanos { }
        try {
            activeFocus.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99030508))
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
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xF5101826), Color(0xF8070B12)),
                    ),
                )
                .border(1.dp, Color(0x28FFFFFF))
                .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "CATEGORIES",
                    color = Palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                )
                Text(
                    "▶ Hide",
                    color = Palette.mute,
                    fontSize = 11.sp,
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(categories, key = { it.key }) { cat ->
                    val isSelected = cat.key == activeKey
                    val displayLabel = when (cat) {
                        GuideCategory.Recent -> "↺  Recent"
                        GuideCategory.Favorites -> "★  Favorites"
                        GuideCategory.All -> "⊞  All Channels"
                        is GuideCategory.Folder -> cat.label
                    }
                    var focused by remember { mutableStateOf(false) }
                    val shape = RoundedCornerShape(10.dp)
                    Surface(
                        onClick = { onSelect(cat) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (isSelected) Modifier.focusRequester(activeFocus) else Modifier)
                            .onFocusChanged { focused = it.isFocused },
                        shape = ClickableSurfaceDefaults.shape(shape),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isSelected) Palette.accent.copy(alpha = 0.18f) else Color.Transparent,
                            contentColor = if (isSelected) Color.White else Palette.text,
                            focusedContainerColor = Color.White,
                            focusedContentColor = Color.Black,
                            pressedContainerColor = Color.White,
                            pressedContentColor = Color.Black,
                        ),
                        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.02f, pressedScale = 0.99f),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(
                                BorderStroke(1.dp, if (isSelected) Palette.accent.copy(alpha = 0.55f) else Color.Transparent),
                                shape = shape,
                            ),
                            focusedBorder = Border(BorderStroke(2.dp, Palette.accent), shape = shape),
                        ),
                    ) {
                        Text(
                            displayLabel,
                            color = if (focused) Color.Black else if (isSelected) Palette.accent else Palette.text,
                            fontSize = 14.sp,
                            fontWeight = if (focused || isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The guide grid itself. [embedded] when it sits beside Live TV's
 * categories: Left on a row's first program and Up on the first channel
 * then move the focus out of the grid, to the categories and the
 * Channels | Guide switch. The grid takes the focus as it shows only when
 * [takeFocus], so moving through the categories doesn't pull it in.
 */
@Composable
internal fun GuideGridView(
    screen: Screen.Guide,
    model: AppModel,
    fantasyState: FantasyState,
    source: SourceConfig,
    channels: List<LiveChannel>,
    onPlay: (Int) -> Unit,
    embedded: Boolean = false,
    takeFocus: Boolean = true,
    onFocusTaken: () -> Unit = {},
    onLeftAtStart: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    val span = if (embedded) EMBEDDED_SPAN else FULLSCREEN_SPAN
    val focusManager = LocalFocusManager.current
    val zone = remember { ZoneId.systemDefault() }
    val times = rememberTimeFormatter()
    val now = rememberMinuteClock().value
    // Kept, not made again each time the grid redraws: a new Instant, though equal, would
    // make every row on screen redraw on each press of the D-pad.
    val from = remember(now, zone) { GuideGrid.slotStart(now, zone) }
    val to = remember(from) { from.plus(Duration.ofHours(GuideGrid.HOURS)) }
    // Each row's programs, as the rows on screen load them.
    val programs = remember { mutableStateMapOf<String, List<GuideProgram>>() }
    val numbered = remember(channels) { channels.any { it.number != null } }

    fun cellsOf(row: Int): List<GuideCell> =
        GuideGrid.cells(programs[channels[row].id].orEmpty(), from, to, zone)

    // The focus lives on the screen, so it's where it was after the player.
    fun focus(): GuideFocus {
        val row = channels.indexOfFirst { it.id == screen.focusKey.value }.coerceAtLeast(0)
        return GuideFocus(row, maxOf(from, screen.focusTime.value ?: now))
    }
    fun viewStart(): Instant = maxOf(from, screen.viewStart.value ?: from)

    fun move(next: GuideFocus?, sideways: Boolean) {
        next ?: return
        if (sideways) {
            val cells = cellsOf(next.row)
            cells.getOrNull(GuideGrid.cellAt(cells, next.time))?.let { cell ->
                screen.viewStart.value = GuideGrid.view(viewStart(), span, cell, from, zone)
            }
        }
        screen.focusKey.value = channels[next.row].id
        screen.focusTime.value = next.time
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (focus().row - 2).coerceAtLeast(0))

    // A page is the rows on screen less one, so the row focused last stays in sight.
    fun pageRows(): Int = (listState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)

    fun jump(by: Duration) = focus().let { move(GuideGrid.jump(cellsOf(it.row), it, by, from, to), sideways = true) }

    fun handle(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        when (event.key) {
            Key.ChannelUp, Key.PageUp, Key.ButtonL1 -> if (down) move(GuideGrid.page(focus(), -pageRows(), channels.size), sideways = false)
            Key.ChannelDown, Key.PageDown, Key.ButtonR1 -> if (down) move(GuideGrid.page(focus(), pageRows(), channels.size), sideways = false)
            Key.MediaRewind -> if (down) jump(JUMP.negated())
            Key.MediaFastForward -> if (down) jump(JUMP)
            Key.DirectionLeft -> if (down) {
                focus().let {
                    val next = GuideGrid.left(cellsOf(it.row), it)
                    when {
                        next != null -> move(next, sideways = true)
                        onLeftAtStart != null -> onLeftAtStart()
                        embedded -> focusManager.moveFocus(FocusDirection.Left)
                    }
                }
            }
            Key.DirectionRight -> if (down) focus().let { move(GuideGrid.right(cellsOf(it.row), it), sideways = true) }
            Key.DirectionUp -> if (down) {
                val next = GuideGrid.vertical(focus(), -1, channels.size)
                if (next == null && embedded) focusManager.moveFocus(FocusDirection.Up) else move(next, sideways = false)
            }
            Key.DirectionDown -> if (down) move(GuideGrid.vertical(focus(), 1, channels.size), sideways = false)
            // On release, as a click is, so the player doesn't see the press end.
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (event.type == KeyEventType.KeyUp) onPlay(focus().row)
            Key.Guide -> if (event.type == KeyEventType.KeyUp && onClose != null) onClose() else return false
            else -> return false
        }
        return true
    }

    val focus = focus()
    val viewStart = viewStart()
    val focusedCells = cellsOf(focus.row)
    val focusedCell = focusedCells.getOrNull(GuideGrid.cellAt(focusedCells, focus.time))

    val requester = remember { FocusRequester() }
    LaunchedEffect(takeFocus) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos { }
        try {
            requester.requestFocus()
            onFocusTaken()
        } catch (e: IllegalStateException) {
            // Gone before it could take focus.
        }
    }
    // The focused row stays third from the top, where it can.
    LaunchedEffect(focus.row) { listState.scrollToItem((focus.row - 2).coerceAtLeast(0)) }

    // What each of the week's games means to the followed teams, all of them counted.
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

    // The game the bridge matched to a channel on this source that matters most, if any.
    fun channelStakes(channel: LiveChannel): GameStakes? =
        fantasyState.matches
            .filter { FantasyGuide.sourceMatches(it.sourceId, source.kind, source.id) && channel.matchesBridge(it) }
            .mapNotNull { stakesByGame[it.gameId] }
            .maxByOrNull { it.yours * 3 + it.theirs + if (it.game.redZone) 4 else 0 }

    val focusedStakes = focusedCell?.program
        ?.let { GuideStakes.gameFor(it, stakesByGame.values.map(GameStakes::game)) }
        ?.let { stakesByGame[it.id] }
        ?: channelStakes(channels[focus.row])

    Column(Modifier.fillMaxSize().focusRequester(requester).focusable().onKeyEvent(::handle)) {
        ProgramDetails(
            channels[focus.row],
            focusedCell,
            now,
            times,
            zone,
            stakes = focusedStakes,
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val timeline = maxWidth - CHANNEL_WIDTH - CHANNEL_GAP
            val minute = timeline / span.toMinutes().toFloat()
            Column {
                Ruler(viewStart, span, minute, now, times)
                LazyColumn(
                    state = listState,
                    userScrollEnabled = false,
                    contentPadding = PaddingValues(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                ) {
                    itemsIndexed(channels, key = { _, channel -> channel.id }) { index, channel ->
                        GuideRow(
                            channel,
                            source,
                            model,
                            from = from,
                            to = to,
                            zone = zone,
                            focusedTime = if (index == focus.row) focus.time else null,
                            viewStart = viewStart,
                            span = span,
                            minute = minute,
                            now = now,
                            numbered = numbered,
                            times = times,
                            channelStakes = channelStakes(channel),
                            stakesByGame = stakesByGame,
                            onPrograms = { programs[channel.id] = it },
                        )
                    }
                }
            }
            // NOW, as a line down the whole grid, under the ruler's mark.
            if (now >= viewStart && now < viewStart.plus(span)) {
                Box(
                    Modifier
                        .padding(top = 30.dp)
                        .offset(x = CHANNEL_WIDTH + CHANNEL_GAP + minute * minutes(viewStart, now) - 1.dp)
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Palette.accent.copy(alpha = 0.55f)),
                )
            }
        }
    }
}

/** The focused program's channel, title, times and description in a Chillio frosted-glass hero card. */
@Composable
private fun ProgramDetails(
    channel: LiveChannel,
    cell: GuideCell?,
    now: Instant,
    times: DateTimeFormatter,
    zone: ZoneId,
    stakes: GameStakes? = null,
) {
    val program = cell?.program
    val stakesLabel = GuideStakes.label(stakes)
    val hot = stakes?.game?.redZone == true
    val isLive = program != null && program.start <= now && now < program.end
    val progress = if (isLive) {
        (minutes(program.start, now) / minutes(program.start, program.end).coerceAtLeast(1f)).coerceIn(0f, 1f)
    } else null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 8.dp)
            .height(106.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Palette.accent.copy(alpha = 0.16f),
                        Palette.panel.copy(alpha = 0.90f),
                        Color(0xCC0D1320),
                    ),
                ),
            )
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 76.dp, height = 56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x990A0E16))
                    .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(14.dp))
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                ChannelLogo(channel.iconUrl, Modifier.fillMaxSize())
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isLive) {
                        Text(
                            "● LIVE",
                            color = Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Palette.accent)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        listOfNotNull(channel.number, channel.name).joinToString("  ·  "),
                        color = Palette.mute,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (cell != null) {
                        Text("·", color = Palette.dim, fontSize = 13.sp)
                        Text(whenText(cell, now, times, zone), color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    if (stakesLabel != null) {
                        Text(
                            stakesLabel,
                            color = if (hot) Color.White else Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (hot) Palette.hot else Palette.gold)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    program?.title ?: "No guide data for this time",
                    color = if (program != null) Color.White else Palette.mute,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                program?.summary?.let {
                    Text(it, color = Color(0xFFB8C4D6), fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (progress != null) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .fillMaxWidth(0.45f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x2EFFFFFF)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Palette.accent),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The half hours across the top of the timeline, and a glowing mark at NOW.
 */
@Composable
private fun Ruler(viewStart: Instant, span: Duration, minute: Dp, now: Instant, times: DateTimeFormatter) {
    Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(CHANNEL_WIDTH)
                .padding(start = 10.dp),
        ) {
            Text(
                "NOW  ${times.format(now)}",
                color = Palette.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
        }
        Spacer(Modifier.width(CHANNEL_GAP))
        Box(Modifier.fillMaxSize().clipToBounds()) {
            var mark = viewStart
            val end = viewStart.plus(span)
            while (mark < end) {
                Text(
                    times.format(mark),
                    color = Palette.mute,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = minute * minutes(viewStart, mark))
                        .padding(start = 6.dp),
                )
                mark = mark.plus(GuideGrid.SLOT)
            }
            if (now >= viewStart && now < end) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = minute * minutes(viewStart, now) - 2.dp)
                        .width(4.dp)
                        .height(9.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Palette.accent),
                )
            }
        }
    }
}

/** One channel: its logo, number and name, then its programs where the timeline shows them. */
@Composable
private fun GuideRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    from: Instant,
    to: Instant,
    zone: ZoneId,
    focusedTime: Instant?,
    viewStart: Instant,
    span: Duration,
    minute: Dp,
    now: Instant,
    numbered: Boolean,
    times: DateTimeFormatter,
    channelStakes: GameStakes?,
    stakesByGame: Map<String, GameStakes>,
    onPrograms: (List<GuideProgram>) -> Unit,
) {
    val guide by rememberGuide(model, source, channel)
    val programs = guide?.programs
    LaunchedEffect(programs) { programs?.let(onPrograms) }
    val rowCells = remember(programs, from, to) { GuideGrid.cells(programs.orEmpty(), from, to, zone) }
    val focusedIndex = focusedTime?.let { GuideGrid.cellAt(rowCells, it) } ?: -1
    // Which cells are a game that matters, by the guide's words and the game's kickoff.
    val cellStakes = remember(rowCells, stakesByGame) {
        val games = stakesByGame.values.map(GameStakes::game)
        rowCells.map { cell -> cell.program?.let { GuideStakes.gameFor(it, games) }?.let { stakesByGame[it.id] } }
    }
    val channelLabel = GuideStakes.label(channelStakes)
    val shape = RoundedCornerShape(14.dp)
    val rowFocused = focusedTime != null

    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(
            Modifier
                .width(CHANNEL_WIDTH)
                .fillMaxHeight()
                .clip(shape)
                .background(if (rowFocused) Palette.panelFocused else Palette.panel.copy(alpha = 0.82f))
                .border(
                    width = if (rowFocused) 1.5.dp else 1.dp,
                    color = if (rowFocused) Palette.accent.copy(alpha = 0.85f) else Color(0x1CFFFFFF),
                    shape = shape,
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (rowFocused) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Palette.accent),
                )
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .size(width = 50.dp, height = 36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x66060910))
                    .padding(3.dp),
                contentAlignment = Alignment.Center,
            ) {
                ChannelLogo(channel.iconUrl, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                if (numbered && !channel.number.isNullOrBlank()) {
                    Text(channel.number.orEmpty(), color = if (rowFocused) Palette.accent else Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Text(
                    channel.name,
                    color = if (rowFocused) Color.White else Palette.text,
                    fontSize = 14.sp,
                    fontWeight = if (rowFocused) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channelLabel != null) {
                    Text(
                        channelLabel,
                        color = if (channelStakes?.game?.redZone == true) Palette.hot else Palette.gold,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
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
                    stakes = cellStakes.getOrNull(index),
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

/**
 * A program cell in the Chillio frosted-glass grid, with glowing focus border and live progress bar.
 */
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
    val stakesLabel = GuideStakes.label(stakes)
    val tint = if (stakes?.game?.redZone == true) Palette.hot else Palette.gold
    val shape = RoundedCornerShape(12.dp)
    val program = cell.program
    val isLive = program != null && cell.start <= now && now < cell.end
    val bgColor = when {
        focused -> Palette.panelFocused
        program == null -> Color(0x220E121A)
        isLive -> Palette.panel.copy(alpha = 0.94f)
        else -> Palette.panel.copy(alpha = 0.72f)
    }
    Box(
        modifier
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = when {
                    focused -> Palette.accent
                    stakesLabel != null -> tint.copy(alpha = 0.55f)
                    else -> Color(0x1CFFFFFF)
                },
                shape = shape,
            ),
    ) {
        if (stakesLabel != null) {
            // A game with the followed teams' players in it: a stripe down its start.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = inset)
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(tint),
            )
        }
        if (program != null) {
            Column(Modifier.align(Alignment.CenterStart).padding(start = 12.dp + inset, end = 8.dp)) {
                Text(
                    program.title,
                    color = if (focused) Color.White else Palette.text,
                    fontSize = 14.sp,
                    fontWeight = if (focused || isLive) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isLive) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.accent))
                    }
                    Text(
                        times.format(program.start),
                        color = if (focused) Palette.accent else Palette.mute,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                    if (stakesLabel != null) {
                        Text(
                            stakesLabel,
                            color = tint,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (isLive) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth((minutes(cell.start, now) / minutes(cell.start, cell.end).coerceAtLeast(1f)).coerceIn(0f, 1f))
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Palette.accent),
                )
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
