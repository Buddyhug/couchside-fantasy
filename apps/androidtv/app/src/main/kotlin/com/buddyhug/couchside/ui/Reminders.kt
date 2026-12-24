package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.guide.ProgramReminder
import com.buddyhug.couchside.core.guide.ProgramReminders
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Brings up a reminder when its show is about to start, over whatever screen is open. Only
 * while Couchside is on screen: a show that started meanwhile comes up when it opens again.
 */
@Composable
internal fun ReminderWatch(model: AppModel, onWatch: (SourceConfig, LiveChannel) -> Unit) {
    var due by remember { mutableStateOf<ProgramReminder?>(null) }
    val scope = rememberCoroutineScope()
    val reminders = model.reminders
    LaunchedEffect(reminders, due, model.searchSources) {
        if (due != null) return@LaunchedEffect
        // One on a source this profile hides waits for a profile that shows it, or passes.
        while (reminders.isNotEmpty()) {
            val now = Instant.now()
            val next = ProgramReminders.due(reminders.filter { r -> model.searchSources.any { it.id == r.sourceId } }, now)
            if (next != null) {
                due = next
                // Told once.
                model.changeReminders(ProgramReminders.prune(reminders, now).filterNot { it.sameShow(next) })
                break
            }
            delay(5_000)
        }
    }
    val show = due ?: return
    ActionMenu(
        title = "Starting now: ${show.title} on ${show.channelName}",
        actions = listOf(
            MenuAction("Watch") {
                scope.launch {
                    val found = try {
                        model.findChannel(show.sourceId, show.channelId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    found?.let { onWatch(it.first, it.second) }
                }
            },
            MenuAction("Not now") {},
        ),
        onDismiss = { due = null },
    )
}

/**
 * What can be done with a show in the guide or a search: watch its channel, be reminded when
 * it starts, or go to the channel's past shows.
 */
@Composable
internal fun ProgramMenu(
    model: AppModel,
    source: SourceConfig,
    channel: LiveChannel,
    program: GuideProgram?,
    now: Instant,
    onWatch: () -> Unit,
    onCatchup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reminder = program?.takeIf { it.start > now }?.let { model.reminderFor(source, channel, it) }
    ActionMenu(
        title = program?.title?.let { "$it · ${channel.name}" } ?: channel.name,
        actions = listOfNotNull(
            reminder?.let {
                MenuAction(if (model.hasReminder(it)) "Cancel the reminder" else "Remind me when it starts") { model.toggleReminder(it) }
            },
            MenuAction("Watch ${channel.name}", onClick = onWatch),
            MenuAction("Catch-up: earlier shows", onClick = onCatchup).takeIf { channel.archiveDays > 0 },
        ),
        onDismiss = onDismiss,
    )
}
