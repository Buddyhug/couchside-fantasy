package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.VodKind

/** One shelf of a page: a movie or show category whose name matched the page's words. */
private class PageShelf(val kind: VodKind, val category: XtreamCategory) {
    val key: String get() = "${kind.name}:${category.id}"
    var posters by mutableStateOf<List<PosterItem>?>(null)
}

private const val PAGE_SHELVES = 8
private const val PAGE_SHELF_LENGTH = 24

/**
 * A page of the viewer's own, such as Colombia: the live folders, then the movie and show categories
 * from the first Xtream source whose names hold any of the page's words.
 */
@Composable
internal fun CustomPageTab(
    page: CustomPage,
    model: AppModel,
    navigator: Navigator,
    focus: FocusMemory,
    tabKeys: Set<String>,
    tabKey: String,
) {
    val source = model.sources.firstOrNull { it.kind == SourceKind.XTREAM }
    if (source == null) {
        EmptyState("Add an Xtream source in Settings to fill ${page.title}.")
        return
    }
    val shelves = remember(source.id, page) { mutableStateListOf<PageShelf>() }
    var folders by remember(source.id, page) { mutableStateOf<List<SourceFolder>?>(null) }
    var settled by remember(source.id, page) { mutableStateOf(false) }

    LaunchedEffect(source.id, page) {
        folders = orNull { model.folders(source) }.orEmpty().filter { page.matches(it.name) }
        val found = mutableListOf<PageShelf>()
        for (kind in VodKind.entries) {
            val categories = model.vod.cachedCategories(kind, source) ?: orNull { model.vod.categories(kind, source) }.orEmpty()
            categories.filter { page.matches(it.name) }.forEach { found += PageShelf(kind, it) }
        }
        shelves.clear()
        shelves.addAll(found.take(PAGE_SHELVES))
        settled = true
        for (shelf in shelves.toList()) {
            shelf.posters = model.vod.cachedPosters(shelf.kind, source, shelf.category.id)
                ?: orNull { model.vod.posters(shelf.kind, source, shelf.category.id) }.orEmpty()
        }
    }

    val liveFolders = folders.orEmpty()
    val keys = buildSet {
        addAll(tabKeys)
        liveFolders.forEach { add(liveKey(it)) }
        for (shelf in shelves) {
            shelf.posters?.take(PAGE_SHELF_LENGTH)?.forEach { add(posterKey(shelf.key, it)) }
            add(seeAllKey(shelf.key))
        }
    }
    FocusFallback(focus, keys, tabKey, settled = settled && shelves.all { it.posters != null })

    if (!settled) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
        return
    }
    if (liveFolders.isEmpty() && shelves.isEmpty()) {
        EmptyState("Nothing in ${source.label} matches ${page.words.take(4).joinToString(", ")}. Change the words in Settings, Appearance.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(top = 72.dp).sidewaysStaysInside(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (liveFolders.isNotEmpty()) {
            item("live") {
                TileShelf("Live TV", liveFolders.withIndex().toList(), { liveKey(it.value) }, focus, spacing = 10.dp) { (index, folder), modifier ->
                    CategoryTile(folder.name.trimStart('|', '★', '-', ' '), index, null, modifier) {
                        navigator.push(Screen.Channels(source.id, ChannelListContent.Folder(folder)))
                    }
                }
            }
        }
        for (shelf in shelves) {
            val posters = shelf.posters.orEmpty()
            if (posters.isEmpty()) continue
            item("shelf:${shelf.key}") {
                TileShelf(
                    "${shelf.kind.label} · ${shelf.category.label}",
                    posters.take(PAGE_SHELF_LENGTH),
                    { posterKey(shelf.key, it) },
                    focus,
                    end = if (posters.size <= PAGE_SHELF_LENGTH) {
                        null
                    } else {
                        {
                            SeeAllTile(posters.size, Modifier.remembersFocus(focus, seeAllKey(shelf.key))) {
                                navigator.push(Screen.Browse(source.id, shelf.kind, shelf.category.id))
                            }
                        }
                    },
                ) { item, modifier ->
                    PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                }
            }
        }
    }
}

private fun liveKey(folder: SourceFolder) = "live:${folder.id}"
