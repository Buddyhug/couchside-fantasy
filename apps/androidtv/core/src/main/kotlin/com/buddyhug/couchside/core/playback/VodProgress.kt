package com.buddyhug.couchside.core.playback

/**
 * Progress belongs to a single movie, episode or replay. A player may briefly report
 * zero or an unset timestamp during an error, source replacement or stop. Only an
 * explicit seek or a new item is allowed to discard a good checkpoint.
 */
class VodProgress(startMs: Long = 0L) {
    var positionMs = startMs.coerceAtLeast(0L)
        private set
    var playWhenReady = true
    var seekable: Boolean? = null
        private set

    // A first-open failure must not remove an existing Continue watching entry.
    val canPersist: Boolean get() = seekable == true
    val resumeMs: Long get() = if (seekable == false) 0L else positionMs

    fun ready(canSeek: Boolean) {
        if (!canSeek) positionMs = 0L
        seekable = canSeek
    }

    fun sample(currentMs: Long) {
        if (currentMs > 0L) positionMs = currentMs
    }

    fun seek(toMs: Long): Boolean {
        if (seekable == false) return false
        positionMs = toMs.coerceAtLeast(0L)
        return true
    }
}

/** One advance per opened queue entry, including when two entries share a URL. */
class EpisodeCursor {
    private var opened = -1

    fun opened(index: Int) {
        opened = index
    }

    fun owns(index: Int): Boolean = opened == index
}
