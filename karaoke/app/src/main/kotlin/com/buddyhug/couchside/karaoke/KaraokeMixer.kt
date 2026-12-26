package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.Text
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.karaoke.VocalMix
import com.buddyhug.couchside.core.karaoke.VoiceMix

/** Speakers later than this, in ms, turn the singer's own voice into an echo. */
internal const val ECHO_MS = 60

/**
 * The mic mixer, over a song that keeps playing: how loud the voice is in the TV's speakers, its echo and
 * its tuning. Holding OK opens it; while it's open it takes the arrows.
 */
internal class VoiceMixer(private val model: KaraokeModel, private val scored: Boolean) {
    /** What's heard now. Kept for the profile once the key is let go. */
    var mix: VoiceMix by mutableStateOf(model.profiles.active.karaokeMix(scored))
        private set
    var open by mutableStateOf(false)
        private set
    var part by mutableIntStateOf(0)
        private set

    private var okDown = false
    private var okHeld = false

    /** Turns the mic up or down by [steps]. */
    fun turnMic(steps: Int) {
        mix = mix.copy(mic = VocalMix.level(mix.mic, steps))
    }

    fun keep() = model.setKaraokeMix(mix, scored)

    fun close() {
        open = false
    }

    /** True when [event] was the mixer's: a held OK, or any arrow or OK while it's open. A short OK is left for the song. */
    fun takes(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        when (event.key) {
            Key.DirectionCenter, Key.Enter -> {
                if (down) {
                    // The remote repeats a key that's held.
                    if (okDown && !okHeld) {
                        okHeld = true
                        open = !open
                    }
                    okDown = true
                    return true
                }
                val held = okHeld
                okDown = false
                okHeld = false
                if (held) return true
                if (open) close() else return false
            }
            Key.DirectionLeft -> if (open && down) part = (part - 1).coerceAtLeast(0)
            Key.DirectionRight -> if (open && down) part = (part + 1).coerceAtMost(2)
            Key.DirectionUp, Key.DirectionDown -> if (open) {
                if (down) change(if (event.key == Key.DirectionUp) 1 else -1) else keep()
            }
            else -> return false
        }
        return open || event.key == Key.DirectionCenter || event.key == Key.Enter
    }

    private fun change(steps: Int) {
        when (part) {
            0 -> turnMic(steps)
            1 -> mix = mix.copy(echo = VocalMix.level(mix.echo, steps))
            else -> mix = mix.copy(tune = mix.tune.moved(steps))
        }
    }
}

/**
 * The mixer along the bottom, clear of the words and of a YouTube video. [soundDelay] is how late the
 * speakers are, and [trouble] why the voice can't be heard.
 */
@Composable
internal fun MixerStrip(mixer: VoiceMixer, soundDelay: Int, trouble: String?, modifier: Modifier = Modifier) {
    BackHandler { mixer.close() }
    val mix = mixer.mix
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().background(Palette.panel, RoundedCornerShape(16.dp)), horizontalArrangement = Arrangement.SpaceBetween) {
            MixerPart("Mic", mixer.part == 0) { LevelBar(mix.mic, it) }
            MixerPart("Echo", mixer.part == 1) { LevelBar(mix.echo, it) }
            MixerPart("Tune", mixer.part == 2) { Text(mix.tune.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (it) Palette.ink else Palette.text) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            trouble ?: when {
                mix.mic == 0 -> "Up to hear your voice from the TV. Leave the mic off here if it has its own speaker."
                soundDelay > ECHO_MS -> "These speakers play about $soundDelay ms late, so you'll hear your voice after you sing."
                else -> "Left or Right to pick, Up or Down to change, OK when you're done."
            },
            fontSize = 12.sp,
            color = if (trouble != null) Palette.gold else Palette.mute,
            maxLines = 1,
        )
    }
}

@Composable
private fun MixerPart(name: String, chosen: Boolean, value: @Composable (chosen: Boolean) -> Unit) {
    Row(
        Modifier.background(if (chosen) Palette.cream else Color.Transparent, RoundedCornerShape(16.dp)).height(38.dp).width(248.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (chosen) Palette.ink else Palette.text)
        value(chosen)
    }
}

/** The USB mics plugged in, by number and name; null until the TV has said. It follows one going in or coming out. */
@Composable
internal fun rememberUsbMics(context: Context): State<List<Pair<Int, String>>?> = produceState(null, context) {
    MicPitch.plugged(context).collect { value = it }
}

/** Why the voice isn't in the speakers although it's turned up, or null when nothing's wrong. */
internal fun voiceTrouble(mix: VoiceMix, context: Context, micAllowed: Boolean, failed: String?): String? = when {
    mix.mic == 0 -> null
    failed != null -> failed
    MicPitch.usbMic(context) == null -> "No USB mic found. Plug one in to hear it from the TV."
    !micAllowed -> "Couchside Karaoke isn't allowed to use the mic. Allow it in the TV's settings, under Apps."
    else -> null
}
