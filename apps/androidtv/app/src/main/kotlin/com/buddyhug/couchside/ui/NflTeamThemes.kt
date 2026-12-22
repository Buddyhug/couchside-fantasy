package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.fantasy.FantasyModel

/** A dark-TV-tuned color palette for Couchside Default or any of the 32 NFL franchises. */
data class NflTeamTheme(
    val code: String,
    val name: String,
    val city: String,
    val conference: String,
    val division: String,
    val primary: Color,
    val secondary: Color,
    val surfaceTint: Color = tintSurface(primary, 0.10f),
    val focusedTint: Color = tintSurface(primary, 0.22f),
) {
    val fullName: String get() = if (city.isEmpty()) name else "$city $name"
}

/** A card on the ground color, as a solid color, for menus and dialogs over other things. */
private val PANEL = Color(0xFF31343D)

private fun tintSurface(accent: Color, weight: Float): Color =
    lerp(PANEL, accent, weight)

object NflTeamThemes {
    val Default = NflTeamTheme(
        code = "DEFAULT",
        name = "Couchside Dark",
        city = "",
        conference = "Default",
        division = "Default",
        primary = Color(0xFF3CF0A0),
        secondary = Color(0xFF4AA8FF),
        surfaceTint = PANEL,
        focusedTint = Color(0xFF454853),
    )

    val allTeams: List<NflTeamTheme> = listOf(
        // AFC East
        NflTeamTheme("BUF", "Bills", "Buffalo", "AFC", "AFC East", Color(0xFF2B7BFF), Color(0xFFFF3B5C)),
        NflTeamTheme("MIA", "Dolphins", "Miami", "AFC", "AFC East", Color(0xFF00C2CB), Color(0xFFFF7A33)),
        NflTeamTheme("NE", "Patriots", "New England", "AFC", "AFC East", Color(0xFF3E6BB5), Color(0xFFE03A4F)),
        NflTeamTheme("NYJ", "Jets", "New York", "AFC", "AFC East", Color(0xFF28B463), Color(0xFFD5E8DC)),
        // AFC North
        NflTeamTheme("BAL", "Ravens", "Baltimore", "AFC", "AFC North", Color(0xFF8E5AF7), Color(0xFFF0B429)),
        NflTeamTheme("CIN", "Bengals", "Cincinnati", "AFC", "AFC North", Color(0xFFFF6B2B), Color(0xFFE8ECEF)),
        NflTeamTheme("CLE", "Browns", "Cleveland", "AFC", "AFC North", Color(0xFFFF6F2C), Color(0xFFC49A6C)),
        NflTeamTheme("PIT", "Steelers", "Pittsburgh", "AFC", "AFC North", Color(0xFFFFC72C), Color(0xFFE2E8F0)),
        // AFC South
        NflTeamTheme("HOU", "Texans", "Houston", "AFC", "AFC South", Color(0xFFE63946), Color(0xFF4B89DC)),
        NflTeamTheme("IND", "Colts", "Indianapolis", "AFC", "AFC South", Color(0xFF2D7FF9), Color(0xFFE2E8F0)),
        NflTeamTheme("JAX", "Jaguars", "Jacksonville", "AFC", "AFC South", Color(0xFF00B4B8), Color(0xFFE0B44A)),
        NflTeamTheme("TEN", "Titans", "Tennessee", "AFC", "AFC South", Color(0xFF4B92DB), Color(0xFFE63946)),
        // AFC West
        NflTeamTheme("DEN", "Broncos", "Denver", "AFC", "AFC West", Color(0xFFFF6D2C), Color(0xFF3B82F6)),
        NflTeamTheme("KC", "Chiefs", "Kansas City", "AFC", "AFC West", Color(0xFFE31837), Color(0xFFFFB81C)),
        NflTeamTheme("LV", "Raiders", "Las Vegas", "AFC", "AFC West", Color(0xFFC4CED4), Color(0xFF8C9AA6)),
        NflTeamTheme("LAC", "Chargers", "Los Angeles", "AFC", "AFC West", Color(0xFF0099FF), Color(0xFFFFC20E)),
        // NFC East
        NflTeamTheme("DAL", "Cowboys", "Dallas", "NFC", "NFC East", Color(0xFF4B8BBE), Color(0xFFC5CED6)),
        NflTeamTheme("NYG", "Giants", "New York", "NFC", "NFC East", Color(0xFF2E6CE6), Color(0xFFE53945)),
        NflTeamTheme("PHI", "Eagles", "Philadelphia", "NFC", "NFC East", Color(0xFF00A878), Color(0xFFB8C6CC)),
        NflTeamTheme("WAS", "Commanders", "Washington", "NFC", "NFC East", Color(0xFFB8334A), Color(0xFFFFB612)),
        // NFC North
        NflTeamTheme("CHI", "Bears", "Chicago", "NFC", "NFC North", Color(0xFFFF6B2B), Color(0xFF4C72B0)),
        NflTeamTheme("DET", "Lions", "Detroit", "NFC", "NFC North", Color(0xFF008CE6), Color(0xFFC8D3DC)),
        NflTeamTheme("GB", "Packers", "Green Bay", "NFC", "NFC North", Color(0xFF2FA84F), Color(0xFFFFB612)),
        NflTeamTheme("MIN", "Vikings", "Minnesota", "NFC", "NFC North", Color(0xFF8B5CF6), Color(0xFFFFC62F)),
        // NFC South
        NflTeamTheme("ATL", "Falcons", "Atlanta", "NFC", "NFC South", Color(0xFFE62E4D), Color(0xFFC4CED4)),
        NflTeamTheme("CAR", "Panthers", "Carolina", "NFC", "NFC South", Color(0xFF009CE6), Color(0xFFCBD5E1)),
        NflTeamTheme("NO", "Saints", "New Orleans", "NFC", "NFC South", Color(0xFFD9B675), Color(0xFFE2E8F0)),
        NflTeamTheme("TB", "Buccaneers", "Tampa Bay", "NFC", "NFC South", Color(0xFFE53945), Color(0xFFFF8C42)),
        // NFC West
        NflTeamTheme("ARI", "Cardinals", "Arizona", "NFC", "NFC West", Color(0xFFD92B4B), Color(0xFFFFC247)),
        NflTeamTheme("LAR", "Rams", "Los Angeles", "NFC", "NFC West", Color(0xFF1E75FF), Color(0xFFFFD100)),
        NflTeamTheme("SF", "49ers", "San Francisco", "NFC", "NFC West", Color(0xFFD92B3A), Color(0xFFD9B472)),
        NflTeamTheme("SEA", "Seahawks", "Seattle", "NFC", "NFC West", Color(0xFF69BE28), Color(0xFF4AA8FF)),
    )

    val divisions: List<String> = listOf(
        "All",
        "AFC East", "AFC North", "AFC South", "AFC West",
        "NFC East", "NFC North", "NFC South", "NFC West",
    )

    fun byCode(code: String?): NflTeamTheme {
        if (code.isNullOrBlank() || code.equals("DEFAULT", ignoreCase = true)) return Default
        return allTeams.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: Default
    }
}

/** Chillio-style frosted-glass NFL Team Theme Picker for all 32 teams + Couchside Dark. */
@Composable
fun NflThemePickerScreen(fantasy: FantasyModel, onBack: () -> Unit) {
    val active = NflTeamThemes.byCode(fantasy.settings.nflTeamTheme)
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
                        previewTeam.surfaceTint.copy(alpha = 0.72f),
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
                            "NFL Team Themes",
                            color = Color.White,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Pick any of the 32 NFL teams to re-skin highlights, glass panels, and Fantasy accents.",
                            color = Palette.mute,
                            fontSize = 14.sp,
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
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            item("preview") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    previewTeam.primary.copy(alpha = 0.28f),
                                    previewTeam.secondary.copy(alpha = 0.16f),
                                    Color(0xCC0D121C),
                                ),
                            ),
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
                                    .clip(CircleShape)
                                    .background(previewTeam.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (previewTeam.code == "DEFAULT") "CS" else previewTeam.code,
                                    color = Color.Black,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    previewTeam.fullName,
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    if (previewTeam.code == active.code) "Active theme · ${previewTeam.division}"
                                    else "Press OK to apply · ${previewTeam.division}",
                                    color = previewTeam.secondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(22.dp).clip(CircleShape).background(previewTeam.primary))
                            Box(Modifier.size(22.dp).clip(CircleShape).background(previewTeam.secondary))
                        }
                    }
                }
            }

            item("divisions") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(NflTeamThemes.divisions, key = { it }) { div ->
                        val selected = div == selectedDiv
                        Surface(
                            onClick = { selectedDiv = div },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (selected) previewTeam.primary else Color(0x99121826),
                                focusedContainerColor = Color.White,
                                contentColor = if (selected) Color.Black else Color.White,
                                focusedContentColor = Color.Black,
                            ),
                        ) {
                            Text(
                                div,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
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
                        Surface(
                            onClick = {
                                fantasy.setNflTeamTheme(if (team.code == "DEFAULT") null else team.code)
                                previewTeam = team
                            },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = team.surfaceTint.copy(alpha = 0.88f),
                                focusedContainerColor = team.focusedTint,
                                contentColor = Color.White,
                                focusedContentColor = Color.White,
                            ),
                            border = ClickableSurfaceDefaults.border(
                                border = Border(
                                    BorderStroke(
                                        if (isActive) 2.dp else 1.dp,
                                        if (isActive) team.primary else Color(0x26FFFFFF),
                                    ),
                                ),
                                focusedBorder = Border(BorderStroke(2.5.dp, team.primary)),
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(86.dp)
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
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(listOf(team.primary, team.secondary)),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (team.code == "DEFAULT") "CS" else team.code,
                                        color = Color.Black,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        team.name,
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (isActive) "✓ Active" else team.city.ifEmpty { "Default" },
                                        color = if (isActive) team.primary else Palette.mute,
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
