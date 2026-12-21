package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsStandings
import com.buddyhug.couchside.core.sports.StandingsRow

private val CELL = 62.dp
private val NAME_COLOR = Color(0xFF9AA8BE)

/**
 * The Sports tab's standings: a button per [leagues] (id to label) and that league's tables,
 * from the bridge ([load]). Rows take focus so the remote can scroll them, and OK follows or
 * unfollows the team. The core decides the order and what's hidden ([SportsStandings.forTv]).
 */
@Composable
fun SportsStandingsDialog(
    leagues: List<Pair<String, String>>,
    initial: String,
    followed: Set<String>,
    hidden: Set<String>,
    load: suspend (String) -> SportsStandings?,
    onFollow: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var league by remember { mutableStateOf(initial) }
    var standings by remember { mutableStateOf<SportsStandings?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(league) {
        standings = null
        failed = false
        // Ordered once, as it opens: following a team from here shouldn't move the table under the focus.
        val read = load(league)?.forTv(followed, hidden)
        standings = read
        failed = read == null
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .width(820.dp)
                .height(490.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0E121A))
                .border(1.dp, Palette.line, RoundedCornerShape(18.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(4.dp)) {
                items(leagues, key = { it.first }) { (id, label) ->
                    FocusSurface(
                        onClick = { league = id },
                        shape = RoundedCornerShape(999.dp),
                        color = if (id == league) Palette.accent.copy(alpha = 0.22f) else Palette.panel,
                    ) {
                        Text(
                            label,
                            color = Palette.text, fontSize = 14.sp,
                            fontWeight = if (id == league) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            val shown = standings
            when {
                shown != null -> LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(4.dp)) {
                    shown.groups.forEachIndexed { g, group ->
                        item("group:$g") { Header(group.name, group.columns, first = g == 0) }
                        itemsIndexed(group.rows, key = { _, row -> "$g:${row.id}:${row.abbr}" }) { i, row ->
                            val key = SportsFollows.key(shown.league, row.abbr)
                            TeamRow(i + 1, row, isFollowed = key in followed, onClick = { onFollow(key) })
                        }
                    }
                }
                failed -> Text(
                    "No standings right now. The bridge couldn't get them from ESPN, or it needs an update.",
                    color = Palette.mute, fontSize = 15.sp, modifier = Modifier.padding(8.dp),
                )
                else -> Text("Getting the standings…", color = Palette.mute, fontSize = 15.sp, modifier = Modifier.padding(8.dp))
            }
        }
    }
}

@Composable
private fun Header(name: String, columns: List<String>, first: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (first) 0.dp else 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name.uppercase(),
            color = NAME_COLOR, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.2.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        for (column in columns) Cell(column, NAME_COLOR, bold = true)
    }
}

@Composable
private fun TeamRow(place: Int, row: StandingsRow, isFollowed: Boolean, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (isFollowed) Palette.gold.copy(alpha = 0.12f) else Palette.panel,
        modifier = Modifier.fillMaxWidth(),
    ) { focused ->
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$place", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.width(28.dp))
            Text(
                (if (isFollowed) "★ " else "") + row.name.ifBlank { row.abbr } + (if (focused) (if (isFollowed) "  · OK to unfollow" else "  · OK to follow") else ""),
                color = if (isFollowed) Palette.gold else Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            for (cell in row.cells) Cell(cell, Palette.text, bold = false)
        }
    }
}

@Composable
private fun Cell(text: String, color: Color, bold: Boolean) {
    Text(
        text,
        color = color, fontSize = if (bold) 11.sp else 14.sp, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Medium,
        textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(CELL),
    )
}
