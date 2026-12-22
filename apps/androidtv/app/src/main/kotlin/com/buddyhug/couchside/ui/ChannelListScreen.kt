package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.buddyhug.couchside.R
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.ChannelEditException
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import java.time.Instant

private const val RETRY = "retry"
private const val GUIDE = "guide"

/**
 * The channels in one folder, or a source's favorites, as the person edited
 * them, with what's on now and next. Selecting one plays it full screen.
 * Holding OK on one offers to favorite, hide or edit it. The row above them
 * opens the same channels in the guide grid.
 */
@Composable
fun ChannelListScreen(
    screen: Screen.Channels,
    model: AppModel,
    onPlay: (List<LiveChannel>, Int) -> Unit,
    onEdit: (SourceChannel) -> Unit,
    onGuide: () -> Unit,
    onClose: () -> Unit,
    onCatchup: (LiveChannel) -> Unit = {},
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
    var menuFor by remember { mutableStateOf<LiveChannel?>(null) }
    val focus = remember { FocusMemory(screen.focusKey) }
    val listState = rememberLazyListState()
    val clock = rememberMinuteClock()

    // Again when a channel is moved into the folder: only the source's whole list has it.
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
    val shownProblem = problem
    val keys = remember(list, shownProblem) {
        buildSet {
            if (!list.isNullOrEmpty()) add(GUIDE)
            list?.forEach { add(it.id) }
            if (shownProblem != null) add(RETRY)
        }
    }
    FocusFallback(
        focus,
        keys,
        fallback = if (shownProblem != null) RETRY else list?.firstOrNull()?.id,
        settled = list != null || shownProblem != null,
    )

    // Back from the player on another channel: bring that one into view, so it can take focus.
    LaunchedEffect(list) {
        val position = list?.indexOfFirst { it.id == focus.key } ?: return@LaunchedEffect
        if (position < 0) return@LaunchedEffect
        // The Guide row comes first.
        val item = position + 1
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == item }) {
            listState.scrollToItem(maxOf(0, item - 2))
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle(title, subtitle = source.label)
        playProblem?.let { ProblemText(it) }
        when {
            shownProblem != null -> {
                Message(shownProblem)
                ActionButton(
                    "Try again",
                    onClick = {
                        problem = null
                        attempt += 1
                    },
                    modifier = Modifier.remembersFocus(focus, RETRY),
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
            else -> {
                val numbered = remember(list) { list.any { it.number != null } }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.widthIn(max = 900.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = GUIDE) {
                        ListRow(
                            "Guide",
                            onClick = onGuide,
                            subtitle = "What's on these channels now and over the next hours",
                            modifier = Modifier.remembersFocus(focus, GUIDE),
                        )
                    }
                    itemsIndexed(list, key = { _, channel -> channel.id }) { index, channel ->
                        ChannelRow(
                            channel,
                            source,
                            model,
                            clock,
                            numbered,
                            onClick = {
                                if (model.streamUrl(channel, source) == null) {
                                    playProblem = "Couldn't make a stream address for this channel."
                                } else {
                                    playProblem = null
                                    onPlay(list, index)
                                }
                            },
                            onLongClick = { menuFor = channel },
                            // Double press OK: Favorites on or off.
                            onDoubleClick = {
                                val favorite = channel.id in model.edits(source).favorites
                                playProblem = applyEdit(model, source) { it.withFavorite(channel.id, !favorite) }
                            },
                            modifier = Modifier.remembersFocus(focus, channel.id),
                        )
                    }
                }
            }
        }
    }

    menuFor?.let { channel ->
        val favorite = channel.id in edits.favorites
        // Hiding the channel takes its row away: focus goes to the next one.
        val shown = list.orEmpty()
        val position = shown.indexOfFirst { it.id == channel.id }
        val neighbor = shown.getOrNull(position + 1) ?: shown.getOrNull(position - 1)
        ActionMenu(
            channel.name,
            listOfNotNull(
                MenuAction(if (favorite) "Remove from Favorites" else "Add to Favorites") {
                    if (favorite && content == ChannelListContent.Favorites) neighbor?.let { focus.moveTo(it.id) }
                    playProblem = applyEdit(model, source) { it.withFavorite(channel.id, !favorite) }
                },
                MenuAction("Catch-up: earlier shows") { onCatchup(channel) }.takeIf { channel.archiveDays > 0 },
                MenuAction("Hide this channel") {
                    neighbor?.let { focus.moveTo(it.id) }
                    playProblem = applyEdit(model, source) { it.withChannelHidden(channel.id, true) }
                },
                loaded?.list?.channel(channel.id)?.let { sourceChannel ->
                    MenuAction("Edit this channel") { onEdit(sourceChannel) }
                },
            ),
            onDismiss = { menuFor = null },
        )
    }
}

/**
 * Makes an edit to a source's channels. Returns why it couldn't be made, to
 * show the person, or null when it was.
 */
internal fun applyEdit(model: AppModel, source: SourceConfig, change: (ChannelEdits) -> ChannelEdits): String? = try {
    model.edit(source, change)
    null
} catch (e: ChannelEditException) {
    e.message
}

/**
 * A channel: its logo, number and name, and what's on now and next. A
 * [detail], such as the folder it's in, shows after the name.
 */
@Composable
internal fun ChannelRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    clock: State<Instant>,
    numbered: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onDoubleClick: (() -> Unit)? = null,
) {
    val guide by rememberGuide(model, source, channel)
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), onLongClick = onLongClick, onDoubleClick = onDoubleClick) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(channel.iconUrl, Modifier.size(width = 72.dp, height = 48.dp))
            Spacer(Modifier.width(16.dp))
            if (numbered) {
                Text(
                    channel.number.orEmpty(),
                    color = RowInk.mute,
                    fontSize = 15.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(52.dp),
                )
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        channel.name,
                        color = RowInk.text,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (detail != null) {
                        Spacer(Modifier.width(16.dp))
                        Text(
                            detail,
                            color = RowInk.dim,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 300.dp),
                        )
                    }
                }
                guide?.let {
                    val now = clock.value
                    GuideLines(it.nowNext(now), now)
                }
            }
        }
    }
}

/** A channel's logo, or a plain TV shape when it has none or it doesn't load. */
@Composable
fun ChannelLogo(url: String?, modifier: Modifier = Modifier) {
    val placeholder = painterResource(R.drawable.ic_channel_placeholder)
    // Many logos are white, made for dark screens, so on a cream row they get a dark tile.
    val tile = if (LocalOnCream.current) Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.background) else Modifier
    AsyncImage(
        model = url,
        contentDescription = null,
        modifier = modifier.then(tile),
        placeholder = placeholder,
        error = placeholder,
        fallback = placeholder,
        contentScale = ContentScale.Fit,
    )
}
