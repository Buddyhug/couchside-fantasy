package com.buddyhug.couchside.ui

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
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
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.playback.LivePlayback
import okhttp3.OkHttpClient

/** A channel and the source it plays from. */
class Tuned(val source: SourceConfig, val channel: LiveChannel) {
    val key: String = "${source.id}:${channel.id}"
}

/**
 * What the viewer was last watching, to go back to from any screen with the remote's Play key:
 * the live channel (with its list, so Up and Down still step) or the movie or episode (where it stopped).
 */
class WatchingNow {
    var live: Screen.Player? by mutableStateOf(null)
    var vod: Screen.VodPlayer? by mutableStateOf(null)

    /** Which of the two was watched last. */
    var lastIsVod: Boolean by mutableStateOf(false)

    fun watchingLive(screen: Screen.Player) {
        live = screen
        lastIsVod = false
    }

    fun watchedVod(screen: Screen.VodPlayer) {
        vod = screen
        lastIsVod = true
    }

    /** Nothing to go back to, as when another viewer's profile is picked. */
    fun forget() {
        live = null
        vod = null
        lastIsVod = false
    }

    /** The screen Play goes back to, or null when nothing has been watched. */
    fun resume(): Screen? = if (lastIsVod) vod ?: live else live ?: vod

    /** The live channel last watched, for a preview to start on. */
    fun liveTuned(model: AppModel): Tuned? {
        val screen = live ?: return null
        val source = model.source(screen.sourceId) ?: return null
        val channel = screen.channels.getOrNull(screen.index) ?: return null
        return Tuned(source, channel)
    }

    /** A line for the hint on screen: what Play goes back to. */
    fun title(): String? = when (val screen = resume()) {
        is Screen.Player -> screen.channels.getOrNull(screen.index)?.name
        is Screen.VodPlayer -> screen.title
        else -> null
    }
}

/**
 * One muted-or-not live stream kept while the viewer browses: the preview on Live TV and the Guide,
 * and the small picture-in-picture window on other screens. A preview only changes channel when
 * the viewer picks one with OK, not as the focus moves.
 */
@OptIn(UnstableApi::class)
class BackgroundPlayer(context: android.content.Context, http: OkHttpClient, model: AppModel) {
    val playback = LivePlayback(
        context,
        http,
        model.trackPreferences,
        handleAudioFocus = false,
        maxVideoHeight = 720,
        disableTextTracks = true,
    )

    /** The channel picked, playing or about to. */
    var tuned: Tuned? by mutableStateOf(null)
        private set

    /** The channel that has actually started, for the preview to show the picture or a placeholder. */
    var playingKey: String? by mutableStateOf(null)

    /** A tab with controls where the window would sit, such as Settings, sets this to keep it away. */
    var pipHidden: Boolean by mutableStateOf(false)

    /** The small window is on screen right now (set by [BackgroundHost]); Play/Pause held closes it. */
    var pipShown: Boolean = false

    /** The viewer closed the small window with a held Play/Pause. It stays closed until a player opens. */
    var pipDismissed: Boolean by mutableStateOf(false)

    fun dismissPip() {
        pipDismissed = true
        stop()
    }

    /** How many screens show a preview now. While there is one, the picture-in-picture window stays away. */
    var previewHosts: Int by mutableIntStateOf(0)

    val live: Boolean get() = tuned != null && playingKey == tuned?.key && playback.state == LivePlayback.State.Playing

    fun tune(target: Tuned) {
        if (tuned?.key != target.key) tuned = target
    }

    fun stop() {
        if (tuned == null) return
        tuned = null
        playingKey = null
        playback.player.stop()
        playback.player.clearMediaItems()
    }
}

val LocalBackground = compositionLocalOf<BackgroundPlayer?> { null }
val LocalWatching = compositionLocalOf<WatchingNow?> { null }

/** Opens full screen what [WatchingNow] goes back to, as the remote's Play key does. Null where nothing can. */
val LocalResumeWatching = compositionLocalOf<(() -> Unit)?> { null }

/**
 * The remote's Play key, taken by the activity before any screen sees it. Compose only hears a key
 * when something on screen holds focus, so a key handler on a screen can miss it (as on the Shield's
 * triangle remote, whose middle button sends Play/Pause).
 */
class PlayKeyHook {
    /** Answers true when it used the key. */
    var handler: ((android.view.KeyEvent) -> Boolean)? = null

    fun take(event: android.view.KeyEvent): Boolean {
        val play = event.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            event.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY
        return play && handler?.invoke(event) == true
    }
}

val LocalPlayKeyHook = compositionLocalOf<PlayKeyHook?> { null }

/** Counts a screen as showing a preview for as long as it's on. */
@Composable
fun PreviewHost(background: BackgroundPlayer?) {
    androidx.compose.runtime.DisposableEffect(background) {
        background?.let { it.previewHosts += 1 }
        onDispose { background?.let { it.previewHosts -= 1 } }
    }
}

/** Screens where the small window stays out of the way: players, editors and anything typed into. */
private fun pipAllowed(screen: Screen): Boolean = when (screen) {
    Screen.Home, is Screen.Browse, is Screen.MovieDetail, is Screen.SeriesDetail, is Screen.Actor,
    is Screen.Search, is Screen.Channels,
    -> true
    else -> false
}

fun isPlayerScreen(screen: Screen): Boolean = screen is Screen.Player || screen is Screen.VodPlayer

/**
 * Drives the [background] stream for the whole app and draws the picture-in-picture window.
 * Full-screen players let go of it (some providers allow one stream), and leaving a live
 * player starts the same channel in the small window.
 */
@OptIn(UnstableApi::class)
@Composable
fun BackgroundHost(
    model: AppModel,
    background: BackgroundPlayer,
    watching: WatchingNow,
    screen: Screen,
) {
    val playback = background.playback
    androidx.compose.runtime.DisposableEffect(playback) { onDispose { playback.release() } }
    LifecycleStartEffect(playback) {
        playback.start()
        onStopOrDispose { playback.stop() }
    }

    val inPlayer = isPlayerScreen(screen)
    val previewShown = background.previewHosts > 0
    val pipOn = model.pipEnabled && !background.pipDismissed
    // Opening a player starts over: the next time the window comes up it is back.
    SideEffect { if (inPlayer && background.pipDismissed) background.pipDismissed = false }
    val allowed = pipAllowed(screen) && !(screen == Screen.Home && background.pipHidden)
    // A screen with no preview where the window stays away (Settings, editors, catch-up lists):
    // nothing would show the stream, so it shouldn't hold the provider's connection or the bandwidth.
    val parked = !inPlayer && !previewShown && !allowed
    // Let go before the full-screen player asks for its own stream.
    SideEffect { if (inPlayer) background.stop() }

    // Leaving a live player, or a screen that parked it: the same channel goes on in the small window.
    // Not while a screen's own preview is up: that one decides when its video starts.
    LaunchedEffect(inPlayer, pipOn, previewShown, parked) {
        if (!inPlayer && pipOn && !previewShown && !parked && !watching.lastIsVod && background.tuned == null) {
            watching.liveTuned(model)?.let(background::tune)
        }
    }
    // Nothing to show it in: no preview on screen and the window turned off or kept away.
    LaunchedEffect(inPlayer, previewShown, pipOn, parked) {
        if (!inPlayer && !previewShown && (!pipOn || parked)) background.stop()
    }

    val shown = pipOn && !inPlayer && !previewShown && allowed && background.tuned != null
    SideEffect { background.pipShown = shown }
    LaunchedEffect(shown, background.tuned?.key) { playback.setMuted(!shown) }

    val target = background.tuned
    LaunchedEffect(target?.key) {
        background.playingKey = null
        playback.player.stop()
        playback.player.clearMediaItems()
        val tuned = target ?: return@LaunchedEffect
        val url = model.streamUrl(tuned.channel, tuned.source) ?: return@LaunchedEffect
        playback.setMuted(!shown)
        playback.play(url, userAgent = tuned.source.player?.userAgent)
        background.playingKey = tuned.key
    }

    if (!inPlayer && !previewShown && allowed) {
        // The window sits bottom right, and moves up to the top right (under the bar) while focus is
        // on something it would cover, such as the end of a row.
        var screenSize by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val up by remember(density) {
            androidx.compose.runtime.derivedStateOf {
                val focus = FocusSpot.bounds ?: return@derivedStateOf false
                if (screenSize == androidx.compose.ui.geometry.Size.Zero) return@derivedStateOf false
                with(density) {
                    val margin = 16.dp.toPx()
                    val right = screenSize.width - 40.dp.toPx()
                    val left = right - PIP_WIDTH.toPx()
                    val bottom = screenSize.height - 32.dp.toPx()
                    val top = bottom - (PIP_WIDTH.toPx() * 9f / 16f) - 32.dp.toPx()
                    val low = androidx.compose.ui.geometry.Rect(left - margin, top - margin, right + margin, bottom + margin)
                    val highTop = PIP_TOP.toPx()
                    val high = androidx.compose.ui.geometry.Rect(left - margin, highTop - margin, right + margin, highTop + (bottom - top) + margin)
                    focus.overlaps(low) && !focus.overlaps(high)
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { screenSize = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }
                .padding(end = 40.dp, bottom = 32.dp, top = PIP_TOP),
            contentAlignment = if (up) Alignment.TopEnd else Alignment.BottomEnd,
        ) {
            if (shown) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .width(PIP_WIDTH)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(2.dp, Palette.cream.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                            .background(Color.Black),
                    ) {
                        PreviewSurface(background)
                        if (!background.live) {
                            Text(
                                background.tuned?.channel?.name.orEmpty(),
                                color = Palette.mute,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.Center).padding(8.dp),
                            )
                        }
                    }
                    ReturnHint("Play/Pause for full screen, hold to close")
                }
            } else if (watching.resume() != null && !inPlayer && (watching.lastIsVod || !pipOn || background.pipDismissed)) {
                // A movie or show was left, or the small window is off: only a reminder how to go back.
                ReturnHint("Play/Pause to resume ${watching.title().orEmpty()}")
            }
        }
    }
}

/** The small window's width: small enough to leave most of a row of posters in view. */
private val PIP_WIDTH = 200.dp

/** Where the window's top goes when it moves up: under the top bar. */
private val PIP_TOP = 88.dp

@Composable
private fun ReturnHint(text: String) {
    Text(
        text,
        color = Palette.text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xB3000000))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** The background stream's picture, with nothing on top. */
@OptIn(UnstableApi::class)
@Composable
fun PreviewSurface(background: BackgroundPlayer, modifier: Modifier = Modifier.fillMaxSize()) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                player = background.playback.player
            }
        },
        modifier = modifier,
    )
}

/**
 * A 16:9 preview of the picked channel. [placeholder] shows while there's no picture yet.
 * The channel changes only when something calls [BackgroundPlayer.tune], never from focus.
 */
@Composable
fun PreviewVideo(
    background: BackgroundPlayer,
    modifier: Modifier = Modifier,
    placeholder: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        PreviewSurface(background)
        if (!background.live) {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF14171E)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = placeholder,
            )
        } else {
            Row(
                Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x99000000))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.hot))
                Spacer(Modifier.width(5.dp))
                Text("Live · muted", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun rememberBackgroundPlayer(model: AppModel, http: OkHttpClient): BackgroundPlayer {
    val context = LocalContext.current
    return remember { BackgroundPlayer(context, http, model) }
}
