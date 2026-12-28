package com.example.nativeplayer

import com.example.nativeplayer.NativePlaybackRule.STATE_BUFFERING
import com.example.nativeplayer.NativePlaybackRule.STATE_ENDED
import com.example.nativeplayer.NativePlaybackRule.STATE_IDLE
import com.example.nativeplayer.NativePlaybackRule.STATE_READY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The native player's state as the app reads it (review of Stage 0): "playing" as the page reports
 * it, toggles by the wanted state, the tick only while wanted, the handover point and the page's
 * reports held after a fallback, and SponsorBlock's automatic skips.
 */
class NativePlaybackRuleTest {

    @Test
    fun bufferingCountsAsPlaying() {
        // As the page's !video.paused: waiting for data while asked to play is "playing" (the
        // notification service stays in the foreground through every rebuffer).
        assertTrue(NativePlaybackRule.reportsPlaying(false, true, true, STATE_BUFFERING, false))
        assertTrue(NativePlaybackRule.reportsPlaying(false, true, true, STATE_READY, false))
        assertFalse(NativePlaybackRule.reportsPlaying(false, false, false, STATE_READY, false))
        assertFalse(NativePlaybackRule.reportsPlaying(false, false, false, STATE_BUFFERING, false))
        assertFalse("ended", NativePlaybackRule.reportsPlaying(false, true, true, STATE_ENDED, false))
        assertFalse("nothing loaded", NativePlaybackRule.reportsPlaying(false, true, true, STATE_IDLE, false))
        assertFalse("a call has the sound", NativePlaybackRule.reportsPlaying(false, true, true, STATE_READY, true))
    }

    @Test
    fun extractingIsPlayingWhenWanted() {
        assertTrue(NativePlaybackRule.reportsPlaying(true, true, false, STATE_IDLE, false))
        assertFalse(NativePlaybackRule.reportsPlaying(true, false, false, STATE_IDLE, false))
    }

    @Test
    fun toggleGoesByTheWantedState() {
        // Wanted (playing, buffering or still extracting): a tap pauses.
        assertTrue(NativePlaybackRule.togglePauses(wantPlay = true, ended = false))
        // Paused: plays. Ended (playWhenReady still true): plays again from the start.
        assertFalse(NativePlaybackRule.togglePauses(wantPlay = false, ended = false))
        assertFalse(NativePlaybackRule.togglePauses(wantPlay = true, ended = true))
    }

    @Test
    fun tickOnlyWhileWanted() {
        assertTrue(NativePlaybackRule.tickDue(true, STATE_READY))
        assertTrue(NativePlaybackRule.tickDue(true, STATE_BUFFERING))
        assertFalse("paused", NativePlaybackRule.tickDue(false, STATE_READY))
        assertFalse("ended", NativePlaybackRule.tickDue(true, STATE_ENDED))
        assertFalse("idle", NativePlaybackRule.tickDue(true, STATE_IDLE))
    }

    @Test
    fun handoverPointIsThisVideosOwn() {
        assertEquals(83, NativePlaybackRule.handoverSec(prepared = true, positionMs = 83_400L, openStartSec = 10))
        // Before its streams the player holds nothing (or the last video's end): the open's time.
        assertEquals(10, NativePlaybackRule.handoverSec(prepared = false, positionMs = 412_000L, openStartSec = 10))
        assertEquals(0, NativePlaybackRule.handoverSec(prepared = false, positionMs = 0L, openStartSec = -5))
    }

    /** Review of round 2, life-10: a 0 the user chose (a restart, a seek to the start) stays 0. */
    @Test
    fun handoverPointZeroStaysZero() {
        // Restarted natively (Previous) in the first second: not the open's t= again.
        assertEquals(0, NativePlaybackRule.handoverSec(prepared = true, positionMs = 400L, openStartSec = 300))
        // Sought to 0:00 while the streams came: the time asked for is 0.
        assertEquals(0, NativePlaybackRule.handoverSec(prepared = false, positionMs = 0L, openStartSec = 0))
    }

    /** Review of round 2, page-4: an ended video (or one at its end) is let go at 0, not at its end. */
    @Test
    fun letGoPointIsZeroAtTheEnd() {
        assertEquals(75, NativePlaybackRule.letGoSec(75_400L, 300_000L, ended = false))
        assertEquals(0, NativePlaybackRule.letGoSec(300_000L, 300_000L, ended = true))
        assertEquals("ended flag alone", 0, NativePlaybackRule.letGoSec(120_000L, 300_000L, ended = true))
        assertEquals("within 10 s of its end", 0, NativePlaybackRule.letGoSec(291_000L, 300_000L, ended = false))
        assertEquals(289, NativePlaybackRule.letGoSec(289_000L, 300_000L, ended = false))
        assertEquals("length not known", 42, NativePlaybackRule.letGoSec(42_000L, 0L, ended = false))
    }

    @Test
    fun handoverHoldsThePagesRewindToZero() {
        val h = NativeHandover()
        h.begin("nativeVid01", 83, now = 1_000L)
        assertFalse("position 0 before the page's player seeks", h.passes("nativeVid01", 0, 2_000L))
        assertTrue("another video's report passes", h.passes("otherVid001", 0, 2_000L))
        assertEquals("nativeVid01", h.holding)
        // Playing reports come in 10 s steps (80 for 83 s).
        assertTrue(h.passes("nativeVid01", 80, 5_000L))
        assertNull("caught up: over", h.holding)
        assertTrue(h.passes("nativeVid01", 0, 5_100L))
    }

    @Test
    fun handoverNeverLetsARewindThrough() {
        // 4702 test: the page played from 0:02 after a handover at 3:07, and History took 0:50.
        val h = NativeHandover()
        h.begin("nativeVid01", 187, now = 0L)
        assertEquals(NativeHandover.Verdict.DROP, h.judge("nativeVid01", 0, NativeHandover.HOLD_MS - 1))
        // After the first hold the page's reports go to the app (its playing state), at the point.
        assertEquals(NativeHandover.Verdict.RAISE, h.judge("nativeVid01", 50, NativeHandover.HOLD_MS))
        assertEquals(NativeHandover.Verdict.RAISE, h.judge("nativeVid01", 120, 10 * 60_000L))
        assertTrue(h.passes("nativeVid01", 120, 10 * 60_000L))
        assertEquals(187, h.pointSec)
        assertEquals("nativeVid01", h.holding)
        // At the point (10 s steps): over, and later lower positions are the user's own.
        assertEquals(NativeHandover.Verdict.PASS, h.judge("nativeVid01", 180, 11 * 60_000L))
        assertNull(h.holding)
        assertEquals(0, h.pointSec)
        assertEquals(NativeHandover.Verdict.PASS, h.judge("nativeVid01", 30, 11 * 60_000L))
    }

    /** The guard's clear() (the user's seek on the page reaches it through BrowserController: NativePlayerTest "page seek ends guard"). */
    @Test
    fun handoverEndsWhenCleared() {
        val h = NativeHandover()
        h.begin("nativeVid01", 300, now = 0L)
        h.clear()
        assertEquals(NativeHandover.Verdict.PASS, h.judge("nativeVid01", 40, NativeHandover.HOLD_MS + 1))
    }

    /** Review data-5: the check ahead renews only once the video has played a few seconds past its start. */
    @Test
    fun renewalsAheadWaitForAFewSecondsOfPlay() {
        assertFalse("never played", NativePlaybackRule.renewAheadNow(false, 30_000L, 0L))
        assertFalse(NativePlaybackRule.renewAheadNow(true, NativePlaybackRule.RENEW_AHEAD_AFTER_MS - 1, 0L))
        assertTrue(NativePlaybackRule.renewAheadNow(true, NativePlaybackRule.RENEW_AHEAD_AFTER_MS, 0L))
        // From where the streams started (a resume at 0:40).
        assertFalse(NativePlaybackRule.renewAheadNow(true, 42_000L, 40_000L))
        assertTrue(NativePlaybackRule.renewAheadNow(true, 45_000L, 40_000L))
        // Verifier P1: streams starting past the first minute renew ahead at once, played or not.
        assertTrue(NativePlaybackRule.renewAheadNow(false, 150_000L, 150_000L))
        assertTrue(NativePlaybackRule.renewAheadAtOnce(60_000L))
        assertFalse(NativePlaybackRule.renewAheadAtOnce(59_999L))
        assertFalse(NativePlaybackRule.renewAheadNow(false, 59_000L, 59_000L))
    }

    @Test
    fun handoverAtTheStartHoldsNothing() {
        val h = NativeHandover()
        h.begin("nativeVid01", 0, now = 0L)
        assertNull(h.holding)
        assertTrue(h.passes("nativeVid01", 0, 1L))
    }

    private val segments = listOf(
        NativeSponsorRule.Segment(30.0, 60.5, "sponsor", "skip"),
        NativeSponsorRule.Segment(10.0, 12.0, "intro", "skip"),
        NativeSponsorRule.Segment(100.0, 110.0, "selfpromo", "mute"),
        NativeSponsorRule.Segment(200.0, 200.0, "poi_highlight", "poi"),
        NativeSponsorRule.Segment(300.0, 300.5, "sponsor", "skip")
    )
    private val modes = mapOf("sponsor" to "skip", "intro" to "button", "selfpromo" to "skip", "poi_highlight" to "mark")

    @Test
    fun onlySkipModeSkipActionsAreSkipped() {
        val skips = NativeSponsorRule.skips(segments, enabled = true, modes = modes)
        // Button mode (intro), a mute part, the highlight and a part under a second are left.
        assertEquals(listOf(NativeSponsorRule.Skip(30_000L, 60_500L, "sponsor")), skips)
        assertTrue("SponsorBlock off", NativeSponsorRule.skips(segments, enabled = false, modes = modes).isEmpty())
    }

    @Test
    fun skipTargetAndNextStart() {
        val skips = NativeSponsorRule.skips(segments, true, modes + ("intro" to "skip"))
        assertEquals(10_000L, NativeSponsorRule.nextStart(0L, skips))
        assertEquals("intro", NativeSponsorRule.target(10_000L, skips)?.category)
        assertNull("before", NativeSponsorRule.target(9_999L, skips))
        assertEquals(60_500L, NativeSponsorRule.target(45_000L, skips)?.endMs)
        // Within a second of the part's end: not worth a seek.
        assertNull(NativeSponsorRule.target(59_600L, skips))
        assertNull(NativeSponsorRule.nextStart(61_000L, skips))
    }
}
