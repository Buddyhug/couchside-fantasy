package com.buddyhug.couchside.core.karaoke

import kotlin.math.abs

/**
 * Where a playing song is, for each picture drawn. A player tells its place in uneven steps, which makes
 * notes stutter, so this runs on time itself and leans gently toward what the player says. It never
 * steps back, unless the song did.
 */
class SmoothClock {
    private var at = 0.0
    private var lastNanos: Long? = null

    /** The place to draw at [nanos], when the player says [toldMs]. */
    fun at(nanos: Long, toldMs: Long, playing: Boolean): Long {
        val passed = lastNanos?.let { (nanos - it) / 1e6 } ?: 0.0
        val fresh = lastNanos == null
        lastNanos = nanos
        val expected = at + passed
        val off = toldMs - expected
        // Paused, just started, moved in the song, or the pictures stopped for a while: go where the player is.
        if (!playing || fresh || abs(off) > JUMP_MS || passed > JUMP_MS) {
            at = toldMs.toDouble()
        } else {
            at = maxOf(at, expected + (off * LEAN).coerceIn(-passed * BEND, passed * BEND))
        }
        return at.toLong().coerceAtLeast(0)
    }

    private companion object {
        const val JUMP_MS = 250.0

        /** How much of the difference is made up in one picture: about half a second for most of it. */
        const val LEAN = 0.03

        /** Never more than this much faster or slower than the song, so catching up can't be seen. */
        const val BEND = 0.08
    }
}
