package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How long the remote rests on a tab before its page shows. */
internal const val TAB_REST_MS = 300L

/** The tabs along the top. The guide is a screen of its own, with the same bar. */
enum class HomeTab(val label: String) {
    HOME("Home"),
    LIVE_TV("Live TV"),
    GUIDE("Guide"),
    MOVIES("Movies"),
    SHOWS("Shows"),
    SPORTS("Sports"),
    FANTASY("Fantasy"),
    SETTINGS("Settings"),
    ;

    /**
     * Whether resting the remote on it shows it. The guide is a screen of its own, so it
     * waits for OK: sliding past it shouldn't open it.
     */
    val switchesOnRest: Boolean get() = this != GUIDE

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
) {
    val fantasyState by fantasy.store.state.collectAsState()
    val requesters = remember { HomeTab.entries.associateWith { FocusRequester() } }
    // Sliding across the bar shows each page once the remote rests on it, no OK needed.
    var resting by remember { mutableStateOf<HomeTab?>(null) }
    LaunchedEffect(resting, selected) {
        val tab = resting ?: return@LaunchedEffect
        if (tab == selected || !tab.switchesOnRest) return@LaunchedEffect
        delay(TAB_REST_MS)
        onTab(tab)
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Greeting(model.viewerName, Modifier.weight(1f))
        Row(
            Modifier
                .clip(CircleShape)
                .background(Color(0x73121419))
                .padding(4.dp)
                .focusRestorer(requesters.getValue(selected)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Back to full screen, for what's in the small window or was left: the same as the Play key.
            LocalResumeWatching.current?.let { resume ->
                TabSurface(false, resume, Modifier.remembersFocus(focus, NOW_PLAYING_KEY)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.hot))
                        Spacer(Modifier.width(6.dp))
                        Text("Now playing", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
            TabIcon(SEARCH_ICON, selected = false, onSearch, Modifier.remembersFocus(focus, HomeTab.SEARCH_KEY))
            HomeTab.entries.forEach { tab ->
                val place = Modifier
                    .focusRequester(requesters.getValue(tab))
                    .remembersFocus(focus, tab.key)
                    .onFocusChanged {
                        if (it.isFocused) resting = tab else if (resting == tab) resting = null
                    }
                if (tab == HomeTab.SETTINGS) {
                    TabIcon(SETTINGS_ICON, tab == selected, { onTab(tab) }, place)
                } else {
                    TabChip(tab.label, tab == selected, { onTab(tab) }, place)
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
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF11211C)),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(TV_ICON, 24.dp, Palette.text)
            // On the middle of the TV's screen, which sits above the icon's middle.
            Box(Modifier.offset(y = (-1).dp).size(6.dp).clip(CircleShape).background(Palette.accent))
        }
        Spacer(Modifier.width(9.dp))
        Column {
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
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(
            "${dayFormat.format(now.atZone(ZoneId.systemDefault()))} · ${times.format(now)}",
            color = Palette.text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (matchup != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.accent))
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
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Palette.selected else Color.Transparent,
            contentColor = Palette.text,
            focusedContainerColor = Palette.cream,
            focusedContentColor = Palette.ink,
            pressedContainerColor = Palette.cream,
            pressedContentColor = Palette.ink,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.04f, pressedScale = 0.98f),
        content = content,
    )
}
