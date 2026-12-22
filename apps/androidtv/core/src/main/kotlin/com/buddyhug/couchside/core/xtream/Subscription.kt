package com.buddyhug.couchside.core.xtream

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The words for when an Xtream subscription runs out. */
object Subscription {
    private val date = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    fun describe(account: XtreamAccount, now: Instant, zone: ZoneId): String {
        val trial = if (account.isTrial) " (trial)" else ""
        val end = account.expiresAt ?: return "No end date$trial"
        val endDay = end.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), endDay)
        val left = when {
            end <= now -> "ended"
            days == 0L -> "today"
            days == 1L -> "tomorrow"
            else -> "in $days days"
        }
        return "${date.format(endDay)}, $left$trial"
    }
}
