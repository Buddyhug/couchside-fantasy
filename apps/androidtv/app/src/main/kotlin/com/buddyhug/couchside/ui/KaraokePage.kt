package com.buddyhug.couchside.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import androidx.lifecycle.compose.LifecycleStartEffect

private const val KEY_OPEN = "karaoke:open"

/** Opens Couchside Karaoke. False when it isn't on this TV. */
internal fun openKaraoke(context: Context): Boolean {
    val packages = context.packageManager
    val open = packages.getLeanbackLaunchIntentForPackage(KaraokeHandover.APP) ?: packages.getLaunchIntentForPackage(KaraokeHandover.APP) ?: return false
    context.startActivity(open)
    return true
}

private fun hasKaraoke(context: Context) = context.packageManager.getLeanbackLaunchIntentForPackage(KaraokeHandover.APP) != null

/** What a profile's Karaoke page holds: the way to the karaoke app, or how to get it. */
@Composable
internal fun KaraokePage(focus: FocusMemory, tabKeys: Set<String>, tabKey: String) {
    val context = LocalContext.current
    var there by remember { mutableStateOf(hasKaraoke(context)) }
    // It may have been put on the TV, or taken off, while Couchside was out of sight.
    LifecycleStartEffect(Unit) {
        there = hasKaraoke(context)
        onStopOrDispose { }
    }
    FocusFallback(focus, tabKey, settled = true) { it in tabKeys || (there && it == KEY_OPEN) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Couchside Karaoke", fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            if (there) "Sing with your own songs or YouTube, take turns and keep score. It opens as an app of its own."
            else "Karaoke is an app of its own now, and it isn't on this TV yet. Install it from your PC the way you install Couchside.",
            Modifier.widthIn(max = 560.dp),
            color = Palette.mute,
            fontSize = 16.sp,
            lineHeight = 23.sp,
            textAlign = TextAlign.Center,
        )
        if (there) {
            Spacer(Modifier.height(18.dp))
            ActionButton("Open Karaoke", onClick = { there = openKaraoke(context) }, primary = true, modifier = Modifier.remembersFocus(focus, KEY_OPEN))
        }
    }
}
