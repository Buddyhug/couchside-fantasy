package com.buddyhug.couchside.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.BuildConfig
import com.buddyhug.couchside.R
import com.buddyhug.couchside.model.AppModel

/** The first screen, before any source is set up. Couchside ships empty: people add their own sources. */
@Composable
fun WelcomeScreen(model: AppModel, onAddXtream: () -> Unit, onAddM3U: () -> Unit) {
    val labs = BuildConfig.BUILD_TYPE == "benchmark"
    val focus = rememberFocusMemory("welcome:xtream")
    Column(
        Modifier.fillMaxSize().then(ScreenPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (labs) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.size(80.dp))
                Text(stringResource(R.string.app_name), color = Palette.text, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Wordmark(size = 44.dp)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            if (labs) "Everything you watch. One place."
            else "Live TV from your own sources, with your fantasy matchup on top.",
            color = Palette.mute,
            fontSize = 18.sp,
            textAlign = TextAlign.Center,
        )
        model.storeProblem?.let {
            Spacer(Modifier.height(10.dp))
            ProblemText(it)
        }
        Spacer(Modifier.height(36.dp))
        ActionButton(
            "Add your IPTV login",
            onAddXtream,
            Modifier.width(440.dp).remembersFocus(focus, "welcome:xtream"),
            primary = true,
        )
        Spacer(Modifier.height(12.dp))
        ActionButton(
            "Add an M3U playlist, such as Channels DVR",
            onAddM3U,
            Modifier.width(440.dp).remembersFocus(focus, "welcome:m3u"),
        )
        Spacer(Modifier.height(36.dp))
        val version = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        Text(if (labs) "Build F  ·  $version" else version, color = Palette.dim, fontSize = 12.sp)
    }
}
