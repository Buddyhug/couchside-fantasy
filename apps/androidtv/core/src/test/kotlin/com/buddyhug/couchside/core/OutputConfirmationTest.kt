package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.playback.OutputConfirmation
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OutputConfirmationTest {
    private val output = OutputConfirmation()
    private val formats = FormatMemory()
    private fun frame(id: String, at: Long = 200) =
        output.acknowledge(id, at, false, false, true, formats::played)

    @Test fun `only actual output of the final attempt teaches the original source once`() {
        repeat(2) { i ->
            output.select("a")
            val first = output.open(false)
            output.start(10)
            val second = output.open(true)
            output.start(100)
            assertFalse(frame(first))
            assertFalse(frame(second, 99))
            assertFalse(formats.isSwapped("a"))
            assertTrue(frame(second))
            repeat(20) { assertFalse(frame(second)) }
            assertEquals(i == 1, formats.isSwapped("a"))
        }
    }

    @Test fun `old frames cannot acknowledge another channel or a later visit to the same source`() {
        output.select("a")
        val first = output.open(true)
        output.start(1)
        for (id in listOf("b", "a")) {
            output.select(id)
            val next = output.open(false)
            output.start(2)
            assertFalse(frame(first))
            assertTrue(frame(next))
        }
    }

    @Test fun `audio needs a selected audio track and no selected video`() {
        output.select("radio")
        val item = output.open(false)
        output.start(20)
        assertFalse(output.acknowledge(item, 40, true, false, false, formats::played))
        assertFalse(output.acknowledge(item, 40, true, true, true, formats::played))
        assertTrue(output.acknowledge(item, 40, true, true, false, formats::played))
        assertFalse(frame(item))
    }

    @Test fun `Home discards old callbacks and returning cannot count a confirmed feed twice`() {
        output.select("a")
        val item = output.open(true)
        output.start(0)
        output.stop()
        assertFalse(frame(item))
        output.start(300)
        assertFalse(frame(item, 250))
        assertTrue(frame(item, 325))
        output.stop()
        output.start(400)
        assertFalse(frame(item, 425))
        assertFalse(formats.isSwapped("a"))
    }

    @Test fun `movie output never changes a live format`() {
        output.select(null)
        val item = output.open(false)
        output.start(0)
        assertTrue(output.acknowledge(item, 100, false, false, true) { _, _ -> error("unexpected source") })
    }
}
