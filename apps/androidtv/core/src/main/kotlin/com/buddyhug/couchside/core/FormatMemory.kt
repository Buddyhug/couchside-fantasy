package com.buddyhug.couchside.core

/**
 * Which of its two formats to ask each source's live channels in first. A channel that won't play in
 * the first is tried in the other, but some providers turn every address in one format away, and
 * finding that out again costs a request on every channel change. So once [IN_A_ROW] channels in a row
 * have only played in the second format, the source is asked for that one first. A single odd channel
 * changes nothing, and if the provider starts taking the other format again, it turns back the same way.
 */
class FormatMemory {
    private class Kept(var swapped: Boolean = false, var missed: Int = 0)

    private val sources = HashMap<String, Kept>()

    /** Whether [sourceId]'s channels should be asked for in the other format first. */
    fun isSwapped(sourceId: String): Boolean = sources[sourceId]?.swapped == true

    /** A channel of [sourceId] started to play, [inSecond] when the first format it was asked in failed. */
    fun played(sourceId: String, inSecond: Boolean) {
        val kept = sources.getOrPut(sourceId) { Kept() }
        kept.missed = if (inSecond) kept.missed + 1 else 0
        if (kept.missed >= IN_A_ROW) {
            kept.swapped = !kept.swapped
            kept.missed = 0
        }
    }

    /** Someone picked a format themselves: every source is asked for that one first again. */
    fun clear() = sources.clear()

    companion object {
        const val IN_A_ROW = 2
    }
}
