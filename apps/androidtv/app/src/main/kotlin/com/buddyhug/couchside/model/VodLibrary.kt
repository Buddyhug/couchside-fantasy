package com.buddyhug.couchside.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.ReloadGate
import com.buddyhug.couchside.core.Shelf
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.TimedLoads
import com.buddyhug.couchside.core.UpdateStatus
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.xtream.CastParser
import com.buddyhug.couchside.core.xtream.TitleText
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** What a hero shows for one kind of title: up to ten of them, and the category they're from. */
class TopTen(val category: String, val items: List<PosterItem>) {
    fun isSameAs(other: TopTen): Boolean =
        category == other.category && items.size == other.items.size && items.indices.all { items[it].isSameAs(other.items[it]) }

    companion object {
        val NONE = TopTen("", emptyList())

        private const val MOST = 10

        /** The top ten out of what's in [category]. */
        fun of(category: XtreamCategory, posters: List<PosterItem>) =
            TopTen(category.label, VodPicks.top(posters, VodPicks.isRanked(category), MOST, PosterItem::title, PosterItem::rating))
    }
}

/**
 * The movies and shows on the Xtream sources: categories, each one's titles as posters, and titles'
 * details. A list is asked for once, however many parts of a screen want it, and leaving a tab
 * doesn't throw away what was on its way. It's all kept on the Shield too ([XtreamShelves]), so a
 * page opens on what the source sent last, and [changes] when the source has something newer. A
 * category can have thousands of titles, so their posters are made once and off the main thread.
 * Use it from the main thread.
 */
internal class VodLibrary(
    scope: CoroutineScope,
    shelves: XtreamShelves,
    gate: ReloadGate,
    updates: UpdateStatus,
    private val client: (SourceConfig) -> XtreamClient,
) {
    /** A null [categoryId] is every title the source has. */
    private data class ListKey(val kind: VodKind, val sourceId: String, val categoryId: String?)

    private data class TopKey(val kind: VodKind, val sourceId: String, val filter: ChannelFilter)

    /** Counts what newer answers took the place of. A screen that reads it looks again when one does. */
    var changes: Int by mutableIntStateOf(0)
        private set

    private val categories = TimedLoads<Pair<VodKind, String>, List<XtreamCategory>>(
        scope,
        KEEP,
        shelf = shelves.shelf(
            place = { (kind, sourceId) ->
                XtreamPlace(if (kind == VodKind.MOVIES) XtreamFileKind.MOVIE_CATEGORIES else XtreamFileKind.SHOW_CATEGORIES, sourceId, null)
            },
            rows = { it },
            result = { _, rows -> rows },
        ),
        gate = gate,
        status = updates,
        label = "movies & shows",
        onReplaced = { changes += 1 },
    )

    private val lists = TimedLoads<ListKey, List<PosterItem>>(
        scope,
        KEEP,
        most = MOST_LISTS,
        shelf = ListShelf(
            movies = shelves.shelf(
                place = { XtreamPlace(XtreamFileKind.MOVIES, it.sourceId, it.categoryId) },
                rows = { posters -> posters.mapNotNull { (it as? PosterItem.Movie)?.movie } },
                result = { key, rows -> moviePosters(key.sourceId, rows) },
            ),
            shows = shelves.shelf(
                place = { XtreamPlace(XtreamFileKind.SHOWS, it.sourceId, it.categoryId) },
                rows = { posters -> posters.mapNotNull { (it as? PosterItem.Show)?.show } },
                result = { key, rows -> showPosters(key.sourceId, rows) },
            ),
        ),
        gate = gate,
        status = updates,
        label = "movies & shows",
        same = { a, b -> a.size == b.size && a.indices.all { a[it].isSameAs(b[it]) } },
        onReplaced = { changes += 1 },
    )

    private val movies = TimedLoads<Pair<String, Int>, XtreamVodInfo>(
        scope,
        KEEP,
        most = MOST_DETAILS,
        shelf = shelves.shelf(
            place = { (sourceId, id) -> XtreamPlace(XtreamFileKind.MOVIE_DETAILS, sourceId, id.toString()) },
            rows = { listOf(it) },
            result = { _, rows -> rows.singleOrNull() },
        ),
        gate = gate,
        onReplaced = { changes += 1 },
    )

    private val shows = TimedLoads<Pair<String, Int>, XtreamSeriesInfo>(
        scope,
        KEEP,
        most = MOST_DETAILS,
        shelf = shelves.shelf(
            place = { (sourceId, id) -> XtreamPlace(XtreamFileKind.SHOW_DETAILS, sourceId, id.toString()) },
            rows = { listOf(it) },
            result = { _, rows -> rows.singleOrNull() },
        ),
        gate = gate,
        onReplaced = { changes += 1 },
    )

    /** The top tens worked out last, to show at once on the way back to a tab. */
    private val tops = HashMap<TopKey, TopTen>()

    /** Movies and shows are lists of different things, on a shelf each. */
    private class ListShelf(private val movies: Shelf<ListKey, List<PosterItem>>, private val shows: Shelf<ListKey, List<PosterItem>>) :
        Shelf<ListKey, List<PosterItem>> {
        private fun of(key: ListKey) = if (key.kind == VodKind.MOVIES) movies else shows

        override suspend fun read(key: ListKey) = of(key).read(key)

        override suspend fun readNewer(key: ListKey, after: java.time.Instant) = of(key).readNewer(key, after)

        override suspend fun write(key: ListKey, value: List<PosterItem>) = of(key).write(key, value)

        override suspend fun renew(key: ListKey) = of(key).renew(key)
    }

    /** Starts with what was read while the app opened. */
    fun startWith(first: FirstLists) {
        for (titles in first.titles) {
            categories.put(titles.kind to titles.sourceId, titles.categories)
            lists.put(ListKey(titles.kind, titles.sourceId, titles.category.id), titles.posters)
            tops[TopKey(titles.kind, titles.sourceId, first.filter)] = titles.top
        }
        first.movie?.let { movies.put(it.sourceId to it.id, it.details) }
    }

    /** A page of shelves takes turns, so channels and pictures from the same server don't wait behind all of it. */
    private val turns = Semaphore(LISTS_AT_ONCE)

    private suspend fun moviePosters(sourceId: String, movies: List<XtreamVodStream>): List<PosterItem> =
        withContext(Dispatchers.Default) { PosterItem.movies(sourceId, movies, Instant.now()) }

    private suspend fun showPosters(sourceId: String, shows: List<XtreamSeries>): List<PosterItem> =
        withContext(Dispatchers.Default) { PosterItem.shows(sourceId, shows, Instant.now()) }

    suspend fun categories(kind: VodKind, source: SourceConfig): List<XtreamCategory> = categories.get(kind to source.id) {
        when (kind) {
            VodKind.MOVIES -> client(source).vodCategories()
            VodKind.SHOWS -> client(source).seriesCategories()
        }
    }

    /** The categories that are here already, to show at once on the way back from a title. */
    fun cachedCategories(kind: VodKind, source: SourceConfig): List<XtreamCategory>? = categories.cached(kind to source.id)

    /**
     * A category's titles, in the source's order, or every title the source has for a null [categoryId]. A
     * show among all of them comes without its plot and director ([XtreamClient.series]).
     */
    suspend fun posters(kind: VodKind, source: SourceConfig, categoryId: String?): List<PosterItem> =
        lists.get(ListKey(kind, source.id, categoryId)) {
            turns.withPermit {
                when (kind) {
                    VodKind.MOVIES -> moviePosters(source.id, client(source).vodStreams(categoryId))
                    VodKind.SHOWS -> showPosters(source.id, client(source).series(categoryId))
                }
            }
        }

    fun cachedPosters(kind: VodKind, source: SourceConfig, categoryId: String): List<PosterItem>? =
        lists.cached(ListKey(kind, source.id, categoryId))

    /** The lists of [kind] on a source that are loaded so far. A title can be in more than one, and there can be tens of thousands. */
    fun loaded(kind: VodKind, sourceId: String): List<List<PosterItem>> = lists.allCached { it.kind == kind && it.sourceId == sourceId }

    /**
     * The top ten of [kind] on [source] ([VodPicks]), out of a category that [filter] shows. Empty
     * when there's none. It's the one from before for as long as it says the same, so nothing that
     * shows it changes.
     */
    suspend fun topTen(kind: VodKind, source: SourceConfig, filter: ChannelFilter): TopTen {
        val all = categories(kind, source)
        val category = withContext(Dispatchers.Default) { VodPicks.topCategory(all, filter) }
        val top = if (category == null) {
            TopTen.NONE
        } else {
            val posters = posters(kind, source, category.id)
            withContext(Dispatchers.Default) { TopTen.of(category, posters) }
        }
        val key = TopKey(kind, source.id, filter)
        return tops[key]?.takeIf { it.isSameAs(top) } ?: top.also { tops[key] = it }
    }

    fun cachedTopTen(kind: VodKind, source: SourceConfig, filter: ChannelFilter): TopTen? = tops[TopKey(kind, source.id, filter)]

    suspend fun movie(source: SourceConfig, id: Int): XtreamVodInfo = movies.get(source.id to id) { client(source).vodInfo(id) }

    fun cachedMovie(source: SourceConfig, id: Int): XtreamVodInfo? = movies.cached(source.id to id)

    /** A movie's details as the source sent them last, from the Shield. The source isn't asked. */
    suspend fun keptMovie(source: SourceConfig, id: Int): XtreamVodInfo? = movies.kept(source.id to id)

    suspend fun show(source: SourceConfig, id: Int): XtreamSeriesInfo = shows.get(source.id to id) { client(source).seriesInfo(id) }

    fun cachedShow(source: SourceConfig, id: Int): XtreamSeriesInfo? = shows.cached(source.id to id)

    /** A show's details as the source sent them last, from the Shield. The source isn't asked. */
    suspend fun keptShow(source: SourceConfig, id: Int): XtreamSeriesInfo? = shows.kept(source.id to id)

    /**
     * The titles loaded so far with [actor] in them: the source's cast has the name, or the title
     * is one of [credits] (as [TitleText.plain] leaves it, in lower case). It reads every one, off
     * the main thread.
     */
    suspend fun withActor(actor: String, credits: Set<String>, sources: List<SourceConfig>): List<PosterItem> {
        val ids = sources.mapTo(HashSet()) { it.id }
        val titles = lists.allCached { it.sourceId in ids }
        val movieCasts = movies.cachedByKey().mapValues { it.value.cast }
        val showCasts = shows.cachedByKey().mapValues { it.value.cast }
        return withContext(Dispatchers.Default) {
            titles.asSequence().flatten()
                .filter { item ->
                    val key = item.sourceId to item.id
                    val cast = when (item) {
                        is PosterItem.Movie -> CastParser.matches(movieCasts[key], actor)
                        is PosterItem.Show -> CastParser.matches(item.show.cast, actor) || CastParser.matches(showCasts[key], actor)
                    }
                    cast || (credits.isNotEmpty() && TitleText.plain(item.name).lowercase() in credits)
                }
                .distinctBy { Triple(it is PosterItem.Movie, it.sourceId, it.id) }
                .toList()
        }
    }

    /** Takes up the lists that were asked for while the app was closed ([TimedLoads.takeNewer]). */
    suspend fun takeNewer() {
        categories.takeNewer()
        lists.takeNewer()
    }

    fun forget(sourceId: String) {
        categories.forget { it.second == sourceId }
        lists.forget { it.sourceId == sourceId }
        tops.keys.removeAll { it.sourceId == sourceId }
        movies.forget { it.first == sourceId }
        shows.forget { it.first == sourceId }
    }

    /** Lets go of each source's whole library, tens of thousands of titles. It's read back off the Shield when it's asked for. */
    fun forgetWholes() = lists.forget { it.categoryId == null }

    fun trim() {
        lists.trim(0) { it.categoryId == null }
        lists.trim(2)
        movies.trim(2)
        shows.trim(2)
        tops.clear()
    }

    fun clear() {
        categories.forget { true }
        lists.forget { true }
        tops.clear()
        movies.forget { true }
        shows.forget { true }
    }

    private companion object {
        /** How long before a source is asked again. It adds titles about once a day. */
        val KEEP: Duration = Duration.ofHours(12)

        const val LISTS_AT_ONCE = 3

        /** Categories kept, the ones opened last. Both tabs' shelves are twelve of them. */
        const val MOST_LISTS = 40
        const val MOST_DETAILS = 80
    }
}
