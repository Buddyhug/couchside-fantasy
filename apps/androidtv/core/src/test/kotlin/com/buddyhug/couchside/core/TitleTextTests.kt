package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.TitleText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TitleTextTest {
    @Test
    fun `a shown title loses the country in front and the year at the end`() {
        assertEquals("Low Tide", TitleText.shown("EN - Low Tide (2026)"))
        assertEquals("Low Tide", TitleText.shown(" US | Low Tide (1998) "))
        assertEquals("Glass City", TitleText.shown("FR:Glass City"))
        assertEquals("Redline", TitleText.shown("Redline"))
    }

    @Test
    fun `a shown title keeps what only looks like a country or a year`() {
        assertEquals("Undertow (Part 2)", TitleText.shown("Undertow (Part 2)"))
        assertEquals("Undertow (2026) Extended", TitleText.shown("Undertow (2026) Extended"))
        assertEquals("Undertow (1899)", TitleText.shown("Undertow (1899)"))
        assertEquals("Four - Square", TitleText.shown("Four - Square"))
        assertEquals("us - them", TitleText.shown("us - them"))
        // Nothing would be left, so the name stays as it is.
        assertEquals("(2026)", TitleText.shown("(2026)"))
        assertEquals("EN -", TitleText.shown("EN - "))
    }

    @Test
    fun `a title to look up loses marks, years, brackets and quality tags`() {
        assertEquals("Low Tide", TitleText.plain("4K | Low Tide (2026) [MULTI-SUB] HDR"))
        assertEquals("Low Tide", TitleText.plain("en: Low   Tide 1080p"))
        assertEquals("Newhaven", TitleText.plain("Newhaven"))
        assertEquals("", TitleText.plain("[4K]"))
    }
}
