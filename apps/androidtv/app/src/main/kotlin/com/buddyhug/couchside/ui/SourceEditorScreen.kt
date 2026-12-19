package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.MoveMode
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException

private const val FAVORITES = "favorites"
private const val SHOW_ALL = "show-all"
private const val HIDE_ALL = "hide-all"
private const val UNDO_ALL = "undo-all"
private const val RETRY = "retry"

private fun folderRow(id: String) = "folder:$id"

/**
 * Edits a source's folders: show or hide them, rename them, put them in
 * order, and select one to edit its channels. Edits stay on this Shield,
 * and the source's own list never changes.
 */
@Composable
fun SourceEditorScreen(sourceId: String, model: AppModel, navigator: Navigator) {
    val source = model.source(sourceId)
    if (source == null) {
        LaunchedEffect(Unit) { navigator.pop() }
        return
    }
    var folders by remember { mutableStateOf(model.cachedFolders(source)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var editProblem by remember { mutableStateOf<String?>(null) }
    var move by remember { mutableStateOf<MoveMode?>(null) }
    var menuFor by remember { mutableStateOf<EditedFolder?>(null) }
    var confirmingUndo by rememberSaveable { mutableStateOf(false) }
    val edits = model.edits(source)
    val focus = rememberFocusMemory(if (edits.favorites.isEmpty()) SHOW_ALL else FAVORITES)
    val listState = rememberLazyListState()

    LaunchedEffect(attempt) {
        if (folders != null) return@LaunchedEffect
        try {
            folders = model.folders(source)
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = problemText(e)
        }
    }

    val all = remember(folders, edits) { folders?.let { EditedChannelList(ChannelList(it), edits).folders }.orEmpty() }
    val rows = move?.arranged(all) { it.id } ?: all

    fun apply(change: (ChannelEdits) -> ChannelEdits) {
        editProblem = applyEdit(model, source, change)
    }

    fun finishMove() {
        val current = move ?: return
        move = null
        if (current.hasMoved) apply { it.withFolderOrder(current.order) }
    }

    fun step(by: Int) {
        val current = move ?: return
        val target = current.order.getOrNull(current.order.indexOf(current.id) + by) ?: return
        move = current.movedToPlaceOf(target) ?: current
    }

    // Back puts a moving folder back.
    BackHandler(enabled = move != null) { move = null }

    // The moving folder stays in view. While one moves, the folders' header is the only row above them.
    LaunchedEffect(move?.order) {
        val current = move ?: return@LaunchedEffect
        listState.showWhole(1 + current.order.indexOf(current.id))
    }

    val keys = remember(rows, edits, problem) {
        buildSet {
            if (edits.favorites.isNotEmpty()) add(FAVORITES)
            addAll(listOf(SHOW_ALL, HIDE_ALL, UNDO_ALL))
            rows.forEach { add(folderRow(it.id)) }
            if (problem != null) add(RETRY)
        }
    }
    FocusFallback(focus, keys, SHOW_ALL, settled = folders != null || problem != null)

    Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 27.dp)) {
        ScreenTitle(source.label, subtitle = "Edit folders and channels")
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 760.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // While a folder moves, focus stays among the folders.
            if (move == null) {
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (edits.favorites.isNotEmpty()) {
                            ListRow(
                                "★  Favorites",
                                onClick = { navigator.push(Screen.FolderEditor(source.id, ChannelListContent.Favorites)) },
                                modifier = Modifier.remembersFocus(focus, FAVORITES),
                            )
                        }
                        ListRow(
                            "Show every folder",
                            onClick = { apply { it.withAllFoldersShown() } },
                            trailing = null,
                            modifier = Modifier.remembersFocus(focus, SHOW_ALL),
                        )
                        ListRow(
                            "Hide every folder",
                            onClick = { folders?.let { list -> apply { it.withFoldersHidden(list.map(SourceFolder::id)) } } },
                            trailing = null,
                            modifier = Modifier.remembersFocus(focus, HIDE_ALL),
                        )
                        ListRow(
                            "Undo every change to this source",
                            onClick = { confirmingUndo = true },
                            trailing = null,
                            titleColor = Palette.hot,
                            modifier = Modifier.remembersFocus(focus, UNDO_ALL),
                        )
                        (editProblem ?: model.editsProblem)?.let { ProblemText(it) }
                        Footnote("Changes stay on this Shield. The source's own list doesn't change.")
                    }
                }
            }
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader("Folders")
                    // Above the folders rather than under them, where a long list would keep it off the screen.
                    if (move == null && rows.isNotEmpty()) {
                        Footnote("Select a folder to edit its channels. Hold down OK on one to hide, rename or move it.")
                    }
                }
            }
            val shownProblem = problem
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
                folders == null -> item(key = "loading") { Loading() }
                rows.isEmpty() -> item(key = "empty") { Message("This source has no live TV channels.") }
                else -> {
                    items(rows, key = { folderRow(it.id) }) { folder ->
                        val moving = move?.id == folder.id
                        FolderEditRow(
                            folder,
                            moving = moving,
                            onClick = {
                                if (move != null) {
                                    finishMove()
                                } else {
                                    val content = ChannelListContent.Folder(SourceFolder(folder.id, folder.sourceName))
                                    navigator.push(Screen.FolderEditor(source.id, content))
                                }
                            },
                            onLongClick = if (move == null) ({ menuFor = folder }) else null,
                            modifier = Modifier
                                .remembersFocus(focus, folderRow(folder.id))
                                .then(if (moving) Modifier.movingRow(::step) else Modifier),
                        )
                    }
                }
            }
        }
    }

    menuFor?.let { folder ->
        val changed = folder.isEdited || edits.channelOrders.containsKey(folder.id)
        ActionMenu(
            folder.name,
            listOfNotNull(
                if (folder.isHidden) {
                    MenuAction("Show") { apply { it.withFolderHidden(folder.id, false) } }
                } else {
                    MenuAction("Hide") { apply { it.withFolderHidden(folder.id, true) } }
                },
                MenuAction("Rename") {
                    navigator.push(
                        Screen.EnterText(
                            TextEntry(
                                "Rename folder",
                                folder.name,
                                hint = "The source calls it ${folder.sourceName}. Leave this empty to use that.",
                            ) { name -> model.edit(source) { it.withFolderName(folder, name) } },
                        ),
                    )
                },
                MenuAction("Move") {
                    move = MoveMode(folder.id, rows.map(EditedFolder::id))
                    focus.moveTo(folderRow(folder.id))
                },
                if (changed) MenuAction("Undo changes", Palette.hot) { apply { it.withFolderReset(folder) } } else null,
            ),
            onDismiss = { menuFor = null },
        )
    }

    if (confirmingUndo) {
        ConfirmDialog(
            "Undo every change to this source?",
            "Hidden folders and channels show again, names and numbers go back to the source's, and favorites are cleared.",
            confirmLabel = "Undo every change",
            onConfirm = { apply { ChannelEdits.NONE } },
            onDismiss = { confirmingUndo = false },
        )
    }
}
