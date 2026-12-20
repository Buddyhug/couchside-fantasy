package com.buddyhug.couchside.ui

import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.buddyhug.couchside.data.WatchProgress
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/**
 * VOD Movie & Episode player with Play/Pause, Rewind 15s / Forward 30s,
 * timeline bar, Continue Watching progress persistence, Next Episode, and Back confirmation.
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(screen: Screen.VodPlayer, model: AppModel, http: OkHttpClient, navigator: Navigator, onClose: () -> Unit) {
    val context = LocalContext.current
    val playback = remember { LivePlayback(context, http, model.trackPreferences, isVod = true) }
    val player = playback.player
    val sourceUserAgent = remember(screen.sourceId, model.sources) { model.source(screen.sourceId)?.player?.userAgent }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(screen.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var trackMenuOpen by remember { mutableStateOf(false) }
    var insightsOpen by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableStateOf(1.0f) }
    var sleepRemainingSec by remember { mutableStateOf<Int?>(null) }
    var upNextDismissed by remember { mutableStateOf(false) }

    val queue = remember(screen) {
        if (screen.upNextQueue.isNotEmpty()) {
            screen.upNextQueue
        } else if (screen.nextEpisodeUrl != null && screen.nextEpisodeId != null) {
            listOf(
                Screen.VodEpisode(
                    id = screen.nextEpisodeId,
                    title = screen.nextEpisodeTitle ?: "Next Episode",
                    url = screen.nextEpisodeUrl,
                    extension = screen.nextEpisodeExt,
                ),
            )
        } else {
            emptyList()
        }
    }
    var queueIndex by remember { mutableStateOf(0) }
    val nextEpisode = queue.getOrNull(queueIndex)

    var currentUrl by remember { mutableStateOf(screen.streamUrl) }
    var currentTitle by remember { mutableStateOf(screen.title) }
    var currentSubtitle by remember { mutableStateOf(screen.subtitle) }
    var currentKey by remember { mutableStateOf(screen.progressKey) }
    var currentItemId by remember { mutableStateOf(screen.itemId) }
    var currentExt by remember { mutableStateOf(screen.extension) }
    val hasNext = nextEpisode != null

    fun persistProgress() {
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: durationMs
        model.saveWatchProgress(
            WatchProgress(
                key = currentKey,
                sourceId = screen.sourceId,
                kind = screen.kind,
                itemId = currentItemId,
                title = currentTitle,
                subtitle = currentSubtitle,
                imageUrl = screen.imageUrl,
                extension = currentExt,
                positionMs = pos,
                durationMs = dur,
            ),
        )
    }

    fun playNextEpisode() {
        val next = queue.getOrNull(queueIndex) ?: return
        persistProgress()
        queueIndex += 1
        currentUrl = next.url
        currentSubtitle = next.title
        currentItemId = next.id
        currentKey = "ep:${screen.sourceId}:${next.id}"
        currentExt = next.extension
        durationMs = 0L
        positionMs = 0L
        upNextDismissed = false
    }

    DisposableEffect(playback) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && queue.getOrNull(queueIndex) != null && !upNextDismissed) {
                    playNextEpisode()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            persistProgress()
            player.removeListener(listener)
            playback.release()
        }
    }
    LifecycleStartEffect(playback) {
        playback.start()
        onStopOrDispose {
            persistProgress()
            playback.stop()
        }
    }
    LaunchedEffect(currentUrl) {
        val startAt = if (currentUrl == screen.streamUrl) screen.startPositionMs else 0L
        playback.playVod(currentUrl, userAgent = sourceUserAgent, startPositionMs = startAt)
        player.setPlaybackSpeed(playbackSpeed)
    }
    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d != C.TIME_UNSET && d > 0L) durationMs = d
            if (++ticks % 10 == 0) persistProgress()
            val sleep = sleepRemainingSec
            if (sleep != null) {
                if (sleep <= 1) {
                    sleepRemainingSec = null
                    persistProgress()
                    onClose()
                    break
                } else {
                    sleepRemainingSec = sleep - 1
                }
            }
            delay(1_000)
        }
    }
    LaunchedEffect(controlsTick, isPlaying) {
        controlsVisible = true
        if (isPlaying) {
            delay(4_500)
            controlsVisible = false
        }
    }

    val remainingMs = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else Long.MAX_VALUE
    val showUpNext = hasNext && !upNextDismissed && remainingMs in 1_000L..25_000L

    BackHandler(enabled = true) {
        when {
            insightsOpen -> insightsOpen = false
            showUpNext -> upNextDismissed = true
            else -> {
                persistProgress()
                onClose()
            }
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                controlsTick += 1
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (playback.state is LivePlayback.State.Failed) {
                            playback.retry()
                        } else if (player.isPlaying) {
                            player.pause()
                        } else {
                            player.play()
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        player.seekTo((player.currentPosition - 15_000L).coerceAtLeast(0L))
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        val target = player.currentPosition + 30_000L
                        player.seekTo(if (durationMs > 0L) target.coerceAtMost(durationMs) else target)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        trackMenuOpen = true
                        true
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        playNextEpisode()
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        when (val st = playback.state) {
            LivePlayback.State.Loading -> Spinner(Modifier.align(Alignment.Center).size(48.dp))
            is LivePlayback.State.Failed -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xE60E121A))
                        .border(1.dp, Color(0x44FF4D6D), RoundedCornerShape(20.dp))
                        .padding(horizontal = 28.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Playback Error", color = Color(0xFFFF6B81), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(st.message, color = Color.White, fontSize = 14.sp)
                    Text("Press OK to retry  ·  Back to exit", color = Color(0xFFB8C2D4), fontSize = 12.sp)
                }
            }
            LivePlayback.State.Playing -> Unit
        }

        if (sleepRemainingSec != null || playbackSpeed != 1.0f) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xB30E121A))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (playbackSpeed != 1.0f) {
                    Text("⚡ ${playbackSpeed}x", color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                sleepRemainingSec?.let { sec ->
                    val mins = (sec + 59) / 60
                    Text("🌙 Sleep ${mins}m", color = Palette.gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        AnimatedVisibility(showUpNext, Modifier.align(Alignment.BottomEnd), enter = fadeIn(), exit = fadeOut()) {
            Column(
                modifier = Modifier
                    .padding(end = 44.dp, bottom = 112.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xDC0E121A))
                    .border(1.5.dp, Palette.accent, RoundedCornerShape(18.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val secsLeft = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                Text("⏭ UP NEXT IN ${secsLeft}s", color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    nextEpisode?.title ?: "Next Episode",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("Menu Play Now  ·  Back Cancel", color = Color(0xFFB8C2D4), fontSize = 12.sp)
            }
        }

        AnimatedVisibility(controlsVisible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE606080D))))
                    .padding(horizontal = 48.dp, vertical = 28.dp),
            ) {
                Text(currentTitle, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                currentSubtitle?.let { Text(it, color = Color(0xFFB8C2D4), fontSize = 14.sp, maxLines = 1) }
                Spacer(Modifier.height(14.dp))
                val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(99.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Palette.accent))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${formatTime(positionMs)} / ${formatTime(durationMs)}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val nextHint = if (hasNext) " · Menu Next Ep" else ""
                    Text(
                        "${if (isPlaying) "OK Pause" else "OK Play"} · ← -15s · → +30s · ↓ Insights & Audio$nextHint",
                        color = Color(0xFFB8C2D4),
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }

    if (trackMenuOpen) {
        val actions = buildList {
            add(
                MenuAction("✨ TV Insights (Cast & Actors)") {
                    trackMenuOpen = false
                    insightsOpen = true
                },
            )
            if (playback.audioTracks.isNotEmpty()) {
                playback.audioTracks.forEach { choice ->
                    add(
                        MenuAction("🔊 Audio: ${choice.label}${if (choice.isSelected) "  ✓" else ""}") {
                            playback.pickAudio(choice)
                            trackMenuOpen = false
                        },
                    )
                }
            }
            val captionsSelected = playback.captionTracks.any { it.isSelected }
            add(
                MenuAction("💬 Subtitles: Off${if (!captionsSelected) "  ✓" else ""}") {
                    playback.pickCaptions(null)
                    trackMenuOpen = false
                },
            )
            playback.captionTracks.forEach { choice ->
                add(
                    MenuAction("💬 Subtitles: ${choice.label}${if (choice.isSelected) "  ✓" else ""}") {
                        playback.pickCaptions(choice)
                        trackMenuOpen = false
                    },
                )
            }
            if (nextEpisode != null) {
                add(
                    MenuAction("⏭ Next Episode: ${nextEpisode.title}") {
                        playNextEpisode()
                        trackMenuOpen = false
                    },
                )
            }
            val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
            val nextSpeed = speeds[(speeds.indexOf(playbackSpeed) + 1) % speeds.size]
            add(
                MenuAction("⚡ Playback Speed: ${playbackSpeed}x  →  ${nextSpeed}x") {
                    playbackSpeed = nextSpeed
                    player.setPlaybackSpeed(nextSpeed)
                    trackMenuOpen = false
                },
            )
            val sleepLabel = sleepRemainingSec?.let { "${(it + 59) / 60}m left" } ?: "Off"
            add(
                MenuAction("🌙 Sleep Timer: $sleepLabel") {
                    sleepRemainingSec = when {
                        sleepRemainingSec == null -> 15 * 60
                        sleepRemainingSec!! <= 15 * 60 -> 30 * 60
                        sleepRemainingSec!! <= 30 * 60 -> 60 * 60
                        else -> null
                    }
                    trackMenuOpen = false
                },
            )
        }
        ActionMenu(
            title = "Audio, Subtitles & Playback",
            actions = actions,
            onDismiss = { trackMenuOpen = false },
            focused = 0,
        )
    }

    if (insightsOpen) {
        TvInsightsOverlay(
            title = currentTitle,
            subtitle = currentSubtitle,
            rawCast = screen.cast,
            director = screen.director,
            onSelectActor = { actor ->
                insightsOpen = false
                player.pause()
                persistProgress()
                navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId))
            },
            onDismiss = { insightsOpen = false },
        )
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
