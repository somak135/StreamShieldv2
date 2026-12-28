package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Diagnostics' native counts: a fresh start for every test (review tests-7: FreshAppSingletons),
 * and "played" counted at the first playing, also with the picture off (review life-9).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeStatsTest {

    /** Each of these two starts from nothing: whichever runs second fails without the reset. */
    @Test
    fun countsStartEmptyFirst() = countsStartEmpty()

    @Test
    fun countsStartEmptySecond() = countsStartEmpty()

    private fun countsStartEmpty() {
        assertEquals(NativeVideoStats.Stats(), NativeVideoStats.stats.value)
        NativeVideoStats.fellBack("HTTP 403", "fell back")
        NativeVideoStats.played("1080p vp9")
        assertEquals(1, NativeVideoStats.stats.value.played)
        assertEquals(1, NativeVideoStats.stats.value.fellBackTotal)
    }

    /** An open that plays with the screen off draws no frame: it is counted all the same, once. */
    @Test
    fun playedAtTheFirstPlayingNotTheFirstFrame() {
        val open = NativeOpenCount()
        open.reset()
        open.pictureOff()
        open.playing("720p vp9 + opus 135 kbps · streams 1.2 s · playing 2.0 s")
        open.playing("again (a rebuffer, a resume)")
        assertEquals(1, NativeVideoStats.stats.value.played)
        // Shown later: its first frame is "when shown", not a time from the open.
        open.firstFrame(95_000L)
        assertEquals("720p vp9 + opus 135 kbps · streams 1.2 s · playing 2.0 s · first frame when shown", NativeVideoStats.stats.value.last)
        assertEquals(1, NativeVideoStats.stats.value.played)

        // In sight: the frame usually comes just before playing; both end up in the line.
        open.reset()
        open.firstFrame(1_900L)
        assertEquals(1, NativeVideoStats.stats.value.played)
        open.playing("1080p vp9 · streams 1.0 s · playing 2.1 s")
        assertEquals(2, NativeVideoStats.stats.value.played)
        assertEquals("1080p vp9 · streams 1.0 s · playing 2.1 s · first frame 1.9 s", NativeVideoStats.stats.value.last)
    }
}
