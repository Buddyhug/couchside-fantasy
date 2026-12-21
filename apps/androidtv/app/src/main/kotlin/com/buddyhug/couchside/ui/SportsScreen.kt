package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.launch
import java.time.ZoneId

private val OPP = Color(0xFFFF8FA3)
private val SECTION = Color(0xFF9AA8BE)

/**
 * The Sports tab (step 4 of the Sports tab plan, design/ Sports tab mockup): every game today
 * in the leagues the bridge serves, ranked by what's at stake for the followed teams. The
 * games, their channels and the stakes all come from the core ([SportsBoard.view]); this
 * only lays them out and plays a game's channel.
 */
@Composable
fun SportsScreen(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    focus: FocusMemory,
    tabKey: String,
    onOpenSettings: () -> Unit,
) {
    val sports by fantasy.sports.state.collectAsState()
    val fantasyState by fantasy.store.state.collectAsState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<SportsRow?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }

    val cards = remember(fantasyState.games, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey) {
        FantasyGuide.cards(fantasyState.games.values, fantasyState.matchup, fantasyState.matches, fantasyState.teams, fantasyState.activeTeamKey)
    }
    val view = remember(sports, cards, fantasyState.matches, selected) {
        SportsBoard.view(sports, cards, fantasyState.matches, selected)
    }

    /** Plays [row]'s channel, [first] when given, with its other channels on the same source a press of up or down away. */
    fun watch(row: SportsRow, first: ChannelMatch? = null) {
        val ordered = listOfNotNull(first) + row.channels.filter { it != first }
        if (ordered.isEmpty()) {
            notice = "No channel on your sources shows ${SportsBoard.scoreLine(row.game)} yet."
            return
        }
        scope.launch {
            val found = ordered.mapNotNull { model.resolveMatch(it) }
            val (source, _) = found.firstOrNull() ?: run {
                notice = "Couldn't find ${row.bestChannel?.channelName ?: "its channel"} on your sources."
                return@launch
            }
            val channels: List<LiveChannel> = found.filter { it.first.id == source.id }.map { it.second }.distinctBy { it.id }
            notice = null
            navigator.push(Screen.Player(source.id, channels, 0, onChannel = {}))
        }
    }

    Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp, bottom = 24.dp)) {
        when {
            !fantasy.paired -> SportsEmpty(
                "Every game today, with your fantasy players first",
                "The Sports tab reads its games from your Couchside bridge. Pair this TV with it in Settings.",
                action = "Open Settings" to onOpenSettings,
                modifier = Modifier.remembersFocus(focus, tabKey),
            )
            sports.leagues.isEmpty() -> SportsEmpty(
                "Waiting for the bridge's scores",
                "They come in a few seconds after the bridge connects. An older bridge doesn't send them: update it to see the Sports tab.",
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp)) {
                    items(view.pills, key = { it.league ?: "all" }) { pill ->
                        val isOn = pill.league == selected
                        FocusSurface(
                            onClick = { selected = pill.league },
                            shape = RoundedCornerShape(999.dp),
                            color = if (isOn) Palette.accent.copy(alpha = 0.22f) else Palette.panel,
                            modifier = if (pill.league == null) Modifier.remembersFocus(focus, tabKey) else Modifier,
                        ) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(pill.label, fontSize = 14.sp, fontWeight = if (isOn) FontWeight.Bold else FontWeight.Medium, color = Palette.text)
                                Text("${pill.live}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (pill.live > 0) Palette.accent else Palette.mute)
                            }
                        }
                    }
                }
                if (view.stale.isNotEmpty()) {
                    Banner("Scores may be behind for ${view.stale.joinToString(", ")}: the bridge can't reach ESPN right now.")
                }
                notice?.let { Banner(it) }
                if (view.isEmpty) {
                    SportsEmpty("No games today", "Nothing is on or coming up in ${view.pills.firstOrNull { it.league == selected }?.label ?: "these leagues"} today.")
                } else {
                    Row(Modifier.weight(1.15f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.weight(1.3f)) {
                            view.spotlight?.let { Spotlight(it, zone, onWatch = { watch(it) }, onPick = { picking = it }) }
                        }
                        Panel("Live now", Modifier.weight(1f)) {
                            if (view.live.isEmpty()) {
                                item("none") { Text("Nothing else is on right now.", color = Palette.mute, fontSize = 13.sp) }
                            }
                            items(view.live, key = { it.key }) { row -> GameRow(row, zone, onWatch = { watch(row) }, onPick = { picking = row }) }
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Panel("Coming up", Modifier.weight(1.3f)) {
                            items(view.upcoming, key = { it.key }) { row -> GameRow(row, zone, onWatch = { watch(row) }, onPick = { picking = row }) }
                        }
                        Panel("Finals", Modifier.weight(1f)) {
                            items(view.finals, key = { it.key }) { row -> GameRow(row, zone, onWatch = { watch(row) }, onPick = { picking = row }) }
                        }
                    }
                }
            }
        }
    }

    picking?.let { row ->
        ChannelPicker(
            row,
            onPick = { match ->
                picking = null
                watch(row, match)
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun SportsEmpty(title: String, body: String, modifier: Modifier = Modifier, action: Pair<String, () -> Unit>? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Palette.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = Palette.mute, fontSize = 15.sp, modifier = Modifier.widthIn(max = 560.dp))
        if (action != null) ActionButton(action.first, action.second, modifier = modifier, primary = true)
    }
}

@Composable
private fun Banner(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.gold.copy(alpha = 0.12f))
            .border(1.dp, Palette.gold.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier, content: LazyListScope.() -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.panel.copy(alpha = 0.78f))
            .border(1.dp, Palette.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title.uppercase(), color = SECTION, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(2.dp), content = content)
    }
}

/** "2 YOURS", "1 OPP", "RED ZONE" tags. */
@Composable
private fun Tags(row: SportsRow) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (row.redZone) Tag("RED ZONE", Palette.hot)
        if (row.yours.isNotEmpty()) Tag("${row.yours.size} YOURS", Palette.accent)
        if (row.theirs.isNotEmpty()) Tag("${row.theirs.size} OPP", OPP)
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        color = Color(0xFF0A0D14),
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun Spotlight(row: SportsRow, zone: ZoneId, onWatch: () -> Unit, onPick: () -> Unit) {
    val game = row.game
    Column(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.panel.copy(alpha = 0.78f))
            .border(1.dp, if (row.redZone) Palette.hot.copy(alpha = 0.6f) else Palette.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (row.hasStakes) "SPOTLIGHT · MOST AT STAKE FOR YOU" else if (game.isOn) "SPOTLIGHT · ON NOW" else "SPOTLIGHT · UP NEXT"),
                color = SECTION, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f),
            )
            Tags(row)
        }
        TeamLine(row.leagueLabel, game.away.displayName.ifBlank { game.away.abbr }, game.away.rank, game.away.score, showScore = game.status != SportsStatus.Pre, strong = true)
        TeamLine("", "@ " + game.home.displayName.ifBlank { game.home.abbr }, game.home.rank, game.home.score, showScore = game.status != SportsStatus.Pre, strong = false)
        Text(SportsBoard.statusLine(game, zone), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (row.yours.isNotEmpty()) PlayersLine("Yours: ", row.yours.map { FantasyGuide.shortName(it.player.name) }, Palette.accent)
        if (row.theirs.isNotEmpty()) PlayersLine("Opponent: ", row.theirs.map { FantasyGuide.shortName(it.player.name) }, OPP)
        Text(
            row.bestChannel?.let { best ->
                val more = row.channels.size - 1
                "On ${best.channelName}" + if (more > 0) " · $more other channel${if (more == 1) "" else "s"}" else ""
            } ?: "No channel on your sources yet" + (game.broadcasts.firstOrNull()?.let { " · ESPN lists ${it.name}" } ?: ""),
            color = Palette.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("▶ Watch", onWatch, primary = true, enabled = row.channels.isNotEmpty())
            ActionButton("Pick channel", onPick, enabled = row.channels.isNotEmpty())
        }
    }
}

@Composable
private fun TeamLine(league: String, name: String, rank: Int?, score: Int, showScore: Boolean, strong: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(league, color = Palette.mute, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(52.dp), maxLines = 1)
        if (rank != null) Text("#$rank", color = Palette.mute, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(name, color = if (strong) Palette.text else Palette.mute, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (showScore) Text("$score", color = if (strong) Palette.text else Palette.mute, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun PlayersLine(prefix: String, names: List<String>, color: Color) {
    Text(
        prefix + names.joinToString(" · "),
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** One game: OK plays it, holding OK picks its channel. */
@Composable
private fun GameRow(row: SportsRow, zone: ZoneId, onWatch: () -> Unit, onPick: () -> Unit) {
    val game = row.game
    FocusSurface(onClick = onWatch, onLongClick = onPick, modifier = Modifier.fillMaxWidth()) { focused ->
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(row.leagueLabel.take(6), color = Palette.mute, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp), maxLines = 1)
            Column(Modifier.weight(1f)) {
                Text(SportsBoard.scoreLine(game), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val where = row.bestChannel?.channelName ?: if (game.isDone) null else "no channel found"
                Text(
                    listOfNotNull(SportsBoard.statusLine(game, zone).ifBlank { null }, where).joinToString(" · "),
                    color = Palette.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Tags(row)
            if (focused && row.channels.size > 1) Text("Hold OK: channels", color = Palette.dim, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ChannelPicker(row: SportsRow, onPick: (ChannelMatch) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(min = 360.dp, max = 520.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0E121A))
                .border(1.dp, Palette.line, RoundedCornerShape(18.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(SportsBoard.scoreLine(row.game), color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Pick a channel", color = Palette.mute, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            if (row.channels.isEmpty()) {
                Text("No channel on your sources shows this game.", color = Palette.mute, fontSize = 14.sp)
                ActionButton("Close", onDismiss)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(row.channels, key = { "${it.sourceId}:${it.channelId}" }) { match ->
                    ListRow(
                        title = match.channelName,
                        subtitle = listOfNotNull(
                            FantasyGuide.channelNumber(match.channelNumber)?.let { "Ch $it" },
                            if (match.confidence < 0.5) "from the network ESPN lists" else "in the guide",
                        ).joinToString(" · "),
                        onClick = { onPick(match) },
                    )
                }
            }
        }
    }
}
