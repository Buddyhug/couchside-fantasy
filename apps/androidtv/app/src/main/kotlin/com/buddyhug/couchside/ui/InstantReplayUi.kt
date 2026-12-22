package com.buddyhug.couchside.ui

import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import java.time.Instant

/** What opening an instant replay came to. */
sealed interface ReplayOutcome {
    class Clip(val screen: Screen.VodPlayer) : ReplayOutcome

    /** The archive doesn't have the play yet: [seconds] to wait, or rewind the live picture. */
    class TooRecent(val seconds: Long) : ReplayOutcome

    data object NoArchive : ReplayOutcome
}

/** Looks up the archive clip of a play and builds the player screen for it. */
suspend fun AppModel.openReplay(source: SourceConfig, channel: LiveChannel, at: Instant, label: String): ReplayOutcome {
    var wait: Long? = null
    val clip = replayClip(source, channel, at) { wait = it }
    return when {
        clip != null -> ReplayOutcome.Clip(
            Screen.VodPlayer(
                sourceId = source.id,
                progressKey = "replay:${source.id}:${channel.id}:${at.epochSecond}",
                kind = CATCHUP_KIND,
                itemId = channel.id,
                title = "Instant replay",
                subtitle = "${label.take(60)} · ${channel.name}",
                streamUrl = clip.url,
                startPositionMs = clip.offsetMs,
                replayClipMs = clip.clipMs,
            ),
        )
        wait != null -> ReplayOutcome.TooRecent(wait!!)
        else -> ReplayOutcome.NoArchive
    }
}
