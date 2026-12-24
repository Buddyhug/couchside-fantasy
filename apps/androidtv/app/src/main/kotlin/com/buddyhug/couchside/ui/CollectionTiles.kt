package com.buddyhug.couchside.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.vod.FilledCollection
import com.buddyhug.couchside.core.vod.VodCollections
import com.buddyhug.couchside.model.PosterItem

/** TMDB's lists of what a streaming service has are JustWatch's, and it asks to be named with them. */
internal const val JUST_WATCH = "Streaming catalog from JustWatch"

private const val ACROSS = 5

internal fun collectionKey(id: String) = "collection:$id"

/** The themed collections, as rows of wide tiles over what's left of the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollectionGrid(collections: List<FilledCollection<PosterItem>>, focus: FocusMemory, onOpen: (FilledCollection<PosterItem>) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(ACROSS),
        state = rememberLazyGridState(ROWS_AROUND),
        modifier = Modifier.fillMaxSize().padding(top = 9.dp).sidewaysStaysInside(),
        // Room at the sides for the tile that grows, or its ring is cut off.
        contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 7.dp, bottom = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        items(collections, key = { it.collection.id }) { item ->
            CollectionTile(item, Modifier.remembersFocus(focus, collectionKey(item.collection.id))) { onOpen(item) }
        }
    }
}

/** A collection's name over a picture from one of its titles, washed in the collection's color. */
@Composable
private fun CollectionTile(item: FilledCollection<PosterItem>, modifier: Modifier, onClick: () -> Unit) {
    val color = remember(item) { VodCollections.argb(item.collection.tint)?.let { Color(it) } ?: TILE }
    val wash = remember(color) { Brush.verticalGradient(0f to color.copy(alpha = 0.22f), 0.35f to color.copy(alpha = 0.42f), 0.7f to color.copy(alpha = 0.8f), 1f to color.copy(alpha = 0.95f)) }
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f),
        shape = RoundedCornerShape(12.dp),
        color = color,
        focusedColor = color,
        grow = 1.05f,
        clips = true,
    ) {
        if (item.pictureUrl != null) {
            AsyncImage(model = item.pictureUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(wash))
        Text(
            item.collection.title,
            color = Color.White,
            fontSize = 16.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}
