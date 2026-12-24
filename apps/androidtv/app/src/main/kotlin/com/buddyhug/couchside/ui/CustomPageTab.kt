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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.orNull

/** One shelf of a page: a movie or show category whose name matched the page's words. */
private class PageShelf(val kind: VodKind, val category: XtreamCategory) {
    val key: String get() = "${kind.name}:${category.id}"
    var posters by mutableStateOf<List<PosterItem>?>(null)
}

/** A matching live folder with its first channels, shown as a row of logos. */
private class LiveShelf(val folder: SourceFolder, val channels: List<LiveChannel>)

/** A row picked by name, from the whole library: titles, or live channels. */
private class TopicShelf(val key: String, val title: String, val posters: List<PosterItem>, val channels: List<LiveChannel>)

private const val LIVE_SHELVES = 5
private const val LIVE_SHELF_LENGTH = 24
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
    val liveShelves = remember(source.id, page) { mutableStateListOf<LiveShelf>() }
    val topicShelves = remember(source.id, page) { mutableStateListOf<TopicShelf>() }

    LaunchedEffect(source.id, page) {
        folders = orNull { model.folders(source) }.orEmpty().filter { page.matches(it.name) }
        val found = mutableListOf<PageShelf>()
        for (kind in VodKind.entries) {
            val categories = model.vod.cachedCategories(kind, source) ?: orNull { model.vod.categories(kind, source) }.orEmpty()
            categories.filter { page.matches(it.name) }.forEach { found += PageShelf(kind, it) }
        }
        shelves.clear()
        shelves.addAll(found.take(PAGE_SHELVES))
        for (folder in folders.orEmpty().take(LIVE_SHELVES)) {
            val content = ChannelListContent.Folder(folder)
            val loaded = model.cachedChannels(source, content) ?: orNull { model.channels(source, content) } ?: continue
            val channels = loaded.channels(folder.id).take(LIVE_SHELF_LENGTH)
            if (channels.isNotEmpty()) liveShelves += LiveShelf(folder, channels)
        }
        settled = true
        // What's hot: the top ten of movies and of shows.
        for (kind in VodKind.entries) {
            val top = orNull { model.vod.topTen(kind, source, model.channelFilter) }?.items.orEmpty()
            if (top.isNotEmpty()) topicShelves += TopicShelf("hot:${kind.name}", "What's hot · ${kind.label}", top, emptyList())
        }
        for (shelf in shelves.toList()) {
            shelf.posters = model.vod.cachedPosters(shelf.kind, source, shelf.category.id)
                ?: orNull { model.vod.posters(shelf.kind, source, shelf.category.id) }.orEmpty()
        }
        // Rows picked by name across every category: cooking, singing, competitions, the national team.
        if (page.topics.isNotEmpty()) {
            val titles = VodKind.entries.flatMap { orNull { model.vod.posters(it, source, null) }.orEmpty() }
            val channels = orNull { model.channels(source, ChannelListContent.Favorites) }?.all().orEmpty()
            val found = withContext(Dispatchers.Default) {
                page.topics.map { topic ->
                    TopicShelf(
                        "topic:${topic.title}",
                        topic.title,
                        titles.filter { topic.matchesTitle(it.title) }.distinctBy { (it is PosterItem.Movie) to it.id }.take(PAGE_SHELF_LENGTH),
                        if (topic.channelWords.isEmpty()) emptyList() else channels.filter { topic.matchesChannel(it.name) }.take(LIVE_SHELF_LENGTH),
                    )
                }.filter { it.posters.isNotEmpty() || it.channels.isNotEmpty() }
            }
            // After the first, so What's hot stays at the front.
            topicShelves.addAll(found)
        }
    }

    val liveFolders = folders.orEmpty()
    val keys = buildSet {
        addAll(tabKeys)
        liveFolders.forEach { add(liveKey(it)) }
        liveShelves.forEach { shelf -> shelf.channels.forEach { add(channelKey(shelf.folder, it)) } }
        add(VOD_HERO)
        for (t in topicShelves) {
            t.posters.forEach { add(posterKey(t.key, it)) }
            t.channels.forEach { add(topicChannelKey(t, it)) }
        }
        for (shelf in shelves) {
            shelf.posters?.take(PAGE_SHELF_LENGTH)?.forEach { add(posterKey(shelf.key, it)) }
            add(seeAllKey(shelf.key))
        }
    }
    FocusFallback(focus, keys, tabKey, settled = settled && shelves.all { it.posters != null })
    // The first titles of the matching movie and show categories turn in a hero, as on Movies and Shows.
    val picks = shelves.flatMap { it.posters.orEmpty().take(4) }
        .ifEmpty { topicShelves.flatMap { it.posters.take(4) } }.take(10)
        .mapIndexed { i, item -> HeroPick(source, item, i + 1, page.title) }

    if (!settled) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(Modifier.size(44.dp)) }
        return
    }
    if (liveFolders.isEmpty() && shelves.isEmpty() && topicShelves.isEmpty()) {
        EmptyState("Nothing in ${source.label} matches ${page.words.take(4).joinToString(", ")}. Change the words in Settings, Appearance.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(top = 72.dp).sidewaysStaysInside(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (picks.isNotEmpty()) {
            item("hero") { VodHero(picks, model, focus) { navigator.push(it.item.screen) } }
        }
        for (t in topicShelves) {
            if (t.posters.isNotEmpty()) {
                item("topic:${t.key}") {
                    TileShelf(t.title, t.posters, { posterKey(t.key, it) }, focus) { item, modifier ->
                        PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                    }
                }
            }
            if (t.channels.isNotEmpty()) {
                item("topic-live:${t.key}") {
                    TileShelf(if (t.posters.isEmpty()) t.title else "${t.title} · live", t.channels, { topicChannelKey(t, it) }, focus) { channel, modifier ->
                        ChannelTile(channel, modifier) {
                            navigator.push(Screen.Player(source.id, t.channels, t.channels.indexOf(channel), onChannel = {}))
                        }
                    }
                }
            }
        }
        for (shelf in liveShelves) {
            item("channels:${shelf.folder.id}") {
                TileShelf(
                    shelf.folder.name.trimStart('|', '★', '-', ' '),
                    shelf.channels,
                    { channelKey(shelf.folder, it) },
                    focus,
                    end = {
                        SeeAllTile(shelf.channels.size, Modifier.remembersFocus(focus, liveKey(shelf.folder))) {
                            navigator.push(Screen.Channels(source.id, ChannelListContent.Folder(shelf.folder)))
                        }
                    },
                ) { channel, modifier ->
                    ChannelTile(channel, modifier) {
                        val all = shelf.channels
                        navigator.push(Screen.Player(source.id, all, all.indexOf(channel), onChannel = {}))
                    }
                }
            }
        }
        val otherFolders = liveFolders.filter { f -> liveShelves.none { it.folder.id == f.id } }
        if (otherFolders.isNotEmpty()) {
            item("live") {
                TileShelf("More Live TV", otherFolders.withIndex().toList(), { liveKey(it.value) }, focus, spacing = 10.dp) { (index, folder), modifier ->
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

private fun topicChannelKey(t: TopicShelf, channel: LiveChannel) = "tch:${t.key}:${channel.id}"

private fun channelKey(folder: SourceFolder, channel: LiveChannel) = "ch:${folder.id}:${channel.id}"

/** A channel as its logo over its name. OK plays it with the folder's other channels a press away. */
@Composable
private fun ChannelTile(channel: LiveChannel, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.width(176.dp).height(112.dp), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            LogoTile(channel.iconUrl, false, Modifier.fillMaxWidth().height(58.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                channel.name,
                color = RowInk.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun liveKey(folder: SourceFolder) = "live:${folder.id}"
