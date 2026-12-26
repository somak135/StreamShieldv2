package com.example.service

/**
 * Where the media notification's seek bar is, in MediaSession's terms: [positionMs] at
 * [updateTime] ([android.os.SystemClock.elapsedRealtime]) and the [speed] from there. Android
 * moves the bar by itself (position + (now - updateTime) x speed), so the app sends a new one only
 * when playback jumps (play, pause, seek, a speed change, a new video or song), never every
 * second.
 *
 * Until December 2026 the service sent "position unknown" (-1) at speed 1, and Android counted
 * from -1 at the last update: a song at 3:28 of 3:51 showed 0:50 (the owner's phone, build 51).
 *
 * The players report an anchor: the exact position at a wall-clock moment (the page's
 * `Date.now()`, or the downloads player's `System.currentTimeMillis()`) and the rate it moves
 * at from there (0 while paused, waiting for data or in an ad). [fromAnchor] turns it into this.
 */
data class SessionPosition(val positionMs: Long, val speed: Float, val updateTime: Long) {

    /** A position Android can show (live streams and unknown lengths have none). */
    val known: Boolean get() = positionMs >= 0

    /** The position Android shows at [elapsed]. */
    fun at(elapsed: Long): Long =
        if (!known) positionMs else positionMs + ((elapsed - updateTime).coerceAtLeast(0L) * speed).toLong()

    /** Stopped where it is at [elapsed] (the notification's Pause, before the player confirms). */
    fun frozen(elapsed: Long): SessionPosition =
        if (!known) unknown() else SessionPosition(at(elapsed), 0f, elapsed)

    /** Moving again at [rate] from where it is at [elapsed] (the notification's Play). */
    fun moving(elapsed: Long, rate: Float): SessionPosition =
        if (!known) unknown() else SessionPosition(at(elapsed), rate, elapsed)

    /** Moved to [ms] at [elapsed] (the notification's seek bar), at the same speed. */
    fun seekedTo(ms: Long, elapsed: Long): SessionPosition =
        if (!known) this else SessionPosition(ms.coerceAtLeast(0L), speed, elapsed)

    /**
     * What the MediaSession gets for a video or song of [durationSec] that [playing] or not: this
     * position, not moving while paused; with no position (or no length) "unknown" at speed 0,
     * never at speed 1, at which Android counts from -1 at the update and shows the time since
     * then, the owner's bug again (between two songs, a page still loading its video).
     */
    fun forSession(playing: Boolean, durationSec: Int): SessionPosition = when {
        !known || durationSec <= 0 -> unknown()
        playing -> this
        else -> copy(speed = 0f)
    }

    companion object {
        /** MediaSession's "position unknown" (PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN). */
        const val UNKNOWN_MS = -1L

        /**
         * No position: what live streams get (no seek bar, no seeking), and a video whose
         * position is not known yet. Never moving (see [forSession]).
         */
        fun unknown() = SessionPosition(UNKNOWN_MS, 0f, 0L)

        /**
         * The notification's position from a player's anchor: [anchorMs] at the wall-clock
         * moment [anchorAt] (ms since 1970), moving at [anchorRate]. [playing] is whether the
         * player really plays now: otherwise it does not move, whatever the anchor says (the app
         * holds the notification "playing" between two videos). The anchor's moment is turned
         * into Android's clock with the two clocks read now ([nowWall], [nowElapsed]): the
         * offset between them stays the same unless someone sets the phone's time, so when this
         * runs does not matter. [durationMs] 0 (not known) or [live] give no position, and so
         * does a missing anchor ([anchorMs] < 0 or [anchorAt] 0).
         */
        fun fromAnchor(
            anchorMs: Long,
            anchorAt: Long,
            anchorRate: Float,
            playing: Boolean,
            durationMs: Long,
            live: Boolean,
            nowWall: Long,
            nowElapsed: Long
        ): SessionPosition {
            if (live || durationMs <= 0L || anchorMs < 0L || anchorAt <= 0L) return unknown()
            // An anchor "from the future" (the phone's time was set back since): taken as now.
            val updateTime = nowElapsed - (nowWall - anchorAt).coerceAtLeast(0L)
            val speed = if (playing && anchorRate > 0f) anchorRate else 0f
            return SessionPosition(anchorMs.coerceIn(0L, durationMs), speed, updateTime)
        }
    }
}
