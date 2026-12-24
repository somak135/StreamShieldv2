package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What is noted about a play's first 30 s: interruptions (a call or other sound took the audio,
 * or it stopped by itself with the screen off) and stalls (not an ordinary slow start).
 */
class PlayInterruptionsTest {
    private val t = 1_000_000L
    private val id = "videoAAAAAA"

    private fun PlayInterruptions.state(
        at: Long,
        wasPlaying: Boolean = true,
        playing: Boolean = false,
        frame: Boolean = true,
        userPaused: Boolean = false,
        ended: Boolean = false,
        stallAt: Long = 0L,
        explained: Boolean = false,
        video: String = id
    ) = onState(video, wasPlaying, playing, frame, userPaused, ended, stallAt, at) { explained }

    /** A play that began at [t] and was really playing (first frame) a moment later. */
    private fun running(): PlayInterruptions = PlayInterruptions().also {
        it.started(id, t)
        it.state(t + 200, wasPlaying = true, playing = true)
    }

    @Test
    fun `a pause while a call has the audio or the screen is off interrupts the play`() {
        val p = running()
        assertEquals(RecRanker.INTERRUPTED, p.state(t + 10_000, explained = true))
        // Reported once.
        assertEquals(0, p.state(t + 12_000, explained = true))
        assertEquals(0, p.takeRecheck())
    }

    @Test
    fun `a pause explained only a moment later is caught by the one recheck`() {
        val p = running()
        assertEquals(0, p.state(t + 10_000))
        assertTrue(p.awaitingRecheck)
        val pauseAt = p.takeRecheck()
        assertEquals(t + 10_000, pauseAt)
        // Reports while it waits ask for no other recheck.
        assertEquals(0, p.state(t + 10_500, wasPlaying = false))
        assertEquals(0, p.takeRecheck())
        assertEquals(RecRanker.INTERRUPTED, p.recheck(id, pauseAt, audioTaken = true))
        assertFalse(p.awaitingRecheck)
        // Nothing else on: not an interruption.
        val q = running()
        q.state(t + 10_000)
        assertEquals(0, q.recheck(id, q.takeRecheck(), audioTaken = false))
        // Playing again before the recheck: nothing to recheck.
        val r = running()
        r.state(t + 10_000)
        val at = r.takeRecheck()
        r.state(t + 10_800, wasPlaying = false, playing = true)
        assertEquals(0, r.recheck(id, at, audioTaken = true))
        // A recheck of an earlier pause does nothing for a later one.
        val s = running()
        s.state(t + 5_000)
        val first = s.takeRecheck()
        s.state(t + 5_500, wasPlaying = false, playing = true)
        s.state(t + 6_000)
        val second = s.takeRecheck()
        assertEquals(0, s.recheck(id, first, audioTaken = true))
        assertEquals(RecRanker.INTERRUPTED, s.recheck(id, second, audioTaken = true))
    }

    @Test
    fun `the user's pause, the end, a stall's pause and later pauses are not interruptions`() {
        val p = running()
        assertEquals(0, p.state(t + 5_000, userPaused = true, explained = true))
        assertEquals(0, p.state(t + 6_000, ended = true, explained = true))
        assertEquals(0, p.state(t + 40_000, explained = true))       // after the first 30 s
        assertEquals(0, p.state(t + 7_000, explained = true, video = "videoBBBBBB"))   // another video's report
        assertFalse(p.awaitingRecheck)
    }

    @Test
    fun `the screen going off or leaving the app is not by itself an interruption`() {
        // Playback goes on with the screen off; a skip or pause from the lock screen is the user's.
        val p = running()
        assertEquals(0, p.onHidden(t + 5_000))
        assertEquals(0, p.state(t + 9_000, userPaused = true, explained = true))
        // Skipped from the lock screen: the next play starts, nothing for this one.
        assertEquals(0, p.started("videoBBBBBB", t + 12_000))
    }

    @Test
    fun `waiting for data 3 s or more once playing is a stall`() {
        val p = running()
        // A moment's buffering is not.
        assertEquals(0, p.state(t + 4_000, wasPlaying = true, playing = true, stallAt = t + 4_000))
        assertEquals(0, p.state(t + 5_000, wasPlaying = true, playing = true))
        // Waiting 3.5 s.
        assertEquals(0, p.state(t + 10_000, wasPlaying = true, playing = true, stallAt = t + 10_000))
        assertEquals(RecRanker.FAILED, p.state(t + 13_500, wasPlaying = true, playing = true))
        // Left while still waiting: noted for that play when the next one starts.
        val q = running()
        q.state(t + 2_000, playing = true, stallAt = t + 2_000)
        assertEquals(RecRanker.FAILED, q.started("videoBBBBBB", t + 9_000))
        // A stall that began after the first 30 s does not count.
        val r = running()
        r.state(t + 31_000, playing = true, stallAt = t + 31_000)
        assertEquals(0, r.state(t + 40_000, wasPlaying = true, playing = true))
        // Two short waits between two reports are not one long one.
        val s = running()
        s.state(t + 5_000, playing = true, stallAt = t + 5_000)
        assertEquals(0, s.state(t + 7_000, playing = true, stallAt = t + 6_500))
        assertEquals(0, s.state(t + 7_500, playing = true))
    }

    @Test
    fun `a slow start is not a stall`() {
        // play() before the data: the wait began just before the play log saw it playing, and
        // ended 4.5 s later (a stripped pre-roll's server backoff, a slow network).
        val p = PlayInterruptions()
        p.started(id, t)
        assertEquals(0, p.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t - 200))
        assertEquals(0, p.state(t + 1_500, wasPlaying = true, playing = true, frame = false, stallAt = t - 200))
        assertEquals(0, p.state(t + 4_500, wasPlaying = true, playing = true, frame = false))
        assertEquals(0, p.state(t + 4_600, wasPlaying = true, playing = true, frame = true))
        // Left after 10 s of playing: nothing (a pick left at once, not a failed one).
        assertEquals(0, p.started("videoBBBBBB", t + 15_000))
        // Hidden while still starting: it may still start in the background.
        val q = PlayInterruptions()
        q.started(id, t)
        q.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t + 20)
        assertEquals(0, q.onHidden(t + 5_000))
        // A wait after it really started is a stall again (a song: no frame, playing 1 s).
        q.state(t + 6_000, wasPlaying = true, playing = true, frame = false)
        q.state(t + 8_000, wasPlaying = true, playing = true, frame = false, stallAt = t + 8_000)
        assertEquals(RecRanker.FAILED, q.state(t + 11_500, wasPlaying = true, playing = true, frame = false))
        // A song that started at once (no wait, no frame) and waited later.
        val s = PlayInterruptions()
        s.started(id, t)
        s.state(t + 100, wasPlaying = false, playing = true, frame = false)
        s.state(t + 1_200, wasPlaying = true, playing = true, frame = false)
        s.state(t + 4_000, wasPlaying = true, playing = true, frame = false, stallAt = t + 4_000)
        assertEquals(RecRanker.FAILED, s.state(t + 7_500, wasPlaying = true, playing = true, frame = false))
        // The same in the background, where the page reports only changes: playing at once,
        // the next report is the wait 4 s later.
        val b = PlayInterruptions()
        b.started(id, t)
        b.state(t + 100, wasPlaying = false, playing = true, frame = false)
        b.state(t + 4_000, wasPlaying = true, playing = true, frame = false, stallAt = t + 4_000)
        assertEquals(RecRanker.FAILED, b.state(t + 7_500, wasPlaying = true, playing = true, frame = false))
        // But a report just before the start's own wait does not make that wait a stall.
        val c = PlayInterruptions()
        c.started(id, t)
        c.state(t, wasPlaying = false, playing = true, frame = false)
        c.state(t + 300, wasPlaying = true, playing = true, frame = false, stallAt = t + 5)
        assertEquals(0, c.state(t + 5_000, wasPlaying = true, playing = true, frame = false))
    }

    @Test
    fun `a start that never ends or takes 15 s is a stall`() {
        // Left while it had been starting for 3 s or more: it never started.
        val p = PlayInterruptions()
        p.started(id, t)
        p.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t - 100)
        assertEquals(RecRanker.FAILED, p.started("videoBBBBBB", t + 6_000))
        // Left at once (under 3 s): a quick exit as before.
        val q = PlayInterruptions()
        q.started(id, t)
        q.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t - 100)
        assertEquals(0, q.started("videoBBBBBB", t + 1_500))
        // A start of 16 s.
        val r = PlayInterruptions()
        r.started(id, t)
        r.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t - 100)
        assertEquals(RecRanker.FAILED, r.state(t + 16_000, wasPlaying = true, playing = true, frame = false))
        // Hidden 15 s into the start.
        val s = PlayInterruptions()
        s.started(id, t)
        s.state(t, wasPlaying = false, playing = true, frame = false, stallAt = t)
        assertEquals(RecRanker.FAILED, s.onHidden(t + 15_500))
    }
}
