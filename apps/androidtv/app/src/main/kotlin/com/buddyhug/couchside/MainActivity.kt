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
            CouchsideTheme {
                CouchsideApp(app.model, app.http)
            }
        }
    }
}
