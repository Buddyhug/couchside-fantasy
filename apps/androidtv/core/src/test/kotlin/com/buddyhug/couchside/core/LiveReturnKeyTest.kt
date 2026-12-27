package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.playback.LiveReturnKey
import com.buddyhug.couchside.core.playback.LiveReturnKey.Result
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LiveReturnKeyTest {
    private val key = LiveReturnKey()

    private fun event(
        first: Boolean = false, up: Boolean = false, held: Boolean = false,
        cancelled: Boolean = false, available: Boolean = true, press: Long = 7,
    ) = key.handle(press, first, up, held, cancelled, available)

    @Test fun `short back goes through without waiting`() {
        assertEquals(Result.PASS, event(first = true))
        assertEquals(Result.PASS, event(up = true))
    }

    @Test fun `hold opens only once and the player never receives the release`() {
        event(first = true)
        assertEquals(Result.PASS, event())
        assertEquals(Result.OPEN, event(held = true))
        assertEquals(Result.CONSUME, event(held = true, available = false))
        assertEquals(Result.CONSUME, event(up = true, available = false))
        assertEquals(Result.PASS, event(first = true, press = 8))
        assertEquals(Result.PASS, event(up = true, press = 8))
    }

    @Test fun `a remote without repeat can report the hold on release`() {
        event(first = true)
        assertEquals(Result.OPEN, event(up = true, held = true))
    }

    @Test fun `cancelled unmatched and unavailable holds never open a player`() {
        assertEquals(Result.PASS, event(held = true))
        event(first = true, available = false)
        assertEquals(Result.PASS, event(up = true, held = true))
        event(first = true)
        assertEquals(Result.PASS, event(up = true, held = true, cancelled = true))
        event(first = true)
        assertEquals(Result.PASS, event(held = true, available = false))
        assertEquals(Result.PASS, event(up = true, held = true))
    }
}
