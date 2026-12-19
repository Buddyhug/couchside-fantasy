package com.buddyhug.couchside

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.buddyhug.couchside.overlay.FloatingIslandService
import com.buddyhug.couchside.ui.CouchsideApp
import com.buddyhug.couchside.ui.CouchsideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as CouchsideApplication
        setContent {
            CouchsideTheme(teamCode = app.fantasy.settings.nflTeamTheme) {
                CouchsideApp(app.model, app.fantasy, app.streamHttp)
            }
        }
    }

    // The bridge's socket is open while Couchside is on screen or its floating overlay is active.
    override fun onStart() {
        super.onStart()
        FloatingIslandService.stop(this)
        (application as CouchsideApplication).fantasy.start()
    }

    override fun onStop() {
        val fantasy = (application as CouchsideApplication).fantasy
        if (fantasy.paired && fantasy.settings.floatingIslandOverApps && FloatingIslandService.canDrawOverlays(this)) {
            FloatingIslandService.start(this)
        }
        fantasy.stop()
        super.onStop()
    }
}
