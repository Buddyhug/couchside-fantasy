package com.buddyhug.couchside.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.UpdateState
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.delay

/** How long "Up to date" stays before it goes. */
private const val DONE_MS = 2500L

/**
 * A small text in the bottom-left corner while the app loads channels and titles again behind
 * what's on screen ("Updating channels…"), then "Up to date" for a moment. It takes no focus. Off
 * in Settings ([AppModel.updateStatusShown]), and not drawn over video ([hidden]).
 */
@Composable
internal fun UpdateStatusPill(model: AppModel, hidden: Boolean) {
    val state by model.updates.state.collectAsState()
    LaunchedEffect(state) {
        if (state is UpdateState.Done) {
            delay(DONE_MS)
            model.updates.clearDone()
        }
    }
    val shown = model.updateStatusShown && !hidden && state != UpdateState.Idle
    // Keeps the words while the pill fades out.
    val words = remember { arrayOf("") }
    when (val now = state) {
        is UpdateState.Updating -> words[0] = "Updating ${now.label}…"
        is UpdateState.Done -> words[0] = "Up to date"
        UpdateState.Idle -> Unit
    }
    Box(Modifier.fillMaxSize().padding(start = 96.dp, bottom = 36.dp), contentAlignment = Alignment.BottomStart) {
        AnimatedVisibility(visible = shown, enter = fadeIn(), exit = fadeOut()) {
            Row(
                Modifier
                    .background(Palette.panel.copy(alpha = 0.85f), RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state is UpdateState.Updating) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Palette.mute, strokeWidth = 2.dp)
                } else {
                    Text("✓", color = DoneGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    words[0],
                    color = Palette.mute,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

private val DoneGreen = Color(0xFF3CF0A0)
