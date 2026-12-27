package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import android.os.SystemClock

import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.vod.ScoreFact
import com.buddyhug.couchside.core.vod.VodExtras
import com.buddyhug.couchside.core.xtream.ShowTag
import com.buddyhug.couchside.core.xtream.ShowTagKind
import com.buddyhug.couchside.core.xtream.TitleText
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamEpisode
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import com.buddyhug.couchside.data.MediaInsights
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.data.WatchProgress
import com.buddyhug.couchside.data.WatchlistItem
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.orNull
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The page its poster opens. */
internal val PosterItem.screen: Screen
    get() = when (this) {
        is PosterItem.Movie -> Screen.MovieDetail(sourceId, movie)
        is PosterItem.Show -> Screen.SeriesDetail(sourceId, show)
    }

/** How many categories get a shelf of their own. The rest are a press away, in the category buttons. */
private const val SHELVES = 6

/** How many posters a shelf shows before its See all. */
private const val SHELF_LENGTH = 30

internal val SIDE = 48.dp

/**
 * The Movies or Shows tab: the top ten in a hero, what's being watched, the
 * watchlist, the categories, and a shelf for each of the first ones. A
 * category's tile, and See all at a shelf's end, open all of it ([BrowseScreen]).
 *
 * What had focus is remembered in the home screen's [focus], so Back from a
 * movie lands on its poster.
 */
@Composable
internal fun VodTab(kind: VodKind, model: AppModel, navigator: Navigator, focus: FocusMemory, tabKeys: Set<String>, tabKey: String) {
    val spanish = model.profiles.active.spanishOnly
    val source = model.xtreamFor(spanish)
    if (source == null) {
        EmptyState(noSourceText(model, "browse ${kind.label}") { it.kind == SourceKind.XTREAM })
        return
    }
    val isSpanishService = source.id == model.spanishHome?.id
    // A profile can keep to Spanish-language categories (Settings, Appearance, Tabs & Pages).
    fun kept(all: List<XtreamCategory>?) = if (spanish) spanishOr(all, isSpanishService) else all
    var categories by remember(source.id, kind, spanish, isSpanishService) { mutableStateOf(kept(model.vod.cachedCategories(kind, source))) }
    val shelves = remember(source.id, kind, spanish, isSpanishService) {
        mutableStateMapOf<String, List<PosterItem>>().apply {
            for (category in categories.orEmpty().take(SHELVES)) {
                model.vod.cachedPosters(kind, source, category.id)?.let { put(category.id, it) }
            }
        }
    }
    var failed by remember(source.id, kind, spanish, isSpanishService) { mutableStateOf(false) }

    LaunchedEffect(source.id, kind, spanish, isSpanishService, model.vod.changes) {
        val all = orNull { model.vod.categories(kind, source) }
        failed = all == null && categories == null
        val loaded = kept(all) ?: return@LaunchedEffect
        categories = loaded

        suspend fun fill(category: XtreamCategory) {
            val posters = orNull { model.vod.posters(kind, source, category.id) }
            if (posters != null || !shelves.containsKey(category.id)) shelves[category.id] = posters.orEmpty()
        }
        // The first one alone, since it's the one on screen, then the others together.
        val shelved = loaded.take(SHELVES)
        shelved.firstOrNull()?.let { fill(it) }
        for (category in shelved.drop(1)) launch { fill(category) }
    }

    // TMDB's popular Spanish-language titles, found in the library by name.
    val popular by produceState<List<PosterItem>?>(null, source.id, kind, spanish) {
        value = if (spanish) model.spanishPicks(source, kind, ALL_POPULAR) else emptyList()
    }

    // The series the source has two or more movies of. It takes its whole library, so the page's own shelves go first.
    var collections by remember(source.id, kind) { mutableStateOf(if (!IPTV_ONLY && kind == VodKind.MOVIES) model.cachedCollections(source) else emptyList()) }
    val shelvesIn = categories?.take(SHELVES)?.all { shelves.containsKey(it.id) } == true
    if (!IPTV_ONLY && kind == VodKind.MOVIES && shelvesIn) {
        LaunchedEffect(source.id, model.vod.changes) {
            // The bridge makes its list once, over a few minutes, and gives what it has so far.
            for (go in 1..COLLECTION_LOOKS) {
                val list = model.movieCollections() ?: break
                collections = model.collectionsIn(source, list)
                if (!list.building) break
                delay(COLLECTION_WAIT_MS)
            }
        }
    }

    val shown = categories
    when {
        failed -> {
            EmptyState("Couldn't load ${kind.label.lowercase()} from ${source.label}.")
            return
        }
        shown == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
            return
        }
        shown.isEmpty() -> {
            EmptyState(
                if (spanish) {
                    "No Spanish ${kind.label.lowercase()} found in ${source.label}. Turn off Spanish only in Settings, Appearance, Tabs & Pages."
                } else {
                    "${source.label} has no ${kind.label.lowercase()}."
                },
            )
            return
        }
    }

    val progressKind = if (kind == VodKind.MOVIES) "movie" else "episode"
    val savedKind = if (kind == VodKind.MOVIES) "movie" else "series"
    val watching = remember(model.watchProgress, source.id, kind) {
        model.watchProgress.filter { it.sourceId == source.id && it.kind == progressKind }
    }
    val saved = remember(model.watchlist, source.id, kind) {
        model.watchlist.filter { it.sourceId == source.id && it.kind == savedKind }.map { savedPoster(source, it) }
    }
    val shelved = shown.take(SHELVES)
    val keys = buildSet {
        addAll(tabKeys)
        watching.forEach { add(watchingKey(it)) }
        saved.forEach { add(posterKey(WATCHLIST, it)) }
        popular?.take(SHELF_LENGTH)?.forEach { add(posterKey(POPULAR_SPANISH, it)) }
        add(seeAllKey(WATCHLIST))
        add(seeAllKey(POPULAR_SPANISH))
        collections.take(SHELF_LENGTH).forEach { add(collectionKey(it)) }
        add(seeAllKey(COLLECTIONS))
        shown.forEach { add(categoryKey(it.id)) }
        for (category in shelved) {
            shelves[category.id]?.take(SHELF_LENGTH)?.forEach { add(posterKey(category.id, it)) }
            add(seeAllKey(category.id))
        }
    }
    val englishTop = rememberTopTen(kind, model, source)
    // Spanish only: the hero turns through the first Spanish categories instead of the provider's top ten.
    val top = if (spanish && !popular.isNullOrEmpty()) {
        popular.orEmpty().take(10).mapIndexed { i, item -> HeroPick(source, item, i + 1, "Popular in Spanish") }
    } else if (spanish) {
        if (shelved.all { shelves.containsKey(it.id) }) {
            shelved.flatMap { shelves[it.id].orEmpty().take(4) }.take(10)
                .mapIndexed { i, item -> HeroPick(source, item, i + 1, "Spanish ${kind.label.lowercase()}") }
        } else {
            null
        }
    } else {
        englishTop
    }
    FocusFallback(focus, keys + VOD_HERO, tabKey, settled = shelved.all { shelves.containsKey(it.id) } && top != null)

    ShelfPage(spacing = 20.dp) {
        if (top == null || top.isNotEmpty()) {
            item("hero") { VodHero(top, model, focus) { navigator.push(it.item.screen) } }
        }
        if (watching.isNotEmpty()) {
            item("watching") {
                TileShelf("Continue watching", watching, ::watchingKey, focus) { item, modifier ->
                    WatchingCard(item, modifier) { resume(item, source, model)?.let(navigator::push) }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item("watchlist") {
                TileShelf(
                    "My watchlist",
                    saved,
                    { posterKey(WATCHLIST, it) },
                    focus,
                    end = seeAll(saved.size, seeAllKey(WATCHLIST), focus) { navigator.push(Screen.Posters("My watchlist", saved)) },
                ) { item, modifier ->
                    PosterTile(item.title, item.imageUrl, modifier, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                }
            }
        }
        if (!popular.isNullOrEmpty()) {
            item("popular-spanish") {
                TileShelf(
                    "Popular in Spanish",
                    popular.orEmpty().take(SHELF_LENGTH),
                    { posterKey(POPULAR_SPANISH, it) },
                    focus,
                    end = seeAll(popular.orEmpty().size, seeAllKey(POPULAR_SPANISH), focus) {
                        navigator.push(Screen.Posters("Popular in Spanish · ${kind.label}", popular.orEmpty()))
                    },
                ) { item, modifier ->
                    PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                }
            }
        }
        if (collections.isNotEmpty()) {
            item("collections") {
                TileShelf(
                    "Collections",
                    collections.take(SHELF_LENGTH),
                    ::collectionKey,
                    focus,
                    end = seeAll(collections.size, seeAllKey(COLLECTIONS), focus) { navigator.push(Screen.Collections(source.id, collections)) },
                ) { found, modifier -> CollectionTile(found, modifier) { navigator.push(Screen.Collection(source.id, found)) } }
            }
        }
        // Right over the shelves they name, the first few of which follow.
        if (shown.size > 1) {
            item("categories") {
                TileShelf("Categories", shown.withIndex().toList(), { categoryKey(it.value.id) }, focus, spacing = 10.dp) { (index, item), modifier ->
                    CategoryTile(item.label, index, shelves[item.id]?.firstOrNull { it.imageUrl != null }?.imageUrl, modifier) {
                        navigator.push(Screen.Browse(source.id, kind, item.id))
                    }
                }
            }
        }
        for (category in shelved) {
            val posters = shelves[category.id]
            if (posters == null) {
                item("shelf:${category.id}") {
                    Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(32.dp)) }
                }
            } else if (posters.isNotEmpty()) {
                item("shelf:${category.id}") {
                    TileShelf(
                        category.label,
                        posters.take(SHELF_LENGTH),
                        { posterKey(category.id, it) },
                        focus,
                        end = seeAll(posters.size, seeAllKey(category.id), focus) { navigator.push(Screen.Browse(source.id, kind, category.id)) },
                    ) { item, modifier ->
                        PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                    }
                }
            }
        }
    }
}

internal const val WATCHLIST = "watchlist"

private const val COLLECTIONS = "collections"

/** How often the bridge is asked again while it's making its list of series, and how many times. */
private const val COLLECTION_WAIT_MS = 20_000L
private const val COLLECTION_LOOKS = 40

private const val POPULAR_SPANISH = "popular-spanish"

/** The most of TMDB's Spanish-language titles its See all shows. */
private const val ALL_POPULAR = 300

internal fun watchingKey(item: WatchProgress) = "watching:${item.key}"

internal fun posterKey(shelf: String, item: PosterItem) = "poster:$shelf:${item.id}"

private fun categoryKey(id: String) = "category:$id"

internal fun seeAllKey(id: String) = "all:$id"

internal fun savedPoster(source: SourceConfig, item: WatchlistItem): PosterItem =
    if (item.kind == "movie") {
        PosterItem.Movie(
            source.id,
            XtreamVodStream(
                id = item.itemId,
                name = item.title,
                iconUrl = item.imageUrl,
                rating = item.rating,
                containerExtension = item.extension,
            ),
        )
    } else {
        PosterItem.Show(source.id, XtreamSeries(id = item.itemId, name = item.title, coverUrl = item.imageUrl, rating = item.rating))
    }

/** The player for something in Continue watching, from where it was left. */
internal fun resume(item: WatchProgress, source: SourceConfig, model: AppModel): Screen? {
    val selectedAt = SystemClock.elapsedRealtime()
    val url = if (item.kind == "episode") {
        model.seriesEpisodeUrl(source, item.itemId, item.extension)
    } else {
        item.itemId.toIntOrNull()?.let { model.vodStreamUrl(source, it, item.extension) }
    } ?: return null
    return Screen.VodPlayer(
        sourceId = source.id,
        progressKey = item.key,
        kind = item.kind,
        itemId = item.itemId,
        title = item.title,
        subtitle = item.subtitle,
        imageUrl = item.imageUrl,
        extension = item.extension,
        streamUrl = url,
        selectedAt = selectedAt,
        startPositionMs = item.positionMs,
    )
}

/** The Spanish-looking categories of [all]. All of them in a Spanish service ([wholeService]), and when none look Spanish, so a tab is never bare. */
private fun spanishOr(all: List<XtreamCategory>?, wholeService: Boolean): List<XtreamCategory>? =
    if (wholeService) all else all?.filter { HomePages.isSpanish(it.name) }?.ifEmpty { all }

/** Every title in a category as a grid, with the source's other categories along the top. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun BrowseScreen(screen: Screen.Browse, model: AppModel, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId) ?: return
    val kind = screen.kind
    val categoryId by screen.categoryId
    val spanish = model.profiles.active.spanishOnly
    var categories by remember {
        mutableStateOf(model.vod.cachedCategories(kind, source).let { if (spanish) spanishOr(it, source.id == model.spanishHome?.id) else it }.orEmpty())
    }
    var posters by remember(categoryId) { mutableStateOf(model.vod.cachedPosters(kind, source, categoryId)) }
    var failed by remember(categoryId) { mutableStateOf(false) }
    val focus = rememberFocusMemory(categoryKey(categoryId))

    LaunchedEffect(categoryId, model.vod.changes) {
        launch { orNull { model.vod.categories(kind, source) }?.let { all -> categories = if (spanish) spanishOr(all, source.id == model.spanishHome?.id).orEmpty() else all } }
        orNull { model.vod.posters(kind, source, categoryId) }?.let { posters = it }
        failed = posters == null
    }

    Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
        Text(
            kind.label,
            color = Palette.text,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = SIDE),
        )
        val start = categories.indexOfFirst { it.id == categoryId }.coerceAtLeast(0)
        LazyRow(
            state = rememberLazyListState(initialFirstVisibleItemIndex = start),
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = SIDE, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(categories, key = { it.id }) { category ->
                Pill(
                    category.label,
                    onClick = { screen.categoryId.value = category.id },
                    Modifier.remembersFocus(focus, categoryKey(category.id)),
                    selected = category.id == categoryId,
                )
            }
        }
        val shown = posters
        when {
            failed -> EmptyState("Couldn't load this category from ${source.label}.")
            shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
            shown.isEmpty() -> EmptyState("No ${kind.label.lowercase()} in this category.")
            // Keyed, so another category starts at its top.
            else -> key(categoryId) { PosterGrid(shown, { posterKey(categoryId, it) }, focus, navigator) }
        }
    }
}

private const val PLAY = "play"
private const val FROM_START = "start"
private const val SAVE = "save"
private const val TRAILER = "trailer"

/** A movie: what it's about, Play, and its cast. */
@Composable
fun MovieDetailScreen(screen: Screen.MovieDetail, model: AppModel, fantasy: FantasyModel?, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId) ?: return
    val movie = screen.movie
    var info by remember(movie.id) { mutableStateOf(model.vod.cachedMovie(source, movie.id)) }
    LaunchedEffect(movie.id, model.vod.changes) {
        info = orNull { model.vod.movie(source, movie.id) } ?: info ?: XtreamVodInfo()
    }
    val extras = rememberVodExtras(fantasy, tv = false, title = TitleText.shown(movie.name), year = VodExtras.year(info?.releaseDate) ?: extractYearFromTitle(movie.name), ready = info != null)
    val focus = rememberFocusMemory(PLAY)
    val progressKey = "movie:${source.id}:${movie.id}"
    val progress = model.progressFor(progressKey)
    val ext = info?.containerExtension ?: movie.containerExtension
    // Finished or never started, there's no Play from start to go back to.
    FocusFallback(focus, setOfNotNull(PLAY, SAVE, FROM_START.takeIf { progress != null }, TRAILER.takeIf { extras?.trailer != null }, focus.castKey()), PLAY)

    fun launch(startMs: Long) {
        val selectedAt = SystemClock.elapsedRealtime()
        val url = model.vodStreamUrl(source, movie.id, ext) ?: return
        navigator.push(
            Screen.VodPlayer(
                sourceId = source.id,
                progressKey = progressKey,
                kind = "movie",
                itemId = movie.id.toString(),
                title = movie.name,
                subtitle = info?.releaseDate?.take(4),
                imageUrl = info?.backdropUrl ?: movie.iconUrl,
                extension = ext,
                streamUrl = url,
                selectedAt = selectedAt,
                startPositionMs = startMs,
                cast = info?.cast,
                director = info?.director,
            ),
        )
    }

    Backdrop(info?.backdropUrl ?: movie.iconUrl)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 40.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item("about") {
            Column(Modifier.padding(horizontal = SIDE)) {
                TitleBlock(
                    title = TitleText.shown(movie.name),
                    facts = listOfNotNull(
                        year(info?.releaseDate) ?: extractYearFromTitle(movie.name),
                        formatDuration(info?.duration),
                        detectQualityBadge(movie.name, ext),
                    ),
                    plot = if (info == null) "Loading details…" else info?.plot,
                )
                ScoresRow(extras, movie.rating)
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    extras?.certification?.let { Fact("Rated", it) }
                    firstGenre(info?.genre)?.let { Fact("Genre", it) }
                    info?.director?.takeIf { it.isNotBlank() }?.let { Fact("Director", it) }
                    Fact("Source", source.label)
                }
                Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        if (progress != null) "Resume · ${minutesLeft(progress)}" else "Play",
                        PLAY_ICON,
                        Modifier.remembersFocus(focus, PLAY),
                        filled = true,
                    ) { launch(progress?.positionMs ?: 0L) }
                    if (progress != null) {
                        PillButton("Play from start", RESTART_ICON, Modifier.remembersFocus(focus, FROM_START)) { launch(0L) }
                    }
                    TrailerButton(extras, Modifier.remembersFocus(focus, TRAILER))
                    WatchlistButton(
                        WatchlistItem(
                            key = progressKey,
                            sourceId = source.id,
                            kind = "movie",
                            itemId = movie.id,
                            title = movie.name,
                            imageUrl = movie.iconUrl ?: info?.backdropUrl,
                            rating = movie.rating,
                            extension = ext,
                        ),
                        model,
                        Modifier.remembersFocus(focus, SAVE),
                    )
                }
            }
        }
        item("cast") {
            CastShelf(
                title = "Cast",
                showTitle = TitleText.shown(movie.name),
                rawCast = info?.cast,
                horizontalPadding = 48,
                focus = focus,
                onSelectActor = { navigator.push(Screen.Actor(it.name, it.photoUrl, it.tvmazeId)) },
            )
        }
    }
}

/** A show: what it's about, the episode to go on with, and each season's episodes side by side. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeriesDetailScreen(screen: Screen.SeriesDetail, model: AppModel, fantasy: FantasyModel?, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId) ?: return
    val series = screen.series
    var info by remember(series.id) { mutableStateOf(model.vod.cachedShow(source, series.id)) }
    LaunchedEffect(series.id, model.vod.changes) {
        info = orNull { model.vod.show(source, series.id) } ?: info ?: XtreamSeriesInfo()
    }
    val loaded = info
    val extras = rememberVodExtras(fantasy, tv = true, title = TitleText.shown(series.name), year = VodExtras.year(loaded?.releaseDate ?: series.releaseDate) ?: extractYearFromTitle(series.name), ready = loaded != null)
    val focus = rememberFocusMemory(PLAY)

    // The episode watched last, or the first one. Its season shows until another is picked.
    val next = remember(loaded, model.watchProgress) { loaded?.let { nextEpisode(it, source, model.watchProgress) } }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val season = picked ?: next?.first ?: loaded?.seasons?.firstOrNull()
    val episodes = remember(loaded, season) { season?.let { loaded?.episodesBySeason?.get(it) }.orEmpty().distinctBy { it.id } }

    fun play(episode: XtreamEpisode, seasonEpisodes: List<XtreamEpisode>) {
        episodePlayer(episode, seasonEpisodes, series, loaded, source, model)?.let(navigator::push)
    }

    val keys = remember(loaded, episodes, next == null, extras?.trailer) {
        buildSet {
            add(SAVE)
            if (extras?.trailer != null) add(TRAILER)
            if (next != null) add(PLAY)
            loaded?.seasons?.forEach { add(seasonKey(it)) }
            episodes.forEach { add(episodeKey(it)) }
        }
    }
    FocusFallback(focus, keys + setOfNotNull(focus.castKey()), if (next != null) PLAY else SAVE, settled = loaded != null)

    Backdrop(loaded?.backdropUrl ?: series.backdropUrl ?: series.coverUrl)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 40.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item("about") {
            Column(Modifier.padding(horizontal = SIDE)) {
                TitleBlock(
                    title = TitleText.shown(series.name),
                    facts = listOfNotNull(
                        year(loaded?.releaseDate ?: series.releaseDate) ?: extractYearFromTitle(series.name),
                        loaded?.seasons?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
                        firstGenre(loaded?.genre ?: series.genre),
                        extras?.certification,
                    ),
                    // A show out of a list of everything its source has comes without a plot.
                    plot = loaded?.plot ?: series.plot ?: "Loading details…".takeIf { loaded == null },
                )
                ScoresRow(extras, series.rating)
                if (loaded != null) {
                    Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (next != null) {
                            val (nextSeason, episode) = next
                            val started = model.progressFor(episodeProgressKey(source, episode)) != null
                            PillButton(
                                "${if (started) "Resume" else "Play"} S$nextSeason · E${episode.episodeNum}",
                                PLAY_ICON,
                                Modifier.remembersFocus(focus, PLAY),
                                filled = true,
                            ) { play(episode, loaded.episodesBySeason[nextSeason].orEmpty()) }
                        }
                        TrailerButton(extras, Modifier.remembersFocus(focus, TRAILER))
                        WatchlistButton(
                            WatchlistItem(
                                key = "series:${source.id}:${series.id}",
                                sourceId = source.id,
                                kind = "series",
                                itemId = series.id,
                                title = series.name,
                                imageUrl = series.coverUrl ?: series.backdropUrl,
                                rating = series.rating,
                            ),
                            model,
                            Modifier.remembersFocus(focus, SAVE),
                        )
                    }
                }
            }
        }
        if (loaded == null) {
            item("loading") {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(40.dp)) }
            }
        } else if (loaded.seasons.isEmpty()) {
            item("none") { Message("No episodes listed for this show.", Modifier.padding(horizontal = SIDE)) }
        } else {
            item("episodes") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(
                        modifier = Modifier.focusRestorer(),
                        contentPadding = PaddingValues(horizontal = SIDE),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(loaded.seasons, key = { it }) {
                            Pill(
                                if (it == 0) "Specials" else "Season $it",
                                onClick = { picked = it },
                                Modifier.remembersFocus(focus, seasonKey(it)),
                                selected = it == season,
                            )
                        }
                    }
                    key(season) {
                        // On the episode to go on with, when it's in this season.
                        val start = episodes.indexOfFirst { it.id == next?.second?.id }.coerceAtLeast(0)
                        LazyRow(
                            state = rememberLazyListState(initialFirstVisibleItemIndex = start),
                            modifier = Modifier.focusRestorer(),
                            contentPadding = PaddingValues(horizontal = SIDE, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(episodes, key = { it.id }) { episode ->
                                EpisodeTile(
                                    episode,
                                    series.backdropUrl ?: series.coverUrl,
                                    model.progressFor(episodeProgressKey(source, episode)),
                                    Modifier.remembersFocus(focus, episodeKey(episode)),
                                ) { play(episode, episodes) }
                            }
                        }
                    }
                }
            }
            item("cast") {
                CastShelf(
                    title = "Cast",
                    showTitle = TitleText.shown(series.name),
                    rawCast = loaded.cast ?: series.cast,
                    director = loaded.director ?: series.director,
                    horizontalPadding = 48,
                    focus = focus,
                    onSelectActor = { navigator.push(Screen.Actor(it.name, it.photoUrl, it.tvmazeId)) },
                )
            }
        }
    }
}

/** The cast member focus was on last, if it was on one. */
private fun FocusMemory.castKey(): String? = key?.takeIf { it.startsWith(CAST_KEY) }

private fun seasonKey(season: Int) = "season:$season"

private fun episodeKey(episode: XtreamEpisode) = "episode:${episode.id}"

private fun episodeProgressKey(source: SourceConfig, episode: XtreamEpisode) = "ep:${source.id}:${episode.id}"

/** The season and episode watched last ([progress] is latest first), or the show's first. */
private fun nextEpisode(info: XtreamSeriesInfo, source: SourceConfig, progress: List<WatchProgress>): Pair<Int, XtreamEpisode>? {
    val all = info.seasons.flatMap { season -> info.episodesBySeason[season].orEmpty().map { season to it } }
    val byKey = all.associateBy { episodeProgressKey(source, it.second) }
    return progress.firstNotNullOfOrNull { byKey[it.key] }
        // Specials are season 0, and not where a show starts.
        ?: all.firstOrNull { it.first > 0 }
        ?: all.firstOrNull()
}

/** The player for [episode], with the rest of its season up next. */
private fun episodePlayer(
    episode: XtreamEpisode,
    seasonEpisodes: List<XtreamEpisode>,
    series: XtreamSeries,
    info: XtreamSeriesInfo?,
    source: SourceConfig,
    model: AppModel,
): Screen? {
    fun name(it: XtreamEpisode) = "S${it.season} · E${it.episodeNum} · ${it.title}"
    val selectedAt = SystemClock.elapsedRealtime()
    val url = model.seriesEpisodeUrl(source, episode.id, episode.containerExtension) ?: return null
    val queue = seasonEpisodes.dropWhile { it.id != episode.id }.drop(1).mapNotNull { upcoming ->
        model.seriesEpisodeUrl(source, upcoming.id, upcoming.containerExtension)?.let {
            Screen.VodEpisode(id = upcoming.id, title = name(upcoming), url = it, extension = upcoming.containerExtension)
        }
    }
    val upNext = queue.firstOrNull()
    val progressKey = episodeProgressKey(source, episode)
    return Screen.VodPlayer(
        sourceId = source.id,
        progressKey = progressKey,
        kind = "episode",
        itemId = episode.id,
        title = series.name,
        subtitle = name(episode),
        imageUrl = episode.coverUrl ?: series.backdropUrl ?: series.coverUrl,
        extension = episode.containerExtension,
        streamUrl = url,
        selectedAt = selectedAt,
        startPositionMs = model.progressFor(progressKey)?.positionMs ?: 0L,
        nextEpisodeTitle = upNext?.title,
        nextEpisodeUrl = upNext?.url,
        nextEpisodeId = upNext?.id,
        nextEpisodeExt = upNext?.extension,
        upNextQueue = queue,
        cast = info?.cast ?: series.cast,
        director = info?.director ?: series.director,
    )
}

/** A title's artwork over the whole screen, darker to the left and bottom, where the words are. */
@Composable
internal fun Backdrop(imageUrl: String?) {
    Box(Modifier.fillMaxSize()) {
        Crossfade(imageUrl, Modifier.fillMaxSize(), tween(420), label = "backdrop") { url ->
            if (url != null) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val ground = Palette.background
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(0f to ground.copy(alpha = 0.96f), 0.4f to ground.copy(alpha = 0.8f), 0.9f to ground.copy(alpha = 0.1f)))
                .background(Brush.verticalGradient(0.3f to ground.copy(alpha = 0f), 0.85f to ground.copy(alpha = 0.95f))),
        )
    }
}

/** A title, a line of facts, and what it's about, at the top of its screen. */
@Composable
internal fun TitleBlock(title: String, facts: List<String>, plot: String?) {
    Text(
        title,
        color = Palette.text,
        fontSize = 38.sp,
        lineHeight = 44.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 640.dp),
    )
    if (facts.isNotEmpty()) {
        Text(facts.joinToString(" · "), color = Palette.mute, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
    if (!plot.isNullOrBlank()) {
        Text(
            plot,
            color = Palette.text,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp).widthIn(max = 470.dp),
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column(Modifier.widthIn(max = 200.dp)) {
        Text(label, color = Palette.mute, fontSize = 11.sp, maxLines = 1)
        Text(value, color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What critics and viewers made of it: every score the bridge has, or the provider's own rating when it has none. */
@Composable
private fun ScoresRow(extras: VodExtras?, providerRating: String?) {
    val scores = extras?.scoreFacts?.ifEmpty { null }
        ?: formatRating(providerRating)?.let { listOf(ScoreFact("Rating", "★ $it")) }
        ?: return
    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        scores.forEach { Fact(it.label, it.value) }
    }
}

/** TMDB's extras for a page: null until they arrive, and for good when the bridge has none (no token, no match, unpaired). */
@Composable
private fun rememberVodExtras(fantasy: FantasyModel?, tv: Boolean, title: String, year: String?, ready: Boolean): VodExtras? {
    if (IPTV_ONLY || fantasy == null) return null
    val extras by produceState<VodExtras?>(null, title, year, ready) {
        value = if (ready && title.length >= 2) fantasy.vodExtras(tv, title, year) else null
    }
    return extras
}

/** Watch trailer: hands the YouTube video to the TV's YouTube app (the page can't play YouTube itself). Not drawn without a trailer. */
@Composable
private fun TrailerButton(extras: VodExtras?, modifier: Modifier = Modifier) {
    val key = extras?.trailer?.youtubeKey ?: return
    val context = LocalContext.current
    PillButton("Watch trailer", PLAY_ICON, modifier) {
        openYouTube(context, key, "Install the YouTube app on this TV to watch trailers.")
    }
}

private const val PLAY_ICON = "M8 5.5v13l10.5-6.5z"
private const val RESTART_ICON = "M5 12a7 7 0 1 0 2.4-5.3M5 4.5v4h4"
private const val HEART_ICON =
    "M12 19.5C7 15.8 4 13 4 9.6A4.1 4.1 0 0 1 8.1 5.5c1.6 0 3 .8 3.9 2.1.9-1.3 2.3-2.1 3.9-2.1A4.1 4.1 0 0 1 20 9.6c0 3.4-3 6.2-8 9.9z"

/** A button with an icon, such as Play. */
@Composable
private fun PillButton(label: String, icon: String, modifier: Modifier = Modifier, filled: Boolean = false, onClick: () -> Unit) {
    FocusSurface(onClick, modifier, CircleShape, Color(0x30FFFFFF)) {
        Row(
            Modifier.padding(start = 14.dp, end = 16.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LineIcon(icon, 16.dp, RowInk.text, filled = filled)
            Text(label, color = RowInk.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun WatchlistButton(item: WatchlistItem, model: AppModel, modifier: Modifier) {
    val saved = model.isInWatchlist(item.key)
    PillButton(if (saved) "In watchlist" else "Watchlist", HEART_ICON, modifier, filled = saved) { model.toggleWatchlist(item) }
}

/** A category, season or filter: a light pill while it's the one showing. */
@Composable
internal fun Pill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false) {
    FocusSurface(onClick, modifier, CircleShape, if (selected) Color(0x59FFFFFF) else Palette.card) {
        Text(
            label,
            color = RowInk.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp),
        )
    }
}

/** The name over a shelf. */
@Composable
internal fun ShelfLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        color = Palette.mute,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** How far past the screen's edges a page's shelves are ready: one more each way. */
private val SHELVES_AROUND = LazyLayoutCacheWindow(ahead = 260.dp, behind = 260.dp)

/** The same for the rows of a category's posters. */
internal val ROWS_AROUND = LazyLayoutCacheWindow(ahead = 220.dp, behind = 220.dp)

/**
 * A page of shelves. It starts under the top bar, so Down from a tab goes into it.
 *
 * The next shelf down is made ahead of time, pictures and all, in what's left of each frame. Made
 * when Down brings it up, it would hold up the scroll. The one above stays, for the way back.
 */
@Composable
internal fun ShelfPage(spacing: Dp, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(top = 72.dp).sidewaysStaysInside(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
        cacheWindow = SHELVES_AROUND,
        content = content,
    )
}

/**
 * A named row that scrolls sideways. [content] is given the modifier that
 * lets its item take focus back.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun <T> TileShelf(
    title: String,
    items: List<T>,
    keyOf: (T) -> String,
    focus: FocusMemory,
    spacing: Dp = 14.dp,
    end: (@Composable () -> Unit)? = null,
    content: @Composable (T, Modifier) -> Unit,
) {
    val state = rememberLazyListState()
    // What was just watched moves to the front of its shelf, away from where the shelf was scrolled to.
    LaunchedEffect(Unit) {
        val index = items.indexOfFirst { keyOf(it) == focus.key }
        if (focus.pending && index >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ShelfLabel(title, Modifier.padding(horizontal = SIDE))
        LazyRow(
            state = state,
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = SIDE, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            items(items, key = keyOf) { item -> content(item, Modifier.remembersFocus(focus, keyOf(item))) }
            if (end != null) item("end") { end() }
        }
    }
}

/** Whether a poster's picture has come. Not a state, as nothing is drawn again for it. */
private class PosterPicture {
    var isIn = false
}

/** How long a poster's picture may take before its title shows in its place. */
private const val PICTURE_WAIT_MS = 200L

/** Whether titles are written under posters ([AppModel.posterTitles]). */
internal val LocalPosterTitles = staticCompositionLocalOf { true }

/**
 * A 2:3 poster, with its title under it unless that's turned off
 * ([LocalPosterTitles]). The title is behind the picture too, so it shows when
 * there's no picture or it doesn't load. A null [width] fills the grid's column.
 */
@Composable
internal fun PosterTile(
    title: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    badge: String? = null,
    isNew: Boolean = false,
    /** A show's title, to look up what's coming for it; null for anything that isn't a show. */
    tagTitle: String? = null,
    width: Dp? = 108.dp,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val showTag = tagTitle?.let { produceState<ShowTag?>(null, it) { value = MediaInsights.showTag(it) }.value }
    Column(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width)) {
        FocusSurface(
            onClick = onClick,
            modifier = modifier.onFocusChanged { focused = it.isFocused }.fillMaxWidth().aspectRatio(2f / 3f),
            shape = RoundedCornerShape(10.dp),
            color = TILE,
            focusedColor = TILE,
            grow = 1.06f,
            clips = true,
        ) {
            // Most pictures are there within a moment. Laying the title out behind each one was a third
            // of the work of scrolling through a page of them, so it waits for one that's slow.
            var titled by remember(imageUrl) { mutableStateOf(imageUrl == null) }
            if (titled) {
                Text(
                    title,
                    color = Palette.mute,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(10.dp),
                )
            }
            if (imageUrl != null) {
                val picture = remember(imageUrl) { PosterPicture() }
                LaunchedEffect(picture) {
                    delay(PICTURE_WAIT_MS)
                    if (!picture.isIn) titled = true
                }
                AsyncImage(
                    model = imageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    onSuccess = { picture.isIn = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isNew) {
                PosterBadge("NEW", Palette.accent, Color(0xFF06140E), Modifier.align(Alignment.TopStart))
            }
            val tag = showTag
            if (tag != null) {
                ShowTagStrip(tag, Modifier.align(Alignment.BottomStart))
            } else if (badge != null) {
                PosterBadge(badge, Color(0xCC14161C), Color.White, Modifier.align(Alignment.BottomEnd))
            }
        }
        if (LocalPosterTitles.current) {
            // A long title is cut off, and runs along while the remote is on its poster.
            Text(
                title,
                color = if (focused) Palette.text else Palette.mute,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .then(if (focused) Modifier.basicMarquee(initialDelayMillis = 600) else Modifier),
            )
        }
    }
}

/** What's coming for a show, across the foot of its poster. */
@Composable
private fun ShowTagStrip(tag: ShowTag, modifier: Modifier) {
    val ground = when (tag.kind) {
        ShowTagKind.NEW_SEASON, ShowTagKind.NEW_EPISODE -> Palette.accent
        ShowTagKind.FINALE, ShowTagKind.FINAL_SEASON -> Color(0xFFE8B04A)
    }
    Text(
        tag.label,
        color = Color(0xFF06140E),
        fontSize = 10.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().background(ground.copy(alpha = 0.95f)).padding(horizontal = 4.dp, vertical = 3.dp),
    )
}

@Composable
private fun PosterBadge(text: String, ground: Color, ink: Color, modifier: Modifier) {
    Text(
        text,
        color = ink,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier.padding(5.dp).background(ground, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** Grounds for the category tiles, dark enough for white words, and in an order that keeps neighbors apart. */
private val CATEGORY_COLORS = listOf(
    Color(0xFF7A2E3A), Color(0xFF1F5B66), Color(0xFF5A3A86), Color(0xFF7A5522), Color(0xFF2C6146), Color(0xFF34508C), Color(0xFF85405F),
)

/** A category: its name on a color, with a poster from it at the side once its titles are loaded. */
@Composable
internal fun CategoryTile(name: String, index: Int, imageUrl: String?, modifier: Modifier, onClick: () -> Unit) {
    val color = CATEGORY_COLORS[index % CATEGORY_COLORS.size]
    FocusSurface(
        onClick = onClick,
        modifier = modifier.width(158.dp).height(68.dp),
        shape = RoundedCornerShape(12.dp),
        color = color,
        focusedColor = color,
        grow = 1.05f,
        clips = true,
    ) {
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.align(Alignment.CenterEnd).width(84.dp).fillMaxHeight(),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.45f to color, 1f to color.copy(alpha = 0.15f))))
        Text(
            name,
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 13.dp).width(98.dp),
        )
    }
}

/** The ground of a picture that hasn't loaded. */
internal val TILE = Color(0xFF2C303B)

/** How many posters fit across the screen. A shelf with more has a See all. */
internal const val ACROSS = 7

/** The See all at the end of a shelf of [count] titles in all, or null when they're all on screen already. */
internal fun seeAll(count: Int, key: String, focus: FocusMemory, onClick: () -> Unit): (@Composable () -> Unit)? =
    if (count <= ACROSS) null else ({ SeeAllTile(count, Modifier.remembersFocus(focus, key), onClick) })

/** A row's titles, all of them, over the whole screen. */
@Composable
internal fun PostersScreen(screen: Screen.Posters, navigator: Navigator) {
    fun keyOf(item: PosterItem) = "${item.sourceId}:${if (item is PosterItem.Movie) "movie" else "show"}:${item.id}"
    val focus = rememberFocusMemory(screen.posters.firstOrNull()?.let { keyOf(it) }.orEmpty())
    Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
        Row(Modifier.padding(start = SIDE, end = SIDE, bottom = 10.dp)) {
            Text(screen.title, color = Palette.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
            screen.note?.let { Text(it, color = Palette.dim, fontSize = 13.sp, modifier = Modifier.alignByBaseline().padding(start = 14.dp)) }
        }
        PosterGrid(screen.posters, ::keyOf, focus, navigator)
    }
}

/** Posters over the width of the screen, as many rows as it takes. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PosterGrid(posters: List<PosterItem>, keyOf: (PosterItem) -> String, focus: FocusMemory, navigator: Navigator) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(ACROSS),
        state = rememberLazyGridState(ROWS_AROUND),
        modifier = Modifier.fillMaxSize().sidewaysStaysInside(),
        contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 8.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(posters, key = { keyOf(it) }) { item ->
            PosterTile(
                item.title,
                item.imageUrl,
                Modifier.remembersFocus(focus, keyOf(item)),
                badge = formatRating(item.rating)?.let { "★ $it" },
                isNew = item.isNew,
                tagTitle = item.tagTitle,
                width = null,
            ) { navigator.push(item.screen) }
        }
    }
}

/** At the end of a shelf, the way to the rest of its category. */
@Composable
internal fun SeeAllTile(count: Int, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick, modifier.width(108.dp).aspectRatio(2f / 3f), RoundedCornerShape(10.dp)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("See all", color = RowInk.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("$count", color = RowInk.mute, fontSize = 12.sp)
        }
    }
}

/** Something half watched: its picture, with how much is left. */
@Composable
internal fun WatchingCard(item: WatchProgress, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.width(200.dp).height(112.dp),
        shape = RoundedCornerShape(12.dp),
        color = TILE,
        focusedColor = TILE,
        grow = 1.04f,
        clips = true,
    ) {
        if (item.imageUrl != null) {
            AsyncImage(model = item.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xD9101217))))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 11.dp, vertical = 9.dp)) {
            Text(
                TitleText.shown(item.title),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(PLAY_ICON, 11.dp, Color.White, filled = true)
                WatchedBar(item.fraction, Modifier.padding(horizontal = 6.dp).width(30.dp))
                Text(
                    listOfNotNull(extractSeasonEpisodeBadge(item.subtitle), minutesLeft(item)).joinToString(" · "),
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** How far in something is, white over its picture. */
@Composable
private fun WatchedBar(fraction: Float, modifier: Modifier) {
    // Never so short that it looks unwatched.
    Spacer(modifier.height(3.dp).bar(fraction.coerceAtLeast(0.06f), Color(0x59FFFFFF), Color.White))
}

/** An episode: its picture, which takes the focus, and under it the name, length and plot. */
@Composable
private fun EpisodeTile(episode: XtreamEpisode, fallbackImage: String?, progress: WatchProgress?, modifier: Modifier, onClick: () -> Unit) {
    Column(Modifier.width(206.dp)) {
        FocusSurface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().height(116.dp),
            shape = RoundedCornerShape(12.dp),
            color = TILE,
            focusedColor = TILE,
            grow = 1.03f,
            clips = true,
        ) {
            (episode.coverUrl ?: fallbackImage)?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (progress != null) {
                WatchedBar(progress.fraction, Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth())
            }
        }
        Text(
            "${episode.episodeNum}. ${episode.title}",
            color = Palette.text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        val length = listOfNotNull(formatDuration(episode.duration), progress?.let(::minutesLeft)).joinToString(" · ")
        if (length.isNotEmpty()) Text(length, color = Palette.mute, fontSize = 11.sp, maxLines = 1)
        episode.plot?.takeIf { it.isNotBlank() }?.let {
            Text(it, color = Palette.text, fontSize = 11.5.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
internal fun EmptyState(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = Palette.mute, fontSize = 16.sp)
    }
}

internal fun year(date: String?): String? = date?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }

internal fun firstGenre(genres: String?): String? = genres?.split(",", "/")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

internal fun formatRating(raw: String?): String? {
    val num = raw?.trim()?.toDoubleOrNull() ?: return raw?.trim()?.takeIf { it.isNotBlank() }
    if (num <= 0.0) return null
    return String.format(Locale.US, "%.1f", num)
}

/** "1 hr 12 min", or null for no time at all. */
private fun hoursAndMinutes(minutes: Int): String? = when {
    minutes <= 0 -> null
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} hr"
    else -> "${minutes / 60} hr ${minutes % 60} min"
}

private fun minutesLeft(progress: WatchProgress): String = "${hoursAndMinutes(progress.minutesLeft) ?: "1 min"} left"

/** A source's "01:54:00" as hours and minutes. Anything else shows as the source wrote it. */
internal fun formatDuration(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val parts = text.split(":").map { it.toIntOrNull() ?: return text }
    return if (parts.size == 3) hoursAndMinutes(parts[0] * 60 + parts[1]) else text
}

private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
private val EP_REGEX = Regex("""S(\d+)\s*[·•\-\s]*E(\d+)""", RegexOption.IGNORE_CASE)

internal fun extractYearFromTitle(name: String): String? =
    YEAR_REGEX.find(name)?.groupValues?.getOrNull(1)

private fun extractSeasonEpisodeBadge(subtitle: String?): String? {
    val match = subtitle?.let { EP_REGEX.find(it) } ?: return null
    return "S${match.groupValues[1]} · E${match.groupValues[2]}"
}

private fun detectQualityBadge(name: String, extension: String?): String? {
    val upper = name.uppercase()
    return when {
        ("4K" in upper || "2160P" in upper || "UHD" in upper) && "HDR" in upper -> "4K HDR"
        "4K" in upper || "2160P" in upper || "UHD" in upper -> "4K"
        "1080P" in upper || "FHD" in upper -> "1080p HD"
        "HDR" in upper -> "HDR"
        else -> extension?.uppercase()?.takeIf { it.length in 2..4 }
    }
}
