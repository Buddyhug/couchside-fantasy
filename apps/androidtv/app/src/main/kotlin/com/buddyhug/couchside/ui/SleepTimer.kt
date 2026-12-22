package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.buddyhug.couchside.model.AppModel
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

private val CHOICES = listOf(15, 30, 60, 90)

/** The menu line for the sleep timer, saying how long is left when it's set. */
internal fun sleepLabel(at: Instant?): String =
    if (at == null) "Sleep timer…" else "Sleep timer: ${minutesLeft(at)} min left…"

private fun minutesLeft(at: Instant) = (Duration.between(Instant.now(), at).seconds.coerceAtLeast(0) + 59) / 60

/** Picks when playing stops by itself. */
@Composable
internal fun SleepMenu(model: AppModel, onDismiss: () -> Unit) {
    ActionMenu(
        title = "Stop playing after",
        actions = CHOICES.map { minutes ->
            MenuAction("$minutes minutes") { model.sleepAt = Instant.now().plusSeconds(minutes * 60L) }
        } + listOfNotNull(model.sleepAt?.let { MenuAction("Turn the timer off (${minutesLeft(it)} min left)") { model.sleepAt = null } }),
        onDismiss = onDismiss,
    )
}

/** Runs out the sleep timer wherever in the app you are, by leaving whatever's playing. */
@Composable
internal fun SleepTimerWatch(model: AppModel, onSleep: () -> Unit) {
    val at = model.sleepAt ?: return
    LaunchedEffect(at) {
        delay(Duration.between(Instant.now(), at).toMillis().coerceAtLeast(0))
        model.sleepAt = null
        onSleep()
    }
}
