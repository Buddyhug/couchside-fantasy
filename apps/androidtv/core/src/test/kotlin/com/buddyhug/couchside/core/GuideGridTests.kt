package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.guide.GuideCell
import com.buddyhug.couchside.core.guide.GuideFocus
import com.buddyhug.couchside.core.guide.GuideGrid
import com.buddyhug.couchside.core.guide.GuideProgram
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class GuideGridTest {
    private val utc: ZoneId = ZoneOffset.UTC

    /** The cells' times and titles, with "-" for a stretch without a program. */
    private fun List<GuideCell>.described(): List<String> = map {
        "${clock(it.start)}-${clock(it.end)} ${it.program?.title ?: "-"}"
    }

    private fun clock(time: Instant): String {
        val minutes = Duration.between(Sunday.midnight, time).toMinutes()
        return "%d:%02d".format(minutes / 60, minutes % 60)
    }

    private fun program(title: String, start: Instant, end: Instant) = GuideProgram(title, start = start, end = end)

    // Half hours

    @Test
    fun `a half hour starts on the hour or at half past`() {
        assertEquals(Sunday.at(17, 30), GuideGrid.slotStart(Sunday.at(17, 44), utc))
        assertEquals(Sunday.at(17, 30), GuideGrid.slotStart(Sunday.at(17, 30), utc))
        assertEquals(Sunday.at(17), GuideGrid.slotStart(Sunday.at(17, 29).plusSeconds(59), utc))
    }

    @Test
    fun `half hours follow the local clock, even 45 minutes off the hour`() {
        // Nepal is 5:45 ahead: 17:44 UTC is 23:29 there, whose half hour began at 23:00, 17:15 UTC.
        assertEquals(Sunday.at(17, 15), GuideGrid.slotStart(Sunday.at(17, 44), ZoneId.of("Asia/Kathmandu")))
    }

    // Cells

    @Test
    fun `programs are clipped to the span, and the stretch after them is split at the half hours`() {
        val programs = listOf(Sunday.game, Sunday.highlights, Sunday.pregame)
        val cells = GuideGrid.cells(programs, Sunday.at(17, 30), Sunday.at(23), utc)
        assertEquals(
            listOf(
                "17:30-18:00 Pregame Show",
                "18:00-21:15 Football: Hawks at Owls",
                "21:15-22:00 Late Highlights",
                "22:00-22:30 -",
                "22:30-23:00 -",
            ),
            cells.described(),
        )
    }

    @Test
    fun `a channel without a guide is half hours with nothing in them`() {
        val cells = GuideGrid.cells(emptyList(), Sunday.at(17, 30), Sunday.at(19), utc)
        assertEquals(listOf("17:30-18:00 -", "18:00-18:30 -", "18:30-19:00 -"), cells.described())
    }

    @Test
    fun `a gap that starts between half hours is cut at the next one`() {
        val cells = GuideGrid.cells(listOf(Sunday.game), Sunday.at(18), Sunday.at(22, 10), utc)
        assertEquals(
            listOf(
                "18:00-21:15 Football: Hawks at Owls",
                "21:15-21:30 -",
                "21:30-22:00 -",
                "22:00-22:10 -",
            ),
            cells.described(),
        )
    }

    @Test
    fun `when programs overlap, the one that started last is on from its start`() {
        val first = program("First", Sunday.at(18), Sunday.at(19))
        val second = program("Second", Sunday.at(18, 30), Sunday.at(19, 30))
        val cells = GuideGrid.cells(listOf(second, first), Sunday.at(18), Sunday.at(19, 30), utc)
        assertEquals(listOf("18:00-18:30 First", "18:30-19:30 Second"), cells.described())
    }

    @Test
    fun `a program that outlasts one inside it comes back after it`() {
        val movie = program("Movie", Sunday.at(18), Sunday.at(20))
        val news = program("News Break", Sunday.at(18, 30), Sunday.at(19))
        val cells = GuideGrid.cells(listOf(movie, news), Sunday.at(18), Sunday.at(20), utc)
        assertEquals(listOf("18:00-18:30 Movie", "18:30-19:00 News Break", "19:00-20:00 Movie"), cells.described())
    }

    @Test
    fun `a program listed twice is one cell, and programs with no length or outside the span are left out`() {
        val programs = listOf(
            Sunday.game,
            Sunday.game,
            program("No Length", Sunday.at(18, 30), Sunday.at(18, 30)),
            program("Backwards", Sunday.at(19), Sunday.at(18)),
            program("Earlier", Sunday.at(10), Sunday.at(11)),
            program("Later", Sunday.at(23), Sunday.at(23, 30)),
        )
        val cells = GuideGrid.cells(programs, Sunday.at(18), Sunday.at(21, 15), utc)
        assertEquals(listOf("18:00-21:15 Football: Hawks at Owls"), cells.described())
    }

    @Test
    fun `an empty span has no cells`() {
        assertTrue(GuideGrid.cells(listOf(Sunday.game), Sunday.at(19), Sunday.at(19), utc).isEmpty())
        assertTrue(GuideGrid.cells(listOf(Sunday.game), Sunday.at(20), Sunday.at(19), utc).isEmpty())
    }

    @Test
    fun `the cells cover the span with no gaps or overlaps`() {
        val programs = listOf(
            program("A", Sunday.at(17, 10), Sunday.at(18, 5)),
            program("B", Sunday.at(18, 50), Sunday.at(20)),
            program("C", Sunday.at(19, 20), Sunday.at(19, 40)),
            program("D", Sunday.at(21, 59), Sunday.at(23, 59)),
        )
        val from = Sunday.at(17, 30)
        val to = Sunday.at(22, 30)
        val cells = GuideGrid.cells(programs, from, to, utc)
        assertEquals(from, cells.first().start)
        assertEquals(to, cells.last().end)
        cells.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start) }
        cells.forEach { assertTrue(it.start < it.end) }
        cells.filter { it.program == null }.forEach {
            val length = Duration.between(it.start, it.end)
            assertTrue(length >= GuideGrid.SHORT && length < GuideGrid.SLOT.plus(GuideGrid.SHORT), "$length")
        }
    }

    @Test
    fun `a few minutes without a program go to the program before`() {
        val first = program("First", Sunday.at(18), Sunday.at(18, 58))
        val second = program("Second", Sunday.at(19), Sunday.at(20))
        val cells = GuideGrid.cells(listOf(first, second), Sunday.at(18), Sunday.at(20), utc)
        assertEquals(listOf("18:00-19:00 First", "19:00-20:00 Second"), cells.described())
    }

    @Test
    fun `a few minutes without a program at the grid's start go to the program after`() {
        val late = program("Late Start", Sunday.at(18, 5), Sunday.at(19))
        val cells = GuideGrid.cells(listOf(late), Sunday.at(18), Sunday.at(19), utc)
        assertEquals(listOf("18:00-19:00 Late Start"), cells.described())
    }

    @Test
    fun `a gap's first and last few minutes join the half hours next to them`() {
        val first = program("First", Sunday.at(18), Sunday.at(18, 58))
        val second = program("Second", Sunday.at(20, 5), Sunday.at(21))
        val cells = GuideGrid.cells(listOf(first, second), Sunday.at(18), Sunday.at(21), utc)
        assertEquals(
            listOf("18:00-18:58 First", "18:58-19:30 -", "19:30-20:05 -", "20:05-21:00 Second"),
            cells.described(),
        )
    }

    // Finding and moving

    private val cells = GuideGrid.cells(
        listOf(Sunday.pregame, Sunday.game, Sunday.highlights),
        Sunday.at(17, 30),
        Sunday.at(22, 30),
        utc,
    )

    @Test
    fun `the cell at a moment is the one covering it, or the nearest end`() {
        assertEquals(1, GuideGrid.cellAt(cells, Sunday.at(18)))
        assertEquals(1, GuideGrid.cellAt(cells, Sunday.at(21, 14)))
        assertEquals(0, GuideGrid.cellAt(cells, Sunday.at(12)))
        assertEquals(cells.lastIndex, GuideGrid.cellAt(cells, Sunday.at(23)))
        assertEquals(-1, GuideGrid.cellAt(emptyList(), Sunday.at(18)))
    }

    @Test
    fun `left and right go to the start of the cell before or after`() {
        val onGame = GuideFocus(row = 2, time = Sunday.at(19, 45))
        assertEquals(GuideFocus(2, Sunday.at(17, 30)), GuideGrid.left(cells, onGame))
        assertEquals(GuideFocus(2, Sunday.at(21, 15)), GuideGrid.right(cells, onGame))
    }

    @Test
    fun `left stops at a row's first cell, and right at its last`() {
        assertNull(GuideGrid.left(cells, GuideFocus(0, Sunday.at(17, 45))))
        assertNull(GuideGrid.right(cells, GuideFocus(0, Sunday.at(22, 15))))
        assertNull(GuideGrid.left(emptyList(), GuideFocus(0, Sunday.at(18))))
        assertNull(GuideGrid.right(emptyList(), GuideFocus(0, Sunday.at(18))))
    }

    @Test
    fun `up and down keep the moment, and stop at the first and last rows`() {
        val focus = GuideFocus(row = 1, time = Sunday.at(18, 40))
        assertEquals(GuideFocus(0, Sunday.at(18, 40)), GuideGrid.vertical(focus, -1, rows = 3))
        assertEquals(GuideFocus(2, Sunday.at(18, 40)), GuideGrid.vertical(focus, 1, rows = 3))
        assertNull(GuideGrid.vertical(GuideFocus(0, Sunday.at(18)), -1, rows = 3))
        assertNull(GuideGrid.vertical(GuideFocus(2, Sunday.at(18)), 1, rows = 3))
    }

    // The visible part

    private val twoHours: Duration = Duration.ofHours(2)

    @Test
    fun `the view stays put while the focused cell starts inside it`() {
        val cell = GuideCell(Sunday.at(18, 30), Sunday.at(19), null)
        assertEquals(Sunday.at(17, 30), GuideGrid.view(Sunday.at(17, 30), twoHours, cell, Sunday.at(17, 30), utc))
    }

    @Test
    fun `a cell starting in the view's last half hour, or after it, moves the view on`() {
        val inLastHalfHour = GuideCell(Sunday.at(19, 10), Sunday.at(20), null)
        assertEquals(Sunday.at(18, 30), GuideGrid.view(Sunday.at(17, 30), twoHours, inLastHalfHour, Sunday.at(17, 30), utc))
        val wayAfter = GuideCell(Sunday.at(21, 15), Sunday.at(22), null)
        assertEquals(Sunday.at(20, 30), GuideGrid.view(Sunday.at(17, 30), twoHours, wayAfter, Sunday.at(17, 30), utc))
    }

    @Test
    fun `a cell starting before the view brings it back, but not before the grid's start`() {
        val cell = GuideCell(Sunday.at(18, 10), Sunday.at(19), null)
        assertEquals(Sunday.at(18), GuideGrid.view(Sunday.at(19), twoHours, cell, Sunday.at(17, 30), utc))
        val first = GuideCell(Sunday.at(17, 30), Sunday.at(18), null)
        assertEquals(Sunday.at(17, 30), GuideGrid.view(Sunday.at(18, 30), twoHours, first, Sunday.at(17, 30), utc))
        // A grid that started at 18:00, after its half hour of 17:30 had passed.
        val early = GuideCell(Sunday.at(17, 40), Sunday.at(18, 10), null)
        assertEquals(Sunday.at(18), GuideGrid.view(Sunday.at(19), twoHours, early, Sunday.at(18), utc))
    }

    // Paging and jumps

    @Test
    fun `a page moves several rows and stops at the ends`() {
        val focus = GuideFocus(3, Sunday.at(18))
        assertEquals(GuideFocus(9, Sunday.at(18)), GuideGrid.page(focus, 6, 20))
        assertEquals(GuideFocus(0, Sunday.at(18)), GuideGrid.page(focus, -6, 20))
        assertEquals(GuideFocus(4, Sunday.at(18)), GuideGrid.page(focus, 6, 5))
        assertNull(GuideGrid.page(GuideFocus(0, Sunday.at(18)), -6, 20))
        assertNull(GuideGrid.page(focus, 6, 0))
    }

    @Test
    fun `fast-forward and rewind land on the cell an hour away, inside the grid`() {
        val from = Sunday.at(17)
        val to = Sunday.at(23)
        val cells = GuideGrid.cells(listOf(Sunday.pregame, Sunday.game, Sunday.highlights), from, to, utc)
        val hour = Duration.ofHours(1)
        val onPregame = GuideFocus(2, Sunday.at(17, 30))
        // 18:30 is in the game, so the focus goes to the game's start.
        assertEquals(GuideFocus(2, Sunday.at(18)), GuideGrid.jump(cells, onPregame, hour, from, to))
        // Back from the highlights to the game.
        assertEquals(GuideFocus(2, Sunday.at(18)), GuideGrid.jump(cells, GuideFocus(2, Sunday.at(21, 15)), hour.negated(), from, to))
        // An hour before the grid starts is its first cell, already focused.
        assertNull(GuideGrid.jump(cells, onPregame, hour.negated(), from, to))
        // Far past the end is the last cell.
        assertEquals(cells.last().start, GuideGrid.jump(cells, onPregame, Duration.ofHours(30), from, to)?.time)
        assertNull(GuideGrid.jump(emptyList(), onPregame, hour, from, to))
    }
}
