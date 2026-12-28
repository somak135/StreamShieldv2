package com.example.nativeplayer

/**
 * Taps on the native video (28 Dec 2026, the owner: "i cannot double tap on it to skip forward or
 * backward"), as in the YouTube app: a double tap on the left third goes back [STEP_S] seconds, on
 * the right third forward; more taps on the same side while its ripple shows ([CONTINUE_MS] after
 * the last one) add [STEP_S] each ("20 seconds", "30 seconds"...). A double tap in the middle is
 * one tap: its second tap does nothing. A single tap shows or hides the controls at once, never
 * after the double-tap wait: the second tap of a double tap on a side then hides what the first one
 * showed (YouTube's double tap plays over a clear picture). While a second tap may come
 * ([claims]), the video takes the touch even where the first tap showed a control.
 *
 * Adapted from Flow (github.com/Flow-Tube/Flow, GPL-3.0, commit 5939851:
 * ui/components/videoplayer/gesture/DoubleTapSeekZones.kt, PlayerTapPolicy.kt and the seek
 * accumulation in PlayerTapGestures.kt): the zones by thirds, the decision at the finger's lift
 * (its "instant" reveal, the default there) and the window in which a tap on the same side goes on
 * seeking (800 ms there too). Flow's centre double tap plays or pauses; here it does nothing
 * special (the owner's brief). Flow's edge strip for the back gesture is not needed: the native
 * video sits at the top of the page, where the system's back gesture strip is not.
 *
 * Pure (times passed in); tested on the JVM. Main thread.
 */
class NativeTapSeek(private val doubleTapMs: Long = DOUBLE_TAP_MS) {
    enum class Zone { BACK, CENTER, FORWARD }

    /** What a tap does. */
    sealed class Action {
        /** Show the controls if hidden, else hide them. */
        object Toggle : Action()

        /** The second tap of a centre double tap: nothing. */
        object Ignore : Action()

        /**
         * Seek [forward] (or back) by [steps] × [STEP_S] from where the seek began ([started]: the
         * first tap of this seek; its start point is the position now). The controls hide.
         */
        data class Seek(val forward: Boolean, val steps: Int, val started: Boolean) : Action()
    }

    private var lastTapAt = 0L
    private var lastZone = Zone.CENTER
    private var seekZone: Zone? = null
    private var seekUntil = 0L
    private var steps = 0

    /** The finger lifted at [x] of a video [width] wide at [now] (ms). */
    fun tap(x: Float, width: Float, now: Long): Action = tap(zoneOf(x, width), now)

    fun tap(zone: Zone, now: Long): Action {
        // More taps on the side whose ripple still shows: further.
        val side = seekZone
        if (side != null && now <= seekUntil && zone == side) {
            steps++
            seekUntil = now + CONTINUE_MS
            lastTapAt = 0L
            return Action.Seek(side == Zone.FORWARD, steps, started = false)
        }
        seekZone = null
        steps = 0
        // The second tap of a double tap.
        if (lastTapAt > 0L && now - lastTapAt <= doubleTapMs && zone == lastZone) {
            lastTapAt = 0L
            if (zone == Zone.CENTER) return Action.Ignore
            seekZone = zone
            steps = 1
            seekUntil = now + CONTINUE_MS
            return Action.Seek(zone == Zone.FORWARD, 1, started = true)
        }
        lastTapAt = now
        lastZone = zone
        return Action.Toggle
    }

    /** A seek's ripple is showing on that side now. */
    fun seeking(now: Long): Boolean = seekZone != null && now <= seekUntil

    /**
     * A touch going down in [zone] at [now] may be the next tap of a double tap or of a seek going
     * on: the video takes it, not a control the first tap just showed (play/pause in the middle,
     * CC at the top right, the seek bar along the bottom; review of the native polish, finding 1).
     * Asked at the touch's down, which comes before its lift: within [doubleTapMs] of the last lift.
     */
    fun claims(zone: Zone, now: Long): Boolean {
        val side = seekZone
        if (side != null && now <= seekUntil && zone == side) return true
        return lastTapAt > 0L && now - lastTapAt <= doubleTapMs && zone == lastZone
    }

    fun claims(x: Float, width: Float, now: Long): Boolean = claims(zoneOf(x, width), now)

    /** Forgets everything (another video, the controls out of sight). */
    fun reset() {
        lastTapAt = 0L
        seekZone = null
        steps = 0
        seekUntil = 0L
    }

    companion object {
        /** Each double tap and each tap after it moves this far (s). */
        const val STEP_S = 10

        /** A tap on the same side this long after the last one goes on seeking (ms; Flow's DOUBLE_TAP_SEEK_WINDOW_MS). */
        const val CONTINUE_MS = 800L

        /** Two taps this close are a double tap (ms; Android's ViewConfiguration.getDoubleTapTimeout()). */
        const val DOUBLE_TAP_MS = 300L

        /** Each side zone is this share of the video's width (Flow's DoubleTapSeekZone.NORMAL, YouTube's). */
        const val SIDE_FRACTION = 1f / 3f

        fun zoneOf(x: Float, width: Float): Zone = when {
            width <= 0f -> Zone.CENTER
            x < width * SIDE_FRACTION -> Zone.BACK
            x > width * (1f - SIDE_FRACTION) -> Zone.FORWARD
            else -> Zone.CENTER
        }

        /** Where a seek of [steps] lands from [fromMs] in a video [durationMs] long (0: unknown). */
        fun targetMs(fromMs: Long, forward: Boolean, steps: Int, durationMs: Long): Long {
            val move = steps * STEP_S * 1000L
            val t = if (forward) fromMs + move else fromMs - move
            val top = if (durationMs > 0) durationMs else Long.MAX_VALUE
            return t.coerceIn(0L, top)
        }

        /** The ripple's words: "10 seconds", "20 seconds"... */
        fun label(steps: Int): String = "${steps * STEP_S} seconds"
    }
}
