package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** One action in a row's menu. */
class MenuAction(val label: String, val color: Color = Palette.text, val onClick: () -> Unit)

/**
 * A row's actions over the screen, as holding OK opens on other TV apps.
 * Focus starts on the first action, or the one at [focused]. Picking one
 * closes the menu first. Back closes it.
 */
@Composable
fun ActionMenu(title: String, actions: List<MenuAction>, onDismiss: () -> Unit, focused: Int = 0) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        val start = if (focused in actions.indices) focused else 0
        Panel(Modifier.width(460.dp).ignoresHeldOk()) {
            Text(title, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // A long list, such as a 14-team league's, scrolls; focus brings each row into view.
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                actions.forEachIndexed { index, action ->
                    ActionButton(
                        action.label,
                        onClick = {
                            onDismiss()
                            action.onClick()
                        },
                        modifier = Modifier.fillMaxWidth().then(if (index == start) Modifier.focusRequester(first) else Modifier),
                        color = action.color,
                    )
                }
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            try {
                first.requestFocus()
            } catch (e: IllegalStateException) {
                // Closed before it could take focus.
            }
        }
    }
}

/**
 * Holding OK opens a menu while the button is still down. Without this, the
 * rest of that press lands on the menu's first action, and letting go picks it.
 */
@Composable
fun Modifier.ignoresHeldOk(): Modifier {
    val pressedHere = remember { booleanArrayOf(false) }
    return onPreviewKeyEvent { event ->
        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
        if (ok && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) pressedHere[0] = true
        ok && !pressedHere[0]
    }
}

/**
 * A question before something that can't be undone, over the screen. Focus
 * starts on Cancel, so OK pressed by mistake changes nothing. Back cancels.
 * When it closes, focus goes back to the row that asked.
 */
@Composable
fun ConfirmDialog(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val cancel = remember { FocusRequester() }
        Panel(Modifier.width(560.dp)) {
            Text(title, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Message(message)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(
                    confirmLabel,
                    onClick = {
                        onDismiss()
                        onConfirm()
                    },
                    color = Palette.hot,
                )
                ActionButton("Cancel", onClick = onDismiss, modifier = Modifier.focusRequester(cancel))
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            try {
                cancel.requestFocus()
            } catch (e: IllegalStateException) {
                // Closed before it could take focus.
            }
        }
    }
}
