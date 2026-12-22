package com.buddyhug.couchside.core.guide

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A show the provider may have kept. [serverStart] is its start as the server writes it in its
 * own time zone, such as "2026-12-13 16:15:00", which is the clock its archive links use.
 */
data class CatchupShow(val program: GuideProgram, val serverStart: String?, val hasArchive: Boolean)

/** Watching shows that already aired, from a provider's archive (Xtream "timeshift"). */
object Catchup {
    private val stampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")
    private val serverTime = Regex("""(\d{4}-\d{2}-\d{2})[ T](\d{2}):(\d{2}).*""")

    /**
     * The shows of [shows] that can be played at [now], newest first: started, kept by the
     * server, and no older than its [days] of archive. A show still on is in, to start over.
     */
    fun playable(shows: List<CatchupShow>, now: Instant, days: Int): List<CatchupShow> {
        val oldest = now.minus(Duration.ofDays(days.toLong()))
        return shows
            .filter { it.hasArchive && it.program.start < now && it.program.start >= oldest }
            .distinctBy { it.program.start }
            .sortedByDescending { it.program.start }
    }

    /**
     * The start an archive link asks for, "yyyy-MM-dd:HH-mm" on the server's clock: from the
     * server's own text when it sent one, else worked out in [serverZone].
     */
    fun stamp(show: CatchupShow, serverZone: ZoneId): String {
        show.serverStart?.let { text ->
            serverTime.matchEntire(text.trim())?.let { m ->
                val (date, hour, minute) = m.destructured
                return "$date:$hour-$minute"
            }
        }
        return stampFormat.format(show.program.start.atZone(serverZone))
    }

    /** How many minutes to ask for: the whole show, and a little over, since shows run late. */
    fun minutes(program: GuideProgram): Int =
        (Duration.between(program.start, program.end).toMinutes() + PADDING_MINUTES).toInt()

    private const val PADDING_MINUTES = 5L
}
