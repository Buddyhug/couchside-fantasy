package com.buddyhug.couchside

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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

    // The bridge's socket is open only while Couchside is on screen.
    override fun onStart() {
        super.onStart()
        (application as CouchsideApplication).fantasy.start()
    }

    override fun onStop() {
        (application as CouchsideApplication).fantasy.stop()
        super.onStop()
    }
}
