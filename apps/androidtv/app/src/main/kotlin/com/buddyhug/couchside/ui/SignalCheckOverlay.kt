package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.SignalCheck
import com.buddyhug.couchside.core.SignalReading
import com.buddyhug.couchside.core.SignalVerdict
import com.buddyhug.couchside.playback.LivePlayback
import kotlinx.coroutines.delay

private val SignalGreen = Color(0xFF3CF0A0)

/**
 * Signal check: what the player is really decoding and whether trouble is the stream or the Shield.
 * Off until picked from the player's menu. It reads the player once a second itself, so nothing
 * else in the player redraws with it.
 */
@Composable
fun SignalCheckOverlay(playback: LivePlayback, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val reading by produceState<SignalReading?>(null, playback) {
        while (true) {
            value = playback.signalReading(view.display?.refreshRate ?: 0f)
            delay(1_000)
        }
    }
    val r = reading ?: return
    val verdict = SignalCheck.verdict(r)
    val tone = when (verdict) {
        SignalVerdict.Healthy -> SignalGreen
        SignalVerdict.Waiting -> Palette.mute
        SignalVerdict.StreamStarving -> Palette.hot
        SignalVerdict.ShieldStruggling -> Palette.gold
    }
    Column(
        modifier
            .width(380.dp)
            .clip18()
            .background(Color(0xE61D2029))
            .border(1.dp, Palette.line, RoundedCornerShape(18.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("SIGNAL CHECK", color = Palette.dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = Quicksand, letterSpacing = 1.5.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(12.dp).background(tone, CircleShape))
            Text(verdict.title, color = tone, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = Quicksand)
        }
        Text(verdict.detail, color = Palette.mute, fontSize = 12.sp, fontFamily = Quicksand, modifier = Modifier.padding(bottom = 6.dp))
        val size = if (r.videoHeight > 0) "${r.videoWidth}×${r.videoHeight}" else "—"
        val fps = if (r.frameRate > 1f) "${SignalCheck.rateText(r.frameRate)} fps" else "—"
        Stat("Picture", "$size · $fps")
        Stat("Screen", if (r.displayHz > 1f) "${SignalCheck.rateText(r.displayHz)} Hz" else "—")
        Stat(
            "Dropped frames",
            "${r.recentDropped} in 30 s · ${r.totalDropped} total",
            if (verdict == SignalVerdict.ShieldStruggling) tone else Palette.text,
        )
        Stat(
            "Buffer",
            if (r.playing || r.bufferMs > 0) "%.1f s".format(java.util.Locale.US, r.bufferMs / 1000.0) else "—",
            if (verdict == SignalVerdict.StreamStarving) tone else Palette.text,
        )
        Stat("Stream", SignalCheck.mbps(r.streamBitrateBps) ?: "bitrate not stated")
        Stat("Connection", SignalCheck.mbps(r.bandwidthBps) ?: "measuring…")
        Stat("Rebuffers", "${r.recentRebuffers} in 30 s · ${r.totalRebuffers} total")
    }
}

@Composable
private fun Stat(label: String, value: String, valueColor: Color = Palette.text) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Palette.mute, fontSize = 13.sp, fontFamily = Quicksand)
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = Quicksand)
    }
}

private fun Modifier.clip18() = this.then(Modifier.clip(RoundedCornerShape(18.dp)))
