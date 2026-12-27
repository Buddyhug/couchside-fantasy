package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.playback.EpisodeCursor
import com.buddyhug.couchside.core.playback.VodProgress
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VodProgressTest {
    @Test fun `twenty-minute interrupted film retains play intent across stop and repeated errors`() {
        for (playing in listOf(true, false)) {
            val movie = VodProgress()
            movie.ready(true)
            movie.sample(1_200_000)
            movie.playWhenReady = playing
            repeat(3) {
                movie.sample(0)
                movie.sample(-1)
                assertEquals(1_200_000L, movie.resumeMs)
                assertEquals(playing, movie.playWhenReady)
                assertTrue(movie.canPersist)
            }
        }
    }

    @Test fun `first prepare failure preserves requested bookmark without writing progress`() {
        val movie = VodProgress(188_000)
        movie.sample(0)
        assertFalse(movie.canPersist)
        assertEquals(188_000L, movie.resumeMs)
        movie.ready(true)
        movie.sample(215_000)
        assertEquals(215_000L, movie.resumeMs)
    }

    @Test fun `intentional seek to zero clears the old checkpoint even while paused`() {
        val movie = VodProgress(1_200_000)
        movie.ready(true)
        movie.playWhenReady = false
        assertTrue(movie.seek(0))
        movie.sample(0)
        assertEquals(0L, movie.resumeMs)
        assertFalse(movie.playWhenReady)
    }

    @Test fun `unseekable source tracks time but never promises a resume`() {
        val movie = VodProgress(90_000)
        movie.ready(false)
        movie.sample(33_000)
        assertFalse(movie.seek(5_000))
        assertFalse(movie.canPersist)
        assertEquals(33_000L, movie.positionMs)
        assertEquals(0L, movie.resumeMs)
    }

    @Test fun `end callback twice cannot skip a queued episode or save under its key`() {
        val cursor = EpisodeCursor()
        var selected = 0
        assertFalse(cursor.owns(selected))
        cursor.opened(selected)
        repeat(2) { if (cursor.owns(selected)) selected++ }
        assertEquals(1, selected)
        assertFalse(cursor.owns(selected))
        cursor.opened(selected)
        assertTrue(cursor.owns(selected))
        val next = VodProgress()
        assertEquals(0L, next.resumeMs)
        assertTrue(next.playWhenReady)
    }
}
