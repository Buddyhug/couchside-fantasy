package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.PageContent
import com.buddyhug.couchside.model.PageFolder
import com.buddyhug.couchside.model.PageRow
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.waitingBanners
import kotlinx.coroutines.flow.first

/**
 * A page of the viewer's own, such as Colombia: what's hot, Colombia's rows picked by name, the live
 * folders, and the movie and show categories whose names hold any of the page's words. Colombia takes
 * those from the viewer's Spanish service first, all of it. The first titles of those turn in a hero, as on Movies and Shows.
 *
 * The model fills it ([com.buddyhug.couchside.model.PageLibrary]) and keeps it for the next visit.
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
    // The Colombia page looks to the Spanish service first. The viewer's other pages are about something else.
    val spanish = page.topics.isNotEmpty()
    val live = if (spanish) model.spanishLiveSources else listOfNotNull(model.xtreamFor(false))
    val source = model.xtreamFor(spanish) ?: live.firstOrNull()
    if (source == null) {
        EmptyState(noSourceText(model, "fill ${page.title}") { it.kind != SourceKind.APP })
        return
    }
    val content = remember(source.id, live, model.spanishHome?.id, page, model.channelFilter) { model.pages.content(source, live, page) }
    LaunchedEffect(content, model.channelChanges, model.vod.changes) { model.pages.load(source, live, page, content) }

    val picks = remember(content.hero) { content.hero?.mapIndexed { i, item -> HeroPick(source, item, i + 1, page.title) } }
    val topics = rememberTopics(content, focus)
    FocusFallback(focus, tabKey, settled = content.settled) { key ->
        key in tabKeys || key == VOD_HERO || content.feeds.any { feed -> feed.items.any { feedKey(feed, it) == key } } || (content.banners ?: waitingBanners(page)).any { it.key == key } || key in rowKeys(content.hot.orEmpty() + topics) || key in lowerKeys(content)
    }

    if (content.settled && picks.isNullOrEmpty() && content.hot.isNullOrEmpty() && topics.isEmpty() && content.feeds.isEmpty() && lowerKeys(content).isEmpty()) {
        EmptyState(
            if (content.failed) {
                "Couldn't load ${page.title} from ${source.label}."
            } else {
                "Nothing in ${source.label} matches ${page.words.take(4).joinToString(", ")}. Change the words in Settings, Appearance."
            },
        )
        return
    }

    ShelfPage(spacing = 20.dp) {
        // There from the start: one that came in above the hero later would be off the top of the screen.
        (content.banners ?: if (page.topics.isEmpty()) null else waitingBanners(page)).orEmpty().takeIf { it.isNotEmpty() }?.let { banners ->
            item("banners") { TeamBanners(banners, model, navigator, focus) }
        }
        if (picks == null || picks.isNotEmpty()) {
            item("hero") { VodHero(picks, model, focus) { navigator.push(it.item.screen) } }
        }
        // The rows under these wait for them: what comes in above them would push them off the screen.
        val hot = content.hot ?: return@ShelfPage
        for (feed in content.feeds) item("feed:${feed.about}") { TeamFeedShelf(feed, navigator, focus) }
        for (row in hot + topics) {
            if (row.posters.isNotEmpty()) {
                item(row.key) {
                    TileShelf(
                        row.title,
                        row.shown,
                        { rowPosterKey(row, it) },
                        focus,
                        end = seeAll(row.posters.size, seeAllKey(row.key), focus) { navigator.push(Screen.Posters(row.title, row.posters)) },
                    ) { item, modifier ->
                        PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                    }
                }
            }
            if (row.channels.isNotEmpty()) {
                item("${row.key}:live") {
                    TileShelf(if (row.posters.isEmpty()) row.title else "${row.title} · live", row.channels, { rowChannelKey(row, it) }, focus) { channel, modifier ->
                        ChannelTile(channel, modifier) { navigator.push(playing(live.firstOrNull() ?: source, row.channels, channel)) }
                    }
                }
            }
        }
        for (row in content.folders.orEmpty()) {
            item("channels:${row.source.id}:${row.folder.id}") {
                TileShelf(
                    tileName(row.folder),
                    row.channels,
                    { channelKey(row, it) },
                    focus,
                    end = {
                        SeeAllTile(row.size, Modifier.remembersFocus(focus, liveKey(row))) { navigator.push(everything(row.source, row.folder)) }
                    },
                ) { channel, modifier ->
                    ChannelTile(channel, modifier) { navigator.push(playing(row.source, row.channels, channel)) }
                }
            }
        }
        val more = content.moreFolders.orEmpty()
        if (more.isNotEmpty()) {
            item("live") {
                TileShelf("More Live TV", more.withIndex().toList(), { liveKey(it.value) }, focus, spacing = 10.dp) { (index, row), modifier ->
                    CategoryTile(tileName(row.folder), index, null, modifier) { navigator.push(everything(row.source, row.folder)) }
                }
            }
        }
        for (shelf in content.shelves.orEmpty()) {
            item("shelf:${shelf.key}") {
                TileShelf(
                    "${shelf.kind.label} · ${shelf.category.label}",
                    shelf.posters,
                    { posterKey(shelf.key, it) },
                    focus,
                    end = seeAll(shelf.size, seeAllKey(shelf.key), focus) { navigator.push(Screen.Browse(source.id, shelf.kind, shelf.category.id)) },
                ) { item, modifier ->
                    PosterTile(item.title, item.imageUrl, modifier, isNew = item.isNew, tagTitle = item.tagTitle) { navigator.push(item.screen) }
                }
            }
        }
    }
}

/**
 * The rows picked by name. They come last, and go in above rows the remote can be on by then: they
 * wait until it has left those, so the one it's on isn't pushed off the screen.
 */
@Composable
private fun rememberTopics(content: PageContent, focus: FocusMemory): List<PageRow> {
    var shown by remember(content) { mutableStateOf(content.topics.orEmpty()) }
    LaunchedEffect(content, content.topics) {
        if (shown.isEmpty()) snapshotFlow { focus.key !in lowerKeys(content) }.first { it }
        shown = content.topics.orEmpty()
    }
    return shown
}

/** What the remote can be on in [rows]. */
private fun rowKeys(rows: List<PageRow>): Set<String> = buildSet {
    for (row in rows) {
        row.shown.forEach { add(rowPosterKey(row, it)) }
        add(seeAllKey(row.key))
        row.channels.forEach { add(rowChannelKey(row, it)) }
    }
}

/** What it can be on in the rows under the ones picked by name. */
private fun lowerKeys(content: PageContent): Set<String> = buildSet {
    for (row in content.folders.orEmpty()) {
        row.channels.forEach { add(channelKey(row, it)) }
        add(liveKey(row))
    }
    content.moreFolders?.forEach { add(liveKey(it)) }
    for (shelf in content.shelves.orEmpty()) {
        shelf.posters.forEach { add(posterKey(shelf.key, it)) }
        add(seeAllKey(shelf.key))
    }
}

/** A row can have a movie and a show with the same number. */
private fun rowPosterKey(row: PageRow, item: PosterItem) = posterKey("${row.key}:${item.sourceId}:${if (item is PosterItem.Movie) "movie" else "show"}", item)

private fun rowChannelKey(row: PageRow, channel: LiveChannel) = "tch:${row.key}:${channel.id}"

private fun channelKey(row: PageFolder, channel: LiveChannel) = "ch:${row.source.id}:${row.folder.id}:${channel.id}"

private fun liveKey(row: PageFolder) = "live:${row.source.id}:${row.folder.id}"

private fun tileName(folder: SourceFolder) = folder.name.trimStart('|', '★', '-', ' ')

private fun playing(source: SourceConfig, channels: List<LiveChannel>, channel: LiveChannel) =
    Screen.Player(source.id, channels, channels.indexOf(channel), onChannel = {})

private fun everything(source: SourceConfig, folder: SourceFolder) = Screen.Channels(source.id, ChannelListContent.Folder(folder))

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
