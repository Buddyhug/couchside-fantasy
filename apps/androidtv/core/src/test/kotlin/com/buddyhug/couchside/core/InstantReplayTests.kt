package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.InstantReplay
import com.buddyhug.couchside.core.fantasy.InstantReplay.Plan
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InstantReplayTests {
    private val play = Instant.parse("2026-12-20T18:07:35Z")

    @Test
    fun startsTwentySecondsBeforeThePlayOnAWholeMinute() {
        val plan = InstantReplay.plan(play, play.plusSeconds(300), archiveDays = 3)
        val clip = plan as? Plan.Clip ?: error("no clip: $plan")
        assertEquals(Instant.parse("2026-12-20T18:07:00Z"), clip.show.program.start)
        assertEquals(15_000L, clip.offsetMs)
        assertEquals(45_000L, clip.clipMs)
        // Asks for the minutes the clip spans.
        assertEquals(Instant.parse("2026-12-20T18:09:00Z"), clip.show.program.end)
    }

    @Test
    fun aPlayJustAfterAMinuteStartsInThePreviousOne() {
        val plan = InstantReplay.plan(Instant.parse("2026-12-20T18:07:05Z"), play.plusSeconds(300), 3)
        val clip = plan as? Plan.Clip ?: error("no clip: $plan")
        assertEquals(Instant.parse("2026-12-20T18:06:00Z"), clip.show.program.start)
        assertEquals(45_000L, clip.offsetMs)
    }

    @Test
    fun aVeryRecentPlayWaitsForTheArchive() {
        val plan = InstantReplay.plan(play, play.plusSeconds(30), 3)
        val late = plan as? Plan.TooRecent ?: error("not late: $plan")
        assertEquals(115L, late.seconds)
    }

    @Test
    fun noArchiveOrTooOldMeansNoReplay() {
        assertEquals(Plan.NoArchive, InstantReplay.plan(play, play.plusSeconds(300), 0))
        assertEquals(Plan.NoArchive, InstantReplay.plan(play, play.plusSeconds(4 * 86_400L), 3))
    }

    @Test
    fun countdownShowsInTheLastTenSeconds() {
        assertNull(InstantReplay.backToLiveIn(20_000, 15_000, 45_000))
        assertEquals(10, InstantReplay.backToLiveIn(50_000, 15_000, 45_000))
        assertEquals(1, InstantReplay.backToLiveIn(59_100, 15_000, 45_000))
        assertTrue(InstantReplay.isOver(60_000, 15_000, 45_000))
    }
}
