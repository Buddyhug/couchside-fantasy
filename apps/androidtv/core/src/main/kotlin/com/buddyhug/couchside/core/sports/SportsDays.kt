package com.buddyhug.couchside.core.sports

import java.time.Instant
import java.time.ZoneId

/** The days the Sports tab can show. Today's games come live; the others are read when picked. */
enum class SportsDay(val label: String, private val offset: Long) {
    Yesterday("Yesterday", -1),
    Today("Today", 0),
    Tomorrow("Tomorrow", 1),
    ;

    /** The day's date on this TV at [now], as `GET /sports/day` takes it: "2026-12-20". */
    fun date(now: Instant, zone: ZoneId): String = now.atZone(zone).toLocalDate().plusDays(offset).toString()
}

/** Every game of a day in one list: on now, then to come, then over, a followed team's first in each. */
fun SportsView.all(): List<SportsRow> = (listOfNotNull(spotlight) + live + upcoming + finals).sortedBy { if (it.game.isOn) 0 else if (it.game.isDone) 2 else 1 }
