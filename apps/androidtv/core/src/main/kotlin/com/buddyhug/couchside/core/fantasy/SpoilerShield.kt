package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.SourceKind
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.math.abs

/**
 * Stream-delay alignment / spoiler shield (HANDOFF §4.5): holds incoming plays and
 * play-linked chat messages until `wallTime + streamDelaySec` so a slower IPTV stream
 * isn't spoiled by a faster antenna or feed. Own messages are never held.
 */
object SpoilerShield {
    const val DEFAULT_IPTV_DELAY_SEC = 35
    const val DEFAULT_M3U_DELAY_SEC = 5

    /** Default stream delay by source kind when neither calibration nor HLS PROGRAM-DATE-TIME is available. */
    fun defaultDelaySec(kind: SourceKind): Int = when (kind) {
        SourceKind.XTREAM -> DEFAULT_IPTV_DELAY_SEC
        SourceKind.M3U -> DEFAULT_M3U_DELAY_SEC
        SourceKind.APP -> 0
    }

    /** Effective stream delay in seconds: manual override > measured HLS delay > per-source default. */
    fun effectiveDelaySec(
        enabled: Boolean,
        overrideSec: Int,
        measuredSec: Int?,
        kind: SourceKind,
    ): Int {
        if (!enabled) return 0
        if (overrideSec > 0) return overrideSec
        if (measuredSec != null && measuredSec >= 0) return measuredSec
        return defaultDelaySec(kind)
    }

    /** Whether an event stamped at [wallTime] is ready to show at [now] given [delaySec]. */
    fun isReleased(wallTime: String, delaySec: Int, now: Instant, isOwn: Boolean = false): Boolean {
        if (isOwn || delaySec <= 0) return true
        val stamped = try {
            Instant.parse(wallTime)
        } catch (_: DateTimeParseException) {
            return true
        }
        return !stamped.plusSeconds(delaySec.toLong()).isAfter(now)
    }

    /** Filters chat messages, holding ones linked to a play (`refPlayId != null`) unless sent by [myTeamId]. */
    fun visibleMessages(
        messages: List<ChatMessage>,
        myTeamId: String?,
        delaySec: Int,
        now: Instant,
    ): List<ChatMessage> = messages.filter { msg ->
        if (msg.refPlayId == null) true
        else isReleased(msg.wallTime, delaySec, now, isOwn = myTeamId != null && msg.userId == myTeamId)
    }

    /** Filters bridge plays until the stream catches up. */
    fun visiblePlays(plays: List<Play>, delaySec: Int, now: Instant): List<Play> =
        plays.filter { isReleased(it.wallTime, delaySec, now) }

    /** Human-readable delay comparison for presence ("12 s ahead of you" / "8 s behind you"). */
    fun presenceDelta(myDelaySec: Int, otherDelaySec: Int?): String? {
        if (otherDelaySec == null) return null
        val diff = myDelaySec - otherDelaySec
        if (abs(diff) < 3) return null
        return if (diff > 0) "$diff s ahead of you" else "${-diff} s behind you"
    }
}
