package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Dynamic Couchside color palette. Defaults to Couchside Dark and updates live
 * whenever the user picks one of the 32 NFL team themes.
 */
object Palette {
    var activeTeam by mutableStateOf(NflTeamThemes.Default)
        private set

    val background = Color(0xFF000000)
    val panel: Color get() = activeTeam.surfaceTint
    val panelFocused: Color get() = activeTeam.focusedTint
    val line = Color(0x14FFFFFF)
    val text = Color(0xFFEEF2F7)
    val mute = Color(0xFF8A95A8)
    val dim = Color(0xFF5B6577)
    val accent: Color get() = activeTeam.primary
    val accent2: Color get() = activeTeam.secondary
    val hot = Color(0xFFFF4D6D)
    val gold = Color(0xFFFFD54A)

    fun applyTheme(teamCode: String?) {
        val target = NflTeamThemes.byCode(teamCode)
        if (activeTeam.code != target.code) activeTeam = target
    }
}

@Composable
fun CouchsideTheme(teamCode: String? = null, content: @Composable () -> Unit) {
    Palette.applyTheme(teamCode)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent,
            onPrimary = Color.Black,
            background = Palette.background,
            onBackground = Palette.text,
            surface = Palette.panel,
            onSurface = Palette.text,
            onSurfaceVariant = Palette.mute,
            error = Palette.hot,
        ),
    ) {
        CompositionLocalProvider(LocalContentColor provides Palette.text, content = content)
    }
}
