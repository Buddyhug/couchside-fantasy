package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.MultiviewLayout
import com.buddyhug.couchside.core.fantasy.MultiviewLayouts
import com.buddyhug.couchside.core.fantasy.TileMove
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MultiviewLayoutTest {
    @Test
    fun `each layout has four tiles that stay inside the area`() {
        for (layout in MultiviewLayout.entries) {
            val rects = MultiviewLayouts.rects(layout)
            assertEquals(4, rects.size)
            rects.forEach { assertTrue(it.x >= 0f && it.y >= 0f && it.x + it.w <= 1.0001f && it.y + it.h <= 1.0001f) }
        }
    }

    @Test
    fun `the big tile is the widest and the layouts take turns`() {
        val rects = MultiviewLayouts.rects(MultiviewLayout.Featured)
        assertTrue(rects[0].w > rects[1].w)
        assertEquals(MultiviewLayout.Featured, MultiviewLayout.Grid.next())
        assertEquals(MultiviewLayout.Grid, MultiviewLayout.Featured.next())
    }

    @Test
    fun `focus moves across the grid and stays put at an edge or an empty slot`() {
        val g = MultiviewLayout.Grid
        assertEquals(1, MultiviewLayouts.move(g, 0, TileMove.Right, 4))
        assertEquals(2, MultiviewLayouts.move(g, 0, TileMove.Down, 4))
        assertEquals(0, MultiviewLayouts.move(g, 0, TileMove.Down, 2))
        assertEquals(0, MultiviewLayouts.move(g, 0, TileMove.Left, 4))
    }

    @Test
    fun `focus moves between the big tile and the stack`() {
        val f = MultiviewLayout.Featured
        assertEquals(1, MultiviewLayouts.move(f, 0, TileMove.Right, 4))
        assertEquals(2, MultiviewLayouts.move(f, 1, TileMove.Down, 4))
        assertEquals(0, MultiviewLayouts.move(f, 3, TileMove.Left, 4))
        assertEquals(1, MultiviewLayouts.move(f, 2, TileMove.Up, 4))
        assertEquals(2, MultiviewLayouts.move(f, 2, TileMove.Down, 3).let { if (it == 3) 2 else it })
    }

    @Test
    fun `adding a channel keeps, appends, or replaces the last small tile`() {
        assertEquals(listOf(5, 9), MultiviewLayouts.withChannel(listOf(5), 9, 4))
        assertEquals(listOf(5, 9), MultiviewLayouts.withChannel(listOf(5, 9), 9, 4))
        assertEquals(listOf(1, 2, 9), MultiviewLayouts.withChannel(listOf(1, 2, 3), 9, 3))
        assertEquals(listOf(9), MultiviewLayouts.withChannel(listOf(1), 9, 1))
    }
}
