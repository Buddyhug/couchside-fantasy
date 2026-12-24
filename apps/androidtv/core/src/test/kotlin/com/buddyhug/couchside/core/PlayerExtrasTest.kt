package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.Subscription
import com.buddyhug.couchside.core.xtream.XtreamAccount
import java.time.Instant
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlayerExtrasTest {
    private val at60 = ScreenMode(1, 3840, 2160, 60f)
    private val at5994 = ScreenMode(2, 3840, 2160, 59.94f)
    private val at50 = ScreenMode(3, 3840, 2160, 50f)
    private val at24 = ScreenMode(4, 3840, 2160, 24f)
    private val at23976 = ScreenMode(5, 3840, 2160, 23.976f)
    private val small24 = ScreenMode(6, 1920, 1080, 24f)
    private val modes = listOf(at60, at5994, at50, at24, at23976, small24)

    @Test
    fun picksTheModeThatFitsTheVideo() {
        assertEquals(at23976, FrameRate.modeFor(23.976f, at60, modes))
        assertEquals(at24, FrameRate.modeFor(24f, at60, modes))
        assertEquals(at50, FrameRate.modeFor(25f, at60, modes))
        assertEquals(at5994, FrameRate.modeFor(29.97f, at50, modes))
    }

    @Test
    fun leavesAScreenThatAlreadyFits() {
        assertNull(FrameRate.modeFor(30f, at60, modes))
        assertNull(FrameRate.modeFor(25f, at50, modes))
        assertNull(FrameRate.modeFor(29.97f, at5994, modes))
        assertNull(FrameRate.modeFor(48f, at60, listOf(at60, at50)))
        assertNull(FrameRate.modeFor(0f, at60, modes))
    }

    @Test
    fun measuresFromFrameTimes() {
        fun times(fps: Double) = LongArray(120) { (it * 1_000_000 / fps).toLong() }
        assertEquals(23.976f, FrameRate.measure(times(24000.0 / 1001)))
        assertEquals(24f, FrameRate.measure(times(24.0)))
        assertEquals(59.94f, FrameRate.measure(times(60000.0 / 1001)))
        // A seek in the middle doesn't throw it off.
        val jumped = times(25.0).also { for (i in 60 until it.size) it[i] += 5_000_000 }
        assertEquals(25f, FrameRate.measure(jumped))
        assertNull(FrameRate.measure(times(24.0).copyOf(10)))
        assertNull(FrameRate.measure(times(17.0)))
    }

    @Test
    fun keepsThePinAsASaltedHash() {
        // Eight digits: one random salt and hash in 700 has any given four in it.
        val pin = "48213957"
        val sealed = PinLock.seal(pin)
        assertTrue(PinLock.matches(pin, sealed))
        assertFalse(PinLock.matches("48213958", sealed))
        assertFalse(PinLock.matches("", sealed))
        assertFalse(PinLock.matches(pin, "nonsense"))
        assertFalse(sealed.contains(pin))
        assertNotEquals(sealed, PinLock.seal(pin))
        assertFalse(PinLock.isValid("123"))
        assertFalse(PinLock.isValid("12a4"))
    }

    @Test
    fun saysWhenTheSubscriptionEnds() {
        val now = Instant.parse("2026-12-22T12:00:00Z")
        fun account(end: String?, trial: Boolean = false) =
            XtreamAccount(true, "Active", end?.let(Instant::parse), trial, 0, 1, emptyList(), null)
        fun words(account: XtreamAccount) = Subscription.describe(account, now, ZoneOffset.UTC)
        assertEquals("Jan 21, 2027, in 30 days", words(account("2027-01-21T12:00:00Z")))
        assertEquals("Dec 23, 2026, tomorrow (trial)", words(account("2026-12-23T01:00:00Z", trial = true)))
        assertEquals("Dec 1, 2026, ended", words(account("2026-12-01T00:00:00Z")))
        assertEquals("No end date", words(account(null)))
    }

    @Test
    fun cyclesPictureSizes() {
        assertEquals(PictureSize.ZOOM, PictureSize.FIT.next())
        assertEquals(PictureSize.FIT, PictureSize.STRETCH.next())
        assertEquals(PictureSize.FIT, PictureSize.fromKey("nope"))
    }
}
