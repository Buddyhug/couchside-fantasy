package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.xtream.CastParser
import com.buddyhug.couchside.core.xtream.TitleText
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

/** What a hero shows for one kind of title: up to ten of them, and the category they're from. */
class TopTen(val category: String, val items: List<PosterItem>) {
    companion object {
        val NONE = TopTen("", emptyList())
    }
}

/**
 * The movies and shows on the Xtream sources: categories, and each one's titles as posters. A
 * list is asked for once, however many parts of a screen want it, and leaving a tab doesn't throw
 * away what was on its way. A category can have thousands of titles, so their posters are made
 * once and off the main thread. Use it from the main thread.
 */
internal class VodLibrary(scope: CoroutineScope, private val client: (SourceConfig) -> XtreamClient) {
    /** A null [categoryId] is every title the source has. */
    private data class ListKey(val kind: VodKind, val sourceId: String, val categoryId: String?)

    private data class TopKey(val kind: VodKind, val sourceId: String, val filter: ChannelFilter)

    private val categories = TimedLoads<Pair<VodKind, String>, List<XtreamCategory>>(scope, KEEP)
    private val lists = TimedLoads<ListKey, List<PosterItem>>(scope, KEEP, most = MOST_LISTS)
    private val tops = TimedLoads<TopKey, TopTen>(scope, KEEP)
    private val movies = TimedLoads<Pair<String, Int>, XtreamVodInfo>(scope, KEEP, most = MOST_DETAILS)
    private val shows = TimedLoads<Pair<String, Int>, XtreamSeriesInfo>(scope, KEEP, most = MOST_DETAILS)

    /** A page of shelves takes turns, so channels and pictures from the same server don't wait behind all of it. */
    private val turns = Semaphore(LISTS_AT_ONCE)

    suspend fun categories(kind: VodKind, source: SourceConfig): List<XtreamCategory> = categories.get(kind to source.id) {
        when (kind) {
            VodKind.MOVIES -> client(source).vodCategories()
            VodKind.SHOWS -> client(source).seriesCategories()
        }
    }

    /** The categories already loaded, to show at once on the way back from a title. */
    fun cachedCategories(kind: VodKind, source: SourceConfig): List<XtreamCategory>? = categories.cached(kind to source.id)

    /** A category's titles, in the source's order, or every title the source has for a null [categoryId]. */
    suspend fun posters(kind: VodKind, source: SourceConfig, categoryId: String?): List<PosterItem> =
        lists.get(ListKey(kind, source.id, categoryId)) {
            turns.withPermit {
                when (kind) {
                    VodKind.MOVIES -> {
                        val movies = client(source).vodStreams(categoryId)
                        withContext(Dispatchers.Default) { PosterItem.movies(source.id, movies, Instant.now()) }
                    }
                    VodKind.SHOWS -> {
                        val shows = client(source).series(categoryId)
                        withContext(Dispatchers.Default) { PosterItem.shows(source.id, shows, Instant.now()) }
                    }
                }
            }
        }

    fun cachedPosters(kind: VodKind, source: SourceConfig, categoryId: String): List<PosterItem>? =
        lists.cached(ListKey(kind, source.id, categoryId))

    /** Every title of [kind] on a source that's loaded so far, once each. */
    fun loaded(kind: VodKind, sourceId: String): List<PosterItem> =
        lists.allCached { it.kind == kind && it.sourceId == sourceId }.flatten().distinctBy { it.id }

    /** The top ten of [kind] on [source] ([VodPicks]), out of a category that [filter] shows. Empty when there's none. */
    suspend fun topTen(kind: VodKind, source: SourceConfig, filter: ChannelFilter): TopTen = tops.get(TopKey(kind, source.id, filter)) {
        val all = categories(kind, source)
        val category = withContext(Dispatchers.Default) { VodPicks.topCategory(all, filter) } ?: return@get TopTen.NONE
        val posters = posters(kind, source, category.id)
        withContext(Dispatchers.Default) {
            TopTen(category.label, VodPicks.top(posters, VodPicks.isRanked(category), TOP, PosterItem::title, PosterItem::rating))
        }
    }

    fun cachedTopTen(kind: VodKind, source: SourceConfig, filter: ChannelFilter): TopTen? = tops.cached(TopKey(kind, source.id, filter))

    suspend fun movie(source: SourceConfig, id: Int): XtreamVodInfo = movies.get(source.id to id) { client(source).vodInfo(id) }

    fun cachedMovie(source: SourceConfig, id: Int): XtreamVodInfo? = movies.cached(source.id to id)

    suspend fun show(source: SourceConfig, id: Int): XtreamSeriesInfo = shows.get(source.id to id) { client(source).seriesInfo(id) }

    fun cachedShow(source: SourceConfig, id: Int): XtreamSeriesInfo? = shows.cached(source.id to id)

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

    fun forget(sourceId: String) {
        categories.forget { it.second == sourceId }
        lists.forget { it.sourceId == sourceId }
        tops.forget { it.sourceId == sourceId }
        movies.forget { it.first == sourceId }
        shows.forget { it.first == sourceId }
    }

    fun clear() {
        categories.forget { true }
        lists.forget { true }
        tops.forget { true }
        movies.forget { true }
        shows.forget { true }
    }

    private companion object {
        /** Long enough for an evening. A source adds titles about once a day. */
        val KEEP: Duration = Duration.ofHours(12)

        const val TOP = 10
        const val LISTS_AT_ONCE = 3

        /** Categories kept, the ones opened last. Both tabs' shelves are twelve of them. */
        const val MOST_LISTS = 40
        const val MOST_DETAILS = 80
    }
}
