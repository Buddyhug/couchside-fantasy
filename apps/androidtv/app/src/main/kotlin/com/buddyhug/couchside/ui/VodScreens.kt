package com.buddyhug.couchside.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamEpisode
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import com.buddyhug.couchside.data.WatchProgress
import com.buddyhug.couchside.data.WatchlistItem
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CINEMA_BG = Color(0xFF04060A)
private val CINEMA_CARD = Color(0xFF101520)
private val GLASS_SURFACE = Color(0x4A232B3A)
private val GLASS_SURFACE_FOCUSED = Color(0x8838445A)
private val GLASS_TAG = Color(0x46242C3B)
private val GLASS_LINE = Color(0x36FFFFFF)
private val FOCUS_RING = Color(0xF2FFFFFF)

/**
 * Netflix × Chillio Movies experience: full-bleed crossfading hero backdrop
 * flowing behind the floating navbar, crisp uppercase title + glass metadata
 * tags + Play/Details pills, landscape Continue Watching shelf, and multi-row
 * 2:3 poster shelves with luminous focus scale.
 */
@Composable
fun MoviesTab(model: AppModel, navigator: Navigator) {
    val source = model.sources.firstOrNull { it.kind == SourceKind.XTREAM }
    if (source == null) {
        EmptyState("Add an Xtream source in Sources to browse Movies.")
        return
    }
    var categories by remember(source.id) { mutableStateOf<List<XtreamCategory>?>(null) }
    var selectedCat by remember(source.id) { mutableStateOf<XtreamCategory?>(null) }
    val shelves = remember(source.id) { mutableStateMapOf<String, List<XtreamVodStream>>() }
    var heroMovie by remember(source.id) { mutableStateOf<XtreamVodStream?>(null) }
    var heroInfo by remember(source.id) { mutableStateOf<XtreamVodInfo?>(null) }
    var searchQuery by remember(source.id) { mutableStateOf("") }
    var error by remember(source.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(source.id) {
        try {
            val cats = model.vodCategories(source)
            categories = cats
            if (selectedCat == null) selectedCat = cats.firstOrNull()
        } catch (_: Exception) {
            error = "Couldn't load movie categories."
        }
    }

    // Load the selected shelf first, then preload several additional shelves for Netflix-style scrolling.
    LaunchedEffect(source.id, selectedCat?.id, categories) {
        val cat = selectedCat ?: return@LaunchedEffect
        if (!shelves.containsKey(cat.id)) {
            val loaded = try {
                model.vodStreams(source, cat.id)
            } catch (_: Exception) {
                emptyList()
            }
            shelves[cat.id] = loaded
        }
        val primaryList = shelves[cat.id].orEmpty()
        if (heroMovie == null || primaryList.none { it.id == heroMovie?.id }) {
            primaryList.firstOrNull()?.let { heroMovie = it }
        }
        val extraCats = categories.orEmpty().filter { it.id != cat.id }.take(5)
        for (extra in extraCats) {
            if (shelves.containsKey(extra.id)) continue
            launch {
                val loaded = try {
                    model.vodStreams(source, extra.id)
                } catch (_: Exception) {
                    emptyList()
                }
                shelves[extra.id] = loaded
            }
        }
    }

    // Debounced metadata lookup so the hero displays real 16:9 backdrops, plot, year & runtime.
    LaunchedEffect(source.id, heroMovie?.id) {
        val movie = heroMovie ?: return@LaunchedEffect
        val cached = model.cachedVodInfo(source, movie.id)
        if (cached != null) {
            heroInfo = cached
            return@LaunchedEffect
        }
        heroInfo = null
        delay(220)
        heroInfo = try {
            model.vodInfo(source, movie.id)
        } catch (_: Exception) {
            null
        }
    }

    val continueItems = model.watchProgress.filter { it.sourceId == source.id }
    val cats = categories
    if (error != null) {
        EmptyState(error!!)
        return
    }
    if (cats == null) {
        Box(Modifier.fillMaxSize().background(CINEMA_BG), contentAlignment = Alignment.Center) {
            Spinner(Modifier.size(44.dp))
        }
        return
    }
    if (cats.isEmpty()) {
        EmptyState("No movie categories found on ${source.label}.")
        return
    }

    val activeCat = selectedCat ?: cats.first()
    val primaryMovies = shelves[activeCat.id]
    val extraCats = remember(cats, activeCat.id) { cats.filter { it.id != activeCat.id }.take(5) }
    val hero = heroMovie
    val heroBackdrop = heroInfo?.backdropUrl ?: hero?.iconUrl
    val heroProgress = hero?.let { model.progressFor("movie:${source.id}:${it.id}") }

    fun playMovieNow(movie: XtreamVodStream, info: XtreamVodInfo?) {
        val ext = info?.containerExtension ?: movie.containerExtension
        val url = model.vodStreamUrl(source, movie.id, ext) ?: return
        val progressKey = "movie:${source.id}:${movie.id}"
        val prog = model.progressFor(progressKey)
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
                startPositionMs = prog?.positionMs ?: 0L,
            ),
        )
    }

    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(CINEMA_BG)) {
        CinematicBackdrop(imageUrl = heroBackdrop)

        // Start strictly below the floating top navbar (y = 86dp) so D-pad Down
        // cleanly enters the scrollable list while the backdrop bleeds behind the bar.
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 86.dp),
            contentPadding = PaddingValues(top = 18.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (hero != null) {
                item("hero") {
                    val tags = buildHeroTags(
                        year = heroInfo?.releaseDate?.take(4) ?: extractYearFromTitle(hero.name),
                        quality = detectQualityBadge(hero.name, heroInfo?.containerExtension ?: hero.containerExtension),
                        rating = hero.rating,
                        genre = heroInfo?.genre?.split(",", "/")?.firstOrNull()?.trim(),
                        duration = formatDuration(heroInfo?.duration),
                    )
                    HeroBillboard(
                        title = cleanDisplayTitle(hero.name),
                        tags = tags,
                        synopsis = heroInfo?.plot?.takeIf { it.isNotBlank() },
                        playLabel = if (heroProgress != null) "Resume" else "Play",
                        onFocused = { scrollScope.launch { listState.animateScrollToItem(0) } },
                        onPlay = { playMovieNow(hero, heroInfo) },
                        onDetails = { navigator.push(Screen.MovieDetail(source.id, hero)) },
                    )
                }
            }

            if (continueItems.isNotEmpty()) {
                item("continue") {
                    ContinueWatchingShelf(continueItems) { item ->
                        val url = if (item.kind == "episode") {
                            model.seriesEpisodeUrl(source, item.itemId, item.extension)
                        } else {
                            item.itemId.toIntOrNull()?.let { model.vodStreamUrl(source, it, item.extension) }
                        } ?: return@ContinueWatchingShelf
                        navigator.push(
                            Screen.VodPlayer(
                                sourceId = source.id,
                                progressKey = item.key,
                                kind = item.kind,
                                itemId = item.itemId,
                                title = item.title,
                                subtitle = item.subtitle,
                                imageUrl = item.imageUrl,
                                extension = item.extension,
                                streamUrl = url,
                                startPositionMs = item.positionMs,
                            ),
                        )
                    }
                }
            }

            val savedMovies = model.watchlist.filter { it.sourceId == source.id && it.kind == "movie" }
            if (savedMovies.isNotEmpty()) {
                item("watchlist-movies") {
                    PosterShelf(
                        title = "♥ My Watchlist",
                        items = savedMovies,
                        key = { "wl:${it.key}" },
                        titleOf = { cleanDisplayTitle(it.title) },
                        imageOf = { it.imageUrl },
                        onFocus = { },
                        onClick = { item ->
                            val movie = XtreamVodStream(
                                id = item.itemId,
                                name = item.title,
                                iconUrl = item.imageUrl,
                                rating = item.rating,
                                containerExtension = item.extension,
                            )
                            navigator.push(Screen.MovieDetail(source.id, movie))
                        },
                    )
                }
            }

            item("vod-search-bar") {
                Row(
                    modifier = Modifier.padding(horizontal = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassFilterPill(
                        label = if (searchQuery.isBlank()) "🔍 Search Movies" else "🔍 \"$searchQuery\"",
                        selected = searchQuery.isNotBlank(),
                        onClick = {
                            navigator.push(
                                Screen.EnterText(
                                    TextEntry("Search movies", searchQuery, TextKind.PLAIN, hint = "Title or keyword") { q ->
                                        searchQuery = q.trim()
                                    },
                                ),
                            )
                        },
                    )
                    if (searchQuery.isNotBlank()) {
                        GlassFilterPill(
                            label = "✕ Clear",
                            selected = false,
                            onClick = { searchQuery = "" },
                        )
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                val matches = shelves.values.flatten().distinctBy { it.id }
                    .filter { it.name.contains(searchQuery, ignoreCase = true) }
                item("search-results-movies") {
                    if (matches.isEmpty()) {
                        Text(
                            "No loaded movies match \"$searchQuery\".",
                            color = Palette.mute,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(horizontal = 48.dp),
                        )
                    } else {
                        PosterShelf(
                            title = "Search Results (${matches.size})",
                            items = matches.take(50),
                            key = { "sr:${it.id}" },
                            titleOf = { cleanDisplayTitle(it.name) },
                            imageOf = { it.iconUrl },
                            onFocus = { heroMovie = it },
                            onClick = { navigator.push(Screen.MovieDetail(source.id, it)) },
                        )
                    }
                }
            }

            item("primary:${activeCat.id}") {
                if (primaryMovies == null) {
                    Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                        Spinner(Modifier.size(36.dp))
                    }
                } else if (primaryMovies.isEmpty()) {
                    Text(
                        "No movies in ${activeCat.name}.",
                        color = Palette.mute,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 48.dp),
                    )
                } else {
                    PosterShelf(
                        title = activeCat.name,
                        items = primaryMovies.take(50),
                        key = { it.id },
                        titleOf = { cleanDisplayTitle(it.name) },
                        imageOf = { it.iconUrl },
                        onFocus = { heroMovie = it },
                        onClick = { navigator.push(Screen.MovieDetail(source.id, it)) },
                    )
                }
            }

            if (cats.size > 1) {
                item("categories") {
                    CategoryFilterShelf(
                        categories = cats,
                        selectedId = activeCat.id,
                        onSelect = { selectedCat = it },
                    )
                }
            }

            for (cat in extraCats) {
                val list = shelves[cat.id]
                if (!list.isNullOrEmpty()) {
                    item("shelf:${cat.id}") {
                        PosterShelf(
                            title = cat.name,
                            items = list.take(30),
                            key = { "${cat.id}:${it.id}" },
                            titleOf = { cleanDisplayTitle(it.name) },
                            imageOf = { it.iconUrl },
                            onFocus = { heroMovie = it },
                            onClick = { navigator.push(Screen.MovieDetail(source.id, it)) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Netflix × Chillio Shows (Series) experience: mirrors MoviesTab with full-bleed
 * hero backdrop, Play/Details pills, Continue Watching, and multi-row poster shelves.
 */
@Composable
fun ShowsTab(model: AppModel, navigator: Navigator) {
    val source = model.sources.firstOrNull { it.kind == SourceKind.XTREAM }
    if (source == null) {
        EmptyState("Add an Xtream source in Sources to browse Shows.")
        return
    }
    val scope = rememberCoroutineScope()
    var categories by remember(source.id) { mutableStateOf<List<XtreamCategory>?>(null) }
    var selectedCat by remember(source.id) { mutableStateOf<XtreamCategory?>(null) }
    val shelves = remember(source.id) { mutableStateMapOf<String, List<XtreamSeries>>() }
    var heroShow by remember(source.id) { mutableStateOf<XtreamSeries?>(null) }
    var heroInfo by remember(source.id) { mutableStateOf<XtreamSeriesInfo?>(null) }
    var searchQuery by remember(source.id) { mutableStateOf("") }
    var error by remember(source.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(source.id) {
        try {
            val cats = model.seriesCategories(source)
            categories = cats
            if (selectedCat == null) selectedCat = cats.firstOrNull()
        } catch (_: Exception) {
            error = "Couldn't load show categories."
        }
    }

    LaunchedEffect(source.id, selectedCat?.id, categories) {
        val cat = selectedCat ?: return@LaunchedEffect
        if (!shelves.containsKey(cat.id)) {
            val loaded = try {
                model.series(source, cat.id)
            } catch (_: Exception) {
                emptyList()
            }
            shelves[cat.id] = loaded
        }
        val primaryList = shelves[cat.id].orEmpty()
        if (heroShow == null || primaryList.none { it.id == heroShow?.id }) {
            primaryList.firstOrNull()?.let { heroShow = it }
        }
        val extraCats = categories.orEmpty().filter { it.id != cat.id }.take(5)
        for (extra in extraCats) {
            if (shelves.containsKey(extra.id)) continue
            launch {
                val loaded = try {
                    model.series(source, extra.id)
                } catch (_: Exception) {
                    emptyList()
                }
                shelves[extra.id] = loaded
            }
        }
    }

    LaunchedEffect(source.id, heroShow?.id) {
        val show = heroShow ?: return@LaunchedEffect
        val cached = model.cachedSeriesInfo(source, show.id)
        if (cached != null) {
            heroInfo = cached
            return@LaunchedEffect
        }
        heroInfo = null
        delay(240)
        heroInfo = try {
            model.seriesInfo(source, show.id)
        } catch (_: Exception) {
            null
        }
    }

    val continueEpisodes = model.watchProgress.filter { it.kind == "episode" && it.sourceId == source.id }
    val cats = categories
    if (error != null) {
        EmptyState(error!!)
        return
    }
    if (cats == null) {
        Box(Modifier.fillMaxSize().background(CINEMA_BG), contentAlignment = Alignment.Center) {
            Spinner(Modifier.size(44.dp))
        }
        return
    }
    if (cats.isEmpty()) {
        EmptyState("No show categories found on ${source.label}.")
        return
    }

    val activeCat = selectedCat ?: cats.first()
    val primaryShows = shelves[activeCat.id]
    val extraCats = remember(cats, activeCat.id) { cats.filter { it.id != activeCat.id }.take(5) }
    val hero = heroShow
    val heroBackdrop = heroInfo?.backdropUrl ?: hero?.backdropUrl ?: hero?.coverUrl

    fun playFirstOrResumeEpisode(show: XtreamSeries) {
        scope.launch {
            val loaded = heroInfo ?: try {
                model.seriesInfo(source, show.id)
            } catch (_: Exception) {
                null
            }
            val firstSeason = loaded?.seasons?.firstOrNull()
            val episodes = firstSeason?.let { loaded.episodesBySeason[it] }.orEmpty()
            val ep = episodes.firstOrNull()
            val url = ep?.let { model.seriesEpisodeUrl(source, it.id, it.containerExtension) }
            if (ep != null && url != null) {
                val nextEp = episodes.getOrNull(1)
                val pKey = "ep:${source.id}:${ep.id}"
                val prog = model.progressFor(pKey)
                navigator.push(
                    Screen.VodPlayer(
                        sourceId = source.id,
                        progressKey = pKey,
                        kind = "episode",
                        itemId = ep.id,
                        title = show.name,
                        subtitle = "S${ep.season} · E${ep.episodeNum} · ${ep.title}",
                        imageUrl = ep.coverUrl ?: show.backdropUrl ?: show.coverUrl,
                        extension = ep.containerExtension,
                        streamUrl = url,
                        startPositionMs = prog?.positionMs ?: 0L,
                        nextEpisodeTitle = nextEp?.let { "S${it.season} · E${it.episodeNum} · ${it.title}" },
                        nextEpisodeUrl = nextEp?.let { model.seriesEpisodeUrl(source, it.id, it.containerExtension) },
                        nextEpisodeId = nextEp?.id,
                        nextEpisodeExt = nextEp?.containerExtension,
                    ),
                )
            } else {
                navigator.push(Screen.SeriesDetail(source.id, show))
            }
        }
    }

    val listState = rememberLazyListState()

    Box(Modifier.fillMaxSize().background(CINEMA_BG)) {
        CinematicBackdrop(imageUrl = heroBackdrop)

        // Start strictly below the floating top navbar (y = 86dp) so D-pad Down
        // cleanly enters the scrollable list while the backdrop bleeds behind the bar.
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 86.dp),
            contentPadding = PaddingValues(top = 18.dp, bottom = 56.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (hero != null) {
                item("hero") {
                    val seasonCount = heroInfo?.seasons?.size?.takeIf { it > 0 }?.let {
                        if (it == 1) "1 Season" else "$it Seasons"
                    }
                    val tags = buildHeroTags(
                        year = (heroInfo?.releaseDate ?: hero.releaseDate)?.take(4) ?: extractYearFromTitle(hero.name),
                        quality = detectQualityBadge(hero.name, null),
                        rating = hero.rating,
                        genre = (heroInfo?.genre ?: hero.genre)?.split(",", "/")?.firstOrNull()?.trim(),
                        duration = seasonCount,
                    )
                    HeroBillboard(
                        title = cleanDisplayTitle(hero.name),
                        tags = tags,
                        synopsis = (heroInfo?.plot ?: hero.plot)?.takeIf { it.isNotBlank() },
                        playLabel = "Play",
                        onFocused = { scope.launch { listState.animateScrollToItem(0) } },
                        onPlay = { playFirstOrResumeEpisode(hero) },
                        onDetails = { navigator.push(Screen.SeriesDetail(source.id, hero)) },
                    )
                }
            }

            if (continueEpisodes.isNotEmpty()) {
                item("continue") {
                    ContinueWatchingShelf(continueEpisodes) { item ->
                        val url = model.seriesEpisodeUrl(source, item.itemId, item.extension) ?: return@ContinueWatchingShelf
                        navigator.push(
                            Screen.VodPlayer(
                                sourceId = source.id,
                                progressKey = item.key,
                                kind = "episode",
                                itemId = item.itemId,
                                title = item.title,
                                subtitle = item.subtitle,
                                imageUrl = item.imageUrl,
                                extension = item.extension,
                                streamUrl = url,
                                startPositionMs = item.positionMs,
                            ),
                        )
                    }
                }
            }

            val savedShows = model.watchlist.filter { it.sourceId == source.id && it.kind == "series" }
            if (savedShows.isNotEmpty()) {
                item("watchlist-shows") {
                    PosterShelf(
                        title = "♥ My Watchlist",
                        items = savedShows,
                        key = { "wls:${it.key}" },
                        titleOf = { cleanDisplayTitle(it.title) },
                        imageOf = { it.imageUrl },
                        onFocus = { },
                        onClick = { item ->
                            val show = XtreamSeries(
                                id = item.itemId,
                                name = item.title,
                                coverUrl = item.imageUrl,
                                rating = item.rating,
                            )
                            navigator.push(Screen.SeriesDetail(source.id, show))
                        },
                    )
                }
            }

            item("shows-search-bar") {
                Row(
                    modifier = Modifier.padding(horizontal = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlassFilterPill(
                        label = if (searchQuery.isBlank()) "🔍 Search Shows" else "🔍 \"$searchQuery\"",
                        selected = searchQuery.isNotBlank(),
                        onClick = {
                            navigator.push(
                                Screen.EnterText(
                                    TextEntry("Search shows", searchQuery, TextKind.PLAIN, hint = "Title or keyword") { q ->
                                        searchQuery = q.trim()
                                    },
                                ),
                            )
                        },
                    )
                    if (searchQuery.isNotBlank()) {
                        GlassFilterPill(
                            label = "✕ Clear",
                            selected = false,
                            onClick = { searchQuery = "" },
                        )
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                val matches = shelves.values.flatten().distinctBy { it.id }
                    .filter { it.name.contains(searchQuery, ignoreCase = true) }
                item("search-results-shows") {
                    if (matches.isEmpty()) {
                        Text(
                            "No loaded shows match \"$searchQuery\".",
                            color = Palette.mute,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(horizontal = 48.dp),
                        )
                    } else {
                        PosterShelf(
                            title = "Search Results (${matches.size})",
                            items = matches.take(50),
                            key = { "srs:${it.id}" },
                            titleOf = { cleanDisplayTitle(it.name) },
                            imageOf = { it.coverUrl },
                            onFocus = { heroShow = it },
                            onClick = { navigator.push(Screen.SeriesDetail(source.id, it)) },
                        )
                    }
                }
            }

            item("primary:${activeCat.id}") {
                if (primaryShows == null) {
                    Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                        Spinner(Modifier.size(36.dp))
                    }
                } else if (primaryShows.isEmpty()) {
                    Text(
                        "No shows in ${activeCat.name}.",
                        color = Palette.mute,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(horizontal = 48.dp),
                    )
                } else {
                    PosterShelf(
                        title = activeCat.name,
                        items = primaryShows.take(50),
                        key = { it.id },
                        titleOf = { cleanDisplayTitle(it.name) },
                        imageOf = { it.coverUrl },
                        onFocus = { heroShow = it },
                        onClick = { navigator.push(Screen.SeriesDetail(source.id, it)) },
                    )
                }
            }

            if (cats.size > 1) {
                item("categories") {
                    CategoryFilterShelf(
                        categories = cats,
                        selectedId = activeCat.id,
                        onSelect = { selectedCat = it },
                    )
                }
            }

            for (cat in extraCats) {
                val list = shelves[cat.id]
                if (!list.isNullOrEmpty()) {
                    item("shelf:${cat.id}") {
                        PosterShelf(
                            title = cat.name,
                            items = list.take(30),
                            key = { "${cat.id}:${it.id}" },
                            titleOf = { cleanDisplayTitle(it.name) },
                            imageOf = { it.coverUrl },
                            onFocus = { heroShow = it },
                            onClick = { navigator.push(Screen.SeriesDetail(source.id, it)) },
                        )
                    }
                }
            }
        }
    }
}

/** Movie detail screen matching the Netflix × Chillio hero language. */
@Composable
fun MovieDetailScreen(screen: Screen.MovieDetail, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId) ?: return
    val movie = screen.movie
    var info by remember(movie.id) { mutableStateOf(model.cachedVodInfo(source, movie.id)) }
    LaunchedEffect(movie.id) {
        if (info == null) {
            info = try {
                model.vodInfo(source, movie.id)
            } catch (_: Exception) {
                XtreamVodInfo()
            }
        }
    }
    val progressKey = "movie:${source.id}:${movie.id}"
    val progress = model.progressFor(progressKey)
    val ext = info?.containerExtension ?: movie.containerExtension

    fun launch(startMs: Long) {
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
                startPositionMs = startMs,
                cast = info?.cast,
                director = info?.director,
            ),
        )
    }

    Box(Modifier.fillMaxSize().background(CINEMA_BG)) {
        CinematicBackdrop(imageUrl = info?.backdropUrl ?: movie.iconUrl, fullHeight = true)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 56.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("movie-hero") {
                Column {
                    Text(
                        cleanDisplayTitle(movie.name).uppercase(),
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.6.sp,
                        lineHeight = 40.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(0.58f),
                    )
                    Spacer(Modifier.height(12.dp))
                    val tags = buildHeroTags(
                        year = info?.releaseDate?.take(4) ?: extractYearFromTitle(movie.name),
                        quality = detectQualityBadge(movie.name, ext),
                        rating = movie.rating,
                        genre = info?.genre?.split(",", "/")?.firstOrNull()?.trim(),
                        duration = formatDuration(info?.duration),
                    )
                    if (tags.isNotEmpty()) {
                        MetadataTagRow(tags)
                        Spacer(Modifier.height(14.dp))
                    }
                    Text(
                        info?.plot?.takeIf { it.isNotBlank() } ?: "Loading details…",
                        color = Color(0xFFD2DAE6),
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(0.56f),
                    )
                    Spacer(Modifier.height(22.dp))
                    val wlKey = "movie:${source.id}:${movie.id}"
                    val inWatchlist = model.isInWatchlist(wlKey)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (progress != null) {
                            HeroPrimaryButton("Resume · ${progress.minutesLeft}m left") { launch(progress.positionMs) }
                            HeroSecondaryButton("Play from start") { launch(0L) }
                        } else {
                            HeroPrimaryButton("Play") { launch(0L) }
                        }
                        HeroSecondaryButton(if (inWatchlist) "✓ In Watchlist" else "♥ Watchlist") {
                            model.toggleWatchlist(
                                WatchlistItem(
                                    key = wlKey,
                                    sourceId = source.id,
                                    kind = "movie",
                                    itemId = movie.id,
                                    title = movie.name,
                                    imageUrl = movie.iconUrl ?: info?.backdropUrl,
                                    rating = movie.rating,
                                    extension = ext,
                                ),
                            )
                        }
                    }
                }
            }

            item("movie-cast") {
                Spacer(Modifier.height(6.dp))
                CastShelf(
                    title = "Cast & Crew",
                    showTitle = cleanDisplayTitle(movie.name),
                    rawCast = info?.cast,
                    director = info?.director,
                    onSelectActor = { actor ->
                        navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId))
                    },
                )
            }
        }
    }
}

/** Series detail screen with full-bleed backdrop, glass season pills, and thumbnail episode cards. */
@Composable
fun SeriesDetailScreen(screen: Screen.SeriesDetail, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId) ?: return
    val series = screen.series
    var info by remember(series.id) { mutableStateOf(model.cachedSeriesInfo(source, series.id)) }
    var selectedSeason by remember(series.id) { mutableIntStateOf(info?.seasons?.firstOrNull() ?: 1) }

    LaunchedEffect(series.id) {
        if (info == null) {
            val loaded = try {
                model.seriesInfo(source, series.id)
            } catch (_: Exception) {
                XtreamSeriesInfo()
            }
            info = loaded
            loaded.seasons.firstOrNull()?.let { selectedSeason = it }
        }
    }

    Box(Modifier.fillMaxSize().background(CINEMA_BG)) {
        CinematicBackdrop(imageUrl = info?.backdropUrl ?: series.backdropUrl ?: series.coverUrl, fullHeight = true)

        Column(Modifier.fillMaxSize().padding(horizontal = 52.dp, vertical = 34.dp)) {
            Text(
                cleanDisplayTitle(series.name).uppercase(),
                color = Color.White,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.7f),
            )
            val tags = buildHeroTags(
                year = (info?.releaseDate ?: series.releaseDate)?.take(4) ?: extractYearFromTitle(series.name),
                quality = detectQualityBadge(series.name, null),
                rating = series.rating,
                genre = (info?.genre ?: series.genre)?.split(",", "/")?.firstOrNull()?.trim(),
                duration = info?.seasons?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 Season" else "$it Seasons" },
            )
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                MetadataTagRow(tags)
            }
            val plot = info?.plot ?: series.plot
            if (!plot.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    plot,
                    color = Color(0xFFC5CFDF),
                    fontSize = 14.5.sp,
                    lineHeight = 21.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.62f),
                )
            }
            Spacer(Modifier.height(18.dp))
            val loaded = info
            if (loaded == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(40.dp)) }
            } else if (loaded.seasons.isEmpty()) {
                EmptyState("No episodes listed for this show.")
            } else {
                val wlKey = "series:${source.id}:${series.id}"
                val inWatchlist = model.isInWatchlist(wlKey)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item("wl-toggle") {
                        GlassFilterPill(
                            label = if (inWatchlist) "✓ In Watchlist" else "♥ Watchlist",
                            selected = inWatchlist,
                            onClick = {
                                model.toggleWatchlist(
                                    WatchlistItem(
                                        key = wlKey,
                                        sourceId = source.id,
                                        kind = "series",
                                        itemId = series.id,
                                        title = series.name,
                                        imageUrl = series.coverUrl ?: series.backdropUrl,
                                        rating = series.rating,
                                    ),
                                )
                            },
                        )
                    }
                    items(loaded.seasons, key = { it }) { season ->
                        GlassFilterPill(
                            label = "Season $season",
                            selected = season == selectedSeason,
                            onClick = { selectedSeason = season },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                val episodes = loaded.episodesBySeason[selectedSeason].orEmpty()
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
                ) {
                    item("series-cast") {
                        CastShelf(
                            title = "Cast & Actors",
                            showTitle = cleanDisplayTitle(series.name),
                            rawCast = loaded.cast ?: series.cast,
                            director = loaded.director ?: series.director,
                            onSelectActor = { actor ->
                                navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId))
                            },
                        )
                    }
                    items(episodes, key = { it.id }) { ep ->
                        val pKey = "ep:${source.id}:${ep.id}"
                        val prog = model.progressFor(pKey)
                        EpisodeCard(
                            ep = ep,
                            fallbackImage = series.backdropUrl ?: series.coverUrl,
                            progress = prog,
                        ) {
                            val url = model.seriesEpisodeUrl(source, ep.id, ep.containerExtension) ?: return@EpisodeCard
                            val epIdx = episodes.indexOf(ep)
                            val remaining = if (epIdx >= 0) {
                                episodes.drop(epIdx + 1).mapNotNull { upcoming ->
                                    val upcomingUrl = model.seriesEpisodeUrl(source, upcoming.id, upcoming.containerExtension) ?: return@mapNotNull null
                                    Screen.VodEpisode(
                                        id = upcoming.id,
                                        title = "S${upcoming.season} · E${upcoming.episodeNum} · ${upcoming.title}",
                                        url = upcomingUrl,
                                        extension = upcoming.containerExtension,
                                    )
                                }
                            } else {
                                emptyList()
                            }
                            val nextEp = remaining.firstOrNull()
                            navigator.push(
                                Screen.VodPlayer(
                                    sourceId = source.id,
                                    progressKey = pKey,
                                    kind = "episode",
                                    itemId = ep.id,
                                    title = series.name,
                                    subtitle = "S${ep.season} · E${ep.episodeNum} · ${ep.title}",
                                    imageUrl = ep.coverUrl ?: series.backdropUrl ?: series.coverUrl,
                                    extension = ep.containerExtension,
                                    streamUrl = url,
                                    startPositionMs = prog?.positionMs ?: 0L,
                                    nextEpisodeTitle = nextEp?.title,
                                    nextEpisodeUrl = nextEp?.url,
                                    nextEpisodeId = nextEp?.id,
                                    nextEpisodeExt = nextEp?.extension,
                                    upNextQueue = remaining,
                                    cast = loaded.cast ?: series.cast,
                                    director = loaded.director ?: series.director,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-bleed edge-to-edge cinematic artwork with multi-stop left & bottom dark
 * vignette scrims, blending seamlessly into the pure obsidian shelf background.
 */
@Composable
private fun CinematicBackdrop(imageUrl: String?, fullHeight: Boolean = false) {
    Box(
        Modifier
            .fillMaxWidth()
            .fillMaxHeight(if (fullHeight) 1f else 0.72f),
    ) {
        Crossfade(
            targetState = imageUrl,
            animationSpec = tween(420),
            label = "heroBackdrop",
            modifier = Modifier.fillMaxSize(),
        ) { url ->
            if (url != null) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(Color(0xFF1A2438), CINEMA_BG),
                            ),
                        ),
                )
            }
        }
        // Left-to-right cinema vignette: solid dark behind the left text, vivid artwork on the right.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.00f to CINEMA_BG,
                        0.28f to Color(0xF504060A),
                        0.45f to Color(0xC804060A),
                        0.63f to Color(0x3804060A),
                        0.82f to Color.Transparent,
                    ),
                ),
        )
        // Bottom fade seamlessly melting the hero art into the dark shelf area.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.48f to Color.Transparent,
                        0.78f to Color(0xCC04060A),
                        1.00f to CINEMA_BG,
                    ),
                ),
        )
    }
}

/**
 * Open, borderless Netflix × Chillio hero billboard over the left vignette:
 * uppercase display title, frosted glass metadata tags, 2-line plot, and
 * solid white Play + frosted glass Details pill buttons.
 */
@Composable
private fun HeroBillboard(
    title: String,
    tags: List<String>,
    synopsis: String?,
    playLabel: String,
    onFocused: () -> Unit = {},
    onPlay: () -> Unit,
    onDetails: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp)
            .padding(top = 8.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title.uppercase(),
            color = Color.White,
            fontSize = 36.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.6.sp,
            lineHeight = 40.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(0.52f),
        )
        if (tags.isNotEmpty()) {
            MetadataTagRow(tags)
        }
        if (!synopsis.isNullOrBlank()) {
            Text(
                synopsis,
                color = Color(0xFFCCD4E0),
                fontSize = 14.5.sp,
                lineHeight = 21.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.46f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            HeroPrimaryButton(label = playLabel, onFocused = onFocused, onClick = onPlay)
            HeroSecondaryButton(label = "Details", onFocused = onFocused, onClick = onDetails)
        }
    }
}

@Composable
private fun MetadataTagRow(tags: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        tags.forEach { tag ->
            Text(
                tag,
                color = Color(0xE6E4EAF4),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GLASS_TAG)
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(6.dp))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
    }
}

/** Crisp solid-white primary Play/Resume pill with luminous focus halo. */
@Composable
private fun HeroPrimaryButton(label: String, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .then(
                if (focused) {
                    Modifier.shadow(
                        elevation = 18.dp,
                        shape = shape,
                        ambientColor = Color(0xCCFFFFFF),
                        spotColor = Color(0xCCFFFFFF),
                    )
                } else {
                    Modifier
                },
            ),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White,
            contentColor = Color(0xFF080B10),
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF080B10),
            pressedContainerColor = Color(0xFFE6ECF5),
            pressedContentColor = Color(0xFF080B10),
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.07f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(2.5.dp, Color(0xFF3CF0A0)), shape = shape),
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 24.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("▶", color = Color(0xFF080B10), fontSize = 12.sp, fontWeight = FontWeight.Black)
            Text(label, color = Color(0xFF080B10), fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Frosted translucent dark glass secondary button ("Details" / "Play from start"). */
@Composable
private fun HeroSecondaryButton(label: String, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier.onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused()
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = GLASS_SURFACE,
            contentColor = Color.White,
            focusedContainerColor = GLASS_SURFACE_FOCUSED,
            focusedContentColor = Color.White,
            pressedContainerColor = GLASS_SURFACE_FOCUSED,
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.06f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x45FFFFFF)), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, FOCUS_RING), shape = shape),
        ),
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 11.dp),
        )
    }
}

/**
 * Continue Watching landscape shelf matching the reference image: 16:9 card with
 * top-right frosted badge (`38m left` / `S2 · E4`), slim white bottom progress
 * bar inside the frame, and clean title below the thumbnail.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ContinueWatchingShelf(items: List<WatchProgress>, onOpen: (WatchProgress) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Continue Watching",
            color = Color.White,
            fontSize = 17.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(items, key = { it.key }) { item ->
                ContinueWatchingCard(item = item, onClick = { onOpen(item) })
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(item: WatchProgress, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(160), label = "cwScale")
    val shape = RoundedCornerShape(12.dp)
    val badgeText = remember(item.kind, item.subtitle, item.minutesLeft) {
        if (item.kind == "episode") {
            extractSeasonEpisodeBadge(item.subtitle) ?: "${item.minutesLeft}m left"
        } else {
            "${item.minutesLeft}m left"
        }
    }

    Column(Modifier.width(222.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
                .scale(scale)
                .onFocusChanged { focused = it.isFocused }
                .then(
                    if (focused) {
                        Modifier.shadow(16.dp, shape, ambientColor = Color(0x88FFFFFF), spotColor = Color(0x88FFFFFF))
                    } else {
                        Modifier
                    },
                ),
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = CINEMA_CARD,
                contentColor = Color.White,
                focusedContainerColor = CINEMA_CARD,
                focusedContentColor = Color.White,
                pressedContainerColor = CINEMA_CARD,
                pressedContentColor = Color.White,
            ),
            scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.98f),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0x24FFFFFF)), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, FOCUS_RING), shape = shape),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (item.imageUrl != null) {
                    AsyncImage(
                        model = item.imageUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.55f to Color.Transparent,
                                1.00f to Color(0xBA04060A),
                            ),
                        ),
                )
                Text(
                    badgeText,
                    color = Color(0xF2FFFFFF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xB3101520))
                        .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0x45FFFFFF)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(item.fraction.coerceAtLeast(0.06f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.White),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            cleanDisplayTitle(item.title),
            color = if (focused) Color.White else Color(0xFFDDE4F0),
            fontSize = 13.5.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Tall 2:3 clean poster shelf matching the Netflix × Chillio bottom row. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun <T> PosterShelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    titleOf: (T) -> String,
    imageOf: (T) -> String?,
    onFocus: (T) -> Unit,
    onClick: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            color = Color.White,
            fontSize = 17.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(items, key = key) { item ->
                PosterCard(
                    title = titleOf(item),
                    imageUrl = imageOf(item),
                    onFocus = { onFocus(item) },
                    onClick = { onClick(item) },
                )
            }
        }
    }
}

@Composable
private fun PosterCard(
    title: String,
    imageUrl: String?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, tween(160), label = "posterScale")
    val shape = RoundedCornerShape(14.dp)

    Column(Modifier.width(146.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp)
                .scale(scale)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .then(
                    if (focused) {
                        Modifier.shadow(20.dp, shape, ambientColor = Color(0xAAFFFFFF), spotColor = Color(0xAAFFFFFF))
                    } else {
                        Modifier
                    },
                ),
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = CINEMA_CARD,
                contentColor = Color.White,
                focusedContainerColor = CINEMA_CARD,
                focusedContentColor = Color.White,
                pressedContainerColor = CINEMA_CARD,
                pressedContentColor = Color.White,
            ),
            scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.98f),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0x1EFFFFFF)), shape = shape),
                focusedBorder = Border(BorderStroke(2.5.dp, FOCUS_RING), shape = shape),
            ),
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                    Text(
                        title,
                        color = Color(0xFF9AA5B8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            title,
            color = if (focused) Color.White else Color(0xFF9AA5B8),
            fontSize = 12.5.sp,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CategoryFilterShelf(
    categories: List<XtreamCategory>,
    selectedId: String,
    onSelect: (XtreamCategory) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Browse Categories",
            color = Color(0xFFB8C2D4),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(categories, key = { it.id }) { cat ->
                GlassFilterPill(
                    label = cat.name,
                    selected = cat.id == selectedId,
                    onClick = { onSelect(cat) },
                )
            }
        }
    }
}

@Composable
private fun GlassFilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    val bg = when {
        selected -> Color.White
        focused -> GLASS_SURFACE_FOCUSED
        else -> GLASS_SURFACE
    }
    val fg = if (selected) Color(0xFF080B10) else Color.White
    Surface(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = fg,
            focusedContainerColor = if (selected) Color.White else GLASS_SURFACE_FOCUSED,
            focusedContentColor = fg,
            pressedContainerColor = bg,
            pressedContentColor = fg,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.05f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) Color.White else GLASS_LINE), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, FOCUS_RING), shape = shape),
        ),
    ) {
        Text(
            label,
            color = fg,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun EpisodeCard(
    ep: XtreamEpisode,
    fallbackImage: String?,
    progress: WatchProgress?,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x381A2232),
            contentColor = Color.White,
            focusedContainerColor = Color(0x70283448),
            focusedContentColor = Color.White,
            pressedContainerColor = Color(0x70283448),
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.015f, pressedScale = 0.99f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x26FFFFFF)), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, FOCUS_RING), shape = shape),
        ),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier
                    .width(142.dp)
                    .height(80.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CINEMA_CARD),
            ) {
                val thumb = ep.coverUrl ?: fallbackImage
                if (thumb != null) {
                    AsyncImage(model = thumb, contentDescription = ep.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Text(
                    "S${ep.season} · E${ep.episodeNum}",
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xB3080B10))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                if (progress != null) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(6.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0x45FFFFFF)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress.fraction.coerceAtLeast(0.06f))
                                .fillMaxHeight()
                                .background(Color.White),
                        )
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    ep.title,
                    color = Color.White,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ep.plot?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        color = Color(0xFFB4BFCE),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            formatDuration(ep.duration)?.let { dur ->
                Text(
                    dur,
                    color = if (focused) Color.White else Color(0xFF9AA5B8),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxSize().background(CINEMA_BG), contentAlignment = Alignment.Center) {
        Text(message, color = Palette.mute, fontSize = 16.sp)
    }
}

private fun buildHeroTags(
    year: String?,
    quality: String?,
    rating: String?,
    genre: String?,
    duration: String?,
): List<String> = buildList {
    year?.takeIf { it.length == 4 && it.all(Char::isDigit) }?.let { add(it) }
    quality?.takeIf { it.isNotBlank() }?.let { add(it) }
    formatRating(rating)?.let { add("★ $it") }
    val detail = listOfNotNull(genre?.takeIf { it.isNotBlank() }, duration?.takeIf { it.isNotBlank() }).joinToString(" · ")
    if (detail.isNotBlank()) add(detail)
}

private fun formatRating(raw: String?): String? {
    val num = raw?.trim()?.toDoubleOrNull() ?: return raw?.trim()?.takeIf { it.isNotBlank() }
    if (num <= 0.0) return null
    return String.format(java.util.Locale.US, "%.1f", num)
}

private fun formatDuration(raw: String?): String? {
    val s = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val parts = s.split(":")
    if (parts.size == 3) {
        val h = parts[0].toIntOrNull() ?: return s
        val m = parts[1].toIntOrNull() ?: return s
        return when {
            h > 0 && m > 0 -> "${h}h ${m.toString().padStart(2, '0')}m"
            h > 0 -> "${h}h"
            m > 0 -> "${m}m"
            else -> null
        }
    }
    return s
}

private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
private val EP_REGEX = Regex("""S(\d+)\s*[·•\-\s]*E(\d+)""", RegexOption.IGNORE_CASE)

private fun extractYearFromTitle(name: String): String? =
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

/** Strips common IPTV prefix tags like `EN - ` or `[4K]` so hero display titles read cleanly. */
private fun cleanDisplayTitle(name: String): String = name
    .replace(Regex("""^\s*(?:[A-Z]{2,3}\s*[-|:]\s*)"""), "")
    .replace(Regex("""\s*\((?:19|20)\d{2}\)\s*$"""), "")
    .trim()
    .ifBlank { name.trim() }
