package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormatMemoryTests {
    @Test
    fun `asks for the format that plays once the first has failed on two channels in a row`() {
        val memory = FormatMemory()
        assertFalse(memory.isSwapped("a"))
        memory.played("a", inSecond = true)
        assertFalse(memory.isSwapped("a"), "one channel can be odd")
        memory.played("a", inSecond = true)
        assertTrue(memory.isSwapped("a"))
        assertFalse(memory.isSwapped("b"), "another source is asked as before")
    }

    @Test
    fun `a channel that plays in the first format starts the count over`() {
        val memory = FormatMemory()
        memory.played("a", inSecond = true)
        memory.played("a", inSecond = false)
        memory.played("a", inSecond = true)
        assertFalse(memory.isSwapped("a"))
    }

    @Test
    fun `turns back when the provider starts taking the other format again`() {
        val memory = FormatMemory()
        repeat(2) { memory.played("a", inSecond = true) }
        memory.played("a", inSecond = false)
        assertTrue(memory.isSwapped("a"), "it stays while that format plays")
        repeat(2) { memory.played("a", inSecond = true) }
        assertFalse(memory.isSwapped("a"))
    }

    @Test
    fun `a format someone picks is asked for first everywhere`() {
        val memory = FormatMemory()
        repeat(2) { memory.played("a", inSecond = true) }
        memory.clear()
        assertFalse(memory.isSwapped("a"))
    }
}
