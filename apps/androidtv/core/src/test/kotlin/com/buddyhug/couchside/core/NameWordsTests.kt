package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.profile.NameWords
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NameWordsTest {
    private fun NameWords.find(name: String) = areIn(NameWords.plain(name))

    @Test
    fun `a long word is found anywhere, a short one only as a whole word`() {
        val words = NameWords(listOf("latin", "cine", "rcn"))
        assertTrue(words.find("USA| LATINO Cinema"))
        assertTrue(words.find("Cine Clásico"))
        assertTrue(words.find("MX|cine"))
        assertTrue(words.find("Cinema y cine"))
        assertTrue(words.find("CO: RCN-HD"))
        assertFalse(words.find("Cinema Hits"))
        assertFalse(words.find("rcn2 HD"))
        assertFalse(words.find(""))
    }

    @Test
    fun `accents and case don't matter, in the name or in the words`() {
        assertEquals("peliculas en espanol", NameWords.plain("Películas en ESPAÑOL"))
        assertTrue(NameWords(listOf("  Desafío ")).find("DESAFIO the box"))
        assertTrue(NameWords(listOf("desafio")).find("Desafi\u0301o The Box"))
    }

    @Test
    fun `no words find nothing`() {
        val none = NameWords(listOf(" ", ""))
        assertTrue(none.isEmpty)
        assertFalse(none.find("Anything"))
    }

    @Test
    fun `each list gets the first names with its words, up to so many`() {
        val names = listOf("La Voz", "MasterChef", "Top Chef: La Voz", "Chef 4", "La Voz Kids", "Else")
        val cooking = NameWords(listOf("masterchef", "chef"))
        val singing = NameWords(listOf("la voz"))
        val nothing = NameWords(emptyList())
        assertEquals(
            listOf(listOf("MasterChef", "Top Chef: La Voz"), listOf("La Voz", "Top Chef: La Voz"), emptyList<String>()),
            NameWords.pick(names, listOf(cooking, singing, nothing), 2) { it },
        )
        assertEquals(listOf(listOf("MasterChef", "Top Chef: La Voz", "Chef 4")), NameWords.pick(names, listOf(cooking), 9) { it })
    }

    @Test
    fun `it reads no further once every list is full`() {
        var read = 0
        NameWords.pick(List(1_000) { "La Voz $it" }, listOf(NameWords(listOf("la voz"))), 24) { it.also { read += 1 } }
        assertEquals(24, read)
    }

    @Test
    fun `the Colombia page's rows come out of one read of a library`() {
        val library = List(20_000) { "EN - Quiet Harbor $it" } + listOf("MasterChef Colombia", "Desafío The Box", "Yo Me Llamo", "Richard Ríos: El Camino")
        var read = 0
        val rows = NameWords.pick(library, HomePages.COLOMBIA_TOPICS.map { it.inTitles }, 24) { it.also { read += 1 } }
        assertEquals(listOf("MasterChef Colombia", "Yo Me Llamo", "Desafío The Box", "Richard Ríos: El Camino"), rows.map { it.single() })
        assertEquals(library.size, read)
    }
}
