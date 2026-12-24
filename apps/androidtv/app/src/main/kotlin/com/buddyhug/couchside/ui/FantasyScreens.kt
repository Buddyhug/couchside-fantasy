package com.buddyhug.couchside.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.fantasy.BridgeHttp
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.BridgeTrouble
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.LeagueInfo
import com.buddyhug.couchside.core.fantasy.OverlayLayout
import com.buddyhug.couchside.core.fantasy.PairStart
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.fantasy.PairingEvent
import com.buddyhug.couchside.overlay.FloatingIslandService
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val BRIDGE_ADDRESS = "fantasy:address"
private const val BRIDGE_FALLBACK = "fantasy:fallback"
private const val PAIR = "fantasy:pair"
private const val LEAGUE = "fantasy:league"
private const val SLEEPER = "fantasy:sleeper"
private const val ESPN = "fantasy:espn"
private const val LAYOUT = "fantasy:layout"
private const val LOOK = "fantasy:look"
private const val FLOAT_OVER_APPS = "fantasy:float_over_apps"
private const val NFL_THEME = "fantasy:nfl_theme"
private const val COMMISH = "fantasy:commissioner"
private const val CLOUD_SAVE = "fantasy:cloud_save"
private const val CLOUD_RESTORE = "fantasy:cloud_restore"
private const val UNPAIR = "fantasy:unpair"

private val clockTime = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/**
 * The Fantasy tab: the bridge this TV uses, pairing, the league to follow,
 * and how the overlay looks in the player.
 */
@Composable
fun FantasyList(fantasy: FantasyModel, focus: FocusMemory, tabKey: String, navigator: Navigator) {
    val state by fantasy.store.state.collectAsState()
    val settings = fantasy.settings
    val bridge = fantasy.bridge
    val paired = fantasy.paired
    val context = LocalContext.current
    var overlayHint by remember { mutableStateOf<String?>(null) }
    // This TV's Sleeper username (docs/bridge-api.md, /device/sleeper): asked once the TV is paired.
    val scope = rememberCoroutineScope()
    LaunchedEffect(paired) {
        if (paired && fantasy.sleeperStatus == null) fantasy.refreshSleeper()
        if (paired && fantasy.espnStatus == null) fantasy.refreshEspn()
    }
    val keys = buildSet {
        addAll(listOf("tab:live", "tab:sources", tabKey))
        add(BRIDGE_ADDRESS)
        if (settings.address != null) add(BRIDGE_FALLBACK)
        if (bridge != null) add(PAIR)
        if (paired) addAll(listOf(LEAGUE, SLEEPER, ESPN, UNPAIR))
        addAll(listOf(LAYOUT, LOOK, FLOAT_OVER_APPS, NFL_THEME, COMMISH, CLOUD_SAVE, CLOUD_RESTORE))
    }
    FocusFallback(focus, keys, tabKey)
    // Forget this TV's sign-in takes its own row away, and the Shield would hand
    // focus to the first tab, which opens Live TV: Pair this TV takes it first.
    val pairRow = remember { FocusRequester() }

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.widthIn(max = 760.dp).focusRestorer(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "status") { StatusCard(fantasy, state) }
        item(key = "header:bridge") { SectionHeader("Your bridge") }
        item(key = BRIDGE_ADDRESS) {
            FieldRow(
                "Address, such as http://192.168.1.20:8787",
                settings.address ?: "Not set",
                onClick = {
                    navigator.push(
                        Screen.EnterText(
                            TextEntry("Your bridge's address", settings.address.orEmpty(), TextKind.ADDRESS, hint = "Such as http://192.168.1.20:8787") {
                                if (!fantasy.setAddress(it)) {
                                    throw EntryProblem("That isn't a web address. Type it like http://192.168.1.20:8787.")
                                }
                            },
                        ),
                    )
                },
                modifier = Modifier.remembersFocus(focus, BRIDGE_ADDRESS),
            )
        }
        if (settings.address != null) {
            item(key = BRIDGE_FALLBACK) {
                FieldRow(
                    "Fallback address (optional), tried when the first can't be reached",
                    (settings.fallbackAddress ?: "Not set") + if (fantasy.onFallback) " · in use now" else "",
                    onClick = {
                        navigator.push(
                            Screen.EnterText(
                                TextEntry("Fallback address of the same bridge", settings.fallbackAddress.orEmpty(), TextKind.ADDRESS, hint = "Such as https://your-pc.your-tailnet.ts.net") {
                                    if (!fantasy.setFallbackAddress(it)) {
                                        throw EntryProblem("That isn't a web address. Type it like https://your-pc.your-tailnet.ts.net.")
                                    }
                                },
                            ),
                        )
                    },
                    modifier = Modifier.remembersFocus(focus, BRIDGE_FALLBACK),
                )
            }
        }
        if (bridge != null) {
            item(key = PAIR) {
                ListRow(
                    if (paired) "Pair again" else "Pair this TV",
                    onClick = { navigator.push(Screen.Pair) },
                    subtitle = "Scan a code with your phone and sign in to Yahoo",
                    modifier = Modifier.focusRequester(pairRow).remembersFocus(focus, PAIR),
                )
            }
        }
        if (paired) {
            item(key = LEAGUE) {
                val following = state.following
                ListRow(
                    "League",
                    onClick = { navigator.push(Screen.Leagues) },
                    subtitle = when {
                        following == null -> "Pick the league to follow"
                        state.matchup != null -> state.matchup!!.leagueName.ifBlank { following.leagueId }
                        else -> following.leagueId
                    },
                    modifier = Modifier.remembersFocus(focus, LEAGUE),
                )
            }
            item(key = SLEEPER) {
                FieldRow(
                    "Sleeper username, for your Sleeper leagues",
                    fantasy.sleeperStatus ?: "Asking the bridge…",
                    onClick = {
                        scope.launch {
                            val account = try {
                                fantasy.sleeperAccount()
                            } catch (_: BridgeHttpException) {
                                fantasy.refreshSleeper()
                                return@launch
                            }
                            navigator.push(Screen.EnterText(sleeperUsernameEntry(account) { typed -> fantasy.saveSleeperUsername(typed) }))
                        }
                    },
                    modifier = Modifier.remembersFocus(focus, SLEEPER),
                )
            }
            // Public ESPN leagues (docs/bridge-api.md, /device/espn): add one, or pick another
            // team in one already added. Removing one is in the player's Teams menu.
            item(key = ESPN) {
                FieldRow(
                    "Public ESPN leagues: add one by its ID or link",
                    fantasy.espnStatus ?: "Asking the bridge…",
                    onClick = { navigator.push(Screen.EnterText(espnLeagueEntry { typed -> fantasy.findEspnLeague(typed) })) },
                    modifier = Modifier.remembersFocus(focus, ESPN),
                )
            }
        }
        item(key = "header:overlay") { SectionHeader("In the player") }
        item(key = LAYOUT) {
            val side = settings.layout == OverlayLayout.SideBySide
            ListRow(
                "Layout",
                onClick = { fantasy.setLayout(if (side) OverlayLayout.Overlay else OverlayLayout.SideBySide) },
                subtitle = if (side) {
                    "Side by side: the whole picture in the middle, with nothing over it"
                } else {
                    "Overlay: the panel and the island float over the picture"
                },
                trailing = if (side) "Side by side" else "Overlay",
                modifier = Modifier.remembersFocus(focus, LAYOUT),
            )
        }
        item(key = LOOK) {
            ListRow(
                "Look",
                onClick = { fantasy.setLeagueTheme(!settings.leagueTheme) },
                subtitle = if (settings.leagueTheme) {
                    "Doo Doo & Chuckles: gold for you and your chuckles, brown for your opponent's doo doo"
                } else {
                    "Standard: Couchside's own green and blue"
                },
                trailing = if (settings.leagueTheme) "💩😂" else "Standard",
                modifier = Modifier.remembersFocus(focus, LOOK),
            )
        }
        item(key = FLOAT_OVER_APPS) {
            val granted = FloatingIslandService.canDrawOverlays(context)
            ListRow(
                "Float island over other apps",
                onClick = {
                    val next = !settings.floatingIslandOverApps
                    if (next && !FloatingIslandService.canDrawOverlays(context)) {
                        try {
                            context.startActivity(FloatingIslandService.permissionIntent(context))
                            overlayHint = "Grant Display over other apps for Couchside, then toggle this on."
                        } catch (_: Exception) {
                            overlayHint = "On Shield TV, grant overlay permission in Settings → Apps → Special app access → Display over other apps."
                        }
                    } else {
                        overlayHint = null
                        fantasy.setFloatingIslandOverApps(next)
                        if (!next) FloatingIslandService.stop(context)
                    }
                },
                subtitle = overlayHint ?: when {
                    settings.floatingIslandOverApps && granted -> "Active when you switch to Prime Video, YouTube TV, or Peacock"
                    !granted -> "Requires Display over other apps permission on the Shield"
                    else -> "Keep a mini score pill floating when watching games outside Couchside"
                },
                trailing = if (settings.floatingIslandOverApps && granted) "On" else "Off",
                modifier = Modifier.remembersFocus(focus, FLOAT_OVER_APPS),
            )
        }
        item(key = NFL_THEME) {
            val activeTheme = NflTeamThemes.byCode(settings.nflTeamTheme)
            ListRow(
                "Team colors",
                onClick = { navigator.push(Screen.NflThemes) },
                subtitle = "Highlights in any NFL team's colors",
                trailing = activeTheme.fullName,
                modifier = Modifier.remembersFocus(focus, NFL_THEME),
            )
        }
        item(key = COMMISH) {
            val count = fantasy.commissionerPosts.size
            ListRow(
                "Commissioner's Room",
                onClick = { navigator.push(Screen.CommissionerRoom) },
                subtitle = "League updates, power rankings, trade & rule bulletins",
                trailing = if (count > 0) "$count updates" else "Open",
                modifier = Modifier.remembersFocus(focus, COMMISH),
            )
        }
        if (bridge != null) {
            item(key = CLOUD_SAVE) {
                val scope = rememberCoroutineScope()
                var status by remember { mutableStateOf<String?>(null) }
                ListRow(
                    "Save this TV's settings to the bridge",
                    onClick = {
                        scope.launch {
                            status = "Saving…"
                            status = if (fantasy.savePreferencesToCloud()) "Saved" else "Couldn't save. Check that the TV is paired and the bridge is on."
                        }
                    },
                    subtitle = status ?: "Team colors, where the score pill and chat sit, and the chat filter",
                    trailing = "Save",
                    modifier = Modifier.remembersFocus(focus, CLOUD_SAVE),
                )
            }
            item(key = CLOUD_RESTORE) {
                val scope = rememberCoroutineScope()
                var status by remember { mutableStateOf<String?>(null) }
                ListRow(
                    "Bring back saved settings",
                    onClick = {
                        scope.launch {
                            status = "Restoring…"
                            status = if (fantasy.restorePreferencesFromCloud()) "Restored" else "Nothing saved yet"
                        }
                    },
                    subtitle = status ?: "From the last time you saved them",
                    trailing = "Restore",
                    modifier = Modifier.remembersFocus(focus, CLOUD_RESTORE),
                )
            }
        }
        if (paired) {
            item(key = UNPAIR) {
                ListRow(
                    "Forget this TV's sign-in",
                    onClick = {
                        try {
                            pairRow.requestFocus()
                        } catch (e: IllegalStateException) {
                            // Not on screen: the fallback finds a row.
                        }
                        fantasy.unpair()
                    },
                    subtitle = "Pair again to see your matchup",
                    trailing = null,
                    modifier = Modifier.remembersFocus(focus, UNPAIR),
                )
            }
        }
        item(key = "about") {
            Footnote(
                "Your bridge runs on your own computer or server: it reads your Yahoo league and sends the matchup here " +
                    "(bridge/README.md). In the player, → opens the fantasy panel and ← opens the island. Hold OK to move " +
                    "the island, and press OK twice for the layout and look.",
            )
        }
    }
    // The ESPN league found from the row above: its teams, to pick this TV's. The row says how it went.
    EspnTeamPicker(fantasy) { _, _ -> }
}

/** Where things stand, in a line or two. */
@Composable
private fun StatusCard(fantasy: FantasyModel, state: FantasyState) {
    val (title, line) = status(fantasy, state)
    Panel(Modifier.padding(top = 4.dp)) {
        Text(title, color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        if (line != null) Text(line, color = Palette.mute, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

private fun status(fantasy: FantasyModel, state: FantasyState): Pair<String, String?> {
    if (fantasy.bridge == null) return "No bridge yet" to "Type your bridge's address below, then pair this TV."
    val link = state.link
    if (link is BridgeLink.Unpaired) return "Pair this TV again" to link.reason
    if (!fantasy.paired) return "Not paired yet" to "Pair this TV to see your matchup in the player."
    val matchup = state.matchup
    val problem = state.problem
    return when {
        link is BridgeLink.Retrying && matchup == null ->
            "Can't reach the bridge" to listOfNotNull(
                link.reason,
                BridgeTrouble.hint(link.reason),
                "Trying again at ${clockTime.format(link.at.atZone(ZoneId.systemDefault()))}.",
            ).joinToString(" ")
        link == BridgeLink.Connecting && matchup == null -> "Connecting to the bridge…" to null
        matchup != null -> {
            val score = "${matchup.me.teamName} ${FantasyText.points(matchup.me.points)} – " +
                "${FantasyText.points(matchup.opp.points)} ${matchup.opp.teamName}"
            score to listOfNotNull(
                FantasyText.header(matchup).ifBlank { null },
                "${matchup.winChance}% win chance",
                problem?.message,
                state.scoresDelayed?.message,
                (link as? BridgeLink.Retrying)?.let { "Reconnecting: ${it.reason}" },
            ).joinToString(" · ")
        }
        problem != null -> "The bridge can't show your matchup" to problem.message
        state.following == null -> "Pick your league" to "The bridge doesn't know which team is yours yet."
        else -> "No matchup this week" to "Your team doesn't play this week."
    }
}

/**
 * Pairing (docs/bridge-api.md): a QR code of the bridge's link for the
 * phone, and the code to type at the bridge's /pair page instead. It waits
 * for the phone's Yahoo sign-in, and closes once this TV is paired.
 */
@Composable
fun PairScreen(fantasy: FantasyModel, onClose: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var start by remember { mutableStateOf<PairStart?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var expired by remember { mutableStateOf(false) }
    val focus = rememberFocusMemory(PAIR_AGAIN)

    LaunchedEffect(attempt) {
        // The button goes away while the bridge is asked, and gets focus again after.
        focus.moveTo(PAIR_AGAIN)
        start = null
        problem = null
        status = null
        expired = false
        try {
            start = fantasy.startPairing()
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }
    val current = start
    DisposableEffect(current) {
        val job = current?.let {
            fantasy.awaitPairing(it) { event ->
                when (event) {
                    PairingEvent.Paired -> onClose()
                    is PairingEvent.Failed -> status = event.message.ifBlank { "The sign-in on your phone didn't finish. Scan the code again." }
                    is PairingEvent.Expired -> {
                        expired = true
                        status = event.message
                    }
                    PairingEvent.Waiting -> status = "Signed in. Now pick Allow on a TV that's already paired with this bridge."
                    is PairingEvent.Lost -> status = "${event.reason} Trying again…"
                }
            }
        }
        onDispose { job?.cancel() }
    }

    FormColumn {
        ScreenTitle("Pair this TV", subtitle = "Fantasy")
        val bridge = fantasy.bridge
        when {
            problem != null -> {
                ProblemText(problem!!)
                ActionButton("Try again", onClick = { attempt++ }, Modifier.remembersFocus(focus, PAIR_AGAIN))
            }
            current == null -> Loading("Asking the bridge for a code…")
            else -> Row(verticalAlignment = Alignment.Top) {
                QrCode(current.url, Modifier.size(230.dp))
                Spacer(Modifier.width(32.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Message("Scan this with your phone's camera, then sign in to Yahoo.")
                    if (bridge != null) Message("Or open ${BridgeHttp.display(bridge)}/pair on your phone and type")
                    Text(
                        BridgeHttp.spacedCode(current.code),
                        color = Palette.accent,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                    )
                    current.expires?.let {
                        Text(
                            "The code works until ${clockTime.format(it.atZone(ZoneId.systemDefault()))}.",
                            color = Palette.dim,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    val shown = status
                    if (shown != null) {
                        if (expired) ProblemText(shown) else Message(shown)
                    } else {
                        Message("Waiting for your phone…")
                    }
                    ActionButton(if (expired) "Get a new code" else "New code", onClick = { attempt++ }, Modifier.remembersFocus(focus, PAIR_AGAIN), primary = expired)
                }
            }
        }
    }
}

private const val PAIR_AGAIN = "again"

/** The leagues the paired Yahoo account has a team in this season, to pick the one to follow. */
@Composable
fun LeaguesScreen(fantasy: FantasyModel, onClose: () -> Unit) {
    val state by fantasy.store.state.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }
    var leagues by remember { mutableStateOf<List<LeagueInfo>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Starts on the league in use.
    val focus = rememberFocusMemory(state.following?.leagueId)
    leagues?.let { list ->
        FocusFallback(focus, list.mapTo(mutableSetOf()) { it.leagueId }, list.firstOrNull()?.leagueId)
    }

    LaunchedEffect(attempt) {
        problem = null
        try {
            leagues = fantasy.leagues()
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }

    FormColumn {
        ScreenTitle("Your league", subtitle = "Fantasy")
        val list = leagues
        when {
            list == null && problem == null -> Loading("Asking the bridge for your leagues…")
            list != null && list.isEmpty() -> Message("Your Yahoo account has no team in a league this season.")
            list != null -> list.forEach { league ->
                ListRow(
                    league.name,
                    onClick = {
                        if (saving) return@ListRow
                        saving = true
                        scope.launch {
                            try {
                                fantasy.follow(league)
                                onClose()
                            } catch (e: BridgeHttpException) {
                                problem = e.message
                            } finally {
                                saving = false
                            }
                        }
                    },
                    subtitle = listOf(league.scoring, league.season).filter { it.isNotBlank() }.joinToString(" · "),
                    trailing = if (state.following?.leagueId == league.leagueId) "✓" else "›",
                    modifier = Modifier.padding(bottom = 8.dp).remembersFocus(focus, league.leagueId),
                )
            }
        }
        problem?.let {
            ProblemText(it)
            ActionButton("Try again", onClick = { attempt++ })
        }
    }
}

/** [text] as a QR code: dark squares on white, with a white edge for phones to find it by. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    }
    Canvas(modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
        val cell = kotlin.math.floor(size.minDimension / matrix.width)
        val offset = (size.minDimension - cell * matrix.width) / 2
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(offset + x * cell, offset + y * cell), Size(cell, cell))
            }
        }
    }
}
