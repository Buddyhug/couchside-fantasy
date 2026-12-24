package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.SourceConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** How often the sources' lists are asked for again while Couchside is closed. */
enum class RefreshEvery(val key: String, val label: String, private val hours: Long?) {
    OFF("off", "Off", null),
    THREE_HOURS("3h", "Every 3 hours", 3),
    SIX_HOURS("6h", "Every 6 hours", 6),
    OVERNIGHT("overnight", "Overnight", null),
    ;

    /** The next one, for a Settings row that steps through them. */
    fun next(): RefreshEvery = entries[(ordinal + 1) % entries.size]

    /** When to refresh next, counted from [now]. Overnight is 4 in the morning where the TV is. Null when it's off. */
    fun nextRun(now: Instant, zone: ZoneId): Instant? = when {
        hours != null -> now.plus(Duration.ofHours(hours))
        this == OFF -> null
        else -> {
            // Not one that's about to come: a run at a minute to four would be followed by another at four.
            val from = now.plus(Duration.ofHours(1)).atZone(zone)
            val tonight = from.toLocalDate().atTime(NIGHT).atZone(zone)
            (if (tonight.isBefore(from)) from.toLocalDate().plusDays(1).atTime(NIGHT).atZone(zone) else tonight).toInstant()
        }
    }

    companion object {
        private val NIGHT = LocalTime.of(4, 0)

        /** The one saved as [key], or every 6 hours. */
        fun fromKey(key: String?): RefreshEvery = entries.firstOrNull { it.key == key } ?: SIX_HOURS
    }
}

/**
 * Asks Xtream sources again for what's kept of them in [files], so the app opens on lists that are
 * hours old at most. It asks for the categories, for all the channels (a folder that was never
 * opened shows out of those), and for the lists that have been opened before, the oldest first: when
 * Android ends it early, the next run goes on with the rest. Titles' details aren't asked for.
 *
 * One request at a time, with a [pause] between them, so a provider doesn't take it for a flood.
 */
class ListRefresh(
    private val files: XtreamFiles,
    private val client: (SourceConfig) -> XtreamClient,
    private val pause: Duration = Duration.ofMillis(250),
    private val now: () -> Instant = Instant::now,
) {
    /** One list to ask for, and when what's kept of it came. */
    private class Task(val at: Instant, val ask: suspend () -> Unit)

    /** Refreshes [sources], those with an Xtream login. Returns how many lists came. */
    suspend fun run(sources: List<SourceConfig>): Int {
        var came = 0
        for (source in sources) if (source.xtream != null) came += refresh(source)
        return came
    }

    private suspend fun refresh(source: SourceConfig): Int {
        val client = client(source)
        val turn = Turn()
        val folders = turn.ask { categories(source, XtreamFileKind.CHANNEL_CATEGORIES) { client.liveCategories() } }
        val movies = turn.ask { categories(source, XtreamFileKind.MOVIE_CATEGORIES) { client.vodCategories() } }
        val shows = turn.ask { categories(source, XtreamFileKind.SHOW_CATEGORIES) { client.seriesCategories() } }
        if (!isNew(files.cameAt(XtreamFileKind.CHANNELS, source.id))) {
            turn.ask { keep(source, XtreamFileKind.CHANNELS, null, client.liveStreams()) }
        }
        val tasks = ArrayList<Task>()
        tasks.addKept(source, XtreamFileKind.CHANNELS, folders.orEmpty().map { it.id }, client::liveStreams)
        tasks.addKept(source, XtreamFileKind.MOVIES, movies.orEmpty().map { it.id } + null, client::vodStreams)
        tasks.addKept(source, XtreamFileKind.SHOWS, shows.orEmpty().map { it.id } + null, client::series)
        for (task in tasks.sortedBy { it.at }) turn.ask { task.ask() }
        return turn.came
    }

    private fun <T : Any> MutableList<Task>.addKept(
        source: SourceConfig,
        kind: XtreamFileKind<T>,
        parts: List<String?>,
        ask: suspend (String?) -> List<T>,
    ) {
        for (part in parts.distinct()) {
            val at = files.cameAt(kind, source.id, part) ?: continue
            if (!isNew(at)) add(Task(at) { keep(source, kind, part, ask(part)) })
        }
    }

    private suspend fun categories(
        source: SourceConfig,
        kind: XtreamFileKind<XtreamCategory>,
        ask: suspend () -> List<XtreamCategory>,
    ): List<XtreamCategory> = ask().also { keep(source, kind, null, it) }

    /** Keeps what came. An empty answer doesn't take the place of a full one: nobody is there to ask again. */
    private fun <T : Any> keep(source: SourceConfig, kind: XtreamFileKind<T>, part: String?, rows: List<T>) {
        if (rows.isEmpty() && !files.read(kind, source.id, part)?.value.isNullOrEmpty()) return
        files.write(kind, source.id, part, rows, source.xtream?.password)
    }

    /** Whether it came so lately, as while the app was open, that it isn't worth asking for. */
    private fun isNew(at: Instant?): Boolean = at != null && Duration.between(at, now()).let { !it.isNegative && it < NEW }

    /** A source's requests, until it turns the login away or keeps failing. */
    private inner class Turn {
        var came = 0
            private set
        private var asked = false
        private var failed = 0

        suspend fun <V> ask(load: suspend () -> V): V? {
            if (failed >= MOST_FAILURES) return null
            if (asked) delay(pause.toMillis())
            asked = true
            return try {
                load().also {
                    came += 1
                    failed = 0
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: XtreamException.LoginRejected) {
                failed = MOST_FAILURES
                null
            } catch (e: Exception) {
                failed += 1
                null
            }
        }
    }

    private companion object {
        val NEW: Duration = Duration.ofHours(1)

        /** How many requests in a row can fail before the source is left alone until the next run. */
        const val MOST_FAILURES = 3
    }
}
