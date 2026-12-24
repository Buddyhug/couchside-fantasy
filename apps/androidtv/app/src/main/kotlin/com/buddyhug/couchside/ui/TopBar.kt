package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Matchup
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
        val KEYS: Set<String> = entries.mapTo(mutableSetOf(SEARCH_KEY)) { it.key }
    }
}

/** Who's watching, the tabs with [selected] lit, and the time with the matchup's score. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TopBar(
    selected: HomeTab,
    model: AppModel,
    fantasy: FantasyModel,
    focus: FocusMemory,
    onSearch: () -> Unit,
    onTab: (HomeTab) -> Unit,
    modifier: Modifier = Modifier,
    /** Each pill's focus handle, for a screen that puts focus on the bar itself (Back). */
    requesters: Map<HomeTab, FocusRequester> = remember { HomeTab.entries.associateWith { FocusRequester() } },
) {
    val fantasyState by fantasy.store.state.collectAsState()
    Row(
        modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Greeting(model.viewerName, Modifier.weight(1f))
        Row(
            Modifier
                .background(Color(0x73121419), CircleShape)
                .padding(4.dp)
                // Coming up from a page lands on the tab that's showing. With pages switching on
                // focus, landing on whichever tab is above would change the page.
                .focusProperties { enter = { requesters.getValue(selected) } }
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
                        Text("Now playing", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            TabIcon(SEARCH_ICON, selected = false, onSearch, Modifier.remembersFocus(focus, HomeTab.SEARCH_KEY))
            HomeTab.entries.filter { model.tabShown(it.name) || it == selected }.forEach { tab ->
                val place = Modifier
                    .focusRequester(requesters.getValue(tab))
                    .remembersFocus(focus, tab.key)
                    // Sliding across the bar shows each page at once, no OK needed.
                    .onFocusChanged { if (it.isFocused && tab != selected) onTab(tab) }
                if (tab == HomeTab.SETTINGS) {
                    TabIcon(SETTINGS_ICON, tab == selected, { onTab(tab) }, place)
                } else {
                    TabChip(model.pageFor(tab.name)?.title ?: tab.label, tab == selected, { onTab(tab) }, place)
                }
            }
        }
        TimeAndScore(if (fantasy.paired) fantasyState.matchup else null, Modifier.weight(1f))
    }
}

private const val NOW_PLAYING_KEY = "tab:now-playing"

internal const val SEARCH_ICON = "M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13zM15.5 15.5L20 20"
private const val TV_ICON = "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM8 20.5h8"

/** Couchside's mark, a TV with the live dot, and a greeting to [name], or the app's name until there's one. */
@Composable
private fun Greeting(name: String, modifier: Modifier = Modifier) {
    val hour = rememberMinuteClock().value.atZone(ZoneId.systemDefault()).hour
    // Many pages in the bar leave no room for words here: then only the mark, not a cut-off "Go…".
    var roomy by remember { mutableStateOf(true) }
    val needed = with(LocalDensity.current) { GREETING_WIDTH.roundToPx() }
    Row(modifier.onSizeChanged { roomy = it.width >= needed }, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).background(Color(0xFF11211C), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(TV_ICON, 24.dp, Palette.text)
            // On the middle of the TV's screen, which sits above the icon's middle.
            Box(Modifier.offset(y = (-1).dp).size(6.dp).background(Palette.accent, CircleShape))
        }
        Spacer(Modifier.width(9.dp))
        if (roomy) Column {
            Text(
                when (hour) {
                    in 5..11 -> "Good morning"
                    in 12..16 -> "Good afternoon"
                    else -> "Good evening"
                } + if (name.isEmpty()) "" else ",",
                color = Palette.mute,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
            )
            Text(
                name.ifEmpty { "Couchside" },
                color = Palette.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The day and time, and under it this week's matchup once it's in. */
@Composable
private fun TimeAndScore(matchup: Matchup?, modifier: Modifier = Modifier) {
    val now = rememberMinuteClock().value
    val times = rememberTimeFormatter()
    // The time alone where the day doesn't fit beside it.
    var roomy by remember { mutableStateOf(true) }
    val needed = with(LocalDensity.current) { DAY_WIDTH.roundToPx() }
    Column(modifier.onSizeChanged { roomy = it.width >= needed }, horizontalAlignment = Alignment.End) {
        Text(
            if (roomy) "${dayFormat.format(now.atZone(ZoneId.systemDefault()))} · ${times.format(now)}" else times.format(now),
            color = Palette.text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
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

/** The least room the mark and the longest greeting need, and the day with the time. */
private val GREETING_WIDTH = 130.dp
private val DAY_WIDTH = 160.dp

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
