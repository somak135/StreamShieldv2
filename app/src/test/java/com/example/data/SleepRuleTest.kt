package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sleep timer and "Still watching?" (pure Kotlin, no Android). */
class SleepRuleTest {
    private val min = 60_000L

    @Test
    fun `asks after 45 minutes of playback without activity`() {
        assertFalse(SleepRule.shouldAsk(now = 44 * min, lastActivityAt = 0, minutes = 45, playing = true, asking = false))
        assertTrue(SleepRule.shouldAsk(now = 45 * min, lastActivityAt = 0, minutes = 45, playing = true, asking = false))
        assertFalse(SleepRule.shouldAsk(now = 90 * min, lastActivityAt = 0, minutes = 45, playing = false, asking = false))
        assertFalse(SleepRule.shouldAsk(now = 90 * min, lastActivityAt = 0, minutes = 0, playing = true, asking = false))
        assertFalse(SleepRule.shouldAsk(now = 90 * min, lastActivityAt = 0, minutes = 45, playing = true, asking = true))
        assertFalse(SleepRule.shouldAsk(now = 90 * min, lastActivityAt = 50 * min, minutes = 45, playing = true, asking = false))
    }

    @Test
    fun `asks after each chosen time and never when off`() {
        for (m in SleepRule.STILL_WATCHING_CHOICES.filter { it > 0 }) {
            assertFalse(SleepRule.shouldAsk(now = m * min - 1, lastActivityAt = 0, minutes = m, playing = true, asking = false))
            assertTrue(SleepRule.shouldAsk(now = m * min, lastActivityAt = 0, minutes = m, playing = true, asking = false))
            // Counted from the last touch, such as the moment the time was chosen.
            assertFalse(SleepRule.shouldAsk(now = m * min + 5 * min, lastActivityAt = 5 * min + 1, minutes = m, playing = true, asking = false))
        }
        assertFalse(SleepRule.shouldAsk(now = 24 * 60 * min, lastActivityAt = 0, minutes = 0, playing = true, asking = false))
    }

    @Test
    fun `still watching choices are off first then 30 minutes to 2 hours, 45 by default`() {
        assertEquals(listOf(0, 30, 45, 60, 90, 120), SleepRule.STILL_WATCHING_CHOICES)
        assertEquals(45, SleepRule.STILL_WATCHING_DEFAULT_MIN)
        assertTrue(SleepRule.STILL_WATCHING_DEFAULT_MIN in SleepRule.STILL_WATCHING_CHOICES)
        // Every choice is kept as it is.
        for (m in SleepRule.STILL_WATCHING_CHOICES) assertEquals(m, SleepRule.clampStillWatching(m))
    }

    @Test
    fun `odd still watching times from a backup become off or at least 15 minutes`() {
        assertEquals(0, SleepRule.clampStillWatching(0))
        assertEquals(0, SleepRule.clampStillWatching(-5))
        assertEquals(15, SleepRule.clampStillWatching(1))
        assertEquals(15, SleepRule.clampStillWatching(14))
        assertEquals(15, SleepRule.clampStillWatching(15))
        assertEquals(50, SleepRule.clampStillWatching(50))
        assertEquals(180, SleepRule.clampStillWatching(180))
    }

    @Test
    fun `pauses a minute after asking, unless the app was touched since`() {
        val asked = 45 * min
        val deadline = asked + SleepRule.ANSWER_MS
        assertFalse(SleepRule.pauseUnanswered(deadline - 1, deadline, asked, lastActivityAt = 0))
        assertTrue(SleepRule.pauseUnanswered(deadline, deadline, asked, lastActivityAt = 0))
        assertFalse(SleepRule.pauseUnanswered(deadline, deadline, asked, lastActivityAt = asked + 5_000))
        assertFalse(SleepRule.pauseUnanswered(deadline, 0, asked, lastActivityAt = 0))
    }

    @Test
    fun `minutes left round up`() {
        assertEquals(30, SleepRule.minutesLeft(0, 30 * min))
        assertEquals(30, SleepRule.minutesLeft(1, 30 * min))
        assertEquals(1, SleepRule.minutesLeft(30 * min - 1, 30 * min))
        assertEquals(1, SleepRule.minutesLeft(31 * min, 30 * min))
    }

    @Test
    fun `end of video timer`() {
        assertFalse(SleepRule.endReached("a", "a", ended = false))
        assertTrue(SleepRule.endReached("a", "a", ended = true))
        assertTrue(SleepRule.endReached("a", "b", ended = false))
        assertFalse(SleepRule.endReached("", "b", ended = true))
        assertFalse(SleepRule.endReached("a", "", ended = false))
    }
}
