package com.buddyhug.couchside.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.OverlayAlert
import com.buddyhug.couchside.core.fantasy.RedZonePopup
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Brings up a card when one of your starters enters the red zone, over any screen outside the
 * player (which has its own toast): the player's name, the down and the game, and a Watch button
 * that opens the game's best channel. It waits [RedZonePopup.SHOW_MS] for an answer, then goes.
 */
@Composable
internal fun RedZoneWatch(
    model: AppModel,
    fantasy: FantasyModel,
    active: Boolean,
    /** True while the score card is up: one card at a time, and the newer score wins. */
    giveWay: Boolean = false,
    onWatch: (SourceConfig, LiveChannel) -> Unit,
) {
    val state by fantasy.store.state.collectAsState()
    var previous by remember { mutableStateOf<FantasyState?>(null) }
    var card by remember { mutableStateOf<OverlayAlert?>(null) }
    val enabled = active && fantasy.settings.redZonePopup
    LaunchedEffect(state, enabled) {
        if (!enabled) {
            previous = null
            return@LaunchedEffect
        }
        val found = RedZonePopup.detect(previous, state, Instant.now(), fantasy.settings.autoFollowOpponents)
        previous = state
        if (found != null) card = found
    }
    // Leaving for the player, or turning the setting off, takes the card away. So does a score card:
    // two cards would sit on top of each other in the same corner.
    LaunchedEffect(enabled, giveWay) {
        if (!enabled || giveWay) card = null
    }
    val shown = card ?: return
    var notice by remember(shown.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val gameId = shown.watchGameId
    LaunchedEffect(shown.id, notice) {
        delay(if (notice != null) 6_000L else shown.durationMs)
        if (card?.id == shown.id) card = null
    }
    RedZoneCard(
        alert = shown,
        notice = notice,
        onWatch = gameId?.let {
            {
                scope.launch {
                    val ranked = fantasy.store.state.value.matchesFor(it)
                    var found: Pair<SourceConfig, LiveChannel>? = null
                    for (match in ranked) {
                        found = try {
                            model.resolveMatch(match)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                        if (found != null) break
                    }
                    if (found != null) {
                        card = null
                        onWatch(found.first, found.second)
                    } else {
                        notice = RedZonePopup.noChannel(fantasy.store.state.value, it)
                    }
                }
            }
        },
        onDismiss = { card = null },
    )
}

/** The card itself: a red glow, the drive in two lines, Watch and Not now. Top right, over a clear window. */
@Composable
internal fun RedZoneCard(
    alert: OverlayAlert,
    notice: String?,
    onWatch: (() -> Unit)?,
    onDismiss: () -> Unit,
    header: String = "RED ZONE",
    watchLabel: String = "Watch",
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // No dimming: the screen behind stays as it is.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        val first = remember { FocusRequester() }
        Box(Modifier.fillMaxSize().padding(top = 36.dp, end = 96.dp), contentAlignment = Alignment.TopEnd) {
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier
                    .width(560.dp)
                    .clip(shape)
                    .background(Brush.linearGradient(listOf(Color(0xFF3A0F1C), Color(0xFF1D2029))))
                    .border(2.dp, Palette.hot.copy(alpha = 0.7f), shape)
                    .padding(24.dp)
                    .ignoresHeldOk(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val pulse = rememberInfiniteTransition(label = "rz").animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(450, easing = LinearEasing), RepeatMode.Reverse),
                        label = "rz-dot",
                    )
                    Box(Modifier.size(14.dp).alpha(pulse.value).clip(CircleShape).background(Palette.hot))
                    Text(header, color = Palette.hot, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    alert.title,
                    color = Palette.text,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (alert.subtitle.isNotBlank()) {
                    Text(alert.subtitle, color = Palette.mute, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                notice?.let { Text(it, color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (onWatch != null) {
                        ActionButton(watchLabel, onClick = onWatch, primary = true, modifier = Modifier.focusRequester(first))
                        ActionButton("Not now", onClick = onDismiss)
                    } else {
                        ActionButton("OK", onClick = onDismiss, modifier = Modifier.focusRequester(first))
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            androidx.compose.runtime.withFrameNanos { }
            try {
                first.requestFocus()
            } catch (e: IllegalStateException) {
                // Closed before it could take focus.
            }
        }
    }
}

/**
 * Brings up a card when one of your players scores, over any screen outside the player (which
 * takes Rewind for it): the play and a Replay button that opens the game's channel archive about
 * 20 seconds before it, for a short clip, then comes back. Waits 20 s for an answer.
 */
@Composable
internal fun ScoreReplayWatch(
    model: AppModel,
    fantasy: FantasyModel,
    active: Boolean,
    /** Hears whether the card is up, so the red-zone card can make way. */
    onShowing: (Boolean) -> Unit = {},
    onReplay: (Screen.VodPlayer) -> Unit,
) {
    val state by fantasy.store.state.collectAsState()
    var previous by remember { mutableStateOf<FantasyState?>(null) }
    var card by remember { mutableStateOf<OverlayAlert?>(null) }
    val enabled = active && fantasy.settings.scoreReplayCard
    LaunchedEffect(state, enabled) {
        if (!enabled) {
            previous = null
            return@LaunchedEffect
        }
        // Asked for the score alone: a red-zone drive starting in the same update would outrank it in AlertCenter.evaluate.
        val found = com.buddyhug.couchside.core.fantasy.AlertCenter.scoringPlay(previous, state, null, Instant.now())
            ?.takeIf { it.replayAt != null && !it.isOpponent }
        previous = state
        if (found != null) card = found.copy(durationMs = RedZonePopup.SHOW_MS)
    }
    LaunchedEffect(enabled) { if (!enabled) card = null }
    val up = card != null
    LaunchedEffect(up) { onShowing(up) }
    val shown = card ?: return
    var notice by remember(shown.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(shown.id, notice) {
        delay(if (notice != null) 6_000L else shown.durationMs)
        if (card?.id == shown.id) card = null
    }
    val gameId = shown.replayGameId
    val at = shown.replayAt
    RedZoneCard(
        alert = shown,
        notice = notice,
        header = "SCORE",
        watchLabel = "Replay",
        onWatch = if (gameId != null && at != null) {
            {
                scope.launch {
                    var found: Pair<SourceConfig, LiveChannel>? = null
                    for (match in fantasy.store.state.value.matchesFor(gameId)) {
                        found = try {
                            model.resolveMatch(match)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                        if (found != null) break
                    }
                    val (source, channel) = found ?: run {
                        notice = RedZonePopup.noChannel(fantasy.store.state.value, gameId)
                        return@launch
                    }
                    when (val outcome = model.openReplay(source, channel, at, shown.title)) {
                        is ReplayOutcome.Clip -> {
                            card = null
                            onReplay(outcome.screen)
                        }
                        is ReplayOutcome.TooRecent -> notice = "Not in the archive yet. Try again in ${outcome.seconds} s"
                        ReplayOutcome.NoArchive -> notice = "That channel keeps no catch-up for this play"
                    }
                }
            }
        } else {
            null
        },
        onDismiss = { card = null },
    )
}
