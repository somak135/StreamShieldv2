package com.example.nativeplayer

import com.example.nativeplayer.NativeSwitchRule.Action
import com.example.nativeplayer.NativeSwitchRule.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Make-before-break: which breaks prepare the page, where it waits, and when the switch happens. */
class NativeSwitchRuleTest {

    @Test
    fun breaksWithMediaLeftPrepare() {
        for (cause in listOf("HTTP 403", "HTTP 410", NativeFallbackRule.LIMITED, NativeFallbackRule.BOT_CHECK,
            NativeFallbackRule.CAPTIONS, NativeFallbackRule.CAPTIONS_EXPIRED, NativeVideoPlayer.SWITCHED_OFF)) {
            assertTrue(cause, NativeSwitchRule.prepares(cause))
        }
        // No buffer left, a broken decoder, the open itself, a Short, a test: today's hand-over.
        for (cause in listOf("stall", "slow start", "decoder", "network", "HTTP 404", "slow extraction", "live",
            NativeFallbackRule.CAPTIONS_NO_TRACK, NativeVideoPlayer.SHORT, "test: unit", "extraction: X")) {
            assertFalse(cause, NativeSwitchRule.prepares(cause))
        }
    }

    @Test
    fun onlyAPlayingVideoWithItsStreamsPrepares() {
        assertTrue(NativeSwitchRule.eligible(prepared = true, everPlayed = true, wantPlay = true, ended = false, held = false))
        assertFalse("still extracting", NativeSwitchRule.eligible(false, true, true, false, false))
        assertFalse("never played", NativeSwitchRule.eligible(true, false, true, false, false))
        assertFalse("paused: nothing to bridge", NativeSwitchRule.eligible(true, true, false, false, false))
        assertFalse("ended", NativeSwitchRule.eligible(true, true, true, true, false))
        assertFalse("held for the network", NativeSwitchRule.eligible(true, true, true, false, true))
    }

    @Test
    fun leadFollowsThePrerollWait() {
        // The page was ready 1.0-2.4 s after it was asked without a pre-roll (emulator, 28 Dec 2026).
        assertEquals(3_000L, NativeSwitchRule.leadMs(0L))
        assertEquals(3_000L, NativeSwitchRule.leadMs(-1L))
        // A short skip offset: never under the plain lead.
        assertEquals(3_400L, NativeSwitchRule.leadMs(400L))
        // m.youtube's usual ~4 s backoff (0.8 x a 5 s skip offset): ready 5.5-6.7 s after the ask.
        assertEquals(7_000L, NativeSwitchRule.leadMs(4_000L))
        assertEquals(11_000L, NativeSwitchRule.leadMs(8_000L))
        assertEquals(11_000L, NativeSwitchRule.leadMs(60_000L))
    }

    @Test
    fun targetStaysInsideTheNativeBuffer() {
        // Plenty buffered: position + lead.
        assertEquals(63_000L, NativeSwitchRule.targetMs(60_000L, 90_000L, 0L))
        assertEquals(67_000L, NativeSwitchRule.targetMs(60_000L, 90_000L, 4_000L))
        // Never past the buffer's end (less a margin).
        assertEquals(62_500L, NativeSwitchRule.targetMs(60_000L, 63_000L, 4_000L))
        // Too little buffered to bridge anything: today's hand-over.
        assertNull(NativeSwitchRule.targetMs(60_000L, 61_000L, 0L))
        assertNull(NativeSwitchRule.targetMs(60_000L, 59_000L, 0L))
        // Just enough: at least the position itself.
        assertEquals(61_000L, NativeSwitchRule.targetMs(60_000L, 61_500L, 0L))
    }

    @Test
    fun switchesOnceTheNativePositionReachesTheReadyPage() {
        // The page loads: wait.
        assertEquals(Action.WAIT, NativeSwitchRule.decide(Page.LOADING, 60_000L, 62_000L, 1_000L, false, false, false).action)
        assertEquals(Action.WAIT, NativeSwitchRule.decide(Page.STUCK, 61_000L, 62_000L, 5_000L, false, false, false).action)
        // Ready, the native position still before the point: wait until it gets there.
        val early = NativeSwitchRule.decide(Page.READY, 61_800L, 62_000L, 1_800L, false, false, false)
        assertEquals(Action.WAIT, early.action)
        assertEquals(200L, early.nextCheckMs)
        assertEquals(250L, NativeSwitchRule.decide(Page.READY, 61_500L, 62_000L, 1_500L, false, false, false, speed = 2f).nextCheckMs)
        assertEquals(NativeSwitchRule.CHECK_MS, NativeSwitchRule.decide(Page.READY, 50_000L, 62_000L, 1_000L, false, false, false).nextCheckMs)
        // At the point (within a check's slack), or past it with nothing known of the native buffer: switch.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 61_950L, 62_000L, 2_000L, false, false, false).action)
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 66_000L, 62_000L, 6_000L, false, false, false).action)
        // Up to SYNC_MS past the point the page needs no seek: switch, no move.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 62_300L, 62_000L, 3_000L, false, false, false,
            pageMs = 62_000L, nativeBufferedMs = 90_000L).action)
    }

    @Test
    fun theSwitchPointIsWhereThePageWaits() {
        // Asked for 99.230 s, YouTube's start left it at 99.000 s: the native position reaching 99.0 switches.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 98_950L, 99_230L, 3_000L, false, false, false, pageMs = 99_000L).action)
        val early = NativeSwitchRule.decide(Page.READY, 98_700L, 99_230L, 3_000L, false, false, false, pageMs = 99_000L)
        assertEquals(Action.WAIT, early.action)
        assertEquals(300L, early.nextCheckMs)
        // Not ready: the page's time does not count (still seeking there).
        assertEquals(Action.WAIT, NativeSwitchRule.decide(Page.LOADING, 99_500L, 99_230L, 3_000L, false, false, false, pageMs = 0L).action)
    }

    @Test
    fun aPageReadyLateMovesAheadInsteadOfSeekingAtTheSwitch() {
        // The final check's t1c: asked at 99.230 s, ready 6.7 s later with the native position at
        // 100.501 s (1.27 s past; its seek at the switch cost 2.9 s of silence). The native buffer
        // reaches 131 s: the page moves to 104.5 s while the native player plays on.
        val late = NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, false, false, false,
            pageMs = 99_230L, pageBufferedMs = 120_000L, nativeBufferedMs = 131_000L)
        assertEquals(Action.RETARGET, late.action)
        assertEquals(104_501L, late.targetMs)
        // A second time, still moved (at most MAX_RETARGETS).
        assertEquals(Action.RETARGET, NativeSwitchRule.decide(Page.READY, 105_000L, 104_501L, 10_000L, false, false, false,
            pageMs = 104_501L, nativeBufferedMs = 131_000L, retargets = 1).action)
        // Moves spent: the switch, with the page's seek (inside or beyond its buffer).
        val spent = NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, false, false, false,
            pageMs = 99_230L, pageBufferedMs = 120_000L, nativeBufferedMs = 131_000L, retargets = NativeSwitchRule.MAX_RETARGETS)
        assertEquals(Action.SWITCH, spent.action)
        assertTrue(spent.why, spent.why.contains("inside"))
        assertTrue(NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, false, false, false,
            pageMs = 99_230L, pageBufferedMs = 100_000L, nativeBufferedMs = 131_000L, retargets = 2).why.contains("beyond"))
        // The native buffer ends too soon for a move to finish: the switch.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, false, false, false,
            pageMs = 99_230L, nativeBufferedMs = 102_500L).action)
        // A move that would end after the cap: the switch.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 16_500L, false, false, false,
            pageMs = 99_230L, nativeBufferedMs = 131_000L).action)
        // The user's action, a drained buffer and a waiting native player still switch at once.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, false, false, userActed = true,
            pageMs = 99_230L, nativeBufferedMs = 131_000L).action)
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 100_501L, 99_230L, 6_700L, nativeWaiting = true, drained = false, userActed = false,
            pageMs = 99_230L, nativeBufferedMs = 131_000L).action)
    }

    @Test
    fun aMoveStaysInsideTheBuffers() {
        assertEquals(64_000L, NativeSwitchRule.retargetMs(60_000L, 90_000L))
        assertEquals(62_500L, NativeSwitchRule.retargetMs(60_000L, 63_000L))
        assertEquals(62_000L, NativeSwitchRule.retargetMs(60_000L, 62_500L))
        assertNull(NativeSwitchRule.retargetMs(60_000L, 62_400L))
        assertNull("the native buffer unknown", NativeSwitchRule.retargetMs(60_000L, -1L))
        // Offline: also inside the page's own buffer.
        assertEquals(62_500L, NativeSwitchRule.retargetMs(60_000L, 90_000L, pageBufferedMs = 63_000L))
        assertNull(NativeSwitchRule.retargetMs(60_000L, 90_000L, pageBufferedMs = 62_000L))
    }

    @Test
    fun switchesAtOnceWhenWaitingIsWorse() {
        // The native buffer ran out (the player's error), ready or not: no second load, switch now.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.LOADING, 61_000L, 62_000L, 3_000L, false, drained = true, userActed = false).action)
        // The user paused, played or sought: switch now, in that state.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.LOADING, 61_000L, 62_000L, 1_000L, false, false, userActed = true).action)
        // The native player waits for data while the page is ready.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 61_000L, 62_000L, 1_000L, nativeWaiting = true, drained = false, userActed = false).action)
        // ... but not while the page is not ready either (the watchdog or the cap decides).
        assertEquals(Action.WAIT, NativeSwitchRule.decide(Page.LOADING, 61_000L, 62_000L, 1_000L, nativeWaiting = true, drained = false, userActed = false).action)
        // The cap.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.LOADING, 70_000L, 62_000L, NativeSwitchRule.CAP_MS, false, false, false).action)
    }

    @Test
    fun offlineNeverSwitchesToAPageThatIsNotReady() {
        // Not ready, the native player still has media: it plays on (and keeps the user's pause, play or seek).
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.LOADING, 61_000L, 62_000L, 3_000L, false, false, false, online = false).action)
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.STUCK, 61_000L, 62_000L, 3_000L, false, false, userActed = true, online = false).action)
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.LOADING, 70_000L, 62_000L, NativeSwitchRule.CAP_MS, false, false, false, online = false).action)
        // Its buffer ran out: today's hand-over, which waits for the network.
        assertEquals(Action.HAND_OVER, NativeSwitchRule.decide(Page.LOADING, 61_000L, 62_000L, 3_000L, false, drained = true, userActed = false, online = false).action)
        // Ready with its range holding the native position and reaching past the native buffer
        // (or the native player has nothing left): the switch goes on as online.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 61_000L, 62_000L, 3_000L, false, drained = true, userActed = false,
            online = false, pageMs = 62_000L, pageBufferedMs = 80_000L, pageStartMs = 60_000L).action)
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 62_000L, 62_000L, 3_000L, false, false, false,
            online = false, pageMs = 62_000L, pageBufferedMs = 80_000L, nativeBufferedMs = 75_000L, pageStartMs = 61_900L).action)
        // Ready, but its buffer does not reach the native position (or is not known): it could only
        // seek into nothing offline, so it counts as not ready.
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.READY, 66_000L, 62_000L, 6_000L, false, false, false,
            online = false, pageMs = 62_000L, pageBufferedMs = 66_500L, nativeBufferedMs = 90_000L, pageStartMs = 60_000L).action)
        assertEquals(Action.HAND_OVER, NativeSwitchRule.decide(Page.READY, 66_000L, 62_000L, 6_000L, false, drained = true, userActed = false,
            online = false, pageMs = 62_000L).action)
        // Ready late offline with its range far enough: moved inside that range only.
        val moved = NativeSwitchRule.decide(Page.READY, 66_000L, 62_000L, 6_000L, false, false, false,
            online = false, pageMs = 62_000L, pageBufferedMs = 95_000L, nativeBufferedMs = 69_000L, pageStartMs = 60_000L)
        assertEquals(Action.RETARGET, moved.action)
        assertEquals(68_500L, moved.targetMs)
    }

    /**
     * Review of 5308de4..cb33eb7, finding 1: offline, a ready page that holds less than the native
     * player (prepared online at N+3 s with ~10 s buffered, the native player 40 s ahead) would
     * play its short buffer and stall where the native player had 30 s more: the native player
     * plays on. A page whose range starts ahead of the native position cannot be sought back
     * there offline: waited for until the native position reaches it, never switched to on the
     * user's pause or seek.
     */
    @Test
    fun offlineSwitchesOnlyToAPageThatOutlastsTheNativePlayer() {
        // Shorter than the native buffer: the native player plays on, at the point too.
        val shorter = NativeSwitchRule.decide(Page.READY, 63_000L, 63_000L, 3_000L, false, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 73_000L, nativeBufferedMs = 100_000L, pageStartMs = 62_500L)
        assertEquals(Action.ABANDON, shorter.action)
        // The same page once the native player has nothing left: it plays what it holds.
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 63_000L, 63_000L, 3_000L, true, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 73_000L, nativeBufferedMs = 63_000L, pageStartMs = 62_500L).action)
        // Online nothing changes: it switches at the point.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 63_000L, 63_000L, 3_000L, false, false, false,
            online = true, pageMs = 63_000L, pageBufferedMs = 73_000L, nativeBufferedMs = 100_000L, pageStartMs = 62_500L).action)

        // Ready ahead (its range starts at 63 s, the native position 60 s): waited for, not sought back.
        val ahead = NativeSwitchRule.decide(Page.READY, 60_000L, 63_000L, 3_000L, false, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 100_000L, pageStartMs = 63_000L)
        assertEquals(Action.WAIT, ahead.action)
        assertEquals(NativeSwitchRule.CHECK_MS, ahead.nextCheckMs)
        // ... and the user's pause or seek there stays with the native player.
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.READY, 60_000L, 63_000L, 3_000L, false, false, userActed = true,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 100_000L, pageStartMs = 63_000L).action)
        // The native player waiting for data before the page's range: its own network wait.
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.READY, 60_000L, 63_000L, 3_000L, true, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 60_000L, pageStartMs = 63_000L).action)
        // Once the native position is in the range: the switch at the point.
        assertEquals(Action.SWITCH, NativeSwitchRule.decide(Page.READY, 62_950L, 63_000L, 6_000L, false, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 100_000L, pageStartMs = 63_000L).action)
        // The user's pause inside the range: switched (the page holds the place).
        assertEquals(Action.SWITCH_NOW, NativeSwitchRule.decide(Page.READY, 64_000L, 63_000L, 6_000L, false, false, userActed = true,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 100_000L, pageStartMs = 63_000L).action)
        // The range's start not reported: offline it never counts.
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.READY, 63_000L, 63_000L, 3_000L, false, false, false,
            online = false, pageMs = 63_000L, pageBufferedMs = 110_000L, nativeBufferedMs = 100_000L).action)
    }

    @Test
    fun anotherVideoOnThePageAbandons() {
        assertEquals(Action.ABANDON, NativeSwitchRule.decide(Page.GONE, 61_000L, 62_000L, 1_000L, false, drained = true, userActed = true).action)
        assertEquals(Page.READY, NativeSwitchRule.pageOf("ready"))
        assertEquals(Page.GONE, NativeSwitchRule.pageOf("gone"))
        assertEquals(Page.STUCK, NativeSwitchRule.pageOf("stuck"))
        assertEquals(Page.LOADING, NativeSwitchRule.pageOf(""))
    }

    @Test
    fun pageSeeksOnlyWhenOffTheNativePosition() {
        assertFalse(NativeSwitchRule.pageSeeks(62_000L, 62_100L))
        assertFalse(NativeSwitchRule.pageSeeks(62_300L, 62_000L))
        assertTrue(NativeSwitchRule.pageSeeks(62_000L, 66_000L))
        assertTrue(NativeSwitchRule.pageSeeks(62_000L, 61_000L))
    }

    @Test
    fun theFirstExtractionOfAProcessWaitsLonger() {
        assertEquals(10_000L, NativeFallbackRule.extractTimeoutMs(firstInProcess = true))
        assertEquals(NativeVideoPlayer.EXTRACT_TIMEOUT_MS, NativeFallbackRule.extractTimeoutMs(firstInProcess = false))
        assertEquals(6_000L, NativeVideoPlayer.EXTRACT_TIMEOUT_MS)
    }

    @Test
    fun captionCausesShowCaptionsOnThePage() {
        assertTrue(NativeFallbackRule.isCaptions(NativeFallbackRule.CAPTIONS))
        assertTrue(NativeFallbackRule.isCaptions(NativeFallbackRule.CAPTIONS_EXPIRED))
        assertTrue(NativeFallbackRule.isCaptions(NativeFallbackRule.CAPTIONS_NO_TRACK))
        assertFalse(NativeFallbackRule.isCaptions("HTTP 403"))
    }
}
