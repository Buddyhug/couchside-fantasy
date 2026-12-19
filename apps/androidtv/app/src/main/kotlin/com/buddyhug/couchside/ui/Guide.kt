package com.buddyhug.couchside.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.guide.ChannelGuide
import com.buddyhug.couchside.core.guide.NowNext
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The time, moved on at the top of each minute, for progress bars. */
@Composable
fun rememberMinuteClock(): State<Instant> = produceState(Instant.now()) {
    while (true) {
        delay(60_000 - System.currentTimeMillis() % 60_000)
        value = Instant.now()
    }
}

/**
 * A channel's guide, loaded when it's first shown and again each time it
 * goes stale, for as long as it's on screen. Guides are cached for every
 * list, so a row that scrolls back into view doesn't ask the server again.
 * Stays null for a source without a guide. A guide picked for the channel
 * by hand loads in place of its own.
 */
@Composable
fun rememberGuide(model: AppModel, source: SourceConfig, channel: LiveChannel): State<ChannelGuide?> =
    produceState<ChannelGuide?>(null, source.id, channel.id, channel.guide) {
        while (true) {
            val latest = try {
                model.guide(channel, source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@produceState
            }
            value = latest
            delay(maxOf(60_000L, Duration.between(Instant.now(), latest.refreshAt).toMillis()))
        }
    }

/** Times as the Shield is set to show them: 3:00 PM, or 15:00. */
@Composable
fun rememberTimeFormatter(): DateTimeFormatter {
    val context = LocalContext.current
    return remember(context) {
        val pattern = if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a"
        DateTimeFormatter.ofPattern(pattern).withZone(ZoneId.systemDefault())
    }
}

/** What's on now, with how far along it is, and what's on next. */
@Composable
fun GuideLines(nowNext: NowNext, now: Instant, modifier: Modifier = Modifier) {
    val times = rememberTimeFormatter()
    Column(modifier) {
        nowNext.now?.let { program ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    program.title,
                    color = Palette.mute,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(12.dp))
                ProgressBar(program.progress(now).toFloat(), Modifier.width(90.dp))
            }
        }
        nowNext.next?.let { program ->
            Row {
                Text("Next", color = Palette.dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text(times.format(program.start), color = Palette.dim, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                Text(program.title, color = Palette.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
