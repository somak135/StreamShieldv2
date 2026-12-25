package com.example.scrobble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ListenBrainz's idea of a play in the listening log (ScrobbleTracker, ScrobbleRule.continues /
 * repeats): another player taking the same song over goes on with the same play; a repeat is a
 * new one.
 */
class ScrobbleTrackerTest {

    private val web = SongPlay("Song", "Artist - Topic", offline = false, short = false)
    private val downloaded = web.copy(offline = true)
    private val t0 = 1_766_664_000_000L

    /** Reports every 15 s from [from] to [to] s (as the app writes progress), starting [atMs]; the times the play counted. */
    private fun ScrobbleTracker.play(from: Int, to: Int, duration: Int, atMs: Long, s: SongPlay = web): List<Int> {
        val counted = mutableListOf<Int>()
        var position = from
        while (position < to) {
            position = minOf(position + 15, to)
            if (progress(position, duration, s, atMs + (position - from) * 1000L)) {
                counted += position
                scrobbled = true
            }
        }
        return counted
    }

    @Test
    fun `a long song taken over by downloaded songs is sent once, with its first start`() {
        val tracker = ScrobbleTracker()
        assertFalse(tracker.start("v1", t0, 0, web))
        // 10 minutes: counts at 4 minutes.
        assertEquals(listOf(240), tracker.play(0, 255, 600, t0))
        assertEquals(t0, tracker.startedAt)
        // YouTube Music stalls; the downloaded copy goes on from where it was.
        val switchAt = t0 + 270_000L
        assertTrue(tracker.start("v1", switchAt, 258, downloaded))
        assertEquals(t0, tracker.startedAt)
        assertTrue(tracker.scrobbled)
        assertEquals(emptyList<Int>(), tracker.play(258, 600, 600, switchAt, downloaded))
        assertTrue(tracker.song!!.offline)
    }

    @Test
    fun `a song split by the switch still counts, from its first start`() {
        val tracker = ScrobbleTracker()
        tracker.start("v2", t0, 0, web)
        // 3 minutes: 80 s here, not yet half.
        assertEquals(emptyList<Int>(), tracker.play(0, 80, 180, t0))
        assertTrue(tracker.start("v2", t0 + 95_000L, 82, downloaded))
        // 80 + 15 = 95 s listened: counts, with the start of the first player.
        assertEquals(listOf(97), tracker.play(82, 120, 180, t0 + 95_000L, downloaded))
        assertEquals(t0, tracker.startedAt)
    }

    @Test
    fun `the same song started again from its start is a new play`() {
        val tracker = ScrobbleTracker()
        tracker.start("v3", t0, 0, web)
        assertEquals(listOf(105), tracker.play(0, 120, 200, t0))
        // Opened again (songs start at 0:00), or much later, or far from where it was: new.
        assertFalse(tracker.start("v3", t0 + 200_000L, 0, web))
        assertFalse(tracker.scrobbled)
        assertEquals(t0 + 200_000L, tracker.startedAt)
        assertEquals(listOf(105), tracker.play(0, 120, 200, t0 + 200_000L))
        tracker.start("v3", t0 + 400_000L, 0, web)
        tracker.play(0, 30, 200, t0 + 400_000L)
        assertFalse(tracker.start("v3", t0 + 400_000L + ScrobbleRule.CONTINUE_MS + 60_000L, 31, web))
        assertFalse(tracker.start("v4", t0 + 900_000L, 40, web))
        // The same video opened in the normal player where the song was: not a song, not going on.
        tracker.play(40, 120, 200, t0 + 900_000L)
        assertFalse(tracker.start("v4", t0 + 990_000L, 125, null))
        assertEquals(null, tracker.song)
        assertFalse(tracker.progress(140, 200, null, t0 + 1_005_000L))
    }

    @Test
    fun `a repeat counts again after its own threshold`() {
        val tracker = ScrobbleTracker()
        tracker.start("v5", t0, 0, web)
        // 200 s: counts at 100.
        assertEquals(listOf(105), tracker.play(0, 200, 200, t0))
        // Repeat-one: back to the start without a new page or player.
        val again = t0 + 205_000L
        assertFalse(tracker.progress(10, 200, web, again))
        assertFalse(tracker.scrobbled)
        assertEquals(again - 10_000L, tracker.startedAt)
        assertEquals(listOf(100), tracker.play(10, 120, 200, again))
        // A seek back in the middle is not a repeat, and seeks never count as listening.
        val other = ScrobbleTracker()
        other.start("v6", t0, 0, web)
        other.play(0, 60, 200, t0)
        assertFalse(other.progress(20, 200, web, t0 + 61_000L))
        assertEquals(t0, other.startedAt)
        assertEquals(60, other.listenedSec)
    }

    @Test
    fun `when a play continues and when a song repeats`() {
        // sameSong, last position, last report, new start position, new start, continues
        val now = 1_000_000L
        assertTrue(ScrobbleRule.continues(true, 120, now - 20_000, 125, now))
        assertTrue(ScrobbleRule.continues(true, 120, now - 20_000, 116, now))
        assertTrue(ScrobbleRule.continues(true, 120, now - 20_000, 180, now))
        assertFalse(ScrobbleRule.continues(false, 120, now - 20_000, 125, now))
        assertFalse(ScrobbleRule.continues(true, 120, now - 20_000, 0, now))
        assertFalse(ScrobbleRule.continues(true, 120, now - 20_000, 100, now))
        assertFalse(ScrobbleRule.continues(true, 120, now - 20_000, 200, now))
        assertFalse(ScrobbleRule.continues(true, 120, now - ScrobbleRule.CONTINUE_MS - 1, 125, now))
        // last position, new position, duration, repeats
        assertTrue(ScrobbleRule.repeats(200, 0, 200))
        assertTrue(ScrobbleRule.repeats(190, 12, 200))
        assertFalse(ScrobbleRule.repeats(150, 10, 200))
        assertFalse(ScrobbleRule.repeats(200, 60, 200))
        // A short song: a small seek back near its end is not a repeat.
        assertFalse(ScrobbleRule.repeats(35, 25, 40))
        assertTrue(ScrobbleRule.repeats(40, 2, 40))
        assertFalse(ScrobbleRule.repeats(200, 0, 0))
    }
}
