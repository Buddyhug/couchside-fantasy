package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/**
 * A button on a player's bar. The players keep the remote's keys to
 * themselves, so these never take focus: the player says which one is lit,
 * and runs [onClick] when OK is pressed on it.
 */
internal class BarButton(
    /** Shown beside the icon on a [wide] button, and read out for a round one. */
    val label: String,
    val icon: String,
    /** With its label, on the right. The others are round, on the left. */
    val wide: Boolean = false,
    val filled: Boolean = false,
    val onClick: () -> Unit,
)

internal object BarIcon {
    const val PAUSE = "M8.5 5.5v13M15.5 5.5v13"
    const val PLAY = "M8 5.5v13l10.5-6.5z"
    const val BACK = "M11 7l-6 5 6 5M19 7l-6 5 6 5"
    const val RESTART = "M4.5 12a7.5 7.5 0 1 0 2.800-5.600M7 2.500v5h5"
    const val NEXT = "M6 5.500v13l9-6.500zM18 5.500v13"
    const val STAR = "M12 3l2.800 5.800 6.200.900-4.500 4.400 1 6.300L12 17.500 6.500 20.400l1-6.300L3 9.700l6.200-.900z"
    const val CAPTIONS = "M3 6h18v12H3zM7 13h4M14 13h3M7 10h2M12 10h5"
    const val TROPHY = "M8 4h8v5a4 4 0 0 1-8 0zM8 6H4c0 3 2 4 4 4M16 6h4c0 3-2 4-4 4M12 13v4M8 20h8M10 17h4"
    const val CHAT = "M4 5h16v11H9l-5 4z"
    const val LIST = "M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"
    const val SLIDERS = "M4 8h9M17 8h3M4 16h3M11 16h9M15 10a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM9 18a2 2 0 1 0 0-4 2 2 0 0 0 0 4z"
}

/** The bottom of a player: dark well before the first line of text, so it reads over a bright picture. */
@Composable
internal fun PlayerShade(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ground = Color(0xFF14161C)
    Box(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(0f to ground.copy(alpha = 0f), 0.35f to ground.copy(alpha = 0.66f), 1f to ground.copy(alpha = 0.96f)),
            ),
    ) {
        Column(Modifier.padding(start = 48.dp, end = 48.dp, top = 76.dp, bottom = 26.dp), content = content)
    }
}

/** How far along something is, with a time at each end. [lit] while Left and Right move through it. */
@Composable
internal fun PlayerTimeline(start: String, end: String, fraction: Float, color: Color, modifier: Modifier = Modifier, lit: Boolean = false) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Text(start, color = Palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Box(Modifier.weight(1f).height(12.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0x59FFFFFF)))
            Row(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(color))
                if (lit) Box(Modifier.size(12.dp).clip(CircleShape).background(Palette.cream))
            }
        }
        Text(end, color = Palette.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** A player's buttons: the round ones left, the ones with labels right. The one at [at] is lit. */
@Composable
internal fun PlayerButtons(buttons: List<BarButton>, at: Int?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (wide in listOf(false, true)) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                buttons.forEachIndexed { index, button ->
                    if (button.wide == wide) PlayerButton(button, lit = index == at)
                }
            }
        }
    }
}

@Composable
private fun PlayerButton(button: BarButton, lit: Boolean) {
    val ink = if (lit) Palette.ink else Palette.text
    Row(
        Modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(if (lit) Palette.cream else Color(0xD9262730))
            .then(if (button.wide) Modifier.padding(horizontal = 13.dp) else Modifier.padding(horizontal = 8.dp).semantics { contentDescription = button.label }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LineIcon(button.icon, 16.dp, ink, filled = button.filled)
        if (button.wide) Text(button.label, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
