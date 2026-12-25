package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.TitleText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import kotlin.random.Random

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

    @Test
    fun `a name with nothing to tidy comes back as it is, with nothing made`() {
        for (name in listOf("Low Tide", "Newhaven", "Undertow (Part 2)", "us - them", "WALL-E", "Ñandú", "Low Tide (1899)", "A", "")) {
            assertSame(name, TitleText.shown(name), name)
        }
        for (name in listOf("Low Tide", "Newhaven", "Undertow (Part 2)", "Four - Square", "Renewed", "4Kids", "Ñandú", "")) {
            assertSame(name, TitleText.plain(name), name)
        }
    }

    @Test
    fun `spaces that don't break a line count as spaces`() {
        assertEquals("Low Tide", TitleText.shown("EN\u00A0-\u00A0Low Tide\u00A0(2026)\u00A0"))
        assertEquals("Low Tide", TitleText.plain("Low\u00A0\u00A0Tide\u2003HDR"))
        assertEquals("Low Tide", TitleText.plain("4K\u00A0|\u00A0Low\tTide"))
    }

    @Test
    fun `a quality tag is only taken out where it's a word of its own`() {
        assertEquals("Añonew", TitleText.plain("Añonew"))
        assertEquals("Low_4K", TitleText.plain("Low_4K"))
        assertEquals("Low-", TitleText.plain("Low-4K"))
        assertEquals("Low -", TitleText.plain("Low 4K-HDR"))
        assertEquals("4K4K", TitleText.plain("4K4K"))
        assertEquals("Low Tide", TitleText.plain("Low 2160P Tide hevc"))
    }

    @Test
    fun `what's taken out first can make room for what's taken out next`() {
        // The year goes, then the brackets around where it was, then the tag they stood in.
        assertEquals("", TitleText.plain("4[(1999)]K"))
        assertEquals("Low Tide", TitleText.plain("Low [a[b] Tide"))
        assertEquals("Low [a Tide", TitleText.plain("Low [a Tide"))
        assertEquals("Low Tide", TitleText.plain("Low (1999)(2001) Tide"))
        assertEquals("Low (199) Tide", TitleText.plain("Low (199) Tide"))
    }

    /** As the patterns this was written with made them, for names in plain letters, where patterns read the same everywhere. */
    @Test
    fun `names are tidied as the patterns tidied them`() {
        val pieces = listOf(
            "EN", "US", "UK", "FR", "en", "MULTI", "Multi", "ABCD", "4K", "4k", "UHD", "FHD", "HD", "SD", "HDR", "HEVC", "hevc", "NEW", "New", "new",
            "2160p", "1080P", "720p", "(1999)", "(2026)", "(1899)", "(20267)", "(199)", "(", ")", "[", "]", "[x]", "[MULTI-SUB]", " ", "  ", "\t", "\n", "\r",
            "\u000B", "\u000C", "-", "|", ":", "_", ".", "Low", "Tide", "a", "Z", "7", "19", "20", "p", "K",
        )
        val random = Random(20261225)
        val names = listOf("", " ", "EN - ", "(2026)", " US | Low Tide (1998) ", "en: Low   Tide 1080p", "4K | Low Tide (2026) [MULTI-SUB] HDR") +
            List(120_000) { buildString { repeat(random.nextInt(1, 9)) { append(pieces[random.nextInt(pieces.size)]) } } }
        for (name in names) {
            assertEquals(Patterns.shown(name), TitleText.shown(name)) { "shown(${name.escaped()})" }
            assertEquals(Patterns.plain(name), TitleText.plain(name)) { "plain(${name.escaped()})" }
        }
    }

    private fun String.escaped() = map { if (it in ' '..'~') it.toString() else "\\u%04X".format(it.code) }.joinToString("")

    /** [TitleText] as it was before Dec 25, 2026, word for word. */
    private object Patterns {
        private val COUNTRY = Regex("""^\s*[A-Z]{2,3}\s*[-|:]\s*""")
        private val YEAR_AT_END = Regex("""\s*\((?:19|20)\d{2}\)\s*$""")

        private val MARK = Regex("""^(?:EN|US|UK|4K|UHD|FHD|HD|SD|MULTI)\s*[-:|]\s*""", RegexOption.IGNORE_CASE)
        private val YEAR = Regex("""\(\d{4}\)""")
        private val BRACKETS = Regex("""\[[^\]]*]""")
        private val QUALITY = Regex("""\b(2160p|1080p|720p|4K|UHD|HDR|HEVC|NEW)\b""", RegexOption.IGNORE_CASE)
        private val SPACES = Regex("""\s+""")

        fun shown(name: String): String {
            var title = COUNTRY.replace(name, "")
            if (title.trimEnd().endsWith(')')) title = YEAR_AT_END.replace(title, "")
            return title.trim().ifBlank { name.trim() }
        }

        fun plain(name: String): String {
            var title = MARK.replace(name, "")
            if ('(' in title) title = YEAR.replace(title, "")
            if ('[' in title) title = BRACKETS.replace(title, "")
            title = QUALITY.replace(title, "")
            return (if (hasSpacesToJoin(title)) SPACES.replace(title, " ") else title).trim()
        }

        private fun hasSpacesToJoin(text: String): Boolean {
            var before = false
            for (c in text) {
                val space = c.isWhitespace()
                if (space && (before || c != ' ')) return true
                before = space
            }
            return false
        }
    }
}
