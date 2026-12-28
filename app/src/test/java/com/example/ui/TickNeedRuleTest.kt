package com.example.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [TickNeedRule] (its KDoc is the specification). */
class TickNeedRuleTest {

    private val idle = TickNeedRule.Inputs()

    @Test
    fun `nothing needs the loop when idle`() {
        assertFalse(TickNeedRule.needed(idle))
        // A video playing with "Still watching?" off needs nothing either.
        assertFalse(TickNeedRule.needed(idle.copy(playing = true)))
        // "Still watching?" on but nothing plays.
        assertFalse(TickNeedRule.needed(idle.copy(stillWatchingOn = true)))
    }

    /** Review of idea 4, nit 5: a wall clock moved back does not hold the up-next window open. */
    @Test
    fun `a clock moved back closes the window`() {
        assertTrue(TickNeedRule.sinceMs(now = 10_000L, lastPlayedAt = 0L) == -1L)
        assertTrue(TickNeedRule.sinceMs(now = 10_000L, lastPlayedAt = 4_000L) == 6_000L)
        assertTrue(TickNeedRule.sinceMs(now = 10_000L, lastPlayedAt = 70_000L) == -1L)
        assertFalse(TickNeedRule.needed(idle.copy(sinceSongPlayedMs = TickNeedRule.sinceMs(10_000L, 70_000L))))
    }

    @Test
    fun `each need runs the loop`() {
        val needs = listOf(
            "sleep timer counting" to idle.copy(sleepTimerCounting = true),
            "Still watching asked" to idle.copy(stillWatchingAsked = true),
            "Still watching on while playing" to idle.copy(stillWatchingOn = true, playing = true),
            "downloads stand in" to idle.copy(standingIn = true),
            "saved songs armed" to idle.copy(backgroundArmed = true),
            "YouTube Music plays" to idle.copy(webSongPlaying = true),
            "stand-in waits for a start" to idle.copy(standInWaiting = true),
            "up-next window just after" to idle.copy(sinceSongPlayedMs = 0L)
        )
        for ((why, inputs) in needs) assertTrue(why, TickNeedRule.needed(inputs))
    }

    @Test
    fun `the up-next window ends after its last refresh`() {
        assertTrue(TickNeedRule.needed(idle.copy(sinceSongPlayedMs = 60_000L)))
        assertTrue(TickNeedRule.needed(idle.copy(sinceSongPlayedMs = TickNeedRule.UP_NEXT_WINDOW_MS)))
        assertFalse(TickNeedRule.needed(idle.copy(sinceSongPlayedMs = TickNeedRule.UP_NEXT_WINDOW_MS + 1)))
        assertFalse(TickNeedRule.needed(idle.copy(sinceSongPlayedMs = -1L)))
    }
}
