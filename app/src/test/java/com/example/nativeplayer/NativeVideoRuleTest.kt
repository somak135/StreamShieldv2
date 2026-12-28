package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which opens may play in the native player (Stage 0), when it gives up, and Diagnostics' line. */
class NativeVideoRuleTest {
    private val now = 1_800_000_000_000L
    private val watch = "https://m.youtube.com/watch?v=dQw4w9WgXcQ"

    private fun reason(
        url: String = watch,
        on: Boolean = true,
        queued: Boolean = false,
        fellBackAt: Long? = null,
        wallUntil: Long = 0L,
        knownShort: Boolean = false,
        captionsRefused: Boolean = false
    ) = NativeVideoRule.webReason(on, url, queued, fellBackAt, wallUntil, now, knownShort, captionsRefused)

    /** Final check of 28 Dec 2026, defect A: a Short opened as /watch?v= stays on the page when the app knows it. */
    @Test
    fun aKnownShortStaysWhateverTheAddress() {
        assertEquals("Short", reason(knownShort = true))
        assertEquals("Short", reason("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5", knownShort = true))
        assertNull(reason(knownShort = false))
    }

    /** Defect A: a notice about another address never covers the native video. */
    @Test
    fun aNoticeCoversOnlyItsOwnVideo() {
        assertTrue("no native video: as before", NativeVideoRule.noticeShown("http://www.youtube.com/shorts/3d05ZaTWzZA", null))
        assertFalse(NativeVideoRule.noticeShown("http://www.youtube.com/shorts/3d05ZaTWzZA", "0SV9XFtqNAo"))
        assertFalse(NativeVideoRule.noticeShown("https://music.youtube.com/", "0SV9XFtqNAo"))
        assertTrue(NativeVideoRule.noticeShown("https://m.youtube.com/watch?v=0SV9XFtqNAo&t=5s", "0SV9XFtqNAo"))
        assertTrue(NativeVideoRule.noticeShown("https://m.youtube.com/shorts/0SV9XFtqNAo", "0SV9XFtqNAo"))
    }

    @Test
    fun anOrdinaryVideoGoesNative() {
        assertNull(reason())
        assertNull(reason("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=83s"))
        assertNull(reason("https://youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
    }

    @Test
    fun offStaysOnThePage() {
        assertEquals("off", reason(on = false))
    }

    @Test
    fun shortsMusicAndOtherPagesStay() {
        assertEquals("Short", reason("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("YouTube Music", reason("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("not a video page", reason("https://m.youtube.com/results?search_query=x"))
        assertEquals("not a video page", reason("https://m.youtube.com/watch?v=short"))
        assertEquals("not a video page", reason("offline:12"))
        assertEquals("not a video page", reason("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun mixesPlaylistsAndTheQueueStay() {
        assertEquals("playlist or mix", reason("$watch&list=RDdQw4w9WgXcQ&index=2"))
        assertNull(reason("$watch&list="))
        assertEquals("queue", reason(queued = true))
        // Captions wanted no longer keep a video on the page (28 Dec 2026): the native player shows
        // YouTube's own track (NativeCaptionRule). Only while YouTube refuses caption requests
        // (NativeCaptionLimit) does a video wanting them stay.
        assertEquals("captions refused", reason(captionsRefused = true))
    }

    @Test
    fun aCaptionRefusalLastsHalfAnHour() {
        NativeCaptionLimit.resetForTests()
        assertFalse(NativeCaptionLimit.active(now))
        NativeCaptionLimit.refused(now)
        assertTrue(NativeCaptionLimit.active(now + NativeCaptionLimit.REFUSED_MS - 1))
        assertFalse(NativeCaptionLimit.active(now + NativeCaptionLimit.REFUSED_MS))
        NativeCaptionLimit.resetForTests()
    }

    @Test
    fun aVideoThatFellBackStaysOnThePageForADay() {
        assertEquals("fell back today", reason(fellBackAt = now - 1_000L))
        assertEquals("fell back today", reason(fellBackAt = now - NativeVideoRule.FALLBACK_MEMORY_MS + 1))
        assertNull(reason(fellBackAt = now - NativeVideoRule.FALLBACK_MEMORY_MS))
    }

    @Test
    fun aBotCheckPausesEveryVideo() {
        assertEquals("bot check", reason(wallUntil = now + 1))
        assertNull(reason(wallUntil = now))
    }

    @Test
    fun videoIdAndWatchAddress() {
        assertEquals("dQw4w9WgXcQ", NativeVideoRule.videoIdOf("$watch#x"))
        assertNull(NativeVideoRule.videoIdOf("https://m.youtube.com/watch?list=RD"))
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", NativeVideoRule.watchUrl("dQw4w9WgXcQ", 42))
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", NativeVideoRule.watchUrl("dQw4w9WgXcQ", 0))
    }

    @Test
    fun theWatchdogGivesUpAfterEightSecondsWithTheNetworkUp() {
        val since = now - NativeFallbackRule.STALL_MS
        assertFalse(NativeFallbackRule.stalled(since, now, online = true))
        assertTrue(NativeFallbackRule.stalled(since - 1, now, online = true))
        assertFalse("offline it waits", NativeFallbackRule.stalled(since - 60_000L, now, online = false))
        assertFalse("not waiting", NativeFallbackRule.stalled(0L, now, online = true))
        // A wait that began offline counts from the network's return (4702 test: it gave up as
        // soon as the network was back).
        assertFalse("network back 3 s ago", NativeFallbackRule.stalled(since - 60_000L, now, online = true, onlineForMs = 3_000L))
        assertTrue("back for longer than the limit", NativeFallbackRule.stalled(since - 60_000L, now, online = true, onlineForMs = NativeFallbackRule.STALL_MS + 1))
    }

    @Test
    fun theWaitingClockRestartsWhenItPlays() {
        val r = NativeFallbackRule
        val held = now - 120_000L
        // Buffering with playing wanted: the clock starts once and keeps its start.
        assertEquals(now, r.waitingClock(0L, now, waiting = true, held = false, playing = false))
        assertEquals(held, r.waitingClock(held, now, waiting = true, held = false, playing = false))
        // Held for the network (the player idle after its error): still waiting.
        assertEquals(held, r.waitingClock(held, now, waiting = false, held = true, playing = false))
        // Ready or paused, not held: not waiting.
        assertEquals(0L, r.waitingClock(held, now, waiting = false, held = false, playing = false))
        // Plays again after a held wait, seen before the hold is cleared (4704 re-test: it fell
        // back with "stall after 128.4 s" ~8 s into the resumed video).
        val after = r.waitingClock(held, now, waiting = false, held = true, playing = true)
        assertEquals(0L, after)
        assertFalse(r.stalled(after, now + r.STALL_MS + 1, online = true, onlineForMs = r.STALL_MS + 1))
    }

    @Test
    fun networkErrorsWaitForTheNetwork() {
        val r = NativeNetworkRule
        // Offline: never to the page (it has no network either).
        assertEquals(NativeNetworkRule.Action.WAIT_FOR_NETWORK, r.afterError(networkKind = true, online = false, retries = 0))
        assertEquals(NativeNetworkRule.Action.WAIT_FOR_NETWORK, r.afterError(networkKind = true, online = false, retries = 9))
        // Online: a few tries, then the page.
        for (i in 0 until NativeNetworkRule.RETRIES) {
            assertEquals(NativeNetworkRule.Action.RETRY, r.afterError(networkKind = true, online = true, retries = i))
        }
        assertEquals(NativeNetworkRule.Action.FALL_BACK, r.afterError(networkKind = true, online = true, retries = NativeNetworkRule.RETRIES))
        // An HTTP status (403) or a decoder error: the page's player at once, also offline.
        assertEquals(NativeNetworkRule.Action.FALL_BACK, r.afterError(networkKind = false, online = true, retries = 0))
        assertEquals(NativeNetworkRule.Action.FALL_BACK, r.afterError(networkKind = false, online = false, retries = 0))
        assertEquals(listOf(2_000L, 4_000L, 8_000L), (0..2).map { r.retryDelayMs(it) })
        // Back after a short drop: tries again; after a long one the page (with its network) takes it.
        assertEquals(NativeNetworkRule.Action.RETRY, r.onNetworkBack(15_000L))
        assertEquals(NativeNetworkRule.Action.FALL_BACK, r.onNetworkBack(NativeNetworkRule.WAIT_MAX_MS + 1))
        assertEquals(NativeNetworkRule.Action.WAIT_FOR_NETWORK, r.afterExtractionFailed(online = false))
        assertEquals(NativeNetworkRule.Action.FALL_BACK, r.afterExtractionFailed(online = true))
    }

    @Test
    fun handoverWatchReloadsAStuckPage() {
        val w = NativeHandoverWatch
        val stuck = NativeHandoverWatch.Page.STUCK
        fun decide(page: NativeHandoverWatch.Page, t: Int = 0, us: Boolean = false, since: Long = 10_000L, online: Boolean = true,
                   sought: Boolean = false, reloaded: Boolean = false) = w.decide(page, t, 570, us, since, online, sought, reloaded)
        // 4702 test (a): YouTube's error for good after the handover: loaded again at the point, once.
        assertEquals(NativeHandoverWatch.Action.WAIT, decide(stuck, since = NativeHandoverWatch.STUCK_AFTER_MS - 1))
        assertEquals(NativeHandoverWatch.Action.RELOAD, decide(stuck))
        assertEquals(NativeHandoverWatch.Action.WAIT, decide(stuck, reloaded = true))
        assertEquals("never while offline", NativeHandoverWatch.Action.WAIT, decide(stuck, online = false))
        // Loading: given the time a stripped pre-roll's backoff takes.
        assertEquals(NativeHandoverWatch.Action.WAIT, decide(NativeHandoverWatch.Page.LOADING, since = 20_000L))
        assertEquals(NativeHandoverWatch.Action.RELOAD, decide(NativeHandoverWatch.Page.LOADING, since = NativeHandoverWatch.LOADING_MAX_MS))
        // (b): playing from the start: sought to the point, once.
        assertEquals(NativeHandoverWatch.Action.SEEK, decide(NativeHandoverWatch.Page.PLAYING, t = 2))
        assertEquals(NativeHandoverWatch.Action.WAIT, decide(NativeHandoverWatch.Page.PLAYING, t = 2, sought = true))
        assertEquals(NativeHandoverWatch.Action.SEEK, decide(NativeHandoverWatch.Page.PAUSED, t = 0))
        // There (the page's 10 s steps): done.
        assertEquals(NativeHandoverWatch.Action.DONE, decide(NativeHandoverWatch.Page.PLAYING, t = 562))
        assertEquals(NativeHandoverWatch.Action.DONE, decide(NativeHandoverWatch.Page.PAUSED, t = 600))
        // The user sought: theirs.
        assertEquals(NativeHandoverWatch.Action.USER, decide(NativeHandoverWatch.Page.PLAYING, t = 30, us = true))
        assertEquals(NativeHandoverWatch.Action.STOP, decide(NativeHandoverWatch.Page.GONE))
        assertEquals(NativeHandoverWatch.Action.STOP, decide(stuck, since = NativeHandoverWatch.WATCH_MAX_MS))
        assertEquals(NativeHandoverWatch.Page.LOADING, NativeHandoverWatch.pageOf(""))
        assertEquals(NativeHandoverWatch.Page.STUCK, NativeHandoverWatch.pageOf("stuck"))
    }

    @Test
    fun causes() {
        assertEquals("HTTP 403", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.HTTP, 403))
        assertEquals("decoder", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.DECODER))
        assertEquals("network", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.NETWORK))
        assertEquals("bot check", NativeFallbackRule.extractionCause("ReCaptchaException"))
        assertEquals("bot check", NativeFallbackRule.extractionCause("SignInConfirmNotBotException"))
        assertEquals("age restricted", NativeFallbackRule.extractionCause("AgeRestrictedContentException"))
        assertEquals("extraction: ContentNotAvailableException", NativeFallbackRule.extractionCause("ContentNotAvailableException"))
    }

    @Test
    fun theMemoryKeepsFallbacksAndPausesAfterABotCheck() {
        val memory = NativeFallbackMemory(maxVideos = 2)
        memory.noteFallback("aaaaaaaaaaa", "HTTP 403", now)
        assertEquals(now, memory.lastFallbackAt("aaaaaaaaaaa"))
        assertEquals(0L, memory.wallUntil)
        memory.noteFallback("bbbbbbbbbbb", "bot check", now)
        assertEquals(now + NativeVideoRule.WALL_PAUSE_MS, memory.wallUntil)
        memory.noteFallback("ccccccccccc", "stall", now)
        assertNull("the oldest goes past the limit", memory.lastFallbackAt("aaaaaaaaaaa"))
    }

    @Test
    fun diagnosticsLine() {
        assertNull(NativeVideoStats.line(NativeVideoStats.Stats()))
        assertEquals(
            "3 played, 2 fell back (HTTP 403 1, stall 1)",
            NativeVideoStats.line(NativeVideoStats.Stats(played = 3, fellBack = linkedMapOf("HTTP 403" to 1, "stall" to 1)))
        )
        assertEquals("1 played, 0 fell back", NativeVideoStats.line(NativeVideoStats.Stats(played = 1)))
    }

    /** The fallback audit of 28 Dec 2026 (F1, as Flow's ClientGateTracker): two stream refusals within 30 min pause native opens 30 min. */
    @Test
    fun twoRefusalsPauseNativeOpens() {
        val memory = NativeFallbackMemory()
        val min = 60_000L
        memory.noteFallback("aaaaaaaaaaa", "HTTP 403", now)
        assertEquals("one refusal: no pause", 0L, memory.gateUntil)
        memory.noteFallback("bbbbbbbbbbb", "stall", now + min)
        memory.noteFallback("ccccccccccc", "network", now + 2 * min)
        assertEquals("other causes do not count", 0L, memory.gateUntil)
        memory.noteFallback("ddddddddddd", NativeFallbackRule.LIMITED, now + 29 * min)
        assertEquals(now + 29 * min + NativeFallbackMemory.GATE_MS, memory.gateUntil)
        val gate = memory.gateUntil
        assertEquals("streams refused", NativeVideoRule.webReason(true, watch, false, null, 0L, now + 30 * min, gateUntil = gate))
        assertNull(NativeVideoRule.webReason(true, watch, false, null, 0L, gate, gateUntil = gate))
        // The bot check's pause and the day's memory still come first.
        assertEquals("bot check", NativeVideoRule.webReason(true, watch, false, null, now + 3 * 60 * min, now + 30 * min, gateUntil = gate))
    }

    /** F1: refusals further apart than 30 min do not add up. */
    @Test
    fun refusalsFarApartDoNotPause() {
        val memory = NativeFallbackMemory()
        val min = 60_000L
        memory.noteFallback("aaaaaaaaaaa", "HTTP 403", now)
        memory.noteFallback("bbbbbbbbbbb", "HTTP 403", now + 31 * min)
        assertEquals(0L, memory.gateUntil)
        memory.noteFallback("ccccccccccc", "HTTP 403", now + 40 * min)
        assertEquals("the last two count", now + 40 * min + NativeFallbackMemory.GATE_MS, memory.gateUntil)
        assertFalse(NativeFallbackMemory.refused("HTTP 410"))
        assertFalse(NativeFallbackMemory.refused(NativeFallbackRule.BOT_CHECK))
        assertTrue(NativeFallbackMemory.refused(NativeFallbackRule.LIMITED))
    }
}
