package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig
import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import com.buddyhug.couchside.core.playback.StartKind
import com.buddyhug.couchside.playback.PlaybackCapture

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.LocalTextStyle
import com.buddyhug.couchside.core.ChannelRecall
import com.buddyhug.couchside.core.ChannelHops
import com.buddyhug.couchside.core.DoublePressDetector
import com.buddyhug.couchside.core.RemoteGestures
import com.buddyhug.couchside.core.TimeShift
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.BridgeSettings
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.EspnLeagues
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyLayout
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameMatch
import com.buddyhug.couchside.core.fantasy.HomeChannelText
import com.buddyhug.couchside.core.fantasy.IslandColumn
import com.buddyhug.couchside.core.fantasy.LeagueInfo
import com.buddyhug.couchside.core.fantasy.Lineup
import com.buddyhug.couchside.core.fantasy.LiveMultiview
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.Move
import com.buddyhug.couchside.core.fantasy.Multiview
import com.buddyhug.couchside.core.fantasy.MultiviewAudio
import com.buddyhug.couchside.core.fantasy.OverlayAlert
import com.buddyhug.couchside.core.fantasy.OverlayLayout
import com.buddyhug.couchside.core.fantasy.GameReminders
import com.buddyhug.couchside.core.fantasy.CatchUp
import com.buddyhug.couchside.core.fantasy.ChatThreads
import com.buddyhug.couchside.core.fantasy.GameSheet
import com.buddyhug.couchside.core.fantasy.InstantReplay
import com.buddyhug.couchside.core.fantasy.MultiviewLayout
import com.buddyhug.couchside.core.fantasy.SpoilerBuffer
import com.buddyhug.couchside.core.fantasy.TileMove
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.SpoilerShield
import com.buddyhug.couchside.core.fantasy.Stakes
import com.buddyhug.couchside.core.fantasy.StreamGuardian
import com.buddyhug.couchside.core.fantasy.StreamGuardianMode
import com.buddyhug.couchside.core.fantasy.SwearFilter
import com.buddyhug.couchside.core.fantasy.TeamSwitcher
import com.buddyhug.couchside.core.fantasy.ToastSpot
import com.buddyhug.couchside.core.sports.ScoreBarMode
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsKickoff
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.home.MatchupHomeChannel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.playback.FrameRateMatch
import com.buddyhug.couchside.playback.LivePlayback
import com.buddyhug.couchside.core.FrameRateMatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The player's menus: the info panel's own, and the lists it opens. */
private enum class PlayerMenu { OPTIONS, AUDIO, CAPTIONS }

/** How long a channel reached with up or down is on before it counts as watched. */
private const val WATCHED_AFTER_MS = 5_000L

/**
 * A live channel, full screen. Up and down change the channel within the
 * list it came from; OK shows what's on, or tries again after a problem, and
 * OK again while that shows goes to the buttons under it (pause, skip back,
 * favorite, captions, the fantasy panel, chat, the guide and the menu). The
 * remote's menu button opens the menu too, for a stream's audio and captions
 * and the fantasy overlay's layout and look. Back goes back to the list.
 *
 * With a matchup from the fantasy bridge, the overlay sits over the picture
 * (HANDOFF 4.4): right opens the panel, where up and down scroll and left
 * and right change its tab; left opens and closes the island, and holding OK
 * moves it. Back closes the panel, or stops moving the island, first. In side
 * by side, the picture moves into a 16:9 frame beside the columns: the video
 * view stays where it is in the tree and only its frame changes, so the
 * stream doesn't restart.
 */
@Composable
fun PlayerScreen(
    screen: Screen.Player,
    model: AppModel,
    fantasy: FantasyModel?,
    http: OkHttpClient,
    onOpenActor: (com.buddyhug.couchside.data.ActorSummary) -> Unit = {},
    /** Double-press Back: all the way out, to Live TV. */
    onHome: () -> Unit = {},
    /** Double-press Guide: the full TV guide for a source. */
    onFullGuide: (sourceId: String) -> Unit = {},
    /** The past shows of a channel whose source keeps them. */
    onCatchup: (sourceId: String, channel: LiveChannel) -> Unit = { _, _ -> },
    /** Opens an instant replay clip over this player; closing it comes back here. */
    onReplay: (Screen.VodPlayer) -> Unit = {},
    onClose: () -> Unit,
) {
    var activeSourceId by rememberSaveable { mutableStateOf(screen.sourceId) }
    var activeChannels by remember { mutableStateOf(screen.channels) }
    var index by rememberSaveable { mutableIntStateOf(screen.index.coerceIn(0, (screen.channels.size - 1).coerceAtLeast(0))) }
    var preferHls by remember { mutableStateOf(model.trackPreferences.preferHls) }
    val viewer = remember { model.profiles.activeId }
    val source = model.searchSources.firstOrNull { it.id == activeSourceId && viewer == model.profiles.activeId }
    val channels = activeChannels
    if (source == null || channels.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val channel = channels[index.coerceIn(channels.indices)]
    val context = LocalContext.current
    // The preview's and the small window's player too: a channel they show goes on here as it is.
    val live = LocalBackground.current ?: error("No live player")
    val playback = live.playback ?: live.player()
    FrameRateMatch(playback.player, model.frameRateMatching == FrameRateMatching.ALL)
    // Signal check: off each time the player opens, turned on from the menu.
    var signalCheck by rememberSaveable { mutableStateOf(false) }
    var sleepMenu by remember { mutableStateOf(false) }
    var replayMenu by remember { mutableStateOf(false) }
    // The menus open, the top one last: Back closes the top one.
    var menus by remember { mutableStateOf(emptyList<PlayerMenu>()) }
    var multiviewOpen by rememberSaveable { mutableStateOf(false) }
    val streamsAllowed = LiveMultiview.cap(source.maxStreams)
    // Null while it's closed. Saved, so a rebuilt screen (low memory) comes back with its tiles.
    var liveMultiview by rememberSaveable(
        saver = listSaver<MutableState<LiveMultiview?>, Int>(
            // An empty list isn't kept, and a closed one would open again: say it's closed.
            save = { it.value?.save() ?: listOf(-1) },
            restore = { mutableStateOf(LiveMultiview.restore(it)) },
        ),
    ) {
        val count = minOf(streamsAllowed, channels.size)
        mutableStateOf(if (screen.multiview && count >= 2) LiveMultiview.ofFirst(count) else null)
    }
    val liveMultiviewOpen = liveMultiview != null
    var multiviewMenu by remember { mutableStateOf(false) }
    var multiviewLayoutPicker by remember { mutableStateOf(false) }
    var multiviewMode by remember { mutableStateOf(MultiviewMode.Browse) }
    // The channel the focused tile is being flipped to: it opens once the flipping rests.
    var multiviewFlip by remember { mutableStateOf<Int?>(null) }
    var multiviewKeys by remember { mutableIntStateOf(0) }
    var multiviewChrome by remember { mutableStateOf(true) }
    LaunchedEffect(multiviewKeys, liveMultiviewOpen) {
        multiviewChrome = true
        delay(5_000)
        multiviewChrome = false
    }
    fun openFlip() {
        val to = multiviewFlip ?: return
        multiviewFlip = null
        liveMultiview = liveMultiview?.withFocusedChannel(to)
    }
    LaunchedEffect(multiviewFlip) {
        if (multiviewFlip != null) {
            delay(700)
            openFlip()
        }
    }
    fun closeLiveMultiview() {
        liveMultiview = null
        multiviewFlip = null
        multiviewMode = MultiviewMode.Browse
        multiviewMenu = false
    }
    // A multiview's tiles play their own streams, so this one stops before they start.
    val tiled = liveMultiviewOpen || (!IPTV_ONLY && multiviewOpen)
    DisposableEffect(live, tiled) {
        if (tiled) live.pause(true)
        onDispose { }
    }
    DisposableEffect(live) {
        onDispose { live.pause(false) }
    }

    // Holding up or down runs through the channels; only the one it stops on opens.
    val hops = remember { ChannelHops() }
    var lastLoadedChannel by remember { mutableStateOf<Pair<String, String>?>(null) }
    var bannerShows by remember { mutableIntStateOf(0) }
    var bannerVisible by remember { mutableStateOf(true) }
    // The button on the banner the remote is on, once OK has gone to them. Null leaves the keys to the player.
    var barAt by remember { mutableStateOf<Int?>(null) }
    var barKeys by remember { mutableIntStateOf(0) }
    LaunchedEffect(bannerShows, barKeys) {
        bannerVisible = true
        delay(if (barAt == null) 4_000 else 8_000)
        bannerVisible = false
        barAt = null
    }

    // A temporary message about playback or the available stream slots.
    var capacityNotice by remember {
        mutableStateOf(if (screen.multiview && streamsAllowed < 2) "${source.label} allows one stream at a time, so Multiview can't open" else null)
    }
    LaunchedEffect(capacityNotice) {
        if (capacityNotice != null) {
            delay(6_000)
            capacityNotice = null
        }
    }
    // Cancels Retry when this destination changes or leaves composition.
    val retryScope = key(playback, source, channel.id, preferHls) { rememberCoroutineScope() }
    val target = remember(source, channel) { Tuned(source, channel) }
    LaunchedEffect(playback, source, channel.id, preferHls) {
        val currentKey = source.id to channel.id
        val previous = lastLoadedChannel
        val channelChanged = previous != null && previous != currentKey
        val opened = previous == null
        val selectedAt = screen.selectedAt.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        screen.selectedAt = 0L
        val action = if (opened) StartKind.FULL else StartKind.STEP
        try {
            if (channelChanged) delay(hops.waitMs(SystemClock.uptimeMillis()))
            lastLoadedChannel = currentKey
            live.select(target, action, selectedAt)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // Count commands superseded before any media was opened.
            PlaybackCapture.skipped(action, selectedAt)
            throw cancelled
        }
        if (playback.state !is LivePlayback.State.Failed) {
            // For Recent in Live TV: the channel opened counts at once, and one reached with
            // up or down once it's been on a while, so flicking past channels doesn't fill it.
            if (!opened && channelChanged) delay(WATCHED_AFTER_MS)
            model.played(source, channel)
        }
    }
    // The tiles are gone: this stream goes on, by now on the channel that was picked from them.
    LaunchedEffect(live, tiled) {
        if (!tiled) live.pause(false)
    }

    // An account can explain a refusal, but cannot identify a broadcast on another provider.
    LaunchedEffect(playback, playback.state, target) {
        if (playback.state is LivePlayback.State.Failed && source.kind == SourceKind.XTREAM) {
            live.explainFailure(target)
        }
    }

    // The guide still needs a clock on IPTV, but no bridge, game state or panel lists.
    val rawFantasyState = if (IPTV_ONLY) null else fantasy?.store?.state?.collectAsState()?.value
    val settings = if (IPTV_ONLY) null else fantasy?.settings
    val paired = !IPTV_ONLY && fantasy?.paired == true && rawFantasyState?.matchup != null
    val clock = rememberSecondClock(paired)
    val minute by remember(clock) { derivedStateOf { clock.value.truncatedTo(ChronoUnit.MINUTES) } }
    val tools = if (IPTV_ONLY || fantasy == null) null else remember(fantasy) { OverlayTools() }
    val effectiveDelaySec = if (settings == null) 0 else SpoilerShield.effectiveDelaySec(
        enabled = settings.spoilerShield,
        overrideSec = settings.delayOverrideSec,
        measuredSec = playback.measuredDelaySec,
        kind = source.kind,
    )
    val fantasyState = if (tools == null || rawFantasyState == null || settings == null) null else {
        LaunchedEffect(rawFantasyState) { tools.buffer.record(rawFantasyState, Instant.now()) }
        // Only recompose the player when a held play or score is actually released.
        remember(rawFantasyState, effectiveDelaySec, settings.spoilerShield) {
            derivedStateOf(referentialEqualityPolicy()) {
                val behindSec = if (settings.spoilerShield) playback.timeShift.behindSec(SystemClock.elapsedRealtime()) else 0
                tools.buffer.displayed(rawFantasyState, effectiveDelaySec, clock.value, pauseExtraSec = behindSec)
            }
        }.value
    }
    val connected = !IPTV_ONLY && fantasy != null && settings != null && tools != null &&
        rawFantasyState != null && fantasyState != null
    val overlay = connected && paired
    val matchup = fantasyState?.matchup
    val guide = rememberGuide(model, source, channel)
    val program = remember(guide, clock) { derivedStateOf { guide.value?.nowNext(clock.value)?.now } }.value
    val gameOnScreen = if (!connected) null else remember(source.id, source.kind, channel, program, fantasyState.games, fantasyState.matches) {
        fantasyState.matches.firstOrNull {
            FantasyGuide.sourceMatches(it.sourceId, source.kind, source.id) && channel.matchesBridge(it)
        }?.gameId ?: program?.let { GameMatch.gameFor(it.title, it.summary, fantasyState.games.values)?.id }
    }
    val guideCards = if (!connected) emptyList() else remember(fantasyState.games, matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey) {
        FantasyGuide.cards(fantasyState.games.values, matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey)
    }
    var panelOpen by rememberSaveable { mutableStateOf(false) }
    var multiviewFocus by rememberSaveable { mutableIntStateOf(0) }
    var multiviewAudio by remember { mutableStateOf(MultiviewAudio()) }
    var chatOpen by rememberSaveable { mutableStateOf(false) }
    var selectedTaunt by rememberSaveable { mutableIntStateOf(0) }
    var guideOpen by rememberSaveable { mutableStateOf(false) }
    var guideSelected by rememberSaveable { mutableIntStateOf(0) }
    var guideNotice by remember { mutableStateOf<String?>(null) }
    var activeAlert by remember { mutableStateOf<OverlayAlert?>(null) }
    if (!IPTV_ONLY) LaunchedEffect(target) {
        if (activeAlert?.watchGameId?.startsWith("backup:") == true) activeAlert = null
    }
    var pendingBackupMatch by remember(target) { mutableStateOf<ChannelMatch?>(null) }
    var lastAutoTuneAt by remember { mutableStateOf<Instant?>(null) }
    var lastSeenChatId by remember { mutableStateOf(fantasyState?.chat?.lastOrNull()?.id) }
    var previousFantasy by remember { mutableStateOf<FantasyState?>(null) }
    var overrideCard by remember { mutableStateOf<FantasyGuideCard?>(null) }
    var leaguePicker by remember { mutableStateOf<List<LeagueInfo>?>(null) }
    var teamPicker by remember { mutableStateOf(false) }
    // The island focused for ↑/↓ team switching (HANDOFF 4.10), until this time.
    var islandFocusUntil by remember { mutableStateOf<Instant?>(null) }
    // The new team's name on the island after a switch, until this time.
    var teamFlash by remember { mutableStateOf<Pair<String, Instant>?>(null) }
    // Both run out with time: derived from the clock, so they change once, when they do.
    val islandFocused by remember(clock) { derivedStateOf { islandFocusUntil?.isAfter(clock.value) == true } }
    val teamFlashName by remember(clock) { derivedStateOf { teamFlash?.takeIf { it.second.isAfter(clock.value) }?.first } }
    var removeTeamPicker by remember { mutableStateOf(false) }
    // Typing this TV's Sleeper username, from the Teams menu.
    var sleeperEntry by remember { mutableStateOf<TextEntry?>(null) }
    // Adding a public ESPN league from the Teams menu: typing it, and the leagues already added.
    var espnEntry by remember { mutableStateOf<TextEntry?>(null) }
    var espnManage by remember { mutableStateOf<EspnLeagues?>(null) }
    var toastSpotPicker by remember { mutableStateOf(false) }
    var insightsOpen by remember { mutableStateOf(false) }
    var gameSheetOpen by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var moving by remember { mutableStateOf(false) }
    var okHeld by remember { mutableStateOf(false) }
    // Press, double press and hold (RemoteGestures): a press that could be the first of a double waits for the window.
    val doublePress = remember { DoublePressDetector() }
    val pendingPress = remember { HashMap<Int, Job>() }
    val recall = remember { ChannelRecall<Pair<String, String>>() }
    var lastBackMs by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    // Opens the archive at a play, or rewinds the live picture when the archive hasn't got it yet.
    fun startReplay(at: Instant, label: String) {
        scope.launch {
            when (val outcome = model.openReplay(source, channel, at, label)) {
                is ReplayOutcome.Clip -> onReplay(outcome.screen)
                is ReplayOutcome.TooRecent -> {
                    val back = (Duration.between(at, Instant.now()).toMillis() + InstantReplay.LEAD_SECONDS * 1000 - effectiveDelaySec * 1000L)
                        .coerceAtLeast(5_000L)
                    capacityNotice = if (playback.instantReplay(back)) {
                        "Too fresh for the archive · rewound live to the play"
                    } else {
                        "Too fresh for the archive, and this stream can't rewind"
                    }
                }
                ReplayOutcome.NoArchive -> capacityNotice = "No replay: this channel's archive doesn't reach that play"
            }
        }
    }
    val side = overlay && settings.layout == OverlayLayout.SideBySide
    val visibleChat = if (!connected) emptyList() else remember(fantasyState.chat, settings.swearFilter, settings.chatThreadOnly, gameOnScreen) {
        SwearFilter.clean(ChatThreads.view(fantasyState.chat, gameOnScreen, settings.chatThreadOnly), settings.swearFilter)
    }
    if (!IPTV_ONLY && connected) {
        LaunchedEffect(overlay, gameOnScreen, channel.name, effectiveDelaySec) {
            if (overlay) fantasy.sendWatching(gameOnScreen, channel.name, effectiveDelaySec)
        }
        LaunchedEffect(chatOpen, visibleChat.size) {
            if (chatOpen) {
                fantasy.store.markChatRead()
                lastSeenChatId = visibleChat.lastOrNull()?.id
                if (visibleChat.isNotEmpty()) tools.chatList.animateScrollToItem(visibleChat.lastIndex)
            } else {
                val newest = visibleChat.lastOrNull()
                if (newest != null && newest.id != lastSeenChatId) {
                    lastSeenChatId = newest.id
                    activeAlert = OverlayAlert(
                        id = "chat-${newest.id}",
                        badge = "💬",
                        title = newest.teamName.ifBlank { newest.userName },
                        subtitle = newest.text,
                        createdAt = Instant.now(),
                        durationMs = 5_500L,
                    )
                }
            }
        }
        LaunchedEffect(guideOpen) {
            if (guideOpen) {
                model.prefetchWholeLists()
                val onScreenIdx = guideCards.indexOfFirst { it.game.id == gameOnScreen }
                guideSelected = when {
                    onScreenIdx >= 0 -> onScreenIdx
                    guideCards.isEmpty() -> 0
                    else -> guideSelected.coerceIn(guideCards.indices)
                }
                if (guideCards.isNotEmpty()) tools.guideList.scrollToItem(guideSelected)
            } else {
                guideNotice = null
            }
        }
        LaunchedEffect(guideCards.size) {
            if (guideCards.isEmpty()) guideSelected = 0
            else if (guideSelected > guideCards.lastIndex) guideSelected = guideCards.lastIndex
        }
        LaunchedEffect(guideNotice) {
            if (guideNotice != null) {
                delay(3_500)
                guideNotice = null
            }
        }
        LaunchedEffect(activeAlert?.id) {
            val current = activeAlert ?: return@LaunchedEffect
            delay(current.durationMs)
            if (activeAlert?.id == current.id) activeAlert = null
        }
    }
    // A followed team's game starting, in any league. The Sports tab's own store, so it works
    // without a fantasy matchup; then the NFL's kickoff reminders come this way too.
    // Collected rather than read here, so other games' scores don't recompose the player.
    var sportsKickoff by remember { mutableStateOf<SportsKickoff?>(null) }
    if (!IPTV_ONLY && connected) {
        val overlayNow by rememberUpdatedState(overlay)
        LaunchedEffect(fantasy) {
            var previous: SportsState? = null
            fantasy.sports.state.collect { state ->
                val reminders = SportsFollows.nfl(fantasy.settings.remindTeams)
                val followed = if (overlayNow) fantasy.settings.followedTeams - reminders else fantasy.settings.followedTeams + reminders
                SportsFollows.kickoff(previous, state, followed, fantasy.store.state.value.matches, Instant.now())?.let { sportsKickoff = it }
                previous = state
            }
        }
        // A TV that isn't paired has no socket: read the scores here as the Sports tab does, for the toast and the score bar.
        val wantsScores = !fantasy.paired && fantasy.bridge != null && (settings.scoreBar != ScoreBarMode.Off || settings.followedTeams.isNotEmpty())
        LaunchedEffect(wantsScores) {
            while (wantsScores) {
                fantasy.refreshSportsWithoutPairing()
                delay(UNPAIRED_REFRESH_MS)
            }
        }
        LaunchedEffect(sportsKickoff?.alert?.id) {
            val current = sportsKickoff ?: return@LaunchedEffect
            delay(current.alert.durationMs)
            if (sportsKickoff?.alert?.id == current.alert.id) sportsKickoff = null
        }
    }
    val streamCap = if (IPTV_ONLY) 0 else remember(model.sources) { Multiview.streamLimit(model.sources) }
    val multiviewTiles = if (!connected) emptyList() else remember(fantasyState.games, matchup, fantasyState.matches, streamCap) {
        Multiview.tiles(fantasyState.games.values, matchup, fantasyState.matches, streamCap)
    }
    if (!IPTV_ONLY) {
        LaunchedEffect(multiviewOpen) {
            if (multiviewOpen) {
                model.prefetchWholeLists()
            }
        }
        LaunchedEffect(multiviewOpen, multiviewTiles) {
            if (multiviewOpen) {
                snapshotFlow { clock.value }.collect { now ->
                    multiviewAudio = Multiview.pickAudio(multiviewAudio, multiviewTiles, now)
                }
            }
        }
        LaunchedEffect(matchup) {
            val current = matchup ?: return@LaunchedEffect
            withContext(Dispatchers.IO) { MatchupHomeChannel.publish(context, current) }
        }
    }
    BackHandler(enabled = true) {
        // Back twice, quickly, leaves the player whatever is open.
        val now = SystemClock.uptimeMillis()
        val twice = now - lastBackMs in 1..400L
        lastBackMs = now
        if (twice) {
            onHome()
            return@BackHandler
        }
        when {
            gameSheetOpen -> gameSheetOpen = false
            insightsOpen -> insightsOpen = false
            liveMultiviewOpen && multiviewMode != MultiviewMode.Browse -> {
                openFlip()
                multiviewMode = MultiviewMode.Browse
            }
            liveMultiviewOpen -> closeLiveMultiview()
            // The banner's buttons or the banner itself: Back hides them and the stream shows.
            barAt != null -> {
                barAt = null
                bannerVisible = false
            }
            moving -> moving = false
            multiviewOpen -> multiviewOpen = false
            toastSpotPicker -> toastSpotPicker = false
            leaguePicker != null -> leaguePicker = null
            teamPicker -> teamPicker = false
            removeTeamPicker -> removeTeamPicker = false
            overrideCard != null -> overrideCard = null
            guideOpen -> guideOpen = false
            chatOpen -> chatOpen = false
            panelOpen -> panelOpen = false
            bannerVisible && !liveMultiviewOpen -> bannerVisible = false
            else -> onClose()
        }
    }
    // Found once per list: it reads every channel's name, and this screen is redrawn with each score.
    val redZoneIdx = if (IPTV_ONLY) -1 else remember(channels) { channels.indexOfFirst { FantasyGuide.isRedZoneChannel(it.name) } }
    fun showLiveMultiview(next: LiveMultiview) {
        multiviewMode = MultiviewMode.Browse
        multiviewFlip = null
        multiviewOpen = false
        panelOpen = false
        guideOpen = false
        chatOpen = false
        liveMultiview = next
    }
    val streamActions = buildList {
        add(
            MenuAction(if (playback.timeShift.isPaused) "Resume live TV" else "Pause live TV") {
                menus = emptyList()
                playback.togglePause()
            },
        )
        add(
            MenuAction("Back 15s") {
                menus = emptyList()
                if (!playback.instantReplay(TimeShift.SKIP_MS)) {
                    activeAlert = OverlayAlert(
                        id = "rewind-${System.currentTimeMillis()}",
                        badge = "⏪",
                        title = "Can't go back on this stream",
                        subtitle = "Only streams with a live window (HLS) can rewind",
                        createdAt = Instant.now(),
                        durationMs = 3_500L,
                    )
                }
            },
        )
        if (playback.timeShift.behindMs(SystemClock.elapsedRealtime()) > 0L) {
            add(MenuAction("Forward 15s") { menus = emptyList(); playback.skipForward() })
            add(MenuAction("Back to live") { menus = emptyList(); playback.goLive() })
        }
        val insightTitle = program?.title?.takeIf { it.isNotBlank() }
        if (insightTitle != null) {
            add(
                MenuAction("About $insightTitle") {
                    menus = emptyList()
                    insightsOpen = true
                },
            )
        }
        if (channels.size >= 2) {
            add(
                MenuAction("Multiview…") {
                    menus = emptyList()
                    if (streamsAllowed >= 2) {
                        multiviewLayoutPicker = true
                    } else {
                        capacityNotice = "${source.label} allows one stream at a time, so Multiview can't open"
                    }
                },
            )
        }
        // RedZone as one more tile: found in this source's channel list, the way the "Tune NFL RedZone" action finds it.
        if (redZoneIdx >= 0 && redZoneIdx != index && streamsAllowed >= 2) {
            add(
                MenuAction("Add NFL RedZone to Multiview") {
                    menus = emptyList()
                    showLiveMultiview(LiveMultiview(listOf(index, redZoneIdx), MultiviewLayout.SideBySide))
                },
            )
        }
        if (channel.archiveDays > 0) {
            add(
                MenuAction("Catch-up: start over or earlier shows") {
                    menus = emptyList()
                    onCatchup(activeSourceId, channel)
                },
            )
        }
        if (connected && channel.archiveDays > 0 && gameOnScreen != null && fantasyState.plays.any { it.gameId == gameOnScreen }) {
            add(
                MenuAction("Instant replay of a play…") {
                    menus = emptyList()
                    replayMenu = true
                },
            )
        }
        add(MenuAction("Picture size: ${model.pictureSize.label}") { model.changePictureSize(model.pictureSize.next()) })
        add(MenuAction(if (signalCheck) "Signal check: On (hide)" else "Signal check: Off (show)") { signalCheck = !signalCheck; menus = emptyList() })
        add(
            MenuAction(sleepLabel(model.sleepAt)) {
                menus = emptyList()
                sleepMenu = true
            },
        )
        if (source.kind == SourceKind.XTREAM) {
            add(
                MenuAction(if (preferHls) "Stream format: HLS (switch to MPEG-TS)" else "Stream format: MPEG-TS (switch to HLS)") {
                    preferHls = !preferHls
                    model.preferHls(preferHls)
                    menus = emptyList()
                },
            )
        }
        add(
            MenuAction(
                if (playback.preferSoftwareDecoders) {
                    "Decoders: FFmpeg software (switch to Hardware)"
                } else {
                    "Decoders: Hardware + FFmpeg fallback (switch to FFmpeg)"
                },
            ) {
                model.trackPreferences.preferSoftwareDecoders = !playback.preferSoftwareDecoders
                live.player()
                menus = emptyList()
            },
        )
    }
    fun tuneResolved(targetSource: SourceConfig, targetChannel: LiveChannel, closeGuide: Boolean = false) {
        screen.selectedAt = SystemClock.elapsedRealtime()
        val existingIdx = if (targetSource.id == activeSourceId) {
            activeChannels.indexOfFirst { it.id == targetChannel.id }
        } else {
            -1
        }
        if (existingIdx >= 0) {
            index = existingIdx
        } else {
            activeSourceId = targetSource.id
            activeChannels = listOf(targetChannel)
            index = 0
        }
        if (activeSourceId == screen.sourceId) screen.onChannel(targetChannel.id)
        bannerShows += 1
        if (closeGuide) guideOpen = false
    }

    fun tuneRedZone() {
        scope.launch {
            val found = model.resolveRedZone()
            if (found != null) {
                tuneResolved(found.first, found.second, closeGuide = true)
                activeAlert = OverlayAlert(
                    id = "rz-shortcut-${System.currentTimeMillis()}",
                    badge = "🔴",
                    title = "NFL RedZone",
                    subtitle = "Tuned to ${found.second.name}",
                    isRedZone = true,
                    createdAt = Instant.now(),
                    durationMs = 4_000L,
                )
            } else {
                activeAlert = OverlayAlert(
                    id = "rz-missing-${System.currentTimeMillis()}",
                    badge = "ℹ",
                    title = "NFL RedZone not found",
                    subtitle = "No channel named RedZone in your TV sources",
                    createdAt = Instant.now(),
                    durationMs = 4_000L,
                )
            }
        }
    }

    val playerActions = if (IPTV_ONLY || !overlay) {
        streamActions
    } else {
        streamActions + listOf(
            MenuAction("Tune NFL RedZone") {
                menus = emptyList()
                tuneRedZone()
            },
            MenuAction(if (guideOpen) "Hide Fantasy Guide" else "Fantasy Guide") {
                guideOpen = !guideOpen
                menus = emptyList()
            },
            MenuAction(if (multiviewOpen) "Exit Red Zone Multiview" else "Red Zone Multiview") {
                multiviewOpen = !multiviewOpen
                if (multiviewOpen) {
                    guideOpen = false
                    panelOpen = false
                    chatOpen = false
                }
                menus = emptyList()
            },
            MenuAction(if (chatOpen) "Hide Trash Talk" else "Trash Talk") {
                chatOpen = !chatOpen
                menus = emptyList()
            },
            MenuAction(if (settings.autoFollow) "Auto-follow red zone: On" else "Auto-follow red zone: Off") {
                val next = !settings.autoFollow
                fantasy.setAutoFollow(next)
                activeAlert = AlertCenter.autoFollowToggle(next, Instant.now())
                menus = emptyList()
            },
            MenuAction(if (settings.cycleTeams) "Cycle teams: On" else "Cycle teams: Off") {
                val next = !settings.cycleTeams
                fantasy.setCycleTeams(next)
                activeAlert = TeamSwitcher.cycleToggle(next, Instant.now())
                menus = emptyList()
            },
            MenuAction(if (settings.autoFollowOpponents) "Director: Include opponent threats (On)" else "Director: Include opponent threats (Off)") {
                fantasy.setAutoFollowOpponents(!settings.autoFollowOpponents)
                menus = emptyList()
            },
            MenuAction("Stream Guardian: ${settings.streamGuardian.label}") {
                fantasy.setStreamGuardian(settings.streamGuardian.toggled())
                menus = emptyList()
            },
            MenuAction(
                if (settings.spoilerShield) {
                    val tag = if (playback.measuredDelaySec != null && settings.delayOverrideSec == 0) "HLS" else "set"
                    "Spoiler shield: On (${effectiveDelaySec}s · $tag)"
                } else {
                    "Spoiler shield: Off"
                },
            ) {
                fantasy.setSpoilerShield(!settings.spoilerShield)
                menus = emptyList()
            },
            *(gameOnScreen?.let { fantasyState.game(it) }?.let { g ->
                listOf(g.away.abbr, g.home.abbr).map { abbr ->
                    MenuAction(
                        if (abbr.uppercase() in settings.hiddenTeams) "Show $abbr scores again" else "Hide $abbr scores (haven't watched yet)",
                    ) {
                        fantasy.toggleHiddenTeam(abbr)
                        menus = emptyList()
                    }
                }
            } ?: emptyList()).toTypedArray(),
            *(gameOnScreen?.let { fantasyState.game(it) }?.let { g ->
                listOf(g.away.abbr, g.home.abbr).map { abbr ->
                    MenuAction(
                        if (abbr.uppercase() in settings.remindTeams) "Stop kickoff reminders for $abbr" else "Remind me when $abbr games start",
                    ) {
                        fantasy.toggleRemindTeam(abbr)
                        menus = emptyList()
                    }
                }
            } ?: emptyList()).toTypedArray(),
            *(gameOnScreen?.let {
                listOf(
                    MenuAction("Game stats (score, key plays, your players)") {
                        menus = emptyList()
                        gameSheetOpen = true
                    },
                )
            } ?: emptyList()).toTypedArray(),
            MenuAction("Instant replay (−15s)") {
                menus = emptyList()
                val ok = playback.instantReplay(15_000L)
                activeAlert = OverlayAlert(
                    id = "replay-${System.currentTimeMillis()}",
                    badge = "⏪",
                    title = if (ok) "Instant replay (−15s)" else "Instant replay unavailable",
                    subtitle = if (ok) "Jumped back 15 seconds in the live buffer" else "Only HLS streams with a live window can rewind",
                    createdAt = Instant.now(),
                    durationMs = 3_500L,
                )
            },
            MenuAction("Spoiler delay +5s (now ${effectiveDelaySec}s)") {
                val next = (if (settings.delayOverrideSec > 0) settings.delayOverrideSec else effectiveDelaySec) + 5
                fantasy.setSpoilerShield(true)
                fantasy.setDelayOverrideSec(next)
                menus = emptyList()
            },
            MenuAction("Calibrate spoiler shield (Press on snap)") {
                menus = emptyList()
                val nowInstant = Instant.now()
                val latestPlayAt = rawFantasyState.plays.lastOrNull()?.wallTime?.let {
                    runCatching { Instant.parse(it) }.getOrNull()
                }
                val measured = playback.measuredDelaySec
                val calibrated = when {
                    latestPlayAt != null -> SpoilerShield.calibrateSnap(latestPlayAt, nowInstant)
                    measured != null -> measured
                    else -> effectiveDelaySec
                }
                fantasy.setSpoilerShield(true)
                fantasy.setDelayOverrideSec(calibrated)
                activeAlert = OverlayAlert(
                    id = "calibrate-${nowInstant.toEpochMilli()}",
                    badge = "⏱",
                    title = "Spoiler shield calibrated to ${calibrated}s",
                    subtitle = if (latestPlayAt != null) "Aligned to last live play snap" else "Locked to current stream delay",
                    createdAt = nowInstant,
                    durationMs = 4_000L,
                )
            },
            MenuAction("Spoiler delay: Reset to auto") {
                fantasy.setDelayOverrideSec(0)
                menus = emptyList()
            },
            MenuAction(if (settings.chatThreadOnly) "Chat: this game's thread only (show whole league)" else "Chat: whole league (show this game's thread only)") {
                fantasy.setChatThreadOnly(!settings.chatThreadOnly)
                menus = emptyList()
            },
            MenuAction(if (settings.swearFilter) "Swear filter: On (kid-friendly)" else "Swear filter: Off") {
                fantasy.setSwearFilter(!settings.swearFilter)
                menus = emptyList()
            },
            MenuAction("Chat bubbles: ${settings.toastSpot.label}") {
                menus = emptyList()
                toastSpotPicker = true
            },
            MenuAction(if (side) "Layout: Side by side" else "Layout: Overlay") {
                fantasy.setLayout(if (side) OverlayLayout.Overlay else OverlayLayout.SideBySide)
                menus = emptyList()
            },
            MenuAction(if (settings.leagueTheme) "Look: Doo Doo & Chuckles" else "Look: Standard") {
                fantasy.setLeagueTheme(!settings.leagueTheme)
                menus = emptyList()
            },
            MenuAction(if (fantasyState.teams.size > 1) "Teams (${fantasyState.teams.size})" else "Teams") {
                menus = emptyList()
                teamPicker = true
            },
        )
    }
    // The menu has something in it: more than one sound, captions, or the overlay's layout and look.
    val hasOptions = playback.audioTracks.size > 1 || playback.captionTracks.isNotEmpty() || playerActions.isNotEmpty()

    val barButtons = buildList {
        val paused = playback.timeShift.isPaused
        add(BarButton(if (paused) "Play" else "Pause", if (paused) BarIcon.PLAY else BarIcon.PAUSE, filled = paused) { playback.togglePause() })
        add(
            BarButton("Back 15 seconds", BarIcon.BACK) {
                if (!playback.instantReplay(TimeShift.SKIP_MS)) capacityNotice = "This channel's stream can't skip back"
            },
        )
        val favorite = channel.id in model.edits(source).favorites
        add(
            BarButton(if (favorite) "Remove from Favorites" else "Add to Favorites", BarIcon.STAR, filled = favorite) {
                applyEdit(model, source) { it.withFavorite(channel.id, !favorite) }?.let { capacityNotice = it }
            },
        )
        if (playback.captionTracks.isNotEmpty()) {
            add(BarButton("Captions", BarIcon.CAPTIONS) { menus = listOf(PlayerMenu.CAPTIONS) })
        }
        if (overlay) {
            add(BarButton("Fantasy", BarIcon.TROPHY, wide = true) { panelOpen = !panelOpen })
            add(BarButton("Trash Talk", BarIcon.CHAT, wide = true) { chatOpen = !chatOpen })
        }
        add(BarButton("TV guide", BarIcon.LIST, wide = true) { onFullGuide(activeSourceId) })
        if (hasOptions) add(BarButton("Menu", BarIcon.SLIDERS, wide = true) { menus = listOf(PlayerMenu.OPTIONS) })
    }

    /** OK on a banner button. Ones that open something leave the bar; the rest stay on it. */
    fun pressBar() {
        val button = barButtons.getOrNull(barAt ?: return) ?: return
        if (button.wide || button.icon == BarIcon.CAPTIONS) {
            barAt = null
            bannerVisible = false
        } else {
            barKeys += 1
        }
        button.onClick()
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

    val watching = LocalWatching.current
    LaunchedEffect(activeSourceId, index, channels) {
        channels.getOrNull(index)?.let { recall.visit(activeSourceId to it.id) }
        // Play, from another screen, comes back to this channel.
        watching?.watchingLive(Screen.Player(activeSourceId, channels, index.coerceIn(channels.indices), screen.onChannel))
    }

    fun step(by: Int) {
        screen.selectedAt = SystemClock.elapsedRealtime()
        index = Math.floorMod(index + by, channels.size)
        if (activeSourceId == screen.sourceId) screen.onChannel(channels[index].id)
        bannerShows += 1
    }

    /** Leaves the multiview for its focused channel, full screen. */
    fun watchFocusedFull() {
        openFlip()
        val at = liveMultiview?.focusedChannel
        closeLiveMultiview()
        if (at != null && at in channels.indices) {
            screen.selectedAt = SystemClock.elapsedRealtime()
            index = at
            if (activeSourceId == screen.sourceId) screen.onChannel(channels[at].id)
            bannerShows += 1
        }
    }

    // Held Up or Down: one step, then ten channels at a time.
    fun stepHeld(delta: Int, repeat: Int) {
        if (repeat == 0) {
            step(delta)
        } else {
            val jump = RemoteGestures.holdJump(repeat, up = true)
            if (jump != 0) step(delta * jump)
        }
    }

    // Double-press OK: back to the channel before this one, when it's in this list.
    fun lastChannel() {
        val before = recall.recall()
        val at = if (before != null && before.first == activeSourceId) channels.indexOfFirst { it.id == before.second } else -1
        if (at >= 0) {
            screen.selectedAt = SystemClock.elapsedRealtime()
            index = at
            if (activeSourceId == screen.sourceId) screen.onChannel(channels[at].id)
        }
        bannerShows += 1
    }

    /** A key with a double press: [single] runs once the double window has passed, [double] at once on the second press. */
    fun singleOrDouble(key: Int, atMs: Long, single: () -> Unit, double: () -> Unit) {
        if (doublePress.press(key, atMs)) {
            pendingPress.remove(key)?.cancel()
            double()
        } else {
            pendingPress.remove(key)?.cancel()
            pendingPress[key] = scope.launch {
                delay(RemoteGestures.DOUBLE_WINDOW_MS)
                pendingPress.remove(key)
                single()
            }
        }
    }

    fun tuneMatchList(matches: List<ChannelMatch>, label: String, closeGuide: Boolean = false) {
        if (matches.isEmpty()) {
            guideNotice = "No channel matched for $label"
            return
        }
        val best = matches.first()
        if (matches.all { it.sourceId.equals("app", ignoreCase = true) }) {
            guideNotice = "Open this game in ${best.channelName.ifBlank { "its streaming app" }}"
            return
        }
        scope.launch {
            var resolved: Pair<SourceConfig, LiveChannel>? = null
            for (match in matches) {
                resolved = model.resolveMatch(match)
                if (resolved != null) break
            }
            if (resolved == null) {
                guideNotice = "Matched channel (${best.channelName}) isn't in your TV's sources"
                return@launch
            }
            val (targetSource, targetChannel) = resolved
            tuneResolved(targetSource, targetChannel, closeGuide)
        }
    }

    fun tuneGuideCard(card: FantasyGuideCard) {
        if (!connected) return
        val ranked = tools.streamGuardian.rankByHealth(card.matches, Instant.now())
        tuneMatchList(ranked, "${card.game.away.abbr} vs ${card.game.home.abbr}", closeGuide = true)
    }

    fun tuneGameById(gameId: String) {
        if (!connected) return
        val matches = tools.streamGuardian.rankByHealth(fantasyState.matchesFor(gameId), Instant.now())
        val g = fantasyState.game(gameId)
        val label = g?.let { "${it.away.abbr} vs ${it.home.abbr}" } ?: "that game"
        tuneMatchList(matches, label, closeGuide = false)
    }

    // Stream Guardian can suggest another game feed only while this channel is active.
    if (!IPTV_ONLY && connected) {
        LaunchedEffect(playback.diagnostics.rebuffers, source.id, channel.id) {
            if (live.tuned?.key != target.key || playback.state is LivePlayback.State.Failed ||
                playback.diagnostics.rebuffers <= 0 || settings.streamGuardian == StreamGuardianMode.Off
            ) return@LaunchedEffect
            val nowInstant = Instant.now()
            if (!tools.streamGuardian.recordRebuffer(source.id, channel.id, nowInstant)) return@LaunchedEffect
            val gid = gameOnScreen ?: return@LaunchedEffect
            val backup = tools.streamGuardian.pickBackup(source.id, source.kind, channel.id, fantasyState.matchesFor(gid), nowInstant) ?: return@LaunchedEffect
            pendingBackupMatch = backup
            activeAlert = OverlayAlert(
                id = "guardian-prompt-${backup.channelId}-${nowInstant.toEpochMilli()}",
                badge = "🛡️",
                title = "Stream buffering · backup available",
                subtitle = "Switch to ${backup.channelName} (${FantasyGuide.sourceBadge(backup)})",
                watchGameId = "backup:${backup.channelId}",
                createdAt = nowInstant,
                durationMs = 9_000L,
            )
        }
    }
    // OK on the failure panel is always Retry. The guide still offers manual alternatives.
    LaunchedEffect(playback.state, target) {
        if (playback.state !is LivePlayback.State.Failed) return@LaunchedEffect
        barAt = null
        if (activeAlert?.watchGameId?.startsWith("backup:") == true) activeAlert = null
        pendingBackupMatch = null
        if (connected && settings.streamGuardian != StreamGuardianMode.Off && live.tuned?.key == target.key) {
            tools.streamGuardian.recordFailure(source.id, channel.id, Instant.now())
        }
    }

    if (!IPTV_ONLY && connected) {
        // Phone Remote commands from the bridge's web companion (GET /chat -> TV Remote tab).
        // The handler is this composition's: the collector below outlives compositions, and
        // with the one from the first it saw the overlay, layout and delay as they were then.
        val onRemoteCommand by rememberUpdatedState<(ServerMessage.RemoteCommand) -> Unit> { cmd ->
            when (cmd.action) {
                "tune_game" -> cmd.gameId?.let(::tuneGameById)
                "tune_redzone" -> tuneRedZone()
                "toggle_panel" -> if (overlay) panelOpen = !panelOpen
                "toggle_chat" -> if (overlay) chatOpen = !chatOpen
                "toggle_guide" -> if (overlay) guideOpen = !guideOpen
                "toggle_multiview" -> if (overlay) {
                    multiviewOpen = !multiviewOpen
                    if (multiviewOpen) {
                        guideOpen = false
                        panelOpen = false
                        chatOpen = false
                    }
                }
                "toggle_layout" -> if (overlay) {
                    fantasy.setLayout(if (settings.layout == OverlayLayout.SideBySide) OverlayLayout.Overlay else OverlayLayout.SideBySide)
                }
                "toggle_island" -> if (overlay) fantasy.setIsland(open = !settings.islandOpen)
                "adjust_delay" -> {
                    val delta = cmd.delayDeltaSec ?: 0
                    val base = if (settings.delayOverrideSec > 0) settings.delayOverrideSec else effectiveDelaySec
                    val next = (base + delta).coerceIn(0, 180)
                    fantasy.setSpoilerShield(next > 0)
                    fantasy.setDelayOverrideSec(next)
                }
                "set_delay" -> {
                    val next = (cmd.delaySec ?: 0).coerceIn(0, 180)
                    fantasy.setSpoilerShield(next > 0)
                    fantasy.setDelayOverrideSec(next)
                }
            }
        }
        LaunchedEffect(fantasy) {
            fantasy.remoteCommands.collect { onRemoteCommand(it) }
        }

        // Tuned to a game that's already on: say what has happened (the Game stats sheet has the rest).
        var lastCatchUpGame by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(gameOnScreen, overlay, settings.catchUp) {
            val id = gameOnScreen
            if (!overlay || !settings.catchUp || id == null || id == lastCatchUpGame) return@LaunchedEffect
            lastCatchUpGame = id
            GameSheet.build(fantasyState, id, Instant.now(), ZoneId.systemDefault())
                ?.let { CatchUp.alert(it, Instant.now()) }
                ?.let { if (activeAlert == null) activeAlert = it }
        }

        // Recent points per player, so a play can show every side of it (HANDOFF 4.10).
        val stakes = remember { Stakes() }
        LaunchedEffect(fantasyState, overlay) {
            if (!overlay) {
                previousFantasy = null
                activeAlert = null
                return@LaunchedEffect
            }
            val nowInstant = Instant.now()
            stakes.record(previousFantasy, fantasyState, nowInstant)
            val decision = AlertCenter.evaluate(
                before = previousFantasy,
                after = fantasyState,
                gameOnScreen = gameOnScreen,
                autoFollow = settings.autoFollow,
                now = nowInstant,
                includeOpponents = settings.autoFollowOpponents,
                lastAutoTuneAt = lastAutoTuneAt,
                stakes = stakes,
            )
            val kickoff = if (decision.alert == null) GameReminders.kickoff(previousFantasy, fantasyState, settings.remindTeams, nowInstant) else null
            val otherTeam = if (decision.alert == null && kickoff == null) AlertCenter.otherTeams(previousFantasy, fantasyState, nowInstant, stakes) else null
            previousFantasy = fantasyState
            (decision.alert ?: kickoff ?: otherTeam)?.let { alert ->
                // A score on the game you're watching, on a channel with an archive: Rewind replays it.
                val offer = alert.replayAt != null && alert.replayGameId == gameOnScreen && channel.archiveDays > 0
                activeAlert = if (offer) alert.copy(subtitle = "${alert.subtitle} · Rewind = replay".trimStart(' ', '·'), durationMs = 10_000L) else alert
            }
            decision.autoTuneGameId?.let { target ->
                lastAutoTuneAt = nowInstant
                tuneGameById(target)
            }
        }

        // A starter listed out, on any followed team: once the toast's place is free. Not behind the
        // spoiler shield, since it's news to act on before kickoff and gives no score away.
        LaunchedEffect(rawFantasyState, activeAlert == null, overlay, settings.starterOutAlerts) {
            if (!overlay || !settings.starterOutAlerts || activeAlert != null) return@LaunchedEffect
            val notice = fantasy.starterOut.next(rawFantasyState, Instant.now(), ZoneId.systemDefault()) ?: return@LaunchedEffect
            fantasy.starterOut.shown(notice)
            activeAlert = notice.alert
        }
    }

    /** Typing a public ESPN league; its teams to pick from follow (EspnTeamPicker). */
    fun findEspn(): TextEntry = espnLeagueEntry { typed ->
        fantasy?.findEspnLeague(typed) { activeAlert = teamsNotice("espn", "Couldn't read that league", it) }
    }

    /** Says which team is now active: the island shows its name for a moment, as the mockup's does. */
    fun announceTeam(teamKey: String) {
        // The spoiler-shielded view, so nothing here is further on than the stream.
        val team = fantasyState?.team(teamKey) ?: return
        teamFlash = TeamSwitcher.name(team) to Instant.now().plusMillis(TeamSwitcher.NAME_FLASH_MS)
    }

    if (!IPTV_ONLY && connected) {
        // Cycle teams (HANDOFF 4.10): every 10 seconds, the next followed team that's playing.
        // Off by default; it never touches the stream, and waits while a menu or the chat is open.
        LaunchedEffect(settings.cycleTeams, overlay) {
            if (!settings.cycleTeams || !overlay) return@LaunchedEffect
            while (true) {
                delay(TeamSwitcher.CYCLE_MS)
                if (menus.isNotEmpty() || teamPicker || sleeperEntry != null || espnEntry != null || espnManage != null || fantasy.espnPick != null || chatOpen || guideOpen || moving) continue
                val next = TeamSwitcher.nextLive(fantasy.store.state.value) ?: continue
                if (fantasy.selectTeam(next)) announceTeam(next)
            }
        }
    }

    fun moveIsland(move: Move) {
        if (!connected) return
        if (side) {
            when (move) {
                Move.Left -> fantasy.setIsland(column = IslandColumn.Left)
                Move.Right -> fantasy.setIsland(column = IslandColumn.Right)
                else -> Unit
            }
        } else {
            fantasy.setIsland(spot = FantasyLayout.move(settings.islandSpot, move))
        }
    }

    val density = LocalDensity.current
    val fantasyColors = if (connected) FantasyColors.forSettings(settings) else null
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(if (side && fantasyColors != null) fantasyColors.backdrop else Color.Black)
            .focusRequester(focus)
            .onKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                // OK acts when it's let go, so holding it can move the island instead.
                if (event.type == KeyEventType.KeyUp) {
                    if (!ok) return@onKeyEvent false
                    when {
                        okHeld -> okHeld = false
                        moving -> moving = false
                        barAt != null -> pressBar()
                        liveMultiviewOpen -> {
                            multiviewKeys += 1
                            if (multiviewMode != MultiviewMode.Browse) {
                                openFlip()
                                multiviewMode = MultiviewMode.Browse
                            } else {
                                // The press gives this tile the sound at once: a double press does too, so it needn't wait.
                                val twice = doublePress.press(code, event.nativeKeyEvent.eventTime)
                                liveMultiview = liveMultiview?.let { if (twice) it.emphasized() else it.listenToFocus() }
                            }
                        }
                        overlay && multiviewOpen -> {
                            val tile = multiviewTiles.getOrNull(multiviewFocus)
                            if (tile != null && tile.usesStream) {
                                multiviewAudio = Multiview.selectManually(tile.game.id, Instant.now())
                            }
                        }
                        overlay && guideOpen -> guideCards.getOrNull(guideSelected)?.let(::tuneGuideCard)
                        overlay && chatOpen -> {
                            val (rawLabel, kind) = QUICK_TAUNTS[selectedTaunt.coerceIn(QUICK_TAUNTS.indices)]
                            val text = if (kind == "gloat") {
                                if (settings.leagueTheme) "Chuckle 😂🤣" else "Let's go!! 🔥"
                            } else {
                                rawLabel
                            }
                            fantasy.sendChat(text, kind = kind, gameId = gameOnScreen)
                        }
                        playback.state is LivePlayback.State.Failed -> {
                            val selectedAt = SystemClock.elapsedRealtime()
                            retryScope.launch {
                                live.select(target, StartKind.RETRY, selectedAt)
                            }
                        }
                        overlay && activeAlert?.watchGameId != null -> {
                            val watchId = activeAlert!!.watchGameId!!
                            activeAlert = null
                            if (watchId.startsWith("backup:")) {
                                val backup = pendingBackupMatch
                                pendingBackupMatch = null
                                if (backup != null) tuneMatchList(listOf(backup), backup.channelName, closeGuide = false)
                            } else {
                                tuneGameById(watchId)
                            }
                        }
                        !multiviewOpen && sportsKickoff?.alert?.watchGameId != null -> {
                            val kickoff = sportsKickoff!!
                            sportsKickoff = null
                            tuneMatchList(kickoff.channels, kickoff.alert.title)
                        }
                        else -> singleOrDouble(
                            code,
                            event.nativeKeyEvent.eventTime,
                            single = {
                                if (bannerVisible) {
                                    barAt = 0
                                    barKeys += 1
                                } else {
                                    bannerShows += 1
                                }
                            },
                            double = ::lastChannel,
                        )
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (ok) {
                    // A hold that opened a menu was let go there, not here: a new press starts afresh.
                    if (event.nativeKeyEvent.repeatCount == 0) okHeld = false
                    if (event.nativeKeyEvent.repeatCount > 0 && !okHeld && !moving) {
                        barAt = null
                        if (liveMultiviewOpen) {
                            openFlip()
                            multiviewMode = MultiviewMode.Browse
                            multiviewMenu = true
                            okHeld = true
                        } else if (guideOpen) {
                            val card = guideCards.getOrNull(guideSelected)
                            if (card != null && card.matches.isNotEmpty()) overrideCard = card
                            okHeld = true
                        } else if (overlay) {
                            moving = true
                            okHeld = true
                        } else if (hasOptions) {
                            // No fantasy overlay: holding OK opens the menu.
                            menus = listOf(PlayerMenu.OPTIONS)
                            okHeld = true
                        }
                    }
                    return@onKeyEvent true
                }
                val bar = barAt
                if (bar != null) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> barAt = (bar - 1).coerceAtLeast(0)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> barAt = (bar + 1).coerceAtMost(barButtons.lastIndex)
                        // Up or Down leaves the buttons, and the next press changes the channel again.
                        // Any other key leaves them too, and does what it always does.
                        else -> barAt = null
                    }
                    barKeys += 1
                    if (code in PANEL_KEYS) return@onKeyEvent true
                }
                if (overlay && moving) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> moveIsland(Move.Left)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> moveIsland(Move.Right)
                        KeyEvent.KEYCODE_DPAD_UP -> moveIsland(Move.Up)
                        KeyEvent.KEYCODE_DPAD_DOWN -> moveIsland(Move.Down)
                        else -> return@onKeyEvent false
                    }
                    return@onKeyEvent true
                }
                val mv = liveMultiview
                if (mv != null) {
                    val repeat = event.nativeKeyEvent.repeatCount
                    val arrow = when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> TileMove.Left
                        KeyEvent.KEYCODE_DPAD_RIGHT -> TileMove.Right
                        KeyEvent.KEYCODE_DPAD_UP -> TileMove.Up
                        KeyEvent.KEYCODE_DPAD_DOWN -> TileMove.Down
                        else -> null
                    }
                    // As in the player: one channel, then ten at a time while it's held.
                    fun flip(delta: Int) {
                        val from = multiviewFlip ?: mv.focusedChannel ?: return
                        val by = if (repeat == 0) delta else delta * RemoteGestures.holdJump(repeat, up = true)
                        if (by != 0) multiviewFlip = mv.channelAfter(from, by, channels.size)
                    }
                    when {
                        arrow != null && multiviewMode == MultiviewMode.Channel -> when (arrow) {
                            TileMove.Up -> flip(-1)
                            TileMove.Down -> flip(1)
                            else -> Unit
                        }
                        // A held arrow keeps resizing, at a pace the eye can follow.
                        arrow != null && multiviewMode == MultiviewMode.Resize ->
                            if (repeat % 4 == 0) liveMultiview = mv.resized(bigger = arrow == TileMove.Right || arrow == TileMove.Up)
                        arrow != null && multiviewMode == MultiviewMode.MoveWindow -> liveMultiview = mv.cornerMoved(arrow)
                        arrow != null -> {
                            openFlip()
                            liveMultiview = liveMultiview?.moved(arrow)
                        }
                        code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_PAGE_UP -> flip(1)
                        code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN -> flip(-1)
                        code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (repeat % 4 == 0) liveMultiview = mv.resized(bigger = true)
                        code == KeyEvent.KEYCODE_MEDIA_REWIND -> if (repeat % 4 == 0) liveMultiview = mv.resized(bigger = false)
                        code == KeyEvent.KEYCODE_MENU -> if (repeat == 0) watchFocusedFull()
                        else -> return@onKeyEvent false
                    }
                    multiviewKeys += 1
                    return@onKeyEvent true
                }
                if (overlay && multiviewOpen) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (multiviewFocus % 2 == 1) multiviewFocus -= 1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (multiviewFocus % 2 == 0 && multiviewFocus + 1 < multiviewTiles.size) multiviewFocus += 1
                        KeyEvent.KEYCODE_DPAD_UP -> if (multiviewFocus >= 2) multiviewFocus -= 2
                        KeyEvent.KEYCODE_DPAD_DOWN -> if (multiviewFocus < 2 && multiviewFocus + 2 < multiviewTiles.size) multiviewFocus += 2
                        KeyEvent.KEYCODE_MENU -> {
                            val tile = multiviewTiles.getOrNull(multiviewFocus)
                            multiviewOpen = false
                            if (tile != null && tile.match != null) {
                                tuneGameById(tile.game.id)
                            }
                        }
                        else -> return@onKeyEvent false
                    }
                    return@onKeyEvent true
                }
                if (overlay && guideOpen) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (guideSelected > 0) {
                            guideSelected -= 1
                            scope.launch { tools.guideList.animateScrollToItem(guideSelected) }
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (guideSelected < guideCards.lastIndex) {
                            guideSelected += 1
                            scope.launch { tools.guideList.animateScrollToItem(guideSelected) }
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_GUIDE -> guideOpen = false
                        KeyEvent.KEYCODE_MENU -> guideCards.getOrNull(guideSelected)?.takeIf { it.matches.isNotEmpty() }?.let { overrideCard = it }
                        KeyEvent.KEYCODE_DPAD_UP -> Unit
                        else -> return@onKeyEvent false
                    }
                    return@onKeyEvent true
                }
                if (overlay && chatOpen) {
                    val rows = with(density) { 104.dp.toPx() }
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> scope.launch { tools.chatList.animateScrollBy(-rows) }
                        KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { tools.chatList.animateScrollBy(rows) }
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (selectedTaunt > 0) selectedTaunt -= 1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (selectedTaunt < QUICK_TAUNTS.lastIndex) selectedTaunt += 1 else chatOpen = false
                        else -> Unit
                    }
                    if (code in PANEL_KEYS) return@onKeyEvent true
                }
                if (overlay && panelOpen) {
                    val rows = with(density) { 104.dp.toPx() }
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> scope.launch { tools.lists[tab].animateScrollBy(-rows) }
                        KeyEvent.KEYCODE_DPAD_DOWN -> scope.launch { tools.lists[tab].animateScrollBy(rows) }
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (tab > 0) tab -= 1 else panelOpen = false
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (tab < 2) tab += 1
                        else -> Unit
                    }
                    if (code in PANEL_KEYS) return@onKeyEvent true
                }
                if (overlay && islandFocusUntil?.isAfter(Instant.now()) == true) {
                    val delta = TeamSwitcher.islandStep(code == KeyEvent.KEYCODE_DPAD_UP, code == KeyEvent.KEYCODE_DPAD_DOWN)
                    if (delta != null) {
                        fantasy.stepTeam(delta)?.let { announceTeam(it) }
                        islandFocusUntil = Instant.now().plusMillis(TeamSwitcher.ISLAND_FOCUS_MS)
                        return@onKeyEvent true
                    }
                    // Any other key ends the focus and does what it always does (← is handled below).
                    if (code != KeyEvent.KEYCODE_DPAD_LEFT) islandFocusUntil = null
                }
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> stepHeld(-1, event.nativeKeyEvent.repeatCount)
                    KeyEvent.KEYCODE_DPAD_DOWN -> stepHeld(1, event.nativeKeyEvent.repeatCount)
                    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> stepHeld(1, event.nativeKeyEvent.repeatCount)
                    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> stepHeld(-1, event.nativeKeyEvent.repeatCount)
                    // Menu: press is Options, double press Teams, hold flips the layout (Overlay / Side by side).
                    KeyEvent.KEYCODE_MENU -> {
                        val repeat = event.nativeKeyEvent.repeatCount
                        val options = { if (hasOptions) menus = listOf(PlayerMenu.OPTIONS) else bannerShows += 1 }
                        when {
                            repeat > 0 -> if (repeat == 1 && overlay) {
                                fantasy.setLayout(if (side) OverlayLayout.Overlay else OverlayLayout.SideBySide)
                            }
                            !overlay -> options()
                            else -> singleOrDouble(
                                code,
                                event.nativeKeyEvent.eventTime,
                                single = options,
                                double = {
                                    menus = emptyList()
                                    teamPicker = true
                                },
                            )
                        }
                    }
                    // A remote's own CC or audio-track button goes straight to its list.
                    KeyEvent.KEYCODE_CAPTIONS ->
                        if (playback.captionTracks.isNotEmpty()) menus = listOf(PlayerMenu.CAPTIONS) else bannerShows += 1
                    // A remote's transport keys: pause and resume, skip back or forward 15 seconds.
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY ->
                        if (event.nativeKeyEvent.repeatCount == 0) {
                            val paused = playback.timeShift.isPaused
                            if (code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && paused == (code == KeyEvent.KEYCODE_MEDIA_PAUSE)) Unit else playback.togglePause()
                        }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> if (event.nativeKeyEvent.repeatCount == 0) {
                        // While a score alert offers a replay, Rewind takes it.
                        val offer = activeAlert?.takeIf { it.replayAt != null && it.replayGameId == gameOnScreen && channel.archiveDays > 0 }
                        if (offer != null) {
                            activeAlert = null
                            startReplay(offer.replayAt!!, offer.title)
                        } else {
                            playback.instantReplay(TimeShift.SKIP_MS)
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (event.nativeKeyEvent.repeatCount == 0) {
                        if (!playback.skipForward(TimeShift.SKIP_MS)) playback.goLive()
                    }
                    KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK ->
                        if (playback.audioTracks.size > 1) menus = listOf(PlayerMenu.AUDIO) else bannerShows += 1
                    // Guide opens the full TV guide directly in IPTV. A paired overlay also has a guide strip.
                    KeyEvent.KEYCODE_GUIDE -> if (event.nativeKeyEvent.repeatCount > 0) {
                        Unit
                    } else if (IPTV_ONLY) {
                        onFullGuide(activeSourceId)
                    } else if (overlay) {
                        singleOrDouble(
                            code,
                            event.nativeKeyEvent.eventTime,
                            single = { guideOpen = !guideOpen },
                            double = { onFullGuide(activeSourceId) },
                        )
                    } else {
                        bannerShows += 1
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (overlay) panelOpen = true else bannerShows += 1
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (event.nativeKeyEvent.repeatCount > 0) {
                        // Hold: shut the island at once.
                        if (event.nativeKeyEvent.repeatCount == 1 && overlay) {
                            islandFocusUntil = null
                            fantasy.setIsland(open = false)
                        }
                    } else if (overlay) {
                        val focused = islandFocusUntil?.isAfter(Instant.now()) == true
                        when (TeamSwitcher.islandLeft(settings.islandOpen, focused, fantasyState.teams.size)) {
                            TeamSwitcher.IslandLeft.Open -> {
                                fantasy.setIsland(open = true)
                                if (fantasyState.teams.size >= 2) islandFocusUntil = Instant.now().plusMillis(TeamSwitcher.ISLAND_FOCUS_MS)
                            }
                            TeamSwitcher.IslandLeft.Focus -> islandFocusUntil = Instant.now().plusMillis(TeamSwitcher.ISLAND_FOCUS_MS)
                            TeamSwitcher.IslandLeft.Close -> {
                                islandFocusUntil = null
                                fantasy.setIsland(open = false)
                            }
                        }
                    } else {
                        bannerShows += 1
                    }
                    KeyEvent.KEYCODE_INFO -> bannerShows += 1
                    // The mockup's Y: the next followed team (HANDOFF 4.10). Never touches the stream.
                    // Press: next team. Double press: the one before. Hold: Cycle teams on or off.
                    KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_Y -> {
                        val repeat = event.nativeKeyEvent.repeatCount
                        when {
                            repeat > 0 -> if (repeat == 1 && overlay) {
                                val on = !settings.cycleTeams
                                fantasy.setCycleTeams(on)
                                activeAlert = TeamSwitcher.cycleToggle(on, Instant.now())
                            }
                            !overlay -> bannerShows += 1
                            else -> singleOrDouble(
                                code,
                                event.nativeKeyEvent.eventTime,
                                single = {
                                    val next = fantasy.stepTeam(1)
                                    if (next != null) announceTeam(next) else bannerShows += 1
                                },
                                double = {
                                    val before = fantasy.stepTeam(-1)
                                    if (before != null) announceTeam(before) else bannerShows += 1
                                },
                            )
                        }
                    }
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(),
    ) {
        if (IPTV_ONLY || !connected || fantasyColors == null) {
            LivePicture(playback, model, channel, capacityNotice, Modifier.fillMaxSize())
        } else {
            val units = OverlayUnits(maxWidth.value / FantasyLayout.WIDTH)
            val bug = if (overlay) fantasyState.game(gameOnScreen) else null
            val frame = if (side) {
                val under = (if (bug != null) FantasyLayout.UNDER_ISLAND + SCOREBUG_HEIGHT else 0f) +
                    (if (guideOpen) FantasyLayout.UNDER_ISLAND + FantasyLayout.GUIDE_HEIGHT else 0f)
                FantasyLayout.picture(
                    leftOpen = chatOpen || settings.islandColumn == IslandColumn.Left,
                    rightOpen = panelOpen || settings.islandColumn == IslandColumn.Right,
                    under = under,
                )
            } else {
                FantasyLayout.fullScreen
            }
            val moveSpec = tween<Float>(350)
            val x by animateFloatAsState(frame.x, moveSpec, label = "x")
            val y by animateFloatAsState(frame.y, moveSpec, label = "y")
            val w by animateFloatAsState(frame.width, moveSpec, label = "w")
            val h by animateFloatAsState(frame.height, moveSpec, label = "h")
            // Read while laying out, not composing, so the frame's animation doesn't recompose the screen.
            val videoShape = RoundedCornerShape(units.dp(if (side) 14f else 0f))
            val picture = Modifier
                .offset { IntOffset(units.dp(x).roundToPx(), units.dp(y).roundToPx()) }
                .layout { measurable, _ ->
                    val width = units.dp(w).roundToPx()
                    val height = units.dp(h).roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(width, height))
                    layout(width, height) { placeable.place(0, 0) }
                }
                .then(
                    if (side) Modifier.clip(videoShape).border(1.dp, fantasyColors.line, videoShape)
                    else Modifier,
                )
            LivePicture(playback, model, channel, capacityNotice, picture)
            if (overlay && matchup != null) {
                CompositionLocalProvider(
                    LocalFantasyColors provides fantasyColors,
                    LocalOverlayUnits provides units,
                    // The theme's 24 sp line height is far too tall for the overlay's small
                    // type, and showed when a line wrapped: space lines by their own size.
                    LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 1.3.em),
                ) {
                    if (multiviewOpen) {
                        MultiviewView(
                            tiles = multiviewTiles,
                            activeAudioGameId = multiviewAudio.activeGameId,
                            focusedIndex = multiviewFocus,
                            streamCap = streamCap,
                            model = model,
                            http = http,
                            now = minute,
                        )
                    } else {
                        FantasyLayer(
                            fantasyState,
                            matchup,
                            side = side,
                            panelOpen = panelOpen,
                            chatOpen = chatOpen,
                            chatMessages = visibleChat,
                            chatList = tools.chatList,
                            selectedTaunt = selectedTaunt,
                            myDelaySec = effectiveDelaySec,
                            guideOpen = guideOpen,
                            guideCards = guideCards,
                            guideSelected = guideSelected,
                            guideList = tools.guideList,
                            guideNotice = guideNotice,
                            activeAlert = activeAlert,
                            tab = tab,
                            lists = tools.lists,
                            moving = moving,
                            bannerVisible = bannerVisible,
                            gameOnScreen = gameOnScreen,
                            bug = bug,
                            pictureBottom = { y + h },
                            pictureX = { x },
                            channel = channel,
                            now = minute,
                            clock = clock,
                            island = settings,
                            islandFocused = islandFocused,
                            teamFlash = teamFlashName,
                        )
                    }
                }
            }
        }
        liveMultiview?.let { mv ->
            // No tile left to show (the channel list changed under it): close, so the main player
            // starts again instead of leaving a black screen.
            if (mv.slots.none { it in channels.indices }) {
                LaunchedEffect(Unit) { closeLiveMultiview() }
            }
            LiveMultiviewView(
                state = mv,
                channels = channels,
                source = source,
                mode = multiviewMode,
                pending = multiviewFlip?.let { channels.getOrNull(it) },
                chrome = multiviewChrome,
                model = model,
                http = http,
            )
        }
        if (!IPTV_ONLY && connected && fantasyColors != null) {
            val units = OverlayUnits(maxWidth.value / FantasyLayout.WIDTH)
            val bug = if (overlay) fantasyState.game(gameOnScreen) else null
            // The fantasy overlay's own scorebug, for the NFL, takes this bar's place.
            if (settings.scoreBar != ScoreBarMode.Off) {
                CompositionLocalProvider(LocalFantasyColors provides fantasyColors, LocalOverlayUnits provides units) {
                    SportsScoreBar(
                        fantasy, channel, source.id, source.kind, program,
                        delaySec = effectiveDelaySec,
                        covered = bug != null || bannerVisible || guideOpen || liveMultiviewOpen || multiviewOpen,
                        isBehind = { settings.spoilerShield && playback.timeShift.isBehind(it) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = units.dp(SCOREBUG_BOTTOM)),
                    )
                }
            }
            val sportsToast = sportsKickoff?.alert
            if (sportsToast != null && activeAlert == null && !liveMultiviewOpen && !multiviewOpen) {
                CompositionLocalProvider(LocalFantasyColors provides fantasyColors, LocalOverlayUnits provides units) {
                    AlertToast(sportsToast, Modifier.align(Alignment.TopCenter).padding(top = units.dp(FantasyLayout.MARGIN)))
                }
            }
        }
        if (signalCheck && !liveMultiviewOpen) {
            SignalCheckOverlay(playback, Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 48.dp))
        }
        // Over the banner's lines, or the scorebug's place along the bottom.
        BehindLive(playback, Modifier.align(Alignment.BottomCenter).padding(bottom = if (bannerVisible) 176.dp else if (guideOpen) 134.dp else 72.dp))
        AnimatedVisibility(
            bannerVisible && !liveMultiviewOpen,
            Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ChannelBanner(
                channel,
                source,
                model,
                "${index + 1} of ${channels.size}",
                playback.diagnostics.summary(),
                barButtons,
                barAt,
            )
        }
    }

    PlayerMenus(menus, channel, playback, playerActions, onMenus = { menus = it })
    if (sleepMenu) SleepMenu(model, onDismiss = { sleepMenu = false })
    if (connected && replayMenu) {
        val game = gameOnScreen
        val recent = fantasyState.plays
            .filter { it.gameId == game }
            .mapNotNull { play -> runCatching { Instant.parse(play.wallTime) }.getOrNull()?.let { play to it } }
            .sortedByDescending { it.second }
            .take(6)
        ActionMenu(
            title = "Instant replay",
            actions = recent.map { (play, at) ->
                MenuAction(play.text.ifBlank { "Play" }.take(80)) { startReplay(at, play.text) }
            } + listOf(MenuAction("Close") {}),
            onDismiss = { replayMenu = false },
        )
    }

    if (multiviewLayoutPicker) {
        ActionMenu(
            title = "Multiview",
            actions = MultiviewLayout.entries.filter { it != MultiviewLayout.Featured && it != MultiviewLayout.Grid || streamsAllowed >= 3 && channels.size >= 3 }.map { layout ->
                MenuAction(layout.label) {
                    val before = recall.previous?.takeIf { it.first == activeSourceId }?.second
                    val previous = channels.indexOfFirst { it.id == before }.takeIf { before != null && it >= 0 }
                    showLiveMultiview(LiveMultiview.open(layout, index, previous, channels.size, streamsAllowed))
                }
            },
            onDismiss = { multiviewLayoutPicker = false },
        )
    }
    if (multiviewMenu) {
        liveMultiview?.let { mv ->
            LiveMultiviewMenu(
                mv,
                channels,
                cap = minOf(streamsAllowed, channels.size),
                redZone = redZoneIdx.takeIf { it >= 0 && it !in mv.slots },
                onChange = { liveMultiview = it },
                onMode = { multiviewMode = it },
                onFull = ::watchFocusedFull,
                onExit = ::closeLiveMultiview,
                onDismiss = {
                    multiviewMenu = false
                    multiviewKeys += 1
                },
            )
        }
    }

    if (!IPTV_ONLY && connected) {
        overrideCard?.let { card ->
            val actions = buildList {
                for (m in card.matches) {
                    val label = buildString {
                        if (m.isManual) append("★ ")
                        append(FantasyGuide.sourceBadge(m))
                        if (FantasyGuide.channelNumber(m.channelNumber) != null && m.channelName.isNotBlank()) {
                            append(" · ")
                            append(m.channelName)
                        }
                    }
                    add(MenuAction(label) {
                        fantasy.sendMatchOverride(card.game.id, m.sourceId, m.channelId)
                        overrideCard = null
                        tuneMatchList(listOf(m), "${card.game.away.abbr} vs ${card.game.home.abbr}", closeGuide = true)
                    })
                }
                if (card.bestMatch?.isManual == true) {
                    add(MenuAction("Reset to automatic match") {
                        fantasy.sendMatchOverride(card.game.id, null, null)
                        overrideCard = null
                        guideNotice = "Reset ${card.game.away.abbr} vs ${card.game.home.abbr} to automatic match"
                    })
                }
            }
            ActionMenu(
                title = "Pick channel · ${card.game.away.abbr} vs ${card.game.home.abbr}",
                actions = actions,
                onDismiss = { overrideCard = null },
            )
        }

        if (teamPicker) {
            val teams = fantasyState.teams
            val active = fantasyState.activeTeamKey
            ActionMenu(
                title = "Your teams",
                actions = buildList {
                    for (team in teams) {
                        val unread = TeamSwitcher.unread(fantasyState, team)
                        val label = TeamSwitcher.menuLabel(team) + if (unread > 0) "  ·  $unread unread" else ""
                        add(MenuAction(picked(label, team.teamKey == active)) {
                            teamPicker = false
                            if (fantasy.selectTeam(team.teamKey)) announceTeam(team.teamKey)
                        })
                    }
                    if (teams.size < TeamSwitcher.MAX_TEAMS) {
                        add(MenuAction("+ Follow another team") {
                            teamPicker = false
                            scope.launch {
                                val found = (
                                    try {
                                        fantasy.leagues()
                                    } catch (_: Exception) {
                                        emptyList<LeagueInfo>()
                                    }
                                    ).filter { lg -> teams.none { it.teamKey == lg.myTeamId } }
                                if (found.isNotEmpty()) {
                                    leaguePicker = found
                                } else {
                                    activeAlert = OverlayAlert(
                                        id = "no-leagues-${System.currentTimeMillis()}",
                                        badge = "ℹ",
                                        title = "No other teams found",
                                        subtitle = "You follow every team your Yahoo or Sleeper account has",
                                        createdAt = Instant.now(),
                                        durationMs = 4_000L,
                                    )
                                }
                            }
                        })
                    }
                    if (teams.size > 1) {
                        add(MenuAction("− Stop following a team") {
                            teamPicker = false
                            removeTeamPicker = true
                        })
                    }
                    add(MenuAction("Sleeper username…") {
                        teamPicker = false
                        scope.launch {
                            val account = try {
                                fantasy.sleeperAccount()
                            } catch (e: Exception) {
                                activeAlert = teamsNotice("sleeper", "Couldn't ask the bridge", e.message ?: "Try again in a moment")
                                return@launch
                            }
                            sleeperEntry = sleeperUsernameEntry(account) { typed ->
                                fantasy.saveSleeperUsername(typed) { result ->
                                    activeAlert = result.fold(
                                        { teamsNotice("sleeper", "Sleeper username saved", sleeperSaved(it)) },
                                        { teamsNotice("sleeper", "Sleeper username not saved", it.message ?: "Try again in a moment") },
                                    )
                                }
                            }
                        }
                    })
                    add(MenuAction("ESPN league…") {
                        teamPicker = false
                        scope.launch {
                            val added = try {
                                fantasy.espnLeagues()
                            } catch (e: Exception) {
                                activeAlert = teamsNotice("espn", "Couldn't ask the bridge", e.message ?: "Try again in a moment")
                                return@launch
                            }
                            if (added.leagues.isEmpty()) espnEntry = findEspn() else espnManage = added
                        }
                    })
                },
                onDismiss = { teamPicker = false },
                focused = teams.indexOfFirst { it.teamKey == active }.coerceAtLeast(0),
            )
        }

        sleeperEntry?.let { entry -> TextEntryDialog(entry, onClose = { sleeperEntry = null }) }

        espnManage?.let { added ->
            ActionMenu(
                title = "ESPN leagues",
                actions = buildList {
                    if (added.leagues.size < added.max) {
                        add(MenuAction("+ Add a public ESPN league") { espnEntry = findEspn() })
                    }
                    for (league in added.leagues) {
                        add(MenuAction("Change team · ${league.label}") { fantasy.findEspnLeague(league.espnId) { activeAlert = teamsNotice("espn", "Couldn't read that league", it) } })
                    }
                    for (league in added.leagues) {
                        add(
                            MenuAction("− Remove ${league.label}", color = Palette.hot) {
                                fantasy.removeEspnLeague(league) { result ->
                                    activeAlert = result.fold(
                                        { teamsNotice("espn", "ESPN league removed", league.label) },
                                        { teamsNotice("espn", "ESPN league not removed", it.message ?: "Try again in a moment") },
                                    )
                                }
                            },
                        )
                    }
                },
                onDismiss = { espnManage = null },
            )
        }
        espnEntry?.let { entry -> TextEntryDialog(entry, onClose = { espnEntry = null }) }
        EspnTeamPicker(fantasy) { title, subtitle -> activeAlert = teamsNotice("espn", title, subtitle) }

        if (removeTeamPicker) {
            ActionMenu(
                title = "Stop following",
                actions = fantasyState.teams.map { team ->
                    MenuAction(TeamSwitcher.menuLabel(team)) {
                        removeTeamPicker = false
                        scope.launch {
                            try {
                                fantasy.removeTeam(team.teamKey)
                            } catch (_: Exception) {
                                // The bridge keeps the team; the menu shows it again next time.
                            }
                        }
                    }
                },
                onDismiss = { removeTeamPicker = false },
            )
        }

        leaguePicker?.let { leagues ->
            ActionMenu(
                title = "Follow another team",
                actions = leagues.map { lg ->
                    MenuAction(HomeChannelText.leagueLabel(lg)) {
                        leaguePicker = null
                        scope.launch {
                            try {
                                // The first team becomes the active one; after that the active team stays.
                                fantasy.addTeam(lg)
                            } catch (e: Exception) {
                                activeAlert = OverlayAlert(
                                    id = "add-team-${System.currentTimeMillis()}",
                                    badge = "ℹ",
                                    title = "Couldn't follow that team",
                                    subtitle = e.message ?: "Try again in a moment",
                                    createdAt = Instant.now(),
                                    durationMs = 4_000L,
                                )
                            }
                        }
                    }
                },
                onDismiss = { leaguePicker = null },
            )
        }

        if (toastSpotPicker) {
            ActionMenu(
                title = "Chat & alert bubble position",
                actions = ToastSpot.entries.map { spot ->
                    MenuAction(picked(spot.label, spot == settings.toastSpot)) {
                        fantasy.setToastSpot(spot)
                        toastSpotPicker = false
                        activeAlert = OverlayAlert(
                            id = "toast-spot-${spot.name}-${System.currentTimeMillis()}",
                            badge = "💬",
                            title = "Chat bubbles moved",
                            subtitle = "Now appearing at ${spot.label.lowercase()}",
                            createdAt = Instant.now(),
                            durationMs = 3_500L,
                        )
                    }
                },
                onDismiss = { toastSpotPicker = false },
                focused = ToastSpot.entries.indexOf(settings.toastSpot).coerceAtLeast(0),
            )
        }
    }

    if (connected && gameSheetOpen) {
        val sheet = gameOnScreen?.let { GameSheet.build(fantasyState, it, minute, ZoneId.systemDefault(), settings.showLines) }
        if (sheet == null) {
            LaunchedEffect(Unit) { gameSheetOpen = false }
        } else {
            GameSheetOverlay(sheet, title = "Game stats")
        }
    }

    if (insightsOpen) {
        val progTitle = program?.title?.takeIf { it.isNotBlank() } ?: channel.name
        TvInsightsOverlay(
            title = progTitle,
            subtitle = channel.name,
            onSelectActor = { actor ->
                insightsOpen = false
                onOpenActor(actor)
            },
            onDismiss = { insightsOpen = false },
        )
    }
}

/** Created only when the connected edition supplies a bridge. */
private class OverlayTools {
    val buffer = SpoilerBuffer()
    val streamGuardian = StreamGuardian()
    val lists = List(3) { LazyListState() }
    val guideList = LazyListState()
    val chatList = LazyListState()
}

/** The same surface and error handling in both editions, without layout animations in IPTV. */
@Composable
private fun LivePicture(
    playback: LivePlayback,
    model: AppModel,
    channel: LiveChannel,
    capacityNotice: String?,
    picture: Modifier,
) {
    AndroidView(
        factory = { viewContext -> videoView(viewContext, playback.player).apply { playback.attached(); keepScreenOn = true } },
        update = {
            if (it.player !== playback.player) {
                it.player = playback.player
                playback.attached()
            }
            it.resizeMode = model.pictureSize.resizeMode
        },
        onRelease = { it.player = null },
        modifier = picture,
    )
    Box(picture) {
        when (val state = playback.state) {
            LivePlayback.State.Loading -> Spinner(
                Modifier.align(Alignment.Center).size(48.dp),
                if (BuildConfig.BUILD_TYPE == "suite") remember(playback) { playback::spinner } else null,
            )
            is LivePlayback.State.Failed -> FailedPanel(channel, state.message, Modifier.align(Alignment.Center))
            LivePlayback.State.Playing -> Unit
        }
        capacityNotice?.let { CapacityNotice(it, Modifier.align(Alignment.TopCenter).padding(top = 24.dp)) }
    }
}

/** "Paused · 25s behind live", only while the picture is behind. It reads the clock itself, so nothing else redraws each second. */
@Composable
private fun BehindLive(playback: LivePlayback, modifier: Modifier = Modifier) {
    val clock = rememberSecondClock(true)
    val label by remember(playback) {
        derivedStateOf {
            clock.value
            val shift = playback.timeShift
            val now = SystemClock.elapsedRealtime()
            when {
                shift.isPaused -> "Paused · ${shift.behindSec(now)}s behind live"
                shift.isBehind(now) -> "${shift.behindSec(now)}s behind live"
                else -> null
            }
        }
    }
    label?.let {
        Text(
            "$it · Back to live is in the menu",
            color = Palette.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = modifier.background(Color(0xE6262730), RoundedCornerShape(999.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/** The keys the open panel takes for itself. */
private val PANEL_KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT,
)

/** Now, to the second while the overlay shows, for its clocks and the points that just came in. */
@Composable
private fun rememberSecondClock(running: Boolean): State<Instant> = produceState(Instant.now(), running) {
    while (running) {
        value = Instant.now()
        delay(1_000)
    }
    value = Instant.now()
}

/** Draws [content] with everything in it [scale] times as large, for reading from the couch. */
@Composable
private fun Larger(scale: Float, content: @Composable () -> Unit) {
    val units = LocalOverlayUnits.current
    CompositionLocalProvider(LocalOverlayUnits provides remember(units, scale) { units.times(scale) }, content = content)
}

/**
 * The overlay's pieces where the layout puts them: over the picture, or in
 * side by side in the columns beside it, with the scorebug under it.
 */
@Composable
private fun FantasyLayer(
    state: FantasyState,
    matchup: Matchup,
    side: Boolean,
    panelOpen: Boolean,
    chatOpen: Boolean,
    chatMessages: List<com.buddyhug.couchside.core.fantasy.ChatMessage>,
    chatList: LazyListState,
    selectedTaunt: Int,
    myDelaySec: Int,
    guideOpen: Boolean,
    guideCards: List<FantasyGuideCard>,
    guideSelected: Int,
    guideList: LazyListState,
    guideNotice: String?,
    activeAlert: OverlayAlert?,
    tab: Int,
    lists: List<LazyListState>,
    moving: Boolean,
    bannerVisible: Boolean,
    gameOnScreen: String?,
    bug: Game?,
    pictureBottom: () -> Float,
    pictureX: () -> Float,
    channel: LiveChannel,
    /** To the minute: the top bar's time and the games' kickoff times. */
    now: Instant,
    /** Each second, for the island's points that just went up. */
    clock: State<Instant>,
    island: BridgeSettings,
    islandFocused: Boolean = false,
    teamFlash: String? = null,
) {
    val units = LocalOverlayUnits.current
    val density = LocalDensity.current.density
    var islandSize by remember { mutableStateOf(IntSize.Zero) }
    val islandWidth = units.fromPx(islandSize.width, density)
    val islandHeight = units.fromPx(islandSize.height, density)
    val islandLeft = side && island.islandColumn == IslandColumn.Left
    val islandRight = side && island.islandColumn == IslandColumn.Right

    if (side || panelOpen || chatOpen || guideOpen) {
        FantasyTopBar(channel.number, channel.name, matchup.leagueName, now, docked = side, modifier = Modifier.fillMaxWidth())
    }

    val chatBox = if (side) FantasyLayout.dockedChat(if (islandLeft) islandHeight else null) else FantasyLayout.overlayChat(guideOpen)
    AnimatedVisibility(
        chatOpen,
        Modifier.offset(units.dp(chatBox.x), units.dp(chatBox.y)),
        enter = fadeIn() + slideInHorizontally { -it / 4 },
        exit = fadeOut() + slideOutHorizontally { -it / 4 },
    ) {
        Larger(if (side) 1.12f else 1.4f) {
            ChatPanel(
                messages = chatMessages,
                presence = state.presence,
                myTeamId = state.following?.teamId,
                myDelaySec = myDelaySec,
                spoilerShield = island.spoilerShield,
                selectedTaunt = selectedTaunt,
                listState = chatList,
                modifier = Modifier.size(units.dp(chatBox.width), units.dp(chatBox.height)),
            )
        }
    }

    val panelBox = if (side) FantasyLayout.dockedPanel(if (islandRight) islandHeight else null) else FantasyLayout.overlayPanel(guideOpen)
    AnimatedVisibility(
        panelOpen,
        Modifier.offset(units.dp(panelBox.x), units.dp(panelBox.y)),
        enter = fadeIn() + slideInHorizontally { it / 4 },
        exit = fadeOut() + slideOutHorizontally { it / 4 },
    ) {
        Larger(if (side) 1.12f else 1.55f) {
            FantasyPanel(
                state,
                matchup,
                tab,
                gameOnScreen,
                lists[tab],
                now,
                Modifier.size(units.dp(panelBox.width), units.dp(panelBox.height)),
            )
        }
    }

    val topBarVisible = side || panelOpen || chatOpen || guideOpen
    val islandBox = if (side) {
        FantasyLayout.dockedIsland(island.islandColumn, islandHeight)
    } else {
        FantasyLayout.island(
            island.islandSpot,
            islandWidth,
            islandHeight,
            topBarVisible = topBarVisible,
            guideVisible = guideOpen,
        )
    }
    val spec = tween<Float>(450)
    val ix by animateFloatAsState(islandBox.x, spec, label = "islandX")
    val iy by animateFloatAsState(islandBox.y, spec, label = "islandY")
    val islandAloneInColumn = side && ((islandLeft && !chatOpen) || (islandRight && !panelOpen))
    Larger(if (side) 1.1f else 1.25f) {
        Island(
            state,
            matchup,
            open = island.islandOpen || islandAloneInColumn,
            moving = moving,
            side = side,
            now = now,
            clock = clock,
            focused = islandFocused,
            teamName = teamFlash,
            modifier = Modifier
                .offset { IntOffset(units.dp(ix).roundToPx(), units.dp(iy).roundToPx()) }
                .onSizeChanged { islandSize = it }
                .alpha(if (islandSize == IntSize.Zero) 0f else 1f),
            width = if (side) units.dp(FantasyLayout.COLUMN) else null,
        )
    }

    if (bug != null) {
        val (mine, theirs) = Lineup.inGame(matchup, bug.id)
        val place = Modifier.offset {
            val bugX = if (side) pictureX() else FantasyLayout.MARGIN
            val bugY = when {
                side -> pictureBottom() + FantasyLayout.UNDER_ISLAND
                guideOpen -> FantasyLayout.HEIGHT - SCOREBUG_ABOVE_GUIDE - SCOREBUG_HEIGHT
                else -> FantasyLayout.HEIGHT - SCOREBUG_BOTTOM - SCOREBUG_HEIGHT
            }
            IntOffset(units.dp(bugX).roundToPx(), units.dp(bugY).roundToPx())
        }
        AnimatedVisibility(side || !bannerVisible, place, enter = fadeIn(), exit = fadeOut()) {
            ScoreBug(bug, mine.count { it.isPlaying }, theirs.count { it.isPlaying }, now)
        }
    }

    val guideBox = FantasyLayout.guideStrip(side = side, leftOpen = chatOpen || islandLeft, rightOpen = panelOpen || islandRight)
    AnimatedVisibility(
        guideOpen,
        Modifier.offset(units.dp(guideBox.x), units.dp(guideBox.y)),
        enter = fadeIn() + slideInVertically { it / 3 },
        exit = fadeOut() + slideOutVertically { it / 3 },
    ) {
        FantasyGuideStrip(
            cards = guideCards,
            selected = guideSelected,
            gameOnScreen = gameOnScreen,
            presence = state.presence,
            myTeamId = state.following?.teamId,
            listState = guideList,
            notice = guideNotice,
            now = now,
            modifier = Modifier.size(units.dp(guideBox.width), units.dp(guideBox.height)),
        )
    }

    val toastAlign = when (island.toastSpot) {
        ToastSpot.TopLeft -> Alignment.TopStart
        ToastSpot.TopCenter -> Alignment.TopCenter
        ToastSpot.TopRight -> Alignment.TopEnd
        ToastSpot.BottomLeft -> Alignment.BottomStart
        ToastSpot.BottomCenter -> Alignment.BottomCenter
        ToastSpot.BottomRight -> Alignment.BottomEnd
    }
    val toastIsBottom = island.toastSpot == ToastSpot.BottomLeft ||
        island.toastSpot == ToastSpot.BottomCenter ||
        island.toastSpot == ToastSpot.BottomRight
    val toastTopPad = if (side) TOAST_TOP_SIDE else if (topBarVisible) FantasyLayout.ISLAND_TOP_WITH_BAR else FantasyLayout.MARGIN
    val toastBottomPad = if (guideOpen) SCOREBUG_ABOVE_GUIDE else FantasyLayout.MARGIN
    // The island's pill is about 40 units tall: when the toast lands on its edge and column, it goes just past it so the score stays readable.
    val toastColumn = when (island.toastSpot) {
        ToastSpot.TopLeft, ToastSpot.BottomLeft -> 0
        ToastSpot.TopCenter, ToastSpot.BottomCenter -> 1
        ToastSpot.TopRight, ToastSpot.BottomRight -> 2
    }
    val islandTouchesToast = !side && island.islandSpot.column == toastColumn && island.islandSpot.row == (if (toastIsBottom) 2 else 0)
    val toastClear = if (islandTouchesToast) 46f else 0f
    AnimatedVisibility(
        activeAlert != null,
        Modifier
            .fillMaxSize()
            .padding(
                start = units.dp(FantasyLayout.MARGIN),
                end = units.dp(FantasyLayout.MARGIN),
                top = units.dp(if (toastIsBottom) 0f else toastTopPad + toastClear),
                bottom = units.dp(if (toastIsBottom) toastBottomPad + toastClear else 0f),
            ),
        enter = fadeIn() + slideInVertically { if (toastIsBottom) it / 2 else -it / 2 },
        exit = fadeOut() + slideOutVertically { if (toastIsBottom) it / 2 else -it / 2 },
    ) {
        activeAlert?.let { alert ->
            Box(Modifier.fillMaxSize(), contentAlignment = toastAlign) {
                AlertToast(alert)
            }
        }
    }
}

/**
 * The info panel's menu, then the audio tracks or the captions to pick from.
 * The menu also switches the fantasy overlay's layout and look ([extra]).
 * A list opens on the track in use. Back closes the top one of [menus], so
 * from a list the menu opened it's back to the menu, on that list's line.
 * Picking a track closes them all.
 */
@Composable
private fun PlayerMenus(
    menus: List<PlayerMenu>,
    channel: LiveChannel,
    playback: LivePlayback,
    extra: List<MenuAction>,
    onMenus: (List<PlayerMenu>) -> Unit,
) {
    val audio = playback.audioTracks
    val captions = playback.captionTracks
    val lists = listOfNotNull(
        PlayerMenu.AUDIO.takeIf { audio.size > 1 },
        PlayerMenu.CAPTIONS.takeIf { captions.isNotEmpty() },
    )
    var lastList by remember { mutableStateOf<PlayerMenu?>(null) }
    val back = { onMenus(menus.dropLast(1)) }
    // A pick runs after the list's onDismiss, so closing them all has the last word.
    val pick = { choose: () -> Unit -> { choose(); onMenus(emptyList()) } }
    val top = menus.lastOrNull() ?: return
    if ((top == PlayerMenu.OPTIONS && lists.isEmpty() && extra.isEmpty()) || (top != PlayerMenu.OPTIONS && top !in lists)) {
        // The stream's tracks went, such as when it dropped: nothing to pick from.
        LaunchedEffect(Unit) { onMenus(emptyList()) }
        return
    }
    when (top) {
        PlayerMenu.OPTIONS -> {
            ActionMenu(
                channel.name,
                lists.map { list ->
                    val label = when (list) {
                        PlayerMenu.AUDIO -> "Audio: ${audio.firstOrNull { it.isSelected }?.label ?: "Automatic"}"
                        else -> "Captions: ${captions.firstOrNull { it.isSelected }?.label ?: "Off"}"
                    }
                    MenuAction(label) {
                        lastList = list
                        onMenus(menus + list)
                    }
                } + extra,
                onDismiss = back,
                focused = lists.indexOf(lastList).coerceAtLeast(0),
            )
        }
        PlayerMenu.AUDIO -> ActionMenu(
            "Audio",
            audio.map { track -> MenuAction(picked(track.label, track.isSelected), onClick = pick { playback.pickAudio(track) }) },
            onDismiss = back,
            focused = audio.indexOfFirst { it.isSelected },
        )
        PlayerMenu.CAPTIONS -> ActionMenu(
            "Captions",
            listOf(MenuAction(picked("Off", captions.none { it.isSelected }), onClick = pick { playback.pickCaptions(null) })) +
                captions.map { track -> MenuAction(picked(track.label, track.isSelected), onClick = pick { playback.pickCaptions(track) }) },
            onDismiss = back,
            focused = captions.indexOfFirst { it.isSelected } + 1,
        )
    }
}

/** A menu line, ticked when it's the one in use. */
internal fun picked(label: String, selected: Boolean) = if (selected) "✓  $label" else label

/** Holding OK in the Live Multiview: how the tiles sit, and what the focused one shows. */
@Composable
private fun LiveMultiviewMenu(
    mv: LiveMultiview,
    channels: List<LiveChannel>,
    cap: Int,
    redZone: Int?,
    onChange: (LiveMultiview) -> Unit,
    onMode: (MultiviewMode) -> Unit,
    onFull: () -> Unit,
    onExit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val name = mv.focusedChannel?.let { channels.getOrNull(it)?.name } ?: "this channel"
    val layouts = MultiviewLayout.entries
    ActionMenu(
        title = "Multiview · $name",
        actions = buildList {
            for (layout in layouts) {
                add(MenuAction(picked(layout.label, layout == mv.layout)) { if (layout != mv.layout) onChange(mv.withLayout(layout)) })
            }
            add(MenuAction("Resize…") { onMode(MultiviewMode.Resize) })
            if (mv.isResized) add(MenuAction("Back to the usual sizes") { onChange(mv.resetSizes()) })
            if (mv.layout == MultiviewLayout.PictureInPicture) {
                add(MenuAction("Move the small window…") { onMode(MultiviewMode.MoveWindow) })
                add(MenuAction("Swap the two pictures") { onChange(mv.emphasized()) })
            }
            add(MenuAction("Change this channel…") { onMode(MultiviewMode.Channel) })
            if (mv.slots.size < cap) {
                add(
                    MenuAction("Add a channel…") {
                        val last = mv.slots.last()
                        val next = (1..channels.size).map { (last + it) % channels.size }.firstOrNull { it !in mv.slots }
                        if (next != null) {
                            onChange(mv.plus(next, cap))
                            onMode(MultiviewMode.Channel)
                        }
                    },
                )
            }
            if (redZone != null) add(MenuAction("Add NFL RedZone") { onChange(mv.plus(redZone, cap)) })
            mv.withoutFocused()?.let { left -> add(MenuAction("Remove this channel") { onChange(left) }) }
            add(MenuAction("Watch full screen", onClick = onFull))
            add(MenuAction("Exit Multiview", onClick = onExit))
        },
        onDismiss = onDismiss,
        focused = layouts.indexOf(mv.layout),
    )
}

/** What's on, on which channel, with the player's buttons, along the bottom for a few seconds after a change. */
@Composable
private fun ChannelBanner(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    position: String,
    streamSummary: String?,
    buttons: List<BarButton>,
    at: Int?,
) {
    val guide by rememberGuide(model, source, channel)
    val now = rememberMinuteClock().value
    val times = rememberTimeFormatter()
    val nowNext = guide?.nowNext(now)
    val program = nowNext?.now
    PlayerShade {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoTile(channel.iconUrl, focused = false, Modifier.size(width = 70.dp, height = 42.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    listOfNotNull(
                        channel.number?.ifBlank { null },
                        // The channel's name is the title when nothing says what's on.
                        channel.name.takeIf { program != null },
                        source.label,
                        position,
                        streamSummary,
                    ).joinToString(" · "),
                    color = Palette.mute,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    program?.title ?: channel.name,
                    color = Palette.text,
                    fontSize = 25.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            nowNext?.next?.let { next ->
                Spacer(Modifier.width(24.dp))
                Column(Modifier.widthIn(max = 220.dp), horizontalAlignment = Alignment.End) {
                    Text("Next at ${times.format(next.start)}", color = Palette.mute, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                    Text(
                        next.title,
                        color = Palette.text,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (program != null) {
            PlayerTimeline(
                times.format(program.start),
                times.format(program.end),
                program.progress(now).toFloat(),
                Palette.accent,
                Modifier.padding(top = 12.dp),
            )
        }
        PlayerButtons(buttons, at, Modifier.padding(top = 12.dp))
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

/** Temporary playback notice. */
@Composable
private fun CapacityNotice(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Palette.text,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .widthIn(max = 720.dp)
            .background(Color(0xE6262730), RoundedCornerShape(999.dp))
            .padding(horizontal = 18.dp, vertical = 10.dp),
    )
}

/** A short notice from the Teams menu, over the player. */
private fun teamsNotice(kind: String, title: String, subtitle: String): OverlayAlert = OverlayAlert(
    id = "$kind-${System.currentTimeMillis()}",
    badge = "ℹ",
    title = title,
    subtitle = subtitle,
    createdAt = Instant.now(),
    durationMs = 5_000L,
)
