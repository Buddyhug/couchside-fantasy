package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.LiveMultiview
import com.buddyhug.couchside.core.fantasy.MultiviewLayout
import com.buddyhug.couchside.core.fantasy.PipCorner
import com.buddyhug.couchside.core.fantasy.TileMove
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MultiviewLayoutTest {
    private fun mv(layout: MultiviewLayout, vararg slots: Int) = LiveMultiview(slots.toList(), layout)

    @Test
    fun `tiles stay inside the area at every size and corner, and only a window overlaps`() {
        for (layout in MultiviewLayout.entries) for (count in 1..4) for (focus in 0 until count) for (corner in PipCorner.entries) {
            for (bigger in listOf(true, false)) {
                var m = mv(layout, *IntArray(count) { it }).copy(focus = focus.coerceAtMost(layout.maxTiles - 1), corner = corner)
                repeat(12) {
                    val rects = m.rects()
                    assertTrue(rects.size >= m.visible.size)
                    rects.forEach {
                        assertTrue(it.w > 0.1f && it.h > 0.1f, "$m")
                        assertTrue(it.x >= 0f && it.y >= -0.0001f && it.x + it.w <= 1.0001f && it.y + it.h <= 1.0001f, "$m $it")
                    }
                    if (layout != MultiviewLayout.PictureInPicture) {
                        for (a in rects.indices) for (b in 0 until a) {
                            val p = rects[a]
                            val q = rects[b]
                            val apart = p.x + p.w <= q.x + 0.001f || q.x + q.w <= p.x + 0.001f || p.y + p.h <= q.y + 0.001f || q.y + q.h <= p.y + 0.001f
                            assertTrue(apart, "$m")
                        }
                    }
                    m = m.resized(bigger)
                }
            }
        }
    }

    @Test
    fun `focus moves across the grid and stays put at an edge or an empty slot`() {
        val g = mv(MultiviewLayout.Grid, 0, 1, 2, 3)
        assertEquals(1, g.moved(TileMove.Right).focus)
        assertEquals(2, g.moved(TileMove.Down).focus)
        assertEquals(0, g.moved(TileMove.Left).focus)
        assertEquals(0, mv(MultiviewLayout.Grid, 0, 1).moved(TileMove.Down).focus)
    }

    @Test
    fun `focus moves between the big tile and the stack`() {
        val f = mv(MultiviewLayout.Featured, 0, 1, 2, 3)
        assertEquals(1, f.moved(TileMove.Right).focus)
        assertEquals(2, f.copy(focus = 1).moved(TileMove.Down).focus)
        assertEquals(0, f.copy(focus = 3).moved(TileMove.Left).focus)
        assertEquals(3, f.copy(focus = 3).moved(TileMove.Down).focus)
        assertEquals(2, mv(MultiviewLayout.Featured, 0, 1, 2).copy(focus = 2).moved(TileMove.Down).focus)
    }

    @Test
    fun `focus goes to the small window toward its corner and to the big picture away from it`() {
        val p = mv(MultiviewLayout.PictureInPicture, 0, 1).copy(corner = PipCorner.BottomLeft)
        assertEquals(1, p.moved(TileMove.Left).focus)
        assertEquals(1, p.moved(TileMove.Down).focus)
        assertEquals(0, p.copy(focus = 1).moved(TileMove.Right).focus)
        assertEquals(0, p.copy(focus = 1).moved(TileMove.Up).focus)
    }

    @Test
    fun `the focused tile grows and the others give the room`() {
        val s = mv(MultiviewLayout.SideBySide, 0, 1)
        assertEquals(55, s.resized(true).splitX)
        assertEquals(45, s.copy(focus = 1).resized(true).splitX)
        val g = mv(MultiviewLayout.Grid, 0, 1, 2, 3).copy(focus = 3).resized(true)
        assertTrue(g.rects()[3].w > 0.5f && g.rects()[3].h > 0.5f)
        assertTrue(g.isResized)
        assertFalse(g.resetSizes().isResized)
        val p = mv(MultiviewLayout.PictureInPicture, 0, 1)
        assertEquals(35, p.resized(true).splitX)
        assertEquals(35, p.copy(focus = 1).resized(true).splitX)
    }

    @Test
    fun `the small window moves corner by corner`() {
        val p = mv(MultiviewLayout.PictureInPicture, 0, 1)
        assertEquals(PipCorner.BottomRight, p.cornerMoved(TileMove.Down).corner)
        assertEquals(PipCorner.TopLeft, p.cornerMoved(TileMove.Left).corner)
        assertEquals(PipCorner.TopRight, p.cornerMoved(TileMove.Up).corner)
    }

    @Test
    fun `double press swaps the two pictures and the sound goes to the big one`() {
        val p = mv(MultiviewLayout.PictureInPicture, 5, 8).copy(focus = 1).emphasized()
        assertEquals(listOf(8, 5), p.slots)
        assertEquals(0, p.audio)
        assertEquals(listOf(5, 8), p.emphasized().slots)
    }

    @Test
    fun `double press makes a grid tile the big one, and again puts the grid back`() {
        val big = mv(MultiviewLayout.Grid, 1, 2, 3, 4).copy(focus = 2, audio = 2).emphasized()
        assertEquals(MultiviewLayout.Featured, big.layout)
        assertEquals(listOf(3, 2, 1, 4), big.slots)
        assertEquals(0, big.audio)
        assertEquals(MultiviewLayout.Grid, big.emphasized().layout)
        assertEquals(listOf(4, 2, 1, 3), big.copy(focus = 3).emphasized().slots)
    }

    @Test
    fun `double press side by side grows that game and again evens them`() {
        val s = mv(MultiviewLayout.SideBySide, 1, 2).copy(focus = 1).emphasized()
        assertEquals(30, s.splitX)
        assertEquals(1, s.audio)
        assertEquals(50, s.emphasized().splitX)
    }

    @Test
    fun `a layout for two keeps the focused and the heard channel, and the rest come back`() {
        val two = mv(MultiviewLayout.Grid, 1, 2, 3, 4).copy(focus = 3, audio = 2).withLayout(MultiviewLayout.SideBySide)
        assertEquals(4, two.focusedChannel)
        assertEquals(3, two.slots[two.audio])
        assertEquals(setOf(3, 4), two.visible.toSet())
        assertEquals(setOf(1, 2, 3, 4), two.withLayout(MultiviewLayout.Grid).visible.toSet())
        for (layout in MultiviewLayout.entries) for (focus in 0..3) for (audio in 0..3) {
            val from = mv(MultiviewLayout.Grid, 1, 2, 3, 4).copy(focus = focus, audio = audio)
            val to = from.withLayout(layout)
            assertEquals(from.focusedChannel, to.focusedChannel)
            assertEquals(from.slots[audio], to.slots[to.audio])
            assertTrue(to.focus in to.visible.indices && to.audio in to.visible.indices)
        }
    }

    @Test
    fun `opening takes this channel, the last one, then the next ones`() {
        val p = LiveMultiview.open(MultiviewLayout.PictureInPicture, current = 4, previous = 9, total = 20, cap = 4)
        assertEquals(listOf(4, 9), p.slots)
        assertEquals(listOf(4, 5, 6), LiveMultiview.open(MultiviewLayout.Grid, 4, 5, 20, cap = 3).slots)
        assertEquals(listOf(1, 0), LiveMultiview.open(MultiviewLayout.Grid, 1, null, 2, cap = 4).slots)
        assertEquals(MultiviewLayout.SideBySide, LiveMultiview.ofFirst(2).layout)
        assertEquals(MultiviewLayout.Grid, LiveMultiview.ofFirst(3).layout)
    }

    @Test
    fun `adding a channel keeps, appends, or replaces the last one, and shows it`() {
        val g = mv(MultiviewLayout.Grid, 1, 2, 3)
        assertEquals(listOf(1, 2, 3, 9), g.plus(9, 4).slots)
        assertEquals(listOf(1, 2, 9), g.plus(9, 3).slots)
        assertEquals(1, g.plus(2, 4).focus)
        val third = mv(MultiviewLayout.PictureInPicture, 1, 2).plus(9, 4)
        assertEquals(MultiviewLayout.Grid, third.layout)
        assertEquals(9, third.focusedChannel)
    }

    @Test
    fun `removing a channel moves the sound on, and two is the fewest`() {
        val m = mv(MultiviewLayout.Grid, 1, 2, 3).copy(focus = 0, audio = 2).withoutFocused()!!
        assertEquals(listOf(2, 3), m.slots)
        assertEquals(3, m.slots[m.audio])
        assertNull(mv(MultiviewLayout.Grid, 1, 2).withoutFocused())
    }

    @Test
    fun `stepping channels passes over the ones in other tiles`() {
        val m = mv(MultiviewLayout.Grid, 1, 2, 3)
        assertEquals(4, m.channelAfter(1, 1, 6))
        assertEquals(0, m.channelAfter(1, -1, 6))
        assertEquals(4, m.channelAfter(5, -1, 6))
        assertEquals(0, mv(MultiviewLayout.Grid, 0, 1, 2).channelAfter(0, 1, 3))
        assertEquals(listOf(5, 2, 3), m.withFocusedChannel(5).slots)
        assertEquals(m, m.withFocusedChannel(2))
    }

    @Test
    fun `it is the same after being saved`() {
        val m = mv(MultiviewLayout.PictureInPicture, 7, 3).copy(focus = 1, splitX = 40, corner = PipCorner.BottomLeft)
        assertEquals(m, LiveMultiview.restore(m.save()))
        assertNull(LiveMultiview.restore(emptyList()))
    }

    @Test
    fun `a source's stream limit caps the tiles`() {
        assertEquals(4, LiveMultiview.cap(null))
        assertEquals(3, LiveMultiview.cap(3))
        assertEquals(4, LiveMultiview.cap(9))
    }
}
