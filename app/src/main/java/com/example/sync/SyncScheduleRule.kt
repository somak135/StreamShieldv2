package com.example.sync

/**
 * When the app syncs on its own (SPEC 4, "Push" and "Pull"), as pure decisions so they can be
 * tested without a clock:
 *
 * - **Coming to the front**: pull and push, unless a sync started less than [Timing.showGapMs]
 *   ago (a lock and unlock, or a trip to the code scanner, should not sync twice). At app start
 *   it waits [Timing.startDelayMs], so a video opened at once is not slowed.
 * - **A local change while the app is open**: a push [Timing.debounceMs] after the last change,
 *   but never more than [Timing.maxWaitMs] after the first one not yet sent. Playback progress is
 *   written every 15 s, so without the cap a long video would never be sent while it plays;
 *   with it, a video playing costs one small request every 2 minutes.
 * - **Going to the background**: push only when something waits to be sent (no request otherwise).
 * - **Playback stopping while the app is hidden** (paused from the notification, the lock screen
 *   or headphones part way through a video, the player closed): one push of what waits, unless
 *   a sync started less than [Timing.stopGapMs] ago (one still running then is followed by one
 *   more), so the other devices can offer "Continue" from where it stopped (the owner's
 *   decision, December 2026). Not for a song, a Short, a video that ended or the moment between
 *   two videos, which no device would offer ([ContinueRule.couldOffer]). Never per progress write,
 *   no timer.
 * - Hourly from [SyncWorker], with a network.
 */
object SyncScheduleRule {

    data class Timing(
        val debounceMs: Long = 30_000L,
        val maxWaitMs: Long = 120_000L,
        val showGapMs: Long = 30_000L,
        /** The first sync after the app starts waits this long: a video opened at once comes first. */
        val startDelayMs: Long = 5_000L,
        /** How long the invitation QR code (it holds the secret) stays on screen (SPEC 6). */
        val inviteShownMs: Long = 120_000L,
        /** Playback stopping while hidden pushes only this long after the last sync started. */
        val stopGapMs: Long = 30_000L
    )

    /** How long to wait before pushing local changes made between [firstChangeAt] and [lastChangeAt]. */
    fun pushDelay(firstChangeAt: Long, lastChangeAt: Long, now: Long, timing: Timing = Timing()): Long {
        val first = if (firstChangeAt <= 0L) lastChangeAt else firstChangeAt
        val due = minOf(lastChangeAt + timing.debounceMs, first + timing.maxWaitMs)
        return (due - now).coerceIn(0L, timing.debounceMs)
    }

    /** Whether coming to the front syncs; [lastSyncAt] is when the last sync started (0 = never). */
    fun syncOnShow(lastSyncAt: Long, now: Long, timing: Timing = Timing()): Boolean =
        lastSyncAt <= 0L || now < lastSyncAt || now - lastSyncAt >= timing.showGapMs

    /** Whether going to the background pushes: a change not yet sent, or records the engine still holds. */
    fun pushOnHide(changed: Boolean, pending: Int): Boolean = changed || pending > 0

    /**
     * Whether playback stopping pushes at once: only while the app is hidden (open, a change is
     * sent [Timing.debounceMs] later anyway), only with a change not yet sent, and not within
     * [gapMs] of the last sync's start ([lastSyncAt], 0 = never; a clock that went back counts
     * as due, as in [syncOnShow]).
     */
    fun pushOnPlaybackStopped(visible: Boolean, changed: Boolean, lastSyncAt: Long, now: Long, gapMs: Long = Timing().stopGapMs): Boolean =
        !visible && changed && (lastSyncAt <= 0L || now < lastSyncAt || now - lastSyncAt >= gapMs)
}
