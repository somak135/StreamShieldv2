package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [PageRestRule] (its KDoc is the specification) and [IdleDiagnostics]' line. */
class PageRestRuleTest {

    /** Hidden, the player page's video paused by the user, nothing held: may rest. */
    private val paused = PageRestRule.Inputs(
        hidden = true, pip = false, webSource = true, hasMedia = true, playing = false,
        userPaused = true, ended = false, servicePlaying = false, standInWaiting = false, endHoldArmed = false
    )

    @Test
    fun `a video paused by the user in the background may rest`() {
        assertTrue(PageRestRule.mayRest(paused))
        assertTrue(PageRestRule.mayRest(paused.copy(userPaused = false, ended = true)))
    }

    @Test
    fun `each condition keeps the page awake`() {
        val awake = listOf(
            "shown" to paused.copy(hidden = false),
            "PiP" to paused.copy(pip = true),
            "downloads play" to paused.copy(webSource = false),
            "nothing loaded" to paused.copy(hasMedia = false),
            "playing" to paused.copy(playing = true),
            "paused not by the user (a call)" to paused.copy(userPaused = false),
            "the service is told playing (autoplay gap, holds)" to paused.copy(servicePlaying = true),
            "the stand-in waits for the song" to paused.copy(standInWaiting = true),
            "a song armed for saved songs" to paused.copy(endHoldArmed = true)
        )
        for ((why, inputs) in awake) assertFalse(why, PageRestRule.mayRest(inputs))
    }

    @Test
    fun `rests after two minutes without a break`() {
        assertFalse(PageRestRule.restsNow(0L, 10_000_000L))
        assertFalse(PageRestRule.restsNow(1_000L, 1_000L + PageRestRule.REST_AFTER_MS - 1))
        assertTrue(PageRestRule.restsNow(1_000L, 1_000L + PageRestRule.REST_AFTER_MS))
        assertEquals(120_000L, PageRestRule.REST_AFTER_MS)
    }

    @Test
    fun `keep alive table`() {
        // PiP always.
        assertTrue(PageRestRule.keepAlive(pip = true, backgroundPlay = false, media = false, resting = true, wake = false))
        // Background play off: never in the background.
        assertFalse(PageRestRule.keepAlive(pip = false, backgroundPlay = false, media = true, resting = false, wake = true))
        // Media that does not rest.
        assertTrue(PageRestRule.keepAlive(pip = false, backgroundPlay = true, media = true, resting = false, wake = false))
        // Resting media: not kept alive.
        assertFalse(PageRestRule.keepAlive(pip = false, backgroundPlay = true, media = true, resting = true, wake = false))
        // The background saved songs' wake wins over a rest.
        assertTrue(PageRestRule.keepAlive(pip = false, backgroundPlay = true, media = true, resting = true, wake = true))
        assertTrue(PageRestRule.keepAlive(pip = false, backgroundPlay = true, media = false, resting = false, wake = true))
        assertFalse(PageRestRule.keepAlive(pip = false, backgroundPlay = true, media = false, resting = false, wake = false))
    }

    @Test
    fun `diagnostics line`() {
        val clock = { _: Long -> "14:02" }
        assertEquals("page awake · one-second loop stopped (0 starts)", IdleDiagnostics().line(clock))
        assertEquals(
            "page resting since 14:02, rested 1 time · one-second loop running (3 starts)",
            IdleDiagnostics(resting = true, restingSince = 5L, rests = 1, tickerRunning = true, tickerStarts = 3).line(clock)
        )
        assertEquals(
            "page awake (last rest 14:02), rested 2 times · one-second loop stopped (4 starts)",
            IdleDiagnostics(resting = false, restingSince = 5L, rests = 2, tickerStarts = 4).line(clock)
        )
    }
}
