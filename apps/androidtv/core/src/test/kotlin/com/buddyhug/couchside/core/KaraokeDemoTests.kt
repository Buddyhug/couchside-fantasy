package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.DemoGuide
import com.buddyhug.couchside.core.karaoke.DemoVoice
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.SingScorer
import com.buddyhug.couchside.core.karaoke.VocalMix
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The demo song as the karaoke app ships it. */
class KaraokeDemoTests {
    private fun read(name: String) = File("../../../karaoke/app/src/main/assets/demo/$name").readText()

    private val notes = KaraokeNotes.decode(read("notes.json"))!!
    private val voice = DemoVoice.decode(read("voice.json"))!!

    @Test
    fun `the demo's own singer sings it well, but not perfectly`() {
        val judge = SingScorer(notes)
        var ms = 0L
        while (ms < notes.lines.last().endMs + 1000) {
            judge.hear(ms, voice.at(ms))
            ms += voice.stepMs
        }
        assertTrue(judge.score in 8_500..9_900, "scored ${judge.score}")
    }

    @Test
    fun `its words are its notes' words`() {
        val lyrics = KaraokeLyrics.decode(read("lyrics.json"))!!
        assertTrue(lyrics.synced)
        assertEquals(notes.lines.map { it.text }, lyrics.lines.map { it.text })
        assertTrue(notes.lines.any { line -> line.notes.any { it.kind == "golden" } })
    }

    @Test
    fun `a duet gives each singer lines of their own, and both the chorus`() {
        val duet = KaraokeNotes.decode(read("duet.json"))!!
        val (one, two) = listOf(duet.part(0).lines, duet.part(1).lines)
        assertEquals(notes.lines.toSet(), (one + two).toSet())
        assertEquals(2, (one - two.toSet()).size)
        assertEquals(2, (two - one.toSet()).size)
    }

    @Test
    fun `there's a tip for every moment, and no voice outside the song`() {
        assertEquals(DemoGuide.tipAt(0), DemoGuide.tipAt(-5))
        assertTrue(DemoGuide.tipAt(0) != DemoGuide.tipAt(500_000))
        assertNull(voice.at(-40))
        assertNull(voice.at(0))
        assertNull(voice.at(10_000_000))
    }

    @Test
    fun `music on the left and singer on the right come out of both speakers`() {
        val input = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1000).putShort(400).putShort(30_000).putShort(30_000)
        input.flip()
        val output = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        VocalMix.mixPair(input, output, 50)
        output.flip()
        assertEquals(listOf<Short>(1200, 1200, Short.MAX_VALUE, Short.MAX_VALUE), List(4) { output.short })
    }
}
