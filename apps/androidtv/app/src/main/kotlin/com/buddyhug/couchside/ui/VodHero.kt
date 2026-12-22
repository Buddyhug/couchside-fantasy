package com.buddyhug.couchside.ui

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
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.xtream.VodPicks
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.delay

/** The hero's place in a screen's [FocusMemory]. */
internal const val VOD_HERO = "hero"

private const val HERO_SIZE = 10

/** How long each title stays, while the remote is somewhere else. */
private const val TURN_AFTER_MS = 9_000L

/** Titles flicked past don't get their details read. */
private const val REST_MS = 200L

private val HERO_HEIGHT = 232.dp

/** The hero's ground, which its picture fades into. */
private val GROUND = Color(0xFF171A22)

/** One title in a hero: its place in its list, and what the list is, such as "Top 10 · Trending right now". */
internal class HeroPick(val source: SourceConfig, val item: PosterItem, val rank: Int, val label: String) {
    val key: String get() = "${source.id}:${item.screen::class.simpleName}:${item.id}"
}

/** What a hero says about a title, over its picture. */
private class HeroDetails(val wideUrl: String?, val facts: List<String>, val plot: String?)

/**
 * The top ten of [kind] on [source] ([VodPicks]): null while it loads, and empty when there's
 * none, or no [source] with movies and shows.
 */
@Composable
internal fun rememberTopTen(kind: VodKind, model: AppModel, source: SourceConfig?): List<HeroPick>? {
    val filter = model.channelFilter

    fun picks(name: String, ranked: Boolean, posters: List<PosterItem>): List<HeroPick> {
        val top = VodPicks.top(posters, ranked, HERO_SIZE, PosterItem::title, PosterItem::rating)
        return top.mapIndexed { i, item -> HeroPick(source!!, item, i + 1, "Top ${top.size} ${kind.label.lowercase()} · $name") }
    }

    var top by remember(source?.id, kind, filter) {
        val category = source?.let { model.cachedCategories(kind, it) }?.let { VodPicks.topCategory(it, filter) }
        val posters = category?.let { model.cachedPosters(kind, source, it.id) }
        mutableStateOf(if (source == null) emptyList() else posters?.let { picks(category.label, VodPicks.isRanked(category), it) })
    }
    LaunchedEffect(source?.id, kind, filter) {
        if (top != null || source == null) return@LaunchedEffect
        top = orNull {
            VodPicks.topCategory(model.categories(kind, source), filter)?.let { category ->
                picks(category.label, VodPicks.isRanked(category), model.posters(kind, source, category.id))
            }
        }.orEmpty()
    }
    return top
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
        Box(place.clip(RoundedCornerShape(18.dp)).background(Palette.card), contentAlignment = Alignment.Center) { Spinner(Modifier.size(32.dp)) }
        return
    }
    // Kept with the screen, so Back from a title comes back to it.
    var at by rememberSaveable { mutableIntStateOf(0) }
    val index = at.coerceIn(picks.indices)
    val pick = picks[index]
    var focused by remember { mutableStateOf(false) }
    val details = remember { mutableStateMapOf<String, HeroDetails>() }
    val context = LocalContext.current

    LaunchedEffect(index, focused, picks.size) {
        if (focused || picks.size < 2) return@LaunchedEffect
        delay(TURN_AFTER_MS)
        at = (index + 1) % picks.size
    }
    // This title's details, then the next one's with its picture, so turning to it shows it at once.
    LaunchedEffect(pick.key) {
        delay(REST_MS)
        for (one in listOf(pick, picks[(index + 1) % picks.size])) {
            if (one.key !in details) details[one.key] = heroDetails(one, model)
        }
        details[picks[(index + 1) % picks.size].key]?.wideUrl?.let {
            SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(it).build())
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
    ) { hasFocus ->
        LaunchedEffect(hasFocus) { focused = hasFocus }
        Crossfade(pick, Modifier.fillMaxSize(), tween(420), label = "hero") { shown ->
            HeroFace(shown, details[shown.key])
        }
        HeroDots(index, picks.size, hasFocus, Modifier.align(Alignment.BottomEnd))
    }
}

private suspend fun heroDetails(pick: HeroPick, model: AppModel): HeroDetails {
    val rating = formatRating(pick.item.rating)?.let { "★ $it" }
    return when (val screen = pick.item.screen) {
        is Screen.MovieDetail -> {
            val info = orNull { model.vodInfo(pick.source, screen.movie.id) }
            HeroDetails(
                info?.wideUrl,
                listOfNotNull(year(info?.releaseDate) ?: extractYearFromTitle(screen.movie.name), firstGenre(info?.genre), formatDuration(info?.duration), rating),
                info?.plot,
            )
        }
        is Screen.SeriesDetail -> {
            val show = screen.series
            HeroDetails(
                show.backdropUrl,
                listOfNotNull(year(show.releaseDate) ?: extractYearFromTitle(show.name), firstGenre(show.genre), rating),
                show.plot,
            )
        }
        else -> HeroDetails(null, listOfNotNull(rating), null)
    }
}

/** One title: its place and words at the left, over a wide picture, or beside its poster when it has none. */
@Composable
private fun HeroFace(pick: HeroPick, details: HeroDetails?) {
    Box(Modifier.fillMaxSize().background(GROUND)) {
        if (details?.wideUrl != null) {
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.66f)) {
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
                        modifier = Modifier.clip(CircleShape).background(Palette.accent).padding(horizontal = 7.dp, vertical = 1.dp),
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
        modifier.padding(14.dp).clip(CircleShape).background(Color(0x99101217)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (focused) Text("‹", color = Color.White, fontSize = 14.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 3.dp))
        repeat(count) { i ->
            Box(Modifier.height(5.dp).width(if (i == index) 16.dp else 5.dp).clip(CircleShape).background(if (i == index) Color.White else Color(0x73FFFFFF)))
        }
        if (focused) Text("›", color = Color.White, fontSize = 14.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 3.dp))
    }
}
