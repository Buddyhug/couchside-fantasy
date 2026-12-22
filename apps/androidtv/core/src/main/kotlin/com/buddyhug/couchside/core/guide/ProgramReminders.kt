package com.buddyhug.couchside.core.guide

import java.time.Instant
import kotlinx.serialization.Serializable

/** A show to be told about when it starts. Times are in epoch seconds. */
@Serializable
data class ProgramReminder(
    val sourceId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val start: Long,
    val end: Long,
) {
    fun sameShow(other: ProgramReminder) = sourceId == other.sourceId && channelId == other.channelId && start == other.start
}

object ProgramReminders {
    /** How long before the start a reminder comes up. */
    const val LEAD_SECONDS = 60L

    /** The most kept, dropping the ones furthest off. */
    private const val MOST = 50

    fun isSet(reminders: List<ProgramReminder>, reminder: ProgramReminder) = reminders.any { it.sameShow(reminder) }

    /** [reminder] set, or taken off if it was set. */
    fun toggle(reminders: List<ProgramReminder>, reminder: ProgramReminder): List<ProgramReminder> =
        if (isSet(reminders, reminder)) {
            reminders.filterNot { it.sameShow(reminder) }
        } else {
            (reminders + reminder).sortedBy { it.start }.take(MOST)
        }

    /** The first reminder to bring up at [now]: its show is about to start, or is on. */
    fun due(reminders: List<ProgramReminder>, now: Instant): ProgramReminder? =
        reminders.filter { it.start - LEAD_SECONDS <= now.epochSecond && now.epochSecond < it.end }.minByOrNull { it.start }

    /** Without the shows that are over. */
    fun prune(reminders: List<ProgramReminder>, now: Instant): List<ProgramReminder> = reminders.filter { it.end > now.epochSecond }
}
