package com.buddyhug.couchside.ui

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
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import java.time.Instant

private const val RETRY = "retry"

/** The channels in one folder, with what's on now and next. Selecting one plays it full screen. */
@Composable
fun ChannelListScreen(
    screen: Screen.Channels,
    model: AppModel,
    onPlay: (List<LiveChannel>, Int) -> Unit,
    onClose: () -> Unit,
) {
    val source = model.source(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val folder = screen.folder
    var channels by remember { mutableStateOf(model.cachedChannels(source, folder.id)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var playProblem by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusMemory(screen.focusKey) }
    val listState = rememberLazyListState()
    val clock = rememberMinuteClock()

    LaunchedEffect(attempt) {
        if (channels != null) return@LaunchedEffect
        try {
            channels = model.channels(source, folder.id)
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    val list = channels
    val shownProblem = problem
    val keys = remember(list, shownProblem) {
        buildSet {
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
        val index = list?.indexOfFirst { it.id == focus.key } ?: return@LaunchedEffect
        if (index < 0) return@LaunchedEffect
        withFrameNanos { }
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            listState.scrollToItem(maxOf(0, index - 2))
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle(folder.name, subtitle = source.label)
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
            list.isEmpty() -> Message("No channels here.")
            else -> {
                val numbered = remember(list) { list.any { it.number != null } }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.widthIn(max = 900.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                            modifier = Modifier.remembersFocus(focus, channel.id),
                        )
                    }
                }
            }
        }
    }
}

/** A channel: its logo, number and name, and what's on now and next. */
@Composable
private fun ChannelRow(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    clock: State<Instant>,
    numbered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val guide by rememberGuide(model, source, channel)
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(channel.iconUrl, Modifier.size(width = 72.dp, height = 48.dp))
            Spacer(Modifier.width(16.dp))
            if (numbered) {
                Text(
                    channel.number.orEmpty(),
                    color = Palette.mute,
                    fontSize = 15.sp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(52.dp),
                )
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(channel.name, color = Palette.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    AsyncImage(
        model = url,
        contentDescription = null,
        modifier = modifier,
        placeholder = placeholder,
        error = placeholder,
        fallback = placeholder,
        contentScale = ContentScale.Fit,
    )
}
