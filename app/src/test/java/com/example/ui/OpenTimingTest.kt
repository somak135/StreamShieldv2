package com.example.ui

import com.example.data.WebVideoState
import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.diagnosticItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's own start times of a video it opened ([OpenTiming]): "Tap to playing" and "Tap to
 * first frame" in Settings → Diagnostics, for the first video after app start (a page loaded into
 * the empty player page, or opened inside the warmed-up one) as for later ones (found 2026-12-24:
 * the first open had no start number).
 */
class OpenTimingTest {

    private val a = "aaaaaaaaaaa"
    private val b = "bbbbbbbbbbb"
    private val c = "ccccccccccc"

    /**
     * One report of the page: [started] = the page saw the video's 'playing' event (its startMs is
     * known); [playing] = not paused (isPlaying), which can come earlier.
     */
    private data class Report(
        val videoId: String,
        val started: Boolean,
        val frame: Boolean,
        val at: Long,
        val playing: Boolean = started
    ) {
        val state: WebVideoState
            get() = WebVideoState(videoId = videoId, isPlaying = playing, startMs = if (started) 420 else -1, frameShown = frame)
    }

    /** The page's reports, one after another. */
    private fun reports(open: OpenRequest?, vararg r: Report): OpenRequest? =
        r.fold(open) { o, x -> OpenTiming.afterReport(o, x.state, x.at) }

    @Test
    fun `the first video after app start loaded into the empty player page is timed from the tap`() {
        // Tapped at 1000, the page started loading at 1100 (onPageChanged).
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1100L)
        val timed = reports(
            open,
            Report(a, started = false, frame = false, at = 1500L),   // the page is there
            Report(a, started = true, frame = false, at = 1900L),
            Report(a, started = true, frame = true, at = 2100L)
        )!!
        assertEquals(100, timed.tapToPageMs)
        assertEquals(900, timed.tapToPlayingMs)
        assertEquals(1100, timed.tapToFrameMs)
    }

    @Test
    fun `the first video opened inside the warmed-up page is timed the same way`() {
        // The warm-up page (no video) reports no video id; the open counts from the in-page open.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val timed = reports(
            open,
            Report("", started = false, frame = false, at = 1040L),
            Report(a, started = true, frame = false, at = 1700L),
            Report(a, started = true, frame = true, at = 1800L)
        )!!
        assertEquals(700, timed.tapToPlayingMs)
        assertEquals(800, timed.tapToFrameMs)
    }

    @Test
    fun `playing counts from the page's playing event, not from an unpaused video still waiting for data`() {
        // YouTube called play() (not paused) but the video waits for data: a stripped pre-roll's
        // ~5 s backoff, or the old video still playing under the new address of an in-page open.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val waiting = reports(open, Report(a, started = false, frame = false, at = 1100L, playing = true))!!
        assertEquals(-1, waiting.tapToPlayingMs)
        assertEquals(-1, waiting.tapToFrameMs)
        val timed = reports(waiting, Report(a, started = true, frame = true, at = 6000L))!!
        assertEquals(5000, timed.tapToPlayingMs)
        assertEquals(5000, timed.tapToFrameMs)
    }

    @Test
    fun `a first frame drawn before the page's start time also counts as playing`() {
        // The page's start time missed the first 'playing' of an in-page open; its first frame
        // (watched from that 'playing') came: playing is never later than the first frame.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val timed = reports(
            open,
            Report(a, started = false, frame = true, at = 1900L, playing = true),
            Report(a, started = true, frame = true, at = 2000L)
        )!!
        assertEquals(900, timed.tapToFrameMs)
        assertEquals(900, timed.tapToPlayingMs)
    }

    @Test
    fun `nothing is timed before the new page started`() {
        // Reopening the video that was loaded: the old page still reports it playing.
        val open = OpenRequest(a, at = 1000L)
        val before = reports(open, Report(a, started = true, frame = true, at = 1010L))
        assertSame(open, before)
        assertEquals(-1, before!!.tapToPlayingMs)
        assertFalse(before.shown)
        val started = OpenTiming.started(before, a, 1200L)!!
        assertEquals(200, started.tapToPageMs)
        val timed = reports(started, Report(a, started = true, frame = true, at = 2000L))!!
        assertEquals(1000, timed.tapToPlayingMs)
        assertEquals(1000, timed.tapToFrameMs)
    }

    @Test
    fun `the page start is taken once and only for the opened video`() {
        val open = OpenRequest(a, at = 1000L)
        val started = OpenTiming.started(open, a, 1100L)!!
        assertSame(started, OpenTiming.started(started, a, 5000L))
        assertSame(open, OpenTiming.started(open, b, 1100L))
        assertNull(OpenTiming.started(null, a, 1100L))
    }

    @Test
    fun `the first playing and the first frame are kept`() {
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1100L)
        val timed = reports(
            open,
            Report(a, started = true, frame = true, at = 2000L),
            Report(a, started = true, frame = true, at = 5000L, playing = false),    // paused
            Report(a, started = true, frame = true, at = 9000L)                      // and playing again
        )!!
        assertEquals(1000, timed.tapToPlayingMs)
        assertEquals(1000, timed.tapToFrameMs)
        // A report that changes nothing gives the same open back (Diagnostics are not redrawn).
        assertSame(timed, OpenTiming.afterReport(timed, Report(a, started = true, frame = true, at = 9500L).state, 9500L))
    }

    @Test
    fun `another video ends the open only once the opened one has played`() {
        // An open inside the page: the old video (b) reports until the address changes.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        assertSame(open, reports(open, Report(b, started = true, frame = true, at = 1050L)))
        // a played; then b again (tapped in the page, autoplay): b does not get a's times.
        val played = reports(open, Report(a, started = true, frame = true, at = 1800L))
        assertNull(reports(played, Report(b, started = false, frame = false, at = 9000L)))
        assertNull(reports(null, Report(a, started = true, frame = true, at = 9000L)))
    }

    @Test
    fun `an open that never played ends when the page moves on from it`() {
        // a came (its address) but never played (a bot check, an error), and the user tapped c in
        // the page; going back to a later must not credit a's start to the old tap.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val shown = reports(open, Report(a, started = false, frame = false, at = 1200L))!!
        assertTrue(shown.shown)
        assertEquals(-1, shown.tapToPlayingMs)
        assertNull(reports(shown, Report(c, started = false, frame = false, at = 30_000L)))
    }

    @Test
    fun `no times are given long after the tap`() {
        // The page sat on a for minutes without starting it; the user then pressed play.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1100L)
        val late = reports(
            open,
            Report(a, started = false, frame = false, at = 2000L),
            Report(a, started = true, frame = true, at = 1000L + OpenTiming.TIMED_FOR_MS + 1)
        )!!
        assertEquals(-1, late.tapToPlayingMs)
        assertEquals(-1, late.tapToFrameMs)
        // Still within the time: timed (a slow network can take most of it).
        val slow = reports(open, Report(a, started = true, frame = true, at = 1000L + OpenTiming.TIMED_FOR_MS))!!
        assertEquals(OpenTiming.TIMED_FOR_MS.toInt(), slow.tapToPlayingMs)
    }

    @Test
    fun `a tap on the video already shown keeps the open that started it`() {
        val earlier = OpenRequest(a, at = 1000L, pageStartedAt = 1100L, playingAt = 1900L, frameAt = 2000L)
        val tap = OpenRequest(a, at = 60_000L)
        // The page answered "same": nothing started, so the earlier open stays the one timed.
        assertEquals(earlier, OpenTiming.afterSameVideo(tap, earlier, a))
        // The video was not opened by the app before (autoplay reached it): no times.
        assertNull(OpenTiming.afterSameVideo(tap, OpenRequest(b, at = 500L, pageStartedAt = 600L), a))
        assertNull(OpenTiming.afterSameVideo(tap, null, a))
        // Already started, or about another video: unchanged.
        val started = tap.copy(pageStartedAt = 60_010L)
        assertSame(started, OpenTiming.afterSameVideo(started, earlier, a))
        assertSame(tap, OpenTiming.afterSameVideo(tap, earlier, b))
    }

    @Test
    fun `a second tap while the video is still coming keeps timing the first tap`() {
        // Tapped at 1000 (opened inside the page at 1030), tapped again at 1500 while it loads:
        // the page answered "watching", the first open goes on.
        val first = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val second = OpenRequest(a, at = 1500L)
        val kept = OpenTiming.afterStillComing(second, first, a, now = 1520L)
        assertSame(first, kept)
        assertEquals(2000, reports(kept, Report(a, started = true, frame = true, at = 3000L))!!.tapToPlayingMs)
        // Started by the page itself (a video tapped in the page), not by the app: from this tap.
        val own = OpenTiming.afterStillComing(second, OpenRequest(b, at = 500L, pageStartedAt = 600L), a, now = 1520L)!!
        assertEquals(1500L, own.at)
        assertEquals(20, own.tapToPageMs)
        assertEquals(own, OpenTiming.afterStillComing(second, null, a, now = 1520L))
        // Already started: unchanged.
        val started = second.copy(pageStartedAt = 1510L)
        assertSame(started, OpenTiming.afterStillComing(started, first, a, now = 1520L))
    }

    @Test
    fun `a failed in-page open that is loaded instead is still timed from the tap`() {
        // Tapped at 1000, opened inside the page at 1030; its page did not come, so the app loads
        // it at 4000 (InPageOpenFallback): the times count from 1000, the new page's start anew.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        val reload = OpenTiming.reopening(open, a, now = 4000L)
        assertEquals(1000L, reload.at)
        assertEquals(-1, reload.tapToPageMs)
        assertFalse(reload.shown)
        val timed = reports(OpenTiming.started(reload, a, 4050L), Report(a, started = true, frame = true, at = 5000L))!!
        assertEquals(3050, timed.tapToPageMs)
        assertEquals(4000, timed.tapToPlayingMs)
        // No open for it (ended, or another video's): timed from the reload.
        assertEquals(OpenRequest(a, at = 4000L), OpenTiming.reopening(null, a, now = 4000L))
        assertEquals(OpenRequest(a, at = 4000L), OpenTiming.reopening(OpenRequest(b, at = 1000L), a, now = 4000L))
    }

    @Test
    fun `diagnostics show the app's times for a video opened inside the page too`() {
        val start = StartDiagnostics(
            title = "First video", loadMs = 600, startMs = 900, adMs = 0, adsPruned = 1, adBlockEnabled = true,
            freshLoad = false, tapToPlayingMs = 940, tapToFrameMs = 1130, appOpenMs = 6_200L
        )
        val values = diagnosticItems(start).filterIsInstance<DiagnosticItem.Value>().associate { it.label to it.value }
        assertEquals("0.9 s", values["Tap to playing"])
        assertEquals("1.1 s", values["Tap to first frame"])
        assertEquals("6 s", values["App open (at tap)"])
        assertTrue(values.toString(), "Tap to page start" !in values)
        // Not opened from the app (autoplay, a video tapped in the page): no app times.
        val none = diagnosticItems(start.copy(tapToPlayingMs = -1, tapToFrameMs = -1, appOpenMs = -1L))
            .filterIsInstance<DiagnosticItem.Value>().map { it.label }
        assertTrue(none.toString(), none.none { it.startsWith("Tap to") || it.startsWith("App open") })
    }
}
