package com.buddyhug.couchside.core.channels

/**
 * Move mode for a list (HANDOFF 4.4): one item picked up, and the list's
 * order while it moves. The item follows focus, as on the Apple TV: when
 * focus lands on another row, the picked-up item takes that row's place.
 * It never changes in place: moving gives a changed copy.
 */
data class MoveMode(
    /** The item picked up. */
    val id: String,
    /** The order, with the item where it is now. */
    val order: List<String>,
    /** The order before the item was picked up. */
    val original: List<String> = order,
) {
    /** Whether the item is somewhere other than where it started. */
    val hasMoved: Boolean
        get() = order != original

    /**
     * The item moved to the place of [target], the row focus landed on, or
     * null, changing nothing, when [target] is the item itself or isn't in
     * the list.
     */
    fun movedToPlaceOf(target: String): MoveMode? {
        if (target == id) return null
        val to = order.indexOf(target)
        val from = order.indexOf(id)
        if (to < 0 || from < 0) return null
        return copy(order = order.moving(id, to - from))
    }

    /** The items in the order shown while the item moves. Items the order doesn't have come last, as they were. */
    fun <T> arranged(items: List<T>, id: (T) -> String): List<T> {
        val ranks = HashMap<String, Int>()
        order.forEachIndexed { index, itemId -> ranks.putIfAbsent(itemId, index) }
        return items.withIndex()
            .sortedWith(compareBy({ ranks[id(it.value)] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }
}
