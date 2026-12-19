package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.channels.ChannelEditException
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.MoveMode
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LoadedChannels
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException

private const val SHOW_ALL = "show-all"
private const val HIDE_ALL = "hide-all"
private const val NUMBER = "number"
private const val RETRY = "retry"

private fun channelRow(id: String) = "channel:$id"

/**
 * Edits one folder's channels, or a source's favorites: show or hide them,
 * put them in order, and select one to rename, renumber or move it, or to
 * pick its guide.
 */
@Composable
fun FolderEditorScreen(screen: Screen.FolderEditor, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { navigator.pop() }
        return
    }
    val content = screen.content
    val folderId = (content as? ChannelListContent.Folder)?.folder?.id
    val needsWhole = model.needsWholeList(source, content)
    var loaded by remember { mutableStateOf(model.cachedChannels(source, content)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var editProblem by remember { mutableStateOf<String?>(null) }
    var move by remember { mutableStateOf<MoveMode?>(null) }
    var menuFor by remember { mutableStateOf<EditedChannel?>(null) }
    val focus = rememberFocusMemory(if (folderId != null) SHOW_ALL else null)
    // Where the channel with focus was in the list, kept with the screen.
    var focusedIndex by rememberSaveable { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()

    // Again when a channel is moved into the folder: only the source's whole list has it.
    LaunchedEffect(attempt, needsWhole) {
        val current = loaded
        if (current != null && (current.isWhole || !needsWhole)) return@LaunchedEffect
        try {
            loaded = model.channels(source, content)
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    val edits = model.edits(source)
    val edited = remember(loaded, edits) { loaded?.let { EditedChannelList(it.list, edits) } }
    // Every channel here, hidden ones too.
    val all = remember(edited) {
        when {
            edited == null -> emptyList()
            folderId == null -> edited.favorites
            else -> edited.channels(folderId)
        }
    }
    val rows = move?.arranged(all) { it.id } ?: all
    val title = when (content) {
        ChannelListContent.Favorites -> "Favorites"
        is ChannelListContent.Folder -> edited?.folder(content.folder.id)?.name ?: content.folder.name
    }

    fun apply(change: (ChannelEdits) -> ChannelEdits) {
        editProblem = applyEdit(model, source, change)
    }

    fun finishMove() {
        val current = move ?: return
        move = null
        if (!current.hasMoved) return
        if (folderId == null) apply { it.withFavoriteOrder(current.order) } else apply { it.withChannelOrder(current.order, folderId) }
    }

    fun step(by: Int) {
        val current = move ?: return
        val target = current.order.getOrNull(current.order.indexOf(current.id) + by) ?: return
        move = current.movedToPlaceOf(target) ?: current
    }

    /** For a favorite, the folder it's in. In a folder, where a channel moved in from. */
    fun note(channel: EditedChannel): String? = when {
        edited == null -> null
        folderId == null -> edited.folder(channel.folderId)?.name
        channel.folderId == channel.sourceFolderId -> null
        else -> edited.folder(channel.sourceFolderId)?.let { "Moved from ${it.name}" } ?: "Moved here"
    }

    BackHandler(enabled = move != null) { move = null }

    // The moving channel stays in view. While one moves, the channels are the only rows.
    LaunchedEffect(move?.order) {
        val current = move ?: return@LaunchedEffect
        listState.showWhole(current.order.indexOf(current.id))
    }

    val keys = remember(rows, problem) {
        buildSet {
            if (folderId != null) addAll(listOf(SHOW_ALL, HIDE_ALL, NUMBER))
            rows.forEach { add(channelRow(it.id)) }
            if (problem != null) add(RETRY)
        }
    }
    // A channel that leaves the list, such as one moved to another folder, hands focus to the one now in its place.
    val fallback = when {
        rows.isEmpty() -> if (folderId != null) SHOW_ALL else RETRY.takeIf { problem != null }
        focusedIndex >= 0 -> channelRow(rows[focusedIndex.coerceAtMost(rows.lastIndex)].id)
        folderId != null -> SHOW_ALL
        else -> channelRow(rows.first().id)
    }
    FocusFallback(focus, keys, fallback, settled = loaded != null || problem != null)

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle(title, subtitle = source.label)
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 900.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val shownProblem = problem
            val channels = loaded
            if (move == null) {
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (folderId != null) {
                            ListRow(
                                "Show every channel here",
                                onClick = { apply { it.withChannelsShown(all.map(EditedChannel::id)) } },
                                trailing = null,
                                modifier = Modifier.remembersFocus(focus, SHOW_ALL),
                            )
                            ListRow(
                                "Hide every channel here",
                                onClick = { apply { it.withChannelsHidden(all.map(EditedChannel::id)) } },
                                trailing = null,
                                modifier = Modifier.remembersFocus(focus, HIDE_ALL),
                            )
                            ListRow(
                                "Number the channels in order",
                                onClick = { channels?.let { navigator.push(Screen.EnterText(numbering(model, source, it, folderId))) } },
                                modifier = Modifier.remembersFocus(focus, NUMBER),
                            )
                        }
                        (editProblem ?: model.editsProblem)?.let { ProblemText(it) }
                        if (shownProblem != null) {
                            Message(shownProblem)
                            ActionButton(
                                "Try again",
                                onClick = {
                                    problem = null
                                    attempt += 1
                                },
                                modifier = Modifier.remembersFocus(focus, RETRY),
                            )
                        } else if (channels == null) {
                            Loading()
                        } else if (rows.isEmpty()) {
                            Message(
                                if (folderId == null) "No favorites yet. Hold down OK on a channel to add it." else "No channels here.",
                            )
                        } else {
                            // Above the channels rather than under them, where a long list would keep it off the screen.
                            Footnote(
                                "Select a channel to rename, renumber or move it, or to pick its guide. " +
                                    "Hold down OK on one to hide or move it.",
                            )
                        }
                    }
                }
            }
            if (channels != null && shownProblem == null) {
                itemsIndexed(rows, key = { _, channel -> channelRow(channel.id) }) { index, channel ->
                    val moving = move?.id == channel.id
                    ChannelEditRow(
                        channel,
                        note = note(channel),
                        moving = moving,
                        onClick = {
                            if (move != null) {
                                finishMove()
                            } else {
                                channels.list.channel(channel.id)?.let { navigator.push(Screen.ChannelEditor(source.id, it)) }
                            }
                        },
                        onLongClick = if (move == null) ({ menuFor = channel }) else null,
                        modifier = Modifier
                            .remembersFocus(focus, channelRow(channel.id))
                            .onFocusChanged { if (it.isFocused) focusedIndex = index }
                            .then(if (moving) Modifier.movingRow(::step) else Modifier),
                    )
                }
            }
        }
    }

    menuFor?.let { channel ->
        // A favorite taken off the list loses its row: focus goes to the next one.
        val position = rows.indexOfFirst { it.id == channel.id }
        val neighbor = rows.getOrNull(position + 1) ?: rows.getOrNull(position - 1)
        ActionMenu(
            channel.name,
            listOfNotNull(
                if (channel.isHidden) {
                    MenuAction("Show") { apply { it.withChannelHidden(channel.id, false) } }
                } else {
                    MenuAction("Hide") { apply { it.withChannelHidden(channel.id, true) } }
                },
                if (channel.isFavorite) {
                    MenuAction("Remove from Favorites") {
                        if (folderId == null) neighbor?.let { focus.moveTo(channelRow(it.id)) }
                        apply { it.withFavorite(channel.id, false) }
                    }
                } else {
                    MenuAction("Add to Favorites") { apply { it.withFavorite(channel.id, true) } }
                },
                MenuAction("Move") {
                    move = MoveMode(channel.id, rows.map(EditedChannel::id))
                    focus.moveTo(channelRow(channel.id))
                },
                if (channel.isEdited) MenuAction("Undo changes", Palette.hot) { apply { it.withChannelReset(channel) } } else null,
            ),
            onDismiss = { menuFor = null },
        )
    }
}

/** Asks for a first number, then numbers the folder's shown channels in order from it. */
private fun numbering(model: AppModel, source: SourceConfig, loaded: LoadedChannels, folderId: String) =
    TextEntry(
        "Number the channels",
        "",
        TextKind.NUMBER,
        hint = "Numbers the channels shown here in their order, counting up from this one, such as 100. " +
            "Hidden channels keep their numbers.",
    ) { text ->
        val start = text.trim().toIntOrNull() ?: throw ChannelEditException.InvalidNumber
        val shown = EditedChannelList(loaded.list, model.edits(source)).shownChannels(folderId)
        model.edit(source) { it.withChannelsNumbered(shown, start) }
    }
