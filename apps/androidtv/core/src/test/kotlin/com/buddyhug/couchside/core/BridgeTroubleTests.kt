package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeTrouble
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class BridgeTroubleTests {
    @Test
    fun `tells a bridge that isn't running from a PC that's off`() {
        // OkHttp's words when nothing listens on the port: the cause names the refusal.
        val refused = ConnectException("Failed to connect to /192.168.1.50:8787").apply {
            initCause(ConnectException("failed to connect to /192.168.1.50 (port 8787): connect failed: ECONNREFUSED (Connection refused)"))
        }
        assertEquals(BridgeTrouble.NOT_RUNNING, BridgeTrouble.reason(refused, null))
        assertEquals(BridgeTrouble.PC_AWAY, BridgeTrouble.reason(ConnectException("Failed to connect to /192.168.1.50:8787"), null))
        assertEquals(BridgeTrouble.PC_AWAY, BridgeTrouble.reason(NoRouteToHostException("No route to host"), null))
        assertEquals(BridgeTrouble.PC_AWAY, BridgeTrouble.reason(SocketTimeoutException("timeout"), null))
    }

    @Test
    fun `reads Tailscale's answer for a bridge that's down`() {
        val any = IOException("unexpected")
        for (status in 502..504) assertEquals(BridgeTrouble.NOT_RUNNING, BridgeTrouble.reason(any, status))
        assertEquals("The bridge answered HTTP 500.", BridgeTrouble.reason(any, 500))
        assertEquals("Can't find the bridge's address.", BridgeTrouble.reason(UnknownHostException("pc.example"), null))
        assertEquals("The connection to the bridge dropped.", BridgeTrouble.reason(any, null))
    }

    @Test
    fun `says what to do only when there is something to do`() {
        assertNotNull(BridgeTrouble.hint(BridgeTrouble.NOT_RUNNING))
        assertNotNull(BridgeTrouble.hint(BridgeTrouble.PC_AWAY))
        assertNull(BridgeTrouble.hint("The connection to the bridge dropped."))
        assertEquals("Bridge isn't running", BridgeTrouble.short(BridgeTrouble.NOT_RUNNING))
        assertEquals("PC isn't answering", BridgeTrouble.short(BridgeTrouble.PC_AWAY))
        assertEquals("Reconnecting…", BridgeTrouble.short("The bridge closed the connection."))
    }
}
