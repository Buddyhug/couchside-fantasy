@file:OptIn(ExperimentalCoroutinesApi::class)

package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.guide.ChannelGuide
import com.buddyhug.couchside.core.guide.GuideCache
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.guide.NowNext
import com.buddyhug.couchside.core.guide.SharedValue
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class NowNextTest {
    /** Out of order on purpose. */
    private val programs = listOf(Sunday.game, Sunday.highlights, Sunday.pregame)

    @Test
    fun `now is the program on at the moment, and next is the one after it`() {
        val nowNext = NowNext.of(programs, Sunday.at(17, 30))
        assertEquals(Sunday.pregame, nowNext.now)
        assertEquals(Sunday.game, nowNext.next)
    }

    @Test
    fun `a program that starts at the moment is now, not next`() {
        val nowNext = NowNext.of(programs, Sunday.at(18))
        assertEquals(Sunday.game, nowNext.now)
        assertEquals(Sunday.highlights, nowNext.next)
    }

    @Test
    fun `before the guide starts there's only next, in its last program only now, and after it nothing`() {
        val before = NowNext.of(programs, Sunday.at(16))
        assertNull(before.now)
        assertEquals(Sunday.pregame, before.next)

        val last = NowNext.of(programs, Sunday.at(21, 30))
        assertEquals(Sunday.highlights, last.now)
        assertNull(last.next)

        assertTrue(NowNext.of(programs, Sunday.at(22)).isEmpty)
        assertTrue(NowNext.of(emptyList(), Sunday.at(17)).isEmpty)
    }

    @Test
    fun `in a gap between programs nothing is on, and next is the one coming up`() {
        val nowNext = NowNext.of(listOf(Sunday.pregame, Sunday.highlights), Sunday.at(19))
        assertNull(nowNext.now)
        assertEquals(Sunday.highlights, nowNext.next)
    }

    @Test
    fun `progress runs from 0 at the start to 1 at the end, and stays in between`() {
        val show = Sunday.pregame
        assertEquals(0.0, show.progress(Sunday.at(17)))
        assertEquals(0.25, show.progress(Sunday.at(17, 15)))
        assertEquals(1.0, show.progress(Sunday.at(18)))
        assertEquals(0.0, show.progress(Sunday.at(16)))
        assertEquals(1.0, show.progress(Sunday.at(19)))
    }

    @Test
    fun `a guide is due again after 30 minutes, when its last program starts, or 5 minutes at the soonest`() {
        fun refreshAt(programs: List<GuideProgram>, fetchedAt: Instant) =
            ChannelGuide.fetched(programs, fetchedAt, minAge = 5.minutes, maxAge = 30.minutes).refreshAt
        // Hours of guide left: 30 minutes.
        assertEquals(Sunday.at(18), refreshAt(programs, Sunday.at(17, 30)))
        // The last program starts in 15 minutes: then, to learn what follows it.
        assertEquals(Sunday.at(21, 15), refreshAt(programs, Sunday.at(21)))
        // The last program has already started: 5 minutes.
        assertEquals(Sunday.at(21, 25), refreshAt(programs, Sunday.at(21, 20)))
        // No guide at all: 30 minutes.
        assertEquals(Sunday.at(17, 30), refreshAt(emptyList(), Sunday.at(17)))
    }
}

class GuideCacheTest {
    @Test
    fun `a guide is remembered while it's fresh, and fetched again once it's due`() = runTest {
        val clock = TestClock(Sunday.at(17, 30))
        val cache = GuideCache<Int>(now = { clock.now })
        val fetches = AtomicInteger()
        val programs = listOf(Sunday.pregame, Sunday.game)
        val fetch: suspend () -> List<GuideProgram> = {
            fetches.incrementAndGet()
            programs
        }

        val first = cache.guide(1, fetch)
        assertEquals(programs, first.programs)
        assertEquals(Sunday.at(18), first.refreshAt)

        clock.now = Sunday.at(17, 59)
        cache.guide(1, fetch)
        assertEquals(1, fetches.get())

        clock.now = Sunday.at(18)
        cache.guide(1, fetch)
        assertEquals(2, fetches.get())
    }

    @Test
    fun `each channel has its own guide`() = runTest {
        val cache = GuideCache<Int>(now = { Sunday.at(17, 30) })
        cache.guide(1) { listOf(Sunday.pregame) }
        assertEquals(listOf(Sunday.highlights), cache.guide(2) { listOf(Sunday.highlights) }.programs)
    }

    @Test
    fun `a failed refresh keeps the programs it had and tries again after 5 minutes`() = runTest {
        val clock = TestClock(Sunday.at(17, 30))
        val cache = GuideCache<Int>(now = { clock.now })
        val programs = listOf(Sunday.pregame, Sunday.game)
        cache.guide(1) { programs }

        clock.now = Sunday.at(18)
        val kept = cache.guide(1) { throw XtreamException.HttpStatus(502) }
        assertEquals(programs, kept.programs)
        assertEquals(Sunday.at(18, 5), kept.refreshAt)
    }

    @Test
    fun `a first fetch that fails gives an empty guide, tried again after 5 minutes`() = runTest {
        val cache = GuideCache<Int>(now = { Sunday.at(17) })
        val guide = cache.guide(1) { throw XtreamException.UnexpectedResponse }
        assertTrue(guide.programs.isEmpty())
        assertEquals(Sunday.at(17, 5), guide.refreshAt)
    }

    @Test
    fun `no more fetches run at once than allowed, and the rest wait their turn`() = runTest {
        val cache = GuideCache<Int>(maxConcurrentRequests = 2)
        val gate = Gate()
        val probe = Probe()
        val programs = listOf(Sunday.pregame)
        val fetch: suspend () -> List<GuideProgram> = {
            probe.enter()
            gate.wait()
            probe.leave()
            programs
        }

        val guides = (1..6).map { key -> async { cache.guide(key, fetch) } }
        // Two fetches start and hold their slots; the other four wait.
        runCurrent()
        assertEquals(2, gate.arrivals.get())

        gate.open()
        for (guide in guides.awaitAll()) assertEquals(programs, guide.programs)
        assertEquals(2, probe.peak)
        assertEquals(6, gate.arrivals.get())
    }

    @Test
    fun `a caller cancelled while it waits for a slot gives up without fetching`() = runTest {
        val cache = GuideCache<Int>(maxConcurrentRequests = 1)
        val gate = Gate()
        val programs = listOf(Sunday.pregame)
        val first = async {
            cache.guide(1) {
                gate.wait()
                programs
            }
        }
        runCurrent()
        assertEquals(1, gate.arrivals.get())

        val fetches = AtomicInteger()
        val second = async {
            cache.guide(2) {
                fetches.incrementAndGet()
                programs
            }
        }
        runCurrent()
        second.cancel()
        assertFailsWith<CancellationException> { second.await() }

        gate.open()
        assertEquals(programs, first.await().programs)
        assertEquals(0, fetches.get())
    }

    @Test
    fun `a fetch cancelled part-way leaves nothing behind`() = runTest {
        val cache = GuideCache<Int>()
        val started = AtomicInteger()
        val task = async {
            cache.guide(1) {
                started.incrementAndGet()
                delay(60.seconds)
                listOf(Sunday.highlights)
            }
        }
        runCurrent()
        assertEquals(1, started.get())
        task.cancel()
        assertFailsWith<CancellationException> { task.await() }

        // Nothing was remembered, so the next caller fetches.
        assertEquals(listOf(Sunday.pregame), cache.guide(1) { listOf(Sunday.pregame) }.programs)
    }
}

/** Hands out results in order: a number to return, or null to fail. */
private class Loads(vararg results: Int?) {
    private val results = results.toMutableList()
    val count = AtomicInteger()

    fun next(): Int {
        count.incrementAndGet()
        return (if (results.isEmpty()) null else results.removeAt(0)) ?: throw IllegalStateException("Load failed")
    }
}

class SharedValueTest {
    @Test
    fun `loads once, keeps the value for maxAge, then loads again`() = runTest {
        val clock = TestClock(Sunday.at(18))
        val loads = Loads(1, 2)
        val shared = SharedValue(maxAge = 10.minutes, scope = backgroundScope, now = { clock.now }) { loads.next() }

        assertEquals(1, shared.value())
        clock.now = Sunday.at(18, 9)
        assertEquals(1, shared.value())
        assertEquals(1, loads.count.get())

        clock.now = Sunday.at(18, 10)
        assertEquals(2, shared.value())
        assertEquals(2, loads.count.get())
    }

    @Test
    fun `callers who ask while it loads wait for that load instead of starting their own`() = runTest {
        val gate = Gate()
        val loads = AtomicInteger()
        val shared = SharedValue(maxAge = 10.minutes, scope = backgroundScope) {
            loads.incrementAndGet()
            gate.wait()
            7
        }

        val callers = (0 until 5).map { async { shared.value() } }
        runCurrent()
        assertEquals(1, gate.arrivals.get())
        gate.open()
        assertEquals(List(5) { 7 }, callers.awaitAll())
        assertEquals(1, loads.get())
    }

    @Test
    fun `a caller that gives up doesn't stop the load for the others`() = runTest {
        val gate = Gate()
        val shared = SharedValue(maxAge = 10.minutes, scope = backgroundScope) {
            gate.wait()
            7
        }
        val quitter = async { shared.value() }
        val stayer = async { shared.value() }
        runCurrent()
        quitter.cancel()
        gate.open()
        assertEquals(7, stayer.await())
    }

    @Test
    fun `a failed load keeps the last value, and is tried again only after retryAfter`() = runTest {
        val clock = TestClock(Sunday.at(18))
        val loads = Loads(null, 1, null, 2)
        val shared = SharedValue(maxAge = 10.minutes, retryAfter = 60.seconds, scope = backgroundScope, now = { clock.now }) {
            loads.next()
        }

        // Never loaded: nothing to give, and no new try for a minute.
        assertNull(shared.value())
        clock.now = Sunday.at(18).plusSeconds(59)
        assertNull(shared.value())
        assertEquals(1, loads.count.get())

        clock.now = Sunday.at(18, 1)
        assertEquals(1, shared.value())

        // Old now, and the next load fails: the old value stays.
        clock.now = Sunday.at(18, 11)
        assertEquals(1, shared.value())
        assertEquals(3, loads.count.get())

        clock.now = Sunday.at(18, 12)
        assertEquals(2, shared.value())
    }
}
