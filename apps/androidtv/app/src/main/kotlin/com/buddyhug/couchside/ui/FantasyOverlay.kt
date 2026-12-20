package com.buddyhug.couchside.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.ChatKind
import com.buddyhug.couchside.core.fantasy.ChatMessage
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.Lineup
import com.buddyhug.couchside.core.fantasy.LiveRecap
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MondayRecap
import com.buddyhug.couchside.core.fantasy.OverlayAlert
import com.buddyhug.couchside.core.fantasy.PointsChange
import com.buddyhug.couchside.core.fantasy.Presence
import com.buddyhug.couchside.core.fantasy.RecapOutcome
import com.buddyhug.couchside.core.fantasy.RootingCall
import com.buddyhug.couchside.core.fantasy.RootingRadar
import com.buddyhug.couchside.core.fantasy.SpoilerShield
import com.buddyhug.couchside.core.fantasy.Standing
import com.buddyhug.couchside.core.fantasy.Tag
import com.buddyhug.couchside.core.fantasy.TeamSwitcher
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The fantasy overlay's pieces, drawn as the mockup has them (design/mockup.html),
// in its 1920 × 1080 units ([OverlayUnits]). Every view reads its colors from
// [LocalFantasyColors], so the league's look changes colors only: nothing moves.
// League, team and player names are shown as plain text.

/** The overlay's colors: the mockup's CSS variables, in the standard look or the league's. */
@Immutable
data class FantasyColors(
    /** Studio canvas behind Side-by-side mode. */
    val backdrop: Color,
    val panel: Color,
    val line: Color,
    val text: Color,
    val mute: Color,
    val dim: Color,
    val accent: Color,
    val accent2: Color,
    val hot: Color,
    val opp: Color,
    /** The win-chance bar's track: the opponent's share. */
    val oppTrack: Color,
    val island: Color,
    val islandEdge: Color,
    val chip: Color,
    /** Your side and your opponent's carry 😂 and 💩. */
    val marks: Boolean,
) {
    companion object {
        val Standard = FantasyColors(
            backdrop = Color(0xFF070A10),
            panel = Color(0xD90E131D),
            line = Color(0x1FFFFFFF),
            text = Color(0xFFEEF2F7),
            mute = Color(0xFF8A95A8),
            dim = Color(0xFF5B6577),
            accent = Color(0xFF3CF0A0),
            accent2 = Color(0xFF4AA8FF),
            hot = Color(0xFFFF4D6D),
            opp = Color(0xFFFF8FA3),
            oppTrack = Color(0x59FF4D6D),
            island = Color(0xE006080C),
            islandEdge = Color(0x1FFFFFFF),
            chip = Color(0x12FFFFFF),
            marks = false,
        )

        /** Doo Doo & Chuckles: gold for you, brown for your opponent, on dark chocolate glass. The red zone stays red. */
        val League = FantasyColors(
            backdrop = Color(0xFF120B07),
            panel = Color(0xDE20150D),
            line = Color(0x26FFE2BA),
            text = Color(0xFFFFF6E6),
            mute = Color(0xFFC9AE92),
            dim = Color(0xFF8D7462),
            accent = Color(0xFFFFC93C),
            accent2 = Color(0xFFFF9F45),
            hot = Color(0xFFFF4D6D),
            opp = Color(0xFFC98B5C),
            oppTrack = Color(0x59C98B5C),
            island = Color(0xE6180F09),
            islandEdge = Color(0x26FFE2BA),
            chip = Color(0x14FFE2BA),
            marks = true,
        )
    }
}

/** The mockup's units (a 1920-wide screen) on this one. */
@Immutable
class OverlayUnits(private val perUnit: Float) {
    fun dp(value: Float): Dp = (value * perUnit).dp

    fun sp(value: Float): TextUnit = (value * perUnit).sp

    /** Design units from pixels on this screen. */
    fun fromPx(px: Int, density: Float): Float = px / density / perUnit
}

val LocalFantasyColors = staticCompositionLocalOf { FantasyColors.Standard }
val LocalOverlayUnits = staticCompositionLocalOf { OverlayUnits(0.5f) }

private val feedTime = DateTimeFormatter.ofPattern("h:mm", Locale.US)

/** A blinking status dot: playing, in the red zone, yet to play, or done. */
@Composable
private fun StatusDot(standing: Standing, size: Float = 7f) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val color = when (standing) {
        Standing.Playing -> c.accent
        Standing.RedZone -> c.hot
        Standing.Yet -> c.dim
        Standing.Done -> c.mute
    }
    val blinking = standing == Standing.Playing || standing == Standing.RedZone
    val dot = Modifier.size(u.dp(size))
    if (blinking) {
        val pulse = rememberInfiniteTransition(label = "dot")
        val alpha = pulse.animateFloat(
            1f,
            0.35f,
            infiniteRepeatable(tween(if (standing == Standing.RedZone) 400 else 700, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse",
        )
        // Read only while drawing: every live player's dot blinks, and reading the alpha here
        // would recompose each row on every frame over the video. This way only the dot redraws.
        Box(dot.graphicsLayer { this.alpha = alpha.value }.clip(CircleShape).background(color))
    } else {
        Box(dot.clip(CircleShape).background(color))
    }
}

@Composable
private fun Mark(text: String) {
    val c = LocalFantasyColors.current
    if (c.marks) Text(text, fontSize = LocalOverlayUnits.current.sp(14f))
}

/** The panel (the mockup's F): the matchup, what you need, the win chance today, and the lineups or the feed. */
@Composable
fun FantasyPanel(
    state: FantasyState,
    matchup: Matchup,
    tab: Int,
    gameOnScreen: String?,
    listState: LazyListState,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(18f))
    Column(modifier.clip(shape).background(c.panel).border(1.dp, c.line, shape)) {
        Column(Modifier.padding(start = u.dp(20f), end = u.dp(20f), top = u.dp(16f), bottom = u.dp(12f))) {
            if (state.teams.size > 1) TeamStrip(state)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    FantasyText.header(matchup).uppercase(Locale.US),
                    color = c.mute,
                    fontSize = u.sp(12f),
                    letterSpacing = u.sp(0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(syncLabel(state), color = syncColor(state, c), fontSize = u.sp(12f), letterSpacing = u.sp(0.8f), maxLines = 1)
            }
            Row(Modifier.padding(top = u.dp(10f)), verticalAlignment = Alignment.CenterVertically) {
                Side(matchup.me.teamName, "😂 ", matchup.me.points, matchup.me.projectedFinal, c.accent, Alignment.Start, Modifier.weight(1f))
                Text("VS", color = c.dim, fontSize = u.sp(12f), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = u.dp(8f)))
                Side(matchup.opp.teamName, "💩 ", matchup.opp.points, matchup.opp.projectedFinal, c.text, Alignment.End, Modifier.weight(1f))
            }
            WinBar(matchup)
            val recap = remember(matchup) { MondayRecap.of(matchup) }
            if (recap != null) MondayRecapBox(recap) else NeedBox(matchup)
            val rootingCall = remember(matchup, state.games, gameOnScreen) {
                RootingRadar.forGame(matchup, state.game(gameOnScreen))?.takeIf { it.isConflict }
            }
            if (rootingCall != null) RootingRadarBanner(rootingCall)
            WinChanceToday(matchup)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.padding(horizontal = u.dp(14f), vertical = u.dp(10f)), horizontalArrangement = Arrangement.spacedBy(u.dp(6f))) {
            listOf("My Lineup", "Opponent", "Live Feed").forEachIndexed { index, label ->
                val on = index == tab
                Text(
                    label,
                    color = if (on) c.text else c.mute,
                    fontSize = u.sp(12.5f),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(u.dp(9f)))
                        .background(if (on) c.chip.copy(alpha = 0.14f) else Color.Transparent)
                        .padding(vertical = u.dp(8f)),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        val liveRecap = remember(matchup, state.changes) { LiveRecap.of(matchup, state.changes) }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = u.dp(10f)),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = u.dp(10f)),
        ) {
            when (tab) {
                2 -> {
                    if (liveRecap != null) {
                        item(key = "feed:recap") { LiveRecapBox(liveRecap) }
                    }
                    item(key = "feed:header") { SectionLine("Scoring plays", "newest first") }
                    if (state.changes.isEmpty()) {
                        item(key = "feed:empty") {
                            Text(
                                "Waiting for scoring plays…",
                                color = c.dim,
                                fontSize = u.sp(12f),
                                modifier = Modifier.padding(horizontal = u.dp(10f), vertical = u.dp(10f)),
                            )
                        }
                    }
                    items(state.changes, key = { "feed:${it.playerId}:${it.at}:${it.delta}" }) { FeedRow(it) }
                }
                else -> {
                    val mine = tab == 0
                    val team = if (mine) matchup.me else matchup.opp
                    Lineup.sections(team, withBench = mine).forEach { section ->
                        item(key = "section:${section.title}") { SectionLine(section.title, section.note) }
                        items(section.players, key = { "player:${section.title}:${it.id}" }) { player ->
                            PlayerRow(player, mine, state.game(player.gameId), gameOnScreen, now)
                        }
                    }
                }
            }
        }
    }
}

/** How many team cards fit across the panel; the rest are one "+N" card. */
private const val TEAM_CARDS = 4

/**
 * The team switcher (HANDOFF 4.10, mockup's TEAM SWITCHER): a mini scoreboard of every
 * followed team, the active one outlined, other leagues' unread chat on a badge. Switch with
 * the remote's Y (yellow) button or the Teams menu. Names are plain text.
 */
@Composable
private fun TeamStrip(state: FantasyState) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(10f))
    val active = state.activeTeamKey
    // The active team always shows, even when it's past the first few.
    val shown = state.teams.take(TEAM_CARDS).let { first ->
        if (first.any { it.teamKey == active } || state.team(active) == null) first else first.dropLast(1) + state.team(active)!!
    }
    val more = state.teams.size - shown.size
    Row(Modifier.fillMaxWidth().padding(bottom = u.dp(10f)), horizontalArrangement = Arrangement.spacedBy(u.dp(6f))) {
        for (team in shown) {
            val on = team.teamKey == active
            val unread = TeamSwitcher.unread(state, team)
            Box(Modifier.weight(1f)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (on) c.accent.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.04f))
                        .border(1.dp, if (on) c.accent.copy(alpha = 0.55f) else c.line, shape)
                        .padding(horizontal = u.dp(8f), vertical = u.dp(6f)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(u.dp(6f))
                                .clip(CircleShape)
                                .background(if (TeamSwitcher.isLive(team)) c.accent else c.dim),
                        )
                        Text(
                            TeamSwitcher.provider(team).uppercase(Locale.US),
                            color = c.dim,
                            fontSize = u.sp(9.5f),
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = u.sp(0.8f),
                            maxLines = 1,
                            modifier = Modifier.padding(start = u.dp(5f)),
                        )
                    }
                    Text(
                        TeamSwitcher.name(team),
                        color = c.text,
                        fontSize = u.sp(12.5f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        TeamSwitcher.score(team),
                        color = if (TeamSwitcher.leading(team)) c.accent else c.mute,
                        fontSize = u.sp(12f),
                        maxLines = 1,
                    )
                }
                if (unread > 0) {
                    Text(
                        "💬 $unread",
                        color = Color(0xFF04101F),
                        fontSize = u.sp(10f),
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clip(RoundedCornerShape(u.dp(10f)))
                            .background(c.accent2)
                            .padding(horizontal = u.dp(6f), vertical = u.dp(1f)),
                    )
                }
            }
        }
        if (more > 0) {
            Box(
                Modifier
                    .clip(shape)
                    .border(1.dp, c.line, shape)
                    .padding(horizontal = u.dp(10f), vertical = u.dp(14f)),
            ) {
                Text("+$more", color = c.mute, fontSize = u.sp(12f), fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun syncLabel(state: FantasyState): String = when {
    state.problem != null -> state.problem?.let { "${it.provider} ● ${if (it.needsPairing) "Pair again" else "Problem"}" }.orEmpty()
    state.link is BridgeLink.Retrying -> "Reconnecting…"
    state.link == BridgeLink.Connecting -> "Connecting…"
    state.scoresDelayed != null -> "Scores ● Delayed"
    else -> "${providerOf(state.following?.leagueId)} ● Synced"
}.uppercase(Locale.US)

private fun providerOf(leagueId: String?): String = when {
    leagueId == null -> "Yahoo"
    leagueId.startsWith("sleeper:") -> "Sleeper"
    leagueId.startsWith("espn:") -> "ESPN"
    else -> "Yahoo"
}

private fun syncColor(state: FantasyState, c: FantasyColors): Color =
    if (state.problem != null || state.link is BridgeLink.Retrying || state.scoresDelayed != null) c.hot else c.mute

@Composable
private fun Side(name: String, mark: String, points: Double, projected: Double, color: Color, align: Alignment.Horizontal, modifier: Modifier) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Column(modifier, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(u.dp(2f))) {
        Text(
            (if (c.marks) mark else "") + name,
            color = c.mute,
            fontSize = u.sp(14f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(FantasyText.points(points), color = color, fontSize = u.sp(40f), fontWeight = FontWeight.ExtraBold, maxLines = 1, lineHeight = u.sp(40f))
        Text("Proj ${FantasyText.points(projected)}", color = c.dim, fontSize = u.sp(12f), maxLines = 1)
    }
}

@Composable
private fun WinBar(matchup: Matchup) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Column(Modifier.padding(top = u.dp(12f))) {
        Box(Modifier.fillMaxWidth().height(u.dp(8f)).clip(RoundedCornerShape(u.dp(5f))).background(c.oppTrack)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(matchup.winChance.coerceIn(0, 100) / 100f).background(c.accent))
        }
        Row(Modifier.padding(top = u.dp(6f))) {
            Text("Win chance ${matchup.winChance}%", color = c.mute, fontSize = u.sp(12f), modifier = Modifier.weight(1f))
            Text(FantasyText.progress(matchup.me), color = c.mute, fontSize = u.sp(12f))
        }
    }
}

@Composable
private fun MondayRecapBox(recap: MondayRecap) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(12f))
    val tone = when (recap.outcome) {
        RecapOutcome.Won -> c.accent
        RecapOutcome.Lost -> c.opp
        RecapOutcome.Tied -> c.text
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = u.dp(12f))
            .clip(shape)
            .background(c.chip)
            .border(1.dp, c.line, shape)
            .padding(horizontal = u.dp(12f), vertical = u.dp(10f)),
        verticalArrangement = Arrangement.spacedBy(u.dp(4f)),
    ) {
        Text("MONDAY RECAP", color = c.mute, fontSize = u.sp(10f), fontWeight = FontWeight.Bold, letterSpacing = u.sp(0.8f))
        Text(recap.headline, color = tone, fontSize = u.sp(13.5f), fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        recap.mvp?.let {
            Text("MVP · ${it.name} (${FantasyText.points(it.points)})", color = c.text, fontSize = u.sp(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        recap.dud?.let {
            Text("Dud · ${it.name} (${FantasyText.points(it.points)})", color = c.mute, fontSize = u.sp(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        recap.benchRegret?.let {
            Text(
                "Bench regret · ${it.benchPlayer.name} (+${FantasyText.points(it.extraPoints)} over ${FantasyGuide.shortName(it.starter.name)})",
                color = c.opp,
                fontSize = u.sp(11.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NeedBox(matchup: Matchup) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(12f))
    Column(
        Modifier
            .padding(top = u.dp(12f))
            .fillMaxWidth()
            .clip(shape)
            .background(c.chip.copy(alpha = 0.045f))
            .border(1.dp, c.line, shape)
            .padding(horizontal = u.dp(12f), vertical = u.dp(10f)),
    ) {
        Text(FantasyText.need(matchup), color = c.text, fontSize = u.sp(14.5f), fontWeight = FontWeight.Bold, lineHeight = u.sp(20f))
        FantasyText.pace(matchup)?.let {
            Text(it, color = c.mute, fontSize = u.sp(12.5f), lineHeight = u.sp(18f), modifier = Modifier.padding(top = u.dp(2f)))
        }
        FantasyText.needEquivalents(matchup)?.let {
            Text(it, color = c.accent2, fontSize = u.sp(11.5f), fontWeight = FontWeight.SemiBold, lineHeight = u.sp(16f), modifier = Modifier.padding(top = u.dp(4f)))
        }
        val players = (matchup.me.roster + matchup.opp.roster).associateBy { it.id }
        TagRow("Counting on", matchup.countingOn.mapNotNull { players[it] }, c.accent)
        TagRow("Root against", matchup.rootAgainst.mapNotNull { players[it] }, c.opp)
    }
}

@Composable
private fun RootingRadarBanner(call: RootingCall) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(10f))
    Column(
        Modifier
            .padding(top = u.dp(8f))
            .fillMaxWidth()
            .clip(shape)
            .background(c.accent2.copy(alpha = 0.12f))
            .border(1.dp, c.accent2.copy(alpha = 0.35f), shape)
            .padding(horizontal = u.dp(11f), vertical = u.dp(7f)),
    ) {
        Text("ROOTING RADAR · CONFLICT ON SCREEN", color = c.accent2, fontSize = u.sp(9.5f), fontWeight = FontWeight.ExtraBold, letterSpacing = u.sp(0.7f))
        Text(call.headline, color = c.text, fontSize = u.sp(12f), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LiveRecapBox(recap: LiveRecap) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(12f))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = u.dp(10f), vertical = u.dp(8f))
            .clip(shape)
            .background(c.chip)
            .border(1.dp, c.line, shape)
            .padding(horizontal = u.dp(12f), vertical = u.dp(9f)),
        verticalArrangement = Arrangement.spacedBy(u.dp(4f)),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("WHAT YOU MISSED", color = c.mute, fontSize = u.sp(10f), fontWeight = FontWeight.Bold, letterSpacing = u.sp(0.8f))
            if (recap.leadChanges > 0) {
                Text(
                    "${recap.leadChanges} lead change${if (recap.leadChanges == 1) "" else "s"}",
                    color = c.accent2,
                    fontSize = u.sp(10.5f),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        recap.biggestSwing?.let { swing ->
            val sign = if (swing.deltaPct > 0) "+" else ""
            Text(
                "Biggest swing: ${swing.reason} ($sign${swing.deltaPct}% → ${swing.toPct}%)",
                color = if (swing.deltaPct > 0) c.accent else c.opp,
                fontSize = u.sp(11.5f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        recap.topPlays.take(2).forEach { play ->
            Text(
                "${if (play.mine) "▲" else "▼"} ${play.name} ${FantasyText.delta(play.delta)}",
                color = if (play.mine) c.text else c.mute,
                fontSize = u.sp(11.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Counting on and Root against, once players have projections of their own. */
@Composable
private fun TagRow(label: String, players: List<FantasyPlayer>, color: Color) {
    if (players.isEmpty()) return
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Row(Modifier.padding(top = u.dp(7f)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.dp(5f))) {
        Text(label.uppercase(Locale.US), color = c.dim, fontSize = u.sp(10.5f), letterSpacing = u.sp(0.6f), modifier = Modifier.width(u.dp(92f)))
        players.forEach { player ->
            Text(
                "${player.name.substringAfterLast(' ')} ${player.remaining?.let(FantasyText::points) ?: ""}".trim(),
                color = color,
                fontSize = u.sp(11f),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(u.dp(6f))).background(color.copy(alpha = 0.12f)).padding(horizontal = u.dp(7f), vertical = u.dp(2f)),
            )
        }
    }
}

/** The win chance's line through the day, with 50% dashed across. */
@Composable
private fun WinChanceToday(matchup: Matchup) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val history = matchup.winHistory
    if (history.isEmpty()) return
    Column(Modifier.padding(top = u.dp(10f))) {
        Row {
            Text("WIN CHANCE TODAY", color = c.mute, fontSize = u.sp(11f), letterSpacing = u.sp(0.5f), modifier = Modifier.weight(1f))
            Text("${history.last().value}%", color = c.text, fontSize = u.sp(12f), fontWeight = FontWeight.Bold)
        }
        // Drawn as the mockup's: 60 units tall, 0–100% between 4 units off the top and bottom.
        Box(Modifier.padding(top = u.dp(4f)).fillMaxWidth().height(u.dp(60f))) {
            Text("50%", color = c.dim, fontSize = u.sp(10f), modifier = Modifier.align(Alignment.TopEnd).padding(top = u.dp(15f)))
            Canvas(Modifier.fillMaxSize()) {
                val unit = u.dp(1f).toPx()
                val pad = 6 * unit
                fun x(i: Int) = pad + i * (size.width - pad * 2) / maxOf(1, history.size - 1)
                fun y(v: Int) = size.height - 4 * unit - (v / 100f) * (size.height - 8 * unit)
                drawLine(
                    Color.White.copy(alpha = 0.18f),
                    Offset(0f, y(50)),
                    Offset(size.width, y(50)),
                    strokeWidth = 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * unit, 4 * unit)),
                )
                if (history.size > 1) {
                    val path = Path()
                    history.forEachIndexed { i, point -> if (i == 0) path.moveTo(x(i), y(point.value)) else path.lineTo(x(i), y(point.value)) }
                    drawPath(path, c.accent, style = Stroke(width = 2 * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                val end = Offset(x(history.lastIndex), y(history.last().value))
                drawCircle(Color(0xFF0E121A), radius = 5 * unit, center = end)
                drawCircle(c.accent, radius = 4 * unit, center = end)
            }
        }
    }
}

@Composable
private fun SectionLine(title: String, note: String) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Row(Modifier.fillMaxWidth().padding(start = u.dp(10f), end = u.dp(10f), top = u.dp(12f), bottom = u.dp(6f))) {
        Text(title.uppercase(Locale.US), color = c.dim, fontSize = u.sp(11f), letterSpacing = u.sp(0.9f), modifier = Modifier.weight(1f))
        Text(note.uppercase(Locale.US), color = c.dim, fontSize = u.sp(11f), letterSpacing = u.sp(0.9f))
    }
}

@Composable
private fun PlayerRow(player: FantasyPlayer, mine: Boolean, game: Game?, gameOnScreen: String?, now: Instant) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val here = Lineup.isOnScreen(player, gameOnScreen)
    val shape = RoundedCornerShape(u.dp(12f))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (here) c.accent.copy(alpha = 0.09f) else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(u.dp(3f)).height(u.dp(52f)).background(if (here) c.accent else Color.Transparent))
        Row(Modifier.padding(start = u.dp(7f), end = u.dp(10f), top = u.dp(9f), bottom = u.dp(9f)), verticalAlignment = Alignment.CenterVertically) {
            Text(
                player.slot.ifBlank { player.pos },
                color = c.mute,
                fontSize = u.sp(11f),
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.width(u.dp(44f)).clip(RoundedCornerShape(u.dp(7f))).background(c.chip).padding(vertical = u.dp(5f)),
            )
            Spacer(Modifier.width(u.dp(10f)))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        player.name,
                        color = c.text,
                        fontSize = u.sp(14.5f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Lineup.tag(player, mine, gameOnScreen)?.let {
                        Spacer(Modifier.width(u.dp(7f)))
                        TagChip(it)
                    }
                }
                Row(Modifier.padding(top = u.dp(2f)), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(Lineup.standing(player))
                    Spacer(Modifier.width(u.dp(6f)))
                    Text(
                        FantasyText.playerLine(player, game, now, ZoneId.systemDefault()),
                        color = c.mute,
                        fontSize = u.sp(12f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                FantasyText.points(player.points),
                color = c.text,
                fontSize = u.sp(17f),
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(start = u.dp(10f)),
            )
        }
    }
}

@Composable
private fun TagChip(tag: Tag) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val (label, background, color) = when (tag) {
        Tag.RedZone -> Triple("RED ZONE", c.hot, Color.White)
        Tag.OnScreen -> Triple("ON SCREEN", c.accent, Color(0xFF04120B))
        Tag.RootAgainst -> Triple("ROOT AGAINST", c.opp.copy(alpha = 0.18f), c.opp)
    }
    Text(
        label,
        color = color,
        fontSize = u.sp(10f),
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = u.sp(0.4f),
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(u.dp(5f))).background(background).padding(horizontal = u.dp(6f), vertical = u.dp(2f)),
    )
}

@Composable
private fun FeedRow(change: PointsChange) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val color = if (change.mine) c.accent else c.opp
    Row(Modifier.fillMaxWidth().padding(horizontal = u.dp(10f), vertical = u.dp(9f)), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (change.mine) "YOU" else "OPP",
            color = color,
            fontSize = u.sp(11f),
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(u.dp(44f)).clip(RoundedCornerShape(u.dp(7f))).background(c.chip).padding(vertical = u.dp(5f)),
        )
        Spacer(Modifier.width(u.dp(10f)))
        Column(Modifier.weight(1f)) {
            Text(change.name, color = c.text, fontSize = u.sp(14.5f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(change.pos, change.nflTeam).filter { it.isNotBlank() }.joinToString(" · "),
                color = c.mute,
                fontSize = u.sp(12f),
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(FantasyText.delta(change.delta), color = color, fontSize = u.sp(17f), fontWeight = FontWeight.ExtraBold)
            Text(feedTime.format(change.at.atZone(ZoneId.systemDefault())), color = c.dim, fontSize = u.sp(11f))
        }
    }
}

/**
 * The island (the mockup's I and E): the score and win chance in a pill, and
 * opened, what you need and your players on now. It grows a little when a
 * score comes in. [width] is the column's in side by side. [now] is to the
 * minute, for the games' kickoff times; [clock] ticks each second, and only
 * lights a player's points that just went up ([Lineup.freshScorers]).
 */
@Composable
fun Island(
    state: FantasyState,
    matchup: Matchup,
    open: Boolean,
    moving: Boolean,
    side: Boolean = false,
    now: Instant,
    clock: State<Instant>,
    modifier: Modifier = Modifier,
    width: Dp? = null,
    /** Focused for ↑/↓ team switching (HANDOFF 4.10). */
    focused: Boolean = false,
    /** The new team's name, shown for a moment after a switch. */
    teamName: String? = null,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(if (open) u.dp(24f) else u.dp(30f))
    val latest = state.changes.firstOrNull()
    // Read through a derived state, so the island recomposes when a player's points light up
    // or go out, not on every tick of the clock.
    val fresh by remember(state.changes, clock) { derivedStateOf { Lineup.freshScorers(state.changes, clock.value) } }
    val bump = remember { Animatable(1f) }
    LaunchedEffect(latest?.at) {
        if (latest == null) return@LaunchedEffect
        bump.animateTo(1.07f, tween(180))
        bump.animateTo(1f, tween(420))
    }
    Column(
        modifier
            // Read while drawing, so the bump doesn't recompose the island on each frame.
            .graphicsLayer {
                scaleX = bump.value
                scaleY = bump.value
            }
            .shadow(u.dp(18f), shape)
            .clip(shape)
            .background(c.island)
            .border(if (moving || focused) 2.dp else 1.dp, if (moving || focused) c.accent else c.islandEdge, shape)
            .then(if (width != null) Modifier.width(width) else Modifier),
    ) {
        Row(
            Modifier.padding(start = u.dp(12f), end = u.dp(16f), top = u.dp(10f), bottom = u.dp(10f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(u.dp(12f)),
        ) {
            StatusDot(if (state.link == BridgeLink.Live) Standing.Playing else Standing.Done, size = 9f)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.dp(6f))) {
                Mark("😂")
                Text(FantasyText.points(matchup.me.points), color = c.accent, fontSize = u.sp(22f), fontWeight = FontWeight.ExtraBold)
                Text("–", color = c.dim, fontSize = u.sp(18f), fontWeight = FontWeight.Bold)
                Text(FantasyText.points(matchup.opp.points), color = c.opp, fontSize = u.sp(22f), fontWeight = FontWeight.ExtraBold)
                Mark("💩")
            }
            if (teamName != null) {
                // Takes the win chip's place for a moment, so it's clear what changed.
                Text(
                    teamName,
                    color = c.text,
                    fontSize = u.sp(13f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = u.dp(if (width != null) 96f else 260f)),
                )
            } else if (focused) {
                Text(
                    "↑↓ TEAMS",
                    color = c.accent,
                    fontSize = u.sp(11.5f),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(u.dp(20f))).background(c.chip).padding(horizontal = u.dp(8f), vertical = u.dp(3f)),
                )
            } else Text(
                "${matchup.winChance}% WIN",
                color = c.mute,
                fontSize = u.sp(11.5f),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(u.dp(20f))).background(c.chip).padding(horizontal = u.dp(8f), vertical = u.dp(3f)),
            )
            if (state.unreadChat > 0) {
                Text(
                    "💬 ${state.unreadChat}",
                    color = c.accent2,
                    fontSize = u.sp(11.5f),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(u.dp(20f))).background(c.accent2.copy(alpha = 0.16f)).padding(horizontal = u.dp(8f), vertical = u.dp(3f)),
                )
            }
            if (width != null) Spacer(Modifier.weight(1f))
            Box(Modifier.size(u.dp(26f)).clip(CircleShape).background(c.chip), contentAlignment = Alignment.Center) {
                Text(if (open) "⌃" else "⌄", color = c.mute, fontSize = u.sp(13f))
            }
        }
        AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
            Column(
                Modifier
                    .then(if (width == null) Modifier.width(u.dp(374f)) else Modifier.fillMaxWidth())
                    .padding(start = u.dp(12f), end = u.dp(12f), bottom = u.dp(12f)),
            ) {
                Text(FantasyText.islandNeed(matchup), color = c.mute, fontSize = u.sp(12f), modifier = Modifier.padding(start = u.dp(6f), end = u.dp(6f), top = u.dp(6f), bottom = u.dp(8f)))
                Lineup.playing(matchup.me).forEach { player ->
                    val lit = player.id in fresh
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                    Row(
                        Modifier.padding(horizontal = u.dp(6f), vertical = u.dp(7f)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(u.dp(9f)),
                    ) {
                        Text(player.slot, color = c.mute, fontSize = u.sp(10f), fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(u.dp(30f)))
                        StatusDot(Lineup.standing(player))
                        Text(player.name, color = c.text, fontSize = u.sp(13f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        state.game(player.gameId)?.let {
                            Text(FantasyText.clock(it, now, ZoneId.systemDefault()), color = c.dim, fontSize = u.sp(11f), maxLines = 1)
                        }
                        Text(FantasyText.points(player.points), color = if (lit) c.accent else c.text, fontSize = u.sp(13f), fontWeight = FontWeight.ExtraBold)
                    }
                }
                Row(Modifier.padding(start = u.dp(6f), end = u.dp(6f), top = u.dp(6f))) {
                    Text("${matchup.me.yetToPlay - Lineup.playing(matchup.me).size} yet to play", color = c.dim, fontSize = u.sp(11f), modifier = Modifier.weight(1f))
                    Text(
                        when {
                            moving && side -> "←/→ switch column · OK done"
                            moving -> "Arrows move · OK done"
                            else -> "Hold OK to move"
                        },
                        color = if (moving) c.accent else c.dim,
                        fontSize = u.sp(11f),
                        fontWeight = if (moving) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        if (moving && !open) {
            Text(
                "Arrows move me · OK when done",
                color = c.accent,
                fontSize = u.sp(11f),
                modifier = Modifier.padding(start = u.dp(18f), end = u.dp(18f), bottom = u.dp(8f)),
            )
        }
    }
}

/** The game on screen (the mockup's scorebug), and how many of your matchup's players are in it. */
@Composable
fun ScoreBug(game: Game, mine: Int, theirs: Int, now: Instant, modifier: Modifier = Modifier) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(14f))
    Row(
        modifier.height(u.dp(SCOREBUG_HEIGHT)).clip(shape).background(Color(0xD1080A0E)).border(1.dp, c.line, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BugTeam(game.away.abbr, game.awayScore, game)
        BugTeam(game.home.abbr, game.homeScore, game)
        Column(
            Modifier.fillMaxHeight().background(Color(0x0FFFFFFF)).padding(horizontal = u.dp(16f)),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(FantasyText.clock(game, now, ZoneId.systemDefault()), color = c.text, fontSize = u.sp(15f), fontWeight = FontWeight.Bold, maxLines = 1)
            FantasyText.down(game)?.let { Text(it, color = c.mute, fontSize = u.sp(14f), maxLines = 1) }
        }
        if (mine + theirs > 0) {
            Box(Modifier.fillMaxHeight().width(1.dp).background(c.line))
            Row(Modifier.padding(horizontal = u.dp(16f)), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(u.dp(8f)).clip(CircleShape).background(c.accent))
                Spacer(Modifier.width(u.dp(10f)))
                Text(FantasyText.onScreen(mine, theirs), color = c.accent, fontSize = u.sp(13f), maxLines = 1)
            }
        }
    }
}

/** The top bar's brand: Couchside's dot and name, or 💩😂 and the league's name on two lines in the same space. */
private const val BRAND_WIDTH = 160f
private const val BRAND_HEIGHT = 32f

const val SCOREBUG_HEIGHT = 60f

/** How far over the bottom the scorebug sits in the overlay: the mockup's, with no guide along the bottom. */
const val SCOREBUG_BOTTOM = 48f

/** How far over the bottom the scorebug sits in the overlay when the Fantasy Guide strip is open. */
const val SCOREBUG_ABOVE_GUIDE = 262f

const val TOAST_TOP_OVERLAY = 214f
const val TOAST_TOP_SIDE = 14f

/**
 * Pop-up alert over the player (HANDOFF §4.4; mockup's `.toast`): red-zone prompt
 * with a Watch chip, scoring play, or auto-follow toggle.
 */
@Composable
fun AlertToast(alert: OverlayAlert, modifier: Modifier = Modifier) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(16f))
    val border = if (alert.isRedZone) c.hot.copy(alpha = 0.6f) else c.line
    val badgeColor = when {
        alert.isRedZone -> c.hot
        alert.isOpponent -> c.opp
        else -> c.accent
    }
    Row(
        modifier
            .widthIn(max = u.dp(760f))
            .shadow(u.dp(18f), shape)
            .clip(shape)
            .background(c.island)
            .border(if (alert.isRedZone) 1.5.dp else 1.dp, border, shape)
            .padding(horizontal = u.dp(18f), vertical = u.dp(12f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(u.dp(14f)),
    ) {
        Text(
            alert.badge,
            color = badgeColor,
            fontSize = u.sp(22f),
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
        )
        Column(Modifier.weight(1f, fill = false)) {
            Text(alert.title, color = c.text, fontSize = u.sp(14.5f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (alert.subtitle.isNotBlank()) {
                Text(alert.subtitle, color = c.mute, fontSize = u.sp(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (alert.watchGameId != null) {
            Text(
                "OK · Watch",
                color = Color.White,
                fontSize = u.sp(12f),
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(u.dp(9f)))
                    .background(c.hot)
                    .padding(horizontal = u.dp(12f), vertical = u.dp(7f)),
            )
        }
    }
}

/**
 * The Fantasy Guide strip along the bottom (HANDOFF §1, §4.3; mockup's `.guide`).
 * Every game across the bridge's sources, ranked by how many of your starters are in it.
 * Left and right move the focus; OK tunes to the game's best matched channel.
 */
@Composable
fun FantasyGuideStrip(
    cards: List<FantasyGuideCard>,
    selected: Int,
    gameOnScreen: String?,
    presence: List<Presence>,
    myTeamId: String?,
    listState: LazyListState,
    notice: String?,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = u.dp(10f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(u.dp(14f)),
        ) {
            Text("Fantasy Guide", color = c.text, fontSize = u.sp(16f), fontWeight = FontWeight.Bold, maxLines = 1)
            Text(
                notice ?: "Ranked by your players · OK to tune · Back to close",
                color = if (notice != null) c.hot else c.mute,
                fontSize = u.sp(12.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (cards.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(u.dp(166f))
                    .clip(RoundedCornerShape(u.dp(14f)))
                    .background(c.panel)
                    .border(1.dp, c.line, RoundedCornerShape(u.dp(14f)))
                    .padding(horizontal = u.dp(18f)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("No NFL games on the scoreboard right now.", color = c.mute, fontSize = u.sp(14f))
            }
        } else {
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(u.dp(14f)),
            ) {
                itemsIndexed(cards, key = { _, card -> card.game.id }) { index, card ->
                    val watchers = presence
                        .filter { it.gameId == card.game.id && it.userId != myTeamId }
                        .map { it.teamName.ifBlank { it.name } }
                    GuideCard(
                        card = card,
                        focused = index == selected,
                        active = card.game.id == gameOnScreen,
                        watchers = watchers,
                        now = now,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideCard(card: FantasyGuideCard, focused: Boolean, active: Boolean, watchers: List<String>, now: Instant) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(14f))
    val borderColor = when {
        focused -> c.accent
        active -> c.accent.copy(alpha = 0.7f)
        else -> c.line
    }
    val borderWidth = if (focused) 2.dp else 1.dp
    val tint = when {
        focused -> c.accent.copy(alpha = 0.16f)
        active -> c.accent.copy(alpha = 0.10f)
        else -> Color.Transparent
    }
    val best = card.bestMatch
    val badge = buildString {
        append(FantasyGuide.sourceBadge(best))
        if (card.matches.size > 1) append(" +${card.matches.size - 1}")
    }
    val isApp = best?.sourceId.equals("app", ignoreCase = true)
    val zone = ZoneId.systemDefault()
    val metaLeft = buildString {
        append(FantasyText.clock(card.game, now, zone))
        if (best != null && FantasyGuide.channelNumber(best.channelNumber) != null && best.channelName.isNotBlank()) {
            append(" · ")
            append(best.channelName)
        }
    }

    Column(
        Modifier
            .width(u.dp(290f))
            .height(u.dp(166f))
            .clip(shape)
            .background(c.panel)
            .background(tint)
            .border(borderWidth, borderColor, shape)
            .padding(horizontal = u.dp(14f), vertical = u.dp(12f)),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                badge,
                color = if (isApp) Color(0xFFFFD54A) else if (best != null) c.text else c.mute,
                fontSize = u.sp(10.5f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(u.dp(6f)))
                    .background(if (isApp) Color(0x1AFFD54A) else c.chip)
                    .padding(horizontal = u.dp(7f), vertical = u.dp(2f)),
            )
            Spacer(Modifier.width(u.dp(8f)))
            Text(
                FantasyGuide.statusLabel(card.game),
                color = if (card.game.isOn) c.hot else c.mute,
                fontSize = u.sp(11f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(u.dp(8f)))
        Text(
            FantasyGuide.matchupLine(card.game),
            color = c.text,
            fontSize = u.sp(17f),
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(u.dp(4f)))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                metaLeft,
                color = c.mute,
                fontSize = u.sp(12f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (card.yours.isNotEmpty() && card.theirs.isNotEmpty()) {
                Spacer(Modifier.width(u.dp(8f)))
                Text("⚡ ${card.yours.size}v${card.theirs.size}", color = c.accent2, fontSize = u.sp(11.5f), fontWeight = FontWeight.ExtraBold, maxLines = 1)
            } else if (card.yours.isNotEmpty()) {
                Spacer(Modifier.width(u.dp(8f)))
                Text("${card.yours.size} yours", color = c.accent, fontSize = u.sp(12f), fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
        Spacer(Modifier.height(u.dp(10f)))
        // HANDOFF 4.10: another followed team's player carries that team's tag, as the mockup's superscript.
        val chips = card.yours.map { it to true } + card.theirs.map { it to false }
        if (chips.isNotEmpty()) {
            val shown = chips.take(4)
            Row(horizontalArrangement = Arrangement.spacedBy(u.dp(5f)), verticalAlignment = Alignment.CenterVertically) {
                for ((entry, mine) in shown) {
                    val fg = if (mine) c.accent else c.opp
                    val tag = if (entry.active) "" else entry.tags.joinToString(" · ")
                    Text(
                        if (tag.isEmpty()) FantasyGuide.shortName(entry.player.name) else "${FantasyGuide.shortName(entry.player.name)} · $tag",
                        color = fg,
                        fontSize = u.sp(10.5f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(u.dp(6f)))
                            .background(fg.copy(alpha = 0.14f))
                            .padding(horizontal = u.dp(7f), vertical = u.dp(3f)),
                    )
                }
                if (chips.size > shown.size) {
                    Text(
                        "+${chips.size - shown.size}",
                        color = c.mute,
                        fontSize = u.sp(10.5f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
        if (watchers.isNotEmpty()) {
            Spacer(Modifier.height(u.dp(6f)))
            Text(
                "👀 ${watchers.take(2).joinToString(", ")} watching",
                color = c.accent2,
                fontSize = u.sp(10.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Quick taunt chips in the Trash Talk panel (HANDOFF §4.4; mockup's quick taunts). */
val QUICK_TAUNTS = listOf(
    "Gloat" to "gloat",
    "BOOM! 💥" to "taunt",
    "Pain. 😭" to "taunt",
    "Bench points 😂" to "taunt",
    "Red zone! 🔴" to "taunt",
)

/**
 * League-only Trash Talk / watch party panel (HANDOFF §1, §4.4, §4.9; mockup's `.chat`).
 * Left/Right selects a quick taunt or Gloat (Chuckle 😂 in Doo Doo & Chuckles theme);
 * OK sends it; Up/Down scrolls messages; Back closes.
 */
@Composable
fun ChatPanel(
    messages: List<ChatMessage>,
    presence: List<Presence>,
    myTeamId: String?,
    myDelaySec: Int,
    spoilerShield: Boolean,
    selectedTaunt: Int,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(18f))
    val others = presence.filter { it.userId != myTeamId }
    Column(
        modifier
            .shadow(u.dp(24f), shape)
            .clip(shape)
            .background(c.panel)
            .border(1.dp, c.line, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = u.dp(16f), vertical = u.dp(14f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Trash Talk", color = c.text, fontSize = u.sp(16f), fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(
                    if (spoilerShield && myDelaySec > 0) "Spoiler shield · ${myDelaySec}s delay" else "Spoiler shield off",
                    color = c.mute,
                    fontSize = u.sp(11f),
                    maxLines = 1,
                )
            }
            Text(
                "${presence.size} online",
                color = c.accent,
                fontSize = u.sp(11.5f),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(u.dp(20f))).background(c.accent.copy(alpha = 0.14f)).padding(horizontal = u.dp(9f), vertical = u.dp(3f)),
            )
        }
        if (others.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = u.dp(14f), vertical = u.dp(8f)),
                horizontalArrangement = Arrangement.spacedBy(u.dp(10f)),
            ) {
                for (uPresence in others.take(2)) {
                    val delta = SpoilerShield.presenceDelta(myDelaySec, uPresence.delaySec)
                    val label = listOfNotNull(
                        "👀 ${uPresence.teamName.ifBlank { uPresence.name }}",
                        uPresence.channelLabel,
                        delta,
                    ).joinToString(" · ")
                    Text(label, color = c.accent2, fontSize = u.sp(11f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(u.dp(18f)), contentAlignment = Alignment.Center) {
                Text("No trash talk yet.\nPick a taunt below and press OK.", color = c.mute, fontSize = u.sp(13f), textAlign = TextAlign.Center)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = u.dp(12f), vertical = u.dp(10f)),
                verticalArrangement = Arrangement.spacedBy(u.dp(8f)),
            ) {
                items(messages, key = { it.id }) { msg ->
                    val isOwn = myTeamId != null && msg.userId == myTeamId
                    val msgShape = RoundedCornerShape(u.dp(12f))
                    val timeLabel = try {
                        feedTime.format(Instant.parse(msg.wallTime).atZone(ZoneId.systemDefault()))
                    } catch (_: Exception) {
                        ""
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(msgShape)
                            .background(if (isOwn) c.accent.copy(alpha = 0.12f) else c.chip)
                            .padding(horizontal = u.dp(11f), vertical = u.dp(8f)),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                msg.teamName.ifBlank { msg.userName },
                                color = if (isOwn) c.accent else c.text,
                                fontSize = u.sp(11.5f),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (timeLabel.isNotEmpty()) {
                                Text(timeLabel, color = c.dim, fontSize = u.sp(10.5f), maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(u.dp(3f)))
                        Text(
                            msg.text,
                            color = c.text,
                            fontSize = u.sp(13f),
                            fontWeight = if (msg.kind == ChatKind.Gloat) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (msg.reactions.isNotEmpty()) {
                            Spacer(Modifier.height(u.dp(5f)))
                            Row(horizontalArrangement = Arrangement.spacedBy(u.dp(6f))) {
                                for ((emoji, count) in msg.reactions) {
                                    Text(
                                        "$emoji $count",
                                        color = c.mute,
                                        fontSize = u.sp(10.5f),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(u.dp(10f)))
                                            .background(c.panel)
                                            .padding(horizontal = u.dp(6f), vertical = u.dp(2f)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Column(Modifier.fillMaxWidth().padding(horizontal = u.dp(12f), vertical = u.dp(10f))) {
            Text("←/→ pick · OK send", color = c.dim, fontSize = u.sp(10.5f), modifier = Modifier.padding(bottom = u.dp(6f)))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(u.dp(6f))) {
                itemsIndexed(QUICK_TAUNTS) { index, (rawLabel, kind) ->
                    val label = if (kind == "gloat") (if (c.marks) "Chuckle 😂" else "Gloat 🔥") else rawLabel
                    val focused = index == selectedTaunt
                    val chipShape = RoundedCornerShape(u.dp(9f))
                    Text(
                        label,
                        color = if (focused) Color(0xFF04120B) else c.text,
                        fontSize = u.sp(11.5f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(chipShape)
                            .background(if (focused) c.accent else c.chip)
                            .border(if (focused) 1.5.dp else 1.dp, if (focused) c.accent else c.line, chipShape)
                            .padding(horizontal = u.dp(10f), vertical = u.dp(6f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun BugTeam(abbr: String, score: Int, game: Game) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Row(Modifier.padding(horizontal = u.dp(16f)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.dp(12f))) {
        Text(abbr, color = c.text, fontSize = u.sp(20f), fontWeight = FontWeight.Bold)
        if (game.status != com.buddyhug.couchside.core.fantasy.GameStatus.Pre) {
            Text(score.toString(), color = c.mute, fontSize = u.sp(14f), fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * The player's top bar: Couchside's name, or in the league's look 💩😂 and
 * the league's name on two lines in its place, then the channel and the time.
 */
@Composable
fun FantasyTopBar(number: String?, name: String, leagueName: String?, now: Instant, docked: Boolean = false, modifier: Modifier = Modifier) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val times = rememberTimeFormatter()
    Column(
        modifier.background(
            if (docked) Brush.verticalGradient(listOf(c.panel, c.panel.copy(alpha = 0.72f)))
            else Brush.verticalGradient(listOf(Color(0xB806080C), Color.Transparent)),
        ),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = u.dp(36f), vertical = u.dp(22f)), verticalAlignment = Alignment.CenterVertically) {
            // The brand keeps the same width in both looks, so switching moves nothing after it.
            Row(Modifier.size(u.dp(BRAND_WIDTH), u.dp(BRAND_HEIGHT)), verticalAlignment = Alignment.CenterVertically) {
                if (c.marks && !leagueName.isNullOrBlank()) {
                    Text("💩😂", fontSize = u.sp(22f), letterSpacing = u.sp(-4f))
                    Spacer(Modifier.width(u.dp(10f)))
                    Text(
                        leagueName.uppercase(Locale.US),
                        color = c.text,
                        fontSize = u.sp(14f),
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = u.sp(15f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Box(Modifier.size(u.dp(12f)).clip(CircleShape).background(c.accent))
                    Spacer(Modifier.width(u.dp(10f)))
                    Text("COUCHSIDE", color = c.text, fontSize = u.sp(20f), fontWeight = FontWeight.ExtraBold, letterSpacing = u.sp(0.5f), maxLines = 1)
                }
            }
            Spacer(Modifier.width(u.dp(14f)))
            number?.let {
                Text(
                    "CH $it",
                    color = c.mute,
                    fontSize = u.sp(15f),
                    modifier = Modifier.border(1.dp, c.line, RoundedCornerShape(u.dp(8f))).padding(horizontal = u.dp(10f), vertical = u.dp(4f)),
                )
                Spacer(Modifier.width(u.dp(12f)))
            }
            Text(name, color = c.text, fontSize = u.sp(17f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(times.format(now), color = c.text, fontSize = u.sp(20f), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = u.dp(18f)))
        }
        if (docked) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
    }
}
