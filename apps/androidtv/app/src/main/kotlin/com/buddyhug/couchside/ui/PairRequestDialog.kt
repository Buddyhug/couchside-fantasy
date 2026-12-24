package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.fantasy.FantasyModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * On any screen: when a new phone or TV has signed in to the bridge and waits for a yes,
 * asks "Let this device pair?" with the code that device shows. Don't Allow has focus first.
 * Back puts the question away; the bridge treats no answer by the time the code runs out as no.
 */
@Composable
fun PairRequestWatch(fantasy: FantasyModel) {
    val requests by fantasy.pairRequests.collectAsState()
    var putAway by remember { mutableStateOf(emptySet<String>()) }
    var now by remember { mutableStateOf(Instant.now()) }
    val request = requests.firstOrNull { it.id !in putAway && !it.expired(now) } ?: return
    val scope = rememberCoroutineScope()
    LaunchedEffect(request.id) {
        while (true) {
            delay(5_000)
            now = Instant.now()
        }
    }
    val answer = { allow: Boolean ->
        putAway = putAway + request.id
        scope.launch {
            try {
                fantasy.answerPairRequest(request.id, allow)
            } catch (e: BridgeHttpException) {
                // Answered on another TV already, or the bridge is gone: either way there's nothing left to ask.
            }
        }
        Unit
    }
    Dialog(onDismissRequest = { putAway = putAway + request.id }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val no = remember(request.id) { FocusRequester() }
        Panel(Modifier.width(620.dp)) {
            Text("Let this device pair?", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Message("A phone or TV just signed in to your bridge. It shows this code:")
            Text(request.spaced, color = Palette.text, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Message("Allow it only if it's yours. A paired device can use your bridge's keys and song files.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Don't Allow", onClick = { answer(false) }, modifier = Modifier.focusRequester(no))
                ActionButton("Allow", onClick = { answer(true) }, color = Palette.hot)
            }
        }
        LaunchedEffect(request.id) {
            withFrameNanos { }
            try {
                no.requestFocus()
            } catch (e: IllegalStateException) {
                // Closed before it could take focus.
            }
        }
    }
}
