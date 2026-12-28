package com.example.offline

import com.example.data.NetworkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextRuleTest {

    @Test
    fun fourAheadOnWifiThreeOnMobileData() {
        assertEquals(4, UpNextRule.ahead(NetworkKind.WIFI))
        assertEquals(3, UpNextRule.ahead(NetworkKind.MOBILE))
    }

    @Test
    fun savingStartsAfterThirtySecondsOfPlaying() {
        assertFalse(UpNextRule.listenedEnough(29_999))
        assertTrue(UpNextRule.listenedEnough(30_000))
    }

    @Test
    fun clockCountsPlayingUpToNow() {
        val c = ListenClock()
        c.note("a", playing = true, now = 1_000)
        assertEquals(0, c.heardMs("a", 1_000))
        assertEquals(20_000, c.heardMs("a", 21_000))
        assertEquals(0, c.heardMs("b", 21_000))
    }

    @Test
    fun clockLeavesOutPauses() {
        val c = ListenClock()
        c.note("a", playing = true, now = 0)
        c.note("a", playing = false, now = 10_000)
        assertEquals(10_000, c.heardMs("a", 100_000))
        c.note("a", playing = true, now = 100_000)
        c.note("a", playing = true, now = 105_000)     // a report without a change
        assertEquals(25_000, c.heardMs("a", 115_000))
    }

    @Test
    fun aNewSongStartsAtZero() {
        val c = ListenClock()
        c.note("a", playing = true, now = 0)
        c.note("b", playing = false, now = 40_000)    // the next song's id before it plays
        assertEquals(0, c.heardMs("b", 50_000))
        assertEquals(0, c.heardMs("a", 50_000))
        c.note("b", playing = true, now = 50_000)
        assertEquals(5_000, c.heardMs("b", 55_000))
    }

    @Test
    fun anotherPlayerStopsTheClock() {
        val c = ListenClock()
        c.note("a", playing = true, now = 0)
        // A video took the page (the song never reported its pause): its time stops here.
        c.stop(now = 5_000)
        assertEquals(5_000, c.heardMs("a", 185_000))
        // The same song playing again counts from then, not from before the video.
        c.note("a", playing = true, now = 185_000)
        assertEquals(15_000, c.heardMs("a", 195_000))
        // Stopping while not playing changes nothing.
        c.note("a", playing = false, now = 195_000)
        c.stop(now = 300_000)
        assertEquals(15_000, c.heardMs("a", 300_000))
    }

    @Test
    fun blankIdsAreIgnored() {
        val c = ListenClock()
        c.note("a", playing = true, now = 0)
        c.note("", playing = false, now = 5_000)
        assertEquals(10_000, c.heardMs("a", 10_000))
    }
}
