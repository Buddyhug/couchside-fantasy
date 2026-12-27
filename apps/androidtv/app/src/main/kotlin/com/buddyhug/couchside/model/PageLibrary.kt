package com.buddyhug.couchside.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.profile.NameWords
import com.buddyhug.couchside.core.profile.SpanishService
import com.buddyhug.couchside.core.profile.TopicRows
import com.buddyhug.couchside.core.sports.TeamFeed
import com.buddyhug.couchside.core.vod.SpanishTitles
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.core.xtream.XtreamCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** A page's row of titles and live channels out of everything a source has. */
internal data class PageRow(
    val key: String,
    val title: String,
    val posters: List<PosterItem>,
    val channels: List<LiveChannel> = emptyList(),
) {
    /** The first of the [posters], for the row itself. See all has the rest. */
    val shown: List<PosterItem> = posters.take(SHOWN)

    private companion object {
        const val SHOWN = 20
    }
}

/** A page's banner for a team's games: its title, and what the bridge says (null while loading or when it can't be reached). */
internal data class PageBanner(val key: String, val title: String, val games: com.buddyhug.couchside.core.sports.TeamGames?, val problem: String? = null)

private fun bannerKey(team: BannerTeam) = "banner:${team.key}"

/** [page]'s banners until their games are read. */
internal fun waitingBanners(page: CustomPage): List<PageBanner> = page.banners.map { PageBanner(bannerKey(it), it.title(page.club), null, "Looking up the schedule…") }

/** The latest headlines and clips about one of a page's teams. [about] is the bridge's name for it. */
internal data class PageFeed(val about: String, val title: String, val items: List<TeamFeed.Item>)

/** A page's live folder: its first channels, and how many it has. */
internal data class PageFolder(val source: SourceConfig, val folder: SourceFolder, val channels: List<LiveChannel> = emptyList(), val size: Int = 0)

/** A page's movie or show category: its first titles, and how many it has. */
internal data class PageShelf(val kind: VodKind, val category: XtreamCategory, val posters: List<PosterItem>, val size: Int) {
    val key: String get() = "${kind.name}:${category.id}"
}

/**
 * What's on a page of the viewer's own, a part at a time, in the order it shows them. A part is null
 * until it's loaded, and changes when its source has something newer.
 */
@Stable
internal class PageContent {
    /** The banners for the teams the page follows. */
    var banners: List<PageBanner>? by mutableStateOf(null)

    /** The headlines and clips about those teams. */
    var feeds: List<PageFeed> by mutableStateOf(emptyList())

    /** The titles that turn in the hero. */
    var hero: List<PosterItem>? by mutableStateOf(null)

    /** The top ten movies, and shows. */
    var hot: List<PageRow>? by mutableStateOf(null)

    /** The rows picked by name. */
    var topics: List<PageRow>? by mutableStateOf(null)

    /** The first live folders, with channels. */
    var folders: List<PageFolder>? by mutableStateOf(null)

    /** The other live folders. */
    var moreFolders: List<PageFolder>? by mutableStateOf(null)
    var shelves: List<PageShelf>? by mutableStateOf(null)

    /** Whether everything that can be here is. */
    var settled: Boolean by mutableStateOf(false)

    /** Whether the source couldn't be asked for any of it. */
    var failed: Boolean by mutableStateOf(false)

    /** Every title in the categories that matched the page's words, by kind: the Spanish-language part of the library. */
    var matched: Map<VodKind, List<List<PosterItem>>> = emptyMap()

    /** What TMDB lists as Spanish-language, found in the library by name, by kind. */
    var spanishPicks: Map<VodKind, List<PosterItem>> = emptyMap()

    /** The lists that [topics] were picked from. */
    var pickedFrom: List<WeakReference<Any>> = emptyList()
}

/**
 * What the viewers' own pages show: the live folders of [LiveChannel] sources, the Spanish service's first and
 * whole on the Colombia page, and one Xtream source's movies and shows. Elsewhere it's the folders and categories
 * whose names have any of a page's words, the top tens, and for Colombia rows of titles and channels
 * picked by name out of everything there is. A page is kept, so the next visit starts with all of it.
 */
internal class PageLibrary(private val model: AppModel) {
    private data class Key(val sourceId: String, val live: List<String>, val homeId: String?, val page: CustomPage, val filter: ChannelFilter)

    private val pages = object : LinkedHashMap<Key, PageContent>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, PageContent>): Boolean = size > KEPT
    }

    /** What's here of [page]. [load] fills it. */
    fun content(source: SourceConfig, live: List<SourceConfig>, page: CustomPage): PageContent {
        val key = Key(source.id, live.map { it.id }, model.spanishHome?.id, page, model.channelFilter)
        return pages[key]?.takeIf { !it.failed } ?: PageContent().also { pages[key] = it }
    }

    fun forget(sourceId: String) {
        pages.keys.removeAll { it.sourceId == sourceId || sourceId in it.live }
    }

    fun clear() {
        pages.clear()
        wholes.clear()
    }

    /**
     * Fills [content], or brings it up to date. What the page opens on comes side by side, and after it
     * the rows picked by name, which take the source's whole library.
     */
    suspend fun load(source: SourceConfig, live: List<SourceConfig>, page: CustomPage, content: PageContent) {
        coroutineScope {
            val folders = async { loadFolders(live, page, content) }
            val shelves = async { loadShelves(source, page, content) }
            if (page.topics.isNotEmpty()) {
                launch { loadBanners(page, content) }
                launch { loadFeeds(page, content) }
            }
            val foldersCame = folders.await()
            content.failed = !shelves.await() && !foldersCame
        }
        // Spanish-language titles by TMDB, found in the library by name, whatever the categories are called.
        content.spanishPicks = coroutineScope {
            VodKind.entries.map { kind -> async { kind to model.spanishPicks(source, kind, ALL) } }.awaitAll().toMap()
        }
        content.matched = content.matched + content.spanishPicks.filterValues { it.isNotEmpty() }.mapValues { (kind, picks) ->
            content.matched[kind].orEmpty() + listOf(picks)
        }
        // No category matched the words: the page falls back to the whole library, so it is never bare.
        // A Spanish service's whole library belongs on the Colombia page anyway.
        if (isAllSpanish(source, page) || content.matched.values.all { lists -> lists.all { it.isEmpty() } }) {
            content.matched = coroutineScope {
                VodKind.entries.map { kind -> async { kind to listOf(wholeLibrary(kind, source)) } }.awaitAll().toMap()
            }
        }
        // What's hot, and the hero, come out of the page's own categories: a page of Spanish content never shows English top tens.
        content.hot = withContext(Dispatchers.Default) { hotOf(content) }
        // The hero turns through TMDB's popular Spanish titles when there are any, else the first matched categories.
        val popular = VodKind.entries.flatMap { content.spanishPicks[it].orEmpty().take(HERO / 2) }.take(HERO)
        if (popular.isNotEmpty()) content.hero = popular
        else if (content.shelves.isNullOrEmpty()) firstOf(content.hot)?.let { content.hero = it }
        loadTopics(source, live, page, content)
        if (content.hero == null) content.hero = firstOf(content.topics).orEmpty()
        content.settled = true
    }

    /** Whether everything [source] has belongs on [page]: the Colombia page, and the viewer's Spanish service. */
    private fun isAllSpanish(source: SourceConfig, page: CustomPage) = page.topics.isNotEmpty() && source.id == model.spanishHome?.id

    /** Every title of [kind] outside the adult categories. */
    private suspend fun wholeLibrary(kind: VodKind, source: SourceConfig): List<PosterItem> {
        val adult = orNull { model.vod.categories(kind, source) }.orEmpty().filter { ChannelFilter.isAdult(it.name) }.mapTo(HashSet()) { it.id }
        val all = orNull { model.vod.posters(kind, source, null) }.orEmpty()
        if (adult.isEmpty()) return all
        // The same list for the same library, so the rows picked from it are kept.
        wholes[all]?.let { return it }
        return withContext(Dispatchers.Default) { all.filter { it.categoryId !in adult } }.also { wholes[all] = it }
    }

    private val wholes = java.util.WeakHashMap<List<PosterItem>, List<PosterItem>>()

    private fun firstOf(rows: List<PageRow>?): List<PosterItem>? =
        rows.orEmpty().flatMap { it.posters.take(HERO / 2) }.take(HERO).ifEmpty { null }

    /** The best-rated titles of the matched categories, a row for movies and one for shows. */
    private fun hotOf(content: PageContent): List<PageRow> =
        VodKind.entries.mapNotNull { kind ->
            val picks = content.spanishPicks[kind].orEmpty()
            if (picks.isNotEmpty()) {
                PageRow("hot:${kind.name}", "Popular in Spanish · ${kind.label}", picks)
            } else {
                val all = content.matched[kind].orEmpty().flatten().distinctBy { it.id }
                val top = VodPicks.top(all, false, ALL, PosterItem::title, PosterItem::rating)
                if (top.isEmpty()) null else PageRow("hot:${kind.name}", "What's hot · ${kind.label}", top)
            }
        }

    /** False when no source's folders could be had. */
    private suspend fun loadFolders(live: List<SourceConfig>, page: CustomPage, content: PageContent): Boolean = coroutineScope {
        val all = live.map { source -> async { orNull { model.folders(source) } } }.awaitAll()
        val found = withContext(Dispatchers.Default) {
            live.zip(all) { source, folders ->
                val kept = if (isAllSpanish(source, page)) {
                    SpanishService.ordered(folders.orEmpty(), page) { it.name }
                } else {
                    folders.orEmpty().filter { page.matches(it.name) }
                }
                kept.map { PageFolder(source, it) }
            }.flatten()
        }
        val rows = found.take(FOLDER_ROWS)
            .map { row ->
                async {
                    val channels = orNull { model.channels(row.source, ChannelListContent.Folder(row.folder)) }?.channels(row.folder.id).orEmpty()
                    row.copy(channels = channels.take(ROW), size = channels.size)
                }
            }
            .awaitAll()
            .filter { it.channels.isNotEmpty() }
        content.folders = rows
        content.moreFolders = found.filter { more -> rows.none { it.source.id == more.source.id && it.folder.id == more.folder.id } }
        all.any { it != null }
    }

    /** False when the source's categories couldn't be had. */
    private suspend fun loadShelves(source: SourceConfig, page: CustomPage, content: PageContent): Boolean = coroutineScope {
        val all = VodKind.entries.map { kind -> async { orNull { model.vod.categories(kind, source) } } }.awaitAll()
        val found = withContext(Dispatchers.Default) {
            VodKind.entries.zip(all) { kind, categories ->
                val kept = if (isAllSpanish(source, page)) {
                    SpanishService.ordered(categories.orEmpty(), page) { it.name }.take(SHELVES / 2)
                } else {
                    categories.orEmpty().filter { page.matches(it.name) }
                }
                kept.map { kind to it }
            }.flatten()
        }
        // The categories that matched are the Spanish part of the library: every title in them feeds the hot and named rows.
        val lists = found.take(MATCHED).map { (kind, category) -> async { orNull { model.vod.posters(kind, source, category.id) }.orEmpty() } }
        val shown = found.take(SHELVES)
        // The first ones are all the hero needs.
        val hero = ArrayList<PosterItem>()
        for (list in lists) if (hero.size < HERO) hero += list.await().take(HERO_EACH)
        if (hero.isNotEmpty()) content.hero = hero.take(HERO)
        val loaded = lists.awaitAll()
        content.matched = found.take(MATCHED).zip(loaded) { (kind, _), posters -> kind to posters }
            .groupBy({ it.first }, { it.second })
        content.shelves = shown.zip(loaded) { (kind, category), posters -> PageShelf(kind, category, posters.take(ROW), posters.size) }
            .filter { it.posters.isNotEmpty() }
        all.any { it != null }
    }

    /** The games of the page's teams. Read again on every visit: a game can go live. */
    private suspend fun loadBanners(page: CustomPage, content: PageContent) = coroutineScope {
        content.banners = page.banners
            .map { team -> async { model.teamGames(team, page.club).let { PageBanner(bannerKey(team), team.title(page.club), it.games, it.problem) } } }
            .awaitAll()
    }

    /** What's new about the page's teams. One that can't be read keeps what it had from the last visit. */
    private suspend fun loadFeeds(page: CustomPage, content: PageContent) = coroutineScope {
        val before = content.feeds
        content.feeds = page.banners
            .mapNotNull { team -> TeamFeed.aboutOf(team)?.let { about -> async { about to model.teamFeed(about) } } }
            .awaitAll()
            .mapNotNull { (about, feed) ->
                if (feed == null) before.firstOrNull { it.about == about } else PageFeed(about, if (about == "rios") "Richard Ríos" else "Selección Colombia", feed.items)
            }
            .filter { it.items.isNotEmpty() }
    }

    /**
     * The rows picked by name: out of the page's own titles, and for the names only Spanish shows have, out
     * of every source's shows.
     */
    private suspend fun loadTopics(source: SourceConfig, live: List<SourceConfig>, page: CustomPage, content: PageContent) {
        val topics = page.topics
        if (topics.isEmpty()) {
            content.topics = emptyList()
            return
        }
        val movies = content.matched[VodKind.MOVIES].orEmpty()
        val shows = content.matched[VodKind.SHOWS].orEmpty()
        val everywhere = (listOf(source) + live).distinctBy { it.id }.filter { it.kind == SourceKind.XTREAM }
        val (libraries, channels, reality) = coroutineScope {
            val libraries = everywhere.map { async { wholeLibrary(VodKind.SHOWS, it) } }
            val channels = async { live.firstOrNull()?.takeIf { topics.any { !it.inChannels.isEmpty } }?.let { orNull { model.wholeList(it) } } }
            val reality = async { if (topics.any { it.reality }) model.spanishReality() else null }
            Triple(libraries.awaitAll(), channels.await(), reality.await())
        }
        // It's tens of thousands of names to go through, for the same rows when the lists are the same.
        val from = movies + shows + libraries + listOfNotNull(channels, reality)
        if (content.topics != null && from.size == content.pickedFrom.size && from.indices.all { from[it] === content.pickedFrom[it].get() }) return
        content.topics = withContext(Dispatchers.Default) {
            val everyShow = libraries.flatten()
            val named = NameWords.pick(everyShow, topics.map { it.inShowNames }, ALL) { it.title }
            val inShows = NameWords.pick(shows.flatten(), topics.map { it.inTitles }, ALL) { it.title }
            val inMovies = NameWords.pick(movies.flatten(), topics.map { if (it.showsOnly) NameWords(emptyList()) else it.inTitles }, ALL) { it.title }
            val live = NameWords.pick(channels?.all().orEmpty(), topics.map { it.inChannels }, ROW) { it.name }
            val popular = reality?.pick(everyShow, ALL) { it.title }.orEmpty()
            val found = topics.mapIndexed { i, topic ->
                // TMDB's go with the row their name fits, and otherwise with the reality one.
                val added = popular.filter { item -> if (topic.reality) true else topic.matchesTitle(item.title) }
                named[i] + added + inMovies[i] + inShows[i]
            }
            val rows = TopicRows.arrange(found) { (it is PosterItem.Movie) to SpanishTitles.key(it.title) }
            topics.mapIndexed { i, topic -> PageRow("topic:${topic.title}", topic.title, rows[i].take(ALL), live[i]) }
                .filter { it.posters.isNotEmpty() || it.channels.isNotEmpty() }
        }
        content.pickedFrom = from.map { WeakReference(it) }
    }

    private companion object {
        /** The titles in a hero, and how many of them come from one category. */
        const val HERO = 10
        const val HERO_EACH = 4

        /** How many live folders are rows of channels, and how many categories are rows of posters. */
        const val FOLDER_ROWS = 5
        const val SHELVES = 8

        /** How many matched categories are read whole, for the rows built from them. */
        const val MATCHED = 24

        /** The most in a row. */
        const val ROW = 24

        /** The most in the full screen a row's See all opens. */
        const val ALL = 300

        /** Pages kept, the ones opened last. */
        const val KEPT = 6
    }
}
