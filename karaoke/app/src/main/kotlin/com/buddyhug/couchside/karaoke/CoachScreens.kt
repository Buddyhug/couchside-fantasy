package com.buddyhug.couchside.karaoke

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.tv.material3.LocalTextStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.buddyhug.couchside.core.karaoke.CoachEar
import com.buddyhug.couchside.core.karaoke.CoachFault
import com.buddyhug.couchside.core.karaoke.CoachNote
import com.buddyhug.couchside.core.karaoke.CoachProgress
import com.buddyhug.couchside.core.karaoke.CoachSound
import com.buddyhug.couchside.core.karaoke.CoachSummary
import com.buddyhug.couchside.core.karaoke.CoachTake
import com.buddyhug.couchside.core.karaoke.Drill
import com.buddyhug.couchside.core.karaoke.DrillKind
import com.buddyhug.couchside.core.karaoke.RangeFinder
import com.buddyhug.couchside.core.karaoke.ToneAsk
import com.buddyhug.couchside.core.karaoke.VoiceDot
import com.buddyhug.couchside.core.karaoke.VoiceRange
import com.buddyhug.couchside.core.karaoke.VoiceSound
import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.ActionMenu
import com.buddyhug.couchside.ui.MenuAction
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.ScreenTitle
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.rememberFocusMemory
import com.buddyhug.couchside.ui.remembersFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

private const val START = "start"

/** The singing coach's own page: a session, one exercise by itself, and how this profile is getting on. */
@Composable
internal fun CoachScreen(model: KaraokeModel, navigator: Navigator) {
    val progress = model.coach
    val focus = rememberFocusMemory(START)
    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle("Singing coach", "Karaoke · ${model.profiles.active.name}")
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    "The coach plays a note, then it's your turn. There's no hurry: it waits for you to start. Stop if anything hurts.",
                    color = Palette.mute, fontSize = 15.sp, lineHeight = 22.sp,
                )
                Spacer(Modifier.height(18.dp))
                val today = remember(progress) { Drill.picked(progress) }
                ActionButton("Start a session · about 5 minutes", primary = true, modifier = Modifier.remembersFocus(focus, START), onClick = {
                    navigator.push(Screen.CoachPractice(today, session = true, findRange = progress.range == null))
                })
                Spacer(Modifier.height(6.dp))
                Text("Picked for you: ${today.joinToString { it.label.lowercase() }}", color = Palette.mute, fontSize = 13.sp)
                Text("Or just one exercise", Modifier.padding(top = 16.dp, bottom = 8.dp), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                DrillKind.exercises.filter { it != DrillKind.SLIDE }.chunked(3).forEach { row ->
                    Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { kind ->
                            ActionButton(kind.label, modifier = Modifier.remembersFocus(focus, kind.name), onClick = {
                                navigator.push(Screen.CoachPractice(listOf(kind), session = false, findRange = progress.range == null))
                            })
                        }
                    }
                }
            }
            Column(Modifier.width(320.dp).background(Palette.card, RoundedCornerShape(16.dp)).padding(18.dp)) {
                Text("Your range", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(progress.range?.label ?: "Found in your first session", fontSize = if (progress.range == null) 15.sp else 26.sp, color = if (progress.range == null) Palette.mute else SUNG, fontWeight = FontWeight.Bold)
                if (progress.range != null) {
                    Spacer(Modifier.height(8.dp))
                    ActionButton("Find it again", modifier = Modifier.remembersFocus(focus, "range"), onClick = {
                        navigator.push(Screen.CoachPractice(emptyList(), session = false, findRange = true))
                    })
                }
                if (progress.longestMs > 0) {
                    Spacer(Modifier.height(16.dp))
                    Text("Longest note", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("${CoachTake.seconds(progress.longestMs)} seconds", fontSize = 15.sp, color = Palette.mute)
                }
                if (progress.sessions.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("Off by, on single notes", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    val day = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
                    progress.sessions.takeLast(5).reversed().forEach {
                        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
                            Text(day.format(Date(it.at)), Modifier.weight(1f), color = Palette.mute, fontSize = 14.sp)
                            Text("${it.off} cents", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Lower is better. One piano key is 100 cents.", color = Palette.dim, fontSize = 12.sp)
                }
            }
        }
    }
}

/** Where a practice is. */
private enum class Moment { MIC, RANGE_LOW, RANGE_HIGH, RANGE_FOUND, LISTEN, SING, SAID, END }

/** Long enough for a room and a pair of wireless speakers to go quiet before the mic counts. */
private const val HUSH_MS = 700L

/** Singing this long, in sounds heard in a row, shows the mic works. */
private const val MIC_WORKS = 10
private const val RANGE_MS = 7_000L

/** The lane while a range is looked for: any voice. */
private val ANY_VOICE = VoiceRange(33, 84)

/**
 * A practice: the mic, the range if it isn't known, then each try in turn. The coach plays, goes quiet and
 * listens, so its own sound never reaches the mic as the singer's. OK pauses.
 */
@Composable
internal fun CoachPracticeScreen(screen: Screen.CoachPractice, model: KaraokeModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var moment by remember { mutableStateOf(Moment.MIC) }
    var plan by remember { mutableStateOf(emptyList<Drill>()) }
    var at by remember { mutableIntStateOf(0) }
    var take by remember { mutableStateOf<CoachTake?>(null) }
    var takes by remember { mutableStateOf(emptyList<CoachTake>()) }
    var ear by remember { mutableStateOf<CoachEar?>(null) }
    var dot by remember { mutableStateOf(VoiceDot()) }
    // Changes with every picture, so only what draws it reads it.
    val clock = remember { mutableLongStateOf(0L) }
    var begun by remember { mutableStateOf(false) }
    var rangeFor by remember { mutableStateOf(screen.findRange) }
    var found by remember { mutableStateOf<VoiceRange?>(null) }
    var summary by remember { mutableStateOf<CoachSummary?>(null) }
    var paused by remember { mutableStateOf(false) }
    // Shown over the pause menu when the coach stopped by itself.
    var trouble by remember { mutableStateOf<String?>(null) }
    var onScreen by remember { mutableStateOf(false) }
    // What the mic heard last, for whichever moment is listening.
    val listener = remember { arrayOfNulls<(Long, VoiceSound) -> Unit>(1) }

    var micAllowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var micNote by remember { mutableStateOf<String?>(null) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micAllowed = granted
        if (!granted) micNote = "The coach needs the mic. You can allow it in the TV's settings, under Apps."
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        if (!micAllowed) askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LifecycleStartEffect(Unit) {
        onScreen = true
        onStopOrDispose {
            onScreen = false
            if (moment != Moment.END) paused = true
        }
    }
    val view = LocalView.current
    DisposableEffect(view, paused, moment == Moment.END) {
        // Nobody presses the remote while they sing.
        view.keepScreenOn = !paused && moment != Moment.END
        onDispose { view.keepScreenOn = false }
    }

    val usbMics by rememberUsbMics(context)
    LaunchedEffect(micAllowed, onScreen, usbMics, moment == Moment.END) {
        if (!micAllowed || !onScreen || usbMics == null || moment == Moment.END) return@LaunchedEffect
        micNote = if (usbMics.isNullOrEmpty()) "No USB mic found. Plug one in for the coach to hear you." else null
        try {
            MicPitch.sounds(context).collect { listener[0]?.invoke(SystemClock.elapsedRealtime(), it) }
        } catch (e: MicUnavailable) {
            micNote = e.message
        }
    }

    fun finish() {
        if (takes.isNotEmpty()) {
            // A session ended early still counts for the levels, but isn't one to compare with.
            model.keepCoach(model.coach.after(takes, System.currentTimeMillis(), session = screen.session && at >= plan.size))
            summary = CoachSummary.of(takes)
        }
        moment = Moment.END
    }

    /** On to the next try, with this one counted. */
    fun next() {
        val last = take
        last?.let { takes = takes + it }
        take = null
        // Without their own sound there's nothing to compare the other colors with: once more, or leave it.
        if (last?.tone?.ask == ToneAsk.NORMAL && last.fault != null) {
            if (takes.count { it.tone?.ask == ToneAsk.NORMAL } < 2) return
            while (at < plan.size && plan[at].kind == last.kind) at++
        } else at++
    }

    LaunchedEffect(paused) {
        if (paused || moment == Moment.END) return@LaunchedEffect
        // Paused after a try was over: it counts, unless they asked to sing it again.
        if (take != null && take?.fault != CoachFault.NOT_HEARD) next()

        /** Runs [step] with every picture until it says it's over. */
        suspend fun pictures(step: (Long) -> Boolean) {
            while (withFrameNanos { step(SystemClock.elapsedRealtime()) }) Unit
        }

        /** Listens to a slide one way, until it has gone on for a while. */
        suspend fun slide(which: Moment, finder: RangeFinder) {
            moment = which
            dot = VoiceDot()
            clock.longValue = 0
            begun = false
            var from = 0L
            var last: Pair<Long, Float>? = null
            listener[0] = { now, sound ->
                val midi = sound.midi
                finder.hear(midi)
                if (midi != null) {
                    if (from == 0L) from = now
                    last = now - from to midi.toFloat()
                }
            }
            val opened = SystemClock.elapsedRealtime()
            pictures { now ->
                if (from != 0L) {
                    begun = true
                    clock.longValue = now - from
                    dot.move(now - from, last?.first, last?.second)
                }
                if (from != 0L) now - from < RANGE_MS else now - opened < 2 * RANGE_MS
            }
            listener[0] = null
        }

        try {
            if (moment == Moment.MIC) {
                var heard = 0
                listener[0] = { _, sound -> heard = if (sound.midi == null) 0 else heard + 1 }
                pictures { heard < MIC_WORKS }
                listener[0] = null
                begun = true
                // Whatever mic that was, it hears them.
                micNote = null
                delay(900)
            }
            if (rangeFor) {
                var range: VoiceRange? = null
                for (go in 1..2) {
                    val finder = RangeFinder()
                    slide(Moment.RANGE_LOW, finder)
                    slide(Moment.RANGE_HIGH, finder)
                    range = finder.range
                    if (range != null) break
                }
                found = range
                if (range != null) model.keepCoach(model.coach.copy(range = range))
                rangeFor = false
                moment = Moment.RANGE_FOUND
                delay(4_500)
            }
            if (plan.isEmpty()) plan = screen.line?.drills() ?: Drill.session(screen.kinds, model.coach)
            var misses = 0
            while (at < plan.size) {
                val drill = plan[at]
                take = null
                begun = false
                clock.longValue = 0
                dot = VoiceDot()
                ear = null
                moment = Moment.LISTEN
                // The exercise's name is read before its first note.
                if (at == 0 || plan[at - 1].kind != drill.kind) delay(2_200) else delay(300)
                val late = model.karaokeDelayMs
                val sound = withContext(Dispatchers.Default) { tone(CoachSound.pcm(drill, TONE_RATE)) }
                try {
                    sound?.play()
                    val from = SystemClock.elapsedRealtime()
                    pictures { now ->
                        clock.longValue = (now - from - late).coerceIn(0, drill.playedMs)
                        now - from < drill.playedMs + late
                    }
                } finally {
                    sound?.release()
                }
                clock.longValue = 0
                delay(HUSH_MS)

                val listening = CoachEar(drill, takes.lastOrNull { it.fault == null && it.tone?.ask == ToneAsk.NORMAL }?.tone)
                ear = listening
                moment = Moment.SING
                listener[0] = listening::hear
                val from = SystemClock.elapsedRealtime()
                pictures { now ->
                    listening.at(now)?.let {
                        begun = true
                        clock.longValue = it.coerceIn(0, drill.lengthMs)
                        val heard = listening.latest
                        dot.move(it, heard?.first, heard?.second)
                    }
                    !listening.done(now) && (begun || now - from < 8_000)
                }
                listener[0] = null
                val went = listening.take()
                take = went
                moment = Moment.SAID
                if (went.fault == CoachFault.NOT_HEARD) {
                    misses++
                    delay(3_500)
                    if (misses < 2) continue
                    trouble = "The mic isn't picking you up. Check that it's on, and hold it close."
                    paused = true
                    return@LaunchedEffect
                }
                misses = 0
                delay(if (went.fault == null) 3_000 else 5_000)
                next()
            }
            finish()
        } finally {
            listener[0] = null
        }
    }

    if (paused && onScreen) {
        // Closing the menu goes on, whichever way it closes; what was picked is done right after.
        val said = moment == Moment.SAID && take != null && take?.fault != CoachFault.NOT_HEARD
        ActionMenu(
            trouble ?: "Paused",
            listOfNotNull(
                MenuAction("Go on") {},
                MenuAction("Sing that one again") { take = null }.takeIf { said },
                MenuAction("Skip this exercise") {
                    val kind = plan[at].kind
                    if (said) next()
                    take = null
                    while (at < plan.size && plan[at].kind == kind) at++
                }.takeIf { at < plan.size && plan.last().kind != plan[at].kind },
                MenuAction("Finish") {
                    if (said) next()
                    if (takes.isEmpty()) onClose() else finish()
                },
            ),
            onDismiss = {
                trouble = null
                paused = false
            },
        )
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 96.dp, vertical = 40.dp)
            .focusRequester(focus)
            .onKeyEvent { event ->
                if (moment == Moment.END || event.key !in PAUSES) return@onKeyEvent false
                if (event.type == KeyEventType.KeyUp) paused = true
                true
            }
            .focusable(enabled = moment != Moment.END),
    ) {
        if (moment == Moment.END) {
            CoachEnd(screen, model.coach, summary, found, whole = at >= plan.size, onClose)
            return@Column
        }
        val drill = plan.getOrNull(at)
        val inRange = moment == Moment.RANGE_LOW || moment == Moment.RANGE_HIGH || moment == Moment.RANGE_FOUND
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(if (inRange) "Your range" else if (moment == Moment.MIC) "Singing coach" else drill?.title ?: "", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        inRange -> "So every exercise fits your voice. Never strain."
                        moment == Moment.MIC -> "First, a quick check of the mic."
                        else -> drill?.about ?: ""
                    },
                    color = Palette.mute, fontSize = 15.sp,
                )
            }
            if (!inRange && drill != null) Text("${at + 1} of ${plan.size}", color = Palette.mute, fontSize = 15.sp)
        }
        Spacer(Modifier.height(16.dp))
        if (moment == Moment.MIC || moment == Moment.RANGE_FOUND) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (moment == Moment.RANGE_FOUND) Text(found?.label ?: "", fontSize = 54.sp, lineHeight = 64.sp, fontWeight = FontWeight.Bold, color = SUNG)
            }
        } else {
            val shape = remember(drill, inRange) {
                if (inRange || drill == null) CoachLane(0, RANGE_MS, ANY_VOICE.low.toFloat(), ANY_VOICE.high.toFloat(), 0) else CoachLane.of(drill)
            }
            CoachLaneView(
                shape,
                if (inRange) emptyList() else drill?.shown.orEmpty(),
                dot,
                clock,
                sung = remember(take) { ear?.trail.orEmpty().takeIf { take != null } },
                hears = moment == Moment.SING || inRange,
                // By ear alone: the dot stays away until it's over.
                blind = drill?.kind == DrillKind.BLIND && !inRange,
                ends = drill?.ends.takeIf { !inRange },
                words = drill?.line?.pieces.takeIf { !inRange },
                Modifier.weight(1f).fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(16.dp))
        val said = take
        Text(
            when (moment) {
                Moment.MIC -> if (begun) "Got you. Let's go." else "Sing any note and hold it."
                Moment.RANGE_LOW -> if (begun) "Slide down, as low as is comfortable" else "Sing \"ah\", then slide down as low as is comfortable"
                Moment.RANGE_HIGH -> if (begun) "Slide up, as high as is comfortable" else "Now sing \"ah\" and slide up as high as is comfortable"
                Moment.RANGE_FOUND -> if (found != null) "That's your range. The exercises stay inside it." else "That didn't go far enough to tell, so the exercises stay in the middle for now."
                Moment.LISTEN -> "Listen"
                Moment.SING -> if (begun) "Keep going" else "Your turn"
                Moment.SAID -> said?.said ?: ""
                Moment.END -> ""
            },
            Modifier.fillMaxWidth(),
            fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            color = if (moment == Moment.SAID && said?.fault == null) SUNG else Palette.text,
        )
        Text(
            micNote ?: (said?.takeIf { moment == Moment.SAID }?.let { it.fault?.advice ?: it.detail }) ?: "OK to pause",
            Modifier.fillMaxWidth().padding(top = 2.dp),
            fontSize = 16.sp, textAlign = TextAlign.Center,
            color = if (micNote != null) Palette.gold else if (said != null) Palette.mute else Palette.dim,
        )
    }
}

private val PAUSES = setOf(Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.MediaPause, Key.Spacebar)

/** What the coach says when it's over. */
@Composable
private fun CoachEnd(screen: Screen.CoachPractice, progress: CoachProgress, summary: CoachSummary?, found: VoiceRange?, whole: Boolean, onClose: () -> Unit) {
    val button = remember { FocusRequester() }
    LaunchedEffect(Unit) { button.requestFocus() }
    ScreenTitle(if (screen.session) "Well done" else "Done", "Singing coach")
    Column(Modifier.widthIn(max = 700.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (summary == null) {
            Text(
                if (screen.kinds.isEmpty()) found?.let { "Your range is ${it.label}. The exercises stay inside it." } ?: "That didn't go far enough to tell. Try again, sliding slowly from the lowest note to the highest."
                else "Nothing was heard clearly enough to say how it went.",
                fontSize = 18.sp, lineHeight = 26.sp,
            )
        } else {
            CoachPoint("Went well", summary.well, SUNG)
            summary.work?.let { CoachPoint("Work on", "${it.said} ${it.advice}", Palette.gold) }
            // On single notes, which every session has.
            val sessions = progress.sessions.takeLast(2).takeIf { screen.session && whole && it.size == 2 }
            summary.pitch?.let { pitch -> CoachPoint(
                "Your pitch",
                "On the note ${pitch.onNote}% of the time, and usually ${pitch.off} cents off. One piano key is 100." + (sessions?.let { (before, now) -> " On single notes: ${now.off} cents off, and ${before.off} the session before." } ?: ""),
                VOICE,
            ) }
        }
        Spacer(Modifier.height(4.dp))
        ActionButton("Done", onClick = onClose, primary = true, modifier = Modifier.focusRequester(button))
    }
}

@Composable
private fun CoachPoint(title: String, text: String, color: Color) {
    Column(Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text(title, color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(text, fontSize = 18.sp, lineHeight = 25.sp)
    }
}

/** What a lane shows: song times from [from] to [to], pitches from [low] to [high], and how far off still counts, in cents. */
private class CoachLane(val from: Long, val to: Long, val low: Float, val high: Float, val band: Int) {
    fun x(ms: Long, size: Size) = (ms - from).toFloat() / (to - from) * size.width

    fun y(pitch: Float, size: Size) = (1 - (pitch.coerceIn(low, high) - low) / (high - low)) * size.height

    companion object {
        fun of(drill: Drill): CoachLane {
            // Where it isn't about notes, how they began or their own sound is 0, and stays in the picture.
            val marks = drill.shown.flatMap { listOf(it.midi, it.toMidi) } + if (drill.ends != null) listOf(0) else emptyList()
            val middle = (marks.min() + marks.max()) / 2f
            // Close enough up to see a quarter of a semitone.
            val half = maxOf(4.5f, (marks.max() - marks.min()) / 2f + 2.5f)
            return CoachLane(-250, drill.lengthMs + 250, middle - half, middle + half, drill.band)
        }
    }
}

/** The notes to sing as bands as wide as what counts, the singer's dot over them, and what they sang once it's over. */
@Composable
private fun CoachLaneView(
    lane: CoachLane,
    notes: List<CoachNote>,
    dot: VoiceDot,
    clock: LongState,
    sung: List<Pair<Long, Float>>?,
    hears: Boolean,
    blind: Boolean,
    /** What the top and the bottom are, where they aren't high and low notes. */
    ends: Pair<String, String>?,
    /** The piece of a song's words on each note. */
    words: List<String>?,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Palette.cream))
    Box(modifier.background(Color(0x26000000), RoundedCornerShape(18.dp))) {
        if (ends != null) {
            Text(ends.first, Modifier.align(Alignment.TopEnd).padding(12.dp), color = Palette.mute, fontSize = 14.sp)
            Text(ends.second, Modifier.align(Alignment.BottomEnd).padding(12.dp), color = Palette.mute, fontSize = 14.sp)
        }
        // Drawn once for each try.
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            notes.forEach { band(lane, it, Color(0x33FFFFFF)) }
            notes.forEach { drawLine(Color(0x80FFFFFF), Offset(lane.x(it.startMs, size), lane.y(it.midi.toFloat(), size)), Offset(lane.x(it.endMs, size), lane.y(it.toMidi.toFloat(), size)), 2.dp.toPx()) }
            words?.forEachIndexed { i, word ->
                val note = notes.getOrNull(i)?.takeIf { word.isNotBlank() } ?: return@forEachIndexed
                val laid = measurer.measure(word, style)
                val x = (lane.x(note.startMs, size) + lane.x(note.endMs, size) - laid.size.width) / 2
                drawText(laid, topLeft = Offset(x.coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f)), lane.y(note.midi - lane.band / 100f, size) + 3.dp.toPx()))
            }
            // Their own sound, to be brighter or warmer than.
            if (ends != null) drawLine(Color(0x40FFFFFF), Offset(0f, lane.y(0f, size)), Offset(size.width, lane.y(0f, size)), 1.dp.toPx())
            if (sung == null) return@Canvas
            var before: Pair<Long, Float>? = null
            sung.forEach { now ->
                val last = before
                if (last != null && now.first - last.first < 150 && abs(now.second - last.second) < VoiceDot.LEAP) {
                    drawLine(VOICE, Offset(lane.x(last.first, size), lane.y(last.second, size)), Offset(lane.x(now.first, size), lane.y(now.second, size)), 4.dp.toPx())
                }
                before = now
            }
        }
        // What moves with every picture, in a layer of its own.
        if (sung == null) Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            val ms = clock.longValue
            val now = lane.x(ms, size)
            val here = dot.now
            val note = notes.lastOrNull { ms >= it.startMs }
            if (hears && !blind && note != null && here != null && here.glow > 0.5f && abs(here.pitch - note.at(ms)) * 100 <= lane.band) band(lane, note, SUNG.copy(alpha = 0.35f))
            drawLine(Color(0x80F4EAD9), Offset(now, 0f), Offset(now, size.height), 2.dp.toPx())
            if (hears && !blind) drawVoiceDot(dot, now, size.height / 2, lane.from, x = { lane.x(it, size) }, y = { lane.y(it, size) })
        }
    }
}

/** [note] as a band as wide as what counts as on it, sloped if it slides. */
private fun DrawScope.band(lane: CoachLane, note: CoachNote, color: Color) {
    val left = lane.x(note.startMs, size)
    val right = lane.x(note.endMs, size)
    val wide = lane.band / 100f
    val gap = 1.5.dp.toPx()
    if (note.midi == note.toMidi) {
        val top = lane.y(note.midi + wide, size)
        drawRoundRect(color, Offset(left + gap, top), Size(right - left - 2 * gap, lane.y(note.midi - wide, size) - top), CornerRadius(8.dp.toPx()))
        return
    }
    drawPath(
        Path().apply {
            moveTo(left, lane.y(note.midi + wide, size))
            lineTo(right, lane.y(note.toMidi + wide, size))
            lineTo(right, lane.y(note.toMidi - wide, size))
            lineTo(left, lane.y(note.midi - wide, size))
            close()
        },
        color,
    )
}

private const val TONE_RATE = 48_000

/** [pcm] ready to play, or null if this TV won't: the notes are on screen all the same. */
private fun tone(pcm: ShortArray): AudioTrack? = try {
    AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(TONE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size * 2)
        .build()
        .let { track ->
            if (track.write(pcm, 0, pcm.size) == pcm.size) track else {
                track.release()
                null
            }
        }
} catch (_: RuntimeException) {
    null
}
