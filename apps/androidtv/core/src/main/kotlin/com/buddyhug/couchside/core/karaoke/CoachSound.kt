package com.buddyhug.couchside.core.karaoke

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The coach's own notes: a soft tone with a few overtones, which is easier to sing back than a bare beep. */
object CoachSound {
    private const val RISE_MS = 25.0
    private const val FALL_MS = 90.0

    /** How loud each overtone is, from the note itself up. */
    private val PARTS = doubleArrayOf(1.0, 0.45, 0.25, 0.12, 0.06)
    private const val LOUD = 0.34

    /** [drill]'s notes as 16-bit mono sound. */
    fun pcm(drill: Drill, rate: Int): ShortArray {
        val out = ShortArray((drill.lengthMs * rate / 1000).toInt())
        // Counted up from sample to sample, so a slide has no clicks in it.
        var turn = 0.0
        for (i in out.indices) {
            val ms = i * 1000.0 / rate
            val note = drill.notes[drill.noteAt(ms.toLong())]
            turn += 440 * 2.0.pow((note.at(ms.toLong()) - 69) / 12) / rate
            // Each note fades in and out, but a slide's two halves are one sound.
            val whole = drill.kind == DrillKind.SLIDE
            val since = if (whole) ms else ms - note.startMs
            val left = (if (whole) drill.lengthMs else note.endMs) - ms
            val fade = min(1.0, min(since / RISE_MS, left / FALL_MS)).coerceAtLeast(0.0)
            var sum = 0.0
            for (p in PARTS.indices) sum += PARTS[p] * sin(2 * PI * turn * (p + 1))
            out[i] = (sum * fade * LOUD * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
