package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notification's seek bar from a player's anchor (the owner's phone showed 0:50 at 3:28). */
class SessionPositionTest {

    // The two clocks at "now": wall (ms since 1970) and elapsedRealtime.
    private val wall = 1_798_000_000_000L
    private val elapsed = 5_000_000L

    private fun anchor(
        ms: Long = 208_000L,
        at: Long = wall - 2_000L,
        rate: Float = 1f,
        playing: Boolean = true,
        durationMs: Long = 231_000L,
        live: Boolean = false
    ) = SessionPosition.fromAnchor(ms, at, rate, playing, durationMs, live, wall, elapsed)

    @Test
    fun `anchor time becomes Android's clock`() {
        // Taken 2 s ago on the wall clock: 2 s ago on elapsedRealtime too.
        val p = anchor()
        assertEquals(208_000L, p.positionMs)
        assertEquals(elapsed - 2_000L, p.updateTime)
        assertEquals(1f, p.speed)
        assertTrue(p.known)
        // What Android shows now and a minute later.
        assertEquals(210_000L, p.at(elapsed))
        assertEquals(270_000L, p.at(elapsed + 60_000L))
    }

    @Test
    fun `old anchor of steady playback still lands right`() {
        // Anchored when the song started 3 min 28 s ago, nothing reported since.
        val p = anchor(ms = 0L, at = wall - 208_000L)
        assertEquals(208_000L, p.at(elapsed))
    }

    @Test
    fun `speed is the playback rate`() {
        val p = anchor(ms = 60_000L, at = wall, rate = 1.25f)
        assertEquals(1.25f, p.speed)
        assertEquals(97_500L, p.at(elapsed + 30_000L))
    }

    @Test
    fun `paused does not move`() {
        val p = anchor(rate = 0f, playing = false)
        assertEquals(0f, p.speed)
        assertEquals(208_000L, p.at(elapsed + 60_000L))
    }

    @Test
    fun `not playing does not move whatever the anchor says`() {
        // The gap between two videos: the app holds the notification "playing".
        val p = anchor(rate = 1f, playing = false)
        assertEquals(0f, p.speed)
        assertEquals(208_000L, p.at(elapsed + 10_000L))
    }

    @Test
    fun `an ad freezes it`() {
        // The page reports rate 0 during an ad (and not playing).
        val p = anchor(ms = 42_000L, rate = 0f, playing = true)
        assertEquals(0f, p.speed)
        assertEquals(42_000L, p.at(elapsed + 15_000L))
    }

    @Test
    fun `live and unknown length have no position`() {
        assertFalse(anchor(live = true).known)
        assertFalse(anchor(durationMs = 0L).known)
        assertEquals(SessionPosition.UNKNOWN_MS, anchor(live = true).positionMs)
        assertEquals(1f, anchor(live = true).speed)
        assertEquals(0f, anchor(live = true, playing = false).speed)
    }

    @Test
    fun `no anchor yet has no position`() {
        assertFalse(anchor(ms = -1L).known)
        assertFalse(anchor(at = 0L).known)
    }

    @Test
    fun `position is kept within the length`() {
        assertEquals(231_000L, anchor(ms = 240_000L).positionMs)
    }

    @Test
    fun `anchor from the future is taken as now`() {
        // The phone's time was set back after the anchor was taken.
        val p = anchor(at = wall + 5_000L)
        assertEquals(elapsed, p.updateTime)
    }

    @Test
    fun `pause play and seek from the notification`() {
        val p = anchor()
        val paused = p.frozen(elapsed + 3_000L)
        assertEquals(213_000L, paused.positionMs)
        assertEquals(0f, paused.speed)
        assertEquals(213_000L, paused.at(elapsed + 60_000L))
        val again = paused.moving(elapsed + 60_000L, 1.5f)
        assertEquals(213_000L, again.positionMs)
        assertEquals(216_000L, again.at(elapsed + 62_000L))
        val sought = again.seekedTo(30_000L, elapsed + 70_000L)
        assertEquals(30_000L, sought.positionMs)
        assertEquals(1.5f, sought.speed)
        assertEquals(elapsed + 70_000L, sought.updateTime)
    }

    @Test
    fun `unknown position stays unknown on controls`() {
        val p = SessionPosition.unknown(true)
        assertFalse(p.frozen(elapsed).known)
        assertEquals(0f, p.frozen(elapsed).speed)
        assertFalse(p.seekedTo(10_000L, elapsed).known)
        assertEquals(SessionPosition.UNKNOWN_MS, p.at(elapsed))
    }
}
