package com.buddyhug.couchside.core.sports

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A day the Sports tab can show, [offset] days from today. Today's games come live; the others are read when picked. */
data class SportsDay(val offset: Int) {
    val isToday: Boolean get() = offset == 0

    /** The day's date on this TV at [now], as `GET /sports/day` takes it: "2026-12-20". */
    fun date(now: Instant, zone: ZoneId): String = now.atZone(zone).toLocalDate().plusDays(offset.toLong()).toString()

    /** "Yesterday", "Today", "Tomorrow", then "Wed 23". */
    fun label(now: Instant, zone: ZoneId): String = when (offset) {
        -1 -> "Yesterday"
        0 -> "Today"
        1 -> "Tomorrow"
        else -> SHORT.format(now.atZone(zone).toLocalDate().plusDays(offset.toLong()))
    }

    companion object {
        val Today = SportsDay(0)

        /** Yesterday to six days ahead: the bridge gives any day within a week. */
        val all: List<SportsDay> = (-1..6).map(::SportsDay)

        private val SHORT = DateTimeFormatter.ofPattern("EEE d", Locale.US)
    }
}

/** Every game of a day in one list: on now, then to come, then over, a followed team's first in each. */
fun SportsView.all(): List<SportsRow> = (listOfNotNull(spotlight) + live + upcoming + finals).sortedBy { if (it.game.isOn) 0 else if (it.game.isDone) 2 else 1 }
