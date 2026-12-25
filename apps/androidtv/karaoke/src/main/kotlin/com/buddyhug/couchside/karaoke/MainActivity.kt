package com.buddyhug.couchside.karaoke

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.buddyhug.couchside.ui.CouchsideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KaraokeApplication
        setContent {
            CouchsideTheme { KaraokeApp(app.model, app.bridge, app.couchside, app.http) }
        }
    }
}
