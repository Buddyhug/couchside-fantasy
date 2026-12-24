package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.CrashNote
import java.io.File
import java.time.Instant

/**
 * Keeps a note of why the app last closed by itself (core [CrashNote]), in the app's own files:
 * Settings shows it, and Clear removes it. Nothing is sent anywhere.
 */
class CrashLog(context: Context, private val version: String) {
    private val file = File(context.filesDir, "last-crash.json")

    /** From now on, an error nothing caught leaves a note before Android closes the app as it always did. */
    fun watch() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file.writeText(CrashNote.of(error, Instant.now(), version, thread.name).encode())
            } catch (_: Throwable) {
                // The app is closing anyway: the note is only a help.
            }
            before?.uncaughtException(thread, error)
        }
    }

    fun last(): CrashNote? = try {
        if (file.exists()) CrashNote.decode(file.readText()) else null
    } catch (_: Exception) {
        null
    }

    fun clear() {
        file.delete()
    }
}
