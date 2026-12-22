package com.buddyhug.couchside.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Talking to Couchside through the remote's microphone. The system's speech
 * screen (Google's, on a Shield) does the listening; this holds what the
 * activity needs to start it and hand back the words.
 */
class VoiceInput(
    /** Whether anything on this device can listen. */
    val available: Boolean,
    private val start: (onHeard: (String) -> Unit) -> Unit,
) {
    /** A search the system asked for, such as "search Couchside for batman" by voice. Opening it clears this. */
    var incoming by mutableStateOf<String?>(null)

    /** Shows the speech screen; [onHeard] gets the best guess, if they said anything. */
    fun listen(onHeard: (String) -> Unit) = start(onHeard)
}

/** Nothing can listen unless the activity says so. */
val LocalVoiceInput = compositionLocalOf { VoiceInput(available = false) { } }
