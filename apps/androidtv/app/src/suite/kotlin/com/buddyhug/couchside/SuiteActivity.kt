package com.buddyhug.couchside

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.playback.PlaybackCapture
import com.buddyhug.couchside.ui.CouchsideApp
import com.buddyhug.couchside.ui.CouchsideTheme
import com.buddyhug.couchside.ui.LocalPlayKeyHook
import com.buddyhug.couchside.ui.Navigator
import com.buddyhug.couchside.ui.PlayKeyHook
import com.buddyhug.couchside.ui.Screen
import com.buddyhug.couchside.ui.openSearchFor
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BASE = "http://127.0.0.1:18787"
private const val OK = 1
private const val LOADING = 10
private var active = WeakReference<SuiteActivity>(null)
private val writer = Executors.newSingleThreadExecutor()

/** Exists only in .suite21. DUMP gates both components. No user-provided addresses, paths or key codes. */
class SuiteActivity : ComponentActivity() {
    private val scope = MainScope()
    private val app get() = application as CouchsideApplication
    private val play = PlayKeyHook()
    private var nav: Navigator? = null
    private var channelIds = emptyList<String>()
    private var selected = 0
    private var trouble = 0
    private var matches = -1
    private var contact = SystemClock.elapsedRealtime()
    private var recording = false
    private var guide = false
    private var ticket = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra("mode")
        ticket = intent.getStringExtra("ticket").orEmpty()
        if (savedInstanceState != null || !ticket.matches(Regex("[0-9a-f]{24}")) ||
            mode !in setOf("guide", "control", "live", "ts", "tsref") || active.get() != null
        ) {
            finish()
            return
        }
        active = WeakReference(this)
        guide = mode == "guide"
        recording = mode != "control"
        PlaybackCapture.referenceTs = mode == "tsref"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(TextView(this).apply {
            text = "Couchside Labs   /   Benchmark Suite 2.1\nPreparing local channels…"
            gravity = android.view.Gravity.CENTER
            textSize = 24f
        })
        scope.launch {
            while (SystemClock.elapsedRealtime() - contact < 120_000L) delay(5000)
            finish()
        }
        scope.launch {
            try {
                prepare(mode == "ts" || mode == "tsref")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                trouble = 4
            }
        }
    }

    private suspend fun prepare(ts: Boolean) {
        val model = app.model
        model.changeBufferProfile(BufferProfile.BALANCED)
        val address = BASE + if (guide) "/large.m3u" else "/bench.m3u"
        val epg = if (guide) "$BASE/large.xml.gz" else ""
        val name = if (guide) "Suite guide" else "Suite channels"
        if (model.sources.none { it.label == name }) model.addM3USource(name, address, epg, null)
        val source = model.sources.single { it.label == name }
        require(source.m3u?.playlist.toString() == address)
        val loaded = model.wholeList(source)
        val edited = EditedChannelList(loaded.list, model.edits(source))
        val channels = loaded.live(edited.shownFolders.flatMap { edited.shownChannels(it.id) }.distinctBy { it.id })
        val expected = if (guide) (1..2000).map {
            val region = if (it % 2 == 1) "us" else "ca"
            "$BASE/live/$region/lab/1.m3u8?channel=$it"
        } else listOf("a.m3u8", "b.m3u8", "c.ts", "d.ts").map { "$BASE/bench/$it" }
        if (channels.map { model.streamUrl(it, source) } != expected) {
            trouble = 5
            return
        }
        if (guide && model.fullGuide(source) == null) {
            trouble = 6
            return
        }
        if (isFinishing || active.get() !== this) return
        channelIds = channels.map { it.id }
        selected = if (ts) 2 else 0
        PlaybackCapture.enable(recording)
        val route = Screen.Player(source.id, channels, selected, onChannel = { selected = channelIds.indexOf(it) })
        setContent {
            CouchsideTheme(teamCode = null) {
                CompositionLocalProvider(LocalPlayKeyHook provides play) {
                    CouchsideApp(model, null, app.streamHttp) { navigator ->
                        nav = navigator
                        navigator.push(route)
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        play.take(event) || super.dispatchKeyEvent(event)

    private fun press(code: Int) {
        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun accepts(intent: Intent): Boolean {
        if (intent.getStringExtra("ticket") != ticket || isFinishing || isDestroyed) return false
        contact = SystemClock.elapsedRealtime()
        return true
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun command(op: String): Int {
        if (op == "end") {
            finish()
            return OK
        }
        if (trouble != 0) return trouble
        val navigator = nav ?: return LOADING
        if (!hasWindowFocus()) return 7
        if (PlaybackCapture.enabled != recording) return 8
        val screen = navigator.current.screen
        when (op) {
            "frames" -> {
                val counters = play.background?.playback?.player?.videoDecoderCounters ?: return 50
                counters.ensureUpdated()
                return 100 + counters.renderedOutputBufferCount.coerceIn(0, 100_000_000)
            }
            "state" -> return when (screen) {
                is Screen.Player -> if (selected in 0..3) 20 + selected else 9
                is Screen.Guide -> 100 + channelIds.indexOf(screen.focusKey.value.orEmpty()).coerceAtLeast(0)
                is Screen.Search -> when {
                    matches < 0 -> 31
                    matches == 0 -> 32
                    else -> 33
                }
                else -> 9
            }
            "up", "down" -> {
                if (guide || screen !is Screen.Player) return 9
                val target = selected + if (op == "down") 1 else -1
                if (target !in 0..3) return 9
                press(if (op == "down") KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
                if (selected != target) return 11
            }
            "grid" -> {
                if (!guide || screen !is Screen.Player) return 9
                navigator.guideFromPlayer(screen.sourceId)
            }
            "next", "previous" -> {
                if (!guide || screen !is Screen.Guide) return 9
                press(if (op == "next") KeyEvent.KEYCODE_PAGE_DOWN else KeyEvent.KEYCODE_PAGE_UP)
            }
            "search" -> {
                if (!guide || screen !is Screen.Guide) return 9
                openSearchFor(navigator, app.model, "Orbit 0001")
                (navigator.current.screen as? Screen.Search)?.onPrograms = { matches = it }
            }
            "return" -> {
                if (!guide || screen !is Screen.Search || matches <= 0) return 9
                val resume = play.returnLive ?: return 12
                resume()
            }
            else -> return 9
        }
        return OK
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        scope.cancel()
        if (active.get() === this) {
            active.clear()
            PlaybackCapture.enable(false)
            PlaybackCapture.referenceTs = false
        }
        super.onDestroy()
    }
}

class SuiteControl : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val host = active.get()
        resultCode = 2
        if (host == null || !host.accepts(intent)) return
        val op = intent.getStringExtra("op") ?: return
        if (op != "save") {
            resultCode = host.command(op)
            return
        }
        val seq = intent.getIntExtra("seq", -1)
        if (seq < 0) return
        val report = PlaybackCapture.snapshot() ?: return
        val ticket = intent.getStringExtra("ticket") ?: return
        val reply = goAsync()
        writer.execute {
            try {
                val json = """{"ticket":"$ticket","seq":$seq,"capture":${report.json()}}"""
                // Android 11 can deny shell access even to an exported app-specific file.
                // Only the DUMP-authorized caller gets this explicit ordered broadcast's result.
                val bytes = ByteArrayOutputStream()
                GZIPOutputStream(bytes).use { it.write(json.toByteArray()) }
                require(bytes.size() <= 150_000)
                reply.resultData = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                reply.resultCode = OK
            } catch (_: Exception) {
                reply.resultCode = 13
            } finally {
                reply.finish()
            }
        }
    }
}
