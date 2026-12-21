package com.buddyhug.couchside.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.OverlayLayout
import com.buddyhug.couchside.core.fantasy.StreamGuardianMode
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.overlay.FloatingIslandService
import kotlinx.coroutines.launch

enum class SettingsCategory(val icon: String, val label: String) {
    FANTASY("🏈", "Fantasy"),
    SOURCES("📡", "Sources & TV"),
    PLAYBACK("▶", "Playback"),
    APPEARANCE("🎨", "Appearance & App"),
}

enum class StartupDestination(val key: String, val label: String) {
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
            return entries.firstOrNull { it.key == saved } ?: LIVE_TV
        }

        fun save(context: Context, dest: StartupDestination) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STARTUP, dest.key).apply()
        }
    }
}

/**
 * Chillio-style compact 4-category Settings screen:
 * left frosted-glass sidebar (Fantasy, Sources & TV, Playback, Appearance & App)
 * and right grouped glass cards. All Fantasy setup lives cleanly here.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    initialCategory: SettingsCategory = SettingsCategory.FANTASY,
) {
    var category by remember(initialCategory) { mutableStateOf(initialCategory) }
    val state by fantasy.store.state.collectAsState()
    val settings = fantasy.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var startupDest by remember { mutableStateOf(StartupDestination.load(context)) }
    var preferHls by remember { mutableStateOf(model.trackPreferences.preferHls) }
    var preferSoftware by remember { mutableStateOf(model.trackPreferences.preferSoftwareDecoders) }
    var statusToast by remember { mutableStateOf<String?>(null) }
    var bridgeHealth by remember { mutableStateOf<String?>(null) }
    var testingHealth by remember { mutableStateOf(false) }

    LaunchedEffect(fantasy.paired) {
        if (fantasy.paired && fantasy.sleeperStatus == null) fantasy.refreshSleeper()
        if (fantasy.paired && fantasy.espnStatus == null) fantasy.refreshEspn()
    }

    Row(
        modifier = Modifier.fillMaxSize().padding(bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Left Chillio Sidebar (4 Compact Categories)
        Column(
            modifier = Modifier
                .width(280.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0x880E1420))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(20.dp))
                .padding(14.dp)
                .focusRestorer(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "SETTINGS",
                color = Palette.mute,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.6.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            SettingsCategory.entries.forEach { cat ->
                val selected = category == cat
                val badge = when (cat) {
                    SettingsCategory.FANTASY -> if (fantasy.paired) "${state.teams.size.coerceAtLeast(1)}" else null
                    SettingsCategory.SOURCES -> "${model.sources.size}"
                    else -> null
                }
                SettingsSidebarItem(
                    icon = cat.icon,
                    label = cat.label,
                    badge = badge,
                    selected = selected,
                    onClick = { category = cat },
                )
            }
            Spacer(Modifier.weight(1f))
            val linkText = when (state.link) {
                BridgeLink.Live -> "● Bridge Connected"
                BridgeLink.Connecting -> "○ Connecting…"
                is BridgeLink.Retrying -> "○ Reconnecting…"
                else -> "○ Bridge Not Paired"
            }
            Text(
                linkText,
                color = if (state.link == BridgeLink.Live) Palette.accent else Palette.mute,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        // Right Compact Category Panel
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            statusToast?.let { msg ->
                item("toast") {
                    Text(
                        msg,
                        color = Palette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.accent.copy(alpha = 0.14f))
                            .border(1.dp, Palette.accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            when (category) {
                SettingsCategory.FANTASY -> {
                    item("fantasy-header") {
                        SettingsSectionHeader(
                            title = "Fantasy Setup",
                            subtitle = "Bridge pairing, Yahoo/ESPN/Sleeper leagues, Sunday Game Day Mode, and overlay controls.",
                        )
                    }
                    item("fantasy-grid") {
                        val gameDayOn = settings.spoilerShield && settings.autoFollow
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            // Left Column: Bridge & Accounts
                            SettingsGroup("BRIDGE & ACCOUNTS") {
                                SettingsActionRow(
                                    title = "Bridge Address",
                                    subtitle = settings.address ?: "Not set",
                                    trailing = "Edit",
                                    onClick = {
                                        navigator.push(
                                            Screen.EnterText(
                                                TextEntry("Your bridge's address", settings.address.orEmpty(), TextKind.ADDRESS, hint = "http://192.168.1.20:8787") {
                                                    if (!fantasy.setAddress(it)) throw EntryProblem("Enter a valid http:// or https:// address.")
                                                },
                                            ),
                                        )
                                    },
                                )
                                if (settings.address != null) {
                                    SettingsActionRow(
                                        title = "Fallback Address (optional)",
                                        subtitle = (settings.fallbackAddress ?: "Not set") +
                                            if (fantasy.onFallback) " · in use now" else "",
                                        trailing = "Edit",
                                        onClick = {
                                            navigator.push(
                                                Screen.EnterText(
                                                    TextEntry("Fallback address, tried when the first can't be reached", settings.fallbackAddress.orEmpty(), TextKind.ADDRESS, hint = "https://your-pc.your-tailnet.ts.net") {
                                                        if (!fantasy.setFallbackAddress(it)) throw EntryProblem("Enter a valid http:// or https:// address.")
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                }
                                if (fantasy.bridge != null) {
                                    SettingsActionRow(
                                        title = if (fantasy.paired) "Pair Again" else "Pair This TV",
                                        subtitle = "Scan QR with phone to link Yahoo / Bridge",
                                        trailing = "QR",
                                        onClick = { navigator.push(Screen.Pair) },
                                    )
                                }
                                if (fantasy.paired) {
                                    SettingsActionRow(
                                        title = "Leagues & Teams",
                                        subtitle = state.matchup?.leagueName?.ifBlank { null } ?: "${state.teams.size} followed",
                                        trailing = "Manage",
                                        onClick = { navigator.push(Screen.Leagues) },
                                    )
                                    SettingsActionRow(
                                        title = "Overlay Layout",
                                        subtitle = if (settings.layout == OverlayLayout.SideBySide) "Side-by-Side" else "Floating Overlay",
                                        trailing = "Switch",
                                        onClick = {
                                            val next = if (settings.layout == OverlayLayout.Overlay) OverlayLayout.SideBySide else OverlayLayout.Overlay
                                            fantasy.setLayout(next)
                                        },
                                    )
                                    SettingsActionRow(
                                        title = "Cloud Backup",
                                        subtitle = "Save or restore settings to your bridge",
                                        trailing = "Save",
                                        onClick = {
                                            scope.launch {
                                                val ok = fantasy.savePreferencesToCloud()
                                                statusToast = if (ok) "Settings backed up to bridge." else "Backup failed — check bridge connection."
                                            }
                                        },
                                    )
                                    SettingsActionRow(
                                        title = "Forget TV Sign-in",
                                        subtitle = "Unpair this Shield from the bridge",
                                        trailing = "Unpair",
                                        onClick = {
                                            fantasy.unpair()
                                            statusToast = "Unpaired from bridge."
                                        },
                                    )
                                }
                            }

                            // Right Column: Sunday Game Day Mode & Protection
                            SettingsGroup("GAME DAY & PROTECTION") {
                                SettingsToggleRow(
                                    title = "🏈 Sunday Game Day Mode",
                                    subtitle = "Master switch: Spoiler Shield + Red-Zone Auto-Follow",
                                    checked = gameDayOn,
                                    onToggle = { fantasy.setGameDayMode(!gameDayOn) },
                                )
                                SettingsToggleRow(
                                    title = "Universal Spoiler Shield",
                                    subtitle = "Holds scores & chat behind stream delay",
                                    checked = settings.spoilerShield,
                                    onToggle = { fantasy.setSpoilerShield(!settings.spoilerShield) },
                                )
                                SettingsActionRow(
                                    title = "Hidden teams (spoiler mode)",
                                    subtitle = if (fantasy.hiddenSportsKeys.isEmpty()) {
                                        "None. Pick a game's OK menu → Hide scores. Your own players' points still show."
                                    } else {
                                        fantasy.hiddenSportsKeys.sorted().joinToString(", ") { SportsFollows.label(it) } + " · scores, plays and alerts hidden"
                                    },
                                    trailing = if (fantasy.hiddenSportsKeys.isEmpty()) "Off" else "Clear",
                                    onClick = { fantasy.clearHiddenTeams() },
                                )
                                SettingsActionRow(
                                    title = "Followed teams (Sports tab)",
                                    subtitle = if (settings.followedTeams.isEmpty()) {
                                        "None. Hold OK on a game in the Sports tab → Follow."
                                    } else {
                                        settings.followedTeams.sorted().joinToString(", ") { SportsFollows.label(it) } + " · first on the tab, and a toast when they start"
                                    },
                                    trailing = if (settings.followedTeams.isEmpty()) "Off" else "Clear",
                                    onClick = { fantasy.clearFollowedTeams() },
                                )
                                SettingsActionRow(
                                    title = "Kickoff reminders",
                                    subtitle = if (settings.remindTeams.isEmpty()) {
                                        "None. Open a game's OK menu → Remind me when its teams' games start."
                                    } else {
                                        settings.remindTeams.sorted().joinToString(", ") + " · a Watch toast at kickoff"
                                    },
                                    trailing = if (settings.remindTeams.isEmpty()) "Off" else "Clear",
                                    onClick = { fantasy.clearRemindTeams() },
                                )
                                SettingsToggleRow(
                                    title = "Catch-up toast",
                                    subtitle = "Key plays so far when you tune to a game that's already on",
                                    checked = settings.catchUp,
                                    onToggle = { fantasy.setCatchUp(!settings.catchUp) },
                                )
                                SettingsActionRow(
                                    title = "Score bar while watching",
                                    subtitle = "The score of the game on screen, in any league",
                                    trailing = settings.scoreBar.label,
                                    onClick = { fantasy.cycleScoreBar() },
                                )
                                SettingsToggleRow(
                                    title = "Pre-game lines",
                                    subtitle = "Spread and over/under on games that haven't started",
                                    checked = settings.showLines,
                                    onToggle = { fantasy.setShowLines(!settings.showLines) },
                                )
                                SettingsToggleRow(
                                    title = "Red-Zone Auto-Follow",
                                    subtitle = "Auto-tune drives featuring your starters",
                                    checked = settings.autoFollow,
                                    onToggle = { fantasy.setAutoFollow(!settings.autoFollow) },
                                )
                                SettingsToggleRow(
                                    title = "Cycle Live Teams (10s)",
                                    subtitle = "Rotate floating island across live matchups",
                                    checked = settings.cycleTeams,
                                    onToggle = { fantasy.setCycleTeams(!settings.cycleTeams) },
                                )
                                SettingsToggleRow(
                                    title = "Mini-Island Over Other Apps",
                                    subtitle = "Float score pill over YouTube TV / Prime",
                                    checked = settings.floatingIslandOverApps,
                                    onToggle = {
                                        val next = !settings.floatingIslandOverApps
                                        if (next && !FloatingIslandService.canDrawOverlays(context)) {
                                            try {
                                                context.startActivity(FloatingIslandService.permissionIntent(context))
                                                statusToast = "Grant 'Display over other apps' in Shield settings, then toggle again."
                                            } catch (_: Exception) {
                                                statusToast = "Grant overlay permission in Shield Settings → Apps → Special app access."
                                            }
                                        } else {
                                            fantasy.setFloatingIslandOverApps(next)
                                            if (!next) FloatingIslandService.stop(context)
                                        }
                                    },
                                )
                                SettingsToggleRow(
                                    title = "Family Chat Filter",
                                    subtitle = "Mask profanity in Trash Talk bubbles",
                                    checked = settings.swearFilter,
                                    onToggle = { fantasy.setSwearFilter(!settings.swearFilter) },
                                )
                            }

                            SettingsGroup("SPORTS TAB LEAGUES") {
                                val picked = SportsLeagueChoices.picked(settings.sportsLeagues)
                                SportsLeagueChoices.all.forEach { choice ->
                                    val on = choice.id in picked
                                    SettingsToggleRow(
                                        title = choice.label,
                                        subtitle = if (on) "Shown on the Sports tab with the NFL" else "Not shown",
                                        checked = on,
                                        onToggle = { fantasy.toggleSportsLeague(choice.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                SettingsCategory.SOURCES -> {
                    item("sources-header") {
                        SettingsSectionHeader(
                            title = "Sources & TV Guide",
                            subtitle = "Manage IPTV logins, M3U playlists, hidden folders, and your startup screen.",
                        )
                    }
                    item("sources-grid") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            SettingsGroup("CONNECTED SOURCES") {
                                model.sources.forEach { src ->
                                    SettingsActionRow(
                                        title = src.label,
                                        subtitle = when (src.kind) {
                                            SourceKind.XTREAM -> "Xtream Codes · Live, Movies & Shows"
                                            SourceKind.M3U -> "M3U Playlist & XMLTV"
                                            SourceKind.APP -> "App Source"
                                        },
                                        trailing = "Edit",
                                        onClick = { navigator.push(Screen.SourceDetail(src.id)) },
                                    )
                                }
                                SettingsActionRow(
                                    title = "+ Add Xtream Login",
                                    subtitle = "Connect IPTV portal URL, username & password",
                                    trailing = "Add",
                                    onClick = { navigator.push(Screen.AddXtream()) },
                                )
                                SettingsActionRow(
                                    title = "+ Add M3U / Channels DVR",
                                    subtitle = "Add an M3U playlist with XMLTV guide",
                                    trailing = "Add",
                                    onClick = { navigator.push(Screen.AddM3U()) },
                                )
                            }

                            SettingsGroup("CHANNEL FILTERS") {
                                val filter = model.channelFilter
                                SettingsToggleRow(
                                    title = "Hide Adult Channels",
                                    subtitle = "Leaves out XXX / adult folders and channels in every source",
                                    checked = filter.hideAdult,
                                    onToggle = {
                                        model.changeChannelFilter(filter.copy(hideAdult = !filter.hideAdult))
                                        statusToast = if (filter.hideAdult) "Adult channels will show." else "Adult channels are hidden."
                                    },
                                )
                                SettingsToggleRow(
                                    title = "English-Language Folders Only",
                                    subtitle = "Hides folders marked for other countries, like \"FR |\" or \"[DE]\"; keeps US, UK, CA, AU, IE, NZ",
                                    checked = filter.keepCountries != null,
                                    onToggle = {
                                        val englishOnly = filter.keepCountries == null
                                        model.changeChannelFilter(filter.copy(keepCountries = if (englishOnly) ChannelFilter.ENGLISH else null))
                                        statusToast = if (englishOnly) "Showing English-language folders only." else "Showing folders from every country."
                                    },
                                )
                            }

                            SettingsGroup("STARTUP & GUIDE") {
                                SettingsActionRow(
                                    title = "Startup Screen",
                                    subtitle = "Opens when Couchside launches",
                                    trailing = startupDest.label,
                                    onClick = {
                                        val list = StartupDestination.entries
                                        val next = list[(list.indexOf(startupDest) + 1) % list.size]
                                        startupDest = next
                                        StartupDestination.save(context, next)
                                        statusToast = "Startup screen set to ${next.label}."
                                    },
                                )
                                SettingsActionRow(
                                    title = "Full-Screen 3h TV Guide",
                                    subtitle = "Press Left at start of guide to unhide Categories",
                                    trailing = "Active",
                                    onClick = {},
                                )
                                SettingsActionRow(
                                    title = "TV Insights & Actor Search",
                                    subtitle = "Cast portraits & filmography via TVMaze + Wikipedia",
                                    trailing = "Active",
                                    onClick = {},
                                )
                            }
                        }
                    }
                }

                SettingsCategory.PLAYBACK -> {
                    item("playback-header") {
                        SettingsSectionHeader(
                            title = "Playback & Codecs",
                            subtitle = "Tuned for NVIDIA Shield hardware decoding with FFmpeg software fallback.",
                        )
                    }
                    item("playback-list") {
                        SettingsGroup(null) {
                            SettingsToggleRow(
                                title = "Hardware + FFmpeg Fallback",
                                subtitle = if (preferSoftware) "Currently forcing FFmpeg software decoders" else "NVIDIA Shield hardware first, FFmpeg fallback for MP2/AC-3/DTS",
                                checked = !preferSoftware,
                                onToggle = {
                                    preferSoftware = !preferSoftware
                                    model.trackPreferences.preferSoftwareDecoders = preferSoftware
                                },
                            )
                            SettingsToggleRow(
                                title = "Prefer HLS over MPEG-TS",
                                subtitle = "Default MPEG-TS with automatic bidirectional HLS failover",
                                checked = preferHls,
                                onToggle = {
                                    preferHls = !preferHls
                                    model.trackPreferences.preferHls = preferHls
                                },
                            )
                            SettingsActionRow(
                                title = "Live Buffer",
                                subtitle = model.bufferProfile.summary + " · applies to the next channel",
                                trailing = model.bufferProfile.label,
                                onClick = {
                                    val next = model.bufferProfile.next()
                                    model.changeBufferProfile(next)
                                    statusToast = "Live buffer set to ${next.label}."
                                },
                            )
                            SettingsActionRow(
                                title = "Stream Guardian Failover",
                                subtitle = "Switch to a healthy backup channel if a game stream stalls",
                                trailing = settings.streamGuardian.label,
                                onClick = {
                                    val next = when (settings.streamGuardian) {
                                        StreamGuardianMode.Prompt -> StreamGuardianMode.Auto
                                        StreamGuardianMode.Auto -> StreamGuardianMode.Off
                                        StreamGuardianMode.Off -> StreamGuardianMode.Prompt
                                    }
                                    fantasy.setStreamGuardian(next)
                                },
                            )
                        }
                    }
                }

                SettingsCategory.APPEARANCE -> {
                    item("appearance-header") {
                        SettingsSectionHeader(
                            title = "Appearance & Diagnostics",
                            subtitle = "32 NFL team color palettes, league look, bridge health test, and cache tools.",
                        )
                    }
                    item("appearance-themes") {
                        SettingsGroup("THEMES") {
                            val activeTeam = NflTeamThemes.byCode(settings.nflTeamTheme)
                            SettingsActionRow(
                                title = "NFL 32-Team Themes",
                                subtitle = activeTeam?.name ?: "Couchside Neon (Default)",
                                trailing = "Pick",
                                onClick = { navigator.push(Screen.NflThemes) },
                            )
                            SettingsToggleRow(
                                title = "💩😂 Doo Doo & Chuckles",
                                subtitle = "Gold & brown league color look",
                                checked = settings.leagueTheme,
                                onToggle = { fantasy.setLeagueTheme(!settings.leagueTheme) },
                            )
                        }
                    }
                    item("appearance-tools") {
                        SettingsGroup("HEALTH & CACHE TOOLS") {
                            SettingsActionRow(
                                title = if (testingHealth) "Testing Bridge Connection…" else "Test Bridge Connection",
                                subtitle = bridgeHealth ?: "Check Tailscale reachability & response latency",
                                trailing = "Test",
                                onClick = {
                                    if (!testingHealth) {
                                        testingHealth = true
                                        scope.launch {
                                            bridgeHealth = fantasy.testBridgeHealth()
                                            testingHealth = false
                                        }
                                    }
                                },
                            )
                            SettingsActionRow(
                                title = "Refresh EPG & Artwork Cache",
                                subtitle = "Clears cached channel lists, guides, and VOD metadata",
                                trailing = "Clear",
                                onClick = {
                                    model.clearCaches()
                                    statusToast = "Caches cleared — fresh EPG & VOD data will load automatically."
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
        Text(subtitle, color = Palette.mute, fontSize = 14.sp)
    }
}

/** A Chillio/AnyTV-style group: small caps label, then rows in one rounded card split by hairlines. */
@Composable
private fun SettingsGroup(label: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null) SettingsGroupLabel(label)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x22FFFFFF)),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) { content() }
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text,
        color = Color(0xFF8C9AB0),
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 4.dp, top = 2.dp),
    )
}

@Composable
private fun SettingsSidebarItem(
    icon: String,
    label: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        focused -> Color.White
        selected -> Palette.accent.copy(alpha = 0.2f)
        else -> Color.Transparent
    }
    val fg = when {
        focused -> Color(0xFF080B10)
        selected -> Palette.accent
        else -> Color(0xE0FFFFFF)
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = fg,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF080B10),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF080B10),
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.02f, pressedScale = 0.99f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) Palette.accent.copy(alpha = 0.45f) else Color.Transparent), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent), shape = shape),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(icon, fontSize = 18.sp)
                Text(label, color = fg, fontSize = 16.sp, fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium)
            }
            if (badge != null) {
                Text(
                    badge,
                    color = if (focused) Color(0xFF080B10) else Palette.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    trailing: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RectangleShape
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF111826),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF1E293B),
            focusedContentColor = Color.White,
            pressedContainerColor = Color(0xFF1E293B),
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.99f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.dp, Color.Transparent), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent), shape = shape),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Palette.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                trailing,
                color = if (focused) Color.White else Palette.mute,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            Text("›", color = if (focused) Palette.accent else Palette.dim, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RectangleShape
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF111826),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF1E293B),
            focusedContentColor = Color.White,
            pressedContainerColor = Color(0xFF1E293B),
            pressedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1f, pressedScale = 0.99f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.dp, Color.Transparent), shape = shape),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent), shape = shape),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = Palette.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                modifier = Modifier
                    .width(50.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (checked) Palette.accent else Color(0x33FFFFFF))
                    .padding(3.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
    }
}
