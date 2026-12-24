package com.buddyhug.couchside.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.vod.FoundCollection
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.PosterItem
import java.time.LocalDate

internal fun collectionKey(found: FoundCollection<PosterItem>) = "collection:${found.collection.id}"

@Composable
private fun rememberToday(): String = remember { LocalDate.now().toString() }

/** A series: its poster, with how many of its movies are here. */
@Composable
internal fun CollectionTile(found: FoundCollection<PosterItem>, modifier: Modifier, width: Dp? = 108.dp, onClick: () -> Unit) {
    PosterTile(
        found.collection.name,
        found.collection.poster ?: found.here.firstOrNull()?.second?.imageUrl,
        modifier,
        badge = "${found.here.size} movies",
        width = width,
        onClick = onClick,
    )
}

/** Every series the source has, by name, since there can be hundreds. The row on Movies has the best known first. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollectionsScreen(screen: Screen.Collections, navigator: Navigator) {
    val shown = remember(screen) {
        screen.found.sortedBy { it.collection.name.lowercase().removePrefix("the ") }
    }
    val focus = rememberFocusMemory(shown.firstOrNull()?.let(::collectionKey).orEmpty())
    Column(Modifier.fillMaxSize().padding(top = 28.dp)) {
        Text(
            "Collections",
            color = Palette.text,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = SIDE, end = SIDE, bottom = 10.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(ACROSS),
            state = rememberLazyGridState(ROWS_AROUND),
            modifier = Modifier.fillMaxSize().sidewaysStaysInside(),
            contentPadding = PaddingValues(start = SIDE, end = SIDE, top = 8.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(shown, key = ::collectionKey) { found ->
                CollectionTile(found, Modifier.remembersFocus(focus, collectionKey(found)), width = null) {
                    navigator.push(Screen.Collection(screen.sourceId, found))
                }
            }
        }
    }
}

/** A series: what it is, its movies in the order they came out, and the ones the source doesn't have. */
@Composable
internal fun CollectionScreen(screen: Screen.Collection, model: AppModel, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId) ?: return
    val found = screen.found
    val today = rememberToday()
    val years = remember(found) { found.here.associate { (part, item) -> item.id to part.year } }
    val movies = remember(found) { found.here.map { it.second }.distinctBy { it.id } }
    val focus = rememberFocusMemory(movies.firstOrNull()?.let { posterKey(SERIES, it) }.orEmpty())
    val missing = remember(found, today) { found.missingLines(today) }

    Backdrop(found.collection.backdrop ?: found.collection.poster)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 40.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item("about") {
            Column(Modifier.padding(horizontal = SIDE)) {
                TitleBlock(
                    title = found.collection.name,
                    facts = listOfNotNull(found.countText(today), found.yearsText(today), source.label),
                    plot = found.collection.overview,
                )
            }
        }
        item("movies") {
            TileShelf("In release order", movies, { posterKey(SERIES, it) }, focus) { item, modifier ->
                PosterTile(item.title, item.imageUrl, modifier, badge = years[item.id]?.toString()) { navigator.push(item.screen) }
            }
        }
        item("more") {
            Column(Modifier.padding(horizontal = SIDE), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (missing.isNotEmpty()) {
                    ShelfLabel("Not on ${source.label}")
                    // Nothing here takes focus, so it's one block that fits under the posters.
                    val more = missing.size - MISSING_SHOWN
                    Text(
                        missing.take(MISSING_SHOWN).joinToString("  ·  ") + if (more > 0) "  ·  and $more more" else "",
                        color = Palette.text,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.widthIn(max = 864.dp),
                    )
                }
                Text("Series information from TMDB", color = Palette.mute, fontSize = 11.sp)
            }
        }
    }
}

private const val SERIES = "series"

/** The most missing movies named. */
private const val MISSING_SHOWN = 8
