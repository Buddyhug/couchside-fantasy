package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class CrashNoteTests {
    private val at = Instant.parse("2026-12-24T20:10:00Z")

    private fun frame(type: String, method: String, file: String, line: Int) = StackTraceElement(type, method, file, line)

    @Test
    fun saysWhatWentWrongAndWhereInCouchsidesOwnCode() {
        val error = IllegalStateException("startRecording() called on an uninitialized AudioRecord.")
        error.stackTrace = arrayOf(
            frame("android.media.AudioRecord", "startRecording", "AudioRecord.java", 1120),
            frame("com.buddyhug.couchside.playback.MicPitch\$pitches\$1", "invokeSuspend", "MicPitch.kt", 54),
            frame("kotlinx.coroutines.DispatchedTask", "run", "DispatchedTask.kt", 100),
        )
        val note = CrashNote.of(error, at, "1.4.0", "main")
        assertEquals("IllegalStateException in MicPitch.kt:54", note.summary)
        assertEquals(listOf("MicPitch.invokeSuspend (MicPitch.kt:54)"), note.frames)
        assertEquals("Dec 24, 3:10 PM", note.time(ZoneId.of("America/New_York")))
    }

    @Test
    fun keepsNoAddressOrLogin() {
        val inner = java.io.IOException("unexpected end of stream on http://tv.example.com:8080/live/david/hunter2/55.ts")
        val outer = RuntimeException("Couldn't load: username=david password: hunter2 done", inner)
        val note = CrashNote.of(outer, at, "1.4.0", "DefaultDispatcher-worker-1")
        val text = note.encode()
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("tv.example.com"))
        assertTrue(note.causes[0].contains("username=[hidden] password: [hidden] done"))
        assertEquals("IOException: unexpected end of stream on [address]", note.causes[1])
        assertEquals("IOException", note.summary.substringBefore(" in "))
    }

    @Test
    fun comesBackAsItWasKept() {
        val note = CrashNote.of(RuntimeException("x".repeat(500)), at, "1.4.0", "main")
        assertEquals(note, CrashNote.decode(note.encode()))
        assertTrue(note.causes[0].length <= 220)
        assertNull(CrashNote.decode("not a note"))
        assertNull(CrashNote.decode(""))
    }

    @Test
    fun anErrorThatCausesItselfEnds() {
        val loop = object : RuntimeException("round") {
            override val cause: Throwable get() = this
        }
        assertEquals(1, CrashNote.of(loop, at, "1.4.0", "main").causes.size)
    }
}
