package com.buddyhug.couchside.ui

import androidx.annotation.OptIn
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.KaraokeLibrarySong
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeSongList
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.fantasy.FantasyModel.KaraokeAsk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Couchside green: the sung part of a lyric line. */
private val SUNG = Color(0xFF3CF0A0)

/**
 * The songs in the bridge's songs folder, to search and put in the queue under [singerName]
 * (the profile watching). Typed requests from phones go through the guest page instead.
 */
@Composable
internal fun KaraokeSongsScreen(fantasy: FantasyModel, singerName: String, navigator: Navigator) {
    var query by remember { mutableStateOf("") }
    var list by remember { mutableStateOf<KaraokeSongList?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }

    LaunchedEffect(query, attempt) {
        try {
            list = if (attempt > 0 && query.isEmpty()) fantasy.karaokeRescan() else fantasy.karaokeSongs(query)
            problem = null
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }
    LaunchedEffect(Unit) { first.requestFocus() }

    fun add(song: KaraokeLibrarySong) {
        scope.launch {
            try {
                fantasy.karaokeAdd(singerName, song.id)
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
            if (query.isNotBlank()) ActionButton("Show all", onClick = { query = "" })
            ActionButton("Read the folder again", onClick = {
                query = ""
                attempt++
            })
        }
        Spacer(Modifier.height(10.dp))
        note?.let { Text(it, color = Palette.hot, fontSize = 14.sp) }
        val songs = list?.songs.orEmpty()
        when {
            problem != null -> Message(problem.orEmpty())
            list == null -> Loading("Reading your songs folder…")
            list?.problem != null -> Message(list?.problem.orEmpty())
            songs.isEmpty() && query.isNotBlank() -> Message("No song in your folder matches \"$query\".")
            songs.isEmpty() -> Message(
                "Your songs folder is empty. Put song files (mp3, m4a, mp4, mkv…) in ${list?.folder ?: "the folder set in the bridge's .env"}, " +
                    "with a .lrc of the same name for timed words, then Read the folder again.",
            )
        }
        if (list?.folder != null && songs.isNotEmpty()) {
            Text("From ${list?.folder}", color = Palette.dim, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.widthIn(max = 900.dp)) {
            items(songs, key = { it.id }) { song ->
                FocusSurface(onClick = { add(song) }, modifier = Modifier.fillMaxWidth(), color = Palette.card) {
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
internal fun KaraokeStageScreen(screen: Screen.KaraokeStage, fantasy: FantasyModel, http: OkHttpClient, onClose: () -> Unit) {
    val context = LocalContext.current
    val media = remember(screen.songId) { fantasy.karaokeMedia(screen.songId) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var hasVideo by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var lyrics by remember { mutableStateOf<KaraokeLyrics?>(null) }
    var lyricsNote by remember { mutableStateOf<String?>(null) }
    var ended by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    val player = remember(media) {
        media?.let { (url, headers) ->
            val source = OkHttpDataSource.Factory(http).setDefaultRequestProperties(headers)
            ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build().apply {
                setMediaItem(MediaItem.fromUri(url))
                playWhenReady = true
                prepare()
            }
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
    // The song's done: the next singer's turn.
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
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
                if (event.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> {
                        player?.let { if (it.isPlaying) it.pause() else it.play() }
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
            Text(screen.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(screen.singerName.takeIf { it.isNotBlank() }?.let { "$it is singing" }, screen.artist.takeIf { it.isNotBlank() })
                    .filterNotNull().joinToString(" · "),
                color = Palette.mute,
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).background(Palette.line, RoundedCornerShape(2.dp))) {
                val share = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth(share).height(4.dp).background(SUNG, RoundedCornerShape(2.dp)))
            }
            Row {
                Text(clock(positionMs), color = Palette.dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (!playing && player != null && failed == null && durationMs > 0) Text("Paused · OK to go on", color = Palette.mute, fontSize = 12.sp)
                Spacer(Modifier.width(12.dp))
                Text(if (durationMs > 0) clock(durationMs) else "", color = Palette.dim, fontSize = 12.sp)
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(start = 96.dp, end = 96.dp, bottom = 72.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val words = lyrics
            when {
                media == null -> Message("Pair this TV with the bridge first.")
                failed != null -> Message(failed.orEmpty())
                words != null && words.synced -> TimedLines(words, positionMs)
                words != null && words.found -> words.lines.take(4).forEach { Text(it.text, fontSize = 26.sp, color = Palette.mute, textAlign = TextAlign.Center) }
                durationMs <= 0 -> Loading("Starting the song…")
            }
            lyricsNote?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = Palette.dim, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The line being sung, filling in as it goes, with the one before faded above and the next one under it. */
@Composable
private fun TimedLines(lyrics: KaraokeLyrics, positionMs: Long) {
    val at = lyrics.lineAt(positionMs)
    val previous = lyrics.lines.getOrNull(at - 1)
    val current = lyrics.lines.getOrNull(at)
    val next = lyrics.lines.getOrNull(at + 1)
    Text(previous?.text.orEmpty(), fontSize = 22.sp, color = Palette.dim, textAlign = TextAlign.Center, maxLines = 1)
    Spacer(Modifier.height(8.dp))
    if (current == null) {
        // Before the first line: count in.
        val first = lyrics.lines.firstOrNull()
        val wait = first?.let { ((it.startMs - positionMs) / 1000).toInt() } ?: 0
        Text(if (wait in 1..5) "$wait…" else "♪", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Palette.cream)
    } else {
        val sung = (current.text.length * current.sungShare(positionMs)).toInt().coerceIn(0, current.text.length)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = SUNG)) { append(current.text.substring(0, sung)) }
                withStyle(SpanStyle(color = Palette.cream)) { append(current.text.substring(sung)) }
            },
            fontSize = 40.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
        )
    }
    Spacer(Modifier.height(10.dp))
    Text((next ?: if (current == null) lyrics.lines.firstOrNull() else null)?.text.orEmpty(), fontSize = 26.sp, color = Palette.mute, textAlign = TextAlign.Center, maxLines = 2)
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
