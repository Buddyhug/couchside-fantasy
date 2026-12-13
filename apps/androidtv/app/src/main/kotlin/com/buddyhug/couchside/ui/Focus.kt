package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * Which row of a screen had focus last, so the screen can give it focus
 * again when it shows again: after Back from the screen that row opened, or
 * when a list that was loading arrives. The row is kept with the screen;
 * focus goes back to it once each time the screen shows.
 */
@Stable
class FocusMemory(private val saved: MutableState<String?>) {
    /** True until the remembered row has taken focus since the screen showed. */
    internal var pending by mutableStateOf(true)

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
 * gets focus, if [records] says so. A row that's on screen before the others
 * load can say no while focus waits for one of them: the Shield gives a new
 * screen's first row focus by itself, and that isn't the person's choice.
 */
@Composable
fun Modifier.remembersFocus(memory: FocusMemory, key: String, records: () -> Boolean = { true }): Modifier {
    val requester = remember { FocusRequester() }
    if (memory.pending && memory.key == key) {
        LaunchedEffect(Unit) {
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
