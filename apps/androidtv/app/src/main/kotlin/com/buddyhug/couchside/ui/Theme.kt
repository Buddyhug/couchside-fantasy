package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/** The colors of design/mockup.html. */
object Palette {
    val background = Color(0xFF000000)
    val panel = Color(0xFF0E121A)
    val panelFocused = Color(0xFF1A2230)
    val line = Color(0x14FFFFFF)
    val text = Color(0xFFEEF2F7)
    val mute = Color(0xFF8A95A8)
    val dim = Color(0xFF5B6577)
    val accent = Color(0xFF3CF0A0)
    val accent2 = Color(0xFF4AA8FF)
    val hot = Color(0xFFFF4D6D)
    val gold = Color(0xFFFFD54A)
}

@Composable
fun CouchsideTheme(content: @Composable () -> Unit) {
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
