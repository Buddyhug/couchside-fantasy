package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.xtream.Subscription
import java.time.Instant
import java.time.ZoneId
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val EDIT = "edit"
private const val REMOVE = "remove"
private const val CONFIRM = "confirm"
private const val CANCEL = "cancel"

/**
 * One saved source: where it comes from, a way into its channel editor, and a
 * way to remove it. Live TV's way into the editor is below every one of the
 * source's folders, which can be hundreds; this one is always close.
 */
@Composable
fun SourceDetailScreen(sourceId: String, model: AppModel, onEdit: () -> Unit, onClose: () -> Unit) {
    val source = model.source(sourceId)
    if (source == null) {
        // Removed: back to the list.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = rememberFocusMemory(EDIT)

    // Back while asking means no.
    BackHandler(enabled = confirming) {
        confirming = false
        focus.moveTo(REMOVE)
    }

    FormColumn {
        ScreenTitle(source.label, subtitle = "Sources")
        val m3u = source.m3u
        if (m3u != null) {
            Detail("Playlist server", m3u.host)
            Detail("Guide server", m3u.guideHost ?: "No guide")
        } else {
            Detail("Server", source.xtream?.host ?: source.label)
        }
        source.maxStreams?.let { Detail("Streams at a time", it.toString()) }
        if (source.kind == SourceKind.XTREAM) {
            val account by produceState<String?>("Checking…", source.id) {
                value = model.liveAccount(source)?.let { Subscription.describe(it, Instant.now(), ZoneId.systemDefault()) }
                    ?: "The server didn't say"
            }
            account?.let { Detail("Subscription ends", it) }
        }
        Spacer(Modifier.height(8.dp))
        if (!confirming) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(
                    "Edit folders and channels",
                    onClick = onEdit,
                    modifier = Modifier.remembersFocus(focus, EDIT),
                )
                ActionButton(
                    "Remove this source",
                    onClick = {
                        confirming = true
                        focus.moveTo(CANCEL)
                    },
                    modifier = Modifier.remembersFocus(focus, REMOVE),
                    color = Palette.hot,
                )
            }
        } else {
            val what = if (source.kind == SourceKind.XTREAM) "login" else "playlist"
            Panel {
                Text("Remove this source?", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Message("Couchside forgets this $what. You can add it again later.")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionButton(
                        "Remove",
                        onClick = {
                            scope.launch {
                                removing = true
                                problem = null
                                try {
                                    // The screen closes by itself once the source is gone.
                                    model.remove(source)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    problem = problemText(e)
                                } finally {
                                    removing = false
                                }
                            }
                        },
                        modifier = Modifier.remembersFocus(focus, CONFIRM),
                        enabled = !removing,
                        color = Palette.hot,
                    )
                    ActionButton(
                        "Cancel",
                        onClick = {
                            confirming = false
                            focus.moveTo(REMOVE)
                        },
                        modifier = Modifier.remembersFocus(focus, CANCEL),
                    )
                }
            }
        }
        problem?.let { ProblemText(it) }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
        Text(label, color = Palette.mute, fontSize = 16.sp, maxLines = 1, modifier = Modifier.width(220.dp))
        Text(value, color = Palette.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
