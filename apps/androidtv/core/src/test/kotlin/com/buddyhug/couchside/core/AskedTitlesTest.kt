package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.vod.AskedTitles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AskedTitlesTest {
    private val asked = AskedTitles.decode(
        """{"titles":[
          {"kind":"tv","title":"Money Heist","original":"La casa de papel","year":"2017"},
          {"kind":"movie","title":"The Italian Job","original":"The Italian Job","year":"2003"},
          {"kind":"movie","title":"The Heist of the Century","original":"El robo del siglo","year":"2020"},
          {"kind":"movie","title":"Up","original":"Up"}]}""",
    )!!

    @Test
    fun `suggested titles are found by either name, the best fits first and each once`() {
        val movies = listOf("Heat", "UP", "ES - El Robo del Siglo (2020)", "EN - The Heist of the Century 4K")
        val shows = listOf("La Casa de Papel", "Money Heist")
        assertEquals(listOf("La Casa de Papel", "ES - El Robo del Siglo (2020)", "UP"), asked.pick(movies, shows) { it })
    }

    @Test
    fun `a movie isn't taken for a show of the same name`() {
        assertEquals(emptyList<String>(), asked.pick(listOf("Money Heist"), listOf("Up")) { it })
    }

    @Test
    fun `a year tells the remake from the original, and may be one off`() {
        assertEquals(emptyList<String>(), asked.pick(listOf("The Italian Job (1969)"), emptyList()) { it })
        assertEquals(listOf("The Italian Job (2004)"), asked.pick(listOf("The Italian Job (1969)", "The Italian Job (2004)"), emptyList()) { it })
        assertEquals(listOf("The Italian Job"), asked.pick(listOf("The Italian Job"), emptyList()) { it })
    }

    @Test
    fun `two suggestions with one name each find their own`() {
        val both = AskedTitles.decode(
            """{"titles":[{"kind":"movie","title":"Nosferatu","year":"2024"},{"kind":"movie","title":"Nosferatu","year":"1922"}]}""",
        )!!
        assertEquals(listOf("Nosferatu (2024)", "Nosferatu (1922)"), both.pick(listOf("Nosferatu (1922)", "Nosferatu (2024)"), emptyList()) { it })
    }

    @Test
    fun `three words are a request, and fewer a name`() {
        assertTrue(AskedTitles.isRequest("funny heist movie"))
        assertFalse(AskedTitles.isRequest("tom  hanks "))
    }

    @Test
    fun `an unreadable answer is null`() = assertNull(AskedTitles.decode("nope"))
}
