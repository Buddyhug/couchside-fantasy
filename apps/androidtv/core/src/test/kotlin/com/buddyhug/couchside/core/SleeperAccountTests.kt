package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeHttp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The TV's side of docs/bridge-api.md's `/device/sleeper`. */
class SleeperAccountTest {
    @Test
    fun `reads each kind of answer`() {
        val own = BridgeHttp.sleeperAccount("""{"username":"dtrue","source":"device"}""")
        assertTrue(own.own)
        assertEquals("dtrue", own.label)

        val bridge = BridgeHttp.sleeperAccount("""{"username":"house","source":"bridge"}""")
        assertFalse(bridge.own)
        assertEquals("house (the bridge's)", bridge.label)

        assertEquals("Not set", BridgeHttp.sleeperAccount("""{"username":null,"source":"none"}""").label)
    }

    @Test
    fun `sends the username trimmed`() {
        assertEquals("""{"username":"dtrue"}""", BridgeHttp.sleeperUsername("  dtrue "))
    }

    @Test
    fun `says what the bridge would refuse, before asking`() {
        assertNull(BridgeHttp.sleeperUsernameProblem("dtrue_12"))
        assertNull(BridgeHttp.sleeperUsernameProblem(""))
        assertNotNull(BridgeHttp.sleeperUsernameProblem("d true"))
        assertNotNull(BridgeHttp.sleeperUsernameProblem("../admin"))
        assertNotNull(BridgeHttp.sleeperUsernameProblem("x".repeat(65)))
    }
}
