package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SignalCheckTests {
    private val ok = SignalReading(playing = true, videoWidth = 1920, videoHeight = 1080, frameRate = 59.94f, displayHz = 59.94f, bufferMs = 8_000)

    @Test fun `nothing playing yet is waiting`() {
        assertEquals(SignalVerdict.Waiting, SignalCheck.verdict(SignalReading(playing = false)))
    }

    @Test fun `a full buffer and no drops is healthy`() {
        assertEquals(SignalVerdict.Healthy, SignalCheck.verdict(ok))
    }

    @Test fun `a low buffer is the stream starving`() {
        assertEquals(SignalVerdict.StreamStarving, SignalCheck.verdict(ok.copy(bufferMs = 400)))
    }

    @Test fun `a recent rebuffer is the stream starving`() {
        assertEquals(SignalVerdict.StreamStarving, SignalCheck.verdict(ok.copy(recentRebuffers = 1)))
    }

    @Test fun `measured bandwidth under the stream bitrate is starving`() {
        assertEquals(SignalVerdict.StreamStarving, SignalCheck.verdict(ok.copy(streamBitrateBps = 8_000_000, bandwidthBps = 5_000_000)))
        assertEquals(SignalVerdict.Healthy, SignalCheck.verdict(ok.copy(streamBitrateBps = 8_000_000, bandwidthBps = 20_000_000)))
    }

    @Test fun `dropped frames with a full buffer is the Shield struggling`() {
        assertEquals(SignalVerdict.ShieldStruggling, SignalCheck.verdict(ok.copy(recentDropped = 120)))
    }

    @Test fun `a few dropped frames are shrugged off`() {
        assertEquals(SignalVerdict.Healthy, SignalCheck.verdict(ok.copy(recentDropped = 2)))
        // 30 s at 60 fps is 1,800 frames; 3% is 54.
        assertEquals(SignalVerdict.Healthy, SignalCheck.verdict(ok.copy(frameRate = 60f, recentDropped = 40)))
    }

    @Test fun `starving wins over drops`() {
        assertEquals(SignalVerdict.StreamStarving, SignalCheck.verdict(ok.copy(bufferMs = 200, recentDropped = 500)))
    }

    @Test fun `window forgets old events`() {
        val w = SignalWindow()
        w.recordDropped(0, 10)
        w.recordRebuffer(0)
        w.recordDropped(40_000, 5)
        assertEquals(5, w.recentDropped(40_000))
        assertEquals(0, w.recentRebuffers(40_000))
        w.recordRebuffer(41_000)
        assertEquals(1, w.recentRebuffers(41_000))
        w.reset()
        assertEquals(0, w.recentDropped(41_000))
    }

    @Test fun `labels`() {
        assertEquals("1080p59.94", SignalCheck.resolutionLabel(ok))
        assertEquals("720p60", SignalCheck.resolutionLabel(ok.copy(videoHeight = 720, frameRate = 60f)))
        assertNull(SignalCheck.resolutionLabel(SignalReading(playing = true)))
        assertEquals("4.2 Mbps", SignalCheck.mbps(4_200_000))
        assertNull(SignalCheck.mbps(0))
    }
}
