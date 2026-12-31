package com.buddyhug.couchside.karaoke

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.buddyhug.couchside.core.karaoke.DrillKind
import com.buddyhug.couchside.core.karaoke.SongLine
import com.buddyhug.couchside.core.karaoke.KaraokeEntry
import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.ActionMenu
import com.buddyhug.couchside.ui.Loading
import com.buddyhug.couchside.ui.MenuAction
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.TextEntry
import com.buddyhug.couchside.ui.TextEntryScreen
import com.buddyhug.couchside.ui.colorWash
import okhttp3.OkHttpClient

/** A place in the app. Back goes to the one before. */
sealed interface Screen {
    /** The room: who's singing, and the queue. */
    data object Room : Screen

    class EnterText(val entry: TextEntry) : Screen

    /** The songs folder on the bridge's PC, to put a song in the karaoke queue. */
    class KaraokeSongs(
        /** A queued song a guest only typed: the song picked here takes its place, for [finderFor]. */
        val replaces: String? = null,
        val finderFor: String = "",
        query: String = "",
    ) : Screen {
        /** The search. Kept here because the box it's typed in covers the screen, which forgets its own state. */
        val query: MutableState<String> = mutableStateOf(query)

        /** The search was typed for YouTube, which is asked once the screen is back. */
        val forYouTube: MutableState<Boolean> = mutableStateOf(false)
    }

    /** The owner's Spotify playlists, to take a song's name from. [onPick] gets what to search for. */
    class KaraokeSpotify(val onPick: (String) -> Unit) : Screen

    /** One playlist's songs. [onPick] gets what to search for. */
    class KaraokeSpotifySongs(val id: String, val name: String, val onPick: (String) -> Unit) : Screen

    /** A songs-folder song playing full screen with its timed words. */
    class KaraokeStage(
        val songId: String,
        val title: String,
        val artist: String,
        val singerName: String,
        /** Who else sings, on the second mic. */
        val partner: String? = null,
        /** Just the lyrics: no notes and no score. */
        val casual: Boolean = false,
        /** The demo song inside the app, and who sings it. */
        val demo: Demo? = null,
    ) : Screen

    /** Who sings a duet with [singer]. [names] are the people it could be; [onPick] gets the one picked. */
    class KaraokePartner(val singer: String, names: List<String>, val onPick: (String) -> Unit) : Screen {
        /** Grows with a name typed in, which covers the screen. */
        val names: MutableState<List<String>> = mutableStateOf(names)
    }

    /** The karaoke scoreboards: each profile's, and everyone's. */
    data object KaraokeScores : Screen

    /** Finds how far behind the TV's speakers are. */
    data object KaraokeDelay : Screen

    /** The singing coach's own page. */
    data object Coach : Screen

    /** Practice with the coach. */
    class CoachPractice(
        /** The exercises, in turn. */
        val kinds: List<DrillKind>,
        /** A whole session, kept to compare with. */
        val session: Boolean,
        /** Looks for the singer's range first. */
        val findRange: Boolean,
        /** A song's line to practice, instead of exercises. */
        val line: SongLine? = null,
    ) : Screen

    /** A karaoke video in YouTube's own player, with the singer and a party score beside it. */
    class KaraokeVideo(
        val videoId: String,
        val title: String,
        val channel: String,
        val singerName: String,
        val partner: String? = null,
        /** No score. */
        val casual: Boolean = false,
    ) : Screen
}

/** The screens open now, the last one showing. Each keeps its saved state until it closes. */
class Navigator(private val states: SaveableStateHolder) {
    class Entry(val id: Int, val screen: Screen)

    private var nextId = 0
    private val entries = mutableStateListOf(Entry(nextId++, Screen.Room))

    val current: Entry get() = entries.last()
    val canGoBack: Boolean get() = entries.size > 1

    fun push(screen: Screen) {
        entries += Entry(nextId++, screen)
    }

    fun pop() {
        if (canGoBack) states.removeState(entries.removeAt(entries.lastIndex).id)
    }
}

/** The whole app: Couchside is asked for its bridge each time this comes on screen, then the room opens. */
@Composable
internal fun KaraokeApp(model: KaraokeModel, bridge: KaraokeBridge, couchside: CouchsideLink, http: OkHttpClient) {
    val states = rememberSaveableStateHolder()
    val navigator = remember(states) { Navigator(states) }
    var answer by remember { mutableStateOf<CouchsideLink.Answer?>(null) }
    // Counts the times the app came on screen, and Try again.
    var asked by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(Unit) {
        asked++
        onStopOrDispose { }
    }
    LaunchedEffect(asked) {
        val now = couchside.ask()
        val handover = (now as? CouchsideLink.Answer.Has)?.handover
        // A song that's on goes on with the bridge it has.
        if (handover == null && answer is CouchsideLink.Answer.Has && navigator.canGoBack) return@LaunchedEffect
        bridge.use(handover)
        handover?.let(model::take)
        answer = now
    }
    BackHandler(enabled = navigator.canGoBack) { navigator.pop() }

    var demoMenu by remember { mutableStateOf(false) }
    if (demoMenu) ActionMenu(
        "${DemoSong.TITLE} · the demo song",
        listOf(
            MenuAction("Watch how it works") { navigator.push(demoStage(DemoSong.SINGER, null, Demo.WATCH)) },
            MenuAction("Sing it") { navigator.push(demoStage(model.profiles.active.name, null, Demo.SING)) },
            MenuAction("Sing it as a duet, with two mics") {
                val singer = model.profiles.active.name
                val names = model.profiles.profiles.map { it.name }.filterNot { it.equals(singer, ignoreCase = true) }
                navigator.push(Screen.KaraokePartner(singer, names) { navigator.push(demoStage(singer, it, Demo.SING)) })
            },
        ),
        onDismiss = { demoMenu = false },
    )
    val onDemo = { demoMenu = true }
    val onCoach = { navigator.push(Screen.Coach) }

    Box(Modifier.fillMaxSize()) {
        val now = answer
        // The demo song needs no bridge, so it can be open over a page that does.
        val open = navigator.canGoBack || (now as? CouchsideLink.Answer.Has)?.handover?.paired == true
        // The stage has a ground of its own over all of this, and a song leaves the Shield little time to draw what isn't seen.
        // Elsewhere, the four washes of color are kept as one picture.
        if (!open || navigator.current.screen !is Screen.KaraokeStage) {
            Box(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).colorWash())
        }
        if (open) {
            val entry = navigator.current
            key(entry.id) {
                states.SaveableStateProvider(entry.id) { ScreenContent(entry.screen, model, bridge, http, navigator, onDemo, onCoach) }
            }
        } else when (now) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading("Opening the karaoke room…") }
            is CouchsideLink.Answer.Has -> NeedsCouchside("Pair Couchside first", KaraokeBridge.UNPAIRED, onDemo, onCoach) { asked++ }
            CouchsideLink.Answer.NoCouchside -> NeedsCouchside(
                "Couchside isn't ready",
                "Karaoke uses Couchside's connection to your PC. Install the newest Couchside on this TV and pair it with your bridge, then come back.",
                onDemo,
                onCoach,
            ) { asked++ }
            CouchsideLink.Answer.Refused -> NeedsCouchside(
                "Couchside didn't answer",
                "Both apps have to be built on the same PC to talk to each other. Install both again from there, then come back.",
                onDemo,
                onCoach,
            ) { asked++ }
        }
    }
}

@Composable
private fun NeedsCouchside(title: String, text: String, onDemo: () -> Unit, onCoach: () -> Unit, onAgain: () -> Unit) {
    val button = remember { FocusRequester() }
    LaunchedEffect(Unit) { button.requestFocus() }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(text, Modifier.widthIn(max = 560.dp), color = Palette.mute, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Try again", onClick = onAgain, primary = true, modifier = Modifier.focusRequester(button))
            ActionButton("Demo song", onClick = onDemo)
            // The coach needs only the mic.
            ActionButton("Singing coach", onClick = onCoach)
        }
    }
}

@Composable
private fun ScreenContent(screen: Screen, model: KaraokeModel, bridge: KaraokeBridge, http: OkHttpClient, navigator: Navigator, onDemo: () -> Unit, onCoach: () -> Unit) {
    when (screen) {
        Screen.Room -> RoomScreen(
            model,
            bridge,
            onAddSong = { navigator.push(Screen.KaraokeSongs()) },
            onSing = { entry, how, others -> sing(entry, how, others, model, navigator) },
            onFind = { navigator.push(Screen.KaraokeSongs(replaces = it.id, finderFor = it.singerName, query = it.song.search)) },
            onScores = { navigator.push(Screen.KaraokeScores) },
            onDelay = { navigator.push(Screen.KaraokeDelay) },
            onDemo = onDemo,
            onCoach = onCoach,
        )
        is Screen.EnterText -> TextEntryScreen(screen.entry, onClose = { navigator.pop() })
        is Screen.KaraokeSongs -> KaraokeSongsScreen(screen, bridge, model.profiles.active.name, navigator)
        is Screen.KaraokeStage -> KaraokeStageScreen(
            screen,
            model,
            bridge,
            http,
            onPractise = {
                navigator.pop()
                navigator.push(Screen.CoachPractice(listOf(DrillKind.LINE), session = false, findRange = false, line = it))
            },
            onClose = { navigator.pop() },
        )
        is Screen.KaraokePartner -> KaraokePartnerScreen(screen, navigator)
        Screen.KaraokeScores -> KaraokeScoresScreen(model)
        Screen.KaraokeDelay -> KaraokeDelayScreen(model)
        Screen.Coach -> CoachScreen(model, navigator)
        is Screen.CoachPractice -> CoachPracticeScreen(screen, model, onClose = { navigator.pop() })
        is Screen.KaraokeSpotify -> SpotifyPlaylistsScreen(screen, bridge, navigator)
        is Screen.KaraokeSpotifySongs -> SpotifySongsScreen(screen, bridge, navigator)
        is Screen.KaraokeVideo -> KaraokeVideoScreen(screen, model, bridge, onClose = { navigator.pop() })
    }
}

private fun demoStage(singer: String, partner: String?, demo: Demo) = Screen.KaraokeStage("demo", DemoSong.TITLE, DemoSong.ARTIST, singer, partner, demo = demo)

/** Opens [entry]'s song the way picked, for a duet after asking who else sings. */
private fun sing(entry: KaraokeEntry, how: KaraokeHow, others: List<String>, model: KaraokeModel, navigator: Navigator) {
    val song = entry.song
    val open = { partner: String? ->
        val casual = how == KaraokeHow.LYRICS
        navigator.push(
            if (song.source == "youtube") Screen.KaraokeVideo(song.ref ?: "", song.title, song.artist, entry.singerName, partner, casual)
            else Screen.KaraokeStage(song.ref ?: "", song.title, song.artist, entry.singerName, partner, casual),
        )
    }
    if (how == KaraokeHow.DUET) {
        val names = (model.profiles.profiles.map { it.name } + others).distinctBy { it.lowercase() }
        navigator.push(Screen.KaraokePartner(entry.singerName, names.filterNot { it.equals(entry.singerName, ignoreCase = true) }) { open(it) })
    } else {
        open(null)
    }
}
