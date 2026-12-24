package com.buddyhug.couchside

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.setContent
import com.buddyhug.couchside.overlay.FloatingIslandService
import com.buddyhug.couchside.refresh.RefreshJob
import com.buddyhug.couchside.ui.CouchsideApp
import com.buddyhug.couchside.ui.CouchsideTheme
import com.buddyhug.couchside.ui.LocalVoiceInput
import com.buddyhug.couchside.ui.VoiceInput

class MainActivity : ComponentActivity() {
    private var heard: ((String) -> Unit)? = null
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = heard
        heard = null
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (callback != null && !words.isNullOrBlank()) callback(words)
    }
    private val voice by lazy {
        val listen = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say what to find")
        VoiceInput(available = listen.resolveActivity(packageManager) != null) { onHeard ->
            heard = onHeard
            try {
                speech.launch(listen)
            } catch (_: Exception) {
                heard = null
            }
        }
    }

    private val playKey = com.buddyhug.couchside.ui.PlayKeyHook()

    // Play goes back to what was being watched from any screen, whatever has focus (or nothing does).
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        playKey.take(event) || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as CouchsideApplication
        takeSearch(intent)
        RefreshJob.keepPlanned(this, app.refreshEvery)
        setContent {
            CouchsideTheme(teamCode = app.fantasy.settings.nflTeamTheme) {
                CompositionLocalProvider(LocalVoiceInput provides voice, com.buddyhug.couchside.ui.LocalPlayKeyHook provides playKey) {
                    CouchsideApp(app.model, app.fantasy, app.streamHttp)
                }
            }
        }
    }

    // The system's own search, or the Assistant, can hand over words to look for.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeSearch(intent)
    }

    private fun takeSearch(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEARCH && intent?.action != "com.google.android.gms.actions.SEARCH_ACTION") return
        val words = intent.getStringExtra(SearchManager.QUERY)?.trim()
        if (!words.isNullOrEmpty()) voice.incoming = words
    }

    // The bridge's socket is open while Couchside is on screen or its floating overlay is active.
    override fun onStart() {
        super.onStart()
        FloatingIslandService.stop(this)
        (application as CouchsideApplication).onScreen = true
        (application as CouchsideApplication).fantasy.start()
    }

    override fun onStop() {
        (application as CouchsideApplication).onScreen = false
        val fantasy = (application as CouchsideApplication).fantasy
        if (fantasy.paired && fantasy.settings.floatingIslandOverApps && FloatingIslandService.canDrawOverlays(this)) {
            FloatingIslandService.start(this)
        }
        fantasy.stop()
        super.onStop()
    }
}
