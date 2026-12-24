package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.profile.NameWords
import com.buddyhug.couchside.core.profile.TopicRows
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TopicRowsTest {
    private fun names(what: String, count: Int) = List(count) { "$what $it" }

    @Test
    fun `rows with enough in them stay apart, and a show is only in the first that has it`() {
        val cooking = names("Chef", 6)
        val rows = TopicRows.arrange(listOf(cooking, names("Voz", 7), listOf("Chef 0", "Exatlón"))) { it }
        assertEquals(listOf(cooking, names("Voz", 7), listOf("Exatlón")), rows)
    }

    @Test
    fun `a row with too few goes into the last one`() {
        val rows = TopicRows.arrange(listOf(names("Chef", 5), names("Voz", 6), listOf("Exatlón"))) { it }
        assertEquals(listOf(emptyList(), names("Voz", 6), listOf("Exatlón") + names("Chef", 5)), rows)
        assertTrue(TopicRows.arrange(emptyList<List<String>>()) { it }.isEmpty())
    }

    @Test
    fun `cooking and singing shows with Spanish names are looked for in English libraries, English ones aren't`() {
        val (cooking, singing) = HomePages.COLOMBIA_TOPICS
        fun has(words: NameWords, name: String) = words.areIn(NameWords.plain(name))
        for (name in listOf("MasterChef Colombia", "Top Chef VIP", "MasterChef México")) assertTrue(has(cooking.inShowNames, name), name)
        for (name in listOf("MasterChef", "MasterChef Junior", "Top Chef", "Hell's Kitchen")) assertFalse(has(cooking.inShowNames, name), name)
        for (name in listOf("La Voz Kids", "Yo Me Llamo", "¿Quién es la máscara?")) assertTrue(has(singing.inShowNames, name), name)
        for (name in listOf("The Voice", "The X Factor", "American Idol", "The Masked Singer")) assertFalse(has(singing.inShowNames, name), name)
    }
}
