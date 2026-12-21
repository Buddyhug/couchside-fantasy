package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeFailover
import com.buddyhug.couchside.core.fantasy.BridgeSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BridgeFailoverTests {
    private val home = "http://192.168.1.234:8787"
    private val tailscale = "https://jollyginger.taildfa126.ts.net"

    @Test
    fun `addresses are the main one then a different fallback`() {
        assertEquals(2, BridgeFailover.addresses(home, tailscale).size)
        assertEquals(1, BridgeFailover.addresses(home, null).size)
        assertEquals(1, BridgeFailover.addresses(home, "http://192.168.1.234:8787/").size)
        assertEquals(1, BridgeFailover.addresses(home, "not an address").size)
        assertTrue(BridgeFailover.addresses(null, tailscale).size == 1)
    }

    @Test
    fun `a failure tries the fallback at once, then waits and begins at the main one`() {
        val list = BridgeFailover.addresses(home, tailscale)
        val failover = BridgeFailover()
        assertEquals(list[0], failover.active(list))
        assertTrue(failover.failed(list.size))
        assertEquals(list[1], failover.active(list))
        assertTrue(failover.onFallback)
        // Both failed: wait, then main first.
        assertFalse(failover.failed(list.size))
        assertEquals(list[0], failover.active(list))
        assertFalse(failover.onFallback)
    }

    @Test
    fun `a success on the fallback stays there until switched back`() {
        val list = BridgeFailover.addresses(home, tailscale)
        val failover = BridgeFailover()
        failover.failed(list.size)
        failover.succeeded()
        assertTrue(failover.onFallback)
        failover.switchTo(0)
        assertFalse(failover.onFallback)
        // A new round again tries the fallback after one failure.
        assertTrue(failover.failed(list.size))
    }

    @Test
    fun `with one address a failure only waits`() {
        val list = BridgeFailover.addresses(home, null)
        val failover = BridgeFailover()
        assertFalse(failover.failed(list.size))
        assertEquals(list[0], failover.active(list))
        assertNull(failover.active(emptyList()))
    }

    @Test
    fun `the fallback address is saved with the settings and optional in older files`() {
        val saved = BridgeSettings(address = home, fallbackAddress = tailscale, deviceToken = "t").toJson()
        assertEquals(tailscale, BridgeSettings.fromJson(saved).fallbackAddress)
        assertNull(BridgeSettings.fromJson("""{"address":"$home"}""").fallbackAddress)
    }
}
