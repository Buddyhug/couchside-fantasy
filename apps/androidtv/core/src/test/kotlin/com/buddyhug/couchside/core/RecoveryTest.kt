package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.playback.Recovery
import com.buddyhug.couchside.core.playback.Recovery.Action
import com.buddyhug.couchside.core.playback.RecoveryBudget
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RecoveryTest {
    @Test fun `six loader delays then a hard stop even if the loader keeps asking`() {
        for (status in listOf(null, 408, 429, 500, 502, 503, 504)) {
            assertEquals(
                listOf(null, 500L, 1000L, 1500L, 2000L, 3000L, 4000L, null),
                (0..7).map { Recovery.delayMs(it, status, false) },
            )
            assertNull(Recovery.delayMs(Int.MAX_VALUE, status, false))
        }
        for (status in listOf(400, 401, 403, 404, 410)) assertNull(Recovery.delayMs(1, status, false))
        assertNull(Recovery.delayMs(1, null, true))
    }

    @Test fun `auth never falls through to HLS a second URL or a reconnect`() {
        for (status in listOf(401, 403, 410)) {
            for (played in listOf(false, true)) {
                assertEquals(Action.STOP, Recovery.afterError(status, played, true, true, true, true))
            }
        }
    }

    @Test fun `404 permits only an initial distinct format and no reconnect`() {
        assertEquals(Action.OTHER_FORMAT, Recovery.afterError(404, false, true, true, true, false))
        assertEquals(Action.STOP, Recovery.afterError(404, false, true, false, true, false))
        assertEquals(Action.STOP, Recovery.afterError(404, true, false, true, true, false))
    }

    @Test fun `format detection is distinct from network and decoder recovery`() {
        assertEquals(Action.FORCE_HLS, Recovery.afterError(null, false, true, true, false, false))
        assertEquals(Action.STOP, Recovery.afterError(null, false, false, false, false, false))
        assertEquals(Action.STOP, Recovery.afterError(429, false, false, true, true, false))
        assertEquals(Action.RECONNECT, Recovery.afterError(null, false, false, false, false, true))
        for (status in listOf(null, 408, 429, 500, 503)) {
            assertEquals(Action.RECONNECT, Recovery.afterError(status, true, false, true, true, false))
        }
        assertEquals(Action.STOP, Recovery.afterError(null, true, false, false, false, false))
    }

    @Test fun `sixth reconnect blocked until an old event expires in the moving window`() {
        val budget = RecoveryBudget()
        repeat(5) { assertTrue(budget.reconnect(it * 1_000L)) }
        assertFalse(budget.reconnect(119_999))
        assertTrue(budget.reconnect(120_000))
        assertFalse(budget.reconnect(120_001))
        assertTrue(budget.reconnect(121_000))
    }

    @Test fun `prepares format changes and brief READY cannot extend a stall`() {
        val budget = RecoveryBudget()
        budget.arm(0)
        for (i in 1..19) {
            budget.arm(i * 1_000L)
            budget.sample(i * 1_000L, i * 500L)
        }
        assertFalse(budget.expired(19_999))
        assertTrue(budget.expired(20_000))
        assertFalse(budget.reconnect(20_001))
    }

    @Test fun `real progress extends deadline but a frozen clock does not`() {
        val budget = RecoveryBudget()
        budget.arm(0)
        budget.sample(1_000, 30L)
        budget.sample(2_000, 1_030L)
        budget.sample(17_000, 1_030L)
        assertFalse(budget.expired(21_999))
        assertTrue(budget.expired(22_000))
    }

    @Test fun `pause and background suspend timeout without replenishing reconnects`() {
        val budget = RecoveryBudget()
        budget.arm(0)
        repeat(5) { assertTrue(budget.reconnect(it.toLong())) }
        budget.suspendClock()
        assertFalse(budget.expired(60_000))
        budget.arm(60_000)
        assertFalse(budget.reconnect(60_000))
        assertFalse(budget.expired(79_999))
        assertTrue(budget.expired(80_000))
    }
}
