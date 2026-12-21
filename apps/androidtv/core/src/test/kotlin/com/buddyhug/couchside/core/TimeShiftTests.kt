package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimeShiftTest {
    @Test
    fun `live to start with`() {
        val live = TimeShift()
        assertEquals(0, live.behindSec(1_000))
        assertFalse(live.isBehind(1_000))
        assertFalse(live.isPaused)
    }

    @Test
    fun `paused, the gap grows with the clock and stays once resumed`() {
        val paused = TimeShift().pause(10_000)
        assertTrue(paused.isPaused)
        assertEquals(20, paused.behindSec(30_000))
        val resumed = paused.resume(30_000)
        assertFalse(resumed.isPaused)
        assertEquals(20, resumed.behindSec(90_000))
    }

    @Test
    fun `a second pause keeps the first start`() {
        val once = TimeShift().pause(1_000)
        assertEquals(once, once.pause(5_000))
    }

    @Test
    fun `skipping back adds to the gap and forward takes away, never past live`() {
        val back = TimeShift().back(0, 15_000)
        assertEquals(15, back.behindSec(0))
        assertTrue(back.isBehind(0))
        assertEquals(0, back.forward(0, 30_000).behindSec(0))
        assertEquals(5, back.forward(0, 10_000).behindSec(0))
    }

    @Test
    fun `skipping while paused counts from now`() {
        val paused = TimeShift().pause(0)
        val skipped = paused.back(10_000, 15_000)
        assertEquals(25, skipped.behindSec(10_000))
        assertEquals(30, skipped.behindSec(15_000))
    }

    @Test
    fun `go live clears it`() {
        assertEquals(TimeShift(), TimeShift().back(0, 15_000).live())
    }
}
