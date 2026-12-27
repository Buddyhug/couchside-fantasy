package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.SourceKind
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
enum class StreamGuardianMode(val label: String) {
    @SerialName("off") Off("Off"),
    @SerialName("prompt") Prompt("Ask first"),
    // Keep reading previously saved settings. A game match alone can only support a suggestion.
    @SerialName("auto") Auto("Ask first");

    fun toggled(): StreamGuardianMode = if (this == Off) Prompt else Off
}

/**
 * Stream Guardian: tracks mid-stream rebuffers and failures per channel and
 * suggests a healthy backup feed for the same
 * NFL game from the bridge's matched channel list.
 */
class StreamGuardian(
    private val rebufferThreshold: Int = DEFAULT_REBUFFER_THRESHOLD,
    private val windowSec: Long = DEFAULT_WINDOW_SEC,
    private val unhealthyPenaltySec: Long = DEFAULT_UNHEALTHY_PENALTY_SEC,
    private val alertCooldownSec: Long = DEFAULT_ALERT_COOLDOWN_SEC,
) {
    private val rebuffers = HashMap<String, ArrayDeque<Instant>>()
    private val unhealthyUntil = HashMap<String, Instant>()
    private val lastPromptedAt = HashMap<String, Instant>()

    /**
     * Records a mid-stream rebuffer on `(sourceId, channelId)` at [now].
     * Returns true when the channel crosses [rebufferThreshold] inside [windowSec]
     * and the alert cooldown has elapsed.
     */
    fun recordRebuffer(sourceId: String, channelId: String, now: Instant): Boolean {
        val key = keyOf(sourceId, channelId)
        val queue = rebuffers.getOrPut(key) { ArrayDeque() }
        val cutoff = now.minusSeconds(windowSec)
        while (queue.isNotEmpty() && queue.first().isBefore(cutoff)) {
            queue.removeFirst()
        }
        queue.addLast(now)
        if (queue.size < rebufferThreshold) return false

        unhealthyUntil[key] = now.plusSeconds(unhealthyPenaltySec)
        val last = lastPromptedAt[key]
        if (last != null && (now.epochSecond - last.epochSecond) in 0 until alertCooldownSec) {
            return false
        }
        lastPromptedAt[key] = now
        return true
    }

    /** Marks `(sourceId, channelId)` unhealthy after a playback failure. */
    fun recordFailure(sourceId: String, channelId: String, now: Instant) {
        val key = keyOf(sourceId, channelId)
        unhealthyUntil[key] = now.plusSeconds(unhealthyPenaltySec)
    }

    /** True unless `(sourceId, channelId)` buffered out or failed within [unhealthyPenaltySec]. */
    fun isHealthy(sourceId: String, channelId: String, now: Instant): Boolean {
        val exact = unhealthyUntil[keyOf(sourceId, channelId)]
        if (exact != null && now.isBefore(exact)) return false
        return true
    }

    /** Picks the highest-ranked healthy alternative channel for the same game, or null if none exist. */
    fun pickBackup(
        currentSourceId: String,
        currentSourceKind: SourceKind,
        currentChannelId: String,
        candidates: List<ChannelMatch>,
        now: Instant,
    ): ChannelMatch? = candidates.firstOrNull { match ->
        !match.sourceId.equals("app", ignoreCase = true) &&
            !(FantasyGuide.sourceMatches(match.sourceId, currentSourceKind, currentSourceId) && match.channelId == currentChannelId) &&
            isHealthy(match.sourceId, match.channelId, now) &&
            isHealthy(currentSourceId, match.channelId, now)
    }

    /** Keeps manual picks first, then places healthy channels ahead of recently-unhealthy feeds. */
    fun rankByHealth(candidates: List<ChannelMatch>, now: Instant): List<ChannelMatch> =
        candidates.sortedWith(
            compareByDescending<ChannelMatch> { it.isManual }
                .thenByDescending { isHealthy(it.sourceId, it.channelId, now) },
        )

    fun reset() {
        rebuffers.clear()
        unhealthyUntil.clear()
        lastPromptedAt.clear()
    }

    private fun keyOf(sourceId: String, channelId: String): String = "${sourceId.lowercase()}|$channelId"

    companion object {
        const val DEFAULT_REBUFFER_THRESHOLD = 3
        const val DEFAULT_WINDOW_SEC = 60L
        const val DEFAULT_UNHEALTHY_PENALTY_SEC = 600L
        const val DEFAULT_ALERT_COOLDOWN_SEC = 45L
    }
}
