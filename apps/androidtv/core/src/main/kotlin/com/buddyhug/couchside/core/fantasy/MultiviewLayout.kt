package com.buddyhug.couchside.core.fantasy

/** How the Live Multiview's tiles sit on screen. */
enum class MultiviewLayout(val label: String) {
    /** Up to four equal tiles, two by two. */
    Grid("2×2 grid"),

    /** One big tile on the left with up to three small ones stacked beside it (Fubo's "one large"). */
    Featured("One big, three small"),
    ;

    fun next(): MultiviewLayout = entries[(ordinal + 1) % entries.size]
}

/** A tile's place as fractions of the multiview area, 0 to 1. */
data class TileRect(val x: Float, val y: Float, val w: Float, val h: Float)

enum class TileMove { Left, Right, Up, Down }

/** Where tiles go and how the remote moves between them. Pure logic, tested. */
object MultiviewLayouts {
    const val MAX_TILES = 4
    private const val BIG_W = 2f / 3f

    /** Each of the four slots' places. Slots past the channel count show "No additional channel". */
    fun rects(layout: MultiviewLayout): List<TileRect> = when (layout) {
        MultiviewLayout.Grid -> listOf(
            TileRect(0f, 0f, 0.5f, 0.5f), TileRect(0.5f, 0f, 0.5f, 0.5f),
            TileRect(0f, 0.5f, 0.5f, 0.5f), TileRect(0.5f, 0.5f, 0.5f, 0.5f),
        )
        MultiviewLayout.Featured -> listOf(
            TileRect(0f, 0f, BIG_W, 1f),
            TileRect(BIG_W, 0f, 1f - BIG_W, 1f / 3f),
            TileRect(BIG_W, 1f / 3f, 1f - BIG_W, 1f / 3f),
            TileRect(BIG_W, 2f / 3f, 1f - BIG_W, 1f / 3f),
        )
    }

    /** The tile focus lands on after [move] from [focus], or [focus] when there's nothing that way. */
    fun move(layout: MultiviewLayout, focus: Int, move: TileMove, count: Int): Int {
        val target = when (layout) {
            MultiviewLayout.Grid -> when (move) {
                TileMove.Left -> if (focus % 2 == 1) focus - 1 else focus
                TileMove.Right -> if (focus % 2 == 0) focus + 1 else focus
                TileMove.Up -> if (focus >= 2) focus - 2 else focus
                TileMove.Down -> if (focus < 2) focus + 2 else focus
            }
            MultiviewLayout.Featured -> when (move) {
                TileMove.Left -> if (focus >= 1) 0 else focus
                TileMove.Right -> if (focus == 0) 1 else focus
                TileMove.Up -> if (focus >= 2) focus - 1 else focus
                TileMove.Down -> if (focus in 1..2) focus + 1 else focus
            }
        }
        return if (target in 0 until count) target else focus
    }

    /**
     * [slots] with channel [channelIndex] in them: kept as it is when already there, appended
     * while there's room under [cap], else swapped in for the last tile. Tile 0, the big one,
     * is never the one swapped out unless it's the only tile.
     */
    fun withChannel(slots: List<Int>, channelIndex: Int, cap: Int): List<Int> {
        if (channelIndex in slots) return slots
        val limit = cap.coerceIn(1, MAX_TILES)
        if (slots.size < limit) return slots + channelIndex
        if (slots.size <= 1) return listOf(channelIndex)
        return slots.dropLast(1) + channelIndex
    }
}
