package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.fantasy.GameSheet

/**
 * The stats sheet over the video (DIRECTV's Sports Mode, "Catch up" on a late tune-in): score and
 * situation, the game's key plays so far, and the players of your matchup in it. Back closes it.
 */
@Composable
fun GameSheetOverlay(sheet: GameSheet, title: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier
                .padding(36.dp)
                .width(520.dp)
                .clip(shape)
                .background(Color(0xF2080A0E))
                .border(1.dp, Palette.line, shape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title.uppercase(), color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
            Text(sheet.scoreLine, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(sheet.statusLine, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                sheet.situation?.let { Text(it, color = Palette.mute, fontSize = 15.sp) }
            }
            sheet.lineText?.let { Text(it, color = Palette.mute, fontSize = 13.sp) }
            Spacer(Modifier.height(4.dp))
            Text("KEY PLAYS", color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            if (sheet.plays.isEmpty()) {
                Text("Nothing big yet. Scores, red-zone trips and turnovers show here.", color = Palette.dim, fontSize = 13.sp)
            }
            sheet.plays.forEach { play ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(play.badge, fontSize = 14.sp)
                    Text(
                        play.text,
                        color = Color.White,
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    play.points?.let {
                        Text(
                            it,
                            color = when (play.mine) {
                                true -> Palette.accent
                                false -> Palette.hot
                                null -> Palette.mute
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            if (sheet.players.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("YOUR MATCHUP IN THIS GAME", color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                sheet.players.forEach { p ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (p.mine) "●" else "○", color = if (p.mine) Palette.accent else Palette.hot, fontSize = 12.sp)
                        Text(
                            "${p.name} · ${p.pos}" + (p.line?.let { " · $it" } ?: ""),
                            color = Color.White,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(String.format(java.util.Locale.US, "%.1f", p.points), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text("Back closes", color = Palette.dim, fontSize = 11.sp)
        }
    }
}
