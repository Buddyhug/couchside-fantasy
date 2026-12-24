package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val AUTOMATIC = "automatic"
private const val NO_GUIDE = "no-guide"
private const val SEARCH = "search"
private const val RETRY = "retry"

/** The most guides listed at once, which keeps a long list quick. Searching finds the others. */
private const val LIMIT = 300

/** A guide that can be picked for a channel. */
private class GuideOption(val id: String, val title: String, val subtitle: String?, val choice: GuideChoice)

/** What the picker offers: what Automatic gives the channel, and the guides to pick from. */
private class GuideOptions(
    val automatic: String?,
    val header: String,
    val options: List<GuideOption>,
    /** Why there's nothing to pick from, when there isn't. */
    val note: String? = null,
)

/**
 * Picks the guide to show for a channel when its source's match is wrong:
 * a channel in the source's XMLTV guide for an M3U source, another
 * channel's guide for an Xtream one, or none.
 */
@Composable
fun GuidePickerScreen(screen: Screen.GuidePicker, model: AppModel, navigator: Navigator) {
    val source = model.savedSource(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { navigator.pop() }
        return
    }
    val channelId = screen.channel.id
    var loaded by remember { mutableStateOf<GuideOptions?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var editProblem by remember { mutableStateOf<String?>(null) }
    val search by screen.search
    val focus = rememberFocusMemory(AUTOMATIC)
    val edits = model.edits(source)
    val choice = edits.guides[channelId]
    val name = edits.channelNames[channelId] ?: screen.channel.name

    LaunchedEffect(attempt) {
        try {
            loaded = guideOptions(model, source, screen.channel, model.edits(source))
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    val matches = remember(loaded, search) {
        val options = loaded?.options.orEmpty()
        val text = search.trim()
        if (text.isEmpty()) {
            options
        } else {
            options.filter { it.title.contains(text, ignoreCase = true) || it.subtitle?.contains(text, ignoreCase = true) == true }
        }
    }

    fun pick(picked: GuideChoice?) {
        editProblem = applyEdit(model, source) { edits -> edits.withGuide(picked, channelId) }
        if (editProblem == null) navigator.pop()
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle("Guide", subtitle = name)
        LazyColumn(
            modifier = Modifier.widthIn(max = 760.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = AUTOMATIC) {
                CheckRow(
                    "Automatic",
                    subtitle = loaded?.automatic,
                    chosen = choice == null,
                    onClick = { pick(null) },
                    modifier = Modifier.remembersFocus(focus, AUTOMATIC),
                )
            }
            item(key = NO_GUIDE) {
                CheckRow(
                    "No guide",
                    subtitle = "Show nothing for this channel.",
                    chosen = choice == GuideChoice.NoGuide,
                    onClick = { pick(GuideChoice.NoGuide) },
                    modifier = Modifier.remembersFocus(focus, NO_GUIDE),
                )
            }
            val shownProblem = problem
            val options = loaded
            when {
                shownProblem != null -> item(key = "problem") {
                    Column {
                        Message(shownProblem)
                        ActionButton(
                            "Try again",
                            onClick = {
                                problem = null
                                attempt += 1
                            },
                            modifier = Modifier.remembersFocus(focus, RETRY),
                        )
                    }
                }
                options == null -> item(key = "loading") { Loading() }
                options.note != null -> item(key = "note") { Message(options.note) }
                options.options.isNotEmpty() -> {
                    item(key = SEARCH) {
                        FieldRow(
                            "Search",
                            search,
                            onClick = { navigator.push(Screen.EnterText(TextEntry("Search guides", search) { screen.search.value = it })) },
                            modifier = Modifier.remembersFocus(focus, SEARCH),
                        )
                    }
                    item(key = "header") { SectionHeader(options.header) }
                    if (matches.isEmpty()) item(key = "no-matches") { Message("Nothing matches that search.") }
                    items(matches.take(LIMIT), key = { "option:${it.id}" }) { option ->
                        CheckRow(
                            option.title,
                            subtitle = option.subtitle,
                            chosen = choice == option.choice,
                            onClick = { pick(option.choice) },
                            modifier = Modifier.remembersFocus(focus, "option:${option.id}"),
                        )
                    }
                    if (matches.size > LIMIT) {
                        item(key = "footer") { Footnote("Showing $LIMIT of ${matches.size}. Search to find the others.") }
                    }
                }
            }
            (editProblem ?: model.editsProblem)?.let { item(key = "edit-problem") { ProblemText(it) } }
        }
    }
}

/** The guides a channel can show, and what Automatic gives it. */
private suspend fun guideOptions(model: AppModel, source: SourceConfig, channel: SourceChannel, edits: ChannelEdits): GuideOptions =
    when (source.kind) {
        SourceKind.M3U -> {
            val playlist = model.wholeList(source)
            val guide = model.fullGuide(source)
            if (guide == null) {
                val note = if (source.m3u?.guide == null) {
                    "This source has no guide to pick from."
                } else {
                    "The guide hasn't loaded. Try again in a few minutes."
                }
                GuideOptions(automatic = null, header = "", options = emptyList(), note = note)
            } else {
                withContext(Dispatchers.Default) {
                    val m3u = (playlist.channel(channel.id)?.origin as? LiveChannel.Origin.M3U)?.channel
                    val matched = m3u?.let(guide::channelId)
                    val automatic = if (matched != null) {
                        "Matched to " + (guide.channels.firstOrNull { it.id == matched }?.names?.firstOrNull() ?: matched)
                    } else {
                        "The guide has no match for this channel."
                    }
                    // A guide can list a channel twice; the list needs each once.
                    val seen = HashSet<String>()
                    val options = guide.channels.filter { seen.add(it.id) }.map {
                        GuideOption(it.id, it.names.firstOrNull() ?: it.id, it.id, GuideChoice.GuideChannel(it.id))
                    }
                    GuideOptions(automatic, "Channels in the guide", options)
                }
            }
        }
        SourceKind.XTREAM -> {
            val whole = model.wholeList(source)
            withContext(Dispatchers.Default) {
                val edited = EditedChannelList(whole.list, edits)
                val options = whole.list.channels.filter { it.id != channel.id }.map { other ->
                    val shown = edited.channel(other.id)
                    GuideOption(
                        other.id,
                        shown?.name ?: other.name,
                        shown?.let { edited.folder(it.folderId)?.name },
                        GuideChoice.Channel(other.id),
                    )
                }
                GuideOptions("This channel's own guide.", "Other channels' guides", options)
            }
        }
        SourceKind.APP -> GuideOptions(automatic = null, header = "", options = emptyList())
    }
