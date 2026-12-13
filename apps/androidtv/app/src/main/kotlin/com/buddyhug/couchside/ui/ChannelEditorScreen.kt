package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException

private const val NAME = "name"
private const val NUMBER = "number"
private const val FOLDER = "folder"
private const val GUIDE = "guide"
private const val RETRY = "retry"

/**
 * One channel's edits: its name, number, folder and guide, whether it's a
 * favorite or hidden, and undoing them.
 */
@Composable
fun ChannelEditorScreen(screen: Screen.ChannelEditor, model: AppModel, navigator: Navigator) {
    val source = model.source(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { navigator.pop() }
        return
    }
    val folders = rememberFolders(model, source).value
    val edits = model.edits(source)
    val edited = remember(folders, edits) { EditedChannelList(ChannelList(folders.orEmpty(), listOf(screen.channel)), edits) }
    val channel = edited.channel(screen.channel.id) ?: return
    var editProblem by remember { mutableStateOf<String?>(null) }
    val focus = rememberFocusMemory(NAME)

    fun apply(change: (ChannelEdits) -> ChannelEdits) {
        editProblem = applyEdit(model, source, change)
    }

    FormColumn {
        ScreenTitle(channel.name, subtitle = source.label)
        FieldRow(
            "Name",
            channel.name,
            onClick = {
                navigator.push(
                    Screen.EnterText(
                        TextEntry(
                            "Rename channel",
                            channel.name,
                            hint = "The source calls it ${channel.sourceName}. Leave this empty to use that.",
                        ) { name -> model.edit(source) { it.withChannelName(channel, name) } },
                    ),
                )
            },
            modifier = Modifier.remembersFocus(focus, NAME),
        )
        FieldRow(
            "Number",
            channel.number ?: "None",
            onClick = {
                navigator.push(
                    Screen.EnterText(
                        TextEntry("Channel number", channel.number.orEmpty(), TextKind.NUMBER, hint = numberHint(channel)) { number ->
                            model.edit(source) { it.withChannelNumber(channel, number) }
                        },
                    ),
                )
            },
            modifier = Modifier.remembersFocus(focus, NUMBER),
        )
        FieldRow(
            "Folder",
            edited.folder(channel.folderId)?.name ?: if (folders == null) "…" else "None",
            onClick = { navigator.push(Screen.FolderPicker(source.id, screen.channel)) },
            modifier = Modifier.remembersFocus(focus, FOLDER),
        )
        FieldRow(
            "Guide",
            guideSummary(channel, model, source),
            onClick = { navigator.push(Screen.GuidePicker(source.id, screen.channel)) },
            modifier = Modifier.remembersFocus(focus, GUIDE),
        )
        Spacer(Modifier.height(8.dp))
        ListRow(
            if (channel.isFavorite) "Remove from Favorites" else "Add to Favorites",
            onClick = { apply { it.withFavorite(channel.id, !channel.isFavorite) } },
            trailing = null,
        )
        ListRow(
            if (channel.isHidden) "Show this channel" else "Hide this channel",
            onClick = { apply { it.withChannelHidden(channel.id, !channel.isHidden) } },
            trailing = null,
        )
        (editProblem ?: model.editsProblem)?.let { ProblemText(it) }
        if (channel.isEdited) {
            Spacer(Modifier.height(8.dp))
            TogetherInView {
                ListRow(
                    "Undo changes to this channel",
                    onClick = {
                        // The row goes away once there's nothing to undo.
                        focus.moveTo(NAME)
                        apply { it.withChannelReset(channel) }
                    },
                    trailing = null,
                    titleColor = Palette.hot,
                )
                Footnote("Its name, number, folder and guide go back to the source's, and it shows again. It stays a favorite.")
            }
        }
    }
}

private fun numberHint(channel: EditedChannel): String {
    val rule = "Up to nine digits, with one dot at most, such as 4 or 2.1."
    val sourceNumber = channel.sourceNumber ?: return "$rule Leave this empty for no number."
    return "$rule The source numbers it $sourceNumber. Leave this empty to use that."
}

/** The guide shown for a channel, in a word or two. */
private fun guideSummary(channel: EditedChannel, model: AppModel, source: SourceConfig): String = when (val guide = channel.guide) {
    null -> "Automatic"
    GuideChoice.NoGuide -> "None"
    is GuideChoice.Channel -> model.cachedWholeList(source)
        ?.let { EditedChannelList(it.list, model.edits(source)).channel(guide.id)?.name }
        ?.let { "From $it" } ?: "Another channel's"
    is GuideChoice.GuideChannel -> guide.id
}

/** A source's folders, from a moment ago if they loaded then. Null while they load, or if they don't. */
@Composable
private fun rememberFolders(model: AppModel, source: SourceConfig, attempt: Int = 0, onProblem: (String) -> Unit = {}) =
    remember(source.id) { mutableStateOf(model.cachedFolders(source)) }.also { folders ->
        LaunchedEffect(source.id, attempt) {
            if (folders.value != null) return@LaunchedEffect
            try {
                folders.value = model.folders(source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onProblem(problemText(e))
            }
        }
    }

/** Picks the folder a channel shows in. Picking the source's own undoes a move. */
@Composable
fun FolderPickerScreen(screen: Screen.FolderPicker, model: AppModel, onClose: () -> Unit) {
    val source = model.source(screen.sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val folders = rememberFolders(model, source, attempt) { problem = it }.value
    val edits = model.edits(source)
    val edited = remember(folders, edits) { EditedChannelList(ChannelList(folders.orEmpty(), listOf(screen.channel)), edits) }
    val channel = edited.channel(screen.channel.id) ?: return
    val all = edited.folders
    var editProblem by remember { mutableStateOf<String?>(null) }
    val focus = rememberFocusMemory(folderChoice(channel.folderId))
    val listState = rememberLazyListState()

    // Starts at the folder it's in now, which can be far down a long list.
    LaunchedEffect(folders != null) {
        val index = all.indexOfFirst { it.id == channel.folderId }
        if (index > 2) listState.scrollToItem(index - 2)
    }

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle("Move to a folder", subtitle = channel.name)
        (editProblem ?: problem)?.let { ProblemText(it) }
        when {
            problem != null -> ActionButton(
                "Try again",
                onClick = {
                    problem = null
                    attempt += 1
                },
                modifier = Modifier.remembersFocus(focus, RETRY),
            )
            folders == null -> Loading()
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 760.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(all, key = { folderChoice(it.id) }) { folder ->
                    CheckRow(
                        folder.name,
                        subtitle = folderNote(folder, channel),
                        chosen = folder.id == channel.folderId,
                        onClick = {
                            editProblem = applyEdit(model, source) { it.withChannelMoved(channel, folder.id) }
                            if (editProblem == null) onClose()
                        },
                        modifier = Modifier.remembersFocus(focus, folderChoice(folder.id)),
                    )
                }
            }
        }
    }
}

private fun folderChoice(id: String) = "folder:$id"

private fun folderNote(folder: EditedFolder, channel: EditedChannel): String? {
    val parts = mutableListOf<String>()
    if (folder.id == channel.sourceFolderId) parts += "Where the source puts it"
    if (folder.isHidden) parts += "Hidden"
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}
