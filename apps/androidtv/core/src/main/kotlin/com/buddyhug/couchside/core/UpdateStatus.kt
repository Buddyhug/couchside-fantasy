package com.buddyhug.couchside.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the small status text at the corner says. */
sealed interface UpdateState {
    /** Nothing to say. */
    data object Idle : UpdateState

    /** Something is loading again behind what's on screen. [label] is what, such as "channels". */
    data class Updating(val label: String) : UpdateState

    /** All that was updating has finished. [serial] counts the times, so a second one shows again. */
    data class Done(val serial: Int) : UpdateState
}

/**
 * Tells what the app is loading again in the background (the work [TimedLoads] does behind what's
 * on screen), for a small "Updating…" then "Up to date" text. It only says; whoever shows it clears
 * [UpdateState.Done] after a moment with [clearDone]. Use it from the main thread.
 */
class UpdateStatus {
    private val running = ArrayList<String>()
    private var worked = false
    private var finished = 0
    private val flow = MutableStateFlow<UpdateState>(UpdateState.Idle)

    val state: StateFlow<UpdateState> get() = flow

    /** Something named [label] started loading again. */
    fun begin(label: String) {
        running += label
        flow.value = UpdateState.Updating(label)
    }

    /**
     * What [begin] started with [label] ended. [ok] is false when it failed, which isn't worth
     * saying: when only failures end it, the text goes away.
     */
    fun end(label: String, ok: Boolean) {
        running.remove(label)
        if (ok) worked = true
        if (running.isNotEmpty()) {
            flow.value = UpdateState.Updating(running.last())
            return
        }
        flow.value = if (worked) UpdateState.Done(++finished) else UpdateState.Idle
        worked = false
    }

    /** The [UpdateState.Done] has been shown long enough. Does nothing if something started since. */
    fun clearDone() {
        if (flow.value is UpdateState.Done) flow.value = UpdateState.Idle
    }
}
