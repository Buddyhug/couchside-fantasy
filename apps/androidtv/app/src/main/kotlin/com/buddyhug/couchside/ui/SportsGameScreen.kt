package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.sports.GameCard
import com.buddyhug.couchside.core.sports.GamePageLeader
import com.buddyhug.couchside.core.sports.GamePageTeam
import com.buddyhug.couchside.core.sports.SportsColors
import com.buddyhug.couchside.core.sports.SportsDrives
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGamePage
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsTeam
import kotlinx.coroutines.launch

private val PAGE = Color(0xFF1D2029)
private val GLASS = Color(0xCC2B2D37)
private val SOFT = Color(0xFFC6C8D2)

/**
 * A game's page, over the whole screen in both teams' colors: the score and Watch, then its
 * channels, its top players, the score by period, and following either team or hiding its scores.
 */
@Composable
internal fun SportsGameScreen(
    row: SportsRow,
    page: SportsGamePage,
    card: GameCard,
    picked: Boolean,
    pickedCount: Int,
    followed: Set<String>,
    hidden: Set<String>,
    onFollow: (String) -> Unit,
    onHide: (String) -> Unit,
    loadDrives: suspend (league: String, game: String) -> SportsDrives?,
    onWatch: (ChannelMatch?) -> Unit,
    onMultiview: (() -> Unit)?,
    onOpenMultiview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val game = row.game
    val list = rememberLazyListState()
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
        val away = argb(SportsColors.backdrop(game.away.color)) ?: Color(0xFF1B2431)
        val home = argb(SportsColors.backdrop(game.home.color)) ?: Color(0xFF232D3C)
        Box(
            Modifier.fillMaxSize().background(PAGE).drawBehind {
                drawRect(home)
                val split = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width * 0.69f, 0f)
                    lineTo(size.width * 0.49f, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(split, away)
                drawRect(Brush.horizontalGradient(0f to PAGE.copy(alpha = 0.72f), 0.42f to PAGE.copy(alpha = 0.3f), 0.68f to Color.Transparent))
                drawRect(Brush.verticalGradient(0.4f to Color.Transparent, 0.85f to PAGE.copy(alpha = 0.92f), 1f to PAGE))
                // Dims as the page scrolls, so what's below the score reads on any color.
                val scrolled = if (list.firstVisibleItemIndex > 0) 1f else (list.firstVisibleItemScrollOffset / 300f).coerceAtMost(1f)
                drawRect(PAGE, alpha = scrolled * 0.7f)
            },
        ) {
            val scope = rememberCoroutineScope()
            LazyColumn(state = list, contentPadding = PaddingValues(top = 48.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                item("score") {
                    Box(
                        Modifier
                            // A TV list scrolls what has focus toward its middle, which would push the score off the top.
                            .onFocusChanged { if (it.hasFocus) scope.launch { withFrameNanos { }; list.animateScrollToItem(0) } }
                            .fillMaxWidth()
                            .padding(horizontal = 48.dp),
                    ) {
                        Row(Modifier.align(Alignment.CenterEnd).padding(bottom = 60.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                            TeamCrest(game.away, 132.dp)
                            TeamCrest(game.home, 132.dp)
                        }
                        Column(Modifier.widthIn(max = 520.dp).padding(top = 72.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(listOfNotNull(row.leagueLabel, page.place).joinToString(" · "), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Column {
                                ScoreLine(game.away, page.away, behind = trails(page.away, page.home))
                                ScoreLine(game.home, page.home, behind = trails(page.home, page.away))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (page.status.isNotBlank()) {
                                    Text(
                                        page.status,
                                        color = if (card.isLive) Color(0xFF1C0007) else Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                        modifier = Modifier.clip(CircleShape).background(if (card.isLive) Palette.hot else PAGE).padding(horizontal = 12.dp, vertical = 4.dp),
                                    )
                                }
                                if (row.followed) Text("★ You follow the ${row.followedTeams.joinToString(" and ") { it.name.ifBlank { it.abbr } }}", color = Palette.gold, fontSize = 14.sp, maxLines = 1)
                            }
                            card.yours?.let { Text("Yours: $it", color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            card.theirs?.let { Text("Theirs: $it", color = SPORTS_OPP, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                val best = row.bestChannel
                                if (best != null) {
                                    PillButton("Watch on ${best.channelName.take(28)}", { onWatch(null) }, Modifier.focusRequester(first), primary = true)
                                    onMultiview?.let { PillButton(if (picked) "✓ In Multiview" else "Add to Multiview", it) }
                                } else {
                                    PillButton("Back to games", onDismiss, Modifier.focusRequester(first))
                                    card.where?.let { Text(it, color = SOFT, fontSize = 14.sp, modifier = Modifier.align(Alignment.CenterVertically)) }
                                }
                                if (pickedCount >= 2) PillButton("Open Multiview ($pickedCount)", onOpenMultiview)
                            }
                        }
                    }
                }
                if (row.channels.isNotEmpty()) {
                    item("channels") {
                        PageShelf("Channels") {
                            LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(row.channels, key = { "${it.sourceId}:${it.channelId}" }) { match -> ChannelTile(match, onClick = { onWatch(match) }) }
                            }
                        }
                    }
                }
                if (game.hasDriveChart()) {
                    item("drives") { DriveChartShelf(game, loadDrives) }
                }
                if (page.leaders.isNotEmpty()) {
                    item("leaders") {
                        PageShelf(page.leadersTitle) {
                            Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                for (leader in page.leaders.take(6)) {
                                    LeaderTile(leader, if (leader.abbr == game.away.abbr) game.away else game.home, Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                item("details") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Details(game.away, game.home, page, Modifier.weight(1f))
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(GLASS).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Teams", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            for (team in listOf(game.away, game.home)) {
                                val key = SportsFollows.key(game.league, team.abbr)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TeamCrest(team, 32.dp)
                                    Text(team.name.ifBlank { team.abbr }, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    PillButton(if (key in followed) "★ Following" else "Follow", { onFollow(key) })
                                    PillButton(if (key in hidden) "Show scores" else "Hide scores", { onHide(key) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun trails(team: GamePageTeam, other: GamePageTeam): Boolean = (team.score ?: 0) < (other.score ?: 0)

@Composable
private fun PageShelf(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 48.dp))
        content()
    }
}

@Composable
private fun ScoreLine(team: SportsTeam, line: GamePageTeam, behind: Boolean) {
    val color = if (behind) SOFT else Color.White
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            (team.rank?.let { "#$it " } ?: "") + team.name.ifBlank { team.abbr },
            color = color, fontSize = 34.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(270.dp),
        )
        line.score?.let { Text("$it", color = color, fontSize = 40.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        line.record?.let { Text(it, color = SOFT, fontSize = 14.sp, maxLines = 1) }
    }
}

@Composable
private fun ChannelTile(match: ChannelMatch, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = Color(0xE63A3C46), modifier = Modifier.width(212.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(match.channelName, color = RowInk.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    FantasyGuide.channelNumber(match.channelNumber)?.let { "Ch $it" },
                    if (match.confidence < 0.5) "the network ESPN lists" else "in the guide",
                ).joinToString(" · "),
                color = RowInk.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LeaderTile(leader: GamePageLeader, team: SportsTeam, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        TeamCrest(team, 56.dp)
        Spacer(Modifier.height(6.dp))
        Text(leader.name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(listOf(leader.stat, leader.label).filter { it.isNotBlank() }.joinToString(" "), color = SOFT, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Details(away: SportsTeam, home: SportsTeam, page: SportsGamePage, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(GLASS).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (page.periods.isEmpty()) "Game details" else "Score by period", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (page.periods.isNotEmpty()) {
            PeriodLine("", page.periods, "Total", SOFT)
            PeriodLine(away.abbr, page.away.periods, page.away.score?.toString().orEmpty(), Palette.text)
            PeriodLine(home.abbr, page.home.periods, page.home.score?.toString().orEmpty(), Palette.text)
        }
        page.networks?.let { DetailLine("TV", it) }
        page.line?.let { DetailLine("Line", it) }
        page.place?.let { DetailLine("Where", it) }
    }
}

@Composable
private fun PeriodLine(name: String, cells: List<String>, total: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(48.dp))
        for (cell in cells) Text(cell, color = color, fontSize = 13.sp, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Text(total, color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = SOFT, fontSize = 13.sp, modifier = Modifier.width(48.dp))
        Text(value, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
