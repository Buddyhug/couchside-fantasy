package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UpdateStatusTest {
    @Test
    fun `says updating, then done once everything has ended`() {
        val status = UpdateStatus()
        assertEquals(UpdateState.Idle, status.state.value)
        status.begin("channels")
        status.begin("movies")
        assertEquals(UpdateState.Updating("movies"), status.state.value)
        status.end("movies", ok = true)
        assertEquals(UpdateState.Updating("channels"), status.state.value)
        status.end("channels", ok = true)
        assertEquals(UpdateState.Done(1), status.state.value)
        status.clearDone()
        assertEquals(UpdateState.Idle, status.state.value)
    }

    @Test
    fun `says nothing when only failures ended it`() {
        val status = UpdateStatus()
        status.begin("channels")
        status.end("channels", ok = false)
        assertEquals(UpdateState.Idle, status.state.value)
    }

    @Test
    fun `one that worked is enough to say done`() {
        val status = UpdateStatus()
        status.begin("a")
        status.begin("b")
        status.end("a", ok = false)
        status.end("b", ok = true)
        assertEquals(UpdateState.Done(1), status.state.value)
    }

    @Test
    fun `clearing done does not hide a new update`() {
        val status = UpdateStatus()
        status.begin("a")
        status.end("a", ok = true)
        status.begin("b")
        status.clearDone()
        assertEquals(UpdateState.Updating("b"), status.state.value)
    }
}
