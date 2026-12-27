package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.CouchsideApplication
import com.buddyhug.couchside.core.CrashNote
import com.buddyhug.couchside.core.PinLock
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.fantasy.LegalText
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.OverlayLayout
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.profile.HomePages
import com.buddyhug.couchside.core.xtream.RefreshEvery
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.overlay.FloatingIslandService
import com.buddyhug.couchside.refresh.RefreshJob
import com.buddyhug.couchside.core.playback.TraceEvent
import com.buddyhug.couchside.playback.PlaybackCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A settings page, in the order of the first one: who's watching, what they watch,
 * how it plays, fantasy and game day, then looks and upkeep.
 * [icon] is stroke path data on a 24×24 grid.
 */
enum class SettingsCategory(val label: String, val summary: String, val icon: String) {
    PROFILE(
        "Profiles & Home",
        "Who's watching, tabs and the startup screen",
        "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0",
    ),
    SOURCES("Sources & Channels", "Playlists, channel filters and PIN lock", "M3 6h18v12H3zM8 21h8M8 2l4 4 4-4"),
    PLAYBACK("Playback", if (IPTV_ONLY) "Video, audio and the small window" else "Video, the small window and game streams", "M7 4l13 8-13 8z"),
    FANTASY(
        "Fantasy",
        "Leagues, pairing and the bridge",
        "M8 4h8v5a4 4 0 0 1-8 0zM8 6H4c0 3 2 4 4 4M16 6h4c0 3-2 4-4 4M12 13v4M8 20h8M10 17h4",
    ),
    GAME_DAY("Game Day", "Spoilers, alerts and the score overlay", "M13 2L4 14h7l-1 8 9-12h-7z"),
    SPORTS(
        "Sports",
        "Leagues shown, followed teams and reminders",
        "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18",
    ),
    APPEARANCE("Appearance", if (IPTV_ONLY) "Poster titles" else "Team colors and poster titles", "M14 3l7 7-6 6-7-7zM8 9l-5 8a3 3 0 0 0 4 4l8-5"),
    APP(
        "App & Backup",
        "Backup, updates and troubleshooting",
        "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2",
    ),

    /** Opened from the Sports page, so it isn't listed on the first one. */
    LEAGUES("Leagues Shown", "", "M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"),
    ;

    val available: Boolean
        get() = when (this) {
            FANTASY, GAME_DAY, SPORTS, LEAGUES -> !IPTV_ONLY
            else -> true
        }
}

internal const val SETTINGS_ICON =
    "M4 8h9M17 8h3M4 16h3M11 16h9M15 10a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM9 18a2 2 0 1 0 0-4 2 2 0 0 0 0 4z"

private val Soft = Color(0xFFC9C7D0)

enum class StartupDestination(val key: String, val label: String) {
    HOME("home", "Home"),
    LIVE_TV("live_tv", "Live TV"),
    TV_GUIDE("tv_guide", "Full-Screen TV Guide"),
    MOVIES("movies", "Movies"),
    FANTASY("fantasy", "Fantasy Hub"),
    ;

    companion object {
        private const val PREFS = "couchside_app_prefs"
        private const val KEY_STARTUP = "startup_destination"

        fun load(context: Context): StartupDestination {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STARTUP, null)
            val destination = entries.firstOrNull { it.key == saved } ?: HOME
            return if (IPTV_ONLY && destination == FANTASY) LIVE_TV else destination
        }

        fun save(context: Context, dest: StartupDestination) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STARTUP, dest.key).apply()
        }
    }
}

/**
 * The first Settings page, shown in the Settings tab: the title on the left
 * and the categories to open on the right, as on Chillio's TV settings.
 */
@Composable
fun SettingsScreen(fantasy: FantasyModel?, navigator: Navigator, focus: FocusMemory) {
    val link = if (IPTV_ONLY) null else fantasy?.store?.state?.collectAsState()?.value?.link
    SettingsLayout(
        icon = SETTINGS_ICON,
        title = "Settings",
        note = if (IPTV_ONLY) "Couchside Labs IPTV · Build H" else when (link) {
            BridgeLink.Live -> "Bridge connected"
            BridgeLink.Connecting -> "Connecting to the bridge…"
            is BridgeLink.Retrying -> link.reason
            else -> "Bridge not paired"
        },
        topSpace = 96.dp,
        barSpace = 76.dp,
    ) {
        SettingsCategory.entries.filter { it.available && it != SettingsCategory.LEAGUES }.forEach { category ->
            SettingsRow(
                title = category.label,
                subtitle = category.summary,
                icon = category.icon,
                modifier = Modifier.remembersFocus(focus, "settings:${category.name}"),
                onClick = { navigator.push(Screen.Settings(category)) },
            )
        }
    }
}

/** One category's settings. Back returns to where it was opened from. */
@Composable
fun SettingsPageScreen(category: SettingsCategory, model: AppModel, fantasy: FantasyModel?, navigator: Navigator) {
    var notice by remember { mutableStateOf<String?>(null) }
    if (!category.available) return UnavailableScreen(navigator)
    val first = when (category) {
        SettingsCategory.PROFILE -> "profile"
        SettingsCategory.SOURCES -> model.savedSources.firstOrNull()?.let { "source:${it.id}" } ?: "add:xtream"
        SettingsCategory.PLAYBACK -> "hardware"
        SettingsCategory.FANTASY -> if (fantasy?.paired == true) "leagues" else "address"
        SettingsCategory.GAME_DAY -> "game-day"
        SettingsCategory.SPORTS -> "leagues-shown"
        SettingsCategory.APPEARANCE -> if (IPTV_ONLY) "poster-titles" else "team-colors"
        SettingsCategory.APP -> "tv-backup"
        SettingsCategory.LEAGUES -> "league:${SportsLeagueChoices.all.first().id}"
    }
    val focus = rememberFocusMemory(first)
    SettingsLayout(icon = category.icon, title = category.label, note = notice) {
        val say: (String) -> Unit = { notice = it }
        when (category) {
            SettingsCategory.PROFILE -> ProfileSettings(model, navigator, focus)
            SettingsCategory.SOURCES -> SourceSettings(model, navigator, focus, say)
            SettingsCategory.PLAYBACK -> PlaybackSettings(model, fantasy, focus, say)
            SettingsCategory.FANTASY -> if (!IPTV_ONLY && fantasy != null) FantasySettings(fantasy, navigator, focus, say)
            SettingsCategory.GAME_DAY -> if (!IPTV_ONLY && fantasy != null) GameDaySettings(fantasy, focus, say)
            SettingsCategory.SPORTS -> if (!IPTV_ONLY && fantasy != null) SportsSettings(fantasy, navigator, focus)
            SettingsCategory.APPEARANCE -> AppearanceSettings(model, fantasy, navigator, focus)
            SettingsCategory.APP -> AppSettings(model, navigator, focus, say)
            SettingsCategory.LEAGUES -> if (!IPTV_ONLY && fantasy != null) LeagueSettings(fantasy, focus)
        }
    }
}

/** A row that keeps the remote's place under [key]. */
@Composable
private fun KeyedRow(
    focus: FocusMemory,
    key: String,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    onClick: () -> Unit,
) {
    SettingsRow(title, subtitle, value, modifier = Modifier.remembersFocus(focus, key), onClick = onClick)
}

@Composable
private fun ProfileSettings(model: AppModel, navigator: Navigator, focus: FocusMemory) {
    val context = LocalContext.current
    var startup by remember { mutableStateOf(StartupDestination.load(context)) }

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    SettingsSection("Who's Watching") {
        row("profile", "Switch Profile", "Favorites, watchlist and Continue watching are kept for each person", model.viewerName) {
            navigator.push(Screen.Profiles)
        }
        row("name", "Profile Name", "For the greeting at the top of the screen", model.viewerName.ifEmpty { "Not set" }) {
            navigator.push(Screen.EnterText(TextEntry("Your name", model.viewerName) { model.changeViewerName(it) }))
        }
    }
    SettingsSection("Home & Tabs") {
        row("tabs", "Tabs & Pages", "Hide tabs and add pages like Colombia, for ${model.viewerName.ifEmpty { "this profile" }} only", tabSummary(model)) {
            navigator.push(Screen.TabsEditor)
        }
        row("startup", "Startup Screen", "Opens when Couchside starts", startup.label) {
            val all = StartupDestination.entries.filter { !IPTV_ONLY || it != StartupDestination.FANTASY }
            startup = all[(all.indexOf(startup) + 1) % all.size]
            StartupDestination.save(context, startup)
        }
    }
}

@Composable
private fun FantasySettings(fantasy: FantasyModel, navigator: Navigator, focus: FocusMemory, say: (String) -> Unit) {
    val state by fantasy.store.state.collectAsState()
    val settings = fantasy.settings
    val scope = rememberCoroutineScope()
    var health by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    LaunchedEffect(fantasy.paired) {
        if (fantasy.paired && fantasy.sleeperStatus == null) fantasy.refreshSleeper()
        if (fantasy.paired && fantasy.espnStatus == null) fantasy.refreshEspn()
    }

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    if (fantasy.paired) {
        SettingsSection("Leagues") {
            row("leagues", "Leagues & Teams", state.matchup?.leagueName?.ifBlank { null } ?: "${state.teams.size} followed") {
                navigator.push(Screen.Leagues)
            }
        }
    }

    SettingsSection("Bridge & Pairing") {
        row("address", "Bridge Address", value = settings.address ?: "Not set") {
            navigator.push(
                Screen.EnterText(
                    TextEntry("Your bridge's address", settings.address.orEmpty(), TextKind.ADDRESS, hint = "http://192.168.1.20:8787") {
                        if (!fantasy.setAddress(it)) throw EntryProblem("Enter a valid http:// or https:// address.")
                    },
                ),
            )
        }
        if (settings.address != null) {
            row(
                "fallback",
                "Fallback Address",
                if (fantasy.onFallback) "In use now" else "Tried when the first can't be reached",
                settings.fallbackAddress ?: "Not set",
            ) {
                navigator.push(
                    Screen.EnterText(
                        TextEntry("Fallback address, tried when the first can't be reached", settings.fallbackAddress.orEmpty(), TextKind.ADDRESS, hint = "https://your-pc.your-tailnet.ts.net") {
                            if (!fantasy.setFallbackAddress(it)) throw EntryProblem("Enter a valid http:// or https:// address.")
                        },
                    ),
                )
            }
        }
        row("health", "Test Bridge Connection", if (testing) "Testing…" else health) {
            if (!testing) {
                testing = true
                scope.launch {
                    health = fantasy.testBridgeHealth()
                    testing = false
                }
            }
        }
        if (fantasy.bridge != null) {
            row("pair", if (fantasy.paired) "Pair Again" else "Pair This TV", "Scan a QR code with your phone") {
                navigator.push(Screen.Pair)
            }
        }
        if (fantasy.paired) {
            row("backup", "Cloud Backup", "Save fantasy settings to your bridge") {
                scope.launch {
                    val ok = fantasy.savePreferencesToCloud()
                    say(if (ok) "Settings backed up to the bridge." else "Backup failed. Check the bridge connection.")
                }
            }
            row("forget", "Forget TV Sign-in", "Unpair this Shield from the bridge") {
                // The rows for a paired TV go away, so focus moves to one that stays.
                focus.moveTo("address")
                fantasy.unpair()
                say("Unpaired from the bridge.")
            }
        }
    }

    // Yahoo's Fantasy API agreement asks for this wherever Yahoo Fantasy data is shown.
    SettingsSection("About & Legal") {
        row("yahoo-attribution", LegalText.YAHOO_ATTRIBUTION, LegalText.YAHOO_NOTE) {}
    }
}

@Composable
private fun GameDaySettings(fantasy: FantasyModel, focus: FocusMemory, say: (String) -> Unit) {
    val settings = fantasy.settings
    val context = LocalContext.current

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    SettingsSection("Spoilers & Auto-Tune") {
        val gameDayOn = settings.spoilerShield && settings.autoFollow
        row("game-day", "Sunday Game Day Mode", "Spoiler Shield and Red-Zone Auto-Follow together", onOff(gameDayOn)) {
            fantasy.setGameDayMode(!gameDayOn)
        }
        row("spoiler", "Spoiler Shield", "Holds scores and chat behind your stream delay", onOff(settings.spoilerShield)) {
            fantasy.setSpoilerShield(!settings.spoilerShield)
        }
        row("auto-follow", "Red-Zone Auto-Follow", "Tunes to drives with your starters", onOff(settings.autoFollow)) {
            fantasy.setAutoFollow(!settings.autoFollow)
        }
        val hidden = fantasy.hiddenSportsKeys
        row(
            "hidden",
            "Hidden Teams",
            if (hidden.isEmpty()) {
                "Add from a game's OK menu → Hide scores"
            } else {
                hidden.sorted().joinToString(", ") { SportsFollows.label(it) } + " · OK clears"
            },
            countOrNone(hidden.size),
        ) { fantasy.clearHiddenTeams() }
    }

    SettingsSection("Alerts") {
        row("rz-popup", "Red-Zone Pop-up", "A Watch card on any screen when your starter is inside the 20", onOff(settings.redZonePopup)) {
            fantasy.setRedZonePopup(!settings.redZonePopup)
        }
        row("score-replay", "Replay Card", "A Replay button on any screen when your player scores (needs catch-up)", onOff(settings.scoreReplayCard)) {
            fantasy.setScoreReplayCard(!settings.scoreReplayCard)
        }
        row("starter-out", "Starter Out Alerts", "When a starter is listed out or doubtful before kickoff, on any team you follow", onOff(settings.starterOutAlerts)) {
            fantasy.setStarterOutAlerts(!settings.starterOutAlerts)
        }
        row("catch-up", "Catch-up Toast", "Key plays so far when you tune in late", onOff(settings.catchUp)) {
            fantasy.setCatchUp(!settings.catchUp)
        }
    }

    SettingsSection("Score Overlay") {
        row("score-bar", "Score Bar", "The score of the game you're watching", settings.scoreBar.label) {
            fantasy.cycleScoreBar()
        }
        if (fantasy.paired) {
            val sideBySide = settings.layout == OverlayLayout.SideBySide
            row("layout", "Overlay Layout", value = if (sideBySide) "Side-by-Side" else "Floating") {
                fantasy.setLayout(if (sideBySide) OverlayLayout.Overlay else OverlayLayout.SideBySide)
            }
        }
        row("cycle", "Cycle Live Teams", "Every 10 seconds", onOff(settings.cycleTeams)) {
            fantasy.setCycleTeams(!settings.cycleTeams)
        }
        row("swear", "Family Chat Filter", "Masks profanity in chat bubbles", onOff(settings.swearFilter)) {
            fantasy.setSwearFilter(!settings.swearFilter)
        }
    }

    SettingsSection("Over Other Apps") {
        row("island", "Mini-Island Over Other Apps", "A score pill over YouTube TV or Prime", onOff(settings.floatingIslandOverApps)) {
            val next = !settings.floatingIslandOverApps
            if (next && !FloatingIslandService.canDrawOverlays(context)) {
                try {
                    context.startActivity(FloatingIslandService.permissionIntent(context))
                    say("Grant 'Display over other apps' in Shield settings, then turn this on again.")
                } catch (_: Exception) {
                    say("Grant overlay permission in Shield Settings → Apps → Special app access.")
                }
            } else {
                fantasy.setFloatingIslandOverApps(next)
                if (!next) FloatingIslandService.stop(context)
            }
        }
        row("island-transparency", "Island Transparency", "How see-through the score pill is, so the game shows through", if (settings.islandTransparency == 0) "Solid" else "${settings.islandTransparency}%") {
            fantasy.cycleIslandTransparency()
        }
    }
}

@Composable
private fun SportsSettings(fantasy: FantasyModel, navigator: Navigator, focus: FocusMemory) {
    val settings = fantasy.settings

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    SettingsSection("Sports Tab") {
        val picked = SportsLeagueChoices.picked(settings.sportsLeagues)
        row(
            "leagues-shown",
            SettingsCategory.LEAGUES.label,
            "With the NFL",
            SportsLeagueChoices.all.filter { it.id in picked }.joinToString(", ") { it.label }.ifEmpty { "NFL only" },
        ) { navigator.push(Screen.Settings(SettingsCategory.LEAGUES)) }
        row("lines", "Pre-game Lines", "Spread and over/under before kickoff", onOff(settings.showLines)) {
            fantasy.setShowLines(!settings.showLines)
        }
    }
    SettingsSection("Your Teams") {
        val followed = settings.followedTeams
        row(
            "followed",
            "Followed Teams",
            if (followed.isEmpty()) {
                "Hold OK on a game in the Sports tab → Follow"
            } else {
                followed.sorted().joinToString(", ") { SportsFollows.label(it) } + " · OK clears"
            },
            countOrNone(followed.size),
        ) { fantasy.clearFollowedTeams() }
        val reminders = settings.remindTeams
        row(
            "reminders",
            "Kickoff Reminders",
            if (reminders.isEmpty()) {
                "Add from a game's OK menu → Remind me"
            } else {
                reminders.sorted().joinToString(", ") + " · OK clears"
            },
            countOrNone(reminders.size),
        ) { fantasy.clearRemindTeams() }
    }
}

@Composable
private fun LeagueSettings(fantasy: FantasyModel, focus: FocusMemory) {
    val picked = SportsLeagueChoices.picked(fantasy.settings.sportsLeagues)
    SettingsSection("Shown on the Sports tab with the NFL") {
        SportsLeagueChoices.all.forEach { choice ->
            SettingsRow(
                title = choice.label,
                value = onOff(choice.id in picked),
                modifier = Modifier.remembersFocus(focus, "league:${choice.id}"),
                onClick = { fantasy.toggleSportsLeague(choice.id) },
            )
        }
    }
}

@Composable
private fun SourceSettings(model: AppModel, navigator: Navigator, focus: FocusMemory, say: (String) -> Unit) {
    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    // A source removed on its own screen leaves no row to come back to.
    FocusFallback(
        focus,
        model.savedSources.map { "source:${it.id}" }.toSet() + setOf("shown", "add:xtream", "add:m3u", "adult", "english", "pin"),
        "add:xtream",
    )
    SettingsSection("Connected Sources") {
        model.savedSources.forEach { source ->
            row(
                "source:${source.id}",
                source.label,
                when (source.kind) {
                    SourceKind.XTREAM -> "Xtream Codes: live, movies and shows"
                    SourceKind.M3U -> "M3U playlist and XMLTV"
                    SourceKind.APP -> "App source"
                },
                if (model.source(source.id) == null) "Off for ${model.profiles.active.name}" else null,
            ) { navigator.push(Screen.SourceDetail(source.id)) }
        }
        if (model.savedSources.size > 1) {
            val name = model.profiles.active.name
            row("shown", "Sources for $name", "Turn sources on or off for this profile only", "${model.sources.size} of ${model.savedSources.size} on") {
                navigator.push(Screen.ProfileSources(model.profiles.activeId))
            }
        }
    }
    SettingsSection("Add a Source") {
        row("add:xtream", "Add Xtream Login") { navigator.push(Screen.AddXtream()) }
        row("add:m3u", "Add M3U or Channels DVR") { navigator.push(Screen.AddM3U()) }
    }
    SettingsSection("Channel Filters") {
        val filter = model.channelFilter
        row("adult", "Hide Adult Channels", "Adult folders and channels, in every source", onOff(filter.hideAdult)) {
            fun flip() {
                model.changeChannelFilter(filter.copy(hideAdult = !filter.hideAdult))
                say(if (filter.hideAdult) "Adult channels will show." else "Adult channels are hidden.")
            }
            // Hiding them is always free; showing them takes the PIN.
            if (filter.hideAdult && model.hasPin) navigator.askPin(model, "PIN to show adult channels") { flip() } else flip()
        }
        row("pin", "PIN Lock", "Asks before adult channels are shown", if (model.hasPin) "Change" else "Off") {
            if (model.hasPin) {
                navigator.askPin(model, "Your current PIN") { navigator.push(Screen.EnterText(newPinEntry(model, say))) }
            } else {
                navigator.push(Screen.EnterText(newPinEntry(model, say)))
            }
        }
        val englishOnly = filter.keepCountries != null
        row("english", "English-Language Folders Only", "Keeps US, UK, CA, AU, IE and NZ folders", onOff(englishOnly)) {
            model.changeChannelFilter(filter.copy(keepCountries = if (englishOnly) null else ChannelFilter.ENGLISH))
            say(if (englishOnly) "Showing folders from every country." else "Showing English-language folders only.")
        }
    }
}

/** What the refresh while closed does, and when it last did. */
@Composable
private fun refreshSummary(context: Context, every: RefreshEvery): String {
    if (every == RefreshEvery.OFF) return "Xtream channels, movies and shows update only while Couchside is open"
    val last = remember { RefreshJob.lastFinished(context) }
        ?.atZone(ZoneId.systemDefault())
        ?.format(DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US))
    val time = if (every == RefreshEvery.OVERNIGHT) " around 4 AM" else ""
    return "Updates Xtream channels, movies and shows$time · ${last?.let { "last done $it" } ?: "not run yet"}"
}

@Composable
private fun PlaybackSettings(model: AppModel, fantasy: FantasyModel?, focus: FocusMemory, say: (String) -> Unit) {
    var preferHls by remember { mutableStateOf(model.trackPreferences.preferHls) }
    var preferSoftware by remember { mutableStateOf(model.trackPreferences.preferSoftwareDecoders) }

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    SettingsSection("Video") {
        row(
            "hardware",
            "Hardware Decoding",
            if (preferSoftware) "Off: FFmpeg decodes in software" else "FFmpeg is the fallback",
            onOff(!preferSoftware),
        ) {
            preferSoftware = !preferSoftware
            model.trackPreferences.preferSoftwareDecoders = preferSoftware
        }
        row("hls", "Prefer HLS", "Otherwise MPEG-TS; each falls back to the other", onOff(preferHls)) {
            preferHls = !preferHls
            model.preferHls(preferHls)
        }
        row("picture", "Picture Size", "For video that doesn't fill the screen", model.pictureSize.label) {
            model.changePictureSize(model.pictureSize.next())
        }
        row(
            "frame-rate",
            "Match Frame Rate",
            "Smoother motion. The screen blinks when it switches",
            model.frameRateMatching.label,
        ) { model.changeFrameRateMatching(model.frameRateMatching.next()) }
        row("buffer", "Live Buffer", model.bufferProfile.summary + " · from the next channel", model.bufferProfile.label) {
            val next = model.bufferProfile.next()
            model.changeBufferProfile(next)
            say("Live buffer set to ${next.label}.")
        }
    }
    SettingsSection("Small Window") {
        row("pip", "Picture in Picture", "Keeps your channel playing in a small window while you browse", onOff(model.pipEnabled)) {
            model.changePipEnabled(!model.pipEnabled)
        }
        row("replay-pip", "Live Window in Replays", "Keeps the game live in the corner during an instant replay. Needs a provider that allows two streams", onOff(model.replayPip)) {
            model.changeReplayPip(!model.replayPip)
        }
    }
    PlaybackDiagnostics(focus, say)
    SettingsSection("Game Streams") {
        if (!IPTV_ONLY && fantasy != null) {
            row("guardian", "Stream Guardian", "Suggest another channel if a game stream stalls", fantasy.settings.streamGuardian.label) {
                fantasy.setStreamGuardian(fantasy.settings.streamGuardian.toggled())
            }
        }
    }
}

/** Explicit local export works on Shield even without a document picker. */
@Composable
private fun PlaybackDiagnostics(focus: FocusMemory, say: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(PlaybackCapture.enabled) }
    var busy by remember { mutableStateOf(false) }
    SettingsSection("Playback Diagnostics") {
        KeyedRow(
            focus, "capture", "Record Playback",
            "Measures new tunes on this TV. Turning off clears the in-memory history.", onOff(enabled),
        ) {
            enabled = !enabled
            PlaybackCapture.enable(enabled)
            say(if (enabled) "Recording new playback until turned off or the app exits." else "Recording stopped.")
        }
        KeyedRow(
            focus, "trace-summary", "Playback Summary",
            "Selections, pictures, stalls and failures in this recording", null,
        ) {
            val report = PlaybackCapture.snapshot()
            if (report == null) {
                say("Turn on Record Playback first.")
            } else {
                val totals = report.counts
                say(
                    "${totals[TraceEvent.SELECT]} selections · ${totals[TraceEvent.FIRST_FRAME]} pictures · " +
                        "${totals[TraceEvent.STALL]} stalls · ${totals[TraceEvent.FAILED]} failed · ${report.pending} pending",
                )
            }
        }
        KeyedRow(
            focus, "trace-export", "Save Playback Report",
            "Replaces playback-baseline.json in this app’s files. No addresses or titles.", null,
        ) {
            if (busy) return@KeyedRow
            val report = PlaybackCapture.snapshot()
            if (report == null) {
                say("Turn on Record Playback first.")
                return@KeyedRow
            }
            busy = true
            scope.launch {
                try {
                    val saved = withContext(Dispatchers.IO) {
                        val folder = context.getExternalFilesDir(null) ?: return@withContext false
                        val file = AtomicFile(File(folder, "playback-baseline.json"))
                        val bytes = report.json().toByteArray()
                        val stream = file.startWrite()
                        try {
                            stream.write(bytes)
                            file.finishWrite(stream)
                            true
                        } catch (error: IOException) {
                            file.failWrite(stream)
                            false
                        }
                    }
                    say(if (saved) "Saved playback-baseline.json on this TV." else "Couldn’t save the report.")
                } catch (_: IOException) {
                    say("Couldn’t write the report. Check available storage.")
                } finally {
                    busy = false
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings(model: AppModel, fantasy: FantasyModel?, navigator: Navigator, focus: FocusMemory) {
    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    if (!IPTV_ONLY && fantasy != null) {
        SettingsSection("Colors") {
            val team = NflTeamThemes.byCode(fantasy.settings.nflTeamTheme)
            row("team-colors", "Team Colors", value = team?.name ?: "Couchside Neon") { navigator.push(Screen.NflThemes) }
            row("league-colors", "Doo Doo & Chuckles Colors", "Gold and brown league look", onOff(fantasy.settings.leagueTheme)) {
                fantasy.setLeagueTheme(!fantasy.settings.leagueTheme)
            }
        }
    }
    SettingsSection("Posters") {
        row("poster-titles", "Titles Under Posters", "Off shows movies and shows as artwork alone", onOff(model.posterTitles)) {
            model.changePosterTitles(!model.posterTitles)
        }
    }
}

@Composable
private fun AppSettings(model: AppModel, navigator: Navigator, focus: FocusMemory, say: (String) -> Unit) {
    val context = LocalContext.current

    @Composable
    fun row(key: String, title: String, subtitle: String? = null, value: String? = null, onClick: () -> Unit) =
        KeyedRow(focus, key, title, subtitle, value, onClick)

    SettingsSection("Backup") {
        row("tv-backup", "Backup & Restore", "Save sources, favorites and settings, or put them back") {
            // The file holds the logins and the PIN, so it's behind the PIN.
            val open = { navigator.push(Screen.Backup) }
            if (model.hasPin) navigator.askPin(model, "PIN for backup and restore") { open() } else open()
        }
    }
    SettingsSection("Updates") {
        row("refresh", "Update While Closed", refreshSummary(context, model.refreshEvery), model.refreshEvery.label) {
            val every = model.refreshEvery.next()
            model.changeRefreshEvery(every)
            RefreshJob.plan(context, every)
        }
        row("update-status", "Update Status", "A small text in the corner while channels and titles update, then \"Up to date\"", onOff(model.updateStatusShown)) {
            model.changeUpdateStatusShown(!model.updateStatusShown)
        }
        row("caches", "Refresh Guide & Artwork", "Clears cached channel lists and guides") {
            model.clearCaches()
            say("Caches cleared. The guide and artwork load again as needed.")
        }
    }
    SettingsSection("Troubleshooting") {
        val crashes = (context.applicationContext as CouchsideApplication).crashes
        var crash by remember { mutableStateOf(crashes.last()) }
        var crashOpen by remember { mutableStateOf(false) }
        val last = crash
        row(
            "crash",
            "Last Crash",
            if (last == null) "Couchside hasn't closed by itself" else "${last.time(ZoneId.systemDefault())} · ${last.summary}",
        ) {
            if (last == null) say("Nothing to show: Couchside hasn't closed by itself since this was last cleared.") else crashOpen = true
        }
        if (crashOpen && last != null) {
            CrashNoteDialog(
                last,
                onClear = {
                    crashes.clear()
                    crash = null
                },
                onDismiss = { crashOpen = false },
            )
        }
    }
}

/** Why the app last closed by itself, to read out or photograph. Focus starts on Close. */
@Composable
private fun CrashNoteDialog(note: CrashNote, onClear: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val close = remember { FocusRequester() }
        Panel(Modifier.width(760.dp)) {
            Text("Couchside closed by itself", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Message("${note.time(ZoneId.systemDefault())} · version ${note.version} · ${note.thread}")
            for (cause in note.causes) Text(cause, color = Palette.text, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Column(Modifier.padding(vertical = 8.dp)) {
                for (frame in note.frames) Text(frame, color = Palette.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Message("This stays on the TV. A photo of it tells whoever fixes Couchside where to look.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Close", onClick = onDismiss, modifier = Modifier.focusRequester(close))
                ActionButton(
                    "Clear",
                    onClick = {
                        onDismiss()
                        onClear()
                    },
                )
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            try {
                close.requestFocus()
            } catch (e: IllegalStateException) {
                // Closed before it could take focus.
            }
        }
    }
}

/** Types the PIN, then runs [then] with that screen closed. */
internal fun Navigator.askPin(model: AppModel, title: String, then: () -> Unit) {
    var right = false
    push(
        Screen.EnterText(
            TextEntry(title, "", TextKind.PASSWORD, after = { if (right) then() }) {
                if (!model.checkPin(it)) throw EntryProblem("That's not the PIN.")
                right = true
            },
        ),
    )
}

private fun newPinEntry(model: AppModel, say: (String) -> Unit) =
    TextEntry("New PIN", "", TextKind.PASSWORD, hint = "4 to 8 digits. Leave empty to turn the lock off.") {
        when {
            it.isEmpty() -> {
                model.changePin(null)
                say("PIN lock is off.")
            }
            PinLock.isValid(it) -> {
                model.changePin(it)
                say("PIN set. Turn on Hide Adult Channels if it's off.")
            }
            else -> throw EntryProblem("Use 4 to 8 digits.")
        }
    }

private fun onOff(on: Boolean) = if (on) "On" else "Off"

private fun countOrNone(count: Int) = if (count == 0) "None" else "$count"

/** The icon and [title] on the left, and a scrolling column of rows on the right, over a soft color wash. */
@Composable
internal fun SettingsLayout(
    icon: String,
    title: String,
    note: String?,
    topSpace: Dp = 48.dp,
    /** The height the top bar covers, when this is the page under it. */
    barSpace: Dp = 0.dp,
    rows: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.width(360.dp).fillMaxHeight().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            LineIcon(icon, 46.dp, Color.White)
            Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (note != null) Text(note, color = Soft, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        BoxWithRows(topSpace, barSpace, rows)
    }
}

@Composable
private fun BoxWithRows(topSpace: Dp, barSpace: Dp, rows: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        Column(
            modifier = Modifier
                .width(540.dp)
                // Under the top bar the list starts below it: one long enough to scroll would
                // otherwise reach up behind the bar, and Down from the bar wouldn't find a row.
                .padding(top = barSpace)
                .verticalScroll(rememberScrollState())
                // Room around the rows for the focused one to grow into.
                .padding(start = 8.dp, end = 8.dp, top = topSpace - barSpace, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(17.dp),
        ) { rows() }
    }
}

@Composable
internal fun SettingsSection(label: String, rows: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            label.uppercase(),
            color = Soft,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            modifier = Modifier.padding(start = 12.dp),
        )
        rows()
    }
}

/** A rounded row, cream when the remote is on it, with what it's set to at the right edge. */
@Composable
internal fun SettingsRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        pressed = 0.99f,
    ) { focused ->
        val color = if (focused) Palette.ink else Color.White
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            if (icon != null) LineIcon(icon, 17.dp, color)
            Column(Modifier.weight(1f)) {
                Text(title, color = color, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, color = color.copy(alpha = 0.72f), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (value != null) {
                Text(
                    value,
                    color = color.copy(alpha = 0.78f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 230.dp),
                )
            }
            Text("›", color = color.copy(alpha = 0.7f), fontSize = 18.sp)
        }
    }
}

private fun tabSummary(model: AppModel): String {
    val hidden = HomePages.TABS.count { model.tabAvailable(it) && !model.tabShown(it) }
    val pages = model.profiles.active.pages.count { model.tabAvailable(it.tabName) }
    return listOfNotNull(
        if (hidden > 0) "$hidden hidden" else null,
        if (pages > 0) "$pages page${if (pages == 1) "" else "s"}" else null,
    ).joinToString(" · ").ifEmpty { "All tabs" }
}
