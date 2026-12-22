package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.VoiceQuery
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What a spoken search becomes. */
class VoiceQueryTest {
    @Test
    fun `a bare name is kept`() {
        assertEquals("tom hanks", VoiceQuery.clean("tom hanks"))
        assertEquals("ESPN", VoiceQuery.clean("  ESPN. "))
    }

    @Test
    fun `a leading command is dropped`() {
        assertEquals("Batman", VoiceQuery.clean("Search for Batman"))
        assertEquals("Batman", VoiceQuery.clean("watch Batman"))
        assertEquals("ESPN", VoiceQuery.clean("play ESPN please."))
    }

    @Test
    fun `a command word alone is the search`() {
        assertEquals("Watch", VoiceQuery.clean("Watch"))
        assertEquals("find", VoiceQuery.clean("find"))
    }

    @Test
    fun `the or channel after a command is dropped`() {
        assertEquals("Chiefs game", VoiceQuery.clean("show me the Chiefs game"))
        assertEquals("ESPN", VoiceQuery.clean("go to channel ESPN"))
    }
}
