package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.ActionMenu
import com.buddyhug.couchside.ui.FocusFallback
import com.buddyhug.couchside.ui.FocusMemory
import com.buddyhug.couchside.ui.FocusSurface
import com.buddyhug.couchside.ui.LocalOnCream
import com.buddyhug.couchside.ui.MenuAction
import com.buddyhug.couchside.ui.Message
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.RowInk
import com.buddyhug.couchside.ui.ScreenTitle
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.TextEntry
import com.buddyhug.couchside.ui.rememberFocusMemory
import com.buddyhug.couchside.ui.remembersFocus
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.buddyhug.couchside.core.karaoke.BeatTest
import com.buddyhug.couchside.core.karaoke.KaraokeScore
import com.buddyhug.couchside.core.karaoke.SingScorer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Who sings the duet: the other profiles, everyone in the queue, or a name typed in. */
@Composable
internal fun KaraokePartnerScreen(screen: Screen.KaraokePartner, navigator: Navigator) {
    var names by screen.names
    val focus = rememberFocusMemory(names.firstOrNull()?.let { "name:$it" } ?: SOMEONE)
    FocusFallback(focus, names.map { "name:$it" }.toSet() + SOMEONE, SOMEONE)
    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle("Who sings with ${screen.singer}?", "Karaoke · duet")
        Text(
            "${screen.singer} has the first mic and the other singer the second. You can swap them during the song.",
            color = Palette.mute, fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp),
        )
        LazyColumn(Modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(names, key = { _, it -> it }) { _, name ->
                PartyRow(Modifier.remembersFocus(focus, "name:$name"), onClick = {
                    navigator.pop()
                    screen.onPick(name)
                }) { Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            item(key = SOMEONE) {
                PartyRow(Modifier.remembersFocus(focus, SOMEONE), onClick = {
                    navigator.push(Screen.EnterText(TextEntry("Who's singing?", "", hint = "Name") { typed ->
                        val name = typed.trim().take(24)
                        if (name.isNotEmpty()) {
                            names = listOf(name) + names.filterNot { it.equals(name, ignoreCase = true) }
                            focus.moveTo("name:$name")
                        }
                    }))
                }) { Text("Someone else…", fontSize = 18.sp) }
            }
        }
    }
}

private const val SOMEONE = "someone"

/** The best songs sung in Sing mode: one board for each profile, and everyone's together. */
@Composable
internal fun KaraokeScoresScreen(model: KaraokeModel) {
    val profiles = model.profiles.profiles
    // Null for everyone.
    var shown by remember { mutableStateOf<String?>(model.profiles.activeId) }
    var clearing by remember { mutableStateOf(false) }
    val board = profiles.firstOrNull { it.id == shown }
    val scores = board?.karaokeScores ?: KaraokeScore.together(profiles.map { it.karaokeScores })
    val focus = rememberFocusMemory("board:$shown")
    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle("Scoreboard", "Karaoke · best score for each song")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            profiles.forEach { p ->
                ActionButton(p.name, onClick = { shown = p.id }, primary = shown == p.id, modifier = Modifier.remembersFocus(focus, "board:${p.id}"))
            }
            if (profiles.size > 1) ActionButton("Everyone", onClick = { shown = null }, primary = shown == null, modifier = Modifier.remembersFocus(focus, "board:null"))
            Spacer(Modifier.weight(1f))
            if (board != null && scores.isNotEmpty()) ActionButton("Clear", onClick = { clearing = true }, modifier = Modifier.remembersFocus(focus, CLEAR))
        }
        Spacer(Modifier.height(12.dp))
        if (scores.isEmpty()) {
            Message("No scores yet. Sing a song that has notes, with a USB mic, through to the end.")
            Text("YouTube's party scores aren't kept: they're just for fun, and don't compare.", color = Palette.dim, fontSize = 13.sp)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(scores) { i, it ->
                PartyRow(Modifier, onClick = {}) {
                    Text("${i + 1}", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.song, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(it.singer + if (it.duet) " · Duet" else "", fontSize = 13.sp, maxLines = 1, color = if (LocalOnCream.current) RowInk.text else Palette.mute)
                    }
                    Text(SingScorer.rating(it.score), fontSize = 13.sp, color = if (LocalOnCream.current) RowInk.text else Palette.mute, modifier = Modifier.padding(horizontal = 16.dp))
                    Text("%,d".format(it.score), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (clearing && board != null) {
        ActionMenu(
            title = "Clear all of ${board.name}'s karaoke scores?",
            actions = listOf(
                MenuAction("Keep them") { clearing = false },
                MenuAction("Clear", Palette.hot) {
                    clearing = false
                    model.clearKaraokeScores(board.id)
                    focus.moveTo("board:$shown")
                },
            ),
            onDismiss = { clearing = false },
        )
    }
}

private const val CLEAR = "clear"

/** Which delay is being measured. */
private enum class DelayTest { SPEAKERS, MIC }

/**
 * How far behind the speakers are, and how late the mic arrives. A tick plays once a second: the person
 * presses OK with it for the speakers, or claps into the mic with it for both together. The song's own
 * kind of player plays it, so what that can't know about the speakers is what gets measured.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun KaraokeDelayScreen(model: KaraokeModel) {
    val context = LocalContext.current
    val focus = rememberFocusMemory(DelayTest.SPEAKERS.name)
    var testing by remember { mutableStateOf<DelayTest?>(null) }
    var hits by remember { mutableStateOf(emptyList<Long>()) }
    var said by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    // A held button is one press.
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        file = withContext(Dispatchers.IO) { File(context.cacheDir, "karaoke-beat.wav").apply { writeBytes(BeatTest.wav()) } }
    }
    val ticks = file
    val player = remember(testing, ticks) {
        if (testing == null || ticks == null) return@remember null
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(ticks.toUri()))
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { testing = null }
    }

    fun hit(agoMs: Long = 0) {
        val what = testing ?: return
        val at = player?.takeIf { it.isPlaying }?.currentPosition ?: return
        hits = hits + (at - agoMs)
        if (hits.size < BeatTest.TAPS) return
        testing = null
        val found = BeatTest.delay(hits)
        said = when {
            found == null -> "Those were too uneven to tell. Try again, right on each tick."
            what == DelayTest.SPEAKERS -> {
                model.setKaraokeDelay(found)
                if (found == 0) "Your speakers keep up." else "Your speakers are about $found ms behind. Saved."
            }
            else -> {
                // The clap was late by the speakers' delay too.
                model.setKaraokeMicDelay(found - model.karaokeDelayMs)
                if (model.karaokeMicDelayMs == 0) "Your mic keeps up." else "Your mic arrives about ${model.karaokeMicDelayMs} ms late. Saved."
            }
        }
    }

    fun begin(what: DelayTest) {
        hits = emptyList()
        said = null
        testing = what
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin(DelayTest.MIC) else said = "Couchside Karaoke needs the mic for this. You can allow it in the TV's settings, under Apps."
    }
    LaunchedEffect(player) {
        if (player == null || testing != DelayTest.MIC) return@LaunchedEffect
        try {
            MicPitch.claps(context).collect { hit(it) }
        } catch (e: MicUnavailable) {
            testing = null
            said = e.message
        }
    }

    Column(
        Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp).onPreviewKeyEvent { event ->
            // On the press, not the release, which comes later.
            if (testing != DelayTest.SPEAKERS || (event.key != Key.DirectionCenter && event.key != Key.Enter)) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown) {
                if (!held) hit()
                held = true
            } else {
                held = false
            }
            true
        },
    ) {
        ScreenTitle("Sound delay", "Karaoke")
        Text(
            "Wireless speakers such as a Sonos play a little late, and a wireless mic or a mixer can send your voice late. Measure both, and the words, notes and score will match what you hear and sing.",
            fontSize = 15.sp, lineHeight = 21.sp, color = Palette.mute, modifier = Modifier.widthIn(max = 700.dp),
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            DelayCard(
                "Speakers", model.karaokeDelayMs,
                if (testing == DelayTest.SPEAKERS) "Press OK on each tick: ${hits.size} of ${BeatTest.TAPS}" else "Press OK along to a beat",
                DelayTest.SPEAKERS.name, focus, onTest = { begin(DelayTest.SPEAKERS) }, onSet = model::setKaraokeDelay,
            )
            DelayCard(
                "Mic", model.karaokeMicDelayMs,
                if (testing == DelayTest.MIC) "Clap on each tick: ${hits.size} of ${BeatTest.TAPS}" else "Clap into the mic",
                DelayTest.MIC.name, focus,
                onTest = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin(DelayTest.MIC)
                    else askMic.launch(Manifest.permission.RECORD_AUDIO)
                },
                onSet = model::setKaraokeMicDelay,
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            said ?: if (testing != null) "Listen first, then join in right on the tick." else "Do the speakers first. During a song, Rewind and Fast-forward change the speakers' delay too.",
            fontSize = 15.sp,
            color = if (said != null) Palette.gold else Palette.mute,
        )
    }
}

@Composable
private fun DelayCard(title: String, ms: Int, test: String, key: String, focus: FocusMemory, onTest: () -> Unit, onSet: (Int) -> Unit) {
    Column(Modifier.width(350.dp).background(Palette.card, RoundedCornerShape(16.dp)).padding(18.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("$ms ms", fontSize = 44.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        ActionButton(test, onClick = onTest, primary = true, modifier = Modifier.remembersFocus(focus, key))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Less", onClick = { onSet(ms - 10) }, modifier = Modifier.remembersFocus(focus, "$key:less"))
            ActionButton("More", onClick = { onSet(ms + 10) }, modifier = Modifier.remembersFocus(focus, "$key:more"))
            ActionButton("None", onClick = { onSet(0) }, modifier = Modifier.remembersFocus(focus, "$key:none"))
        }
    }
}

@Composable
private fun PartyRow(modifier: Modifier, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    // As wide as its list, which would cut its corners off if it grew.
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), color = Palette.card, grow = 1f) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}
