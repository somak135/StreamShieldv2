package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app syncs on its own ([SyncScheduleRule]), with the real timings. */
class SyncScheduleRuleTest {

    private val t = SyncScheduleRule.Timing()
    private val now = 1_767_000_000_000L

    @Test
    fun `the timings are the agreed ones`() {
        assertEquals(30_000L, t.debounceMs)
        assertEquals(120_000L, t.maxWaitMs)
        assertEquals(30_000L, t.showGapMs)
        assertEquals(5_000L, t.startDelayMs)
        assertEquals(120_000L, t.inviteShownMs)
    }

    @Test
    fun `a single change is sent about 30 s later`() {
        assertEquals(30_000L, SyncScheduleRule.pushDelay(now, now, now, t))
        assertEquals(20_000L, SyncScheduleRule.pushDelay(now - 10_000, now - 10_000, now, t))
        // Unknown first change: counted from the last one.
        assertEquals(30_000L, SyncScheduleRule.pushDelay(0L, now, now, t))
    }

    @Test
    fun `each change moves the push on, but never past 2 minutes after the first`() {
        // Playback progress every 15 s: 30 s after the last change...
        assertEquals(30_000L, SyncScheduleRule.pushDelay(now - 60_000, now, now, t))
        // ...until the cap: the first change 100 s ago leaves 20 s.
        assertEquals(20_000L, SyncScheduleRule.pushDelay(now - 100_000, now, now, t))
        // Overdue: at once.
        assertEquals(0L, SyncScheduleRule.pushDelay(now - 130_000, now, now, t))
        assertEquals(0L, SyncScheduleRule.pushDelay(now - 60_000, now - 40_000, now, t))
    }

    @Test
    fun `coming to the front syncs, but not twice within 30 s`() {
        assertTrue(SyncScheduleRule.syncOnShow(0L, now, t))
        assertFalse(SyncScheduleRule.syncOnShow(now - 10_000, now, t))
        assertTrue(SyncScheduleRule.syncOnShow(now - 30_000, now, t))
        // The clock went back: sync rather than wait.
        assertTrue(SyncScheduleRule.syncOnShow(now + 60_000, now, t))
    }

    @Test
    fun `playback stopping while hidden pushes once what waits, not within 30 s of a sync`() {
        assertEquals(30_000L, t.stopGapMs)
        assertTrue(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = now - 30_000, now = now))
        assertTrue(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = 0L, now = now))
        // Open: the change goes about 30 s later anyway.
        assertFalse(SyncScheduleRule.pushOnPlaybackStopped(visible = true, changed = true, lastSyncAt = 0L, now = now))
        // Nothing waits: no request.
        assertFalse(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = false, lastSyncAt = 0L, now = now))
        // A sync started less than 30 s ago.
        assertFalse(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = now - 29_999, now = now))
        // The clock went back: due.
        assertTrue(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = now + 60_000, now = now))
        // Another gap.
        assertFalse(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = now - 5_000, now = now, gapMs = 10_000))
        assertTrue(SyncScheduleRule.pushOnPlaybackStopped(visible = false, changed = true, lastSyncAt = now - 10_000, now = now, gapMs = 10_000))
    }

    @Test
    fun `going to the background pushes only what waits`() {
        assertFalse(SyncScheduleRule.pushOnHide(changed = false, pending = 0))
        assertTrue(SyncScheduleRule.pushOnHide(changed = true, pending = 0))
        assertTrue(SyncScheduleRule.pushOnHide(changed = false, pending = 3))
    }
}
