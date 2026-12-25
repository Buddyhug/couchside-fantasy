package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import com.buddyhug.couchside.core.karaoke.KaraokeScore
import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What Couchside gives the karaoke app. */
class KaraokeHandoverTests {
    private val couchside = ViewerProfiles.starting("David").adding("Ana").settingKaraokeVocals("p2", 40)
        .addingKaraokeScore(KaraokeScore("Ana", "Neon Harbor", score = 7000))

    @Test
    fun `it arrives as it was sent, from a newer app too, and nonsense is nothing`() {
        val sent = KaraokeHandover("http://192.168.1.20:8787", null, "token", couchside.forKaraoke(), 120, 30, mapOf("abc" to 500))
        assertEquals(sent, KaraokeHandover.fromJson(sent.toJson()))
        assertEquals("token", KaraokeHandover.fromJson("""{"address":"a","deviceToken":"token","later":[1]}""")?.deviceToken)
        assertNull(KaraokeHandover.fromJson("no"))
    }

    @Test
    fun `it's paired with an address and a sign-in`() {
        assertTrue(KaraokeHandover("http://a", deviceToken = "t").paired)
        assertFalse(KaraokeHandover("http://a").paired)
        assertFalse(KaraokeHandover(deviceToken = "t").paired)
    }

    @Test
    fun `only karaoke's part of a profile goes over`() {
        val full = couchside.addingColombia("p2").settingSourceHidden("p2", "a", true, listOf("a", "b"))
        val sent = full.forKaraoke()
        assertEquals(couchside, sent)
        assertTrue(sent.find("p2")!!.pages.isEmpty() && sent.find("p2")!!.hiddenSources.isEmpty())
    }

    @Test
    fun `later the people follow Couchside and what they sang stays`() {
        val mine = couchside.switchedTo("p2").addingKaraokeScore(KaraokeScore("Ana", "Glass Tide", score = 8000))
        val now = mine.following(couchside.renaming("p2", "Anita").adding("Bo"))
        assertEquals(listOf("David", "Anita", "Bo"), now.profiles.map { it.name })
        assertEquals(2, now.find("p2")!!.karaokeScores.size)
        assertEquals("p2", now.activeId)
        assertEquals("main", mine.following(couchside.removing("p2")).activeId)
    }
}
