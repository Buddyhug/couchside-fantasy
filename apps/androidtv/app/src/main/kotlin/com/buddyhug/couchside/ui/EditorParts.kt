package com.buddyhug.couchside.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedFolder
import kotlinx.coroutines.launch

/** Shown on a row that's picked up to move. */
internal const val MOVING_HINT = "Press up or down to move it, then OK to put it down. Back puts it back."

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
private fun Modifier.ignoresHeldOk(): Modifier {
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

/**
 * For the row picked up in move mode: up and down move it a row at a time
 * ([onStep] hears -1 or 1), and focus stays on it as it moves. Left and
 * right do nothing, so focus can't wander off. OK is the row's own click,
 * which puts it down.
 */
fun Modifier.movingRow(onStep: (Int) -> Unit): Modifier = onPreviewKeyEvent { event ->
    val step = when (event.key) {
        Key.DirectionUp -> -1
        Key.DirectionDown -> 1
        Key.DirectionLeft, Key.DirectionRight -> 0
        else -> return@onPreviewKeyEvent false
    }
    if (event.type == KeyEventType.KeyDown && step != 0) onStep(step)
    true
}

/** Scrolls by as little as it takes for item [index] to show whole. */
suspend fun LazyListState.showWhole(index: Int) {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        return
    }
    when {
        item.offset < info.viewportStartOffset -> scrollBy((item.offset - info.viewportStartOffset).toFloat())
        item.offset + item.size > info.viewportEndOffset -> scrollBy((item.offset + item.size - info.viewportEndOffset).toFloat())
    }
}

/**
 * Keeps a row and the words under it on screen together while the row has
 * focus. Focus alone scrolls only as far as the row, and the remote can't
 * scroll past the last row to read what's under it.
 */
@Composable
fun TogetherInView(content: @Composable ColumnScope.() -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Column(
        Modifier
            .bringIntoViewRequester(requester)
            .onFocusChanged { if (it.hasFocus) scope.launch { requester.bringIntoView() } },
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** A folder in the editor: its name, whether it's hidden or renamed, and while it moves, how to put it down. */
@Composable
fun FolderEditRow(
    folder: EditedFolder,
    moving: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), onLongClick = onLongClick) { focused ->
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                RowTitle(folder.name, folder.isHidden)
                when {
                    moving -> RowDetail(MOVING_HINT)
                    folder.name != folder.sourceName -> RowDetail("Renamed from ${folder.sourceName}")
                }
            }
            RowState(moving = moving, hidden = folder.isHidden)
            // Selecting a folder opens it, as in Live TV.
            if (!moving) Text("›", color = if (focused) RowInk.accent else RowInk.dim, fontSize = 20.sp, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/**
 * A channel in the editor: its number and name, what's changed about it,
 * and while it moves, how to put it down. [note] says where it is, such as
 * the folder it was moved from.
 */
@Composable
fun ChannelEditRow(
    channel: EditedChannel,
    note: String?,
    moving: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), onLongClick = onLongClick) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                channel.number.orEmpty(),
                color = RowInk.mute,
                fontSize = 15.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.width(64.dp),
            )
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                RowTitle(channel.name, channel.isHidden)
                val details = if (moving) MOVING_HINT else channelDetails(channel, note)
                details?.let { RowDetail(it) }
            }
            if (channel.isFavorite) {
                Text("★", color = RowInk.gold, fontSize = 17.sp, modifier = Modifier.padding(start = 12.dp))
            }
            RowState(moving = moving, hidden = channel.isHidden)
        }
    }
}

/** What's changed about a channel, in one line. */
private fun channelDetails(channel: EditedChannel, note: String?): String? {
    val parts = mutableListOf<String>()
    note?.let { parts += it }
    if (channel.name != channel.sourceName) parts += "Renamed from ${channel.sourceName}"
    if (channel.number != channel.sourceNumber) parts += "Renumbered"
    if (channel.guide != null) parts += "Guide picked by hand"
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
private fun RowTitle(text: String, hidden: Boolean) {
    Text(text, color = if (hidden) RowInk.mute else RowInk.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun RowDetail(text: String) {
    Text(text, color = RowInk.mute, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Moving or Hidden, at the end of a row. */
@Composable
private fun RowState(moving: Boolean, hidden: Boolean) {
    when {
        moving -> Text("Moving", color = RowInk.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp))
        hidden -> Text("Hidden", color = RowInk.dim, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
    }
}

/** One of a list of choices, with a check mark on the one in use. */
@Composable
fun CheckRow(
    title: String,
    subtitle: String?,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = RowInk.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, color = RowInk.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (chosen) Text("✓", color = RowInk.accent, fontSize = 20.sp, modifier = Modifier.padding(start = 12.dp))
        }
    }
}
