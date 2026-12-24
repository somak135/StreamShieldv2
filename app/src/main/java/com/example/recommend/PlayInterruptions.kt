package com.example.recommend

/**
 * What happened in a play's first [WINDOW_MS] (30 s), for the learned ranking's labels and the
 * quick exits ([RecRanker.INTERRUPTED], [RecRanker.FAILED]; kept with the play, play_events.flags):
 * - interrupted: the player paused without the user asking (not at the end, not waiting for data)
 *   while a call had the audio (ringing or going on) or the screen was off, or while another
 *   app's sound had it [RECHECK_MS] later (asked only then: just after the pause this app's own
 *   stream can still count as playing; a ring can also start a moment after the pause). In this
 *   app playback goes on with the screen off, so the screen going off counts only when the play
 *   then stopped by itself: a skip or a pause from the lock screen, the notification or a headset
 *   is the user's own reaction, as leaving the app with the screen on is (that can itself be a
 *   rejection);
 * - stalled: once the play had really started (its first frame drawn, or playing and not waiting
 *   for data), the player waited for data for [STALL_MS] or more. Waiting before that is the
 *   start: a slow start is not a stall (a stripped pre-roll's server backoff alone takes ~5 s,
 *   AGENTS.md "Slow video starts"), unless it took [START_STALL_MS] or more, or the play was left
 *   while it had been starting for [STALL_MS] or more (it never started, (f)).
 *
 * Fed by the ViewModel on the main thread: [started] with each play the play log starts, [onState]
 * with each state report of the page, [recheck] [RECHECK_MS] after each pause [takeRecheck] hands
 * out, and [onHidden] when the app goes to the background. Each returns the flags newly learned
 * for the current play (0: none), to be written with the play (at most once per flag and play).
 */
class PlayInterruptions {
    private var videoId = ""
    private var startedAt = 0L
    private var flags = 0
    /** When the play really started (first frame, or playing and not waiting); 0: still starting. */
    private var runningAt = 0L
    /** The first report of it playing and not waiting (0: none yet). */
    private var playingAt = 0L
    /** A wait was seen while it was still starting (its end means it started). */
    private var waitedAtStart = false
    /** When the current wait began (ms since 1970, the page's clock; 0: none seen). */
    private var stallSince = 0L
    /** The current wait began while the play was still starting. */
    private var stallAtStart = false
    /** A pause that may be an interruption, waiting for [recheck]. */
    private var pausedAt = 0L
    /** A new pause to recheck, not handed out yet ([takeRecheck]). */
    private var recheckDue = 0L

    /** A pause is waiting for [recheck]. */
    val awaitingRecheck: Boolean get() = pausedAt != 0L

    /**
     * A play of [id] began at [now]. Returns flags for the play before it (left while waiting for
     * data [STALL_MS] or more, also while still starting), to be written before the new one starts.
     */
    fun started(id: String, now: Long): Int {
        val previous = (if (stallSince != 0L && now - stallSince >= STALL_MS) RecRanker.FAILED else 0) and flags.inv()
        videoId = id
        startedAt = now
        flags = 0
        runningAt = 0L
        playingAt = 0L
        waitedAtStart = false
        stallSince = 0L
        stallAtStart = false
        pausedAt = 0L
        recheckDue = 0L
        return previous
    }

    /**
     * A state report of the page: [wasPlaying] the same video was playing at the last report;
     * [frameShown] its first frame was drawn; [pauseExplained] tells whether a call has the audio
     * or the screen is off (asked only for a pause that may be an interruption).
     */
    fun onState(
        id: String,
        wasPlaying: Boolean,
        playing: Boolean,
        frameShown: Boolean,
        userPaused: Boolean,
        ended: Boolean,
        stallAt: Long,
        now: Long,
        pauseExplained: () -> Boolean
    ): Int {
        if (id.isEmpty() || id != videoId) return 0
        var found = 0
        if (stallAt > 0L) {
            // A new wait (one that ended between two reports is replaced: its end is not known,
            // and it was flagged already if a report saw it long enough).
            if (stallAt != stallSince) {
                stallSince = 0L
                if (stallAt - startedAt <= WINDOW_MS) {
                    // Reported playing and not waiting a while before this wait began: it had
                    // started (reports come only on changes, so none may have said so since).
                    if (runningAt == 0L && playingAt != 0L && stallAt - playingAt >= RUNNING_AFTER_MS) runningAt = playingAt
                    stallSince = stallAt
                    stallAtStart = runningAt == 0L
                    if (stallAtStart) waitedAtStart = true
                }
            }
            found = found or stallFlag(now)
        } else if (stallSince != 0L) {
            found = found or stallFlag(now)
            stallSince = 0L
        }
        // Really started: the first frame drawn, or playing and not waiting, once a wait at the
        // start is over or a moment after the play began (a song shows no frame).
        if (playing && stallAt == 0L && playingAt == 0L) playingAt = now
        if (runningAt == 0L && playing && stallAt == 0L && (frameShown || waitedAtStart || now - startedAt >= RUNNING_AFTER_MS)) {
            runningAt = now
        }
        if (playing) pausedAt = 0L
        if (wasPlaying && !playing && !userPaused && !ended && stallAt == 0L && now - startedAt <= WINDOW_MS) {
            if (pauseExplained()) {
                found = found or RecRanker.INTERRUPTED
            } else {
                pausedAt = now
                recheckDue = now
            }
        }
        return add(found)
    }

    /**
     * A pause [onState] could not explain, to [recheck] [RECHECK_MS] later: its time, once per
     * pause (0: none new). Reports during the wait do not ask again.
     */
    fun takeRecheck(): Long {
        val at = recheckDue
        recheckDue = 0L
        return at
    }

    /**
     * [RECHECK_MS] after the pause at [pauseAt] ([takeRecheck]): [audioTaken], a call or another
     * app's sound has the audio now. Nothing if the play went on or another began meanwhile.
     */
    fun recheck(id: String, pauseAt: Long, audioTaken: Boolean): Int {
        if (pausedAt == 0L || pausedAt != pauseAt || id != videoId) return 0
        pausedAt = 0L
        return if (audioTaken) add(RecRanker.INTERRUPTED) else 0
    }

    /** The app went to the background at [now]: a stall going on long enough is noted now. */
    fun onHidden(now: Long): Int {
        if (videoId.isEmpty()) return 0
        return add(stallFlag(now))
    }

    /** The current wait, if it is a stall by [now] (a wait at the start needs [START_STALL_MS]). */
    private fun stallFlag(now: Long): Int {
        if (stallSince == 0L) return 0
        val limit = if (stallAtStart) START_STALL_MS else STALL_MS
        return if (now - stallSince >= limit) RecRanker.FAILED else 0
    }

    /** The bits of [found] not reported yet for this play. */
    private fun add(found: Int): Int {
        val fresh = found and flags.inv()
        flags = flags or fresh
        return fresh
    }

    companion object {
        /** Only a play's first 30 s count (a play left later is not "left at once"). */
        const val WINDOW_MS = 30_000L
        /** Waiting for data this long once playing is a stall (a moment's buffering is not). */
        const val STALL_MS = 3_000L
        /** A start this slow is a stall too (network or player trouble, not an ordinary slow start). */
        const val START_STALL_MS = 15_000L
        /** Playing and not waiting this long after the play began: it has started. */
        const val RUNNING_AFTER_MS = 1_000L
        const val RECHECK_MS = 1_500L
    }
}
