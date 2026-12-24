package com.buddyhug.couchside.ui

import androidx.compose.foundation.text.LocalBackgroundTextMeasurementExecutor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Dynamic Couchside color palette. Defaults to Couchside Dark and updates live
 * whenever the user picks one of the 32 NFL team themes.
 */
object Palette {
    var activeTeam by mutableStateOf(NflTeamThemes.Default)
        private set

    /** The ground every screen but the players sits on. */
    val background = Color(0xFF1D2029)

    /** A row or tile on the ground, or on a [panel]. */
    val card = Color(0x1CFFFFFF)

    /** The tab, folder or filter in use, while the remote is elsewhere. */
    val selected = Color(0x38FFFFFF)

    /** What the remote is on, and the text on it ([RowInk]). */
    val cream = Color(0xFFF4EAD9)
    val ink = Color(0xFF211D18)

    /** A menu or dialog over other things, so it isn't see-through. */
    val panel: Color get() = activeTeam.surfaceTint
    val panelFocused: Color get() = activeTeam.focusedTint
    val line = Color(0x24FFFFFF)
    val text = Color(0xFFF5F5F8)
    val mute = Color(0xFFB6B8C4)
    val dim = Color(0xFF8F92A0)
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
        CompositionLocalProvider(
            LocalContentColor provides Palette.text,
            // Material spaces its letters out for Roboto; Quicksand is already open.
            LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Quicksand, letterSpacing = 0.sp),
            LocalBackgroundTextMeasurementExecutor provides TextAhead,
            content = content,
        )
    }
}

/** Measures the words of texts on their way to the screen, so the main thread finds that done. */
private val TextAhead: Executor = Executors.newSingleThreadExecutor { Thread(it, "text-ahead").apply { isDaemon = true } }
