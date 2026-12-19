package com.buddyhug.couchside.ui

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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.fantasy.FantasyState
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

/** How much of the timeline shows at once. */
private val SPAN: Duration = Duration.ofHours(2)

/**
 * The guide: a folder's channels, or a source's favorites, as they were
 * edited, down the side, and their programs along a timeline from the half
 * hour that's on now to [GuideGrid.HOURS] later. The D-pad moves between
 * programs, and the grid moves itself: its cells are as wide as their
 * programs, so Compose's own focus search would wander between rows. The
 * focused program's details show at the top, and OK plays its channel.
 */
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
    val content = screen.content
    val needsWhole = model.needsWholeList(source, content)
    var loaded by remember { mutableStateOf(model.cachedChannels(source, content)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var playProblem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt, needsWhole) {
        val current = loaded
        if (current != null && (current.isWhole || !needsWhole)) return@LaunchedEffect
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
    val list = remember(loaded, edits) {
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
    val title = when (content) {
        ChannelListContent.Favorites -> "Favorites"
        is ChannelListContent.Folder -> edits.folderNames[content.folder.id] ?: content.folder.name
    }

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
        Column(Modifier.fillMaxSize().padding(start = 44.dp, end = 44.dp, top = 20.dp, bottom = 18.dp)) {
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
                    "OK Watch  ·  ←/→ Timeline  ·  ↑/↓ Channels",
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
                    LaunchedEffect(shownProblem) {
                        withFrameNanos { }
                        try {
                            retry.requestFocus()
                        } catch (e: IllegalStateException) {
                            // Gone before it could take focus.
                        }
                    }
                    Message(shownProblem)
                    ActionButton(
                        "Try again",
                        onClick = {
                            problem = null
                            attempt += 1
                        },
                        modifier = Modifier.focusRequester(retry),
                    )
                }
                list == null -> Loading()
                list.isEmpty() -> Message(
                    if (content == ChannelListContent.Favorites) {
                        "No favorites to show. Hold down OK on a channel to add it."
                    } else {
                        "No channels here."
                    },
                )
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
                )
            }
        }
    }
}

@Composable
private fun GuideGridView(
    screen: Screen.Guide,
    model: AppModel,
    fantasyState: FantasyState,
    source: SourceConfig,
    channels: List<LiveChannel>,
    onPlay: (Int) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val times = rememberTimeFormatter()
    val now = rememberMinuteClock().value
    val from = GuideGrid.slotStart(now, zone)
    val to = from.plus(Duration.ofHours(GuideGrid.HOURS))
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
                screen.viewStart.value = GuideGrid.view(viewStart(), SPAN, cell, from, zone)
            }
        }
        screen.focusKey.value = channels[next.row].id
        screen.focusTime.value = next.time
    }

    fun handle(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        when (event.key) {
            Key.DirectionLeft -> if (down) focus().let { move(GuideGrid.left(cellsOf(it.row), it), sideways = true) }
            Key.DirectionRight -> if (down) focus().let { move(GuideGrid.right(cellsOf(it.row), it), sideways = true) }
            Key.DirectionUp -> if (down) move(GuideGrid.vertical(focus(), -1, channels.size), sideways = false)
            Key.DirectionDown -> if (down) move(GuideGrid.vertical(focus(), 1, channels.size), sideways = false)
            // On release, as a click is, so the player doesn't see the press end.
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (event.type == KeyEventType.KeyUp) onPlay(focus().row)
            else -> return false
        }
        return true
    }

    val focus = focus()
    val viewStart = viewStart()
    val focusedCells = cellsOf(focus.row)
    val focusedCell = focusedCells.getOrNull(GuideGrid.cellAt(focusedCells, focus.time))

    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        try {
            requester.requestFocus()
        } catch (e: IllegalStateException) {
            // Gone before it could take focus.
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (focus.row - 2).coerceAtLeast(0))
    // The focused row stays third from the top, where it can.
    LaunchedEffect(focus.row) { listState.scrollToItem((focus.row - 2).coerceAtLeast(0)) }

    fun fantasyBadgeFor(channelId: String): Pair<String, Boolean>? {
        val matchup = fantasyState.matchup ?: return null
        val match = fantasyState.matches.firstOrNull { it.channelId == channelId } ?: return null
        val game = fantasyState.game(match.gameId)
        val mine = matchup.me.startersIn(match.gameId).size
        val opp = matchup.opp.startersIn(match.gameId).size
        if (mine == 0 && opp == 0 && game?.redZone != true) return null
        val label = buildString {
            if (game?.redZone == true) append("🔴 RZ ")
            else append("🏈 ")
            if (mine > 0) append("$mine YOURS")
            if (mine > 0 && opp > 0) append(" · ")
            if (opp > 0) append("$opp OPP")
        }.trim()
        return label to (game?.redZone == true)
    }

    Column(Modifier.fillMaxSize().focusRequester(requester).focusable().onKeyEvent(::handle)) {
        ProgramDetails(
            channels[focus.row],
            focusedCell,
            now,
            times,
            zone,
            fantasyBadge = fantasyBadgeFor(channels[focus.row].id),
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val timeline = maxWidth - CHANNEL_WIDTH - CHANNEL_GAP
            val minute = timeline / SPAN.toMinutes().toFloat()
            Column {
                Ruler(viewStart, minute, now, times)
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
                            minute = minute,
                            now = now,
                            numbered = numbered,
                            times = times,
                            fantasyBadge = fantasyBadgeFor(channel.id),
                            onPrograms = { programs[channel.id] = it },
                        )
                    }
                }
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
    fantasyBadge: Pair<String, Boolean>? = null,
) {
    val program = cell?.program
    val isLive = program != null && program.start <= now && now < program.end
    val progress = if (isLive) {
        (minutes(program.start, now) / minutes(program.start, program.end).coerceAtLeast(1f)).coerceIn(0f, 1f)
    } else null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 10.dp)
            .height(126.dp)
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
                    if (fantasyBadge != null) {
                        Text(
                            fantasyBadge.first,
                            color = if (fantasyBadge.second) Color.White else Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (fantasyBadge.second) Palette.hot else Palette.gold)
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
private fun Ruler(viewStart: Instant, minute: Dp, now: Instant, times: DateTimeFormatter) {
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
            val end = viewStart.plus(SPAN)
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
    minute: Dp,
    now: Instant,
    numbered: Boolean,
    times: DateTimeFormatter,
    fantasyBadge: Pair<String, Boolean>? = null,
    onPrograms: (List<GuideProgram>) -> Unit,
) {
    val guide by rememberGuide(model, source, channel)
    val programs = guide?.programs
    LaunchedEffect(programs) { programs?.let(onPrograms) }
    val rowCells = remember(programs, from, to) { GuideGrid.cells(programs.orEmpty(), from, to, zone) }
    val focusedIndex = focusedTime?.let { GuideGrid.cellAt(rowCells, it) } ?: -1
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
                if (fantasyBadge != null) {
                    Text(
                        fantasyBadge.first,
                        color = if (fantasyBadge.second) Palette.hot else Palette.gold,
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
            val viewEnd = viewStart.plus(SPAN)
            rowCells.forEachIndexed { index, cell ->
                if (cell.end <= viewStart || cell.start >= viewEnd) return@forEachIndexed
                val x = minute * minutes(viewStart, cell.start)
                val width = (minute * minutes(cell.start, cell.end) - CELL_GAP).coerceAtLeast(1.dp)
                ProgramCell(
                    cell,
                    focused = index == focusedIndex,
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
    now: Instant,
    times: DateTimeFormatter,
    inset: Dp,
    modifier: Modifier,
) {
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
                color = if (focused) Palette.accent else Color(0x1CFFFFFF),
                shape = shape,
            ),
    ) {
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
