package com.buddyhug.couchside.ui

import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.fantasy.LiveMultiview
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
                replayLive = if (replayPip && LiveMultiview.cap(source.maxStreams) >= 2) Tuned(source, channel) else null,
            ),
        )
        wait != null -> ReplayOutcome.TooRecent(wait!!)
        else -> ReplayOutcome.NoArchive
    }
}

/**
 * The game still live, muted, in a corner while the replay plays big: the stream it was opened over,
 * which goes back to the whole screen after. The replay is a stream of its own, so it needs a provider
 * that allows two.
 */
@Composable
fun ReplayLiveWindow(live: Tuned, modifier: Modifier = Modifier) {
    val background = LocalBackground.current ?: return
    LaunchedEffect(live.key) { background.tune(live) }
    Box(
        modifier
            .width(260.dp)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .border(2.dp, Palette.cream.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .background(Color.Black),
    ) {
        PreviewSurface(background, onTop = true)
    }
}
