package com.buddyhug.couchside.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import okhttp3.OkHttpClient

/** A place in the app. Back goes to the one before. */
sealed interface Screen {
    /** Live TV and Sources, or the welcome screen while there are no sources. */
    data object Home : Screen

    class AddXtream(val form: XtreamForm = XtreamForm()) : Screen

    class AddM3U(val form: M3UForm = M3UForm()) : Screen

    class SourceDetail(val sourceId: String) : Screen

    class Channels(val sourceId: String, val folder: SourceFolder) : Screen {
        /** The channel to focus when the list shows: the one played last, or the one that had focus. */
        val focusKey: MutableState<String?> = mutableStateOf(null)
    }

    /** Plays [channels] from [index]. Up and down move through them; [onChannel] hears each one. */
    class Player(
        val sourceId: String,
        val channels: List<LiveChannel>,
        val index: Int,
        val onChannel: (String) -> Unit,
    ) : Screen

    class EnterText(val entry: TextEntry) : Screen
}

/** The screens open now, the last one showing. Each keeps its saved state until it closes. */
class Navigator(private val states: SaveableStateHolder) {
    class Entry(val id: Int, val screen: Screen)

    private var nextId = 0
    private val entries = mutableStateListOf(Entry(nextId++, Screen.Home))

    val current: Entry get() = entries.last()
    val canGoBack: Boolean get() = entries.size > 1

    fun push(screen: Screen) {
        entries += Entry(nextId++, screen)
    }

    fun pop() {
        if (canGoBack) states.removeState(entries.removeAt(entries.lastIndex).id)
    }

    /** Back to Live TV and Sources. */
    fun popToRoot() {
        while (canGoBack) pop()
    }
}

@Composable
fun CouchsideApp(model: AppModel, http: OkHttpClient) {
    val states = rememberSaveableStateHolder()
    val navigator = remember(states) { Navigator(states) }
    BackHandler(enabled = navigator.canGoBack) { navigator.pop() }

    val entry = navigator.current
    Box(Modifier.fillMaxSize().background(Palette.background)) {
        key(entry.id) {
            states.SaveableStateProvider(entry.id) {
                ScreenContent(entry.screen, model, http, navigator)
            }
        }
    }
}

@Composable
private fun ScreenContent(screen: Screen, model: AppModel, http: OkHttpClient, navigator: Navigator) {
    when (screen) {
        Screen.Home ->
            if (model.sources.isEmpty()) {
                WelcomeScreen(
                    model,
                    onAddXtream = { navigator.push(Screen.AddXtream()) },
                    onAddM3U = { navigator.push(Screen.AddM3U()) },
                )
            } else {
                HomeScreen(model, navigator)
            }
        is Screen.AddXtream -> AddXtreamScreen(
            screen.form,
            model,
            onEdit = { navigator.push(Screen.EnterText(it)) },
            onAdded = { navigator.popToRoot() },
        )
        is Screen.AddM3U -> AddM3UScreen(
            screen.form,
            model,
            onEdit = { navigator.push(Screen.EnterText(it)) },
            onAdded = { navigator.popToRoot() },
        )
        is Screen.SourceDetail -> SourceDetailScreen(screen.sourceId, model, onClose = { navigator.pop() })
        is Screen.Channels -> ChannelListScreen(
            screen,
            model,
            onPlay = { channels, index ->
                navigator.push(
                    Screen.Player(screen.sourceId, channels, index, onChannel = { screen.focusKey.value = it }),
                )
            },
            onClose = { navigator.pop() },
        )
        is Screen.Player -> PlayerScreen(screen, model, http, onClose = { navigator.pop() })
        is Screen.EnterText -> TextEntryScreen(screen.entry, onClose = { navigator.pop() })
    }
}
