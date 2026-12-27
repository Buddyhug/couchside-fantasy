package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.StreamGuardianMode
import com.buddyhug.couchside.core.playback.LiveRequests
import com.buddyhug.couchside.core.xtream.XtreamAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LiveRequestsTest {
    private val requests = LiveRequests()
    private val a = LiveRequests.Target("viewer", "original", "a")
    private val b = a.copy(channel = "b")
    private val full = XtreamAccount(true, "Active", null, false, 1, 1, emptyList(), null)
    private val free = full.copy(activeConnections = 0)
    private val opens = mutableListOf<LiveRequests.Target>()
    private val refusals = mutableListOf<String>()

    private suspend fun select(
        target: LiveRequests.Target = a,
        retry: Boolean = false,
        playing: Boolean = false,
        eligible: () -> Boolean = { true },
        account: (suspend () -> XtreamAccount?)? = null,
    ) = requests.select(target, retry, playing, eligible, account) { usage ->
        if (usage == null) opens.add(target) else refusals.add(usage)
    }

    @Test fun `preview expands by identity not time or row position`() {
        assertFalse(requests.canExpand(a, true))
        requests.preview(a)
        assertTrue(requests.canExpand(a, true))
        assertFalse(requests.canExpand(a.copy(source = "other"), true))
        assertFalse(requests.canExpand(a.copy(viewer = "other"), true))
        assertFalse(requests.canExpand(b, true))
        assertFalse(requests.canExpand(a, false))
        requests.preview(b)
        assertFalse(requests.canExpand(a, true))
        assertTrue(requests.canExpand(b, true))
        requests.clear()
        assertFalse(requests.canExpand(b, true))
    }

    @Test fun `promoting a preview reuses the stream and skips account and open`() = runTest {
        requests.preview(a)
        assertTrue(requests.canExpand(a, true))
        select(playing = true) { error("Should not contact a provider during promotion") }
        assertTrue(opens.isEmpty())
        assertTrue(requests.canExpand(a, true))
    }

    @Test fun `a pending check cannot be promoted as a playing preview`() = runTest {
        val gate = CompletableDeferred<XtreamAccount>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { select { gate.await() } }
        assertFalse(requests.canExpand(a, true))
        requests.preview(b)
        gate.complete(free)
        job.join()
        assertTrue(opens.isEmpty())
        assertTrue(requests.canExpand(b, true))
    }

    @Test fun `a previously saved automatic guardian is presented as ask first`() {
        assertEquals(StreamGuardianMode.Prompt.label, StreamGuardianMode.Auto.label)
        assertEquals(StreamGuardianMode.Off, StreamGuardianMode.Auto.toggled())
        assertEquals(StreamGuardianMode.Prompt, StreamGuardianMode.Off.toggled())
        assertEquals(StreamGuardianMode.Off, StreamGuardianMode.Prompt.toggled())
    }

    @Test fun `full account never changes target and one retry opens it after slot frees`() = runTest {
        select { full }
        assertTrue(opens.isEmpty())
        assertEquals(listOf("1 of 1 stream in use"), refusals)
        assertNull(requests.diagnose(a) { error("repeated capacity check") })
        select(retry = true) { full }
        assertEquals(2, refusals.size)
        select(retry = true) { free }
        select(playing = true) { error("healthy reselect") }
        assertEquals(listOf(a), opens)
    }

    @Test fun `ordinary hop skips account check and unknown never substitutes another feed`() = runTest {
        select()
        select(b) { null }
        select(a) { full.copy(maxConnections = null) }
        assertEquals(listOf(a, b, a), opens)
    }

    @Test fun `rapid OK shares one check and stale diagnosis cannot fail a recovered stream`() = runTest {
        select()
        val old = CompletableDeferred<XtreamAccount>()
        val diagnosis = launch(start = CoroutineStart.UNDISPATCHED) {
            assertNull(requests.diagnose(a) { old.await() })
        }
        assertNull(requests.diagnose(a) { error("duplicate") })
        val slot = CompletableDeferred<XtreamAccount>()
        val pending = launch(start = CoroutineStart.UNDISPATCHED) { select(retry = true) { slot.await() } }
        repeat(10) { assertFalse(select(retry = true) { error("second check") }) }
        slot.complete(free)
        pending.join()
        old.complete(full)
        diagnosis.join()
        assertEquals(listOf(a, a), opens)
    }

    @Test fun `leaving screen or stepping away and back invalidates late answers`() = runTest {
        for (action in listOf("cancel", "stop", "preview", "aba", "profile")) {
            opens.clear()
            var visible = true
            val answer = CompletableDeferred<XtreamAccount>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                select(eligible = { visible }) { answer.await() }
            }
            when (action) {
                "cancel" -> job.cancel()
                "stop" -> requests.clear()
                "preview" -> requests.preview(b)
                "aba" -> { select(b); select(a) }
                "profile" -> visible = false
            }
            answer.complete(free)
            job.join()
            assertEquals(if (action == "aba") listOf(b, a) else emptyList(), opens, action)
        }
    }

    @Test fun `retry requires same profile source and channel and cannot revive a stopped request`() = runTest {
        select { full }
        for (other in listOf(a.copy(viewer = "child"), a.copy(source = "other"), b)) {
            assertFalse(select(other, retry = true) { error("wrong identity") })
        }
        assertFalse(select(retry = true, eligible = { false }) { error("hidden") })
        requests.clear()
        assertFalse(select(retry = true))
        assertTrue(opens.isEmpty())
    }
}
