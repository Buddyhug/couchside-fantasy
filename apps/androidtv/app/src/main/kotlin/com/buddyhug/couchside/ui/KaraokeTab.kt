package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.KaraokeEntry
import com.buddyhug.couchside.core.karaoke.KaraokeRoom
import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.fantasy.FantasyModel.KaraokeAsk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How often the page asks the bridge for the queue while it's on screen: guests add songs from their phones. */
private const val KARAOKE_POLL_MS = 3_000L

private const val KEY_MAIN = "karaoke:main"
private const val KEY_STOP = "karaoke:stop"
private const val KEY_RESET = "karaoke:reset"
private const val KEY_SING = "karaoke:sing"
private const val KEY_ADD = "karaoke:add"
private const val KEY_DUET = "karaoke:duet"
private const val KEY_LYRICS = "karaoke:lyrics"
private const val KEY_SCORES = "karaoke:scores"
private const val KEY_DELAY = "karaoke:delay"
private val KEYS = setOf(KEY_MAIN, KEY_STOP, KEY_RESET, KEY_SING, KEY_ADD, KEY_DUET, KEY_LYRICS, KEY_SCORES, KEY_DELAY)
/** Ways to sing a song: for a score, with somebody else, or just along to the words. */
internal enum class KaraokeHow { SCORED, DUET, LYRICS }

private fun entryKey(id: String) = "karaoke:entry:$id"
private fun entryActionKey(id: String, action: String) = "karaoke:entry:$id:$action"

/**
 * The karaoke page a profile can add (Settings, Tabs & Pages): who's singing, the queue in turn order,
 * and a QR code guests scan to add songs from their phones. The room itself lives on the bridge.
 */
@Composable
internal fun KaraokeTab(
    page: CustomPage,
    fantasy: FantasyModel,
    focus: FocusMemory,
    tabKeys: Set<String>,
    tabKey: String,
    onAddSong: () -> Unit,
    /** Sings [KaraokeEntry] the way picked; the names are everyone else in the queue. */
    onSing: (KaraokeEntry, KaraokeHow, List<String>) -> Unit,
    onScores: () -> Unit,
    onDelay: () -> Unit,
) {
    var room by remember { mutableStateOf<KaraokeRoom?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var vocals by remember { mutableStateOf<KaraokeVocals?>(null) }

    fun ask(what: KaraokeAsk, entryId: String? = null) {
        scope.launch {
            try {
                room = fantasy.karaoke(what, entryId)
                problem = null
            } catch (e: BridgeHttpException) {
                problem = e.message
            }
        }
    }

    LaunchedEffect(attempt) {
        while (true) {
            try {
                room = fantasy.karaoke(KaraokeAsk.LOAD)
                problem = null
            } catch (e: BridgeHttpException) {
                problem = e.message
            }
            delay(KARAOKE_POLL_MS)
        }
    }

    // How the split of the song about to be sung is going.
    val coming = (room?.current ?: room?.upNext)?.song?.takeIf { it.source == "library" }?.ref
    LaunchedEffect(coming) {
        vocals = null
        while (coming != null) {
            vocals = try {
                fantasy.karaokeVocals(coming)
            } catch (_: BridgeHttpException) {
                null
            }
            if (vocals?.state != "waiting" && vocals?.state != "working") break
            delay(KARAOKE_POLL_MS)
        }
    }

    val current = room
    val entryKeys = current?.queue?.flatMap { listOf(entryKey(it.id), entryActionKey(it.id, "next"), entryActionKey(it.id, "remove")) }.orEmpty()
    FocusFallback(focus, tabKey, settled = current != null || problem != null) { key ->
        key in tabKeys || key in KEYS || key in entryKeys
    }

    if (current == null) {
        if (problem != null) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(problem ?: "", color = Palette.mute, fontSize = 16.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                ActionButton("Try again", onClick = { attempt++ }, modifier = Modifier.remembersFocus(focus, KEY_MAIN))
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading("Opening the karaoke room…") }
        }
        return
    }

    Row(
        // Under the floating top bar, as Live TV is.
        Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Hero(current, vocals, focus, onMain = { ask(KaraokeAsk.NEXT) }, onStop = { ask(KaraokeAsk.STOP) }, onSing = { entry, how ->
                onSing(entry, how, current.queue.map { it.singerName })
            })
            Spacer(Modifier.height(16.dp))
            JoinCard(current)
            // Right under the card: the bottom corner is the status pill's.
            Spacer(Modifier.height(10.dp))
            problem?.let { Text(it, color = Palette.hot, fontSize = 13.sp) }
            // Room for it only without a song's own buttons.
            if (current.current == null) Text(
                "Songs from your songs folder and karaoke videos from YouTube play here. A song only typed on a phone just keeps its place in the queue.",
                color = Palette.dim,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        QueuePanel(
            room = current,
            picked = picked,
            focus = focus,
            onPick = { picked = if (picked == it) null else it },
            onToFront = {
                picked = null
                ask(KaraokeAsk.TO_FRONT, it)
            },
            onRemove = {
                picked = null
                ask(KaraokeAsk.REMOVE, it)
            },
            onReset = { ask(KaraokeAsk.RESET) },
            onAddSong = onAddSong,
            onScores = onScores,
            onDelay = onDelay,
            modifier = Modifier.width(320.dp).fillMaxHeight(),
        )
    }
}

@Composable
private fun Hero(room: KaraokeRoom, vocals: KaraokeVocals?, focus: FocusMemory, onMain: () -> Unit, onStop: () -> Unit, onSing: (KaraokeEntry, KaraokeHow) -> Unit) {
    val singing = room.current
    val next = room.upNext
    val label = when {
        singing != null -> "Singing now"
        next != null -> "Up next"
        else -> "Karaoke night"
    }
    Text(label, color = Palette.mute, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(Palette.selected, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
    Spacer(Modifier.height(10.dp))
    val shown = singing ?: next
    if (shown == null) {
        Text("Scan the code to add songs", fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        Text("Guests add songs from their phones. Singers take turns.", color = Palette.mute, fontSize = 15.sp)
        return
    }
    Text(shown.song.title, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        listOf(shown.singerName + if (singing != null) " is singing" else " sings next", shown.song.artist).filter { it.isNotBlank() }.joinToString(" · "),
        color = Palette.mute,
        fontSize = 15.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    vocals?.line?.let { Text(it, color = if (vocals.state == "failed") Palette.gold else Palette.mute, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    Spacer(Modifier.height(16.dp))
    val playable = singing?.takeIf { it.song.source != "request" && it.song.ref != null }
    if (playable != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Sing", onClick = { onSing(playable, KaraokeHow.SCORED) }, primary = true, modifier = Modifier.remembersFocus(focus, KEY_SING))
            ActionButton("Duet", onClick = { onSing(playable, KaraokeHow.DUET) }, modifier = Modifier.remembersFocus(focus, KEY_DUET))
            ActionButton(
                if (playable.song.source == "youtube") "No score" else "Just lyrics",
                onClick = { onSing(playable, KaraokeHow.LYRICS) },
                modifier = Modifier.remembersFocus(focus, KEY_LYRICS),
            )
        }
        Spacer(Modifier.height(10.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val mainLabel = when {
            singing != null && next != null -> "Next singer: ${next.singerName}"
            singing != null -> "Done singing"
            else -> "Start ${shown.singerName}'s turn"
        }
        ActionButton(mainLabel, onClick = onMain, primary = playable == null, modifier = Modifier.remembersFocus(focus, KEY_MAIN))
        if (singing != null) ActionButton("Stop", onClick = onStop, modifier = Modifier.remembersFocus(focus, KEY_STOP))
    }
}

@Composable
private fun JoinCard(room: KaraokeRoom) {
    Row(
        Modifier.background(Palette.card, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val url = room.joinUrl
        if (url != null) QrCode(url, Modifier.size(112.dp))
        Column(Modifier.width(250.dp)) {
            Text("Scan to add songs", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Room code ${room.code}", color = Palette.text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            if (url != null) {
                Text(url.substringBefore("?"), color = Palette.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text("Set KARAOKE_GUEST_URL in the bridge's .env so phones can reach it.", color = Palette.mute, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun QueuePanel(
    room: KaraokeRoom,
    picked: String?,
    focus: FocusMemory,
    onPick: (String) -> Unit,
    onToFront: (String) -> Unit,
    onRemove: (String) -> Unit,
    onReset: () -> Unit,
    onAddSong: () -> Unit,
    onScores: () -> Unit,
    onDelay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.background(Palette.card, RoundedCornerShape(16.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Queue", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (room.singers == 1) "1 singer" else "${room.singers} singers", color = Palette.mute, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        if (room.queue.isEmpty()) {
            Text("Nobody's waiting. Scan the code to add a song.", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(room.queue, key = { it.id }) { entry ->
                Column {
                    QueueRow(entry, Modifier.fillMaxWidth().remembersFocus(focus, entryKey(entry.id))) { onPick(entry.id) }
                    if (picked == entry.id) {
                        Row(Modifier.padding(start = 40.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Sing next", onClick = { onToFront(entry.id) }, modifier = Modifier.remembersFocus(focus, entryActionKey(entry.id, "next")))
                            ActionButton("Remove", onClick = { onRemove(entry.id) }, color = Palette.hot, modifier = Modifier.remembersFocus(focus, entryActionKey(entry.id, "remove")))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Add a song", onClick = onAddSong, modifier = Modifier.remembersFocus(focus, KEY_ADD))
            ActionButton("New room", onClick = onReset, modifier = Modifier.remembersFocus(focus, KEY_RESET))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Scoreboard", onClick = onScores, modifier = Modifier.remembersFocus(focus, KEY_SCORES))
            ActionButton("Sound delay", onClick = onDelay, modifier = Modifier.remembersFocus(focus, KEY_DELAY))
        }
        // Whether the TV sees the mic at all, known here before a song needs it.
        val mics by rememberUsbMics(LocalContext.current)
        mics?.let { found ->
            Spacer(Modifier.height(8.dp))
            Text(
                when (found.size) {
                    0 -> "No USB mic connected"
                    1 -> found[0].second.removePrefix("USB-Audio - ").ifBlank { "USB mic" } + " connected"
                    else -> "${found.size} USB mics connected"
                },
                color = if (found.isEmpty()) Palette.mute else SUNG, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QueueRow(entry: KaraokeEntry, modifier: Modifier, onClick: () -> Unit) {
    // As wide as its list, which would cut its corners off if it grew.
    FocusSurface(onClick = onClick, modifier = modifier, color = Color.Transparent, grow = 1f) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(28.dp).background(Color(0xFF000000 or KaraokeRoom.color(entry.singerColor)), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(entry.initials, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.singerName, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(entry.song.line, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (LocalOnCream.current) RowInk.text else Palette.mute)
            }
        }
    }
}
