package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.buddyhug.couchside.model.AppModel

private val CHILLIO_ACCENT = Color(0xFF3CF0A0)
private val CHILLIO_GLASS = Color(0x1EFFFFFF)
private val CHILLIO_LINE = Color(0x28FFFFFF)
private val CHILLIO_CARD = Color(0xFF10141E)

/** Chillio-style Movies browsing tab: Hero Showcase, Continue Watching, Category pills & 2:3 Poster shelf. */
@Composable
fun MoviesTab(model: AppModel, navigator: Navigator) {
    val source = model.sources.firstOrNull { it.kind == SourceKind.XTREAM }
    if (source == null) {
        EmptyState("Add an Xtream source in Sources to browse Movies.")
        return
    }
    var categories by remember(source.id) { mutableStateOf<List<XtreamCategory>?>(null) }
    var selectedCat by remember(source.id) { mutableStateOf<XtreamCategory?>(null) }
    var movies by remember(source.id, selectedCat?.id) { mutableStateOf<List<XtreamVodStream>?>(null) }
    var heroMovie by remember { mutableStateOf<XtreamVodStream?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(source.id) {
        try {
            val cats = model.vodCategories(source)
            categories = cats
            if (selectedCat == null) selectedCat = cats.firstOrNull()
        } catch (e: Exception) {
            error = "Couldn't load movie categories."
        }
    }
    LaunchedEffect(source.id, selectedCat?.id) {
        val cat = selectedCat ?: return@LaunchedEffect
        movies = null
        try {
            val loaded = model.vodStreams(source, cat.id)
            movies = loaded
            if (heroMovie == null || loaded.none { it.id == heroMovie?.id }) {
                heroMovie = loaded.firstOrNull()
            }
        } catch (_: Exception) {
            movies = emptyList()
        }
    }

    val continueMovies = model.watchProgress.filter { it.kind == "movie" && it.sourceId == source.id }
    val cats = categories
    if (error != null) {
        EmptyState(error!!)
        return
    }
    if (cats == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
        return
    }
    if (cats.isEmpty()) {
        EmptyState("No movie categories found on ${source.label}.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        heroMovie?.let { hero ->
            item("hero") {
                ChillioHeroCard(
                    title = hero.name,
                    imageUrl = hero.iconUrl,
                    pills = listOfNotNull(selectedCat?.name, hero.rating?.let { "★ $it" }, hero.containerExtension?.uppercase()),
                    subtitle = "Press OK to open details or start watching.",
                    onPlay = { navigator.push(Screen.MovieDetail(source.id, hero)) },
                )
            }
        }
        if (continueMovies.isNotEmpty()) {
            item("continue") {
                ContinueWatchingShelf(continueMovies) { item ->
                    val vodId = item.itemId.toIntOrNull() ?: return@ContinueWatchingShelf
                    val url = model.vodStreamUrl(source, vodId, item.extension) ?: return@ContinueWatchingShelf
                    navigator.push(
                        Screen.VodPlayer(
                            sourceId = source.id,
                            progressKey = item.key,
                            kind = "movie",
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
        item("categories") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(cats, key = { it.id }) { cat ->
                    GlassPill(
                        label = cat.name,
                        selected = cat.id == selectedCat?.id,
                        onClick = { selectedCat = cat },
                    )
                }
            }
        }
        item("posters") {
            val list = movies
            if (list == null) {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(36.dp)) }
            } else if (list.isEmpty()) {
                Text("No movies in ${selectedCat?.name.orEmpty()}.", color = Palette.mute, fontSize = 15.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(selectedCat?.name.orEmpty(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(list.take(60), key = { it.id }) { movie ->
                            PosterCard(
                                title = movie.name,
                                imageUrl = movie.iconUrl,
                                badge = movie.rating?.let { "★ $it" },
                                onFocus = { heroMovie = movie },
                                onClick = { navigator.push(Screen.MovieDetail(source.id, movie)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Chillio-style Shows (Series) browsing tab. */
@Composable
fun ShowsTab(model: AppModel, navigator: Navigator) {
    val source = model.sources.firstOrNull { it.kind == SourceKind.XTREAM }
    if (source == null) {
        EmptyState("Add an Xtream source in Sources to browse Shows.")
        return
    }
    var categories by remember(source.id) { mutableStateOf<List<XtreamCategory>?>(null) }
    var selectedCat by remember(source.id) { mutableStateOf<XtreamCategory?>(null) }
    var shows by remember(source.id, selectedCat?.id) { mutableStateOf<List<XtreamSeries>?>(null) }
    var heroShow by remember { mutableStateOf<XtreamSeries?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(source.id) {
        try {
            val cats = model.seriesCategories(source)
            categories = cats
            if (selectedCat == null) selectedCat = cats.firstOrNull()
        } catch (_: Exception) {
            error = "Couldn't load show categories."
        }
    }
    LaunchedEffect(source.id, selectedCat?.id) {
        val cat = selectedCat ?: return@LaunchedEffect
        shows = null
        try {
            val loaded = model.series(source, cat.id)
            shows = loaded
            if (heroShow == null || loaded.none { it.id == heroShow?.id }) {
                heroShow = loaded.firstOrNull()
            }
        } catch (_: Exception) {
            shows = emptyList()
        }
    }

    val continueEpisodes = model.watchProgress.filter { it.kind == "episode" && it.sourceId == source.id }
    val cats = categories
    if (error != null) {
        EmptyState(error!!)
        return
    }
    if (cats == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
        return
    }
    if (cats.isEmpty()) {
        EmptyState("No show categories found on ${source.label}.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        heroShow?.let { hero ->
            item("hero") {
                ChillioHeroCard(
                    title = hero.name,
                    imageUrl = hero.backdropUrl ?: hero.coverUrl,
                    pills = listOfNotNull(selectedCat?.name, hero.rating?.let { "★ $it" }, hero.releaseDate?.take(4)),
                    subtitle = hero.plot ?: "Press OK to browse seasons and episodes.",
                    onPlay = { navigator.push(Screen.SeriesDetail(source.id, hero)) },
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
        item("categories") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(cats, key = { it.id }) { cat ->
                    GlassPill(
                        label = cat.name,
                        selected = cat.id == selectedCat?.id,
                        onClick = { selectedCat = cat },
                    )
                }
            }
        }
        item("posters") {
            val list = shows
            if (list == null) {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) { Spinner(Modifier.size(36.dp)) }
            } else if (list.isEmpty()) {
                Text("No shows in ${selectedCat?.name.orEmpty()}.", color = Palette.mute, fontSize = 15.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(selectedCat?.name.orEmpty(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(list.take(60), key = { it.id }) { show ->
                            PosterCard(
                                title = show.name,
                                imageUrl = show.coverUrl,
                                badge = show.rating?.let { "★ $it" },
                                onFocus = { heroShow = show },
                                onClick = { navigator.push(Screen.SeriesDetail(source.id, show)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Movie detail screen with frosted Chillio layout, synopsis, and Play / Resume. */
@Composable
fun MovieDetailScreen(screen: Screen.MovieDetail, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId) ?: return
    val movie = screen.movie
    var info by remember(movie.id) { mutableStateOf<XtreamVodInfo?>(null) }
    LaunchedEffect(movie.id) {
        info = try {
            model.vodInfo(source, movie.id)
        } catch (_: Exception) {
            XtreamVodInfo()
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
            ),
        )
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF06080D))) {
        val bg = info?.backdropUrl ?: movie.iconUrl
        if (bg != null) {
            AsyncImage(
                model = bg,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.horizontalGradient(listOf(Color(0xF206080D), Color(0xCC06080D), Color(0x5506080D)))),
            )
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 48.dp), verticalArrangement = Arrangement.Center) {
            Text(movie.name, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOfNotNull(
                    info?.releaseDate?.take(4),
                    info?.duration,
                    movie.rating?.let { "★ $it" },
                    info?.genre,
                ).forEach { pill ->
                    Text(
                        pill,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(CHILLIO_GLASS)
                            .border(1.dp, CHILLIO_LINE, RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                info?.plot ?: "Loading details…",
                color = Color(0xFFD0D8E6),
                fontSize = 16.sp,
                lineHeight = 24.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.62f),
            )
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (progress != null) {
                    GlassPill("▶  Resume (${progress.minutesLeft}m left)", selected = true, onClick = { launch(progress.positionMs) })
                    GlassPill("Play from start", selected = false, onClick = { launch(0L) })
                } else {
                    GlassPill("▶  Play Movie", selected = true, onClick = { launch(0L) })
                }
            }
        }
    }
}

/** Series detail screen with Season selector pills and Episode list. */
@Composable
fun SeriesDetailScreen(screen: Screen.SeriesDetail, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId) ?: return
    val series = screen.series
    var info by remember(series.id) { mutableStateOf<XtreamSeriesInfo?>(null) }
    var selectedSeason by remember(series.id) { mutableIntStateOf(1) }

    LaunchedEffect(series.id) {
        val loaded = try {
            model.seriesInfo(source, series.id)
        } catch (_: Exception) {
            XtreamSeriesInfo()
        }
        info = loaded
        loaded.seasons.firstOrNull()?.let { selectedSeason = it }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF06080D))) {
        val bg = info?.backdropUrl ?: series.backdropUrl ?: series.coverUrl
        if (bg != null) {
            AsyncImage(model = bg, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color(0xD906080D)))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 52.dp, vertical = 34.dp)) {
            Text(series.name, color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val plot = info?.plot ?: series.plot
            if (!plot.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(plot, color = Color(0xFFB8C2D4), fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(0.75f))
            }
            Spacer(Modifier.height(18.dp))
            val loaded = info
            if (loaded == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(40.dp)) }
            } else if (loaded.seasons.isEmpty()) {
                EmptyState("No episodes listed for this show.")
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(loaded.seasons, key = { it }) { season ->
                        GlassPill("Season $season", selected = season == selectedSeason, onClick = { selectedSeason = season })
                    }
                }
                Spacer(Modifier.height(16.dp))
                val episodes = loaded.episodesBySeason[selectedSeason].orEmpty()
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
                    items(episodes, key = { it.id }) { ep ->
                        val pKey = "ep:${source.id}:${ep.id}"
                        val prog = model.progressFor(pKey)
                        EpisodeRow(ep, prog) {
                            val url = model.seriesEpisodeUrl(source, ep.id, ep.containerExtension) ?: return@EpisodeRow
                            val epIdx = episodes.indexOf(ep)
                            val nextEp = episodes.getOrNull(epIdx + 1)
                            navigator.push(
                                Screen.VodPlayer(
                                    sourceId = source.id,
                                    progressKey = pKey,
                                    kind = "episode",
                                    itemId = ep.id,
                                    title = series.name,
                                    subtitle = "S${ep.season} E${ep.episodeNum} · ${ep.title}",
                                    imageUrl = ep.coverUrl ?: series.coverUrl,
                                    extension = ep.containerExtension,
                                    streamUrl = url,
                                    startPositionMs = prog?.positionMs ?: 0L,
                                    nextEpisodeTitle = nextEp?.let { "S${it.season} E${it.episodeNum} · ${it.title}" },
                                    nextEpisodeUrl = nextEp?.let { model.seriesEpisodeUrl(source, it.id, it.containerExtension) },
                                    nextEpisodeId = nextEp?.id,
                                    nextEpisodeExt = nextEp?.containerExtension,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChillioHeroCard(
    title: String,
    imageUrl: String?,
    pills: List<String>,
    subtitle: String,
    onPlay: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(250.dp)
            .clip(shape)
            .background(CHILLIO_CARD)
            .border(if (focused) 2.dp else 1.dp, if (focused) CHILLIO_ACCENT else CHILLIO_LINE, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onPlay)
            .focusable(),
    ) {
        if (imageUrl != null) {
            AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(Color(0xEE06080D), Color(0xBB06080D), Color(0x3306080D)))),
        )
        Column(
            Modifier.align(Alignment.BottomStart).padding(28.dp).fillMaxWidth(0.65f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pills.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pills.forEach { pill ->
                        Text(
                            pill,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(CHILLIO_GLASS)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            Text(subtitle, color = Color(0xFFC4CEDF), fontSize = 13.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ContinueWatchingShelf(items: List<WatchProgress>, onOpen: (WatchProgress) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Continue Watching", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(items, key = { it.key }) { item ->
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(14.dp)
                Box(
                    Modifier
                        .width(260.dp)
                        .height(146.dp)
                        .clip(shape)
                        .background(CHILLIO_CARD)
                        .border(if (focused) 2.dp else 1.dp, if (focused) CHILLIO_ACCENT else CHILLIO_LINE, shape)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onOpen(item) }
                        .focusable(),
                ) {
                    if (item.imageUrl != null) {
                        AsyncImage(model = item.imageUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD06080D)))))
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp)) {
                        Text(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(item.subtitle, "${item.minutesLeft}m left").joinToString(" · "),
                            color = Color(0xFFB8C2D4),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(99.dp)).background(Color(0x33FFFFFF))) {
                            Box(Modifier.fillMaxWidth(item.fraction).fillMaxHeight().background(CHILLIO_ACCENT))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCard(
    title: String,
    imageUrl: String?,
    badge: String?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(148.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .clickable(onClick = onClick)
            .focusable(),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(214.dp)
                .clip(shape)
                .background(CHILLIO_CARD)
                .border(if (focused) 2.5.dp else 1.dp, if (focused) CHILLIO_ACCENT else CHILLIO_LINE, shape),
        ) {
            if (imageUrl != null) {
                AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(title, color = Color(0xFF94A3B8), fontSize = 13.sp, modifier = Modifier.padding(10.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (badge != null) {
                Text(
                    badge,
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC06080D))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            title,
            color = if (focused) Color.White else Color(0xFFB8C2D4),
            fontSize = 13.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EpisodeRow(ep: XtreamEpisode, progress: WatchProgress?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (focused) Color(0x283CF0A0) else CHILLIO_GLASS)
            .border(if (focused) 2.dp else 1.dp, if (focused) CHILLIO_ACCENT else CHILLIO_LINE, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("E${ep.episodeNum}", color = CHILLIO_ACCENT, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(42.dp))
        Column(Modifier.weight(1f)) {
            Text(ep.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ep.plot?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color(0xFFA8B3C5), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (progress != null) {
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth(0.35f).height(3.dp).clip(RoundedCornerShape(99.dp)).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(progress.fraction).fillMaxHeight().background(CHILLIO_ACCENT))
                }
            }
        }
        ep.duration?.let { Text(it, color = Color(0xFF94A3B8), fontSize = 12.5.sp) }
    }
}

@Composable
private fun GlassPill(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    val bg = when {
        focused -> CHILLIO_ACCENT
        selected -> Color.White
        else -> CHILLIO_GLASS
    }
    val fg = if (focused || selected) Color(0xFF06080D) else Color.White
    Text(
        label,
        color = fg,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (focused) CHILLIO_ACCENT else CHILLIO_LINE, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable()
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = Palette.mute, fontSize = 16.sp)
    }
}
