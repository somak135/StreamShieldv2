package com.example.recommend

/**
 * What happened in a play's first [WINDOW_MS] (30 s), for the learned ranking's labels and the
 * quick exits ([RecRanker.INTERRUPTED], [RecRanker.FAILED]; kept with the play, play_events.flags):
 * - interrupted: the player paused without the user asking (not at the end, not waiting for data)
 *   while another sound had the audio (a call ringing or going on, another app playing; checked
 *   at the pause and again [RECHECK_MS] later, as the ring can start a moment after), or the app
 *   went to the background because the screen went off;
 * - stalled: the player waited for data for [STALL_MS] or more.
 * Leaving the app with the screen on is not an interruption (that can itself be a rejection).
 *
 * Fed by the ViewModel on the main thread: [started] with each play the play log starts, [onState]
 * with each state report of the page, [recheck] [RECHECK_MS] after a pause it asks for, and
 * [onHidden] when the app goes to the background. Each returns the flags newly learned for the
 * current play (0: none), to be written with the play (batched with its progress).
 */
class PlayInterruptions {
    private var videoId = ""
    private var startedAt = 0L
    private var flags = 0
    /** When the current stall began (ms since 1970; 0: none seen). */
    private var stallSince = 0L
    /** A pause that may be an interruption, waiting for [recheck]. */
    private var pausedAt = 0L

    /** A pause is waiting for [recheck] (call it [RECHECK_MS] later). */
    val awaitingRecheck: Boolean get() = pausedAt != 0L

    /**
     * A play of [id] began at [now]. Returns flags for the play before it (a stall still going on
     * when it was left), to be written before the new one starts.
     */
    fun started(id: String, now: Long): Int {
        val previous = stallFlag(now) and flags.inv()
        videoId = id
        startedAt = now
        flags = 0
        stallSince = 0L
        pausedAt = 0L
        return previous
    }

    /**
     * A state report of the page: [wasPlaying] the same video was playing at the last report;
     * [audioBusy] tells whether another sound has the audio (asked only for a pause that may be
     * an interruption).
     */
    fun onState(
        id: String,
        wasPlaying: Boolean,
        playing: Boolean,
        userPaused: Boolean,
        ended: Boolean,
        stallAt: Long,
        now: Long,
        audioBusy: () -> Boolean
    ): Int {
        if (id.isEmpty() || id != videoId) return 0
        var found = 0
        if (stallAt > 0L) {
            if (stallSince == 0L && stallAt - startedAt <= WINDOW_MS) stallSince = stallAt
            found = found or stallFlag(now)
        } else if (stallSince != 0L) {
            found = found or stallFlag(now)
            stallSince = 0L
        }
        if (playing) pausedAt = 0L
        if (wasPlaying && !playing && !userPaused && !ended && stallAt == 0L && now - startedAt <= WINDOW_MS) {
            if (audioBusy()) found = found or RecRanker.INTERRUPTED else pausedAt = now
        }
        return add(found)
    }

    /** [RECHECK_MS] after a pause [onState] could not explain: is another sound on now? */
    fun recheck(id: String, audioBusy: Boolean): Int {
        if (pausedAt == 0L || id != videoId) return 0
        pausedAt = 0L
        return if (audioBusy) add(RecRanker.INTERRUPTED) else 0
    }

    /** The app went to the background at [now]; [screenOff]: because the screen went off. */
    fun onHidden(screenOff: Boolean, now: Long): Int {
        if (videoId.isEmpty()) return 0
        var found = stallFlag(now)
        if (screenOff && now - startedAt <= WINDOW_MS) found = found or RecRanker.INTERRUPTED
        return add(found)
    }

    private fun stallFlag(now: Long): Int =
        if (stallSince != 0L && now - stallSince >= STALL_MS) RecRanker.FAILED else 0

    /** The bits of [found] not reported yet for this play. */
    private fun add(found: Int): Int {
        val fresh = found and flags.inv()
        flags = flags or fresh
        return fresh
    }

    companion object {
        /** Only a play's first 30 s count (a play left later is not "left at once"). */
        const val WINDOW_MS = 30_000L
        /** Waiting for data this long is a stall (a moment's buffering is not). */
        const val STALL_MS = 3_000L
        const val RECHECK_MS = 1_500L
    }
}
