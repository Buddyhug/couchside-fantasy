package com.buddyhug.couchside.core.fantasy

import kotlin.math.abs

/** How the Live Multiview's tiles sit on screen. [maxTiles] is how many of its channels it shows. */
enum class MultiviewLayout(val label: String, val maxTiles: Int) {
    /** One full-screen picture with a small window over a corner of it. */
    PictureInPicture("Picture-in-picture", 2),

    /** Two pictures next to each other. */
    SideBySide("Side by side", 2),

    /** Up to four equal tiles, two by two. */
    Grid("2×2 grid", 4),

    /** One big tile on the left with up to three small ones stacked beside it (Fubo's "one large"). */
    Featured("One big, three small", 4),
}

/** The corner the picture-in-picture window sits in. */
enum class PipCorner(val right: Boolean, val bottom: Boolean) {
    TopLeft(false, false),
    TopRight(true, false),
    BottomLeft(false, true),
    BottomRight(true, true),
    ;

    fun moved(move: TileMove): PipCorner = when (move) {
        TileMove.Left -> of(right = false, bottom = bottom)
        TileMove.Right -> of(right = true, bottom = bottom)
        TileMove.Up -> of(right = right, bottom = false)
        TileMove.Down -> of(right = right, bottom = true)
    }

    private fun of(right: Boolean, bottom: Boolean) = entries.first { it.right == right && it.bottom == bottom }
}

/** A tile's place as fractions of the multiview area, 0 to 1. */
data class TileRect(val x: Float, val y: Float, val w: Float, val h: Float)

enum class TileMove { Left, Right, Up, Down }

/**
 * The Live Multiview: which channels it holds, how they sit, and what the remote does to them.
 * Pure logic, tested. [slots] are places in the player's channel list, never the same one twice.
 * A layout for two shows the first two and keeps the rest for when a bigger one is picked.
 */
data class LiveMultiview(
    val slots: List<Int>,
    val layout: MultiviewLayout,
    val focus: Int = 0,
    /** The slot that is heard. */
    val audio: Int = 0,
    /** Percent of the width the layout's first column, big tile or small window takes. */
    val splitX: Int = defaultX(layout),
    /** Percent of the height the grid's top row takes. */
    val splitY: Int = 50,
    val corner: PipCorner = PipCorner.TopRight,
) {
    /** The channels on screen, in slot order. Only these open a stream. */
    val visible: List<Int> get() = slots.take(layout.maxTiles)

    val focusedChannel: Int? get() = slots.getOrNull(focus)

    /** Each place in the layout. The grid always has four, so its last ones can be empty. */
    fun rects(): List<TileRect> {
        val x = splitX / 100f
        val y = splitY / 100f
        val count = visible.size
        if (layout == MultiviewLayout.Grid) {
            return listOf(
                TileRect(0f, 0f, x, y), TileRect(x, 0f, 1f - x, y),
                TileRect(0f, y, x, 1f - y), TileRect(x, y, 1f - x, 1f - y),
            )
        }
        if (count <= 1) return List(count) { TileRect(0f, 0f, 1f, 1f) }
        // The area is as wide as a picture, so a tile as tall as it is wide (in shares) has no bars.
        return when (layout) {
            MultiviewLayout.SideBySide -> listOf(centered(0f, x), centered(x, 1f - x))
            MultiviewLayout.PictureInPicture -> listOf(
                TileRect(0f, 0f, 1f, 1f),
                TileRect(
                    if (corner.right) 1f - PIP_MARGIN - x else PIP_MARGIN,
                    if (corner.bottom) 1f - PIP_MARGIN - x else PIP_MARGIN,
                    x, x,
                ),
            )
            else -> {
                val small = count - 1
                val h = minOf(1f - x, 1f / 3f)
                val top = (1f - h * small) / 2f
                listOf(centered(0f, x)) + List(small) { TileRect(x, top + h * it, 1f - x, h) }
            }
        }
    }

    private fun centered(x: Float, share: Float) = TileRect(x, (1f - share) / 2f, share, share)

    /** Focus moves to the tile that way, or stays when there's none. */
    fun moved(move: TileMove): LiveMultiview {
        val target = when (layout) {
            MultiviewLayout.Grid -> when (move) {
                TileMove.Left -> if (focus % 2 == 1) focus - 1 else focus
                TileMove.Right -> if (focus % 2 == 0) focus + 1 else focus
                TileMove.Up -> if (focus >= 2) focus - 2 else focus
                TileMove.Down -> if (focus < 2) focus + 2 else focus
            }
            MultiviewLayout.Featured -> when (move) {
                TileMove.Left -> 0
                TileMove.Right -> if (focus == 0) 1 else focus
                TileMove.Up -> if (focus >= 2) focus - 1 else focus
                TileMove.Down -> if (focus >= 1) focus + 1 else focus
            }
            MultiviewLayout.SideBySide -> when (move) {
                TileMove.Left -> 0
                TileMove.Right -> 1
                else -> focus
            }
            // Toward the window's corner lands on the window, away from it on the big picture.
            MultiviewLayout.PictureInPicture -> when (move) {
                TileMove.Left -> if (corner.right) 0 else 1
                TileMove.Right -> if (corner.right) 1 else 0
                TileMove.Up -> if (corner.bottom) 0 else 1
                TileMove.Down -> if (corner.bottom) 1 else 0
            }
        }
        return if (target in visible.indices) copy(focus = target) else this
    }

    fun listenToFocus(): LiveMultiview = copy(audio = focus)

    /** Another layout, at its usual sizes. The focused and the heard channel stay on screen. */
    fun withLayout(next: MultiviewLayout): LiveMultiview {
        var out = copy(layout = next, splitX = defaultX(next), splitY = 50)
        if (out.focus >= next.maxTiles) out = out.swapped(out.focus, 0).copy(focus = 0)
        if (out.audio >= next.maxTiles) {
            val spare = if (out.focus == 0) 1 else 0
            out = out.swapped(out.audio, spare)
        }
        return out
    }

    /** Two channels trade places. The sound stays with its channel. */
    private fun swapped(a: Int, b: Int): LiveMultiview {
        if (a == b || a !in slots.indices || b !in slots.indices) return this
        val next = slots.toMutableList().also { it[a] = slots[b]; it[b] = slots[a] }
        val heard = when (audio) {
            a -> b
            b -> a
            else -> audio
        }
        return copy(slots = next, audio = heard)
    }

    /**
     * Double-press OK. The focused game becomes the big one, with the sound: the two pictures of
     * a picture-in-picture trade places, a small tile takes the big one's, and in the grid the
     * game gets the big tile of [MultiviewLayout.Featured]. On the game that's already big, back to equal tiles.
     */
    fun emphasized(): LiveMultiview {
        if (visible.size < 2 || focus !in visible.indices) return this
        return when (layout) {
            MultiviewLayout.PictureInPicture -> swapped(0, 1).copy(focus = 0, audio = 0)
            MultiviewLayout.SideBySide -> {
                val big = if (focus == 0) SIDE_BIG else 100 - SIDE_BIG
                copy(splitX = if (splitX == big) 50 else big, audio = focus)
            }
            MultiviewLayout.Grid -> swapped(focus, 0).copy(focus = 0, audio = 0).withLayout(MultiviewLayout.Featured)
            MultiviewLayout.Featured ->
                if (focus == 0) withLayout(MultiviewLayout.Grid) else swapped(focus, 0).copy(focus = 0, audio = 0)
        }
    }

    /** The focused tile one step bigger or smaller, the others giving or taking the room. In a picture-in-picture, the small window. */
    fun resized(bigger: Boolean): LiveMultiview {
        if (visible.size < 2) return this
        val step = if (bigger) STEP else -STEP
        val range = rangeX(layout)
        return when (layout) {
            MultiviewLayout.PictureInPicture -> copy(splitX = (splitX + step).coerceIn(range))
            MultiviewLayout.SideBySide, MultiviewLayout.Featured ->
                copy(splitX = (splitX + if (focus == 0) step else -step).coerceIn(range))
            MultiviewLayout.Grid -> copy(
                splitX = (splitX + if (focus % 2 == 0) step else -step).coerceIn(range),
                splitY = (splitY + if (focus < 2) step else -step).coerceIn(range),
            )
        }
    }

    val isResized: Boolean get() = splitX != defaultX(layout) || splitY != 50

    fun resetSizes(): LiveMultiview = copy(splitX = defaultX(layout), splitY = 50)

    fun cornerMoved(move: TileMove): LiveMultiview = copy(corner = corner.moved(move))

    /** The channel [by] steps from [from] in a list of [total], passing over the ones in the other tiles. */
    fun channelAfter(from: Int, by: Int, total: Int): Int {
        if (total <= 0 || by == 0) return from
        val taken = slots.filterIndexed { i, _ -> i != focus }.toSet()
        val dir = if (by > 0) 1 else -1
        var at = from
        repeat(abs(by)) {
            var next = Math.floorMod(at + dir, total)
            var tries = 0
            while (next in taken && tries < total) {
                next = Math.floorMod(next + dir, total)
                tries += 1
            }
            if (next !in taken) at = next
        }
        return at
    }

    /** The focused tile on another channel. Nothing changes when another tile has it. */
    fun withFocusedChannel(channel: Int): LiveMultiview =
        if (focus !in slots.indices || channel in slots) this
        else copy(slots = slots.toMutableList().also { it[focus] = channel })

    /**
     * [channel] in the multiview, on screen and focused: already there, added while there's room
     * under [cap], else in place of the last channel. A layout for two turns into the grid for a third.
     */
    fun plus(channel: Int, cap: Int): LiveMultiview {
        val had = slots.indexOf(channel)
        val limit = cap.coerceIn(1, MAX_TILES)
        val out = when {
            had >= 0 -> this
            slots.size < limit -> copy(slots = slots + channel)
            slots.size <= 1 -> copy(slots = listOf(channel))
            else -> copy(slots = slots.dropLast(1) + channel)
        }
        val at = out.slots.indexOf(channel)
        return (if (at >= layout.maxTiles) out.withLayout(MultiviewLayout.Grid) else out).copy(focus = at)
    }

    /** Without the focused channel. Null when that leaves fewer than two: that's no multiview. */
    fun withoutFocused(): LiveMultiview? {
        if (focus !in slots.indices || slots.size <= 2) return null
        val left = slots.filterIndexed { i, _ -> i != focus }
        val heard = when {
            audio == focus -> 0
            audio > focus -> audio - 1
            else -> audio
        }
        val shown = minOf(left.size, layout.maxTiles)
        return copy(slots = left, focus = focus.coerceAtMost(shown - 1), audio = heard)
    }

    /** For the screen to keep: a list of numbers [restore] reads back. */
    fun save(): List<Int> = listOf(layout.ordinal, focus, audio, splitX, splitY, corner.ordinal) + slots

    companion object {
        const val MAX_TILES = 4
        const val STEP = 5
        private const val PIP_MARGIN = 0.03f
        private const val SIDE_BIG = 70

        fun defaultX(layout: MultiviewLayout): Int = when (layout) {
            MultiviewLayout.PictureInPicture -> 30
            MultiviewLayout.SideBySide, MultiviewLayout.Grid -> 50
            MultiviewLayout.Featured -> 67
        }

        private fun rangeX(layout: MultiviewLayout): IntRange = when (layout) {
            MultiviewLayout.PictureInPicture -> 20..50
            MultiviewLayout.SideBySide -> 30..70
            MultiviewLayout.Grid -> 35..65
            MultiviewLayout.Featured -> 52..82
        }

        /** How many streams a source allows at once here, from its own limit (null when it has none). */
        fun cap(maxStreams: Int?): Int = maxStreams?.takeIf { it > 0 }?.coerceAtMost(MAX_TILES) ?: MAX_TILES

        /** The first [count] channels of a list, as games picked on another screen: two side by side, more in the grid. */
        fun ofFirst(count: Int): LiveMultiview =
            LiveMultiview(List(count) { it }, if (count <= 2) MultiviewLayout.SideBySide else MultiviewLayout.Grid)

        /**
         * Opened from the player: the channel on screen, then the one watched before it when it's
         * in the list, then the ones that follow. A layout for two starts with two channels.
         */
        fun open(layout: MultiviewLayout, current: Int, previous: Int?, total: Int, cap: Int): LiveMultiview {
            val count = minOf(cap, total, layout.maxTiles)
            val order = listOf(current) + listOfNotNull(previous?.takeIf { it in 0 until total }) +
                (1 until total.coerceAtMost(MAX_TILES + 2)).map { (current + it) % total }
            return LiveMultiview(order.distinct().take(count), layout)
        }

        fun restore(saved: List<Int>): LiveMultiview? {
            if (saved.size < 7) return null
            return LiveMultiview(
                slots = saved.drop(6),
                layout = MultiviewLayout.entries.getOrNull(saved[0]) ?: return null,
                focus = saved[1],
                audio = saved[2],
                splitX = saved[3],
                splitY = saved[4],
                corner = PipCorner.entries.getOrNull(saved[5]) ?: return null,
            )
        }
    }
}
