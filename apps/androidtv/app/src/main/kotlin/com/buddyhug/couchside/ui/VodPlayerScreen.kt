package com.buddyhug.couchside.ui

import android.os.SystemClock

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.buddyhug.couchside.core.fantasy.InstantReplay
import com.buddyhug.couchside.core.playback.EpisodeCursor
import com.buddyhug.couchside.core.xtream.TitleText
import com.buddyhug.couchside.data.WatchProgress
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.core.FrameRateMatching
import com.buddyhug.couchside.playback.FrameRateMatch
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/**
 * A movie or an episode, full screen. OK pauses, and Left and Right skip back
 * 15 seconds or ahead 30. Down goes to the buttons under the timeline, and Up
 * comes back from them. Where it's stopped is kept for Continue watching.
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(screen: Screen.VodPlayer, model: AppModel, http: OkHttpClient, navigator: Navigator, onClose: () -> Unit) {
    val context = LocalContext.current
    val watching = LocalWatching.current
    val playback = remember { LivePlayback(context, http, model.trackPreferences, model.reloads, isVod = true) }
    val player = playback.player
    val sourceUserAgent = remember(screen.sourceId, model.savedSources) { model.savedSource(screen.sourceId)?.player?.userAgent }
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(screen.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    // The button the remote is on. Null while Left and Right move through the timeline.
    var barAt by remember { mutableStateOf<Int?>(null) }
    var trackMenuOpen by remember { mutableStateOf(false) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    // Signal check: off each time the player opens.
    var signalCheck by rememberSaveable { mutableStateOf(false) }
    var insightsOpen by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableStateOf(1.0f) }
    var sleepRemainingSec by remember { mutableStateOf<Int?>(null) }
    var upNextDismissed by remember { mutableStateOf(false) }
    FrameRateMatch(player, model.frameRateMatching != FrameRateMatching.OFF)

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
    val opened = remember(screen) { EpisodeCursor() }
    val nextEpisode = queue.getOrNull(queueIndex)

    var currentUrl by remember { mutableStateOf(screen.streamUrl) }
    var currentTitle by remember { mutableStateOf(screen.title) }
    var currentSubtitle by remember { mutableStateOf(screen.subtitle) }
    var currentKey by remember { mutableStateOf(screen.progressKey) }
    var currentItemId by remember { mutableStateOf(screen.itemId) }
    var currentExt by remember { mutableStateOf(screen.extension) }
    val hasNext = nextEpisode != null

    fun persistProgress() {
        // A past show isn't kept in Continue watching: it leaves the archive in a few days.
        if (screen.kind == CATCHUP_KIND || !opened.owns(queueIndex) || !playback.canPersistVod) return
        val pos = playback.vodBookmark()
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
        if (!opened.owns(queueIndex)) return
        val next = queue.getOrNull(queueIndex) ?: return
        screen.selectedAt = SystemClock.elapsedRealtime()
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
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                isPlaying = playWhenReady
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && player.playbackState == Player.STATE_ENDED && queue.getOrNull(queueIndex) != null && !upNextDismissed) {
                    playNextEpisode()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            persistProgress()
            if (screen.kind != CATCHUP_KIND) {
                // Play, from another screen, comes back to where this stopped.
                watching?.watchedVod(
                    Screen.VodPlayer(
                        screen.sourceId, currentKey, screen.kind, currentItemId, screen.title, currentSubtitle,
                        screen.imageUrl, currentExt, currentUrl,
                        if (opened.owns(queueIndex)) playback.vodBookmark() else positionMs,
                        upNextQueue = queue.drop(queueIndex), cast = screen.cast, director = screen.director,
                    ),
                )
            }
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
    LaunchedEffect(currentUrl, queueIndex) {
        val startAt = if (queueIndex == 0) screen.startPositionMs else 0L
        val selectedAt = screen.selectedAt.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        screen.selectedAt = 0L
        playback.playVod(currentUrl, userAgent = sourceUserAgent, startPositionMs = startAt, selectedAt = selectedAt)
        opened.opened(queueIndex)
        player.setPlaybackSpeed(playbackSpeed)
    }
    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            if (opened.owns(queueIndex)) {
                positionMs = playback.vodPosition()
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0L) durationMs = d
            }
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
            delay(if (barAt == null) 4_500 else 8_000)
            controlsVisible = false
            barAt = null
        }
    }

    val remainingMs = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else Long.MAX_VALUE
    // An instant replay ends by itself and goes back to what was playing. OK keeps watching.
    val replayClip = screen.replayClipMs
    var replayKept by remember { mutableStateOf(false) }
    val backToLive = if (replayClip != null && !replayKept) {
        InstantReplay.backToLiveIn(positionMs, screen.startPositionMs, replayClip)
    } else {
        null
    }
    LaunchedEffect(replayClip, replayKept, positionMs) {
        if (replayClip != null && !replayKept && InstantReplay.isOver(positionMs, screen.startPositionMs, replayClip)) onClose()
    }
    val showUpNext = hasNext && !upNextDismissed && remainingMs in 1_000L..25_000L

    BackHandler(enabled = true) {
        when {
            insightsOpen -> insightsOpen = false
            showUpNext -> upNextDismissed = true
            barAt != null -> barAt = null
            else -> {
                persistProgress()
                onClose()
            }
        }
    }

    fun togglePlay() {
        if (playback.state is LivePlayback.State.Failed) {
            playback.retryVod()
        } else {
            playback.setVodPlaying(!playback.vodIntent)
        }
    }

    val buttons = buildList {
        add(BarButton(if (isPlaying) "Pause" else "Play", if (isPlaying) BarIcon.PAUSE else BarIcon.PLAY, filled = !isPlaying) { togglePlay() })
        add(BarButton("Back 15 seconds", BarIcon.BACK) { playback.seekVod((playback.vodPosition() - 15_000L).coerceAtLeast(0L)) })
        add(BarButton("Start over", BarIcon.RESTART) { playback.seekVod(0L) })
        if (hasNext) add(BarButton("Next episode", BarIcon.NEXT) { playNextEpisode() })
        add(BarButton("Audio & subtitles", BarIcon.CAPTIONS, wide = true) { trackMenuOpen = true })
        add(BarButton("Picture: ${model.pictureSize.label}", BarIcon.SLIDERS, wide = true) { model.changePictureSize(model.pictureSize.next()) })
        add(BarButton(if (signalCheck) "Signal check: On" else "Signal check: Off", BarIcon.SLIDERS, wide = true) { signalCheck = !signalCheck })
        add(BarButton("Speed & sleep", BarIcon.SLIDERS, wide = true) { speedMenuOpen = true })
        if (screen.kind != CATCHUP_KIND) add(BarButton("Cast", BarIcon.LIST, wide = true) { insightsOpen = true })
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
                val at = barAt
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        // Held, it's one press.
                        if (ev.nativeKeyEvent.repeatCount == 0) {
                            when {
                                playback.state is LivePlayback.State.Failed -> playback.retryVod()
                                backToLive != null -> replayKept = true
                                at == null -> togglePlay()
                                else -> buttons.getOrNull(at)?.onClick?.invoke()
                            }
                        }
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (ev.nativeKeyEvent.repeatCount == 0) togglePlay()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT if at != null -> {
                        barAt = (at - 1).coerceAtLeast(0)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT if at != null -> {
                        barAt = (at + 1).coerceAtMost(buttons.lastIndex)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        playback.seekVod((playback.vodPosition() - 15_000L).coerceAtLeast(0L))
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        val target = playback.vodPosition() + 30_000L
                        playback.seekVod(if (durationMs > 0L) target.coerceAtMost(durationMs) else target)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (at == null) barAt = 0
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        barAt = null
                        true
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        if (ev.nativeKeyEvent.repeatCount == 0) playNextEpisode()
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx -> videoView(ctx, player).apply { playback.attached(); keepScreenOn = true } },
            update = { it.resizeMode = model.pictureSize.resizeMode },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        if (signalCheck) SignalCheckOverlay(playback, Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 48.dp))

        when (val st = playback.state) {
            LivePlayback.State.Loading -> Spinner(Modifier.align(Alignment.Center).size(48.dp))
            is LivePlayback.State.Failed -> {
                Panel(Modifier.align(Alignment.Center).widthIn(max = 600.dp)) {
                    Text(TitleText.shown(currentTitle), color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(st.message, color = Palette.mute, fontSize = 16.sp, lineHeight = 22.sp)
                    Text("Press OK to try again, or Back to leave.", color = Palette.dim, fontSize = 13.sp)
                }
            }
            LivePlayback.State.Playing -> Unit
        }

        val status = listOfNotNull(
            "Resume unavailable for this stream".takeIf { playback.resumeUnavailable && controlsVisible },
            speedLabel(playbackSpeed).takeIf { playbackSpeed != 1.0f },
            sleepRemainingSec?.let { "Sleep in ${(it + 59) / 60} min" },
        )
        if (status.isNotEmpty()) {
            Text(
                status.joinToString(" · "),
                color = Palette.text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 48.dp)
                    .background(Color(0xD9262730), CircleShape)
                    .padding(horizontal = 13.dp, vertical = 6.dp),
            )
        }

        screen.replayLive?.let { live ->
            ReplayLiveWindow(live, Modifier.align(Alignment.TopStart).padding(top = 24.dp, start = 48.dp))
        }

        AnimatedVisibility(backToLive != null, Modifier.align(Alignment.BottomEnd), enter = fadeIn(), exit = fadeOut()) {
            Column(
                modifier = Modifier
                    .padding(end = 48.dp, bottom = 168.dp)
                    .widthIn(max = 320.dp)
                    .background(Color(0xE6262730), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("Back to live in ${backToLive ?: 0}", color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("OK keeps watching · Back goes now", color = Palette.mute, fontSize = 12.sp)
            }
        }

        AnimatedVisibility(showUpNext, Modifier.align(Alignment.BottomEnd), enter = fadeIn(), exit = fadeOut()) {
            Column(
                modifier = Modifier
                    .padding(end = 48.dp, bottom = 168.dp)
                    .widthIn(max = 320.dp)
                    .background(Color(0xE6262730), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val secsLeft = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                Text("Next episode in ${secsLeft}s", color = Palette.mute, fontSize = 12.sp)
                Text(
                    nextEpisode?.title ?: "Next Episode",
                    color = Palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("Menu plays it now · Back cancels", color = Palette.mute, fontSize = 12.sp)
            }
        }

        AnimatedVisibility(controlsVisible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            PlayerShade {
                val times = rememberTimeFormatter()
                val left = (durationMs - positionMs).coerceAtLeast(0L)
                // To the minute, so the clock time doesn't flicker between two while it plays.
                val endsAt = if (durationMs > 0L && isPlaying) {
                    times.format(rememberMinuteClock().value.plusMillis((left / playbackSpeed).toLong()))
                } else {
                    null
                }
                Text(
                    listOfNotNull(currentSubtitle, endsAt?.let { "Ends at $it" }).joinToString(" · "),
                    color = Palette.mute,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    TitleText.shown(currentTitle),
                    color = Palette.text,
                    fontSize = 25.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PlayerTimeline(
                    formatTime(positionMs),
                    if (durationMs > 0L) "−${formatTime(left)}" else "",
                    if (durationMs > 0L) positionMs.toFloat() / durationMs else 0f,
                    Palette.text,
                    Modifier.padding(top = 12.dp),
                    lit = barAt == null,
                )
                PlayerButtons(buttons, barAt, Modifier.padding(top = 12.dp))
            }
        }
    }

    if (trackMenuOpen) {
        val captionsOn = playback.captionTracks.any { it.isSelected }
        ActionMenu(
            title = "Audio & subtitles",
            actions = playback.audioTracks.map { track ->
                MenuAction(picked("Audio: ${track.label}", track.isSelected)) { playback.pickAudio(track) }
            } + MenuAction(picked("Subtitles: Off", !captionsOn)) { playback.pickCaptions(null) } +
                playback.captionTracks.map { track ->
                    MenuAction(picked("Subtitles: ${track.label}", track.isSelected)) { playback.pickCaptions(track) }
                },
            onDismiss = { trackMenuOpen = false },
        )
    }

    if (speedMenuOpen) {
        ActionMenu(
            title = "Speed & sleep",
            actions = SPEEDS.map { speed ->
                MenuAction(picked(speedLabel(speed), speed == playbackSpeed)) {
                    playbackSpeed = speed
                    player.setPlaybackSpeed(speed)
                }
            } + SLEEP_MINUTES.map { minutes ->
                MenuAction("Sleep in $minutes minutes") { sleepRemainingSec = minutes * 60 }
            } + listOfNotNull(
                sleepRemainingSec?.let { MenuAction("Turn off the sleep timer (${(it + 59) / 60} min left)") { sleepRemainingSec = null } },
            ),
            onDismiss = { speedMenuOpen = false },
            focused = SPEEDS.indexOf(playbackSpeed),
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
                playback.setVodPlaying(false)
                persistProgress()
                navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId))
            },
            onDismiss = { insightsOpen = false },
        )
    }
}

internal const val CATCHUP_KIND = "catchup"

private val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private val SLEEP_MINUTES = listOf(15, 30, 60)

private fun speedLabel(speed: Float) = if (speed == 1.0f) "Normal speed" else "${speed.toString().removeSuffix(".0")}× speed"

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
