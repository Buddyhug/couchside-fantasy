package com.buddyhug.couchside.core.karaoke

import kotlin.math.abs
import kotlin.math.exp

/**
 * The dot that shows a singer's pitch, always on the line that crosses the notes. It glides to each pitch
 * heard, stays where it was, dimmer, while nothing is, and leaves a short tail of where it has been.
 */
class VoiceDot {
    /** Where the dot was when the song was at [ms], and how bright: 1 while they sing, 0 at rest. */
    data class Spot(val ms: Long, val pitch: Float, val glow: Float)

    /** The dot now; null until something is heard. */
    var now: Spot? = null
        private set

    private val spots = ArrayDeque<Spot>()

    /** Where it has been, the oldest first, up to now. */
    val tail: List<Spot> get() = spots

    /** The song is at [ms], and the pitch last heard was [pitch], at [heardMs]. */
    fun move(ms: Long, heardMs: Long?, pitch: Float?) {
        val before = now
        val passed = before?.let { ms - it.ms } ?: 0
        if (before != null && passed == 0L) return
        // Moved in the song, or started over: what it drew belongs to another place.
        val jumped = passed !in 0..JUMP_MS
        if (jumped) spots.clear()
        val heard = pitch != null && heardMs != null && ms - heardMs in -FRESH_MS..FRESH_MS
        val next = when {
            before == null -> if (heard) Spot(ms, pitch!!, 1f) else return
            jumped -> Spot(ms, if (heard) pitch!! else before.pitch, if (heard) 1f else 0f)
            heard -> Spot(
                ms,
                // A leap of half an octave isn't a slide, so the dot goes straight there.
                if (abs(pitch!! - before.pitch) >= LEAP) pitch else before.pitch + (pitch - before.pitch) * eased(passed, GLIDE_MS),
                before.glow + (1 - before.glow) * eased(passed, GLIDE_MS),
            )
            else -> before.copy(ms = ms, glow = before.glow * (1 - eased(passed, DIM_MS)))
        }
        now = next
        spots += next
        while (spots.first().ms < ms - TAIL_MS) spots.removeFirst()
    }

    /** How much of the way is made in [passed] ms, when most of it takes [over]. */
    private fun eased(passed: Long, over: Double): Float = (1 - exp(-passed / over)).toFloat()

    companion object {
        /** How long the tail is. */
        const val TAIL_MS = 700L

        /** Pitches this far apart, in semitones, aren't joined. */
        const val LEAP = 6f

        /** A pitch heard this lately is still being sung: a mic's come a few times a second. */
        private const val FRESH_MS = 250L
        private const val JUMP_MS = 500L
        private const val GLIDE_MS = 45.0
        private const val DIM_MS = 160.0
    }
}
