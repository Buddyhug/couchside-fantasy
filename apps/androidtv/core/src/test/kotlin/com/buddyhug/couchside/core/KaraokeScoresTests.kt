package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeScore
import com.buddyhug.couchside.core.profile.ViewerProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** The karaoke scoreboard, and duets' two parts. */
class KaraokeScoresTests {
    private fun sung(singer: String, score: Int, title: String = "Neon Harbor", at: Long = 0) = KaraokeScore(singer, title, "The Midnight Fleet", score, at)

    private val two = ViewerProfiles.starting("David").adding("Ana")

    @Test
    fun `a singer's score goes on their own profile's board, a guest's on the one watching`() {
        val after = two.addingKaraokeScore(sung("ana", 7000)).addingKaraokeScore(sung("Bo", 5000)).addingKaraokeScore(sung("David", 6000))
        assertEquals(listOf("ana"), after.find("p2")!!.karaokeScores.map { it.singer })
        assertEquals(listOf("David", "Bo"), after.active.karaokeScores.map { it.singer })
        assertEquals(listOf(7000, 6000, 5000), KaraokeScore.together(after.profiles.map { it.karaokeScores }).map { it.score })
        assertEquals(after, ViewerProfiles.fromJson(after.toJson()))
        assertEquals(0, after.clearingKaraokeScores("main").active.karaokeScores.size)
        assertEquals(1, after.clearingKaraokeScores("main").find("p2")!!.karaokeScores.size)
    }

    @Test
    fun `only a singer's best try at a song counts`() {
        val first = two.addingKaraokeScore(sung("David", 6000))
        assertSame(first, first.addingKaraokeScore(sung("David", 5000)))
        assertSame(first, first.addingKaraokeScore(sung("david", 6000)))
        assertEquals(listOf(8000), first.addingKaraokeScore(sung("David", 8000)).active.karaokeScores.map { it.score })
        assertEquals(2, first.addingKaraokeScore(sung("David", 100, "Paper Lanterns")).active.karaokeScores.size)
    }

    @Test
    fun `the board keeps the best and stops at its limit`() {
        val full = (1..60).fold(emptyList<KaraokeScore>()) { all, n -> KaraokeScore.adding(all, sung("David", n * 100, "Song $n")) }
        assertEquals(KaraokeScore.MAX, full.size)
        assertEquals(6000, full.first().score)
        assertEquals(1100, full.last().score)
    }

    @Test
    fun `each singer of a duet gets their part, or the same notes when there's only one`() {
        fun line(at: Int, word: String) = """{"startMs":$at,"endMs":${at + 500},"notes":[{"startMs":$at,"durMs":500,"pitch":60,"text":"$word"}]}"""
        val duet = KaraokeNotes.decode("""{"found":true,"duet":true,"lines":[${line(0, "one")}],"second":[${line(1000, "two")}]}""")!!
        assertEquals(listOf("one", "two"), (0..1).map { duet.part(it).lines.single().text })
        val solo = duet.copy(duet = false, second = emptyList())
        assertEquals(solo.lines, solo.part(1).lines)
    }
}
