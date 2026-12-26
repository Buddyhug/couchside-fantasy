package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.SmoothClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SmoothClockTests {
    private val frame = 16_666_667L

    @Test
    fun `an uneven player still moves evenly, and stays with it`() {
        val clock = SmoothClock()
        val shown = (0..600).map { i ->
            val real = i * frame / 1_000_000
            // The player's word: only every 40 ms, and up to 20 ms late.
            clock.at(i * frame, real / 40 * 40 - (i % 3) * 10, playing = true) to real
        }
        val steps = shown.zipWithNext { a, b -> b.first - a.first }.drop(60)
        assertTrue(steps.all { it in 12..21 }, "steps ${steps.min()} to ${steps.max()}")
        assertTrue(shown.drop(60).all { (at, real) -> abs(at - real) < 60 })
    }

    @Test
    fun `a player that is suddenly somewhere else is caught up with, not jumped to`() {
        val clock = SmoothClock()
        val shown = (0..400).map { i ->
            val real = i * frame / 1_000_000
            clock.at(i * frame, if (i < 100) real else real + 150, playing = true) to real
        }
        val steps = shown.zipWithNext { a, b -> b.first - a.first }
        assertTrue(steps.all { it in 15..19 }, "steps ${steps.min()} to ${steps.max()}")
        assertTrue(abs(shown.last().first - shown.last().second - 150) < 5)
    }

    @Test
    fun `it goes where the song goes when it's paused or started over`() {
        val clock = SmoothClock()
        assertEquals(5_000, clock.at(0, 5_000, playing = true))
        assertEquals(5_010, clock.at(frame, 5_010, playing = false))
        assertEquals(5_010, clock.at(100 * frame, 5_010, playing = false))
        assertEquals(0, clock.at(101 * frame, 0, playing = true))
        assertEquals(0, clock.at(102 * frame, -300, playing = false))
    }
}
