package com.buddyhug.couchside.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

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
