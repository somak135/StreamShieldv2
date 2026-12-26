package com.example.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pull-down that minimizes (video and YouTube Music's song screen) and the glide after it. */
class PullDownRuleTest {
    @Test
    fun `far enough minimizes whatever the speed`() {
        assertTrue(PullDownRule.minimizes(140f, 0f))
        assertTrue(PullDownRule.minimizes(300f, -0.5f))
        assertFalse(PullDownRule.minimizes(139f, 0.5f))
    }

    @Test
    fun `a flick minimizes once it has moved a little`() {
        assertTrue(PullDownRule.minimizes(48f, 0.8f))
        assertTrue(PullDownRule.minimizes(60f, 2f))
        assertFalse(PullDownRule.minimizes(47f, 3f))
        assertFalse(PullDownRule.minimizes(100f, 0.79f))
    }

    @Test
    fun `the glide starts at the finger's speed`() {
        // 1000 px to go in 300 ms at 2 px per ms: the curve's start slope is 0.6 of the way per
        // duration, which is 2 px per ms again.
        val g = PullDownRule.glide(1000f, 2f, 300)
        assertEquals(300, g.ms)
        assertEquals(0.6f, g.startSlope, 1e-4f)
        val firstMs = g.at(1f / 300f) * 1000f
        assertEquals(2f, firstMs, 0.05f)
    }

    @Test
    fun `the glide ends at rest, exactly at the end, without overshooting`() {
        for (slope in listOf(0f, 0.5f, 1f, 2f, 3f)) {
            val g = PullDownRule.Glide(300, slope)
            assertEquals(0f, g.at(0f), 1e-6f)
            assertEquals(1f, g.at(1f), 1e-6f)
            // At rest at the end: the last step is tiny.
            assertTrue(g.at(1f) - g.at(0.99f) < 0.001f)
            var last = 0f
            for (i in 1..100) {
                val p = g.at(i / 100f)
                assertTrue("slope $slope step $i goes back", p >= last - 1e-6f)
                assertTrue("slope $slope step $i overshoots", p <= 1f + 1e-6f)
                last = p
            }
        }
    }

    @Test
    fun `a flick too fast for the full time makes the glide shorter, not steeper than it can be`() {
        // 600 px to go at 10 px per ms: 300 ms would start at slope 5 and overshoot.
        val g = PullDownRule.glide(600f, 10f, 300)
        assertEquals(180, g.ms)
        assertEquals(3f, g.startSlope, 1e-4f)
        // Never shorter than a few frames.
        val fast = PullDownRule.glide(100f, 20f, 300)
        assertEquals(PullDownRule.MIN_GLIDE_MS, fast.ms)
        assertTrue(fast.startSlope <= PullDownRule.MAX_START_SLOPE)
    }

    @Test
    fun `a finger that stopped or went back up starts the glide from rest`() {
        assertEquals(0f, PullDownRule.glide(800f, 0f, 300).startSlope, 0f)
        assertEquals(0f, PullDownRule.glide(800f, -1.5f, 300).startSlope, 0f)
    }

    @Test
    fun `nothing left to go is a short glide at rest`() {
        val g = PullDownRule.glide(0.5f, 3f, 20)
        assertEquals(PullDownRule.MIN_GLIDE_MS, g.ms)
        assertEquals(0f, g.startSlope, 0f)
    }

    @Test
    fun `the page's answer names the progress bar's top`() {
        assertEquals(512f, MusicSwipe.barTopOf("{\"barTop\":512}")!!, 0f)
        assertEquals(498.5f, MusicSwipe.barTopOf("{\"barTop\": 498.5}")!!, 0f)
        assertNull(MusicSwipe.barTopOf(null))
        assertNull(MusicSwipe.barTopOf(""))
        assertNull(MusicSwipe.barTopOf("{}"))
        assertNull(MusicSwipe.barTopOf("{\"barTop\":0}"))
        assertNull(MusicSwipe.barTopOf("{\"barTop\":-4}"))
        assertNull(MusicSwipe.barTopOf("{\"barTop\":\"x\"}"))
    }
}
