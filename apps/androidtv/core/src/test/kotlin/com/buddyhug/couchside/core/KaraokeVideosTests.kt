package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeSongList
import com.buddyhug.couchside.core.karaoke.KaraokeVideoList
import com.buddyhug.couchside.core.karaoke.PartyScorer
import com.buddyhug.couchside.core.karaoke.YouTubePage
import com.buddyhug.couchside.core.karaoke.YouTubeStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** YouTube karaoke videos on the TV: the bridge's list, the player's page, and the party score. */
class KaraokeVideosTests {
    @Test
    fun `reads the videos the bridge found`() {
        val video = KaraokeVideoList.decode("""{"videos":[{"id":"abcdefghi_1","title":"Neon Harbor (Karaoke)","channel":"Sing House","durationMs":253000}]}""")!!.videos.single()
        assertEquals("Sing House · 4:13", video.line)
        assertTrue(KaraokeSongList.decode("""{"songs":[],"youtube":true}""")!!.youtube)
        assertFalse(KaraokeSongList.decode("""{"songs":[]}""")!!.youtube)
    }

    @Test
    fun `the player's page takes only a real video id`() {
        assertTrue(YouTubePage.html("abcdefghi_1").contains("videoId:'abcdefghi_1'"))
        assertThrows(IllegalArgumentException::class.java) { YouTubePage.html("x');alert(1)//") }
        assertFalse(YouTubePage.isVideoId(""))
    }

    @Test
    fun `reads what the player says`() {
        val playing = YouTubeStatus.decode("""{"state":1,"at":12.5,"length":253,"error":0}""")!!
        assertTrue(playing.playing)
        assertEquals(12_500, playing.positionMs)
        assertEquals(253_000, playing.durationMs)
        assertNull(playing.problem)
        assertTrue(YouTubeStatus.decode("""{"state":0,"at":253,"length":253,"error":0}""")!!.ended)
        assertTrue(YouTubeStatus.decode("""{"error":150}""")!!.problem!!.contains("owner"))
        // Before the page has loaded.
        assertNull(YouTubeStatus.decode("null"))
    }

    private fun sing(share: Double, pitch: (Int) -> Double): Int {
        val scorer = PartyScorer()
        for (i in 0 until 1_000) scorer.hear(i * 100L, if (i % 100 < share * 100) pitch(i) else null)
        return scorer.score(100_000)
    }

    @Test
    fun `the party score rewards singing out and holding notes`() {
        val held = sing(0.5) { 60.0 + (it / 8 % 5) * 2 }
        val sliding = sing(0.5) { 60.0 + (it * 0.37) % 9 }
        val shy = sing(0.1) { 60.0 }
        assertTrue(held > 9_000, "held notes: $held")
        assertTrue(sliding in 2_000 until held - 2_000, "sliding: $sliding")
        assertTrue(shy in 1 until sliding, "shy: $shy")
        assertEquals(0, sing(0.0) { 60.0 })
        assertEquals(0, PartyScorer().score(0))
    }

    @Test
    fun `a jump in the video earns nothing`() {
        val scorer = PartyScorer()
        scorer.hear(0, 60.0)
        scorer.hear(90_000, 60.0)
        assertEquals(0, scorer.score(100_000))
    }
}
