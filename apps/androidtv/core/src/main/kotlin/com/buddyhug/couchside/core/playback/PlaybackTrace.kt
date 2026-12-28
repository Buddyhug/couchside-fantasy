package com.buddyhug.couchside.core.playback

import java.util.ArrayDeque
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Adapted from SundayRoom's PlaybackTimeline and PlaybackHealth. There is deliberately
// no text input, even for errors. Media IDs, addresses, labels and track names stay out.
enum class MediaKind { LIVE, VOD, TILE }
enum class StartKind { PREVIEW, FULL, STEP, RETRY, RESUME, VOD, TILE }
enum class StreamKind { HLS, TS, FILE, UNKNOWN }
enum class BufferKind { SMALL, BALANCED, STEADY, LOW_LATENCY }
enum class TraceEvent {
    CREATED, ATTACHED, SELECT, OPEN, PREPARE, READY, FIRST_FRAME, AUDIO_ONLY,
    FALLBACK, ERROR, RECONNECT, STALL, RECOVERED, STALL_ENDED, DROPS, UNDERRUN,
    FAILED, CANCELLED, STOP, RELEASE,
}

@Serializable
data class PlaybackEvent(
    val type: TraceEvent,
    val atMs: Long,
    val player: Long,
    val selection: Long,
    val attempt: Long,
    val media: MediaKind,
    val stream: StreamKind,
    val profile: BufferKind,
    val value: Long? = null,
    val bufferedMs: Long? = null,
)

@Serializable
data class TuneSample(
    val selection: Long,
    val retryOf: Long?,
    val player: Long,
    val media: MediaKind,
    val action: StartKind,
    val stream: StreamKind,
    val profile: BufferKind,
    val startMs: Long,
    val prepareMs: Long?,
    val readyMs: Long?,
    val elapsedMs: Long,
    val outcome: TraceEvent,
    val attempts: Int,
    // Optional Suite 2.1 data. A missing measurement is never a zero-duration wait.
    val tsTargetMs: Int? = null,
    val motionMs: Long? = null,
    val spinnerMs: Long? = null,
)

@Serializable
data class FrameStats(
    val media: MediaKind,
    val action: StartKind,
    val stream: StreamKind,
    val profile: BufferKind,
    val frames: Int,
    val medianMs: Long,
    val p95Ms: Long,
)

@Serializable
data class PlaybackReport(
    val durationMs: Long,
    val counts: Map<TraceEvent, Long>,
    val pending: Long,
    val stallMs: Long,
    val droppedFrames: Long,
    val evictedEvents: Long,
    val evictedSamples: Long,
    val samples: List<TuneSample>,
    val events: List<PlaybackEvent>,
) {
    // Only picture-bearing selections belong in time-to-picture percentiles.
    fun frameStats(): List<FrameStats> =
        samples.filter { it.outcome == TraceEvent.FIRST_FRAME }
            .groupBy { listOf(it.media, it.action, it.stream, it.profile) }
            .values.map { group ->
                val s = group.first()
                val sorted = group.map { it.elapsedMs }.sorted()
                fun percentile(p: Int) = sorted[(p * sorted.size + 99) / 100 - 1]
                FrameStats(s.media, s.action, s.stream, s.profile, sorted.size, percentile(50), percentile(95))
            }

    @Serializable
    private data class Export(val version: Int, val report: PlaybackReport, val retainedFrameStats: List<FrameStats>)

    /** Sort and encode the immutable copy on a worker thread. */
    fun json(): String = Json { explicitNulls = false }.encodeToString(Export(1, this, frameStats()))
}

/**
 * One opt-in measurement run. Mutate and snapshot on the player thread. The clock
 * also dates selections at the UI, before navigation, hop settling or capacity checks.
 * A player never retains another player, a Context, a MediaItem or a provider object.
 */
class PlaybackTrace(private val clock: () -> Long) {
    private val origin = clock()
    private val counts = LongArray(TraceEvent.entries.size)
    private val events = ArrayDeque<PlaybackEvent>()
    private val samples = LinkedHashMap<Long, TuneSample>()
    private var evictedEvents = 0L
    private var evictedSamples = 0L
    private var pending = 0L
    private var stallMs = 0L
    private var dropped = 0L
    private var playerSeq = 0L
    private var selectionSeq = 0L
    private var attemptSeq = 0L

    fun snapshot() = PlaybackReport(
        clock() - origin, TraceEvent.entries.associateWith { counts[it.ordinal] },
        pending, stallMs, dropped, evictedEvents, evictedSamples, samples.values.toList(), events.toList(),
    )

    /** A superseded command that never made it through the hop or account gate. */
    fun skipped(action: StartKind, atMs: Long) {
        val skipped = Player(MediaKind.LIVE, 0)
        skipped.select(action, atMs)
        skipped.finish(TraceEvent.CANCELLED)
    }

    private fun add(event: PlaybackEvent) {
        counts[event.type.ordinal]++
        if (events.size == 120) {
            events.removeFirst()
            evictedEvents++
        }
        events.addLast(event)
    }

    fun player(media: MediaKind, created: Boolean = true): Player =
        Player(media, ++playerSeq).also { if (created) it.event(TraceEvent.CREATED) }

    inner class Player internal constructor(private val media: MediaKind, val id: Long) {
        private var selection = 0L
        private var retryOf: Long? = null
        private var action = StartKind.FULL
        private var start = 0L
        private var attempt = 0L
        private var attempts = 0
        private var stream = StreamKind.UNKNOWN
        var profile = BufferKind.SMALL
        private var waiting = false
        private var prepared: Long? = null
        private var ready: Long? = null
        private var output = false
        private var stalled: Long? = null
        private var released = false
        private var tsTargetMs: Int? = null
        private var spinnerStart: Long? = null
        private var spinnerTotal = 0L

        // Copy instead of mutating an earlier snapshot that the writer may be encoding.
        private inline fun amend(change: (TuneSample) -> TuneSample) {
            val row = samples[selection] ?: return
            if (row.attempts == attempts && row.outcome == TraceEvent.FIRST_FRAME) {
                samples[selection] = change(row)
            }
        }

        fun spinner(token: Long, shown: Boolean) {
            if (!current(token) || samples[selection]?.motionMs != null && spinnerStart == null) return
            if (shown) {
                if (spinnerStart == null) spinnerStart = clock()
            } else {
                val from = spinnerStart ?: return
                spinnerStart = null
                spinnerTotal += clock() - from
                amend { it.copy(spinnerMs = spinnerTotal) }
            }
        }

        fun needsMotion(token: Long): Boolean = current(token) && output && ready != null &&
            samples[selection]?.let { it.outcome == TraceEvent.FIRST_FRAME && it.motionMs == null && it.attempts == attempts } == true

        fun moving(token: Long) {
            if (!needsMotion(token)) return
            amend { it.copy(motionMs = clock() - start, spinnerMs = spinnerTotal.takeIf { spinnerStart == null }) }
        }

        internal fun event(type: TraceEvent, value: Long? = null, buffered: Long? = null) {
            add(PlaybackEvent(type, clock() - origin, id, selection, attempt, media, stream, profile, value, buffered))
        }

        fun select(kind: StartKind, atMs: Long = clock()) {
            if (released) return
            finish(TraceEvent.CANCELLED)
            endStall(false)
            retryOf = selection.takeIf { kind == StartKind.RETRY && it != 0L }
            selection = ++selectionSeq
            action = kind
            start = atMs.coerceIn(origin, clock())
            tsTargetMs = null
            spinnerStart = null
            spinnerTotal = 0
            prepared = null
            ready = null
            stream = StreamKind.UNKNOWN
            attempts = 0
            attempt = 0
            output = false
            pending++
            waiting = true
            event(TraceEvent.SELECT, start - origin)
        }

        /** One selection can try more than one actual MediaItem. */
        fun open(container: StreamKind, startBufferMs: Int? = null): Long {
            if (released || selection == 0L) return 0
            attempt = ++attemptSeq
            stream = container
            ready = null
            tsTargetMs = startBufferMs.takeIf { container == StreamKind.TS }
            if (++attempts > 1) event(TraceEvent.FALLBACK)
            event(TraceEvent.OPEN)
            return attempt
        }

        /** Repreparing the stopped item leaves the source replacement count unchanged. */
        fun resume(container: StreamKind): Long {
            select(StartKind.RESUME)
            stream = container
            attempt = ++attemptSeq
            attempts = 1
            return attempt
        }

        fun prepare() {
            if (prepared == null) prepared = clock() - start
            event(TraceEvent.PREPARE)
        }

        private fun current(token: Long) = !released && token != 0L && token == attempt

        fun ready(token: Long, buffered: Long) {
            if (!current(token)) return
            if (ready == null) {
                ready = clock() - start
                // First frame often precedes READY, especially for progressive TS.
                amend { it.copy(readyMs = ready) }
                event(TraceEvent.READY, ready, buffered)
            }
            endStall(true)
        }

        fun output(token: Long, audioOnly: Boolean, buffered: Long, atMs: Long = clock()) {
            if (!current(token) || !waiting || atMs < start) return
            output = true
            finish(if (audioOnly) TraceEvent.AUDIO_ONLY else TraceEvent.FIRST_FRAME, buffered, atMs)
        }

        internal fun finish(outcome: TraceEvent, buffered: Long? = null, atMs: Long = clock()) {
            if (!waiting) return
            val elapsed = atMs - start
            waiting = false
            pending--
            if (samples.size == 1024) {
                samples.remove(samples.keys.first())
                evictedSamples++
            }
            samples[selection] = TuneSample(selection, retryOf, id, media, action, stream, profile,
                start - origin, prepared, ready, elapsed, outcome, attempts, tsTargetMs)
            event(outcome, elapsed, buffered)
        }

        fun buffering(token: Long) {
            if (current(token) && output && stalled == null) {
                stalled = clock()
                event(TraceEvent.STALL)
            }
        }

        fun endStall(recovered: Boolean) {
            val elapsed = clock() - (stalled ?: return)
            stalled = null
            stallMs += elapsed
            event(if (recovered) TraceEvent.RECOVERED else TraceEvent.STALL_ENDED, elapsed)
        }

        fun error(token: Long, code: Int) {
            if (current(token)) event(TraceEvent.ERROR, code.toLong())
        }

        fun fail() {
            endStall(false)
            finish(TraceEvent.FAILED)
            attempt = 0
            output = false
        }

        fun drops(token: Long, frames: Int) {
            if (!current(token)) return
            dropped += frames
            event(TraceEvent.DROPS, frames.toLong())
        }

        fun underrun(token: Long) { if (current(token)) event(TraceEvent.UNDERRUN) }
        fun attached() = event(TraceEvent.ATTACHED)
        fun reconnect() = event(TraceEvent.RECONNECT)

        fun stop() {
            finish(TraceEvent.CANCELLED)
            endStall(false)
            attempt = 0
            output = false
            event(TraceEvent.STOP)
        }

        fun release() {
            if (released) return
            released = true
            finish(TraceEvent.CANCELLED)
            endStall(false)
            event(TraceEvent.RELEASE)
        }
    }
}
