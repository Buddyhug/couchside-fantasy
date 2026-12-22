package com.buddyhug.couchside.core.fantasy

import kotlin.math.roundToInt

/** The overlay's two layouts (the mockup's L). */
enum class OverlayLayout { Overlay, SideBySide }

/** The island's nine spots over the picture (3×3: top edge, middle, bottom edge). */
enum class IslandSpot(val column: Int, val row: Int) {
    TopLeft(0, 0), TopCenter(1, 0), TopRight(2, 0),
    MiddleLeft(0, 1), MiddleCenter(1, 1), MiddleRight(2, 1),
    BottomLeft(0, 2), BottomCenter(1, 2), BottomRight(2, 2),
}

/** Side by side: the column the island sits at the top of. */
enum class IslandColumn { Left, Right }

/** Where floating chat & alert bubbles appear over the player. */
enum class ToastSpot(val label: String) {
    TopLeft("Top left"),
    TopCenter("Top center"),
    TopRight("Top right"),
    BottomLeft("Bottom left"),
    BottomCenter("Bottom center"),
    BottomRight("Bottom right"),
}

enum class Move { Left, Right, Up, Down }

/**
 * Where the overlay's pieces go, in the mockup's units: a 1920 × 1080 screen.
 * The app scales them to the screen it has. These are the rectangles of the
 * mockup's `applyLayout()` and `anchorPts()`.
 */
object FantasyLayout {
    const val WIDTH = 1920f
    const val HEIGHT = 1080f

    // Side by side (the mockup's DOCK): the overlay's margins, a column's width,
    // the gap between a column and the picture, and where the columns start and end.
    const val MARGIN = 36f
    const val COLUMN = 380f
    const val GAP = 24f
    const val TOP = 96f
    const val BOTTOM = 30f

    /** Between the island and the widget under it in a column. */
    const val UNDER_ISLAND = 16f

    // The overlay: the panel floats on the right, the island's top/bottom edges,
    // and the Fantasy Guide strip along the bottom.
    const val PANEL_WIDTH = 560f
    const val CHAT_WIDTH = 500f
    /** Under the panel and Trash Talk: a margin, or room for the Fantasy Guide strip while it's open. */
    const val PANEL_BOTTOM = 36f
    const val PANEL_BOTTOM_WITH_GUIDE = 262f
    /** Island top margin when no top bar is showing, and when the top bar is visible. */
    const val ISLAND_TOP = 36f
    const val ISLAND_TOP_WITH_BAR = 96f
    /** Island bottom margin when the Guide strip is closed, and when it is open. */
    const val ISLAND_BOTTOM = 36f
    const val ISLAND_BOTTOM_WITH_GUIDE = 262f
    const val GUIDE_HEIGHT = 212f

    data class Box(val x: Float, val y: Float, val width: Float, val height: Float) {
        val right: Float get() = x + width
        val bottom: Float get() = y + height
    }

    /** The panel over the picture, on the right. */
    fun overlayPanel(guideVisible: Boolean): Box = Box(WIDTH - MARGIN - PANEL_WIDTH, TOP, PANEL_WIDTH, panelHeight(guideVisible))

    /** Trash Talk over the picture, on the left. */
    fun overlayChat(guideVisible: Boolean): Box = Box(MARGIN, TOP, CHAT_WIDTH, panelHeight(guideVisible))

    private fun panelHeight(guideVisible: Boolean) = HEIGHT - TOP - if (guideVisible) PANEL_BOTTOM_WITH_GUIDE else PANEL_BOTTOM

    /** The island of [width] × [height] at [spot] over the picture. */
    fun island(
        spot: IslandSpot,
        width: Float,
        height: Float,
        topBarVisible: Boolean = false,
        guideVisible: Boolean = false,
    ): Box {
        val x = when (spot.column) {
            0 -> MARGIN
            1 -> (WIDTH - width) / 2
            else -> WIDTH - width - MARGIN
        }
        val topMargin = if (topBarVisible) ISLAND_TOP_WITH_BAR else ISLAND_TOP
        val bottomMargin = if (guideVisible) ISLAND_BOTTOM_WITH_GUIDE else ISLAND_BOTTOM
        val y = when (spot.row) {
            0 -> topMargin
            1 -> (HEIGHT - height) / 2
            else -> HEIGHT - height - bottomMargin
        }
        return Box(x, y, width, height)
    }

    /** The spot a move goes to: left and right along the row, up and down between rows. At an edge it stays. */
    fun move(spot: IslandSpot, move: Move): IslandSpot {
        var column = spot.column
        var row = spot.row
        when (move) {
            Move.Left -> column = (column - 1).coerceAtLeast(0)
            Move.Right -> column = (column + 1).coerceAtMost(2)
            Move.Up -> row = (row - 1).coerceAtLeast(0)
            Move.Down -> row = (row + 1).coerceAtMost(2)
        }
        return IslandSpot.entries.first { it.column == column && it.row == row }
    }

    /** Side by side: a column's left edge. */
    fun columnX(column: IslandColumn): Float = if (column == IslandColumn.Left) MARGIN else WIDTH - MARGIN - COLUMN

    /** Side by side: the island at the top of its column, as wide as the column. */
    fun dockedIsland(column: IslandColumn, height: Float): Box = Box(columnX(column), TOP, COLUMN, height)

    /** Side by side: the panel in the right column, under the island when the island is there too. */
    fun dockedPanel(islandHeight: Float?): Box {
        val top = TOP + (islandHeight?.let { it + UNDER_ISLAND } ?: 0f)
        return Box(columnX(IslandColumn.Right), top, COLUMN, HEIGHT - BOTTOM - top)
    }

    /** Side by side: Trash Talk in the left column, under the island when the island is there too. */
    fun dockedChat(islandHeight: Float?): Box {
        val top = TOP + (islandHeight?.let { it + UNDER_ISLAND } ?: 0f)
        return Box(columnX(IslandColumn.Left), top, COLUMN, HEIGHT - BOTTOM - top)
    }

    /**
     * Side by side: the picture's frame. It fills the middle that the open
     * columns leave at 16:9, unless that would push the rows under it, [under]
     * tall with their gap, off the bottom. Then it's as tall as they allow.
     */
    fun picture(leftOpen: Boolean, rightOpen: Boolean, under: Float): Box {
        val left = if (leftOpen) MARGIN + COLUMN + GAP else MARGIN
        val right = if (rightOpen) WIDTH - MARGIN - COLUMN - GAP else WIDTH - MARGIN
        val tallest = HEIGHT - BOTTOM - TOP - under
        var width = right - left
        var height = width * 9 / 16
        if (height > tallest) {
            height = tallest
            width = height * 16 / 9
        }
        val w = width.roundToInt().toFloat()
        val h = height.roundToInt().toFloat()
        val y = TOP + ((tallest - h).coerceAtLeast(0f) / 2f).roundToInt().toFloat()
        return Box((left + (right - left - w) / 2).roundToInt().toFloat(), y, w, h)
    }

    /** The Fantasy Guide strip along the bottom: full width in Overlay, or between the open columns in Side by side. */
    fun guideStrip(side: Boolean, leftOpen: Boolean, rightOpen: Boolean): Box {
        val left = if (side && leftOpen) MARGIN + COLUMN + GAP else MARGIN
        val right = if (side && rightOpen) WIDTH - MARGIN - COLUMN - GAP else WIDTH - MARGIN
        return Box(left, HEIGHT - BOTTOM - GUIDE_HEIGHT, (right - left).coerceAtLeast(0f), GUIDE_HEIGHT)
    }

    /** The whole screen: the overlay's picture. */
    val fullScreen = Box(0f, 0f, WIDTH, HEIGHT)
}
