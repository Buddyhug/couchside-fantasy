package com.buddyhug.couchside.ui

import android.content.Context
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.guide.NowNext
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.time.Instant

/** How long a channel reached with up or down is on before it counts as watched. */
private const val WATCHED_AFTER_MS = 5_000L

/**
 * A live channel, full screen. Up and down change the channel within the
 * list it came from; OK shows what's on, or tries again after a problem;
 * Back goes back to the list.
 */
@Composable
fun PlayerScreen(screen: Screen.Player, model: AppModel, http: OkHttpClient, onClose: () -> Unit) {
    val source = model.source(screen.sourceId)
    val channels = screen.channels
    if (source == null || channels.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var index by rememberSaveable { mutableIntStateOf(screen.index.coerceIn(channels.indices)) }
    val channel = channels[index]
    val context = LocalContext.current
    val playback = remember { LivePlayback(context, http) }
    DisposableEffect(playback) {
        onDispose { playback.release() }
    }
    LifecycleStartEffect(playback) {
        playback.start()
        onStopOrDispose { playback.stop() }
    }

    // Holding up or down runs through the channels; only the one it stops on opens.
    var switched by remember { mutableStateOf(false) }
    LaunchedEffect(channel.id) {
        val opened = !switched
        if (switched) delay(400)
        switched = true
        val url = model.streamUrl(channel, source)
        if (url == null) {
            playback.fail("Couldn't make a stream address for this channel.")
        } else {
            playback.play(url, userAgent = source.player?.userAgent)
            // For Recent in Live TV: the channel opened counts at once, and one reached with
            // up or down once it's been on a while, so flicking past channels doesn't fill it.
            if (!opened) delay(WATCHED_AFTER_MS)
            model.played(source, channel)
        }
    }

    var bannerShows by remember { mutableIntStateOf(0) }
    var bannerVisible by remember { mutableStateOf(true) }
    LaunchedEffect(bannerShows) {
        bannerVisible = true
        delay(4_000)
        bannerVisible = false
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        try {
            focus.requestFocus()
        } catch (e: IllegalStateException) {
            // Gone before it could take focus.
        }
    }

    fun step(by: Int) {
        index = Math.floorMod(index + by, channels.size)
        screen.onChannel(channels[index].id)
        bannerShows += 1
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> step(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> step(1)
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> step(-1)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                        if (playback.state is LivePlayback.State.Failed) playback.retry() else bannerShows += 1
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_INFO -> bannerShows += 1
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { viewContext -> playerView(viewContext, playback) },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        when (val state = playback.state) {
            LivePlayback.State.Loading -> Spinner(Modifier.align(Alignment.Center).size(48.dp))
            is LivePlayback.State.Failed -> FailedPanel(channel, state.message, Modifier.align(Alignment.Center))
            LivePlayback.State.Playing -> Unit
        }
        AnimatedVisibility(
            bannerVisible,
            Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ChannelBanner(channel, source, model, "${index + 1} of ${channels.size}")
        }
    }
}

/** The video, with no controls of its own: the remote's keys go to the screen around it. */
@OptIn(UnstableApi::class)
private fun playerView(context: Context, playback: LivePlayback) = PlayerView(context).apply {
    useController = false
    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
    setShutterBackgroundColor(android.graphics.Color.BLACK)
    keepScreenOn = true
    isFocusable = false
    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    player = playback.player
}

/** The channel and what's on, along the bottom, for a few seconds after a change. */
@Composable
private fun ChannelBanner(channel: LiveChannel, source: SourceConfig, model: AppModel, position: String) {
    val guide by rememberGuide(model, source, channel)
    val clock = rememberMinuteClock()
    Box(
        Modifier
            .fillMaxWidth()
            // Dark well before the first line of text, so the banner reads over a bright picture.
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.3f to Color.Black.copy(alpha = 0.65f),
                    1f to Color.Black.copy(alpha = 0.9f),
                ),
            ),
    ) {
        Row(
            Modifier.padding(start = 48.dp, end = 48.dp, top = 72.dp, bottom = 27.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(channel.iconUrl, Modifier.size(width = 108.dp, height = 72.dp))
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    channel.number?.let {
                        Text(it, color = Palette.accent, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.width(14.dp))
                    }
                    Text(
                        channel.name,
                        color = Palette.text,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                guide?.let {
                    val now = clock.value
                    BannerGuide(it.nowNext(now), now)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "${source.label} · $position · Up and down change the channel",
                    color = Palette.dim,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Now, with its times and how far along it is, and next. */
@Composable
private fun BannerGuide(nowNext: NowNext, now: Instant) {
    val times = rememberTimeFormatter()
    Column {
        nowNext.now?.let { program ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    program.title,
                    color = Palette.text,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(14.dp))
                Text("${times.format(program.start)} – ${times.format(program.end)}", color = Palette.mute, fontSize = 14.sp, maxLines = 1)
            }
            ProgressBar(program.progress(now).toFloat(), Modifier.width(420.dp).padding(vertical = 6.dp))
        }
        nowNext.next?.let { program ->
            Row {
                Text("Next", color = Palette.dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(times.format(program.start), color = Palette.dim, fontSize = 14.sp)
                Spacer(Modifier.width(8.dp))
                Text(program.title, color = Palette.dim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun FailedPanel(channel: LiveChannel, message: String, modifier: Modifier = Modifier) {
    Panel(modifier.widthIn(max = 600.dp)) {
        Text(channel.name, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(message, color = Palette.mute, fontSize = 16.sp, lineHeight = 22.sp)
        Text(
            "Press OK to try again, up or down for another channel, or Back for the list.",
            color = Palette.dim,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}
