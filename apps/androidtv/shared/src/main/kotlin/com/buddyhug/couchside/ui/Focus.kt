package com.buddyhug.couchside.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.first

/**
 * Which row of a screen had focus last, so the screen can give it focus
 * again when it shows again: after Back from the screen that row opened, or
 * when a list that was loading arrives. The row is kept with the screen;
 * focus goes back to it once each time the screen shows.
 */
@Stable
class FocusMemory(private val saved: MutableState<String?>) {
    /** True until the remembered row has taken focus since the screen showed. */
    var pending by mutableStateOf(true)
        internal set

    /** The row that had focus last, or the one to start on. */
    val key: String? get() = saved.value

    internal fun focused(key: String) {
        saved.value = key
    }

    /** Puts focus on [key] next, such as when the remembered row is gone. */
    fun moveTo(key: String) {
        saved.value = key
        pending = true
    }

    /**
     * For [remembersFocus]: whether [key] getting focus counts as the
     * person's choice. It doesn't while focus is on its way to another row,
     * such as when a menu closes and the Shield gives focus to the screen's
     * first row by itself, before the row it's going to can take it.
     */
    fun counts(key: String): () -> Boolean = { !pending || this.key == key }
}

/** A [FocusMemory] that starts on [initial] and is kept with the screen. */
@Composable
fun rememberFocusMemory(initial: String?): FocusMemory {
    val saved = rememberSaveable { mutableStateOf(initial) }
    return remember(saved) { FocusMemory(saved) }
}

/**
 * Marks this as the row called [key] on a screen with [memory]: it takes
 * focus when it's the row to give focus back to, and it's remembered when it
 * gets focus, if [records] says so. By default it isn't while focus is on its
 * way to another row ([FocusMemory.counts]): the Shield gives a screen's
 * first row focus by itself, as a screen opens or a menu closes, and that
 * isn't the person's choice.
 */
@Composable
fun Modifier.remembersFocus(
    memory: FocusMemory,
    key: String,
    // Kept, so a list that composes again hands its rows the same modifier and they can skip.
    records: () -> Boolean = remember(memory, key) { memory.counts(key) },
): Modifier {
    val requester = remember { FocusRequester() }
    if (memory.pending && memory.key == key) {
        val window = LocalWindowInfo.current
        LaunchedEffect(Unit) {
            // Not while a menu is still over the screen, such as one whose action took this row's
            // place: as it closes, the Shield gives focus back to the screen, and that would win.
            snapshotFlow { window.isWindowFocused }.first { it }
            // A frame first, so the row is laid out and can take focus.
            withFrameNanos { }
            try {
                requester.requestFocus()
            } catch (e: IllegalStateException) {
                // It left the screen first.
            }
            memory.pending = false
        }
    }
    return focusRequester(requester).onFocusChanged { if (it.isFocused && records()) memory.focused(key) }
}

/**
 * For what's under the top bar: Left and Right with nothing further that way
 * stay put, rather than jumping up to a tab.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.sidewaysStaysInside(): Modifier = this
    .focusProperties {
        onExit = {
            if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange()
        }
    }
    .focusGroup()

/**
 * Sends focus to [fallback] when the row to give focus back to isn't among
 * [keys], such as a source that was just removed. Waits until [settled],
 * since a list that's still loading doesn't have its rows yet.
 */
@Composable
fun FocusFallback(memory: FocusMemory, keys: Set<String>, fallback: String?, settled: Boolean = true) {
    LaunchedEffect(memory, keys, fallback, settled) {
        if (!settled || fallback == null) return@LaunchedEffect
        snapshotFlow { memory.pending && memory.key !in keys }.collect { lost ->
            if (lost) memory.moveTo(fallback)
        }
    }
}

/**
 * The same for a screen with too many rows to gather into a set each time it composes: [shows]
 * says whether a row is there, and it's asked only while focus is on its way to one.
 */
@Composable
fun FocusFallback(memory: FocusMemory, fallback: String?, settled: Boolean = true, shows: (String) -> Boolean) {
    val latest by rememberUpdatedState(shows)
    LaunchedEffect(memory, fallback, settled) {
        if (!settled || fallback == null) return@LaunchedEffect
        snapshotFlow { memory.pending && memory.key?.let(latest) != true }.collect { lost ->
            if (lost) memory.moveTo(fallback)
        }
    }
}
