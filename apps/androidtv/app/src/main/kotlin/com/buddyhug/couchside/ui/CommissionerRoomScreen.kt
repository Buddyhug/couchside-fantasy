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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.CommissionerPost
import com.buddyhug.couchside.fantasy.FantasyModel
import kotlinx.coroutines.launch

/** TV screen for reading Commissioner's Room league updates, power rankings, and rule notes. */
@Composable
fun CommissionerRoomScreen(fantasy: FantasyModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = rememberFocusMemory(DONE)
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        refreshing = true
        fantasy.refreshCommissionerPosts()
        refreshing = false
    }

    val posts = fantasy.commissionerPosts
    val polls = fantasy.commissionerPolls
    val bets = fantasy.sideBets
    val postUrl = fantasy.bridge?.let { com.buddyhug.couchside.core.fantasy.BridgeHttp.display(it) + "/commissioner" }

    Box(
        modifier = Modifier
            .fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp),
            contentPadding = PaddingValues(top = 28.dp, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Commissioner's Room",
                            color = Palette.text,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (postUrl != null) "Post league updates from your phone at $postUrl"
                            else "Pair your Fantasy Bridge to view Commissioner updates.",
                            color = Palette.mute,
                            fontSize = 14.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(if (refreshing) "Refreshing…" else "Refresh", {
                            scope.launch {
                                refreshing = true
                                fantasy.refreshCommissionerPosts()
                                refreshing = false
                            }
                        })
                        PillButton("Done", onBack, Modifier.remembersFocus(focus, DONE))
                    }
                }
            }

            if (polls.isNotEmpty()) {
                item("polls-hdr") {
                    SectionHeader("League polls · OK to vote")
                }
                items(polls, key = { "poll:${it.id}" }) { poll ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Palette.card)
                            .padding(16.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(poll.question, color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text("${poll.totalVotes} votes", color = Palette.mute, fontSize = 12.sp)
                            }
                            poll.options.forEachIndexed { idx, opt ->
                                val count = poll.counts.getOrElse(idx) { 0 }
                                val frac = if (poll.totalVotes > 0) (count.toFloat() / poll.totalVotes.toFloat()).coerceIn(0f, 1f) else 0f
                                val pct = (frac * 100).toInt()
                                FocusSurface(onClick = { scope.launch { fantasy.voteCommissionerPoll(poll.id, idx) } }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(opt, color = RowInk.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                            Text("$count ($pct%)", color = RowInk.mute, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                        ProgressBar(frac, Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bets.isNotEmpty()) {
                item("bets-hdr") {
                    SectionHeader("Friendly side bets")
                }
                items(bets, key = { "bet:${it.id}" }) { bet ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Palette.card)
                            .padding(16.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (bet.opponent.isNotBlank()) "${bet.proposer} vs ${bet.opponent}" else "${bet.proposer} · anyone can take it",
                                    color = Palette.mute,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    when (bet.status) {
                                        "settled" -> if (bet.winner.isBlank()) "Settled" else "${bet.winner} won"
                                        "accepted" -> "On · ${bet.stakes}"
                                        else -> "Open · ${bet.stakes}"
                                    },
                                    color = if (bet.status == "settled") Palette.gold else Palette.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(bet.title, color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            if (bet.status == "open") {
                                PillButton("Take the bet", { scope.launch { fantasy.acceptSideBet(bet.id) } })
                            } else if (bet.status == "accepted") {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    PillButton("${bet.proposer} won", { scope.launch { fantasy.settleSideBet(bet.id, bet.proposer) } })
                                    if (bet.opponent.isNotBlank()) {
                                        PillButton("${bet.opponent} won", { scope.launch { fantasy.settleSideBet(bet.id, bet.opponent) } })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (posts.isEmpty()) {
                item("empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Palette.card)
                            .padding(20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "No league updates yet",
                                color = Palette.text,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (postUrl != null) {
                                    "Open $postUrl on your phone or laptop to post weekly power rankings, trade notes, and Sunday reminders."
                                } else {
                                    "Connect your Fantasy Bridge first, then open /commissioner on your phone to publish league updates."
                                },
                                color = Palette.mute,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                            )
                        }
                    }
                }
            } else {
                items(posts, key = { it.id }) { post ->
                    CommissionerPostCard(post)
                }
            }
        }
    }
}

@Composable
fun CommissionerPostCard(post: CommissionerPost) {
    val categoryColor = when (post.category) {
        "alert" -> RowInk.hot
        "rankings" -> RowInk.gold
        "trade" -> RowInk.accent
        else -> RowInk.accent2
    }
    val categoryLabel = when (post.category) {
        "rankings" -> "Power rankings"
        "trade" -> "Trades and waivers"
        "rules" -> "Rules and deadlines"
        "alert" -> "Urgent"
        else -> "League update"
    }
    FocusSurface(onClick = {}, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (post.pinned) "Pinned · $categoryLabel" else categoryLabel, color = categoryColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    buildString {
                        append(post.author)
                        if (post.createdAt.length >= 10) {
                            append(" · ")
                            append(post.createdAt.substring(0, 10))
                        }
                    },
                    color = RowInk.mute,
                    fontSize = 12.sp,
                )
            }
            Text(
                post.title,
                color = RowInk.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                post.body,
                color = RowInk.mute,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

private const val DONE = "done"
