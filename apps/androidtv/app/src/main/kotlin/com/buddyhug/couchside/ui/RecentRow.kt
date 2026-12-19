package com.buddyhug.couchside.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.RecentChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant

/** The focus key of a channel in Recent. */
internal fun recentKey(entry: RecentChannel) = "recent:${entry.sourceId}:${entry.channelId}"

/** A channel in Recent, as Live TV shows it. */
internal class RecentShown(
    val entry: RecentChannel,
    val source: SourceConfig,
    /** With the person's edits. */
    val channel: LiveChannel,
    val edited: EditedChannel,
    /** The folder it's in. It can be hidden when the channel is a favorite. */
    val folder: EditedFolder?,
) {
    val key: String get() = recentKey(entry)
}

/** The channels in Recent that Live TV shows, and whether every one of them has been looked for. */
internal class RecentState(rows: State<List<RecentShown>>, settled: State<Boolean>) {
    val rows by rows
    val settled by settled
}

/**
 * Finds the channels played lately in their sources, a folder at a time, as
 * Live TV shows them: a channel hidden since, or in a folder hidden since,
 * is left out, and so is one its source no longer has or can't be reached
 * for.
 */
@Composable
internal fun rememberRecent(model: AppModel): RecentState {
    // Shown at once when they loaded a moment ago, such as on the way back from a channel.
    val lists = remember {
        mutableStateMapOf<RecentChannel, LoadedChannels>().apply {
            for (entry in model.recent.entries) {
                val source = model.source(entry.sourceId) ?: continue
                model.cachedRecentList(source, entry)?.let { put(entry, it) }
            }
        }
    }
    val failed = remember { mutableStateMapOf<RecentChannel, Boolean>() }
    LaunchedEffect(model.recent, model.sources) {
        for (entry in model.recent.entries) {
            if (lists.containsKey(entry) || failed.containsKey(entry)) continue
            val source = model.source(entry.sourceId) ?: continue
            launch {
                try {
                    lists[entry] = model.recentList(source, entry)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Left out until Live TV opens again: its source can't be reached now.
                    failed[entry] = true
                }
            }
        }
    }
    val rows = remember {
        derivedStateOf {
            model.recent.entries.mapNotNull { entry ->
                val source = model.source(entry.sourceId) ?: return@mapNotNull null
                val loaded = lists[entry] ?: return@mapNotNull null
                val edited = EditedChannelList(loaded.list, model.edits(source))
                val channel = edited.shownChannel(entry.channelId) ?: return@mapNotNull null
                val live = loaded.channel(entry.channelId) ?: return@mapNotNull null
                RecentShown(entry, source, live.withEdits(channel), channel, edited.folder(channel.folderId))
            }
        }
    }
    val settled = remember {
        derivedStateOf {
            model.recent.entries.all { lists.containsKey(it) || failed.containsKey(it) || model.source(it.sourceId) == null }
        }
    }
    return remember { RecentState(rows, settled) }
}

/**
 * Recent, as a row of cards, the latest first. Left and right move along
 * it, and coming up or down to it lands on the first card.
 */
@Composable
internal fun RecentCards(
    rows: List<RecentShown>,
    model: AppModel,
    focus: FocusMemory,
    clock: State<Instant>,
    onPlay: (RecentShown) -> Unit,
    onMenu: (RecentShown) -> Unit,
) {
    val first = remember { FocusRequester() }
    val several = model.sources.size > 1
    LazyRow(
        modifier = Modifier
            .bleed(CARD_ROOM)
            // Only for the D-pad: a card that focus is sent back to, by name, still gets it.
            .focusProperties {
                onEnter = {
                    if (requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up) {
                        first.requestFocus()
                    }
                }
            }
            .focusGroup(),
        // A row clips its cards at its sides, and a card grows when it has focus: room for that,
        // with the first card still lined up with the rows above and below.
        contentPadding = PaddingValues(horizontal = CARD_ROOM),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            ChannelCard(
                row.channel,
                row.source,
                model,
                clock,
                place = channelPlace(row.folder, row.edited.isFavorite, row.source, several),
                onClick = { onPlay(row) },
                onLongClick = { onMenu(row) },
                modifier = Modifier
                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                    .remembersFocus(focus, row.key),
            )
        }
    }
}

/** What holding OK on a card in Recent offers. */
internal fun recentMenu(
    row: RecentShown,
    model: AppModel,
    navigator: Navigator,
    onProblem: (String?) -> Unit,
    onForget: () -> Unit,
): List<MenuAction> {
    val source = row.source
    val channel = row.edited
    val folder = row.folder
    return listOf(
        MenuAction(if (channel.isFavorite) "Remove from Favorites" else "Add to Favorites") {
            onProblem(applyEdit(model, source) { it.withFavorite(channel.id, !channel.isFavorite) })
        },
        if (folder == null || folder.isHidden) {
            MenuAction("Go to Favorites") {
                navigator.push(Screen.Channels(source.id, ChannelListContent.Favorites).focusOn(channel.id))
            }
        } else {
            MenuAction("Go to ${folder.name}") {
                val content = ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName))
                navigator.push(Screen.Channels(source.id, content).focusOn(channel.id))
            }
        },
        MenuAction("Remove from Recent") {
            onForget()
            model.forgetRecent(row.entry)
        },
    )
}

/** Room at a card row's sides for a card with focus, which grows. */
private val CARD_ROOM = 12.dp

/** Lays this out [by] wider on each side than it's given, so it reaches past its parent's edges. */
private fun Modifier.bleed(by: Dp) = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val wider = constraints.copy(
        minWidth = constraints.minWidth + 2 * extra,
        maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + 2 * extra else constraints.maxWidth,
    )
    val placeable = measurable.measure(wider)
    layout((placeable.width - 2 * extra).coerceAtLeast(0), placeable.height) { placeable.place(-extra, 0) }
}

/** A channel as a card: its logo and number, its name, what's on now, and where it is. */
@Composable
internal fun ChannelCard(
    channel: LiveChannel,
    source: SourceConfig,
    model: AppModel,
    clock: State<Instant>,
    place: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val guide by rememberGuide(model, source, channel)
    FocusSurface(onClick = onClick, onLongClick = onLongClick, modifier = modifier.width(240.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelLogo(channel.iconUrl, Modifier.size(width = 60.dp, height = 40.dp))
                Spacer(Modifier.weight(1f))
                Text(channel.number.orEmpty(), color = Palette.mute, fontSize = 15.sp, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                channel.name,
                color = Palette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The same lines on every card, so they line up when one has no guide.
            val now = clock.value
            val program = guide?.nowNext(now)?.now
            Text(
                program?.title.orEmpty(),
                color = Palette.mute,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            if (program != null) {
                ProgressBar(program.progress(now).toFloat(), Modifier.fillMaxWidth())
            } else {
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(place, color = Palette.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Where a channel shows in Live TV: its folder, or Favorites when that's
 * hidden or gone, and its source when there are several. A star marks a
 * favorite.
 */
internal fun channelPlace(folder: EditedFolder?, isFavorite: Boolean, source: SourceConfig, several: Boolean): String {
    val name = folder?.takeIf { !it.isHidden }?.name ?: "Favorites"
    val place = if (several) "$name · ${source.label}" else name
    return if (isFavorite) "★ $place" else place
}
