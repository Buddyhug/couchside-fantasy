package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.profile.ViewerProfile
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The tabs along the top. The guide is a screen of its own, with the same bar. */
enum class HomeTab(val label: String) {
    HOME("Home"),
    LIVE_TV("Live TV"),
    GUIDE("Guide"),
    MOVIES("Movies"),
    SHOWS("Shows"),
    SPORTS("Sports"),
    FANTASY("Fantasy"),

    /** Places for pages a profile adds (Colombia and the like); the label is the page's own. */
    CUSTOM_1("Page 1"),
    CUSTOM_2("Page 2"),
    CUSTOM_3("Page 3"),
    SETTINGS("Settings"),
    ;

    val isPage: Boolean get() = name.startsWith("CUSTOM_")

    /** What [FocusMemory] calls it. */
    val key: String get() = "tab:$name"

    companion object {
        const val SEARCH_KEY = "tab:search"

        /** Who's watching, at the left end of the bar. */
        const val PROFILE_KEY = "tab:profile"
        val KEYS: Set<String> = entries.mapTo(mutableSetOf(SEARCH_KEY, PROFILE_KEY)) { it.key }
    }
}

/** Who's watching, which [onProfile] changes, the tabs with [selected] lit, and the time with the matchup's score. */
@Composable
internal fun TopBar(
    selected: HomeTab,
    model: AppModel,
    fantasy: FantasyModel?,
    focus: FocusMemory,
    onSearch: () -> Unit,
    onTab: (HomeTab) -> Unit,
    onProfile: () -> Unit,
    modifier: Modifier = Modifier,
    /** Each pill's focus handle, for a screen that puts focus on the bar itself (Back). */
    requesters: Map<HomeTab, FocusRequester> = remember { HomeTab.entries.associateWith { FocusRequester() } },
) {
    val tabs = HomeTab.entries.filter { model.tabShown(it.name) || (it == selected && model.tabAvailable(it.name)) }
    val profile = remember { FocusRequester() }
    BarLayout(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 20.dp)
            // Coming up from a page lands on the tab that's showing, also from under who's watching.
            // Sideways never leaves a page for the bar.
            .focusProperties {
                onEnter = {
                    when (requestedFocusDirection) {
                        FocusDirection.Left, FocusDirection.Right -> cancelFocusChange()
                        else ->
                            // Back from "Who's watching?", which was opened from here.
                            if (!(focus.pending && focus.key == HomeTab.PROFILE_KEY)) requesters.getValue(selected).requestFocus()
                    }
                }
            }
            .focusGroup(),
    ) {
        Box {
            WhoIsWatching(
                model.profiles.active,
                model.viewerName,
                onProfile,
                Modifier
                    .focusRequester(profile)
                    .remembersFocus(focus, HomeTab.PROFILE_KEY)
                    .wrapsTo(requesters.getValue(tabs.last()), Key.DirectionLeft, FocusDirection.Left),
            )
        }
        Row(
            Modifier
                .background(Color(0x73121419), CircleShape)
                .padding(4.dp)
                // With pages switching on focus, landing on whichever tab is above would change the
                // page. Right from who's watching goes to the first one, which isn't a page, and Left
                // from there goes around to the last one.
                .focusProperties {
                    onEnter = {
                        when (requestedFocusDirection) {
                            FocusDirection.Left, FocusDirection.Right -> Unit
                            else -> requesters.getValue(selected).requestFocus()
                        }
                    }
                }
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Back to full screen, for what's in the small window or was left: the same as the Play key.
            LocalResumeWatching.current?.let { resume ->
                TabSurface(false, resume, Modifier.remembersFocus(focus, NOW_PLAYING_KEY)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(Palette.hot, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        // A profile's own pages take the room for the rest of it.
                        Text(if (tabs.any { it.isPage }) "Now" else "Now playing", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            TabIcon(SEARCH_ICON, selected = false, onSearch, Modifier.remembersFocus(focus, HomeTab.SEARCH_KEY))
            tabs.forEach { tab ->
                val place = Modifier
                    .focusRequester(requesters.getValue(tab))
                    .remembersFocus(focus, tab.key)
                    // Sliding across the bar shows each page at once, no OK needed.
                    .onFocusChanged { if (it.isFocused && tab != selected) onTab(tab) }
                    .then(if (tab == tabs.last()) Modifier.wrapsTo(profile, Key.DirectionRight, FocusDirection.Right) else Modifier)
                if (tab == HomeTab.SETTINGS) {
                    TabIcon(SETTINGS_ICON, tab == selected, { onTab(tab) }, place)
                } else {
                    TabChip(model.pageFor(tab.name)?.title ?: tab.label, tab == selected, { onTab(tab) }, place)
                }
            }
        }
        if (!IPTV_ONLY && fantasy != null) TimeAndMatchup(fantasy) else TimeAndScore(null)
    }
}

/**
 * One end of the bar: [key], which has nowhere further to go, goes around to [other], the other end.
 * Only on a new press: holding the key stops at the end, rather than running through the pages again and again.
 */
private fun Modifier.wrapsTo(other: FocusRequester, key: Key, direction: FocusDirection): Modifier = onKeyEvent { event ->
    if (event.key != key || event.type != KeyEventType.KeyDown) return@onKeyEvent false
    if (event.nativeKeyEvent.repeatCount == 0) other.requestFocus(direction)
    true
}

/** The least room for who's watching: Couchside's mark, with its padding. */
private val MARK_ROOM = 56.dp

/** The least room the clock is worth showing in. */
private val CLOCK_ROOM = 56.dp

/** What the greeting and the day with the time each need to be read whole. */
private val GREETING_ROOM = 90.dp
private val DAY_ROOM = 160.dp

/**
 * Who's watching, the tabs and the clock, with the tabs in the middle. Many pages, or Now playing beside
 * them, take room from both sides, but never the mark's: it's a button, so then the tabs move over and
 * the clock gives way.
 */
@Composable
private fun BarLayout(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (who, tabs, clock), constraints ->
        val width = constraints.maxWidth
        val bar = tabs.measure(Constraints())
        val side = ((width - bar.width) / 2).coerceAtLeast(MARK_ROOM.roundToPx())
        val start = who.measure(Constraints(maxWidth = side))
        val left = (width - side - bar.width).coerceAtLeast(0)
        val end = clock.measure(Constraints(maxWidth = left))
        val height = maxOf(start.height, bar.height, end.height)
        layout(width, height) {
            start.place(0, (height - start.height) / 2)
            bar.place(side, (height - bar.height) / 2)
            if (left >= CLOCK_ROOM.roundToPx()) end.place(width - end.width, (height - end.height) / 2)
        }
    }
}

private const val NOW_PLAYING_KEY = "tab:now-playing"

internal const val SEARCH_ICON = "M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13zM15.5 15.5L20 20"
private const val TV_ICON = "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM8 20.5h8"

/**
 * Couchside's mark, a TV with the live dot, with [profile]'s initial on its corner, and a greeting to
 * [name], or the app's name until there's one. OK opens "Who's watching?", as it says with the remote on it.
 */
@Composable
private fun WhoIsWatching(profile: ViewerProfile, name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val hour = rememberMinuteClock().value.atZone(ZoneId.systemDefault()).hour
    // Out by its own padding, so the mark stays in line with the page.
    FocusSurface(onClick, modifier.offset(x = (-6).dp), RoundedCornerShape(14.dp), Color.Transparent, grow = 1.04f, pressed = 0.98f) { focused ->
        Row(Modifier.padding(start = 6.dp, top = 4.dp, end = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Box(
                    Modifier.size(36.dp).background(Color(0xFF11211C), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(TV_ICON, 24.dp, Palette.text)
                    // On the middle of the TV's screen, which sits above the icon's middle.
                    Box(Modifier.offset(y = (-1).dp).size(6.dp).background(Palette.accent, CircleShape))
                }
                name.firstOrNull()?.let { initial ->
                    Box(
                        Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 4.dp).size(17.dp).background(avatarColor(profile), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(initial.uppercase(), color = Palette.ink, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
            // Many pages leave no room for words here: then only the mark, not a cut-off "Go…".
            BoxWithConstraints {
                if (maxWidth >= GREETING_ROOM) Column(Modifier.padding(start = 11.dp)) {
                    Text(
                        if (focused) {
                            "Switch profile"
                        } else {
                            when (hour) {
                                in 5..11 -> "Good morning"
                                in 12..16 -> "Good afternoon"
                                else -> "Good evening"
                            } + if (name.isEmpty()) "" else ","
                        },
                        color = RowInk.mute,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        name.ifEmpty { "Couchside" },
                        color = RowInk.text,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The time, and the followed team's matchup. The scores are read here, not at the top of the bar:
 * one arriving composes these two lines, and none of the tabs.
 */
@Composable
private fun TimeAndMatchup(fantasy: FantasyModel) {
    val state by fantasy.store.state.collectAsState()
    TimeAndScore(if (fantasy.paired) state.matchup else null)
}

/** The day and time, and under it this week's matchup once it's in. */
@Composable
private fun TimeAndScore(matchup: Matchup?, modifier: Modifier = Modifier) {
    val now = rememberMinuteClock().value
    val times = rememberTimeFormatter()
    Column(modifier, horizontalAlignment = Alignment.End) {
        // The time alone where the day doesn't fit beside it.
        BoxWithConstraints {
            Text(
                if (maxWidth >= DAY_ROOM) "${dayFormat.format(now.atZone(ZoneId.systemDefault()))} · ${times.format(now)}" else times.format(now),
                color = Palette.text,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        if (matchup != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(Palette.accent, CircleShape))
                Spacer(Modifier.width(5.dp))
                Text(
                    "${FantasyText.points(matchup.me.points)} – ${FantasyText.points(matchup.opp.points)} · ${matchup.winChance}% to win",
                    color = Palette.mute,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** A tab in the bar: cream with the remote on it, and a light pill while it's the one showing. */
@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TabSurface(selected, onClick, modifier) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

@Composable
private fun TabIcon(icon: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TabSurface(selected, onClick, modifier) {
        // The surface's content color turns dark with focus.
        LineIcon(icon, 17.dp, LocalContentColor.current, Modifier.padding(8.dp))
    }
}

@Composable
private fun TabSurface(selected: Boolean, onClick: () -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    FocusSurface(
        onClick,
        modifier,
        CircleShape,
        if (selected) Palette.selected else Color.Transparent,
        grow = 1.04f,
        pressed = 0.98f,
    ) { content() }
}
