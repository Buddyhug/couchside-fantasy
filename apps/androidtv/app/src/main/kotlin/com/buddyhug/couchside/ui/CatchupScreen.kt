package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.problemText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val RETRY = "retry"

/** A channel's past shows, newest first, under the day each aired. OK plays one from its start. */
@Composable
fun CatchupScreen(screen: Screen.Catchup, model: AppModel, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { navigator.pop() }
        return
    }
    val channel = screen.channel
    var shows by remember { mutableStateOf<List<CatchupShow>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val times = rememberTimeFormatter()
    val zone = remember { ZoneId.systemDefault() }
    val days = remember { DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.getDefault()) }
    val focus = rememberFocusMemory(null)

    LaunchedEffect(attempt) {
        try {
            problem = null
            shows = model.catchupShows(source, channel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    fun play(show: CatchupShow) {
        scope.launch {
            val url = model.catchupUrl(source, channel, show) ?: return@launch
            navigator.push(
                Screen.VodPlayer(
                    sourceId = source.id,
                    progressKey = "catchup:${source.id}:${channel.id}:${show.program.start.epochSecond}",
                    kind = CATCHUP_KIND,
                    itemId = channel.id,
                    title = show.program.title,
                    subtitle = "${channel.name} · ${days.format(show.program.start.atZone(zone))}, ${times.format(show.program.start)}",
                    streamUrl = url,
                ),
            )
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle(channel.name, subtitle = "Catch-up")
        val list = shows
        val failed = problem
        when {
            failed != null -> {
                ProblemText(failed)
                ActionButton("Try again", onClick = { attempt += 1 }, modifier = Modifier.remembersFocus(focus, RETRY))
                LaunchedEffect(failed) { focus.moveTo(RETRY) }
            }
            list == null -> Loading()
            list.isEmpty() -> Message("Your provider has no past shows for this channel right now.")
            else -> {
                val byDay = remember(list) { list.groupBy { it.program.start.atZone(zone).toLocalDate() } }
                val first = list.first().program.start.epochSecond.toString()
                LaunchedEffect(Unit) { focus.moveTo(first) }
                val now = remember(list) { Instant.now() }
                LazyColumn(
                    contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    byDay.forEach { (day, ofDay) ->
                        item(key = "day:$day") { ShelfLabel(days.format(day)) }
                        items(ofDay, key = { it.program.start.epochSecond }) { show ->
                            val onNow = show.program.end > now
                            ListRow(
                                "${times.format(show.program.start)}  ${show.program.title}",
                                onClick = { play(show) },
                                subtitle = if (onNow) "On now · OK to watch from the start" else show.program.summary,
                                modifier = Modifier.remembersFocus(focus, show.program.start.epochSecond.toString()),
                            )
                        }
                    }
                }
            }
        }
    }
}
