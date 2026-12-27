package com.buddyhug.couchside.ui

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.util.UnstableApi
import com.buddyhug.couchside.core.BufferLimits
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.playback.LiveRequests
import com.buddyhug.couchside.core.playback.LiveReturnKey
import com.buddyhug.couchside.core.playback.StartKind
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

    /** Resolve on the key press, so a different highlighted row cannot redirect the shortcut. */
    fun returnTarget(model: AppModel, active: Tuned?): Screen.Player? {
        val route = live ?: return null
        val channel = route.channels.getOrNull(route.index) ?: return null
        if (model.source(route.sourceId) == null) return null
        if (active != null && (route.sourceId != active.source.id || channel.id != active.channel.id)) return null
        return route
    }

    /** A line for the hint on screen: what Play goes back to. */
    fun title(): String? = when (val screen = resume()) {
        is Screen.Player -> screen.channels.getOrNull(screen.index)?.name
        is Screen.VodPlayer -> screen.title
        else -> null
    }
}

/**
 * The app's one live stream, wherever it shows: the preview on Live TV and the Guide, the small
 * window on other screens, and the full-screen player. Going from one to another moves the picture
 * and changes how it plays, but never opens the channel again, which takes seconds and which a
 * provider that allows one stream can refuse. A preview only changes channel when the viewer picks
 * one with OK, not as the focus moves.
 *
 * [BackgroundHost] says what it's for on the screen that's up. Movies, a multiview's tiles and
 * replays have players of their own.
 */
@OptIn(UnstableApi::class)
class BackgroundPlayer(private val context: android.content.Context, private val http: OkHttpClient, private val model: AppModel) {
    /**
     * The player itself, or null until something is first played: making one loads the video
     * decoders, which would hold up the app's start.
     */
    var playback: LivePlayback? by mutableStateOf(null)
        private set

    /** The channel picked, playing or about to. */
    var tuned: Tuned? by mutableStateOf(null)
        private set

    /** The channel that was last opened, for the preview to show the picture or a placeholder. */
    var playingKey: String? by mutableStateOf(null)
        private set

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

    val live: Boolean get() = tuned != null && playingKey == tuned?.key && playback?.state == LivePlayback.State.Playing

    /** What the stream is shown in. */
    enum class Place { PREVIEW, WINDOW, FULL }

    private var place = Place.PREVIEW
    private var limits = BufferLimits.SMALL
    private var appShown = false
    private var paused = false

    /** The player, made now if there isn't one, or again if the decoders to use have changed. */
    fun player(): LivePlayback {
        val software = model.trackPreferences.preferSoftwareDecoders
        playback?.let { if (it.preferSoftwareDecoders == software) return it else it.release() }
        playingKey = null
        return LivePlayback(
            context,
            http,
            model.trackPreferences,
            model.reloads,
            handleAudioFocus = false,
            preferSoftwareDecoders = software,
            bufferLimits = limits,
        ).also {
            it.suit(full = place == Place.FULL, muted = place == Place.PREVIEW, limits)
            it.onFirstPlayed = model::formatPlayed
            if (appShown && !paused) it.start()
            playback = it
        }
    }

    /** Whether [target] is playing already, or about to, and as it would now: opening it would only start it over. */
    fun isOn(target: Tuned): Boolean {
        val player = playback?.takeIf { playingKey == target.key } ?: return false
        val address = model.liveAddress(target.channel, target.source) ?: return false
        return player.carries(address.url) && player.preferSoftwareDecoders == model.trackPreferences.preferSoftwareDecoders
    }

    private val requests = LiveRequests()

    private fun Tuned.identity() = LiveRequests.Target(model.profiles.activeId, source.id, channel.id)

    private fun fullMessage(source: SourceConfig, usage: String) =
        "${source.label} reports $usage. Stop a stream on another device, then press OK."

    /**
     * OK on a new channel starts preview immediately. OK on that exact feed expands it,
     * independently of elapsed time. Save the whole list for Up/Down after a shortcut.
     */
    fun pick(source: SourceConfig, route: Screen.Player, watching: WatchingNow?, expand: (Screen.Player) -> Unit) {
        val channel = route.channels.getOrNull(route.index) ?: return
        if (source.id != route.sourceId || model.source(source.id) != source) return
        val target = Tuned(source, channel)
        if (requests.canExpand(target.identity(), isOn(target))) {
            expand(route)
        } else {
            tune(target)
            watching?.watchingLive(route)
        }
    }

    /** A preview never waits on the provider's account service. */
    fun tune(target: Tuned) {
        val selectedAt = SystemClock.elapsedRealtime()
        requests.preview(target.identity())
        if (!isOn(target)) open(target, StartKind.PREVIEW, selectedAt)
    }

    /** Resolve a fresh address only after the current command has passed its checks. */
    suspend fun select(target: Tuned, action: StartKind, selectedAt: Long) {
        val key = target.identity()
        val retry = action == StartKind.RETRY
        val source = target.source
        val check = source.kind == SourceKind.XTREAM &&
            (retry || (tuned?.source?.id != source.id && model.hasOtherSource(source)))
        requests.select(
            target = key,
            retry = retry,
            alreadyOn = isOn(target),
            eligible = {
                key.viewer == model.profiles.activeId && model.searchSources.any { it == source }
            },
            account = if (check) ({ model.liveAccount(source) }) else null,
        ) { fullUsage -> open(target, action, selectedAt, fullUsage) }
    }

    suspend fun explainFailure(target: Tuned) {
        val player = playback ?: return
        val failure = player.state as? LivePlayback.State.Failed ?: return
        val key = target.identity()
        val usage = requests.diagnose(key) { model.liveAccount(target.source) } ?: return
        if (player === playback && player.state === failure && key.viewer == model.profiles.activeId &&
            model.savedSource(key.source) == target.source
        ) player.fail(fullMessage(target.source, usage))
    }

    private fun open(target: Tuned, action: StartKind, selectedAt: Long, fullUsage: String? = null) {
        val player = player()
        tuned = target
        playingKey = target.key
        if (fullUsage != null) {
            player.fail(fullMessage(target.source, fullUsage), action, selectedAt)
            return
        }
        val address = model.liveAddress(target.channel, target.source)
        if (address == null) {
            player.fail("Couldn't make a stream address for this channel.", action, selectedAt)
        } else {
            player.play(target.source.id, address.url, target.source.player?.userAgent, address.fallback, action, selectedAt)
        }
    }

    /** Lets go of the stream. */
    fun stop() {
        requests.clear()
        if (tuned == null) return
        tuned = null
        playingKey = null
        playback?.clear()
    }

    /** Suits the stream to where it's shown: its sound, and how much of it is kept ahead ([profile] when full screen). */
    fun showIn(place: Place, profile: BufferProfile) {
        val limits = if (place == Place.FULL) BufferLimits.of(profile) else BufferLimits.SMALL
        if (place == this.place && limits == this.limits) return
        this.place = place
        this.limits = limits
        playback?.suit(full = place == Place.FULL, muted = place == Place.PREVIEW, limits)
    }

    /** The app came on screen, or left it: away from it, no stream is held. */
    fun appShown(shown: Boolean) {
        appShown = shown
        if (!paused) playback?.run { if (shown) start() else stop() }
    }

    /** Lets go while a multiview's tiles play their own streams (a provider allows only so many), and goes on after. */
    fun pause(pause: Boolean) {
        if (pause == paused) return
        paused = pause
        if (appShown) playback?.run { if (pause) stop() else start() }
    }

    fun release() {
        requests.clear()
        playback?.release()
        playback = null
        tuned = null
        playingKey = null
    }
}

val LocalBackground = compositionLocalOf<BackgroundPlayer?> { null }
val LocalWatching = compositionLocalOf<WatchingNow?> { null }

/** Opens full screen what [WatchingNow] goes back to, as the remote's Play key does. Null where nothing can. */
val LocalResumeWatching = compositionLocalOf<(() -> Unit)?> { null }

/** A live-only return, separate from resuming a movie. */
internal val LocalReturnLive = compositionLocalOf<(() -> Unit)?> { null }

/**
 * The remote's Play key, taken by the activity before any screen sees it. Compose only hears a key
 * when something on screen holds focus, so a key handler on a screen can miss it (as on the Shield's
 * triangle remote, whose middle button sends Play/Pause).
 */
class PlayKeyHook {
    var resume: (() -> Unit)? = null
    var returnLive: (() -> Unit)? = null
    var background: BackgroundPlayer? = null
    private val back = LiveReturnKey()
    private var playPress: Long? = null
    private var windowAtDown = false

    fun take(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        if (!down && !up) return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            val go = returnLive
            val result = back.handle(
                press = event.downTime,
                firstDown = down && event.repeatCount == 0,
                up = up,
                longPress = event.isLongPress || event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout(),
                cancelled = event.isCanceled,
                available = go != null,
            )
            if (result == LiveReturnKey.Result.OPEN) go?.invoke()
            return result != LiveReturnKey.Result.PASS
        }
        if (event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY) return false
        if (down && event.repeatCount == 0) {
            playPress = null
            val go = resume ?: return false
            if (event.isCanceled) return false
            playPress = event.downTime
            // Only the floating window distinguishes a tap (expand) from a hold (close).
            windowAtDown = background?.pipShown == true
            if (!windowAtDown) go()
            return true
        }
        // A press that already expanded the preview must not also pause the newly shown player.
        if (playPress != event.downTime) return false
        if (up) playPress = null
        if (windowAtDown) {
            windowAtDown = false
            if (!event.isCanceled && resume != null) {
                if (up) resume?.invoke() else background?.dismissPip()
            }
        }
        return true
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
    Screen.Home, is Screen.Browse, is Screen.Posters, is Screen.Collections, is Screen.Collection, is Screen.MovieDetail, is Screen.SeriesDetail, is Screen.Actor,
    is Screen.Search, is Screen.Channels,
    -> true
    else -> false
}

fun isPlayerScreen(screen: Screen): Boolean = screen is Screen.Player || screen is Screen.VodPlayer

/**
 * Says what the [background] stream is for on this [screen], and draws the picture-in-picture
 * window. Leaving a live player, its channel goes on in the small window or in the screen's own
 * preview. A movie's player lets go of it: some providers allow one stream.
 */
@Composable
fun BackgroundHost(
    model: AppModel,
    background: BackgroundPlayer,
    watching: WatchingNow,
    screen: Screen,
    returnLive: (() -> Unit)?,
) {
    androidx.compose.runtime.DisposableEffect(background) { onDispose { background.release() } }
    LifecycleStartEffect(background) {
        background.appShown(true)
        onStopOrDispose { background.appShown(false) }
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
    // A replay can keep the live game going in a corner. A movie can't: let go before its player asks for a stream.
    val keepsLive = (screen as? Screen.VodPlayer)?.replayLive != null
    SideEffect { if (screen is Screen.VodPlayer && !keepsLive) background.stop() }

    // A screen says it has a preview once it's drawn. Until then the stream stays as it was, or
    // leaving the player for Live TV would show it in the small window for a moment, or drop it.
    var drawn by remember { mutableStateOf<Screen?>(null) }
    LaunchedEffect(screen) {
        withFrameNanos { }
        drawn = screen
    }
    val settled = drawn === screen

    // Leaving a live player, or a screen that parked it: the same channel goes on in the small window.
    // Not while a screen's own preview is up: that one decides when its video starts.
    LaunchedEffect(settled, inPlayer, pipOn, previewShown, parked) {
        if (settled && !inPlayer && pipOn && !previewShown && !parked && !watching.lastIsVod && background.tuned == null) {
            watching.liveTuned(model)?.let(background::tune)
        }
    }
    // Nothing to show it in: no preview on screen and the window turned off or kept away.
    LaunchedEffect(settled, inPlayer, previewShown, pipOn, parked) {
        if (settled && !inPlayer && !previewShown && (!pipOn || parked)) background.stop()
    }

    val shown = settled && pipOn && !inPlayer && !previewShown && allowed && background.tuned != null
    SideEffect { background.pipShown = shown }
    val place = when {
        screen is Screen.Player -> BackgroundPlayer.Place.FULL
        shown -> BackgroundPlayer.Place.WINDOW
        settled || keepsLive -> BackgroundPlayer.Place.PREVIEW
        else -> null
    }
    val profile = model.bufferProfile
    SideEffect { place?.let { background.showIn(it, profile) } }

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
                        // The floating window moves to avoid focus. Leave D-pad navigation on the
                        // screen underneath, but accept a direct pointer click on the picture.
                        if (returnLive != null) ExpandPicture(returnLive, Modifier.focusProperties { canFocus = false })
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
            .background(Color(0xB3000000), RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** The background stream's picture, with nothing on top. */
@OptIn(UnstableApi::class)
@Composable
fun PreviewSurface(background: BackgroundPlayer, modifier: Modifier = Modifier.fillMaxSize(), onTop: Boolean = false) {
    val playback = background.playback ?: return
    val player = playback.player
    AndroidView(
        factory = { videoView(it, player, captions = false, onTop = onTop).also { playback.attached() } },
        update = {
            if (it.player !== player) {
                it.player = player
                playback.attached()
            }
        },
        onRelease = { it.player = null },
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
    expandModifier: Modifier = Modifier,
    placeholder: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val expand = LocalReturnLive.current
        if (background.tuned != null) PreviewSurface(background)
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
                    .background(Color(0x99000000), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).background(Palette.hot, CircleShape))
                Spacer(Modifier.width(5.dp))
                Text("Live · muted", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (background.tuned != null && expand != null) ExpandPicture(expand, expandModifier)
    }
}

/** Place the click target over the native PlayerView. Focus never moves or scales its surface. */
@Composable
private fun BoxScope.ExpandPicture(open: () -> Unit, modifier: Modifier = Modifier) {
    val currentOpen by rememberUpdatedState(open)
    FocusSurface(
        onClick = open,
        modifier = modifier.matchParentSize()
            .pointerInput(Unit) { detectTapGestures { currentOpen() } }
            .semantics { contentDescription = "Open live TV full screen" },
        color = Color.Transparent,
        focusedColor = Color.Transparent,
        ring = false,
        grow = 1f,
    ) { focused ->
        if (focused) {
            Box(Modifier.fillMaxSize().border(3.dp, Palette.cream, RoundedCornerShape(14.dp)))
            Text(
                "OK · Full screen",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
fun rememberBackgroundPlayer(model: AppModel, http: OkHttpClient): BackgroundPlayer {
    val context = LocalContext.current
    return remember { BackgroundPlayer(context, http, model) }
}
