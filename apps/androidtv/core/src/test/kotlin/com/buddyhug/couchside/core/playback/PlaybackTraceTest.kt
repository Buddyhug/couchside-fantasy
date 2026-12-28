package com.buddyhug.couchside.core.playback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PlaybackTraceTest {
    private var time = 90_000L
    private val trace = PlaybackTrace { time }
    private val live = trace.player(MediaKind.LIVE)
    private fun count(event: TraceEvent) = trace.snapshot().counts.getValue(event)

    @Test
    fun `measure selection through render including gate delay and excluding callback queue time`() {
        val press = time
        time += 450
        live.profile = BufferKind.BALANCED
        live.select(StartKind.STEP, press)
        val token = live.open(StreamKind.HLS)
        live.prepare()
        time += 550
        live.ready(token, 3000)
        assertEquals(1L, trace.snapshot().pending)
        assertTrue(trace.snapshot().samples.isEmpty())
        time += 270
        live.output(token, false, 2900, time - 30)
        live.attached()
        live.output(token, false, 2800)
        val row = trace.snapshot().samples.single()
        assertEquals(0L, row.startMs)
        assertEquals(450L, row.prepareMs)
        assertEquals(1000L, row.readyMs)
        assertEquals(1240L, row.elapsedMs)
        assertEquals(1L, count(TraceEvent.PREPARE))
        assertEquals(1L, count(TraceEvent.ATTACHED))
        assertEquals(0L, trace.snapshot().pending)
    }

    @Test
    fun `new commands cancel old starts and ignore late callbacks and frames before selection`() {
        live.select(StartKind.STEP)
        val a = live.open(StreamKind.TS)
        time += 50
        live.select(StartKind.STEP)
        val b = live.open(StreamKind.TS)
        live.output(a, false, 0)
        live.output(b, false, 0, time - 1)
        live.ready(a, 0)
        live.drops(a, 8)
        live.error(a, 2001)
        assertEquals(1L, count(TraceEvent.CANCELLED))
        assertEquals(0L, count(TraceEvent.READY))
        assertEquals(0L, count(TraceEvent.FIRST_FRAME))
        assertEquals(0L, count(TraceEvent.ERROR))
        assertEquals(0L, trace.snapshot().droppedFrames)
        live.output(b, false, 0)
        assertEquals(1L, count(TraceEvent.FIRST_FRAME))
    }

    @Test
    fun `automatic fallback shares the selection but retry starts a linked one`() {
        live.select(StartKind.FULL)
        val a = live.open(StreamKind.HLS)
        live.prepare()
        live.error(a, 2004)
        time += 200
        val b = live.open(StreamKind.TS)
        live.prepare()
        live.output(a, false, 20)
        live.fail()
        live.output(b, false, 20)
        live.select(StartKind.RETRY)
        val c = live.open(StreamKind.TS)
        live.prepare()
        live.output(c, false, 10)
        val (failed, retried) = trace.snapshot().samples
        assertEquals(2, failed.attempts)
        assertEquals(TraceEvent.FAILED, failed.outcome)
        assertEquals(failed.selection, retried.retryOf)
        assertEquals(1L, count(TraceEvent.FALLBACK))
        assertEquals(3L, count(TraceEvent.OPEN))
        assertEquals(3L, count(TraceEvent.PREPARE))
        assertEquals(1L, count(TraceEvent.FIRST_FRAME))
    }

    @Test
    fun `startup buffering is not a stall and a stopped stall is not a recovery`() {
        live.select(StartKind.PREVIEW)
        val token = live.open(StreamKind.HLS)
        live.buffering(token)
        live.ready(token, 10)
        live.output(token, false, 10)
        live.buffering(token)
        time += 250
        live.buffering(token)
        time += 100
        live.ready(token, 20)
        live.buffering(token)
        time += 40
        live.stop()
        live.ready(token, 50)
        assertEquals(2L, count(TraceEvent.STALL))
        assertEquals(1L, count(TraceEvent.RECOVERED))
        assertEquals(390L, trace.snapshot().stallMs)
        val resumed = live.resume(StreamKind.HLS)
        live.prepare()
        live.reconnect()
        live.prepare()
        live.output(resumed, false, 10)
        assertEquals(1L, count(TraceEvent.OPEN))
        assertEquals(2L, count(TraceEvent.PREPARE))
        assertEquals(1L, count(TraceEvent.RECONNECT))
    }

    @Test
    fun `audio-only and interrupted opens never improve frame percentiles`() {
        val vod = trace.player(MediaKind.VOD)
        vod.select(StartKind.VOD)
        val token = vod.open(StreamKind.FILE)
        vod.output(token, true, 100)
        vod.output(token, false, 100)
        live.select(StartKind.FULL)
        live.open(StreamKind.HLS)
        live.release()
        live.release()
        trace.skipped(StartKind.STEP, time)
        assertEquals(1L, count(TraceEvent.AUDIO_ONLY))
        assertEquals(1L, count(TraceEvent.RELEASE))
        assertEquals(2L, count(TraceEvent.CANCELLED))
        assertTrue(trace.snapshot().frameStats().isEmpty())
        assertEquals(0L, trace.snapshot().pending)
    }

    @Test
    fun `long runs retain counters beyond both bounded windows`() {
        repeat(500) {
            live.select(StartKind.STEP)
            val token = live.open(StreamKind.TS)
            live.prepare()
            time += it + 1
            live.output(token, false, 100)
        }
        val first = trace.snapshot()
        assertEquals(120, first.events.size)
        assertEquals(1881L, first.evictedEvents)
        assertEquals(475L, first.frameStats().single().p95Ms)
        assertEquals(250L, first.frameStats().single().medianMs)
        repeat(600) { trace.skipped(StartKind.STEP, time) }
        val last = trace.snapshot()
        assertEquals(1024, last.samples.size)
        assertEquals(76L, last.evictedSamples)
        assertEquals(500L, count(TraceEvent.FIRST_FRAME))
        assertEquals(600L, count(TraceEvent.CANCELLED))
        assertEquals(500, first.samples.size)
        assertEquals(0L, last.pending)
    }

    @Test
    fun `player ids and tokens are unique and release invalidates a pending attempt`() {
        val other = trace.player(MediaKind.TILE)
        assertNotEquals(live.id, other.id)
        live.select(StartKind.PREVIEW)
        val a = live.open(StreamKind.HLS)
        other.select(StartKind.TILE)
        val b = other.open(StreamKind.TS)
        other.output(a, false, 0)
        live.release()
        live.output(a, false, 0)
        other.output(b, false, 0)
        other.drops(b, 9)
        other.underrun(b)
        assertEquals(9L, trace.snapshot().droppedFrames)
        assertEquals(1L, count(TraceEvent.UNDERRUN))
        assertEquals(MediaKind.TILE, trace.snapshot().frameStats().single().media)
    }

    @Test
    fun `schema accepts no user text and export has only relative times`() {
        live.select(StartKind.FULL)
        val token = live.open(StreamKind.TS)
        live.error(token, 4003)
        live.fail()
        val json = trace.snapshot().json()
        assertEquals("1", Json.parseToJsonElement(json).jsonObject["version"].toString())
        assertFalse(json.contains("90000"))
        assertFalse(json.contains("http"))
        assertFalse(PlaybackTrace.Player::class.java.declaredMethods.any {
            it.parameterTypes.any { type -> type == String::class.java || Throwable::class.java.isAssignableFrom(type) }
        })
    }

    @Test
    fun `late readiness and motion stay with their tune even when the event ring rolls over`() {
        repeat(250) {
            live.select(StartKind.STEP)
            val token = live.open(StreamKind.TS, 600)
            time += 150
            live.spinner(token, true)
            time += 220
            live.output(token, false, 300)
            val before = trace.snapshot()
            assertFalse(live.needsMotion(token))
            time += 350
            live.ready(token, 681)
            live.spinner(token, false)
            assertTrue(live.needsMotion(token))
            time += 90
            live.moving(token)
            assertFalse(live.needsMotion(token))
            assertNull(before.samples.last().readyMs)
            assertNull(before.samples.last().motionMs)
        }
        val report = trace.snapshot()
        assertEquals(250, report.samples.size)
        assertEquals(120, report.events.size)
        assertTrue(report.samples.all { it.elapsedMs == 370L && it.readyMs == 720L &&
            it.spinnerMs == 570L && it.motionMs == 810L && it.tsTargetMs == 600 })
    }

    @Test
    fun `stale callbacks cannot mark a later selection moving`() {
        live.select(StartKind.STEP)
        val stale = live.open(StreamKind.TS, 3000)
        live.output(stale, false, 10)
        live.select(StartKind.STEP)
        val now = live.open(StreamKind.HLS)
        live.ready(stale, 5000)
        live.ready(now, 1200)
        live.output(now, false, 1000)
        live.spinner(stale, true)
        time += 100
        live.moving(stale)
        assertNull(trace.snapshot().samples.last().motionMs)
        live.moving(now)
        val rows = trace.snapshot().samples
        assertNull(rows.first().readyMs)
        assertNull(rows.first().motionMs)
        assertEquals(0L, rows.last().spinnerMs)
        assertNull(rows.last().tsTargetMs)
    }
}
