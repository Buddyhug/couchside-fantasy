package com.buddyhug.couchside.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.xtream.CastParser
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import com.buddyhug.couchside.data.ActorCredit
import com.buddyhug.couchside.data.ActorProfile
import com.buddyhug.couchside.data.ActorSummary
import com.buddyhug.couchside.data.MediaInsights
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.launch

/**
 * Reusable horizontal shelf of actor portrait cards.
 * Immediately renders [rawCast] names and hydrates portraits/character names from
 * [MediaInsights] in the background. Clicking any actor opens [Screen.Actor].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun CastShelf(
    title: String = "Cast & Actors",
    showTitle: String? = null,
    rawCast: String? = null,
    director: String? = null,
    preloaded: List<ActorSummary> = emptyList(),
    horizontalPadding: Int = 0,
    onSelectActor: (ActorSummary) -> Unit,
) {
    val parsedNames = remember(rawCast) { CastParser.parse(rawCast, limit = 16) }
    var fetchedCast by remember(showTitle) { mutableStateOf<List<ActorSummary>>(preloaded) }
    val wikiPhotos = remember(rawCast) { mutableStateMapOf<String, String>() }

    LaunchedEffect(showTitle, preloaded) {
        if (preloaded.isNotEmpty()) {
            fetchedCast = preloaded
            return@LaunchedEffect
        }
        val query = showTitle?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val insights = MediaInsights.programInsights(query)
        if (insights.cast.isNotEmpty()) {
            fetchedCast = insights.cast
        }
    }

    val actors: List<ActorSummary> = remember(parsedNames, fetchedCast, wikiPhotos.size) {
        if (fetchedCast.isNotEmpty() && parsedNames.isEmpty()) {
            fetchedCast
        } else {
            val byName = fetchedCast.associateBy { it.name.lowercase() }
            val merged = parsedNames.map { name ->
                val hit = byName[name.lowercase()]
                ActorSummary(
                    name = hit?.name ?: name,
                    photoUrl = hit?.photoUrl ?: wikiPhotos[name.lowercase()],
                    tvmazeId = hit?.tvmazeId,
                    characterName = hit?.characterName,
                )
            }
            if (merged.isNotEmpty()) merged else fetchedCast
        }
    }

    // Hydrate Wikipedia headshots for cast members that don't already have a TVMaze portrait.
    LaunchedEffect(parsedNames, fetchedCast) {
        val havePhotos = fetchedCast.mapNotNull { a -> a.photoUrl?.let { a.name.lowercase() } }.toSet()
        for (name in parsedNames.take(10)) {
            val key = name.lowercase()
            if (key in havePhotos || wikiPhotos.containsKey(key)) continue
            launch {
                val (photo, _) = MediaInsights.actorPortraitAndBio(name)
                if (photo != null) wikiPhotos[key] = photo
            }
        }
    }

    if (actors.isEmpty() && director.isNullOrBlank()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = horizontalPadding.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title.uppercase(),
                color = Color(0xFFB8C4D8),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
            )
            if (!director.isNullOrBlank()) {
                Text(
                    "Directed by $director",
                    color = Color(0xFF8A96AC),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actors.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = horizontalPadding.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(actors, key = { it.name.lowercase() }) { actor ->
                    ActorPortraitCard(actor = actor, onClick = { onSelectActor(actor) })
                }
            }
        }
    }
}

@Composable
internal fun ActorPortraitCard(
    actor: ActorSummary,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val initials = remember(actor.name) {
        actor.name.split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "?" }
    }

    Surface(
        onClick = onClick,
        modifier = Modifier
            .width(126.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x52121926),
            contentColor = Color.White,
            focusedContainerColor = Color(0xCC1E293B),
            focusedContentColor = Color.White,
            pressedContainerColor = Color(0xCC1E293B),
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.06f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x26FFFFFF)), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1A2334))
                    .border(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused) Palette.accent else Color(0x33FFFFFF),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (actor.photoUrl != null) {
                    AsyncImage(
                        model = actor.photoUrl,
                        contentDescription = actor.name,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        initials,
                        color = Palette.accent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(
                actor.name,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = if (focused) FontWeight.Bold else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = actor.characterName ?: actor.subtitle
            if (!sub.isNullOrBlank()) {
                Text(
                    sub,
                    color = Color(0xFF9AA8BE),
                    fontSize = 10.5.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * AnyTV / X-Ray style frosted-glass TV Insights overlay shown over a playing
 * live channel, movie, or episode. Displays title summary, director, and the
 * full cast with portraits & character names; clicking an actor opens [Screen.Actor].
 */
@Composable
internal fun TvInsightsOverlay(
    title: String,
    subtitle: String? = null,
    rawCast: String? = null,
    director: String? = null,
    onSelectActor: (ActorSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    var insights by remember(title) { mutableStateOf<com.buddyhug.couchside.data.ProgramInsights?>(null) }
    var loading by remember(title) { mutableStateOf(true) }
    val closeFocus = remember { FocusRequester() }

    LaunchedEffect(title) {
        loading = true
        insights = MediaInsights.programInsights(title)
        loading = false
    }

    LaunchedEffect(Unit) {
        try {
            closeFocus.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99030508)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp, vertical = 28.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xF0101724), Color(0xF5070B12)),
                    ),
                )
                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(24.dp))
                .padding(horizontal = 28.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            "✨  TV INSIGHTS",
                            color = Color.Black,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Palette.accent)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                subtitle,
                                color = Palette.mute,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        MediaInsights.stripTitleNoise(title),
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ActionButton(
                    "Close",
                    onClick = onDismiss,
                    modifier = Modifier.focusRequester(closeFocus),
                )
            }

            insights?.summary?.takeIf { it.isNotBlank() }?.let { bio ->
                Text(
                    bio,
                    color = Color(0xFFCCD6E6),
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val castCount = insights?.cast?.size ?: 0
            val rawCount = remember(rawCast) { CastParser.parse(rawCast).size }
            if (loading && rawCount == 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 12.dp),
                ) {
                    Spinner(Modifier.size(22.dp))
                    Text("Looking up cast & insights…", color = Palette.mute, fontSize = 14.sp)
                }
            } else if (castCount == 0 && rawCount == 0) {
                Text(
                    "No cast metadata found for this program yet.",
                    color = Palette.mute,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                CastShelf(
                    title = "Cast — Select an actor to see all their work",
                    showTitle = title,
                    rawCast = rawCast,
                    director = director,
                    preloaded = insights?.cast.orEmpty(),
                    onSelectActor = onSelectActor,
                )
            }
        }
    }
}

/**
 * Actor filmography screen: portrait, bio, every Movie & Show on the user's
 * Xtream sources featuring the actor, plus full TVMaze credits with Watch badges.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ActorScreen(
    screen: Screen.Actor,
    model: AppModel,
    navigator: Navigator,
) {
    val scope = rememberCoroutineScope()
    var profile by remember(screen.name) { mutableStateOf<ActorProfile?>(null) }
    var loading by remember(screen.name) { mutableStateOf(true) }
    var scanningCatalog by remember(screen.name) { mutableStateOf(false) }
    var catalogScanDone by remember(screen.name) { mutableStateOf(false) }

    LaunchedEffect(screen.name) {
        loading = true
        profile = MediaInsights.actorProfile(screen.name, screen.photoUrl, screen.tvmazeId)
        loading = false
    }

    val creditTitles = remember(profile) {
        profile?.credits?.map { it.title.lowercase() }?.toSet().orEmpty()
    }

    val matchedSeries: List<Pair<SourceConfig, XtreamSeries>> = remember(
        screen.name,
        creditTitles,
        catalogScanDone,
        model.sources,
    ) {
        model.allCachedSeries().filter { (src, s) ->
            CastParser.matches(s.cast, screen.name) ||
                CastParser.matches(model.cachedSeriesInfo(src, s.id)?.cast, screen.name) ||
                MediaInsights.stripTitleNoise(s.name).lowercase() in creditTitles
        }.distinctBy { it.first.id to it.second.id }
    }

    val matchedMovies: List<Pair<SourceConfig, XtreamVodStream>> = remember(
        screen.name,
        creditTitles,
        catalogScanDone,
        model.sources,
    ) {
        model.allCachedVodMovies().filter { (src, m) ->
            CastParser.matches(model.cachedVodInfo(src, m.id)?.cast, screen.name) ||
                MediaInsights.stripTitleNoise(m.name).lowercase() in creditTitles
        }.distinctBy { it.first.id to it.second.id }
    }

    val seriesByTitle = remember(matchedSeries) {
        matchedSeries.associateBy { MediaInsights.stripTitleNoise(it.second.name).lowercase() }
    }
    val moviesByTitle = remember(matchedMovies) {
        matchedMovies.associateBy { MediaInsights.stripTitleNoise(it.second.name).lowercase() }
    }

    val photoUrl = profile?.photoUrl ?: screen.photoUrl
    val initials = remember(screen.name) {
        screen.name.split(" ").filter { it.isNotBlank() }.take(2)
            .joinToString("") { it.first().uppercase() }.ifBlank { "?" }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0E1524), Color(0xFF060910), Color(0xFF04060A)),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 52.dp, vertical = 34.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item("actor-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(124.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF172032))
                            .border(2.dp, Palette.accent.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (photoUrl != null) {
                            AsyncImage(
                                model = photoUrl,
                                contentDescription = screen.name,
                                contentScale = ContentScale.Crop,
                                alignment = Alignment.TopCenter,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(initials, color = Palette.accent, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            screen.name.uppercase(),
                            color = Color.White,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.4.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = listOfNotNull(
                            profile?.country,
                            profile?.birthday?.let { "Born $it" },
                            profile?.credits?.size?.takeIf { it > 0 }?.let { "$it known credits" },
                        ).joinToString("  ·  ")
                        if (meta.isNotBlank()) {
                            Text(meta, color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            profile?.bio ?: if (loading) "Loading actor bio and filmography…" else "Select any title below to watch or explore.",
                            color = Color(0xFFCAD4E4),
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val xtreamSources = model.sources.filter { it.kind == SourceKind.XTREAM }
                        if (xtreamSources.isNotEmpty() && !catalogScanDone) {
                            Spacer(Modifier.height(4.dp))
                            ActionButton(
                                if (scanningCatalog) "Scanning full series catalog…" else "Scan full catalog for ${screen.name}",
                                onClick = {
                                    if (!scanningCatalog) {
                                        scanningCatalog = true
                                        scope.launch {
                                            for (src in xtreamSources) {
                                                try {
                                                    model.allSeries(src)
                                                } catch (_: Exception) {
                                                }
                                            }
                                            scanningCatalog = false
                                            catalogScanDone = true
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            if (matchedMovies.isNotEmpty() || matchedSeries.isNotEmpty()) {
                item("in-library") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "AVAILABLE IN YOUR LIBRARY (${matchedMovies.size + matchedSeries.size})",
                            color = Palette.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                        )
                        LazyRow(
                            modifier = Modifier.focusRestorer(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(matchedMovies, key = { "m:${it.first.id}:${it.second.id}" }) { (src, movie) ->
                                LibraryCreditCard(
                                    title = MediaInsights.stripTitleNoise(movie.name),
                                    badge = "MOVIE",
                                    imageUrl = movie.iconUrl,
                                    onClick = { navigator.push(Screen.MovieDetail(src.id, movie)) },
                                )
                            }
                            items(matchedSeries, key = { "s:${it.first.id}:${it.second.id}" }) { (src, show) ->
                                LibraryCreditCard(
                                    title = MediaInsights.stripTitleNoise(show.name),
                                    badge = "SERIES",
                                    imageUrl = show.coverUrl ?: show.backdropUrl,
                                    onClick = { navigator.push(Screen.SeriesDetail(src.id, show)) },
                                )
                            }
                        }
                    }
                }
            }

            val credits = profile?.credits.orEmpty()
            if (loading && credits.isEmpty()) {
                item("loading-credits") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Spinner(Modifier.size(24.dp))
                        Text("Loading filmography…", color = Palette.mute, fontSize = 14.sp)
                    }
                }
            } else if (credits.isNotEmpty()) {
                item("filmography") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "ALL CREDITS & FILMOGRAPHY (${credits.size})",
                            color = Color(0xFFB8C4D8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                        )
                        LazyRow(
                            modifier = Modifier.focusRestorer(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(credits, key = { "${it.title}:${it.year.orEmpty()}" }) { credit ->
                                val key = credit.title.lowercase()
                                val localSeries = seriesByTitle[key]
                                val localMovie = moviesByTitle[key]
                                CreditPosterCard(
                                    credit = credit,
                                    inLibrary = localSeries != null || localMovie != null,
                                    onClick = {
                                        when {
                                            localSeries != null -> navigator.push(Screen.SeriesDetail(localSeries.first.id, localSeries.second))
                                            localMovie != null -> navigator.push(Screen.MovieDetail(localMovie.first.id, localMovie.second))
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            } else if (!loading && matchedMovies.isEmpty() && matchedSeries.isEmpty()) {
                item("empty-credits") {
                    Text(
                        "No credits found yet. Try \"Scan full catalog\" above to search all shows on your source.",
                        color = Palette.mute,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryCreditCard(
    title: String,
    badge: String,
    imageUrl: String?,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.width(148.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0xFF141B29),
                contentColor = Color.White,
                focusedContainerColor = Color(0xFF1E293B),
                focusedContentColor = Color.White,
                pressedContainerColor = Color(0xFF1E293B),
                pressedContentColor = Color.White,
            ),
            scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.06f, pressedScale = 0.98f),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = shape),
                focusedBorder = Border(BorderStroke(2.5.dp, Palette.accent), shape = shape),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (imageUrl != null) {
                    AsyncImage(model = imageUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Text(
                    "▶ $badge",
                    color = Color.Black,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Palette.accent)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            color = if (focused) Color.White else Color(0xFFB8C4D8),
            fontSize = 12.5.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CreditPosterCard(
    credit: ActorCredit,
    inLibrary: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.width(142.dp)) {
        Surface(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(202.dp)
                .onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0xFF141B29),
                contentColor = Color.White,
                focusedContainerColor = Color(0xFF1E293B),
                focusedContentColor = Color.White,
                pressedContainerColor = Color(0xFF1E293B),
                pressedContentColor = Color.White,
            ),
            scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.06f, pressedScale = 0.98f),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, if (inLibrary) Palette.accent else Color.White), shape = shape),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (credit.imageUrl != null) {
                    AsyncImage(model = credit.imageUrl, contentDescription = credit.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                        Text(credit.title, color = Palette.mute, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 4)
                    }
                }
                if (inLibrary) {
                    Text(
                        "▶ WATCH",
                        color = Color.Black,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Palette.accent)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                } else if (!credit.year.isNullOrBlank()) {
                    Text(
                        credit.year,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xB3080B10))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            credit.title,
            color = if (focused) Color.White else Color(0xFFAAB6C8),
            fontSize = 12.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
