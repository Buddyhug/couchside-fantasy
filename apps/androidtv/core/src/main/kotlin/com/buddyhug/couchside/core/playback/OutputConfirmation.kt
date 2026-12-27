package com.buddyhug.couchside.core.playback

/**
 * One owner per player, independent of diagnostic recording. A selection can replace its
 * media item (HLS detection or alternate format) without changing the selected source.
 * Keep only opaque IDs. Never hold an address or inspect the screen's current selection.
 */
class OutputConfirmation {
    private var sequence = 0L
    private var source: String? = null
    private var item: String? = null
    private var fallback = false
    private var activeSince: Long? = null
    var confirmed = false
        private set

    fun select(sourceId: String?) {
        source = sourceId
        item = null
        activeSince = null
        confirmed = false
    }

    fun open(inFallback: Boolean): String {
        fallback = inFallback
        activeSince = null
        return "feed-${++sequence}".also { item = it }
    }

    fun start(now: Long) {
        if (activeSince == null && item != null) activeSince = now
    }

    fun stop() {
        activeSince = null
    }

    /** A rendered picture, or advancing audio if there is no selected video track. */
    fun acknowledge(
        eventItem: String,
        at: Long,
        audioOnly: Boolean,
        hasAudio: Boolean,
        hasVideo: Boolean,
        played: (String, Boolean) -> Unit,
    ): Boolean {
        val since = activeSince ?: return false
        if (confirmed || eventItem != item || at < since || (audioOnly && (!hasAudio || hasVideo))) return false
        confirmed = true
        source?.let { played(it, fallback) }
        return true
    }
}
