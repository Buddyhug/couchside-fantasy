package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.CastParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CastParserTests {
    @Test
    fun parsesAndDeduplicatesCastList() {
        val parsed = CastParser.parse("Tom Hanks, Robin Wright,  Tom hanks , N/A, Gary Sinise; Sally Field")
        assertEquals(listOf("Tom Hanks", "Robin Wright", "Gary Sinise", "Sally Field"), parsed)
    }

    @Test
    fun ignoresEmptyAndPlaceholderValues() {
        assertEquals(emptyList<String>(), CastParser.parse(null))
        assertEquals(emptyList<String>(), CastParser.parse("  , N/A , unknown , - "))
    }

    @Test
    fun matchesActorCaseInsensitively() {
        assertTrue(CastParser.matches("Bryan Cranston, Aaron Paul, Anna Gunn", "cranston"))
        assertFalse(CastParser.matches("Bryan Cranston, Aaron Paul", "Hanks"))
        assertFalse(CastParser.matches("Bryan Cranston", "a"))
    }
}
