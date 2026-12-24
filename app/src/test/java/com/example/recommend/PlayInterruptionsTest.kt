package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is noted about a play's first 30 s: interruptions (a call, other sound, screen off) and stalls. */
class PlayInterruptionsTest {
    private val t = 1_000_000L
    private val id = "videoAAAAAA"

    private fun PlayInterruptions.state(
        at: Long,
        wasPlaying: Boolean = true,
        playing: Boolean = false,
        userPaused: Boolean = false,
        ended: Boolean = false,
        stallAt: Long = 0L,
        busy: Boolean = false,
        video: String = id
    ) = onState(video, wasPlaying, playing, userPaused, ended, stallAt, at) { busy }

    @Test
    fun `a pause while a call or other sound has the audio interrupts the play`() {
        val p = PlayInterruptions()
        p.started(id, t)
        assertEquals(RecRanker.INTERRUPTED, p.state(t + 10_000, busy = true))
        // Reported once.
        assertEquals(0, p.state(t + 12_000, busy = true))
    }

    @Test
    fun `a pause explained only a moment later is caught by the recheck`() {
        val p = PlayInterruptions()
        p.started(id, t)
        assertEquals(0, p.state(t + 10_000, busy = false))
        assertTrue(p.awaitingRecheck)
        assertEquals(RecRanker.INTERRUPTED, p.recheck(id, audioBusy = true))
        assertFalse(p.awaitingRecheck)
        // Nothing else on: not an interruption.
        val q = PlayInterruptions()
        q.started(id, t)
        q.state(t + 10_000)
        assertEquals(0, q.recheck(id, audioBusy = false))
    }

    @Test
    fun `the user's pause, the end, a stall's pause and later pauses are not interruptions`() {
        val p = PlayInterruptions()
        p.started(id, t)
        assertEquals(0, p.state(t + 5_000, userPaused = true, busy = true))
        assertEquals(0, p.state(t + 6_000, ended = true, busy = true))
        assertEquals(0, p.state(t + 40_000, busy = true))       // after the first 30 s
        assertEquals(0, p.state(t + 7_000, busy = true, video = "videoBBBBBB"))   // another video's report
        assertFalse(p.awaitingRecheck)
    }

    @Test
    fun `the screen going off in the first 30 s interrupts, leaving the app does not`() {
        val p = PlayInterruptions()
        p.started(id, t)
        assertEquals(0, p.onHidden(screenOff = false, now = t + 5_000))
        assertEquals(RecRanker.INTERRUPTED, p.onHidden(screenOff = true, now = t + 8_000))
        val q = PlayInterruptions()
        q.started(id, t)
        assertEquals(0, q.onHidden(screenOff = true, now = t + 45_000))
    }

    @Test
    fun `waiting for data 3 s or more in the first 30 s is a stall`() {
        val p = PlayInterruptions()
        p.started(id, t)
        // A moment's buffering is not.
        assertEquals(0, p.state(t + 4_000, wasPlaying = true, playing = false, stallAt = t + 4_000))
        assertEquals(0, p.state(t + 5_000, wasPlaying = false, playing = true))
        // Waiting 3.5 s.
        assertEquals(0, p.state(t + 10_000, wasPlaying = true, playing = false, stallAt = t + 10_000))
        assertEquals(RecRanker.FAILED, p.state(t + 13_500, wasPlaying = false, playing = true))
        // Left while still waiting: noted for that play when the next one starts.
        val q = PlayInterruptions()
        q.started(id, t)
        q.state(t + 2_000, stallAt = t + 2_000)
        assertEquals(RecRanker.FAILED, q.started("videoBBBBBB", t + 9_000))
        // A stall that began after the first 30 s does not count.
        val r = PlayInterruptions()
        r.started(id, t)
        r.state(t + 31_000, stallAt = t + 31_000)
        assertEquals(0, r.state(t + 40_000, wasPlaying = false, playing = true))
    }
}
