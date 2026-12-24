package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.vod.SpanishTitles
import com.buddyhug.couchside.core.xtream.TitleText
import java.text.Normalizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpanishTitlesTest {
    private val list = SpanishTitles.decode(
        """{"kind":"tv","titles":[
          {"title":"Pablo Escobar, The Drug Lord","original":"Pablo Escobar, el patrón del mal","year":"2012","colombian":true},
          {"title":"Money Heist","original":"La casa de papel","year":"2017"},
          {"title":"Roma","original":"Roma","year":"2018"}]}""",
    )!!

    @Test
    fun `provider names with country marks, tags, years and accents still match`() {
        assertTrue(list.has("ES - La Casa De Papel (2017)"))
        assertTrue(list.has("US| Money Heist [HD]"))
        assertTrue(list.has("Pablo Escobar el patron del mal"))
        assertFalse(list.has("Heat"))
    }

    @Test
    fun `by Spanish names alone, the English name isn't found`() {
        assertTrue(list.inSpanish().has("La casa de papel"))
        assertFalse(list.inSpanish().has("Money Heist"))
    }

    @Test
    fun `pick keeps the order of TMDB's list, one of each name, up to the limit`() {
        val library = listOf("Roma", "Heat", "La Casa de Papel", "LA CASA DE PAPEL 4K", "Pablo Escobar, el patrón del mal")
        assertEquals(
            listOf("Pablo Escobar, el patrón del mal", "La Casa de Papel", "Roma"),
            list.pick(library, 10) { it },
        )
        assertEquals(1, list.pick(library, 1) { it }.size)
    }

    @Test
    fun `an unreadable answer is null`() {
        assertNotNull(SpanishTitles.decode("""{"titles":[]}"""))
        assertEquals(null, SpanishTitles.decode("nope"))
    }

    /** How a key was made before it had to be quick: the answers must stay the same. */
    private fun keyBefore(name: String): String {
        val plain = TitleText.plain(TitleText.shown(name))
        val bare = Normalizer.normalize(plain.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return bare.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    @Test
    fun `a key is what it always was, for plain names and odd ones`() {
        val names = listOf(
            "ES - ¡Olé! Ñandú: Él (2019) [4K]", "ＣＩＮＥ", "İstanbul", "ISTANBUL", "straße", "Amélie & co.", "x²", "  ", "", "Ωmega 3",
            "La  Casa--De   Papel", "K-19", "\u212Aelvin", "a\u0301b", "a\u20DDb", "a\u0903b", "e\uD834\uDD65f", "😀 Feliz", "__A__", "1080p",
            "EN - Night Arrow (1985)", "LAT | Terror", "Ｅｌ Ｐａｔｒóｎ", "ǅ", "ﬁn", "Señor 4K UHD", "a\tb\nc",
        )
        for (name in names) assertEquals(keyBefore(name), SpanishTitles.key(name), name)
    }
}
