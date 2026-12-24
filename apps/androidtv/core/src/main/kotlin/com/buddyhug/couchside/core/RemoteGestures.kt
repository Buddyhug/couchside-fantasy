package com.buddyhug.couchside.core

/**
 * The remote's three gestures, the same everywhere: a press is the quick action, a double press
 * is its other direction, and a hold opens a menu or moves something. Pure logic, so it's tested
 * here; the screens only feed it key times.
 */
object RemoteGestures {
    /** Two presses of one key this close together (ms) are a double press. */
    const val DOUBLE_WINDOW_MS = 280L

    /** How many channels a held Up or Down jumps. */
    const val HOLD_CHANNEL_JUMP = 10

    /** A held key repeats about every 50 ms; a channel jump every this many repeats (about 300 ms). */
    const val HOLD_REPEATS_PER_JUMP = 6

    /**
     * What a held Up or Down does on this key repeat: 0 for the first press (the screen already
     * stepped one) and for repeats in between, else a jump of [HOLD_CHANNEL_JUMP] either way.
     */
    fun holdJump(repeatCount: Int, up: Boolean): Int {
        if (repeatCount <= 0 || repeatCount % HOLD_REPEATS_PER_JUMP != 1) return 0
        return if (up) HOLD_CHANNEL_JUMP else -HOLD_CHANNEL_JUMP
    }
}

/**
 * Tells a double press from two single ones. [press] takes the key and its time in ms and says
 * whether this press completes a double; a double clears itself, so a third press starts over.
 */
class DoublePressDetector(private val windowMs: Long = RemoteGestures.DOUBLE_WINDOW_MS) {
    private val lastPress = HashMap<Int, Long>()

    fun press(key: Int, atMs: Long): Boolean {
        val before = lastPress[key]
        if (before != null && atMs - before in 0..windowMs) {
            lastPress.remove(key)
            return true
        }
        lastPress[key] = atMs
        return false
    }

    fun reset() = lastPress.clear()
}

/**
 * How long the player waits before it opens the channel it was just moved to. One press opens at
 * once. While they keep coming, as with Up or Down held or pressed again and again, only the
 * channel they stop on opens: a provider can turn a TV away that asks for ten streams in a row.
 */
class ChannelHops {
    private var lastMs: Long? = null

    /** The channel changed at [atMs]: how many ms to wait before opening it, if nothing changes until then. */
    fun waitMs(atMs: Long): Long {
        val before = lastMs
        lastMs = atMs
        return if (before != null && atMs - before in 0..RUN_MS) REST_MS else 0L
    }

    companion object {
        /** Two changes this close together (ms) are a run through the channels. */
        const val RUN_MS = 800L

        /** How long a run has to rest (ms) before its last channel opens. */
        const val REST_MS = 450L
    }
}

/** The channel before this one, for double-press OK: each recall swaps the two. */
class ChannelRecall<K : Any> {
    var current: K? = null
        private set
    var previous: K? = null
        private set

    /** The player is now on [key]. Seeing the same one again changes nothing. */
    fun visit(key: K) {
        if (key == current) return
        previous = current
        current = key
    }

    /** The channel to go back to, or null when there isn't one. Call [visit] with it once tuned. */
    fun recall(): K? = previous
}
