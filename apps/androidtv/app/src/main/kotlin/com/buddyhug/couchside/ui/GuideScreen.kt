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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.buddyhug.couchside.core.guide.GuideCell
import com.buddyhug.couchside.core.guide.GuideFocus
import com.buddyhug.couchside.core.guide.GuideGrid
import com.buddyhug.couchside.core.guide.GuideProgram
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

private val CHANNEL_WIDTH = 248.dp
private val CHANNEL_GAP = 8.dp
private val ROW_HEIGHT = 50.dp
private val ROW_GAP = 6.dp
private val CELL_GAP = 3.dp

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
    onPlay: (List<LiveChannel>, Int) -> Unit,
    onClose: () -> Unit,
) {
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

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 20.dp)) {
        Text(
            "Guide · $title · ${source.label}".uppercase(),
            color = Palette.mute,
            fontSize = 12.sp,
            letterSpacing = 1.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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

@Composable
private fun GuideGridView(
    screen: Screen.Guide,
    model: AppModel,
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

    Column(Modifier.fillMaxSize().focusRequester(requester).focusable().onKeyEvent(::handle)) {
        ProgramDetails(channels[focus.row], focusedCell, now, times, zone)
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
                            onPrograms = { programs[channel.id] = it },
                        )
                    }
                }
            }
        }
    }
}

/** The focused program's channel, title, times and description, over the grid. */
@Composable
private fun ProgramDetails(channel: LiveChannel, cell: GuideCell?, now: Instant, times: DateTimeFormatter, zone: ZoneId) {
    Column(Modifier.fillMaxWidth().height(112.dp).padding(top = 8.dp)) {
        Text(
            listOfNotNull(channel.number, channel.name).joinToString("  "),
            color = Palette.mute,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val program = cell?.program
        Text(
            program?.title ?: "No guide for this time",
            color = if (program != null) Palette.text else Palette.mute,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (cell != null) {
            Text(whenText(cell, now, times, zone), color = Palette.accent, fontSize = 14.sp, maxLines = 1)
        }
        program?.summary?.let {
            Text(it, color = Palette.dim, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The half hours across the top of the timeline, and a mark under them at
 * the moment, when the timeline shows it. A line down the grid would run
 * through the programs' titles.
 */
@Composable
private fun Ruler(viewStart: Instant, minute: Dp, now: Instant, times: DateTimeFormatter) {
    Row(Modifier.fillMaxWidth().height(28.dp)) {
        Spacer(Modifier.width(CHANNEL_WIDTH + CHANNEL_GAP))
        Box(Modifier.fillMaxSize().clipToBounds()) {
            var mark = viewStart
            val end = viewStart.plus(SPAN)
            while (mark < end) {
                Text(
                    times.format(mark),
                    color = Palette.mute,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.offset(x = minute * minutes(viewStart, mark)).padding(start = 4.dp),
                )
                mark = mark.plus(GuideGrid.SLOT)
            }
            if (now >= viewStart && now < end) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = minute * minutes(viewStart, now) - 1.dp)
                        .width(3.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(2.dp))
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
    onPrograms: (List<GuideProgram>) -> Unit,
) {
    val guide by rememberGuide(model, source, channel)
    val programs = guide?.programs
    LaunchedEffect(programs) { programs?.let(onPrograms) }
    val rowCells = remember(programs, from, to) { GuideGrid.cells(programs.orEmpty(), from, to, zone) }
    val focusedIndex = focusedTime?.let { GuideGrid.cellAt(rowCells, it) } ?: -1
    val shape = RoundedCornerShape(10.dp)

    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(
            Modifier
                .width(CHANNEL_WIDTH)
                .fillMaxHeight()
                .clip(shape)
                .background(if (focusedTime != null) Palette.panelFocused else Palette.panel)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(channel.iconUrl, Modifier.size(width = 54.dp, height = 36.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                if (numbered) {
                    Text(channel.number.orEmpty(), color = Palette.mute, fontSize = 12.sp, maxLines = 1)
                }
                Text(channel.name, color = Palette.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    // A program that started before the view keeps its title in sight.
                    inset = (-x).coerceAtLeast(0.dp),
                    // Unbounded, so a program longer than the view keeps its width
                    // past the view's edge instead of being squeezed to fit it.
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
 * A program, or a stretch without one. A program on now has a bar along its
 * bottom up to the moment, so the bars in every row end at the same place.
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
    val shape = RoundedCornerShape(8.dp)
    val program = cell.program
    val color = when {
        focused -> Palette.panelFocused
        program == null -> Color.Transparent
        else -> Palette.panel
    }
    Box(
        modifier
            .clip(shape)
            .background(color)
            .border(if (focused) 2.dp else 1.dp, if (focused) Palette.accent else Palette.line, shape),
    ) {
        if (program != null) {
            Column(Modifier.align(Alignment.CenterStart).padding(start = 10.dp + inset, end = 6.dp)) {
                Text(program.title, color = Palette.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(times.format(program.start), color = Palette.dim, fontSize = 12.sp, maxLines = 1)
            }
            if (cell.start <= now && now < cell.end) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(minutes(cell.start, now) / minutes(cell.start, cell.end))
                        .height(3.dp)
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
