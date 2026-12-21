package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.CommissionerPost
import com.buddyhug.couchside.fantasy.FantasyModel
import kotlinx.coroutines.launch

/** TV screen for reading Commissioner's Room league updates, power rankings, and rule notes. */
@Composable
fun CommissionerRoomScreen(fantasy: FantasyModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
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
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Palette.panel.copy(alpha = 0.78f), Color(0xFF070A10), Color(0xFF04060A)),
                ),
            ),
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
                            "🏛️ Commissioner's Room",
                            color = Color.White,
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
                        Surface(
                            onClick = {
                                scope.launch {
                                    refreshing = true
                                    fantasy.refreshCommissionerPosts()
                                    refreshing = false
                                }
                            },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = Color(0x99121826),
                                focusedContainerColor = Palette.accent,
                                contentColor = Color.White,
                                focusedContentColor = Color.Black,
                            ),
                        ) {
                            Text(
                                if (refreshing) "Refreshing…" else "Refresh",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                        Surface(
                            onClick = onBack,
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = Color(0x99121826),
                                focusedContainerColor = Color.White,
                                contentColor = Color.White,
                                focusedContentColor = Color.Black,
                            ),
                        ) {
                            Text(
                                "Done",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }

            if (polls.isNotEmpty()) {
                item("polls-hdr") {
                    Text("🗳️ League Polls (Press OK to Vote)", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                items(polls, key = { "poll:${it.id}" }) { poll ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Palette.panel.copy(alpha = 0.88f))
                            .padding(20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(poll.question, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text("${poll.totalVotes} votes", color = Palette.mute, fontSize = 12.sp)
                            }
                            poll.options.forEachIndexed { idx, opt ->
                                val count = poll.counts.getOrElse(idx) { 0 }
                                val frac = if (poll.totalVotes > 0) (count.toFloat() / poll.totalVotes.toFloat()).coerceIn(0f, 1f) else 0f
                                val pct = (frac * 100).toInt()
                                Surface(
                                    onClick = { scope.launch { fantasy.voteCommissionerPoll(poll.id, idx) } },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Color(0x880C111B),
                                        focusedContainerColor = Palette.panelFocused,
                                        contentColor = Color.White,
                                        focusedContentColor = Color.White,
                                    ),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(BorderStroke(1.dp, Color(0x22FFFFFF))),
                                        focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(opt, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                            Text("$count ($pct%)", color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x22FFFFFF))) {
                                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(Palette.accent))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bets.isNotEmpty()) {
                item("bets-hdr") {
                    Text("🤝 Friendly Side Bets", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                items(bets, key = { "bet:${it.id}" }) { bet ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Palette.panel.copy(alpha = 0.88f))
                            .padding(20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (bet.opponent.isNotBlank()) "${bet.proposer} vs ${bet.opponent}" else "${bet.proposer} · Open Challenge",
                                    color = Palette.accent2,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    when (bet.status) {
                                        "settled" -> "🏆 ${bet.winner.ifBlank { "Settled" }}"
                                        "accepted" -> "ACTIVE · ${bet.stakes}"
                                        else -> "OPEN · ${bet.stakes}"
                                    },
                                    color = if (bet.status == "settled") Palette.gold else Palette.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Text(bet.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            if (bet.status == "open") {
                                Surface(
                                    onClick = { scope.launch { fantasy.acceptSideBet(bet.id) } },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Palette.accent.copy(alpha = 0.22f),
                                        focusedContainerColor = Palette.accent,
                                        contentColor = Color.White,
                                        focusedContentColor = Color.Black,
                                    ),
                                ) {
                                    Text(
                                        "Accept Challenge",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    )
                                }
                            } else if (bet.status == "accepted") {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Surface(
                                        onClick = { scope.launch { fantasy.settleSideBet(bet.id, bet.proposer) } },
                                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = Color(0x880C111B),
                                            focusedContainerColor = Palette.gold,
                                            contentColor = Color.White,
                                            focusedContentColor = Color.Black,
                                        ),
                                    ) {
                                        Text(
                                            "🏆 ${bet.proposer} Won",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        )
                                    }
                                    if (bet.opponent.isNotBlank()) {
                                        Surface(
                                            onClick = { scope.launch { fantasy.settleSideBet(bet.id, bet.opponent) } },
                                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                            colors = ClickableSurfaceDefaults.colors(
                                                containerColor = Color(0x880C111B),
                                                focusedContainerColor = Palette.gold,
                                                contentColor = Color.White,
                                                focusedContentColor = Color.Black,
                                            ),
                                        ) {
                                            Text(
                                                "🏆 ${bet.opponent} Won",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            )
                                        }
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
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0x99121826))
                            .padding(28.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "No league updates yet",
                                color = Color.White,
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
        "alert" -> Palette.hot
        "rankings" -> Palette.gold
        "trade" -> Palette.accent
        else -> Palette.accent2
    }
    val categoryLabel = when (post.category) {
        "rankings" -> "Power Rankings"
        "trade" -> "Trade / Waivers"
        "rules" -> "Rules & Deadlines"
        "alert" -> "Urgent Alert"
        else -> "League Update"
    }
    Surface(
        onClick = {},
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Palette.panel.copy(alpha = 0.88f),
            focusedContainerColor = Palette.panelFocused,
            contentColor = Palette.text,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(
                    if (post.pinned) 1.5.dp else 1.dp,
                    if (post.pinned) Palette.gold.copy(alpha = 0.6f) else Color(0x22FFFFFF),
                ),
            ),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (post.pinned) {
                    Text(
                        "📌 PINNED",
                        color = Palette.gold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Palette.gold.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Text(
                    categoryLabel.uppercase(),
                    color = categoryColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(categoryColor.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    buildString {
                        append(post.author)
                        if (post.createdAt.length >= 10) {
                            append(" · ")
                            append(post.createdAt.substring(0, 10))
                        }
                    },
                    color = Palette.mute,
                    fontSize = 12.sp,
                )
            }
            Text(
                post.title,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                post.body,
                color = Color(0xFFD8E1EE),
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
            Spacer(Modifier.height(2.dp))
        }
    }
}
