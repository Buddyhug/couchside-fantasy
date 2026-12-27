package com.buddyhug.couchside.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class TimedLoadsTest {
    private val start = Instant.parse("2026-12-24T18:00:00Z")
    private var replaced = 0

    /** Results kept for ten minutes, on the test's own clock. */
    private fun TestScope.loads(shelf: Shelf<String, List<String>>? = null, most: Int = Int.MAX_VALUE, gate: ReloadGate? = null) =
        TimedLoads(
            // As the app's main scope is: one failed load doesn't end the others.
            CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext.job)), Duration.ofMinutes(10), most, shelf, gate,
            comparing = EmptyCoroutineContext,
            now = { start.plusMillis(currentTime) },
        ) { replaced += 1 }

    /** A source whose list can change, that counts how often it's asked. */
    private class Source(var list: List<String>, private val takes: Long = 1_000) {
        var asked = 0
        var down = false

        val load: suspend () -> List<String> = {
            asked += 1
            val answer = list.toList()
            delay(takes)
            if (down) throw IOException("No answer")
            answer
        }
    }

    private class Files : Shelf<String, List<String>> {
        val kept = HashMap<String, Kept<List<String>>>()
        val done = ArrayList<String>()

        override suspend fun read(key: String): Kept<List<String>>? = kept[key]

        override suspend fun write(key: String, value: List<String>) {
            done += "write $key $value"
        }

        override suspend fun renew(key: String) {
            done += "renew $key"
        }
    }

    @Test
    fun `whoever asks while it loads waits for the same load, and it's here for the next`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        assertNull(loads.cached("k"))
        val first = async { loads.get("k", source.load) }
        val second = async { loads.get("k", source.load) }
        runCurrent()
        assertNull(loads.cached("k"))
        assertEquals(listOf("a"), first.await())
        assertSame(first.await(), second.await())
        assertSame(first.await(), loads.cached("k"))
        assertSame(first.await(), loads.get("k", source.load))
        assertEquals(1, source.asked)
        assertEquals(1_000, currentTime)
    }

    @Test
    fun `an old one is handed out at once, and what comes in its place is told of`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        loads.get("k", source.load)
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        assertFalse(loads.isFresh("k"))
        source.list = listOf("a", "b")

        val asked = currentTime
        assertEquals(listOf("a"), loads.get("k", source.load))
        assertEquals(asked, currentTime)
        assertEquals(listOf("a"), loads.cached("k"))
        assertEquals(0, replaced)
        // Asking again while it reloads doesn't start another.
        assertEquals(listOf("a"), loads.get("k", source.load))
        advanceTimeBy(1_001)
        assertEquals(listOf("a", "b"), loads.cached("k"))
        assertEquals(1, replaced)
        assertEquals(2, source.asked)
        assertTrue(loads.isFresh("k"))
        loads.get("k", source.load)
        runCurrent()
        assertEquals(2, source.asked)
    }

    @Test
    fun `the same thing again keeps the one that's here`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        val first = loads.get("k", source.load)
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        loads.get("k", source.load)
        advanceTimeBy(1_001)
        assertEquals(2, source.asked)
        assertSame(first, loads.cached("k"))
        assertEquals(0, replaced)
        assertTrue(loads.isFresh("k"))
    }

    @Test
    fun `a first load that fails isn't kept`() = runTest {
        val source = Source(listOf("a")).apply { down = true }
        val loads = loads()
        assertFailsWith<IOException> { loads.get("k", source.load) }
        assertNull(loads.cached("k"))
        source.down = false
        assertEquals(listOf("a"), loads.get("k", source.load))

        // One that failed with no one waiting for it isn't handed out either.
        source.down = true
        launch { loads.get("other", source.load) }.also { runCurrent() }.cancelAndJoin()
        advanceTimeBy(1_001)
        source.down = false
        assertEquals(listOf("a"), loads.get("other", source.load))
    }

    @Test
    fun `when a reload fails, what's here stays, and it's tried again in a minute`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        loads.get("k", source.load)
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        source.down = true
        assertEquals(listOf("a"), loads.get("k", source.load))
        advanceTimeBy(1_001)
        assertEquals(listOf("a"), loads.get("k", source.load))
        advanceTimeBy(30_000)
        assertEquals(listOf("a"), loads.get("k", source.load))
        runCurrent()
        assertEquals(2, source.asked)

        source.down = false
        source.list = listOf("b")
        advanceTimeBy(31_000)
        loads.get("k", source.load)
        advanceTimeBy(1_001)
        assertEquals(listOf("b"), loads.cached("k"))
        assertEquals(3, source.asked)
    }

    @Test
    fun `it opens on what the shelf has, and only asks the source when that's old`() = runTest {
        val source = Source(listOf("a", "b"))
        val files = Files()
        files.kept["new"] = Kept(listOf("a"), start.minusSeconds(60))
        files.kept["old"] = Kept(listOf("a"), start.minus(Duration.ofDays(1)))
        val loads = loads(files)
        assertEquals(listOf("a"), loads.get("new", source.load))
        assertEquals(listOf("a"), loads.get("old", source.load))
        assertEquals(0, currentTime)
        assertEquals(start.minus(Duration.ofDays(1)), loads.cameAt("old"))
        advanceTimeBy(1_001)
        assertEquals(1, source.asked)
        assertEquals(listOf("a"), loads.cached("new"))
        assertEquals(listOf("a", "b"), loads.cached("old"))
        assertEquals(start, loads.cameAt("old"))
        assertEquals(1, replaced)
        assertEquals(listOf("write old [a, b]"), files.done)

        // One it doesn't have comes from the source, and one that came again only counts as new.
        assertEquals(listOf("a", "b"), loads.get("none", source.load))
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        loads.get("none", source.load)
        advanceTimeBy(1_001)
        assertEquals(listOf("write old [a, b]", "write none [a, b]", "renew none"), files.done)
    }

    @Test
    fun `what was read ahead of time is there at once, and loaded again when it's old`() = runTest {
        val source = Source(listOf("b"))
        val loads = loads()
        loads.put("k", Kept(listOf("a"), start.minus(Duration.ofDays(1))))
        assertEquals(listOf("a"), loads.cached("k"))
        assertFalse(loads.isFresh("k"))
        assertEquals(listOf("a"), loads.get("k", source.load))
        assertEquals(0, currentTime)
        advanceTimeBy(1_001)
        assertEquals(listOf("b"), loads.cached("k"))
        assertEquals(1, replaced)

        // What's here is newer than anything read before it.
        loads.put("k", Kept(listOf("a"), start))
        assertEquals(listOf("b"), loads.cached("k"))
    }

    @Test
    fun `looking at what's kept doesn't load anything`() = runTest {
        val files = Files()
        files.kept["k"] = Kept(listOf("a"), start.minus(Duration.ofDays(1)))
        val loads = loads(files)
        assertEquals(listOf("a"), loads.kept("k"))
        assertNull(loads.kept("none"))
        assertNull(loads.cached("k"))

        loads.get("k", Source(listOf("b")).load)
        advanceTimeBy(1_001)
        assertEquals(listOf("b"), loads.kept("k"))
        assertNull(loads(shelf = null).kept("k"))
    }

    @Test
    fun `something from the future is old, since the clock was wrong when it came`() = runTest {
        val source = Source(listOf("b"))
        val files = Files()
        files.kept["k"] = Kept(listOf("a"), start.plus(Duration.ofDays(3)))
        val loads = loads(files)
        assertEquals(listOf("a"), loads.get("k", source.load))
        advanceTimeBy(1_001)
        assertEquals(listOf("b"), loads.cached("k"))
    }

    @Test
    fun `someone who can't use what's here can wait for what's coming`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        assertNull(loads.replacement("k"))
        loads.get("k", source.load)
        assertNull(loads.replacement("k"))
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        source.list = listOf("b")
        loads.get("k", source.load)
        assertEquals(listOf("b"), loads.replacement("k"))

        // Nothing when it's the same again.
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        loads.get("k", source.load)
        assertNull(loads.replacement("k"))
    }

    @Test
    fun `what's forgotten doesn't come back, or go on the shelf`() = runTest {
        val source = Source(listOf("a"))
        val files = Files()
        val loads = loads(files)
        val asking = async { loads.get("k", source.load) }
        runCurrent()
        loads.forget { it == "k" }
        assertEquals(listOf("a"), asking.await())
        assertNull(loads.cached("k"))

        loads.get("k", source.load)
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        source.list = listOf("b")
        loads.get("k", source.load)
        runCurrent()
        loads.forget { true }
        advanceTimeBy(5_000)
        assertNull(loads.cached("k"))
        assertEquals(0, replaced)
        assertEquals(listOf("write k [a]"), files.done)
    }

    @Test
    fun `past the most, the one asked for longest ago goes`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads(most = 2)
        loads.get("1", source.load)
        loads.get("2", source.load)
        loads.get("1", source.load)
        loads.get("3", source.load)
        assertEquals(setOf("1", "3"), loads.cachedByKey().keys)
        assertEquals(1, loads.allCached { it == "3" }.size)
    }

    @Test
    fun `reloads wait for the app to open, and take turns, but a first load doesn't`() = runTest {
        val gate = ReloadGate(backgroundScope, Duration.ofSeconds(4), atOnce = 1)
        val source = Source(listOf("b"))
        val files = Files()
        for (key in listOf("1", "2")) files.kept[key] = Kept(listOf("a"), start.minus(Duration.ofDays(1)))
        val loads = loads(files, gate = gate)
        loads.get("1", source.load)
        loads.get("2", source.load)
        assertEquals(listOf("b"), loads.get("3", source.load))
        assertEquals(1_000, currentTime)
        assertEquals(1, source.asked)
        advanceTimeBy(4_001)
        assertEquals(listOf("b"), loads.cached("1"))
        assertEquals(listOf("a"), loads.cached("2"))
        advanceTimeBy(1_000)
        assertEquals(listOf("b"), loads.cached("2"))
        assertEquals(start.plusSeconds(5), loads.cameAt("2"))
        assertEquals(3, source.asked)
    }

    @Test
    fun `reloads wait while something else has the TV, and first loads don't`() = runTest {
        val gate = ReloadGate(backgroundScope, Duration.ZERO, atOnce = 1)
        val source = Source(listOf("b"))
        val files = Files()
        files.kept["1"] = Kept(listOf("a"), start.minus(Duration.ofDays(1)))
        val loads = loads(files, gate = gate)
        gate.hold()
        gate.hold()
        assertEquals(listOf("a"), loads.get("1", source.load))
        assertEquals(listOf("b"), loads.get("2", source.load))
        advanceTimeBy(60_000)
        gate.release()
        advanceTimeBy(60_000)
        assertEquals(listOf("a"), loads.cached("1"))
        gate.release()
        advanceTimeBy(1_001)
        assertEquals(listOf("b"), loads.cached("1"))
        assertFalse(gate.held)
    }

    @Test
    fun `a source that hangs on a reload holds no one up`() = runTest {
        val source = Source(listOf("a"))
        val loads = loads()
        loads.get("k", source.load)
        advanceTimeBy(Duration.ofMinutes(11).toMillis())
        val never = CompletableDeferred<List<String>>()
        assertEquals(listOf("a"), loads.get("k") { never.await() })
        advanceTimeBy(Duration.ofHours(1).toMillis())
        assertEquals(listOf("a"), loads.get("k", source.load))
        assertEquals(1, source.asked)
    }

    @Test
    fun `what something else put on the shelf is taken up when it's newer`() = runTest {
        val shelf = Files()
        val source = Source(listOf("a"))
        val loads = loads(shelf)
        loads.get("k", source.load)
        loads.get("same", source.load)
        advanceTimeBy(Duration.ofHours(6).toMillis())
        shelf.kept["k"] = Kept(listOf("a", "b"), start.plusMillis(currentTime))
        shelf.kept["same"] = Kept(listOf("a"), start.plusMillis(currentTime))
        loads.takeNewer()
        assertEquals(listOf("a", "b"), loads.cached("k"))
        assertEquals(1, replaced)
        // Both count as new, so neither is asked for again.
        assertTrue(loads.isFresh("k"))
        assertTrue(loads.isFresh("same"))

        shelf.kept["k"] = Kept(listOf("old"), start)
        loads.takeNewer()
        assertEquals(listOf("a", "b"), loads.cached("k"))
    }

    @Test
    fun `tune leases release independently on output cancellation and timeout`() = runTest {
        val gate = ReloadGate(backgroundScope, Duration.ZERO, atOnce = 2)
        gate.hold()
        val first = gate.holdForTune()
        val second = gate.holdForTune()
        val reload = async { gate.pass { "done" } }
        runCurrent()
        assertFalse(reload.isCompleted)
        first.cancelAndJoin()
        gate.release()
        runCurrent()
        assertTrue(gate.held)
        advanceTimeBy(5_999)
        assertFalse(reload.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(second.isCompleted)
        assertEquals("done", reload.await())
        assertFalse(gate.held)
        gate.holdForTune().cancelAndJoin()
        assertFalse(gate.held)
    }

    @Test
    fun `only changed files are decoded and disk refresh waits for tune`() = runTest {
        var stamp = start
        var reads = 0
        val shelf = object : Shelf<String, List<String>> {
            override suspend fun read(key: String) = Kept(listOf("new"), stamp).also { reads++ }
            override suspend fun readNewer(key: String, after: Instant) = if (stamp > after) read(key) else null
            override suspend fun write(key: String, value: List<String>) = Unit
            override suspend fun renew(key: String) = Unit
        }
        val gate = ReloadGate(backgroundScope, Duration.ZERO, 1)
        val loads = loads(shelf, gate = gate)
        loads.put("x", Kept(listOf("old"), stamp))
        loads.takeNewer()
        assertEquals(0, reads)
        stamp = stamp.plusSeconds(1)
        val tune = gate.holdForTune()
        val refresh = async { loads.takeNewer() }
        runCurrent()
        assertEquals(0, reads)
        tune.cancelAndJoin()
        refresh.await()
        loads.takeNewer()
        assertEquals(1, reads)
        assertEquals(listOf("new"), loads.cached("x"))
    }

    @Test
    fun `trim removes old matching entries while keeping current and in-flight loads`() = runTest {
        val loads = loads()
        val pending = async { loads.get("pending", Source(listOf("loading")).load) }
        runCurrent()
        for (id in listOf("a","b","other")) loads.put(id, Kept(listOf(id), start))
        assertEquals(listOf("a"), loads.cached("a"))
        loads.trim(1) { it != "other" }
        assertNull(loads.cached("b"))
        assertEquals(listOf("other"), loads.cached("other"))
        assertEquals(listOf("a"), loads.cached("a"))
        assertEquals(pending.await(), loads.cached("pending"))
    }
}
