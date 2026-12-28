package com.example.nativeplayer

import com.example.nativeplayer.NativeTapSeek.Action
import com.example.nativeplayer.NativeTapSeek.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Taps on the native video: the controls at once, double taps on the sides seek 10 s, more taps add up. */
class NativeTapSeekTest {
    private val w = 900f

    @Test
    fun zonesAreThirds() {
        assertEquals(Zone.BACK, NativeTapSeek.zoneOf(10f, w))
        assertEquals(Zone.BACK, NativeTapSeek.zoneOf(299f, w))
        assertEquals(Zone.CENTER, NativeTapSeek.zoneOf(450f, w))
        assertEquals(Zone.FORWARD, NativeTapSeek.zoneOf(601f, w))
        assertEquals(Zone.CENTER, NativeTapSeek.zoneOf(10f, 0f))
    }

    @Test
    fun aSingleTapActsAtOnce() {
        val s = NativeTapSeek()
        // Decided at the lift, not after the double-tap wait.
        assertEquals(Action.Toggle, s.tap(800f, w, 1_000L))
        // Too late for a double tap: another single tap.
        assertEquals(Action.Toggle, s.tap(800f, w, 1_000L + NativeTapSeek.DOUBLE_TAP_MS + 1))
    }

    @Test
    fun aDoubleTapOnASideSeeks() {
        val s = NativeTapSeek()
        assertEquals(Action.Toggle, s.tap(800f, w, 1_000L))
        assertEquals(Action.Seek(forward = true, steps = 1, started = true), s.tap(810f, w, 1_200L))
        assertTrue(s.seeking(1_500L))
        val b = NativeTapSeek()
        b.tap(50f, w, 1_000L)
        assertEquals(Action.Seek(forward = false, steps = 1, started = true), b.tap(60f, w, 1_250L))
    }

    @Test
    fun moreTapsOnTheSameSideAddUp() {
        val s = NativeTapSeek()
        s.tap(800f, w, 1_000L)
        s.tap(800f, w, 1_200L)
        // Each tap while the ripple shows (800 ms after the last) goes 10 s further.
        assertEquals(Action.Seek(true, 2, started = false), s.tap(800f, w, 1_900L))
        assertEquals(Action.Seek(true, 3, started = false), s.tap(800f, w, 2_600L))
        assertEquals("20 seconds", NativeTapSeek.label(2))
        // Past the window: a new single tap.
        assertEquals(Action.Toggle, s.tap(800f, w, 2_600L + NativeTapSeek.CONTINUE_MS + 1))
        assertFalse(s.seeking(2_600L + NativeTapSeek.CONTINUE_MS + 1))
    }

    @Test
    fun theOtherSideDuringASeekIsATap() {
        val s = NativeTapSeek()
        s.tap(800f, w, 1_000L)
        s.tap(800f, w, 1_200L)
        assertEquals(Action.Toggle, s.tap(50f, w, 1_400L))
        // ... and a double tap there seeks back from scratch.
        assertEquals(Action.Seek(false, 1, started = true), s.tap(50f, w, 1_600L))
    }

    @Test
    fun aCentreDoubleTapIsOneTap() {
        val s = NativeTapSeek()
        assertEquals(Action.Toggle, s.tap(450f, w, 1_000L))
        assertEquals(Action.Ignore, s.tap(455f, w, 1_200L))
        // A third tap is a new first tap.
        assertEquals(Action.Toggle, s.tap(455f, w, 1_350L))
    }

    @Test
    fun twoTapsInDifferentZonesAreTwoTaps() {
        val s = NativeTapSeek()
        assertEquals(Action.Toggle, s.tap(800f, w, 1_000L))
        assertEquals(Action.Toggle, s.tap(450f, w, 1_100L))
    }

    @Test
    fun targetsStayInsideTheVideo() {
        assertEquals(40_000L, NativeTapSeek.targetMs(30_000L, true, 1, 300_000L))
        assertEquals(60_000L, NativeTapSeek.targetMs(30_000L, true, 3, 300_000L))
        assertEquals(0L, NativeTapSeek.targetMs(5_000L, false, 1, 300_000L))
        assertEquals(300_000L, NativeTapSeek.targetMs(295_000L, true, 1, 300_000L))
        assertEquals("length unknown", 305_000L, NativeTapSeek.targetMs(295_000L, true, 1, 0L))
    }

    @Test
    fun resetForgets() {
        val s = NativeTapSeek()
        s.tap(800f, w, 1_000L)
        s.reset()
        assertEquals(Action.Toggle, s.tap(800f, w, 1_100L))
    }

    /** The next tap of a double tap is the video's, also where its first tap showed a control (finding 1). */
    @Test
    fun theNextTapIsClaimed() {
        val s = NativeTapSeek()
        assertFalse("nothing tapped yet", s.claims(450f, w, 1_000L))
        s.tap(450f, w, 1_000L)
        assertTrue("a centre double tap's second tap", s.claims(455f, w, 1_200L))
        assertFalse("another zone: a control there gets it", s.claims(850f, w, 1_200L))
        assertFalse("too late for a double tap", s.claims(455f, w, 1_000L + NativeTapSeek.DOUBLE_TAP_MS + 1))
        val r = NativeTapSeek()
        r.tap(800f, w, 1_000L)
        r.tap(805f, w, 1_200L)
        assertTrue("more taps while the ripple shows", r.claims(810f, w, 1_900L))
        assertFalse("not on the other side", r.claims(50f, w, 1_900L))
        assertFalse("the ripple gone", r.claims(810f, w, 1_200L + NativeTapSeek.CONTINUE_MS + 1))
    }
}
