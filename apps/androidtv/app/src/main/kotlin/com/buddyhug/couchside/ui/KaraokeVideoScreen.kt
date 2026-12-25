package com.buddyhug.couchside.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.PartyScorer
import com.buddyhug.couchside.core.karaoke.SingScorer
import com.buddyhug.couchside.core.karaoke.YouTubePage
import com.buddyhug.couchside.core.karaoke.YouTubeStatus
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.fantasy.FantasyModel.KaraokeAsk
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.playback.MicHeard
import com.buddyhug.couchside.playback.MicPitch
import com.buddyhug.couchside.playback.MicUnavailable
import com.buddyhug.couchside.playback.MicVoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A karaoke video from YouTube, in YouTube's own player with its own ads. YouTube allows nothing over the
 * player and no sound without the picture, so the singer and the score sit beside it, and leaving the app
 * pauses it. An official music video, which has no words of its own, gets timed ones under it. Down hands the remote to the player's own buttons (to skip an ad); Back takes it back.
 */
@Composable
internal fun KaraokeVideoScreen(screen: Screen.KaraokeVideo, model: AppModel, fantasy: FantasyModel, onClose: () -> Unit) {
    val context = LocalContext.current
    ClearForSinging(model)
    val focus = remember { FocusRequester() }
    val playerFocus = remember { FocusRequester() }
    // Read ten times a second, so only the clock and the key handler look at it whole.
    val status = remember { mutableStateOf(YouTubeStatus()) }
    val playing by remember { derivedStateOf { status.value.playing } }
    val videoEnded by remember { derivedStateOf { status.value.ended } }
    val refused by remember { derivedStateOf { status.value.problem } }
    var crashed by remember { mutableStateOf(false) }
    var inPlayer by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var showResults by remember { mutableStateOf(false) }
    // One of each, or two for a duet.
    val partner = screen.partner.takeUnless { screen.casual }
    val singers = listOfNotNull(screen.singerName.ifBlank { "You" }, partner)
    val scores = remember { singers.map { mutableIntStateOf(0) } }
    val scored by remember { derivedStateOf { scores.any { it.intValue > 0 } } }
    var micNote by remember { mutableStateOf<String?>(null) }
    val judges = remember { singers.map { PartyScorer() } }
    // Their voice in the TV's speakers, beside the video's own sound.
    val mixer = remember { VoiceMixer(model, scored = !screen.casual) }
    var voiceFailed by remember { mutableStateOf<String?>(null) }
    val voiced = mixer.mix.mic > 0 && voiceFailed == null
    // Null when the TV has no web view to play it in.
    val web = remember(screen.videoId) {
        if (YouTubePage.isVideoId(screen.videoId)) youTubeView(context, screen.videoId, onCrash = { crashed = true }) else null
    }
    DisposableEffect(web) {
        onDispose { web?.destroy() }
    }

    // The words under a music video. A karaoke video has them in its picture, and takes the room instead.
    var words by remember { mutableStateOf<KaraokeLyrics?>(null) }
    var noWords by remember { mutableStateOf(false) }
    // Where the song is as it's heard. Read only by the words.
    val position = remember { mutableLongStateOf(0L) }
    var shift by remember { mutableIntStateOf(model.karaokeWordShift(screen.videoId)) }
    LaunchedEffect(screen.videoId) {
        if (!YouTubePage.isVideoId(screen.videoId)) return@LaunchedEffect
        val found = try {
            fantasy.karaokeVideoLyrics(screen.videoId)
        } catch (_: BridgeHttpException) {
            KaraokeLyrics()
        }
        if (found.synced && found.lines.isNotEmpty()) words = found else noWords = !found.onVideo
    }
    fun shiftWords(ms: Int) {
        shift = (shift + ms).coerceIn(-MAX_SHIFT_MS, MAX_SHIFT_MS)
        model.setKaraokeWordShift(screen.videoId, shift)
    }

    var onScreen by remember { mutableStateOf(false) }
    LifecycleStartEffect(web) {
        onScreen = true
        web?.onResume()
        onStopOrDispose {
            onScreen = false
            web?.evaluateJavascript("pause()", null)
            web?.onPause()
        }
    }
    val view = LocalView.current
    DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(web) {
        while (web != null && !crashed) {
            web.evaluateJavascript("window.couchsideStatus ? couchsideStatus() : null") { answer -> 
                YouTubeStatus.decode(answer)?.let {
                    status.value = it
                    position.longValue = it.positionMs - model.karaokeDelayMs - shift
                }
            }
            delay(100)
        }
    }
    LaunchedEffect(videoEnded) { if (videoEnded) ended = true }

    var micAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
        if (!granted && !screen.casual) micNote = "Without the mic there's no score. You can allow it in the TV's settings, under Apps."
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        if (!micAllowed && !screen.casual) askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    // A mic plugged in during the video is used from then on.
    val usbMics by rememberUsbMics(context)
    LaunchedEffect(usbMics) {
        voiceFailed = null
        if (!usbMics.isNullOrEmpty() && micNote == NO_USB_MIC) micNote = null
    }
    LaunchedEffect(voiced, usbMics) {
        // Turning the mic up is asking to be heard. A score asks for the mic by itself.
        if (voiced && !micAllowed && (screen.casual || mixer.open) && MicPitch.usbMic(context) != null) {
            mixer.keep()
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    // Turned off and up again, a voice that failed gets another try.
    LaunchedEffect(mixer.mix.mic == 0) { if (mixer.mix.mic == 0) voiceFailed = null }
    LaunchedEffect(micAllowed, onScreen, ended, voiced, usbMics) {
        if (!micAllowed || !onScreen || ended) return@LaunchedEffect
        if (screen.casual) {
            if (!voiced || MicPitch.usbMic(context) == null) return@LaunchedEffect
            try {
                MicVoice.play(context) { mixer.mix }
            } catch (e: MicUnavailable) {
                voiceFailed = e.message
            }
            return@LaunchedEffect
        }
        // Without a USB mic there's nothing worth scoring: the remote's mic only does voice search.
        if (MicPitch.usbMic(context) == null) {
            micNote = NO_USB_MIC
            return@LaunchedEffect
        }
        val voice = { mixer.mix }.takeIf { voiced }
        try {
            val heardAt = LongArray(2) { -1L }
            val mics = if (partner != null) MicPitch.pair(context, voice, onProblem = { micNote = it }) else MicPitch.pitches(context, voice).map { MicHeard(0, it) }
            mics.collect { (mic, midi) ->
                val now = status.value
                // The player's clock moves ten times a second, and stands still during ads.
                if (!now.playing || now.positionMs == heardAt[mic]) return@collect
                heardAt[mic] = now.positionMs
                judges[mic].hear(now.positionMs, midi)
                scores[mic].intValue = judges[mic].score(now.durationMs)
            }
        } catch (e: MicUnavailable) {
            // Tried again without their voice, which isn't worth losing the score for.
            if (voice != null) voiceFailed = e.message else micNote = e.message
        }
    }
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        inPlayer = false
        if (scored) {
            showResults = true
            withTimeoutOrNull(20_000) { while (showResults) delay(100) }
        }
        try {
            fantasy.karaoke(KaraokeAsk.NEXT)
        } catch (_: BridgeHttpException) {
        }
        onClose()
    }

    // The player's own buttons take the remote only when asked, or every key would go to YouTube.
    LaunchedEffect(inPlayer) {
        web?.isFocusable = inPlayer
        web?.isFocusableInTouchMode = inPlayer
        if (inPlayer && web != null) {
            playerFocus.requestFocus()
            if (!web.hasFocus()) web.requestFocus()
            web.evaluateJavascript("buttons()", null)
            showButtons(web)
        } else {
            focus.requestFocus()
        }
    }
    BackHandler(enabled = inPlayer) { inPlayer = false }

    val problem = when {
        !YouTubePage.isVideoId(screen.videoId) -> "That isn't a YouTube video."
        web == null -> "This TV has no web view to play YouTube in. Update Android System WebView in the Play Store."
        crashed -> "YouTube's player stopped. Go back and press Sing again."
        else -> refused
    }

    val hint = when {
        showResults -> "OK for the next singer"
        problem != null -> "Back to the queue, then Next singer."
        mixer.open -> ""
        inPlayer -> "The remote moves YouTube's own buttons. Back when you're done."
        else -> "OK to pause or go on. Hold OK for the mic mixer. Down for YouTube's own buttons, such as Skip ad."
    }
    // A karaoke video has its words in the picture, so the picture gets the screen. A music video's words go under it.
    val big = words == null
    val high = if (big) BIG_VIDEO else SMALL_VIDEO
    Box(
        Modifier
            .fillMaxSize()
            .background(STAGE)
            .focusRequester(focus)
                .onKeyEvent { event ->
                    if (inPlayer) {
                        // Tab past the player's last button leaves it: any key goes back in.
                        if (web?.hasFocus() == false) web.requestFocus()
                        return@onKeyEvent false
                    }
                    if (!showResults && mixer.takes(event)) return@onKeyEvent true
                    val run = { js: String -> web?.evaluateJavascript(js, null) }
                    val up = event.type == KeyEventType.KeyUp
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> {
                            if (up) {
                                if (showResults) showResults = false else run(if (status.value.playing) "pause()" else "play()")
                            }
                            true
                        }
                        Key.DirectionDown -> {
                            if (up && problem == null && !ended) inPlayer = true
                            true
                        }
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (words == null) return@onKeyEvent false
                            if (!up && !showResults) shiftWords(if (event.key == Key.DirectionLeft) -SHIFT_STEP_MS else SHIFT_STEP_MS)
                            true
                        }
                        Key.MediaPlay -> {
                            if (up) run("play()")
                            true
                        }
                        Key.MediaPause -> {
                            if (up) run("pause()")
                            true
                        }
                        else -> false
                    }
                }
            .focusable(),
    ) {
        // Always the same box, whichever way the screen is laid out: the player isn't built twice.
        Box(
            Modifier.align(if (big) Alignment.TopCenter else Alignment.TopStart).padding(start = if (big) 0.dp else 48.dp, top = if (big) 12.dp else 24.dp)
                .size(high * 16 / 9, high).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (web != null && problem == null) AndroidView(factory = { web }, modifier = Modifier.fillMaxSize().focusRequester(playerFocus))
            problem?.let { Text(it, fontSize = 17.sp, color = Palette.mute, modifier = Modifier.padding(40.dp)) }
        }
        if (big && !mixer.open) Row(
            // Under the video, never over it, which YouTube doesn't allow.
            Modifier.align(Alignment.TopCenter).padding(top = 12.dp + BIG_VIDEO + 6.dp).width(BIG_VIDEO * 16 / 9).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(singers.joinToString(" and "), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf("YouTube", screen.channel).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!screen.casual) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showResults) {
                    Text(resultLine(singers, scores.map { it.intValue }), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text("Party score", fontSize = 12.sp, color = Palette.mute)
                }
                singers.forEachIndexed { i, _ -> PartyScore(scores[i], final = showResults, color = if (partner != null) SINGER_COLORS[i] else null, size = 30.sp) }
            }
            Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.End) {
                if (problem == null && !showResults) VideoClock(status)
                val note = micNote?.takeIf { !screen.casual && !showResults && (!scored || partner != null) }
                    ?: "No timed words found for this video.".takeIf { noWords && !showResults && !inPlayer }
                Text(note ?: hint, fontSize = 12.sp, lineHeight = 15.sp, color = if (note != null) Palette.gold else Palette.dim, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            }
        }
        if (!big) Column(Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 48.dp).width(960.dp - 96.dp - 28.dp - SMALL_VIDEO * 16 / 9).height(SMALL_VIDEO)) {
            Text(singers.joinToString(" and "), fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(screen.title, fontSize = 14.sp, lineHeight = 18.sp, color = Palette.mute, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(listOf("YouTube", screen.channel).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            if (!screen.casual) Column(Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(16.dp)).padding(14.dp)) {
                Text("Party score", fontSize = 13.sp, color = Palette.mute)
                if (partner == null) {
                    PartyScore(scores[0], final = showResults)
                } else {
                    singers.forEachIndexed { i, name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, fontSize = 14.sp, color = SINGER_COLORS[i], maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            PartyScore(scores[i], final = false)
                        }
                    }
                }
                Text(
                    if (showResults) resultLine(singers, scores.map { it.intValue }) else "Just for fun: sing out and hold your notes.",
                    fontSize = if (showResults) 18.sp else 12.sp,
                    lineHeight = if (showResults) 24.sp else 16.sp,
                    fontWeight = if (showResults) FontWeight.Bold else FontWeight.Medium,
                    color = if (showResults) Palette.text else Palette.dim,
                )
                micNote?.takeIf { !scored || partner != null }?.let { Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = Palette.gold) }
            }
            Spacer(Modifier.weight(1f))
            if (problem == null) VideoClock(status)
            if (!showResults && !inPlayer) Text(shiftLine(shift), fontSize = 12.sp, lineHeight = 16.sp, color = Palette.mute)
            Text(hint, fontSize = 12.sp, lineHeight = 16.sp, color = Palette.dim)
        }
        // Under the video too.
        words?.takeIf { problem == null && !showResults }?.let {
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 346.dp, start = 48.dp, end = 48.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { TimedLines(it, position, before = false) }
        }
        if (mixer.open && !showResults) {
            MixerStrip(mixer, model.karaokeDelayMs, voiceTrouble(mixer.mix, context, micAllowed, voiceFailed), Modifier.align(Alignment.BottomCenter).padding(start = 96.dp, end = 96.dp, bottom = 10.dp).fillMaxWidth())
        }
    }
}

/** How high the picture is on a 540-high screen: a karaoke video's, and a music video's with its words underneath. */
private val BIG_VIDEO = 448.dp
private val SMALL_VIDEO = 306.dp

private const val NO_USB_MIC = "No USB mic found. Plug one in for a party score."

/** One press of Left or Right on a music video's words. */
private const val SHIFT_STEP_MS = 500

/** The longest a music video's opening scene can put its song off. */
private const val MAX_SHIFT_MS = 180_000

private fun shiftLine(ms: Int): String = when {
    ms == 0 -> "Words early or late? Left or Right moves them."
    else -> "Words ${"%.1f".format(kotlin.math.abs(ms) / 1000f)} s ${if (ms > 0) "later" else "sooner"} · Left or Right to move them"
}

/** How it went: the singer's rating, or who won a duet. */
private fun resultLine(singers: List<String>, scores: List<Int>): String = when {
    scores.size == 1 -> SingScorer.rating(scores[0])
    scores[0] == scores[1] -> "A tie!"
    else -> "${singers[if (scores[0] > scores[1]) 0 else 1]} wins"
}

@Composable
private fun PartyScore(score: IntState, final: Boolean, color: Color? = null, size: TextUnit? = null) {
    Text("%,d".format(score.intValue), fontSize = size ?: if (final) 46.sp else 34.sp, fontWeight = FontWeight.Bold, color = color ?: if (final) SUNG else Palette.cream)
}

/** "1:05 / 4:13", drawn again once a second. */
@Composable
private fun VideoClock(status: State<YouTubeStatus>) {
    val shown by remember(status) {
        derivedStateOf { status.value.let { if (it.durationMs > 0) "${karaokeClock(it.positionMs)} / ${karaokeClock(it.durationMs)}" else "" } }
    }
    Text(shown, fontSize = 13.sp, color = Palette.mute)
}

/** YouTube's buttons hide while a video plays, until a pointer moves over it. */
private fun showButtons(web: WebView) {
    val now = SystemClock.uptimeMillis()
    // Two places, since a pointer that stays put hasn't moved.
    for (share in listOf(0.45f, 0.5f)) {
        val move = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, web.width * share, web.height * share, 0)
        move.source = InputDevice.SOURCE_MOUSE
        web.dispatchGenericMotionEvent(move)
        move.recycle()
    }
}

private fun playsAv1InHardware(): Boolean = Build.VERSION.SDK_INT >= 29 && MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
    !codec.isEncoder && codec.isHardwareAccelerated && codec.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }
}

/** YouTube's player in a web view that opens nothing else, or null when the TV has no web view. */
@SuppressLint("SetJavaScriptEnabled")
private fun youTubeView(context: Context, videoId: String, onCrash: () -> Unit): WebView? {
    val web = try {
        WebView(context)
    } catch (_: RuntimeException) {
        // The web view package is missing, off, or being updated.
        return null
    }
    // Without a size of its own a web view counts as "as tall as its page", and the page is told it has no
    // height at all: the player, set to fill it, played its sound with nothing to see.
    web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    web.setBackgroundColor(android.graphics.Color.BLACK)
    web.isFocusable = false
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    // The singer already pressed Sing: the video starts by itself.
    web.settings.mediaPlaybackRequiresUserGesture = false
    web.settings.allowFileAccess = false
    web.settings.allowContentAccess = false
    // The player's buttons follow a keyboard's Tab, not a remote's arrows. Up and Left go back through them.
    web.setOnKeyListener { _, code, event ->
        val (key, meta) = when (code) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> KeyEvent.KEYCODE_TAB to 0
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> KeyEvent.KEYCODE_TAB to (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
            KeyEvent.KEYCODE_DPAD_CENTER -> KeyEvent.KEYCODE_ENTER to 0
            else -> return@setOnKeyListener false
        }
        web.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, key, event.repeatCount, meta))
        true
    }
    web.webViewClient = object : WebViewClient() {
        /** A link in the player (an ad, the YouTube logo) opens in its own app, never in place of the player. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            if (request.hasGesture() && request.url.scheme == "https") {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                    // Nothing on this TV opens it.
                }
            }
            return true
        }

        /** Without this, a crash in the web view would take the whole app with it. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onCrash()
            return true
        }
    }
    if (!playsAv1InHardware() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(web, YouTubePage.ONLY_H264, setOf("*"))
    }
    web.loadDataWithBaseURL(YouTubePage.ORIGIN, YouTubePage.html(videoId), "text/html", "utf-8", null)
    return web
}
