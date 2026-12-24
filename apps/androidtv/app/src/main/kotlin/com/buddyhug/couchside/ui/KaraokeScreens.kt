package com.buddyhug.couchside.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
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
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeWords
import com.buddyhug.couchside.core.karaoke.SingScorer
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.core.karaoke.KaraokeVideo
import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import com.buddyhug.couchside.core.karaoke.VocalMix
import com.buddyhug.couchside.playback.VocalMixProcessor
import com.buddyhug.couchside.playback.karaokePlayer
import com.buddyhug.couchside.playback.MicPitch
import com.buddyhug.couchside.playback.MicUnavailable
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import com.buddyhug.couchside.core.karaoke.KaraokeLyricLine
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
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
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.fantasy.FantasyModel.KaraokeAsk
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Couchside green: the sung part of a lyric line. */
internal val SUNG = Color(0xFF3CF0A0)

/**
 * The songs in the bridge's songs folder, to search and put in the queue under [singerName]
 * (the profile watching). Typed requests from phones go through the guest page instead.
 */
@Composable
internal fun KaraokeSongsScreen(screen: Screen.KaraokeSongs, fantasy: FantasyModel, singerName: String, navigator: Navigator) {
    var query by screen.query
    var list by remember { mutableStateOf<KaraokeSongList?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    // Asked for with a button, since the bridge has 100 YouTube searches a day.
    var videos by remember(query) { mutableStateOf<List<KaraokeVideo>?>(null) }
    var searching by remember(query) { mutableStateOf(false) }

    LaunchedEffect(query, attempt) {
        try {
            list = if (attempt > 0 && query.isEmpty()) fantasy.karaokeRescan() else fantasy.karaokeSongs(query)
            problem = null
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }
    LaunchedEffect(Unit) { first.requestFocus() }

    fun findVideos() {
        if (searching) return
        searching = true
        note = null
        scope.launch {
            try {
                videos = fantasy.karaokeVideos(query)
            } catch (e: BridgeHttpException) {
                note = e.message
            }
            searching = false
        }
    }

    fun add(id: String, source: String = "library") {
        scope.launch {
            try {
                fantasy.karaokeAdd(singerName, id, source)
                navigator.pop()
            } catch (e: BridgeHttpException) {
                note = e.message
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle("Add a song", "Karaoke · sings as ${singerName.ifBlank { "you" }}")
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(
                if (query.isBlank()) "Search your songs" else "Search: $query",
                onClick = {
                    navigator.push(Screen.EnterText(TextEntry("Find a song", query, hint = "Song or singer") { query = it.trim() }))
                },
                primary = true,
                modifier = Modifier.focusRequester(first),
            )
            if (query.isNotBlank() && list?.youtube == true) ActionButton(if (searching) "Searching YouTube…" else "Find on YouTube", onClick = { findVideos() })
            if (query.isNotBlank()) ActionButton("Show all", onClick = { query = "" })
            // The folder's own buttons wait while a search is on: they don't all fit the row.
            if (query.isBlank()) {
                if (list?.spotify == true) ActionButton("From Spotify", onClick = { navigator.push(Screen.KaraokeSpotify { query = it }) })
                ActionButton("Read the folder again", onClick = {
                    query = ""
                    attempt++
                })
                ActionButton("Split all vocals", onClick = {
                    scope.launch {
                        note = try {
                            fantasy.karaokeSplitAll()
                            "Your PC is splitting the singers from the music, a few minutes a song. Leave the bridge running."
                        } catch (e: BridgeHttpException) {
                            e.message
                        }
                    }
                })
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
            songs.isEmpty() && query.isNotBlank() -> Message("No song in your folder matches \"$query\"." + if (list?.youtube == true) " Try Find on YouTube." else "")
            songs.isEmpty() -> Message(
                "Your songs folder is empty. Put song files (mp3, m4a, mp4, mkv…) in ${list?.folder ?: "the folder set in the bridge's .env"}, " +
                    "with a .lrc of the same name for timed words, then Read the folder again.",
            )
        }
        if (list?.folder != null && songs.isNotEmpty()) {
            if (videos == null) Text("From ${list?.folder}", color = Palette.dim, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.widthIn(max = 900.dp)) {
            videos?.let { found ->
                item(key = "youtube") {
                    Text(
                        if (found.isEmpty()) "No karaoke video found on YouTube. Try the singer's name too." else "Karaoke videos on YouTube · youtube.com/t/terms",
                        color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                items(found, key = { "youtube:${it.id}" }) { video ->
                    FocusSurface(onClick = { add(video.id, "youtube") }, modifier = Modifier.fillMaxWidth(), color = Palette.card) {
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
                FocusSurface(onClick = { add(song.id) }, modifier = Modifier.fillMaxWidth(), color = Palette.card) {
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
                                if (song.lyrics) "Timed words" else null,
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
internal fun KaraokeStageScreen(screen: Screen.KaraokeStage, model: AppModel, fantasy: FantasyModel, http: OkHttpClient, onClose: () -> Unit) {
    val context = LocalContext.current
    val media = remember(screen.songId) { fantasy.karaokeMedia(screen.songId) }

    // The singer's own slider, once the PC has split them from the music. Asked before the song starts,
    // since a split song plays from another file.
    var vocals by remember { mutableStateOf<KaraokeVocals?>(null) }
    val mix = remember { VocalMixProcessor() }
    var singerLevel by remember { mutableIntStateOf(model.profiles.active.karaokeVocals) }
    mix.percent = singerLevel
    LaunchedEffect(screen.songId) {
        vocals = try {
            fantasy.karaokeVocals(screen.songId)
        } catch (_: BridgeHttpException) {
            KaraokeVocals()
        }
    }
    // Where the song is. It changes 25 times a second, so only what shows it reads it: the bar as it's drawn,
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

    // Sing mode: the song's notes, the mic, and the score.
    var notes by remember { mutableStateOf<KaraokeNotes?>(null) }
    var micAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var micNote by remember { mutableStateOf<String?>(null) }
    // The score changes with every sound the mic hears, so, like the position, only what shows it reads it.
    val scoreNow = remember { mutableIntStateOf(0) }
    var score by scoreNow
    // Whether anything has been scored yet, which changes once.
    val unscored by remember { derivedStateOf { scoreNow.intValue == 0 } }
    var showResults by remember { mutableStateOf(false) }
    val trail = remember { mutableStateListOf<Pair<Long, Float>>() }
    val words = KaraokeWords.of(model.profiles.active.karaokeWords)
    var wordsShownAt by remember { mutableLongStateOf(0L) }
    var wordsJustChanged by remember { mutableStateOf(false) }
    LaunchedEffect(wordsShownAt) {
        if (wordsShownAt == 0L) return@LaunchedEffect
        wordsJustChanged = true
        delay(2_500)
        wordsJustChanged = false
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
        if (!granted) micNote = "Without the mic there's no score. You can allow it in the TV's settings, under Apps."
    }
    val singing = notes?.takeIf { it.found && it.lines.isNotEmpty() }
    // In Sing mode the line under the notes fills in with them.
    val shownLyrics = remember(lyrics, singing) { singing?.let { lyrics?.following(it) } ?: lyrics }
    val scorer = remember(singing) { singing?.let { SingScorer(it) } }

    val player = remember(media, vocals) {
        val split = vocals ?: return@remember null
        media?.let { (url, headers) ->
            karaokePlayer(context, http, headers, url, fantasy.karaokeMedia(screen.songId, split = true)?.first?.takeIf { split.ready }, mix)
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
            lyrics = fantasy.karaokeLyrics(screen.songId, durationMs.takeIf { it > 0 })
            lyricsNote = when {
                lyrics?.found != true -> "No words found for this song. Put a .lrc file beside it for timed words."
                lyrics?.synced != true -> "These words aren't timed, so they don't follow the music."
                else -> null
            }
        } catch (e: BridgeHttpException) {
            lyricsNote = e.message
        }
    }
    LaunchedEffect(player) {
        while (player != null) {
            positionMs = player.currentPosition
            delay(if (player.isPlaying) 40L else 250L)
        }
    }
    LaunchedEffect(screen.songId) {
        notes = try {
            fantasy.karaokeNotes(screen.songId)
        } catch (_: BridgeHttpException) {
            null
        }
        if (notes?.found == true && !micAllowed) askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(scorer, micAllowed, player, onScreen) {
        val judge = scorer ?: return@LaunchedEffect
        if (!micAllowed || !onScreen || player == null) return@LaunchedEffect
        if (MicPitch.usbMic(context) == null) micNote = "No USB mic found. Plug one in to be scored."
        try {
            MicPitch.pitches(context).collect { midi ->
                if (!player.isPlaying) return@collect
                val at = player.currentPosition
                judge.hear(at, midi)
                score = judge.score
                val shown = judge.shownPitch
                // Keep the trail to the line on screen.
                val line = singing?.lines?.getOrNull(singing.lineAt(at))
                if (line != null) trail.removeAll { it.first < line.startMs - 400 || it.first > at }
                if (shown != null) trail += at to shown.toFloat()
            }
        } catch (e: MicUnavailable) {
            micNote = e.message
        }
    }
    // The song's done: the score, then the next singer's turn.
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        // No card for a song nobody was heard on: no mic, or it wasn't allowed.
        if (score > 0) {
            showResults = true
            withTimeoutOrNull(20_000) { while (showResults) delay(100) }
        }
        try {
            fantasy.karaoke(KaraokeAsk.NEXT)
        } catch (_: BridgeHttpException) {
        }
        onClose()
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF261B3A), Color(0xFF12141C))))
            .focusRequester(focus)
            .onKeyEvent { event ->
                // Left and Right turn the original singer down and up, and keep going while held.
                if (vocals?.ready == true && (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)) {
                    if (event.type == KeyEventType.KeyDown) {
                        singerLevel = VocalMix.level(singerLevel, if (event.key == Key.DirectionRight) 1 else -1)
                    } else {
                        model.setKaraokeVocals(singerLevel)
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (showResults) showResults = false else player?.let { if (it.isPlaying) it.pause() else it.play() }
                        true
                    }
                    // Where the words show, changed mid-song and kept for this profile.
                    Key.DirectionUp, Key.DirectionDown, Key.Menu -> {
                        if (singing == null) return@onKeyEvent false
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
        }

        // Title, singer and how far along.
        Column(Modifier.align(Alignment.TopStart).padding(start = 96.dp, end = 96.dp, top = 40.dp).fillMaxWidth()) {
            // Clear of the score on the right.
            Text(screen.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = if (singing != null) 300.dp else 0.dp))
            Text(
                listOf(screen.singerName.takeIf { it.isNotBlank() }?.let { "$it is singing" }, screen.artist.takeIf { it.isNotBlank() })
                    .filterNotNull().joinToString(" · "),
                color = Palette.mute,
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(10.dp))
            // How far along, drawn without building anything again: the position changes 25 times a second.
            Box(
                Modifier.fillMaxWidth().height(4.dp).background(Palette.line, RoundedCornerShape(2.dp)).drawBehind {
                    val share = if (durationMs > 0) (position.longValue.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    if (share > 0f) drawRoundRect(SUNG, size = Size(size.width * share, size.height), cornerRadius = CornerRadius(2.dp.toPx()))
                },
            )
            Row {
                SongClock(position, Modifier.weight(1f))
                if (!playing && !ended && player != null && failed == null && durationMs > 0) Text("Paused · OK to go on", color = Palette.mute, fontSize = 12.sp)
                Spacer(Modifier.width(12.dp))
                Text(if (durationMs > 0) karaokeClock(durationMs) else "", color = Palette.dim, fontSize = 12.sp)
            }
        }

        if (singing != null && failed == null) {
            NoteLane(
                singing,
                scorer,
                trail,
                position,
                words.onNotes,
                Modifier.align(Alignment.TopCenter).padding(start = 96.dp, end = 96.dp, top = 132.dp).fillMaxWidth().height(if (words.asLine) 196.dp else 300.dp),
            )
            Column(Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 96.dp), horizontalAlignment = Alignment.End) {
                ScoreNow(scoreNow)
                val label = if (wordsJustChanged) "Words: ${words.label}" else "Up or Down: words ${words.label.lowercase()}"
                val about = if (singing.heard) "Notes made from the recording" else if (singing.duet) "Duet: the first singer's part" else null
                Text(listOfNotNull(about, label).joinToString(" · "), fontSize = 12.sp, color = Palette.dim)
            }
        }
        vocals?.let { split ->
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (split.ready) {
                    Text("Singer", fontSize = 13.sp, color = Palette.mute)
                    Box(Modifier.width(120.dp).height(5.dp).background(Palette.line, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth(singerLevel / 100f).height(5.dp).background(Palette.cream, RoundedCornerShape(3.dp)))
                    }
                    Text(if (singerLevel == 0) "Off" else "$singerLevel%", fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                singing != null && !words.asLine -> Unit
                timed != null && timed.synced -> TimedLines(timed, position, before = singing == null)
                timed != null && timed.found -> timed.lines.take(4).forEach { Text(it.text, fontSize = 26.sp, color = Palette.mute, textAlign = TextAlign.Center) }
                durationMs <= 0 -> Loading("Starting the song…")
            }
            micNote?.takeIf { unscored }?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = Palette.gold, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            lyricsNote?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }

        if (showResults && scorer != null) {
            Column(
                Modifier.align(Alignment.Center).background(Palette.panel, RoundedCornerShape(24.dp)).padding(horizontal = 56.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(screen.singerName.ifBlank { "You" }, fontSize = 18.sp, color = Palette.mute)
                Text("%,d".format(score), fontSize = 64.sp, fontWeight = FontWeight.Bold, color = SUNG)
                Text(SingScorer.rating(score), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text("OK for the next singer", fontSize = 14.sp, color = Palette.dim)
            }
        }
    }
}

/** The score so far, written again when it changes. */
@Composable
private fun ScoreNow(score: IntState) {
    Text("%,d".format(score.intValue), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Palette.cream)
}

/** The time sung so far, written again once a second. */
@Composable
private fun SongClock(position: LongState, modifier: Modifier) {
    val seconds by remember { derivedStateOf { position.longValue / 1000 } }
    Text(karaokeClock(seconds * 1000), color = Palette.dim, fontSize = 12.sp, modifier = modifier)
}

/** The line being sung, filling in as it goes, with the next one under it and ([before]) the one before faded above. */
@Composable
private fun TimedLines(lyrics: KaraokeLyrics, position: LongState, before: Boolean) {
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
        derivedStateOf { (line.text.length * line.sungShare(position.longValue)).toInt().coerceIn(0, line.text.length) }
    }
    var laidOut by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        line.text,
        color = Palette.cream,
        fontSize = 40.sp,
        fontWeight = FontWeight.Bold,
        // Room for the whole letters of each line: the green is cut to the lines' boxes, and a long line's two rows ran into each other.
        lineHeight = 50.sp,
        maxLines = 2,
        onTextLayout = { laidOut = it },
        modifier = Modifier.drawWithContent {
            drawContent()
            val layout = laidOut ?: return@drawWithContent
            val letters = sung.value.coerceAtMost(layout.layoutInput.text.length)
            if (letters > 0) clipPath(layout.getPathForRange(0, letters)) { drawText(layout, color = SUNG) }
        },
    )
}

internal fun karaokeClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * The line of notes being sung, SingStar style: a bar per note at its pitch, the singer's pitch as a
 * trail of dots, the parts sung on pitch filled in, and (with [syllables]) each note's word under it.
 */
@Composable
private fun NoteLane(
    notes: KaraokeNotes,
    scorer: SingScorer?,
    trail: List<Pair<Long, Float>>,
    position: LongState,
    syllables: Boolean,
    modifier: Modifier,
) {
    // Built again when the line changes; where the song is within it is read as the lane is drawn.
    val lineIndex by remember(notes) { derivedStateOf { notes.lineAt(position.longValue) } }
    val line = notes.lines.getOrNull(lineIndex) ?: return
    // Room for a line's every word in each of its three styles, so drawing one again lays none out.
    val measurer = rememberTextMeasurer(cacheSize = 96)
    val base = LocalTextStyle.current
    val sungStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SUNG))
    val nowStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Palette.cream))
    val laterStyle = base.merge(TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Palette.mute))
    Canvas(modifier) {
        val positionMs = position.longValue
        val from = line.startMs - 300
        val to = line.endMs + 300
        val span = (to - from).coerceAtLeast(1).toFloat()
        // Room for at least an octave, so a flat line doesn't stretch.
        val mid = (line.lowest + line.highest) / 2f
        val half = maxOf(7f, (line.highest - line.lowest) / 2f + 2f)
        val low = mid - half
        val high = mid + half
        val barH = 16.dp.toPx()
        val textRoom = if (syllables) 30.dp.toPx() else 0f
        val laneH = size.height - textRoom - barH
        fun x(ms: Long) = (ms - from) / span * size.width
        fun y(pitch: Float) = barH / 2 + (1 - (pitch - low) / (high - low)) * laneH

        drawRoundRect(Color(0x26000000), cornerRadius = CornerRadius(18.dp.toPx()))
        line.notes.forEachIndexed { i, note ->
            val left = x(note.startMs)
            val width = (x(note.endMs) - left).coerceAtLeast(4f)
            val top = y(note.pitch.toFloat()) - barH / 2
            val r = CornerRadius(barH / 2)
            val golden = note.kind == "golden"
            if (note.scored) {
                drawRoundRect(if (golden) Color(0x66FFD54A) else Color(0x40FFFFFF), Offset(left, top), Size(width, barH), r)
            } else {
                drawRoundRect(Color(0x55FFFFFF), Offset(left, top), Size(width, barH), r, style = Stroke(1.5.dp.toPx()))
            }
            scorer?.hits?.get(lineIndex to i)?.forEach { hit ->
                val hl = x(hit.first)
                drawRoundRect(if (golden) Palette.gold else SUNG, Offset(hl, top), Size((x(hit.last) - hl).coerceAtLeast(3f), barH), r)
            }
            if (syllables && note.text.isNotBlank()) {
                val style = when {
                    positionMs >= note.endMs -> sungStyle
                    positionMs >= note.startMs -> nowStyle
                    else -> laterStyle
                }
                val laid = measurer.measure(note.text.replace("~", "").trim(), style)
                val tx = (left + width / 2 - laid.size.width / 2).coerceIn(0f, size.width - laid.size.width)
                drawText(laid, topLeft = Offset(tx, top + barH + 4.dp.toPx()))
            }
        }
        // Where the song is.
        val now = x(positionMs)
        if (positionMs in from..to) drawLine(Color(0x80F4EAD9), Offset(now, 0f), Offset(now, size.height - textRoom), 2.dp.toPx())
        // The singer's pitch.
        trail.forEach { (ms, pitch) ->
            if (ms in from..to) drawCircle(Color(0xFF7FE7FF), 3.5.dp.toPx(), Offset(x(ms), y(pitch.coerceIn(low, high))))
        }
    }
}
