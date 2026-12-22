package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.RecentChannel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.LoadedChannels
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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

/** A channel in Recent as a small card, on Home: its logo and name, and what's on now. */
@Composable
internal fun RecentCard(row: RecentShown, model: AppModel, clock: State<Instant>, modifier: Modifier, onClick: () -> Unit) {
    val guide by rememberGuide(model, row.source, row.channel)
    FocusSurface(onClick = onClick, modifier = modifier.width(205.dp)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LogoTile(row.channel.iconUrl, focused = false, Modifier.size(width = 62.dp, height = 42.dp).background(Palette.background, RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f)) {
                Text(
                    row.channel.name,
                    color = RowInk.text,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val now = clock.value
                val program = guide?.nowNext(now)?.now
                Text(
                    // The same lines on every card, so they line up when one has no guide.
                    program?.title ?: if (guide == null) " " else "No guide for now",
                    color = RowInk.mute,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (program != null) {
                    ProgressBar(program.progress(now).toFloat(), Modifier.fillMaxWidth().padding(top = 4.dp))
                } else {
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** Plays [row], with the rest of Recent on its source a press of up or down away. */
internal fun playRecent(row: RecentShown, all: List<RecentShown>, navigator: Navigator) {
    val rows = all.filter { it.source.id == row.source.id }
    navigator.push(Screen.Player(row.source.id, rows.map { it.channel }, maxOf(0, rows.indexOf(row)), onChannel = {}))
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
