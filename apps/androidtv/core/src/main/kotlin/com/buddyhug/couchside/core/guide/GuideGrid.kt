package com.buddyhug.couchside.core.guide

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * One block in a channel's row of the guide grid: a program, or a stretch
 * the guide says nothing about, when [program] is null.
 */
data class GuideCell(val start: Instant, val end: Instant, val program: GuideProgram?)

/** Where the guide grid's focus is: a channel's row, and the moment in it that the focused cell covers. */
data class GuideFocus(val row: Int, val time: Instant)

/**
 * The guide grid's layout and moves, apart from drawing them: which
 * program fills which part of a channel's row, where the D-pad goes from
 * a cell, and which part of the timeline the screen shows.
 *
 * The grid runs from the half hour that's on now to [HOURS] later. Each
 * row is cut into cells that leave no gaps, so the D-pad always has
 * somewhere to go, even on a channel without a guide. Moving left or
 * right sets the focus's moment to the new cell's start; moving up or
 * down keeps it, so the focus doesn't drift sideways past short programs.
 */
object GuideGrid {
    /** The ruler's step, and the longest a stretch without a program gets before it's split. */
    val SLOT: Duration = Duration.ofMinutes(30)

    /** How far ahead the grid goes, in hours. */
    const val HOURS = 12L

    /**
     * The shortest a stretch without a program gets. Guides often leave a
     * minute or two between programs, which would otherwise be a sliver the
     * focus could land on.
     */
    val SHORT: Duration = Duration.ofMinutes(10)

    /** The start of the half hour that [time] falls in, on [zone]'s clock. */
    fun slotStart(time: Instant, zone: ZoneId): Instant {
        val local = ZonedDateTime.ofInstant(time, zone).truncatedTo(ChronoUnit.MINUTES)
        return local.withMinute(local.minute - local.minute % 30).toInstant()
    }

    /**
     * A channel's [programs] from [from] to [to], as cells that cover the
     * span with no gaps or overlaps. When programs overlap, the one that
     * started last is on, as in [NowNext], and an earlier one that outlasts
     * it comes back once it ends. A stretch without a program is split at
     * the half hours on [zone]'s clock. One shorter than [SHORT] goes to the
     * program before it, or at the start, to the program after it, so a
     * program's cell can run a little past the program.
     */
    fun cells(programs: List<GuideProgram>, from: Instant, to: Instant, zone: ZoneId): List<GuideCell> {
        if (from >= to) return emptyList()
        val shown = programs.filter { it.start < it.end && it.end > from && it.start < to }.sortedBy { it.start }
        val cuts = sortedSetOf(from, to)
        for (program in shown) {
            if (program.start > from) cuts += program.start
            if (program.end < to) cuts += program.end
        }
        val merged = ArrayList<GuideCell>()
        var start: Instant? = null
        for (cut in cuts) {
            val stretchStart = start
            start = cut
            if (stretchStart == null) continue
            // Nothing starts or ends inside the stretch, so what's on at its start is on throughout.
            val on = shown.lastOrNull { it.isOn(stretchStart) }
            val last = merged.lastOrNull()
            if (last != null && last.program == on) {
                merged[merged.lastIndex] = last.copy(end = cut)
            } else {
                merged += GuideCell(stretchStart, cut, on)
            }
        }
        // Merged, two stretches without a program are never side by side, so a
        // short one always has a program next to it to join.
        val kept = ArrayList<GuideCell>()
        var carried: Instant? = null
        for (cell in merged) {
            if (cell.program == null && merged.size > 1 && Duration.between(cell.start, cell.end) < SHORT) {
                val previous = kept.lastOrNull()
                if (previous != null) kept[kept.lastIndex] = previous.copy(end = cell.end) else carried = cell.start
                continue
            }
            kept += carried?.let { cell.copy(start = it) } ?: cell
            carried = null
        }
        return kept.flatMap { if (it.program == null) split(it, zone) else listOf(it) }
    }

    /**
     * A stretch without a program, cut at each half hour inside it, except
     * where that would leave a first or last piece shorter than [SHORT].
     */
    private fun split(cell: GuideCell, zone: ZoneId): List<GuideCell> {
        val pieces = ArrayList<GuideCell>()
        var start = cell.start
        var cut = slotStart(start, zone).plus(SLOT)
        if (Duration.between(start, cut) < SHORT) cut = cut.plus(SLOT)
        while (cut < cell.end && Duration.between(cut, cell.end) >= SHORT) {
            pieces += GuideCell(start, cut, null)
            start = cut
            cut = cut.plus(SLOT)
        }
        pieces += GuideCell(start, cell.end, null)
        return pieces
    }

    /**
     * The index of the cell that covers [time]: the first cell when [time]
     * comes before them all, and the last when it comes after. -1 when
     * there are no cells.
     */
    fun cellAt(cells: List<GuideCell>, time: Instant): Int {
        if (cells.isEmpty()) return -1
        val index = cells.indexOfFirst { time < it.end }
        return if (index < 0) cells.lastIndex else index
    }

    /** The focus after Left: on the cell before the focused one, or null on a row's first cell. */
    fun left(cells: List<GuideCell>, focus: GuideFocus): GuideFocus? {
        val index = cellAt(cells, focus.time)
        return if (index <= 0) null else focus.copy(time = cells[index - 1].start)
    }

    /** The focus after Right: on the cell after the focused one, or null on a row's last cell. */
    fun right(cells: List<GuideCell>, focus: GuideFocus): GuideFocus? {
        val index = cellAt(cells, focus.time)
        return if (index < 0 || index >= cells.lastIndex) null else focus.copy(time = cells[index + 1].start)
    }

    /**
     * The focus after Up, [by] -1, or Down, [by] 1: the same moment in the
     * row above or below, or null past the first or last of [rows].
     */
    fun vertical(focus: GuideFocus, by: Int, rows: Int): GuideFocus? {
        val row = focus.row + by
        return if (row !in 0 until rows) null else focus.copy(row = row)
    }

    /**
     * The focus after Channel Up/Down or a page key: [by] rows up (negative)
     * or down, stopping at the first or last of [rows], at the same moment.
     * Null when it's already there, so nothing moves.
     */
    fun page(focus: GuideFocus, by: Int, rows: Int): GuideFocus? {
        if (rows <= 0) return null
        val row = (focus.row + by).coerceIn(0, rows - 1)
        return if (row == focus.row) null else focus.copy(row = row)
    }

    /**
     * The focus after Fast-forward ([by] positive) or Rewind: the cell
     * [by] later or earlier in the same row, kept inside the grid, from
     * [from] to [to]. The focus's moment becomes that cell's start, as Left
     * and Right do. Null when it would stay on the same cell.
     */
    fun jump(cells: List<GuideCell>, focus: GuideFocus, by: Duration, from: Instant, to: Instant): GuideFocus? {
        if (cells.isEmpty() || from >= to) return null
        val target = focus.time.plus(by).coerceIn(from, to.minusMillis(1))
        val now = cellAt(cells, focus.time)
        val next = cellAt(cells, target)
        return if (next == now) null else focus.copy(time = cells[next].start)
    }

    /**
     * Where the visible part of the timeline, [span] long, starts once Left
     * or Right puts the focus on [cell], from where it started before,
     * [view]. It stays put while the cell starts inside it, short of its
     * last half hour; past that, it moves on so the cell starts a half hour
     * in. A cell that starts before it brings it back to the cell's half
     * hour. Never before [from], the grid's start.
     */
    fun view(view: Instant, span: Duration, cell: GuideCell, from: Instant, zone: ZoneId): Instant {
        val lastSlot = view.plus(span).minus(SLOT)
        val moved = when {
            cell.start < view -> slotStart(cell.start, zone)
            cell.start >= lastSlot -> slotStart(cell.start, zone).minus(SLOT)
            else -> view
        }
        return maxOf(from, moved)
    }
}
