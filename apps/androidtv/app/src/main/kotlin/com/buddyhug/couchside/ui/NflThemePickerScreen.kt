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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.fantasy.FantasyModel

/** Picks an NFL team's colors for the highlights, or Couchside's own. */
@Composable
fun NflThemePickerScreen(fantasy: FantasyModel, onBack: () -> Unit) {
    val active = NflTeamThemes.byCode(fantasy.settings.nflTeamTheme)
    // Starts on the colors in use, or at the top when they're further down the list.
    val focus = rememberFocusMemory(if (active.code == NflTeamThemes.Default.code) active.code else DONE)
    var selectedDiv by remember { mutableStateOf("All") }
    var previewTeam by remember(active.code) { mutableStateOf(active) }

    val visibleTeams = remember(selectedDiv) {
        if (selectedDiv == "All") listOf(NflTeamThemes.Default) + NflTeamThemes.allTeams
        else NflTeamThemes.allTeams.filter { it.division == selectedDiv }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        previewTeam.primary.copy(alpha = 0.14f),
                        Color.Transparent,
                    ),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 44.dp),
            contentPadding = PaddingValues(top = 28.dp, bottom = 44.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item("header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Team colors",
                            color = Palette.text,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Pick a team, and Couchside's highlights take its colors.",
                            color = Palette.mute,
                            fontSize = 14.sp,
                        )
                    }
                    PillButton("Done", onBack, Modifier.remembersFocus(focus, DONE))
                }
            }

            item("preview") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    previewTeam.primary.copy(alpha = 0.28f),
                                    previewTeam.secondary.copy(alpha = 0.16f),
                                    Palette.card,
                                ),
                            ),
                            RoundedCornerShape(14.dp),
                        )
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(previewTeam.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (previewTeam.code == "DEFAULT") "CS" else previewTeam.code,
                                    color = Color.Black,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    previewTeam.fullName,
                                    color = Palette.text,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    if (previewTeam.code == active.code) "In use · ${previewTeam.division}"
                                    else "OK to use it · ${previewTeam.division}",
                                    color = Palette.mute,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(22.dp).background(previewTeam.primary, CircleShape))
                            Box(Modifier.size(22.dp).background(previewTeam.secondary, CircleShape))
                        }
                    }
                }
            }

            item("divisions") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(NflTeamThemes.divisions, key = { it }) { div ->
                        val selected = div == selectedDiv
                        PillButton(div, { selectedDiv = div }, selected = selected)
                    }
                }
            }

            val rows = visibleTeams.chunked(4)
            items(rows.size, key = { "row:$selectedDiv:$it" }) { idx ->
                val chunk = rows[idx]
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    for (team in chunk) {
                        val isActive = team.code == active.code
                        FocusSurface(
                            onClick = {
                                fantasy.setNflTeamTheme(if (team.code == "DEFAULT") null else team.code)
                                previewTeam = team
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) Palette.selected else Palette.card,
                            modifier = Modifier
                                .weight(1f)
                                .height(66.dp)
                                .remembersFocus(focus, team.code)
                                .onFocusChanged { if (it.isFocused) previewTeam = team },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .background(
                                            Brush.linearGradient(listOf(team.primary, team.secondary)),
                                            CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (team.code == "DEFAULT") "CS" else team.code,
                                        color = Color.Black,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        team.name,
                                        color = RowInk.text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (isActive) "In use" else team.city.ifEmpty { "Default" },
                                        color = RowInk.mute,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    repeat(4 - chunk.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private const val DONE = "done"
