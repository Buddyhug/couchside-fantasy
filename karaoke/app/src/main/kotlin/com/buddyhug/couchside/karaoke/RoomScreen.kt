package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.ActionMenu
import com.buddyhug.couchside.ui.FocusFallback
import com.buddyhug.couchside.ui.FocusMemory
import com.buddyhug.couchside.ui.FocusSurface
import com.buddyhug.couchside.ui.Loading
import com.buddyhug.couchside.ui.LineIcon
import com.buddyhug.couchside.ui.LocalOnCream
import com.buddyhug.couchside.ui.MenuAction
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.QrCode
import com.buddyhug.couchside.ui.RowInk
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.bar
import com.buddyhug.couchside.ui.rememberFocusMemory
import com.buddyhug.couchside.ui.remembersFocus
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How often the page asks the bridge for the queue while it's on screen: guests add songs from their phones. */
private const val KARAOKE_POLL_MS = 3_000L

private const val KEY_PROFILE = "karaoke:profile"
private const val KEY_DEMO = "karaoke:demo"
private const val KEY_COACH = "karaoke:coach"
private const val KEY_MAIN = "karaoke:main"
private const val KEY_FIND = "karaoke:find"
private const val KEY_RESET = "karaoke:reset"
private const val KEY_SING = "karaoke:sing"
private const val KEY_ADD = "karaoke:add"
private const val KEY_DUET = "karaoke:duet"
private const val KEY_LYRICS = "karaoke:lyrics"
private const val KEY_SCORES = "karaoke:scores"
private const val KEY_DELAY = "karaoke:delay"
/** The queue panel's own buttons, which are always there. */
private val PANEL_KEYS = setOf(KEY_RESET, KEY_ADD, KEY_SCORES, KEY_DELAY)
/** Ways to sing a song: for a score, with somebody else, or just along to the words. */
internal enum class KaraokeHow { SCORED, DUET, LYRICS }

private fun entryKey(id: String) = "karaoke:entry:$id"

/**
 * What the app opens on: who's singing, the queue in turn order, and a QR code guests scan to add songs
 * from their phones. The room itself lives on the bridge. The button at the top says whose settings and
 * scoreboard are in use.
 */
@Composable
internal fun RoomScreen(
    model: KaraokeModel,
    bridge: KaraokeBridge,
    onAddSong: () -> Unit,
    /** Sings [KaraokeEntry] the way picked; the names are everyone else in the queue. */
    onSing: (KaraokeEntry, KaraokeHow, List<String>) -> Unit,
    /** Finds the song a guest only typed, to play in its place. */
    onFind: (KaraokeEntry) -> Unit,
    onScores: () -> Unit,
    onDelay: () -> Unit,
    /** Asks how to try the demo song. */
    onDemo: () -> Unit,
    onCoach: () -> Unit,
) {
    val focus = rememberFocusMemory(KEY_SING)
    var picksProfile by remember { mutableStateOf(false) }
    var room by remember { mutableStateOf<KaraokeRoom?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var vocals by remember { mutableStateOf<KaraokeVocals?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    // Down from the tabs lands on the song's own button, not on whatever is nearest.
    val main = remember { FocusRequester() }

    fun ask(what: KaraokeAsk, entryId: String? = null) {
        scope.launch {
            try {
                room = bridge.karaoke(what, entryId)
                problem = null
            } catch (e: BridgeHttpException) {
                problem = e.message
            }
        }
    }

    LaunchedEffect(attempt) {
        while (true) {
            try {
                room = bridge.karaoke(KaraokeAsk.LOAD)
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
                bridge.karaokeVocals(coming)
            } catch (_: BridgeHttpException) {
                null
            }
            if (vocals?.busy != true) break
            delay(KARAOKE_POLL_MS)
        }
    }

    val current = room
    // The buttons on the page right now. The song's own change with it: a typed song has Find, a found one Sing,
    // and the row the remote was on can be gone when the page shows again. Focus then goes to the song's main button.
    val shownEntry = current?.current ?: current?.upNext
    val heroKeys = when {
        shownEntry == null -> emptySet()
        shownEntry.song.playable -> setOf(KEY_SING, KEY_DUET, KEY_LYRICS)
        else -> setOf(KEY_FIND)
    } + if (current?.current != null) setOf(KEY_MAIN) else emptySet()
    val entryKeys = current?.queue?.map { entryKey(it.id) }.orEmpty()

    /** One press: the song up next takes the stage first, then opens the way picked. */
    fun sing(entry: KaraokeEntry, how: KaraokeHow) {
        val now = room ?: return
        if (now.current?.id == entry.id) {
            onSing(entry, how, now.queue.map { it.singerName })
            return
        }
        scope.launch {
            try {
                val next = bridge.karaoke(KaraokeAsk.NEXT)
                room = next
                problem = null
                // Somebody else's turn came first meanwhile: the page shows it, and nothing starts by surprise.
                next.current?.takeIf { it.id == entry.id }?.let { onSing(it, how, next.queue.map { e -> e.singerName }) }
            } catch (e: BridgeHttpException) {
                problem = e.message
            }
        }
    }
    val fallback = when {
        current == null -> KEY_PROFILE
        shownEntry == null -> KEY_ADD
        shownEntry.song.playable -> KEY_SING
        else -> KEY_FIND
    }
    val shows = { key: String ->
        key == KEY_PROFILE || key == KEY_DEMO || key == KEY_COACH || (current == null && key == KEY_MAIN) || (current != null && (key in PANEL_KEYS || key in heroKeys || key in entryKeys))
    }
    FocusFallback(focus, fallback, settled = current != null || problem != null, shows = shows)
    // The same while the page is up: a song that ends, or one a guest takes back, can take the button the remote was on.
    LaunchedEffect(heroKeys, entryKeys) {
        val on = focus.key
        if (current != null && on != null && !shows(on)) focus.moveTo(fallback)
    }

    if (picksProfile) ActionMenu(
        "Whose voice settings and scoreboard?",
        model.profiles.profiles.map { MenuAction(it.name) { model.switchTo(it.id) } },
        onDismiss = { picksProfile = false },
        focused = model.profiles.profiles.indexOfFirst { it.id == model.profiles.activeId },
    )
    RoomBar(model.profiles.active.name, Modifier.remembersFocus(focus, KEY_COACH), onCoach, Modifier.remembersFocus(focus, KEY_DEMO), onDemo, Modifier.remembersFocus(focus, KEY_PROFILE)) { picksProfile = true }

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

    if (confirmReset) ActionMenu(
        "Start a new room? The queue is cleared and guests need the new code.",
        listOf(MenuAction("Keep this room") {}, MenuAction("New room", Palette.hot) { ask(KaraokeAsk.RESET) }),
        onDismiss = { confirmReset = false },
    )

    // A waiting song's own choices, over the page as a row's are everywhere else.
    current.queue.firstOrNull { it.id == picked }?.let { entry ->
        ActionMenu(
            "${entry.singerName} · ${entry.song.title}",
            listOfNotNull(
                MenuAction("Find this song") { onFind(entry) }.takeIf { !entry.playable },
                MenuAction("Sing next") {
                    focus.moveTo(entryKey(entry.id))
                    ask(KaraokeAsk.TO_FRONT, entry.id)
                }.takeIf { current.upNext?.id != entry.id },
                MenuAction("Remove", Palette.hot) {
                    // The row goes: the remote moves to something that stays.
                    focus.moveTo(KEY_ADD)
                    ask(KaraokeAsk.REMOVE, entry.id)
                },
            ),
            onDismiss = { picked = null },
        )
    }

    val shown = current.current ?: current.upNext
    Row(
        // Under the bar.
        Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp, bottom = 24.dp).landsOn(main, enabled = shown != null),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Hero(current, vocals, focus, main, onSing = ::sing, onFind = onFind, onNext = {
                // On to whoever's next: the remote goes to their song's button, or to Add a song after the last one.
                val next = current.upNext
                focus.moveTo(if (next == null) KEY_ADD else if (next.song.playable) KEY_SING else KEY_FIND)
                ask(KaraokeAsk.NEXT)
            })
            Spacer(Modifier.height(16.dp))
            JoinCard(current)
            Spacer(Modifier.height(10.dp))
            problem?.let { Text(it, color = Palette.hot, fontSize = 13.sp) }
        }
        QueuePanel(
            room = current,
            focus = focus,
            onPick = { picked = it },
            // An empty room has nothing to lose.
            onReset = { if (current.current == null && current.queue.isEmpty()) ask(KaraokeAsk.RESET) else confirmReset = true },
            onAddSong = onAddSong,
            onScores = onScores,
            onDelay = onDelay,
            modifier = Modifier.width(320.dp).fillMaxHeight(),
        )
    }
}

/** The app's name, the singing coach, the demo song, and [singer], the profile in use, to change. */
@Composable
private fun RoomBar(singer: String, coach: Modifier, onCoach: () -> Unit, demo: Modifier, onDemo: () -> Unit, profile: Modifier, onProfile: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(MIC_ICON, 26.dp, SUNG)
        Spacer(Modifier.width(8.dp))
        Text("Karaoke", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        ActionButton("Singing coach", onClick = onCoach, modifier = coach)
        Spacer(Modifier.width(10.dp))
        ActionButton("Demo song", onClick = onDemo, modifier = demo)
        Spacer(Modifier.width(10.dp))
        ActionButton("Singing as $singer", onClick = onProfile, modifier = profile)
    }
}

private const val MIC_ICON = "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM6 11a6 6 0 0 0 12 0M12 17v4M9 21h6"

/** Whether it can play as it is: a song a guest only typed has to be found first. */
private val KaraokeEntry.playable: Boolean get() = song.playable

/** Focus that comes in from above goes to [target], the page's main button, while [enabled]. */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.landsOn(target: FocusRequester, enabled: Boolean): Modifier = this
    .focusProperties {
        onEnter = {
            if (enabled && requestedFocusDirection == FocusDirection.Down) {
                try {
                    target.requestFocus()
                } catch (_: IllegalStateException) {
                    // The button isn't on the page yet: focus goes where it was going.
                }
            }
        }
    }
    .focusGroup()

/**
 * The song on stage, or the one up next, with its buttons: each way to sing it starts it in one press.
 * A song a guest only typed gets Find this song instead.
 */
@Composable
private fun Hero(
    room: KaraokeRoom,
    vocals: KaraokeVocals?,
    focus: FocusMemory,
    main: FocusRequester,
    onNext: () -> Unit,
    onSing: (KaraokeEntry, KaraokeHow) -> Unit,
    onFind: (KaraokeEntry) -> Unit,
) {
    val singing = room.current
    val next = room.upNext
    val label = when {
        singing != null -> "On stage"
        next != null -> "Up next"
        else -> "Karaoke night"
    }
    Text(label, color = Palette.mute, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(Palette.selected, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
    Spacer(Modifier.height(10.dp))
    val shown = singing ?: next
    if (shown == null) {
        Text("Scan the code to add songs", fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        Text("Guests add songs from their phones, or press Add a song here. New to it? Try the demo song, at the top.", color = Palette.mute, fontSize = 15.sp)
        return
    }
    Text(shown.song.title, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        listOf(if (singing != null) "${shown.singerName}'s turn" else "${shown.singerName} sings next", shown.song.artist).filter { it.isNotBlank() }.joinToString(" · "),
        color = Palette.mute,
        fontSize = 15.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    if (shown.playable) {
        vocals?.line?.let { Text(it, color = if (vocals.state == "failed") Palette.gold else Palette.mute, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    } else {
        Text("${shown.singerName} typed this on a phone. Find it in your songs or on YouTube to play it.", color = Palette.gold, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (shown.playable) {
            ActionButton("Sing", onClick = { onSing(shown, KaraokeHow.SCORED) }, primary = true, modifier = Modifier.focusRequester(main).remembersFocus(focus, KEY_SING))
            ActionButton("Duet", onClick = { onSing(shown, KaraokeHow.DUET) }, modifier = Modifier.remembersFocus(focus, KEY_DUET))
            ActionButton(
                if (shown.song.source == "youtube") "No score" else "Just lyrics",
                onClick = { onSing(shown, KaraokeHow.LYRICS) },
                modifier = Modifier.remembersFocus(focus, KEY_LYRICS),
            )
        } else {
            ActionButton("Find this song", onClick = { onFind(shown) }, primary = true, modifier = Modifier.focusRequester(main).remembersFocus(focus, KEY_FIND))
        }
    }
    // Once a song has the stage, the way on to whoever's after it.
    if (singing != null) {
        Spacer(Modifier.height(10.dp))
        ActionButton(if (next != null) "Next singer: ${next.singerName}" else "Done singing", onClick = onNext, modifier = Modifier.remembersFocus(focus, KEY_MAIN))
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
    focus: FocusMemory,
    onPick: (String) -> Unit,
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
                QueueRow(entry, Modifier.fillMaxWidth().remembersFocus(focus, entryKey(entry.id))) { onPick(entry.id) }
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
                // A typed song says so, since it can't play until it's found.
                Text(if (entry.playable) entry.song.line else "To find: ${entry.song.line}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (LocalOnCream.current) RowInk.text else if (entry.playable) Palette.mute else Palette.gold)
            }
        }
    }
}
