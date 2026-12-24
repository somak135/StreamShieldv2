package com.example.ui

import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.diagnosticItems
import org.junit.Assert.assertEquals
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

    /** The page's reports, one after another: (video, playing, frame, at). */
    private fun reports(open: OpenRequest?, vararg r: Report): OpenRequest? =
        r.fold(open) { o, x -> OpenTiming.afterReport(o, x.videoId, x.playing, x.frame, x.at) }

    private data class Report(val videoId: String, val playing: Boolean, val frame: Boolean, val at: Long)

    @Test
    fun `the first video after app start loaded into the empty player page is timed from the tap`() {
        // Tapped at 1000, the page started loading at 1100 (onPageChanged).
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1100L)
        val timed = reports(
            open,
            Report(a, playing = false, frame = false, at = 1500L),   // the page is there
            Report(a, playing = true, frame = false, at = 1900L),
            Report(a, playing = true, frame = true, at = 2100L)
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
            Report("", playing = false, frame = false, at = 1040L),
            Report(a, playing = true, frame = false, at = 1700L),
            Report(a, playing = true, frame = true, at = 1800L)
        )!!
        assertEquals(700, timed.tapToPlayingMs)
        assertEquals(800, timed.tapToFrameMs)
    }

    @Test
    fun `nothing is timed before the new page started`() {
        // Reopening the video that was loaded: the old page still reports it playing.
        val open = OpenRequest(a, at = 1000L)
        val before = reports(open, Report(a, playing = true, frame = true, at = 1010L))
        assertSame(open, before)
        assertEquals(-1, before!!.tapToPlayingMs)
        val started = before.copy(pageStartedAt = 1200L)
        val timed = reports(started, Report(a, playing = true, frame = true, at = 2000L))!!
        assertEquals(1000, timed.tapToPlayingMs)
        assertEquals(1000, timed.tapToFrameMs)
    }

    @Test
    fun `the first playing and the first frame are kept`() {
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1100L)
        val timed = reports(
            open,
            Report(a, playing = true, frame = true, at = 2000L),
            Report(a, playing = false, frame = true, at = 5000L),    // paused
            Report(a, playing = true, frame = true, at = 9000L)      // and playing again
        )!!
        assertEquals(1000, timed.tapToPlayingMs)
        assertEquals(1000, timed.tapToFrameMs)
        // A report that changes nothing gives the same open back (Diagnostics are not redrawn).
        assertSame(timed, OpenTiming.afterReport(timed, a, playing = true, frame = true, now = 9500L))
    }

    @Test
    fun `another video ends the open only once the opened one has played`() {
        // An open inside the page: the old video (b) reports until the address changes.
        val open = OpenRequest(a, at = 1000L, pageStartedAt = 1030L)
        assertSame(open, OpenTiming.afterReport(open, b, playing = true, frame = true, now = 1050L))
        // a played; then b again (tapped in the page, autoplay): b does not get a's times.
        val played = OpenTiming.afterReport(open, a, playing = true, frame = true, now = 1800L)
        assertNull(OpenTiming.afterReport(played, b, playing = false, frame = false, now = 9000L))
        assertNull(OpenTiming.afterReport(null, a, playing = true, frame = true, now = 9000L))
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
