package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** A list's channels as they load, or why they couldn't. */
@Stable
internal class ChannelsLoad(here: LoadedChannels?) {
    var channels: LoadedChannels? by mutableStateOf(here)
    var problem: String? by mutableStateOf(null)
}

/**
 * The channels of [content], or every channel of [source] for null: the ones that are here at once,
 * then the source's newer ones when they come. [attempt] counts how often someone asked to try
 * again. The source is asked after [rest], so a list that's only passed isn't asked for. An editor
 * doesn't [follow] what comes while it's open, so its rows stay where they are.
 */
@Composable
internal fun rememberChannels(
    model: AppModel,
    source: SourceConfig,
    content: ChannelListContent?,
    attempt: Int,
    rest: Long = 0,
    follow: Boolean = true,
): ChannelsLoad {
    fun here() = if (content == null) model.cachedWholeList(source) else model.cachedChannels(source, content)
    val load = remember(source.id, content) { ChannelsLoad(here()) }
    // Again when a channel is moved into the folder: only the source's whole list has it.
    val needsWhole = content == null || model.needsWholeList(source, content)
    LaunchedEffect(load, attempt, needsWhole, if (follow) model.channelChanges else 0) {
        here()?.let { load.channels = it }
        delay(rest)
        try {
            load.channels = if (content == null) model.wholeList(source) else model.channels(source, content)
            load.problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A list that's shown stays. It only isn't the newest.
            if (load.channels == null) load.problem = problemText(e)
        }
    }
    return load
}
