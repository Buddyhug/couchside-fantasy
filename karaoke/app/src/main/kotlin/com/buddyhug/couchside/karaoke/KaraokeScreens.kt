package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.ActionMenu
import com.buddyhug.couchside.ui.FocusSurface
import com.buddyhug.couchside.ui.Loading
import com.buddyhug.couchside.ui.LocalOnCream
import com.buddyhug.couchside.ui.MenuAction
import com.buddyhug.couchside.ui.Message
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.QrCode
import com.buddyhug.couchside.ui.RowInk
import com.buddyhug.couchside.ui.ScreenTitle
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.TextEntry
import com.buddyhug.couchside.ui.bar
import com.buddyhug.couchside.ui.videoView
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.LocalTextStyle
import com.buddyhug.couchside.core.karaoke.DemoGuide
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeWords
import com.buddyhug.couchside.core.karaoke.NoteLine
import com.buddyhug.couchside.core.karaoke.SmoothClock
import com.buddyhug.couchside.core.karaoke.SungNote
import com.buddyhug.couchside.core.karaoke.SingScorer
import com.buddyhug.couchside.core.karaoke.SongEar
import com.buddyhug.couchside.core.karaoke.SongHelp
import com.buddyhug.couchside.core.karaoke.SongLine
import com.buddyhug.couchside.core.karaoke.SongTip
import com.buddyhug.couchside.core.karaoke.KaraokeVideo
import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import com.buddyhug.couchside.core.karaoke.VocalMix
import com.buddyhug.couchside.core.karaoke.VoiceDot
import kotlinx.coroutines.flow.map
import com.buddyhug.couchside.core.karaoke.KaraokeScore
import androidx.compose.ui.unit.TextUnit
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import com.buddyhug.couchside.core.karaoke.KaraokeLyricLine
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeSongList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import kotlin.math.abs

/** Couchside green: the sung part of a lyric line. */
internal val SUNG = Color(0xFF3CF0A0)

/** A duet's two singers. */
internal val SINGER_COLORS = listOf(SUNG, Color(0xFFFF8AC2))

private const val NO_USB_MIC = "No USB mic found. Plug one in to be scored."

/** How often a song asks whether its words are written yet. */
private const val WORDS_AGAIN_MS = 15_000L

/** One press of Rewind or Fast-forward on the sound delay. */
private const val DELAY_STEP_MS = 20

/**
 * The songs in the bridge's songs folder and karaoke videos on YouTube, to search and put in the queue
 * under [singerName] (the profile watching). Opened for a song a guest only typed ([Screen.KaraokeSongs.replaces]),
 * the one picked takes that song's place in the queue instead.
 */
@Composable
internal fun KaraokeSongsScreen(screen: Screen.KaraokeSongs, bridge: KaraokeBridge, singerName: String, navigator: Navigator) {
    var query by screen.query
    var list by remember { mutableStateOf<KaraokeSongList?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var wordsUrl by remember { mutableStateOf<String?>(null) }
    var fixing by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var confirmSplit by remember { mutableStateOf(false) }
    val finding = screen.replaces != null
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    // Asked for with a button, since the bridge has 100 YouTube searches a day.
    var videos by remember(query) { mutableStateOf<List<KaraokeVideo>?>(null) }
    var searching by remember(query) { mutableStateOf(false) }
    // What [videos] are: official music videos, or karaoke ones, which come first.
    var official by remember(query) { mutableStateOf(false) }

    LaunchedEffect(Unit) { first.requestFocus() }
    LaunchedEffect(Unit) {
        wordsUrl = try {
            bridge.karaoke(KaraokeAsk.LOAD).wordsUrl
        } catch (_: BridgeHttpException) {
            null
        }
    }

    fun findVideos(musicVideos: Boolean = false) {
        if (searching) return
        searching = true
        note = null
        scope.launch {
            try {
                videos = if (musicVideos) bridge.officialVideos(query) else bridge.karaokeVideos(query)
                official = musicVideos
            } catch (e: BridgeHttpException) {
                note = e.message
            }
            searching = false
        }
    }
    LaunchedEffect(screen.forYouTube.value) {
        if (!screen.forYouTube.value) return@LaunchedEffect
        screen.forYouTube.value = false
        if (query.isNotBlank()) findVideos()
    }

    LaunchedEffect(query, attempt) {
        try {
            val found = if (attempt > 0 && query.isEmpty()) bridge.karaokeRescan() else bridge.karaokeSongs(query)
            list = found
            problem = null
            // Nothing in the folder: YouTube is where they'd look next, so it's asked without another press.
            if (query.isNotBlank() && found.songs.isEmpty() && found.problem == null && found.youtube && videos == null) findVideos()
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }

    fun add(id: String, source: String = "library") {
        scope.launch {
            try {
                val entry = screen.replaces
                if (entry != null) bridge.karaokeSetSong(entry, id, source) else bridge.karaokeAdd(singerName, id, source)
                navigator.pop()
            } catch (e: BridgeHttpException) {
                note = e.message
            }
        }
    }

    fun splitAll() {
        scope.launch {
            note = try {
                bridge.karaokeSplitAll()
                "Your PC is working through your songs, a few minutes each. Leave the bridge running."
            } catch (e: BridgeHttpException) {
                e.message
            }
        }
    }
    // The folder's own chores, out of the way of finding a song.
    if (more) ActionMenu(
        "Your songs folder",
        listOfNotNull(
            MenuAction("Read the folder again") {
                query = ""
                attempt++
            },
            MenuAction("Split all vocals") { confirmSplit = true },
            wordsUrl?.let { MenuAction(if (fixing) "Hide the code for fixing words" else "Fix the words on a phone") { fixing = !fixing } },
        ),
        onDismiss = { more = false },
    )
    if (confirmSplit) {
        val count = list?.let { maxOf(it.total, it.songs.size) } ?: 0
        ActionMenu(
            "Split the vocals of ${if (count == 1) "your song" else "all %,d songs".format(count)}? ${KaraokeVocals.room(count)} on your PC, a few minutes each.",
            listOf(MenuAction("Split them") { splitAll() }, MenuAction("Not now") {}),
            onDismiss = { confirmSplit = false },
        )
    }

    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        if (finding) {
            ScreenTitle("Find ${screen.finderFor.ifBlank { "this singer" }}'s song", "Karaoke · the one you pick takes its place in the queue")
        } else {
            ScreenTitle("Add a song", "Karaoke · sings as ${singerName.ifBlank { "you" }}")
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(
                if (query.isBlank()) "Search your songs" else "Search: ${if (query.length > 18) query.take(17).trimEnd() + "…" else query}",
                onClick = {
                    navigator.push(Screen.EnterText(TextEntry("Find a song", query, hint = "Song or singer") { query = it.trim() }))
                },
                primary = true,
                modifier = Modifier.focusRequester(first),
            )
            if (query.isNotBlank() && list?.youtube == true) {
                ActionButton(if (searching) "Searching YouTube…" else "Find on YouTube", onClick = { findVideos() })
                ActionButton("Official video + lyrics", onClick = { findVideos(musicVideos = true) })
            }
            if (query.isNotBlank() && !finding) ActionButton("Show all", onClick = { query = "" })
            if (query.isBlank()) {
                if (list != null) ActionButton("Search YouTube", onClick = {
                    if (list?.youtube == true) {
                        navigator.push(Screen.EnterText(TextEntry("Find a karaoke video on YouTube", "", hint = "Song or singer") {
                            query = it.trim()
                            screen.forYouTube.value = true
                        }))
                    } else {
                        note = "YouTube search isn't on. Put YOUTUBE_API_KEY in the bridge's .env, then stop the bridge and start it again."
                    }
                })
                if (list?.spotify == true) ActionButton("From Spotify", onClick = { navigator.push(Screen.KaraokeSpotify { query = it }) })
                if (list != null) ActionButton("More…", onClick = { more = true })
            }
        }
        wordsUrl?.takeIf { fixing && query.isBlank() }?.let { url ->
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.background(Palette.card, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                QrCode(url, Modifier.size(132.dp))
                Column(Modifier.width(420.dp)) {
                    Text("Scan to fix words on your phone", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Pick a song, correct the words, and move lines sooner or later. Anyone who scans this can change your lyrics files.", color = Palette.mute, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        note?.let { Text(it, color = Palette.gold, fontSize = 14.sp) }
        val songs = list?.songs.orEmpty()
        when {
            problem != null -> Message(problem.orEmpty())
            list == null -> Loading("Reading your songs folder…")
            list?.problem != null -> Message(list?.problem.orEmpty())
            videos != null -> Unit
            songs.isEmpty() && query.isNotBlank() -> Message(
                "No song in your folder matches \"$query\"." + if (list?.youtube == true) (if (searching) " Looking on YouTube…" else "") else " YouTube search isn't on, so only your folder was searched.",
            )
            songs.isEmpty() -> Message(
                "Your songs folder is empty. Put song files (mp3, m4a, mp4, mkv…) in ${list?.folder ?: "the folder set in the bridge's .env"}, " +
                    "with a .lrc of the same name for timed words, then More… and Read the folder again.",
            )
        }
        if (list?.folder != null && songs.isNotEmpty()) {
            if (videos == null) Text(listOfNotNull("From ${list?.folder}", list?.more).joinToString(" · "), color = Palette.dim, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.widthIn(max = 900.dp)) {
            videos?.let { found ->
                item(key = "youtube") {
                    Text(
                        when {
                            found.isEmpty() -> "No ${if (official) "music" else "karaoke"} video found on YouTube. Try the singer's name too."
                            official -> "Official videos, original singer included, with the words underneath when they're found · youtube.com/t/terms"
                            else -> "Karaoke videos on YouTube · youtube.com/t/terms"
                        },
                        color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                items(found, key = { "youtube:${it.id}" }) { video ->
                    FocusSurface(onClick = { add(video.id, "youtube") }, modifier = Modifier.fillMaxWidth(), color = Palette.card, grow = 1f) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(video.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(video.line, fontSize = 13.sp, maxLines = 1, color = if (LocalOnCream.current) RowInk.text else Palette.mute)
                            }
                            Text("YouTube", fontSize = 12.sp, color = if (LocalOnCream.current) RowInk.text else Palette.dim)
                        }
                    }
                }
                if (songs.isNotEmpty()) item(key = "folder") { Text("In your songs folder", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp)) }
            }
            items(songs, key = { it.id }) { song ->
                FocusSurface(onClick = { add(song.id) }, modifier = Modifier.fillMaxWidth(), color = Palette.card, grow = 1f) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(song.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (song.artist.isNotBlank()) {
                                Text(song.artist, fontSize = 13.sp, maxLines = 1, color = if (LocalOnCream.current) RowInk.text else Palette.mute)
                            }
                        }
                        Text(
                            listOfNotNull(
                                if (song.isVideo) "Video" else "Audio",
                                if (song.auto) "Automatic words" else if (song.lyrics) "Timed words" else null,
                                if (song.notes) "Notes" else null,
                            ).joinToString(" · "),
                            fontSize = 12.sp,
                            color = if (LocalOnCream.current) RowInk.text else Palette.dim,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Plays a song from the songs folder full screen, with its words timed to the music: the line being
 * sung fills in green as it goes, the next line under it. Back leaves (the singer keeps their turn);
 * at the end the room moves to the next singer.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun KaraokeStageScreen(screen: Screen.KaraokeStage, model: KaraokeModel, bridge: KaraokeBridge, http: OkHttpClient, onPractise: (SongLine) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val demo = screen.demo
    val watching = demo == Demo.WATCH
    val song = remember(screen.songId) { if (demo != null) DemoSong(context) else BridgeSong(bridge, screen.songId) }
    val media = song.media

    // The singer's own slider, once the PC has split them from the music. Asked before the song starts,
    // since a split song plays from another file.
    var vocals by remember { mutableStateOf<KaraokeVocals?>(null) }
    val mix = remember { VocalMixProcessor().apply { paired = song.paired } }
    // The demo that sings itself is all singer.
    var singerLevel by remember { mutableIntStateOf(if (watching) 100 else model.profiles.active.karaokeVocals) }
    // Just the lyrics: no notes and no score. The mic only goes to the speakers.
    val casual = screen.casual
    val mixer = remember { VoiceMixer(model, scored = !casual) }
    // Their voice comes from the TV too, unless it's turned down to nothing or the TV couldn't play it.
    var voiceFailed by remember { mutableStateOf<String?>(null) }
    val voiced = mixer.mix.mic > 0 && voiceFailed == null
    var voiceOn by remember { mutableStateOf(false) }
    // How far behind the speakers are: everything on screen and the score go by what's heard.
    val soundDelay = model.karaokeDelayMs
    val heardDelay by rememberUpdatedState(soundDelay)
    val partner = screen.partner.takeUnless { casual }
    val singers = listOfNotNull(screen.singerName.ifBlank { "You" }, partner)
    mix.percent = singerLevel
    LaunchedEffect(screen.songId) {
        vocals = try {
            song.vocals()
        } catch (_: BridgeHttpException) {
            KaraokeVocals()
        }
    }
    // Where the song is. It changes with every picture, so only what shows it reads it: the bar as it's drawn,
    // the clock, the words, the notes. Read here, it would build the whole stage again each time.
    val position = remember { mutableLongStateOf(0L) }
    var positionMs by position
    var durationMs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var hasVideo by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var lyrics by remember { mutableStateOf<KaraokeLyrics?>(null) }
    var lyricsNote by remember { mutableStateOf<String?>(null) }
    var ended by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // OK pauses and asks what next: go on, start over, the next singer, or the queue.
    var menu by remember { mutableStateOf(false) }
    // Counts the times the song was started over, each with a clean score.
    var take by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // Sing mode: the song's notes, the mic, and the score.
    var notes by remember { mutableStateOf<KaraokeNotes?>(null) }
    var micAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var micNote by remember { mutableStateOf<String?>(null) }
    // Sing was picked, and the song has nothing to score against.
    var noNotes by remember { mutableStateOf(false) }
    // A mic plugged in during the song is used from then on.
    val usbMics by rememberUsbMics(context)
    LaunchedEffect(usbMics) {
        voiceFailed = null
        if (!usbMics.isNullOrEmpty() && micNote == NO_USB_MIC) micNote = null
    }
    // The scores change with every sound the mics hear, so, like the position, only what shows them reads them.
    val scores = remember { List(2) { mutableIntStateOf(0) } }
    // Whether anything has been scored yet, which changes once.
    val unscored by remember { derivedStateOf { scores.all { it.intValue == 0 } } }
    var showResults by remember { mutableStateOf(false) }
    // Which singers just did their best at this song.
    var bests by remember { mutableStateOf(emptySet<Int>()) }
    val trails = remember { List(2) { mutableStateListOf<Pair<Long, Float>>() } }
    // In a duet, which mic is whose.
    var swapped by remember { mutableStateOf(false) }
    val words = KaraokeWords.of(model.profiles.active.karaokeWords)
    var wordsShownAt by remember { mutableLongStateOf(0L) }
    var wordsJustChanged by remember { mutableStateOf(false) }
    LaunchedEffect(wordsShownAt) {
        if (wordsShownAt == 0L) return@LaunchedEffect
        wordsJustChanged = true
        delay(2_500)
        wordsJustChanged = false
    }
    var delayShownAt by remember { mutableLongStateOf(0L) }
    var delayShown by remember { mutableStateOf(false) }
    LaunchedEffect(delayShownAt) {
        if (delayShownAt == 0L) return@LaunchedEffect
        delayShown = true
        delay(2_500)
        delayShown = false
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
        if (!granted && !casual) micNote = "Without the mic there's no score. You can allow it in the TV's settings, under Apps."
    }
    val singing = notes?.takeIf { it.found && it.lines.isNotEmpty() }
    // In Sing mode the line under the notes fills in with them.
    val shownLyrics = remember(lyrics, singing) { singing?.let { lyrics?.following(it) } ?: lyrics }
    // What each singer sings, and their score: one of each, or two for a duet.
    val parts = remember(singing, partner) { singing?.let { notes -> singers.indices.map { notes.part(it) } }.orEmpty() }
    val judges = remember(parts, take) { parts.map { SingScorer(it) } }
    // Listens along for the coach's tip at the end. Two singers get none: the card is about who won.
    val ear = remember(parts, take) { parts.singleOrNull()?.takeUnless { watching }?.let(::SongEar) }
    var help by remember { mutableStateOf<SongHelp?>(null) }
    var practise by remember { mutableStateOf<SongLine?>(null) }

    val player = remember(media, vocals) {
        val split = vocals ?: return@remember null
        media?.let { (url, headers) ->
            karaokePlayer(context, http, headers, url, song.split?.takeIf { split.ready }, mix)
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) durationMs = player?.duration?.takeIf { it > 0 } ?: 0L
                if (state == Player.STATE_ENDED) ended = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                hasVideo = videoSize.width > 0 && videoSize.height > 0
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = "This song won't play: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}."
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            player?.release()
        }
    }

    // Leaving the app pauses the song and lets go of the mic. The screensaver stays away while a song is on.
    var onScreen by remember { mutableStateOf(false) }
    LifecycleStartEffect(player) {
        onScreen = true
        onStopOrDispose {
            onScreen = false
            player?.pause()
        }
    }
    val view = LocalView.current
    DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    // Lyrics once the length is known, which helps LRCLIB pick the right version; a file beside the song needs none.
    LaunchedEffect(screen.songId, durationMs > 0 || failed != null) {
        if (lyrics != null || (durationMs <= 0 && failed == null)) return@LaunchedEffect
        try {
            var found = song.lyrics(durationMs.takeIf { it > 0 })
            while (found.making) {
                lyricsNote = "Your PC is writing the words. They'll show here when they're ready."
                delay(WORDS_AGAIN_MS)
                found = song.lyrics(durationMs.takeIf { it > 0 })
            }
            lyrics = found
            lyricsNote = when {
                lyrics?.source == "auto" -> "Words written automatically"
                lyrics?.found != true -> "No words found for this song. Put a .lrc file beside it for timed words."
                lyrics?.synced != true -> "These words aren't timed, so they don't follow the music."
                else -> null
            }
        } catch (e: BridgeHttpException) {
            lyricsNote = e.message
        }
    }
    LaunchedEffect(player) {
        val clock = SmoothClock()
        while (player != null) {
            // Each picture while it plays, so everything glides; paused, now and then.
            withFrameNanos { positionMs = clock.at(it, player.currentPosition - heardDelay, player.isPlaying) }
            if (!player.isPlaying) delay(100)
        }
    }
    LaunchedEffect(screen.songId) {
        if (casual) return@LaunchedEffect
        notes = try {
            song.notes(duet = partner != null)
        } catch (_: BridgeHttpException) {
            null
        }
        noNotes = notes?.found != true
        if (notes?.found == true && !micAllowed && !watching) askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    // Scores [midi], sung by singer [who] when the song was at [at], and adds it to their trail.
    fun hear(who: Int, at: Long, midi: Double?) {
        val judge = judges[who]
        judge.hear(at, midi)
        ear?.hear(at, midi)
        scores[who].intValue = judge.score
        val shown = judge.shownPitch
        val trail = trails[who]
        // Keep the trail to the line on screen.
        val line = parts[who].lines.getOrNull(parts[who].lineAt(at))
        if (line != null) trail.removeAll { it.first < line.startMs - 400 || it.first > at }
        if (shown != null) trail += at to shown.toFloat()
    }
    // The demo that sings itself: its own singer is scored as a mic would be.
    LaunchedEffect(judges, player, onScreen) {
        if (!watching || judges.isEmpty() || !onScreen || player == null) return@LaunchedEffect
        val voice = (song as? DemoSong)?.voice() ?: return@LaunchedEffect
        while (true) {
            delay(voice.stepMs)
            val at = player.currentPosition - heardDelay
            if (player.isPlaying && at >= 0) hear(0, at, voice.at(at))
        }
    }
    LaunchedEffect(judges, micAllowed, player, onScreen, voiced, usbMics) {
        if (watching || judges.isEmpty() || !micAllowed || !onScreen || player == null) return@LaunchedEffect
        if (MicPitch.usbMic(context) == null) micNote = NO_USB_MIC
        // Only a USB mic is played: any other is the TV's own, which would howl.
        val voice = { mixer.mix }.takeIf { voiced && MicPitch.usbMic(context) != null }
        val mics = if (partner != null) MicPitch.pair(context, voice, onProblem = { micNote = it }) else MicPitch.pitches(context, voice).map { MicHeard(0, it) }
        try {
            mics.collect { (mic, midi) ->
                if (!player.isPlaying) return@collect
                // What the mic hears now was sung to what the speakers played a moment ago, and took its own time to get here.
                val at = player.currentPosition - heardDelay - model.karaokeMicDelayMs
                if (at < 0) return@collect
                hear(if (partner != null && swapped) 1 - mic else mic, at, midi)
            }
        } catch (e: MicUnavailable) {
            // Their voice isn't worth losing the score for: this starts again without it, and says so if the mic itself is the trouble.
            if (voice != null) voiceFailed = e.message else micNote = e.message
        }
    }
    LaunchedEffect(voiced, usbMics) {
        // Turning the mic up is asking to be heard. A score asks for the mic by itself.
        if (voiced && !micAllowed && (casual || mixer.open) && MicPitch.usbMic(context) != null) {
            mixer.keep()
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    // Turned off and up again, a voice that failed gets another try.
    LaunchedEffect(mixer.mix.mic == 0) { if (mixer.mix.mic == 0) voiceFailed = null }
    // Without a score, only their voice in the speakers.
    LaunchedEffect(casual, micAllowed, onScreen, voiced, usbMics) {
        voiceOn = false
        if (!casual || !micAllowed || !onScreen || !voiced || MicPitch.usbMic(context) == null) return@LaunchedEffect
        voiceOn = true
        try {
            MicVoice.play(context) { mixer.mix }
        } catch (e: MicUnavailable) {
            voiceOn = false
            voiceFailed = e.message
            micNote = e.message
        }
    }
    // The song's done: the score, then the next singer's turn.
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        // The speakers may still have the last of it to play.
        delay(heardDelay.toLong())
        // No card for a song nobody was heard on: no mic, or it wasn't allowed.
        if (scores.any { it.intValue > 0 }) {
            bests = singers.indices.filter { i ->
                val got = scores[i].intValue
                got > 0 && demo == null && model.addKaraokeScore(KaraokeScore(singers[i], screen.title, screen.artist, got, System.currentTimeMillis(), duet = partner != null))
            }.toSet()
            help = withContext(Dispatchers.Default) { ear?.help() }
            showResults = true
            // A tip takes longer to read.
            withTimeoutOrNull(if (help == null) 20_000 else 40_000) { while (showResults) delay(100) }
        }
        // The demo isn't anybody's turn.
        if (demo == null) try {
            bridge.karaoke(KaraokeAsk.NEXT)
        } catch (_: BridgeHttpException) {
        }
        practise?.let(onPractise) ?: onClose()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The menu is its own window: when it closes, the remote is the stage's again.
    LaunchedEffect(menu) { if (!menu) focus.requestFocus() }

    fun startOver() {
        scores.forEach { it.intValue = 0 }
        trails.forEach { it.clear() }
        take++
        player?.seekTo(0)
        player?.play()
    }
    fun nextSinger() {
        scope.launch {
            try {
                bridge.karaoke(KaraokeAsk.NEXT)
            } catch (_: BridgeHttpException) {
            }
            onClose()
        }
    }
    if (menu) ActionMenu(
        if (failed != null) "This song won't play" else "Paused · ${screen.title}",
        listOfNotNull(
            MenuAction("Go on") { player?.play() }.takeIf { failed == null },
            MenuAction("Start over") { startOver() }.takeIf { failed == null },
            MenuAction("Next singer") { nextSinger() }.takeIf { demo == null },
            // The singer keeps their turn.
            MenuAction(if (demo != null) "Leave the demo" else "Back to the queue") { onClose() },
        ),
        onDismiss = { menu = false },
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(STAGE)
            .focusRequester(focus)
            .onKeyEvent { event ->
                if (!showResults && mixer.takes(event)) return@onKeyEvent true
                // The card's own buttons have the remote.
                if (showResults && help?.hardest != null) return@onKeyEvent false
                // Left and Right turn the original singer down and up, and keep going while held.
                if (vocals?.ready == true && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    if (event.type == KeyEventType.KeyDown) {
                        singerLevel = VocalMix.level(singerLevel, if (event.key == Key.DirectionRight) 1 else -1)
                    } else if (!watching) {
                        model.setKaraokeVocals(singerLevel)
                    }
                    return@onKeyEvent true
                }
                // Rewind and Fast-forward nudge the sound delay, to match by ear.
                if (event.key == Key.MediaRewind || event.key == Key.MediaFastForward) {
                    if (event.type == KeyEventType.KeyDown) {
                        model.setKaraokeDelay(soundDelay + if (event.key == Key.MediaFastForward) DELAY_STEP_MS else -DELAY_STEP_MS)
                        delayShownAt = System.currentTimeMillis()
                    }
                    return@onKeyEvent true
                }
                if (casual && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                    if (event.type == KeyEventType.KeyDown) {
                        mixer.turnMic(if (event.key == Key.DirectionUp) 1 else -1)
                    } else {
                        mixer.keep()
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        if (showResults) {
                            showResults = false
                        } else if (!ended) {
                            player?.pause()
                            menu = true
                        }
                        true
                    }
                    Key.MediaPlayPause, Key.Spacebar -> {
                        if (showResults) showResults = false else player?.let { if (it.isPlaying) it.pause() else it.play() }
                        true
                    }
                    // Where the words show, changed mid-song and kept for this profile.
                    Key.DirectionUp, Key.DirectionDown, Key.Menu -> {
                        if (singing == null) return@onKeyEvent false
                        if (partner != null) {
                            swapped = !swapped
                            return@onKeyEvent true
                        }
                        model.setKaraokeWords(words.next())
                        wordsShownAt = System.currentTimeMillis()
                        true
                    }
                    Key.MediaPlay -> player?.play().let { true }
                    Key.MediaPause -> player?.pause().let { true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        if (player != null && hasVideo) {
            AndroidView(
                factory = { ctx -> videoView(ctx, player, captions = false).apply { keepScreenOn = true } },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
            // Darker at the bottom so the words read over any picture.
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000))))
        } else if (media != null && onScreen && demo == null) {
            KaraokeBackdropView(screen.songId, bridge, http, position, playing)
        }

        // Title, singer and how far along.
        Column(Modifier.align(Alignment.TopStart).padding(start = 96.dp, end = 96.dp, top = 40.dp).fillMaxWidth()) {
            // Clear of the score on the right.
            Text(screen.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = if (singing != null && partner == null) 300.dp else 0.dp))
            Text(
                listOf(if (partner != null) "${singers[0]} and $partner are singing" else screen.singerName.takeIf { it.isNotBlank() }?.let { "$it is singing" }, screen.artist.takeIf { it.isNotBlank() })
                    .filterNotNull().joinToString(" · "),
                color = Palette.mute,
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(10.dp))
            // How far along, drawn without building anything again: the position changes with every picture.
            Box(
                // In a layer of its own, as the notes and words are: only it is drawn again, not the whole stage.
                Modifier.fillMaxWidth().height(4.dp).graphicsLayer().background(Palette.line, RoundedCornerShape(2.dp)).drawBehind {
                    val share = if (durationMs > 0) (position.longValue.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    if (share > 0f) drawRoundRect(SUNG, size = Size(size.width * share, size.height), cornerRadius = CornerRadius(2.dp.toPx()))
                },
            )
            Row {
                SongClock(position, Modifier.weight(1f))
                if (!playing && !ended && player != null && failed == null && durationMs > 0) Text("Paused · OK for the menu", color = Palette.mute, fontSize = 12.sp)
                Spacer(Modifier.width(12.dp))
                Text(if (durationMs > 0) karaokeClock(durationMs) else "", color = Palette.dim, fontSize = 12.sp)
            }
        }

        if (singing != null && failed == null) {
            if (partner == null) NoteLane(
                singing,
                judges.firstOrNull(),
                trails[0],
                position,
                words.onNotes,
                SUNG,
                Modifier.align(Alignment.TopCenter).padding(start = 96.dp, end = 96.dp, top = 132.dp).fillMaxWidth().height(if (words.asLine) 196.dp else 300.dp),
            )
            if (partner != null) {
                Column(
                    Modifier.align(Alignment.TopCenter).padding(start = 96.dp, end = 96.dp, top = 126.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    parts.forEachIndexed { i, part ->
                        DuetLane(singers[i], part, judges.getOrNull(i), trails[i], position, scores[i], SINGER_COLORS[i])
                    }
                }
                if (!mixer.open) Text(
                    "Up or Down swaps the mics" + (if (swapped) " · Swapped" else "") + " · hold OK for the mic mixer",
                    fontSize = 12.sp,
                    color = Palette.dim,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 96.dp, bottom = 28.dp),
                )
            }
            if (partner == null) Column(Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 96.dp), horizontalAlignment = Alignment.End) {
                ScoreNow(scores[0], atEnd = true)
                val label = if (wordsJustChanged) "Words: ${words.label}" else "Up or Down: words ${words.label.lowercase()}"
                val about = if (singing.heard) "Notes made from the recording" else if (singing.duet) "Duet: the first singer's part" else null
                Text(listOfNotNull(about, label).joinToString(" · "), fontSize = 12.sp, color = Palette.dim)
            }
        }
        if (!casual && partner == null && singing != null && !showResults && !mixer.open) {
            Text("Hold OK for the mic mixer", fontSize = 12.sp, color = Palette.dim, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 96.dp, bottom = 28.dp))
        }
        if (delayShown && !mixer.open) {
            Text(
                "Sound delay $soundDelay ms",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).background(Palette.panel, CircleShape).padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        if (casual && !mixer.open) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = 96.dp, bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (micNote != null || (!voiceOn && mixer.mix.mic > 0)) {
                    Text(micNote ?: "No USB mic, so sing out", fontSize = 12.sp, color = Palette.dim)
                } else {
                    Text("Your mic", fontSize = 13.sp, color = Palette.mute)
                    LevelBar(mixer.mix.mic)
                    Text(if (mixer.mix.mic > 0 && soundDelay > ECHO_MS) "Up or Down · off if it echoes · hold OK for more" else "Up or Down · hold OK for echo and tune", fontSize = 12.sp, color = Palette.dim)
                }
            }
        }
        vocals?.takeIf { !mixer.open }?.let { split ->
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (split.ready) {
                    Text("Singer", fontSize = 13.sp, color = Palette.mute)
                    LevelBar(singerLevel)
                    Text("Left or Right", fontSize = 12.sp, color = Palette.dim)
                } else {
                    split.line?.let { Text("$it. This turn plays the full song.", fontSize = 12.sp, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(start = 96.dp, end = 96.dp, bottom = 72.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val timed = shownLyrics
            when {
                media == null -> Message("Pair this TV with the bridge first.")
                failed != null -> Message(failed.orEmpty())
                showResults -> Unit
                singing != null && (partner != null || !words.asLine) -> Unit
                timed != null && timed.synced -> TimedLines(timed, position, before = singing == null)
                timed != null && timed.found -> timed.lines.take(4).forEach { Text(it.text, fontSize = 26.sp, color = Palette.mute, textAlign = TextAlign.Center) }
                durationMs <= 0 -> Loading("Starting the song…")
            }
            // In a duet it can be about one mic only, while the other scores.
            val noScore = when {
                !noNotes -> null
                // The PC makes notes from the singer once the song is split, so a later turn may have them.
                vocals?.busy == true -> "No notes for this song yet, so no score this time. Your PC is still splitting its vocals."
                else -> "This song has no notes, so there's no score."
            }
            (micNote ?: noScore)?.takeIf { !casual && (unscored || partner != null) && !showResults }?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = Palette.gold, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            if (watching && !showResults && failed == null) DemoTip(position)
            lyricsNote?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }

        if (mixer.open && !showResults) {
            MixerStrip(mixer, soundDelay, voiceTrouble(mixer.mix, context, micAllowed, voiceFailed), Modifier.align(Alignment.BottomCenter).padding(start = 96.dp, end = 96.dp, bottom = 10.dp).fillMaxWidth())
        }
        if (showResults) {
            Column(
                Modifier.align(Alignment.Center).background(Palette.panel, RoundedCornerShape(24.dp)).padding(horizontal = 56.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(64.dp)) {
                    singers.forEachIndexed { i, name ->
                        val got = scores[i].intValue
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(name, fontSize = 18.sp, color = Palette.mute)
                            Text("%,d".format(got), fontSize = 64.sp, fontWeight = FontWeight.Bold, color = SINGER_COLORS[i])
                            Text(SingScorer.rating(got), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            if (i in bests) Text("Best yet at this song", fontSize = 14.sp, color = Palette.gold)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                val (one, other) = scores.map { it.intValue }
                if (partner != null) {
                    Text(if (one == other) "A tie!" else "${singers[if (one > other) 0 else 1]} wins", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                }
                help?.let { SongTipCard(it) }
                val line = help?.hardest
                if (line == null) {
                    Text(if (demo != null) "OK to go back · demo scores aren't kept" else "OK for the next singer", fontSize = 14.sp, color = Palette.dim)
                } else {
                    val button = remember { FocusRequester() }
                    LaunchedEffect(Unit) { button.requestFocus() }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ActionButton(if (demo != null) "Go back" else "Next singer", onClick = { showResults = false }, primary = true, modifier = Modifier.focusRequester(button))
                        ActionButton("Practice this line", onClick = {
                            practise = line
                            showResults = false
                        })
                    }
                }
            }
        }
    }
}

/** The coach's tip after a song, and the line it would practice. */
@Composable
private fun SongTipCard(help: SongHelp) {
    Column(Modifier.widthIn(max = 560.dp).padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(help.tip.said, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (help.tip == SongTip.GOOD) SUNG else Palette.gold, textAlign = TextAlign.Center)
        Text(help.tip.advice, fontSize = 15.sp, lineHeight = 21.sp, color = Palette.mute, textAlign = TextAlign.Center)
        help.hardest?.line?.text?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(10.dp))
            Text("Your hardest line", fontSize = 13.sp, color = Palette.dim)
            Text("\u201C$it\u201D", fontSize = 18.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** What to notice now, while the demo sings itself. */
@Composable
private fun DemoTip(position: LongState) {
    val tip by remember { derivedStateOf { DemoGuide.tipAt(position.longValue) } }
    Spacer(Modifier.height(10.dp))
    Text(tip, color = Palette.gold, fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
}

/** One singer of a duet: their name and score beside their own notes. */
@Composable
private fun DuetLane(name: String, notes: KaraokeNotes, judge: SingScorer?, trail: List<Pair<Long, Float>>, position: LongState, score: IntState, color: Color) {
    Row(Modifier.fillMaxWidth().height(150.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(120.dp)) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ScoreNow(score, 26.sp)
        }
        NoteLane(notes, judge, trail, position, true, color, Modifier.weight(1f).fillMaxHeight())
    }
}

/** A level from nothing to full, with its percent. [chosen] is on the cream of the row the remote is on. */
@Composable
internal fun LevelBar(percent: Int, chosen: Boolean = false) {
    Box(Modifier.width(120.dp).height(5.dp).background(if (chosen) Palette.ink.copy(alpha = 0.25f) else Palette.line, RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth(percent / 100f).height(5.dp).background(if (chosen) Palette.ink else Palette.cream, RoundedCornerShape(3.dp)))
    }
    Text(if (percent == 0) "Off" else "$percent%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (chosen) Palette.ink else Palette.text)
}

/**
 * The score so far. It can change 25 times a second, so it's drawn in a box of its own size: a new score
 * neither builds nor lays out anything around it.
 */
@Composable
private fun ScoreNow(score: IntState, size: TextUnit = 34.sp, atEnd: Boolean = false) {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = size, fontWeight = FontWeight.Bold, color = Palette.cream))
    val room = remember(measurer, style) { measurer.measure("00,000", style).size }
    Canvas(with(LocalDensity.current) { Modifier.size(room.width.toDp(), room.height.toDp()) }.graphicsLayer()) {
        val laid = measurer.measure("%,d".format(score.intValue), style)
        drawText(laid, topLeft = Offset(if (atEnd) this.size.width - laid.size.width else 0f, 0f))
    }
}

/** The time sung so far, written again once a second. */
@Composable
private fun SongClock(position: LongState, modifier: Modifier) {
    val seconds by remember { derivedStateOf { position.longValue / 1000 } }
    Text(karaokeClock(seconds * 1000), color = Palette.dim, fontSize = 12.sp, modifier = modifier)
}

/** The line being sung, filling in as it goes, with the next one under it and ([before]) the one before faded above. */
@Composable
internal fun TimedLines(lyrics: KaraokeLyrics, position: LongState, before: Boolean) {
    // Built again when the line changes, not for every step of the song.
    val at by remember(lyrics) { derivedStateOf { lyrics.lineAt(position.longValue) } }
    val previous = lyrics.lines.getOrNull(at - 1)
    val current = lyrics.lines.getOrNull(at)
    val next = lyrics.lines.getOrNull(at + 1)
    if (before) {
        Text(previous?.text.orEmpty(), fontSize = 22.sp, color = Palette.dim, textAlign = TextAlign.Center, maxLines = 1)
        Spacer(Modifier.height(8.dp))
    }
    if (current == null) {
        CountIn(lyrics.lines.firstOrNull(), position)
    } else {
        SungLine(current, position)
    }
    Spacer(Modifier.height(10.dp))
    Text((next ?: if (current == null) lyrics.lines.firstOrNull() else null)?.text.orEmpty(), fontSize = 26.sp, color = Palette.mute, textAlign = TextAlign.Center, maxLines = 2)
}

/** Before the first line: counts in its last five seconds. */
@Composable
private fun CountIn(first: KaraokeLyricLine?, position: LongState) {
    val wait by remember(first) { derivedStateOf { first?.let { ((it.startMs - position.longValue) / 1000).toInt() } ?: 0 } }
    Text(if (wait in 1..5) "$wait…" else "♪", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Palette.cream)
}

/**
 * The line being sung: its letters turn green up to where the song is. The line is laid out once, and the
 * green is the same letters drawn over it, cut off after the last one sung, so each step only draws.
 */
@Composable
private fun SungLine(line: KaraokeLyricLine, position: LongState) {
    val sung = remember(line) {
        derivedStateOf { (line.text.length * line.sungShare(position.longValue)).coerceIn(0f, line.text.length.toFloat()) }
    }
    var laidOut by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        line.text,
        color = Palette.cream,
        // A little smaller when that keeps a longer line on one row, clear of the notes above it.
        fontSize = if (line.text.length in 33..42) 33.sp else 40.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        // Room for the whole letters of each line: the green is cut to the lines' boxes, and a long line's two rows ran into each other.
        lineHeight = 50.sp,
        maxLines = 2,
        onTextLayout = { laidOut = it },
        modifier = Modifier.graphicsLayer().drawWithContent {
            drawContent()
            val layout = laidOut ?: return@drawWithContent
            val length = layout.layoutInput.text.length
            val done = sung.value.coerceAtMost(length.toFloat())
            if (done <= 0f || length == 0) return@drawWithContent
            val letter = done.toInt().coerceAtMost(length - 1)
            // Up to part of the letter being sung, so the green glides instead of stepping.
            val edge = layout.getBoundingBox(letter).let { it.left + it.width * (done - letter) }
            val row = layout.getLineForOffset(letter)
            // Cut by plain boxes, one a row: cutting by a shape is far more work for the Shield, with every picture.
            for (i in 0..row) clipRect(0f, layout.getLineTop(i), if (i < row) size.width else edge, layout.getLineBottom(i)) { drawText(layout, color = SUNG) }
        },
    )
}

internal fun karaokeClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * The line of notes being sung, SingStar style: a bar per note at its pitch, the singer's pitch as a
 * dot with a tail, the parts sung on pitch filled in, and (with [syllables]) each note's word under it.
 */
@Composable
private fun NoteLane(
    notes: KaraokeNotes,
    scorer: SingScorer?,
    trail: List<Pair<Long, Float>>,
    position: LongState,
    syllables: Boolean,
    /** What's been sung, in the singer's color. */
    sung: Color,
    modifier: Modifier,
) {
    // Built again when the line changes; where the song is within it is read as the lane is drawn.
    val lineIndex by remember(notes) { derivedStateOf { notes.lineAt(position.longValue) } }
    val line = notes.lines.getOrNull(lineIndex) ?: return
    // How many of the line's notes have started and ended: its words change color only then.
    val passed by remember(line) { derivedStateOf { line.notes.count { position.longValue >= it.startMs } to line.notes.count { position.longValue >= it.endMs } } }
    // A new line comes up softly instead of all at once.
    val shown = remember(line) { Animatable(0f) }
    LaunchedEffect(line) { shown.animateTo(1f, tween(220)) }
    // Room for a line's every word in each of its three styles, so drawing one again lays none out.
    val measurer = rememberTextMeasurer(cacheSize = 96)
    val base = LocalTextStyle.current
    val sungStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = sung))
    val nowStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.cream))
    val laterStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Palette.mute))
    val dot = remember(notes) { VoiceDot() }
    Box(modifier.background(Color(0x26000000), RoundedCornerShape(18.dp))) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
            // The bars and words, drawn again only as a note starts or ends, and kept as a picture until then.
            Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
                val lane = LaneShape(line, size, density, syllables)
                val (started, ended) = passed
                line.notes.forEachIndexed { i, note ->
                    val left = lane.x(note.startMs)
                    val width = (lane.x(note.endMs) - left).coerceAtLeast(4f)
                    val top = lane.top(note)
                    val r = CornerRadius(lane.bar / 2)
                    if (note.scored) {
                        drawRoundRect(if (note.kind == "golden") Color(0x66FFD54A) else Color(0x40FFFFFF), Offset(left, top), Size(width, lane.bar), r)
                    } else {
                        drawRoundRect(Color(0x55FFFFFF), Offset(left, top), Size(width, lane.bar), r, style = Stroke(1.5.dp.toPx()))
                    }
                    if (syllables && note.text.isNotBlank()) {
                        val style = if (i < ended) sungStyle else if (i < started) nowStyle else laterStyle
                        val laid = measurer.measure(note.text.replace("~", "").trim(), style)
                        val tx = (left + width / 2 - laid.size.width / 2).coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f))
                        drawText(laid, topLeft = Offset(tx, top + lane.bar + 4.dp.toPx()))
                    }
                }
            }
            // The parts sung so far.
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                val positionMs = position.longValue
                val lane = LaneShape(line, size, density, syllables)
                line.notes.forEachIndexed { i, note ->
                    scorer?.hits?.get(lineIndex to i)?.forEach { hit ->
                        // A part still being sung reaches to now, not to when the mic was last heard.
                        val end = if (positionMs - hit.last in 0..HEARD_MS) minOf(positionMs, note.endMs) else hit.last
                        val left = lane.x(hit.first)
                        drawRoundRect(
                            if (note.kind == "golden") Palette.gold else sung,
                            Offset(left, lane.top(note)),
                            Size((lane.x(end) - left).coerceAtLeast(3f), lane.bar),
                            CornerRadius(lane.bar / 2),
                        )
                    }
                }
            }
            // The singer's pitch: a line through what was heard close together, drawn again only as more is heard.
            // A jump of half an octave or more isn't a slide, so it isn't joined.
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                val lane = LaneShape(line, size, density, syllables)
                // The first slanted line and dot a Shield draws hold it up for a few pictures while it gets ready
                // for them, so two that can't be seen go first, before anybody sings.
                if (trail.isEmpty()) {
                    drawLine(UNSEEN, Offset(0f, 0f), Offset(12f, 7f), 4.dp.toPx())
                    drawCircle(UNSEEN, 5.dp.toPx(), Offset(12f, 12f))
                    drawRoundRect(UNSEEN, Offset(0f, 0f), Size(24f, lane.bar), CornerRadius(lane.bar / 2))
                }
                var before: Pair<Long, Offset>? = null
                val leap = lane.y(lane.low) - lane.y(lane.low + 6)
                trail.forEach { (ms, pitch) ->
                    if (ms !in lane.from..lane.to) return@forEach
                    val here = Offset(lane.x(ms), lane.y(pitch.coerceIn(lane.low, lane.high)))
                    val last = before
                    // Square ends with a dot at each joint: the Shield draws a slanted line with round ends as a shape, one by one.
                    if (last != null && ms - last.first in 0..HEARD_MS && abs(here.y - last.second.y) < leap) drawLine(VOICE_PAST, last.second, here, 3.dp.toPx())
                    drawCircle(VOICE_PAST, 1.5.dp.toPx(), here)
                    before = ms to here
                }
            }
        }
        // What moves with every picture: where the song is, and the singer's dot on it with its tail. Both
        // are always there: before a line, they wait at its start.
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val positionMs = position.longValue
            val lane = LaneShape(line, size, density, syllables)
            val now = lane.x(positionMs.coerceIn(lane.from, lane.to))
            drawLine(Color(0x80F4EAD9), Offset(now, 0f), Offset(now, size.height - lane.textRoom), 2.dp.toPx())
            if (scorer == null) return@Canvas
            val heard = trail.lastOrNull()
            dot.move(positionMs, heard?.first, heard?.second)
            // In the middle until they've sung.
            drawVoiceDot(dot, now, lane.y((lane.low + lane.high) / 2), lane.from, lane::x) { lane.y(it.coerceIn(lane.low, lane.high)) }
        }
    }
}

/** Sounds heard no further apart than this, in ms, are one going on. */
private const val HEARD_MS = 120L

/** Where a line's times and pitches fall on a lane of [size]. */
private class LaneShape(line: NoteLine, private val size: Size, density: Float, syllables: Boolean) {
    val from = line.startMs - 300
    val to = line.endMs + 300
    private val span = (to - from).coerceAtLeast(1).toFloat()

    // Room for at least an octave, so a flat line doesn't stretch.
    private val mid = (line.lowest + line.highest) / 2f
    private val half = maxOf(7f, (line.highest - line.lowest) / 2f + 2f)
    val low = mid - half
    val high = mid + half
    val bar = 16 * density
    val textRoom = if (syllables) 30 * density else 0f
    private val height = size.height - textRoom - bar

    fun x(ms: Long) = (ms - from) / span * size.width

    fun y(pitch: Float) = bar / 2 + (1 - (pitch - low) / (high - low)) * height

    fun top(note: SungNote) = y(note.pitch.toFloat()) - bar / 2
}
