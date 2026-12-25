package com.buddyhug.couchside.ui

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Scale
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.TopTen
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.orNull
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The hero's place in a screen's [FocusMemory]. */
internal const val VOD_HERO = "hero"

/** How long each title stays, while the remote is somewhere else. */
private const val TURN_AFTER_MS = 9_000L

/** Titles flicked past don't get their details read. */
private const val REST_MS = 200L

private val HERO_HEIGHT = 232.dp

/** How much of the hero's width its picture takes, from the right. */
private const val PICTURE_PART = 0.66f

/** The hero's ground, which its picture fades into. */
private val GROUND = Color(0xFF171A22)

/** One title in a hero: its place in its list, and what the list is, such as "Top 10 · Trending right now". */
internal class HeroPick(val source: SourceConfig, val item: PosterItem, val rank: Int, val label: String) {
    val key: String get() = "${source.id}:${if (item is PosterItem.Movie) "movie" else "show"}:${item.id}"
}

/** What a hero says about a title, over its picture. */
private data class HeroDetails(val wideUrl: String?, val facts: List<String>, val plot: String?)

/**
 * The top ten of [kind] on [source]: null while it loads, and empty when there's
 * none, or no [source] with movies and shows.
 */
@Composable
internal fun rememberTopTen(kind: VodKind, model: AppModel, source: SourceConfig?): List<HeroPick>? {
    val filter = model.channelFilter
    var top by remember(source?.id, kind, filter) { mutableStateOf(source?.let { model.vod.cachedTopTen(kind, it, filter) }) }
    LaunchedEffect(source?.id, kind, filter, model.vod.changes) {
        if (source != null) top = orNull { model.vod.topTen(kind, source, filter) } ?: top ?: TopTen.NONE
    }
    return remember(top, source) {
        if (source == null) return@remember emptyList()
        top?.run { items.mapIndexed { i, item -> HeroPick(source, item, i + 1, "Top ${items.size} ${kind.label.lowercase()} · $category") } }
    }
}

/**
 * A wide card that goes through [picks], turning by itself until the remote is on it. Then Left
 * and Right turn it, round and round, and OK opens the title. Null [picks] are still loading,
 * and hold the card's place.
 */
@Composable
internal fun VodHero(picks: List<HeroPick>?, model: AppModel, focus: FocusMemory, onOpen: (HeroPick) -> Unit) {
    val place = Modifier.padding(horizontal = SIDE).fillMaxWidth().height(HERO_HEIGHT)
    if (picks == null) {
        Box(place.background(Palette.card, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) { Spinner(Modifier.size(32.dp)) }
        return
    }
    // Kept with the screen, so Back from a title comes back to it.
    var at by rememberSaveable { mutableIntStateOf(0) }
    val index = at.coerceIn(picks.indices)
    val pick = picks[index]
    var focused by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(index, focused, picks.size) {
        if (focused || picks.size < 2) return@LaunchedEffect
        delay(TURN_AFTER_MS)
        at = (index + 1) % picks.size
    }
    // The next title's details and picture, once this one's are here, so turning to it shows it at once.
    LaunchedEffect(pick.key) {
        delay(REST_MS)
        loadDetails(pick, model)
        loadDetails(picks[(index + 1) % picks.size], model).wideUrl?.let {
            SingletonImageLoader.get(context).enqueue(heroPicture(context, it))
        }
    }

    FocusSurface(
        onClick = { onOpen(pick) },
        modifier = place
            .remembersFocus(focus, VOD_HERO)
            .onPreviewKeyEvent { event ->
                val by = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) at = (index + by).mod(picks.size)
                true
            },
        shape = RoundedCornerShape(18.dp),
        color = GROUND,
        focusedColor = GROUND,
        grow = 1.01f,
        clips = true,
    ) { hasFocus ->
        LaunchedEffect(hasFocus) { focused = hasFocus }
        Crossfade(pick, Modifier.fillMaxSize(), tween(420), label = "hero") { shown ->
            HeroFace(shown, rememberDetails(shown, model))
        }
        HeroDots(index, picks.size, hasFocus, Modifier.align(Alignment.BottomEnd))
    }
}

/** Asks for a hero's wide picture ahead of time, no larger than the hero shows it: a source's own can be a whole 4K frame. */
internal fun heroPicture(context: Context, url: String): ImageRequest {
    val screen = context.resources.displayMetrics
    val width = (screen.widthPixels - 2 * SIDE.value * screen.density) * PICTURE_PART
    return ImageRequest.Builder(context)
        .data(url)
        .size(width.roundToInt(), (HERO_HEIGHT.value * screen.density).roundToInt())
        .scale(Scale.FILL)
        .precision(Precision.INEXACT)
        .build()
}

/**
 * A title's details, at once when they're here or kept on the Shield. A category's list has all there is
 * to say of a show. A movie's source is asked for them once the hero rests on it, and so is a show's when
 * its row has no plot, as in a list of everything the source has.
 */
@Composable
private fun rememberDetails(pick: HeroPick, model: AppModel): HeroDetails? {
    var details by remember(pick) {
        mutableStateOf(
            when (val item = pick.item) {
                is PosterItem.Movie -> model.vod.cachedMovie(pick.source, item.id)?.let { movieDetails(item, it) }
                is PosterItem.Show -> showDetails(item, model.vod.cachedShow(pick.source, item.id))
            },
        )
    }
    LaunchedEffect(pick, model.vod.changes) {
        val item = pick.item
        if (details == null && item is PosterItem.Movie) {
            details = model.vod.keptMovie(pick.source, item.id)?.let { movieDetails(item, it) }
            if (details == null) delay(REST_MS)
        }
        if (item is PosterItem.Show && details?.plot == null) {
            val kept = model.vod.keptShow(pick.source, item.id)
            if (kept == null) delay(REST_MS) else details = showDetails(item, kept)
        }
        details = loadDetails(pick, model)
    }
    return details
}

private suspend fun loadDetails(pick: HeroPick, model: AppModel): HeroDetails = when (val item = pick.item) {
    is PosterItem.Movie -> movieDetails(item, orNull { model.vod.movie(pick.source, item.id) })
    is PosterItem.Show -> showDetails(item, if (item.show.plot == null) orNull { model.vod.show(pick.source, item.id) } else null)
}

private fun movieDetails(item: PosterItem.Movie, info: XtreamVodInfo?) = HeroDetails(
    info?.wideUrl,
    listOfNotNull(year(info?.releaseDate) ?: extractYearFromTitle(item.name), firstGenre(info?.genre), formatDuration(info?.duration), stars(item)),
    info?.plot,
)

/** What the list says of a show, and for what it doesn't, the show's own details when they're here. */
private fun showDetails(item: PosterItem.Show, info: XtreamSeriesInfo?) = HeroDetails(
    item.show.backdropUrl ?: info?.backdropUrl,
    listOfNotNull(
        year(item.show.releaseDate ?: info?.releaseDate) ?: extractYearFromTitle(item.name),
        firstGenre(item.show.genre ?: info?.genre),
        stars(item),
    ),
    item.show.plot ?: info?.plot,
)

private fun stars(item: PosterItem) = formatRating(item.rating)?.let { "★ $it" }

/** One title: its place and words at the left, over a wide picture, or beside its poster when it has none. */
@Composable
private fun HeroFace(pick: HeroPick, details: HeroDetails?) {
    Box(Modifier.fillMaxSize().background(GROUND)) {
        if (details?.wideUrl != null) {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(PICTURE_PART)) {
                AsyncImage(model = details.wideUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.horizontalGradient(0f to GROUND, 0.55f to GROUND.copy(alpha = 0.25f), 1f to Color.Transparent))
                        .background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to GROUND.copy(alpha = 0.7f))),
                )
            }
        } else if (details != null && pick.item.imageUrl != null) {
            AsyncImage(
                model = pick.item.imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 210.dp, top = 18.dp, bottom = 18.dp)
                    .fillMaxHeight()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(10.dp)),
            )
        }
        Column(Modifier.fillMaxHeight().padding(start = 26.dp, top = 20.dp, bottom = 18.dp).width(440.dp)) {
            ShelfLabel(pick.label)
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${pick.rank}",
                    color = Palette.accent,
                    fontSize = 58.sp,
                    lineHeight = 60.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 16.dp),
                )
                Text(
                    pick.item.title,
                    color = Palette.text,
                    fontSize = 28.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pick.item.isNew) {
                    Text(
                        "NEW",
                        color = Color(0xFF06140E),
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(Palette.accent, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
                    )
                }
                Text(details?.facts.orEmpty().joinToString(" · "), color = Palette.mute, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
            }
            details?.plot?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    color = Palette.text,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** Which title of how many, with what the remote does here while it's on the hero. */
@Composable
private fun HeroDots(index: Int, count: Int, focused: Boolean, modifier: Modifier) {
    Row(
        modifier.padding(14.dp).background(Color(0x99101217), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (focused) Text("‹", color = Color.White, fontSize = 14.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 3.dp))
        repeat(count) { i ->
            Box(Modifier.height(5.dp).width(if (i == index) 16.dp else 5.dp).background(if (i == index) Color.White else Color(0x73FFFFFF), CircleShape))
        }
        if (focused) Text("›", color = Color.White, fontSize = 14.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 3.dp))
    }
}
