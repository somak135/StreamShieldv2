package com.example.browser

import kotlin.math.max
import kotlin.math.min

/**
 * The pull-down that minimizes the player (on a video's picture, [PlayerDragLayout]) and the swipe
 * down on YouTube Music's song screen ([MusicSwipe]): when letting go minimizes, and how the page
 * glides on from there.
 */
object PullDownRule {
    /** Far enough from where the finger went down (dp). */
    const val MIN_DISTANCE_DP = 140f
    /** Or a flick: at least this fast (dp per ms) ... */
    const val FLICK_DP_PER_MS = 0.8f
    /** ... and at least this far (dp). */
    const val FLICK_MIN_DISTANCE_DP = 48f

    /** The shortest glide (ms), so a fast flick near the end still shows a few frames. */
    const val MIN_GLIDE_MS = 100
    /**
     * The glide's steepest start, in distances per duration: a cubic Hermite curve that starts
     * steeper than 3 overshoots its end and comes back.
     */
    const val MAX_START_SLOPE = 3f

    /** Letting go [distanceDp] below where the finger went down, at [velocityDpPerMs] (down > 0). */
    fun minimizes(distanceDp: Float, velocityDpPerMs: Float): Boolean =
        distanceDp >= MIN_DISTANCE_DP || (velocityDpPerMs >= FLICK_DP_PER_MS && distanceDp >= FLICK_MIN_DISTANCE_DP)

    /**
     * After letting go: [remainingPx] still to go, the finger moving at [velocityPxPerMs], and
     * [fullMs] the time the rest of the move takes from rest (the YouTube app's min/max time
     * scaled to what is left). The page goes on at the finger's speed and slows to a stop at the
     * end, so neither the place nor the speed jumps where the finger lets go; only a flick so
     * fast that [fullMs] would overshoot makes it shorter.
     */
    fun glide(remainingPx: Float, velocityPxPerMs: Float, fullMs: Int): Glide {
        if (remainingPx <= 1f) return Glide(MIN_GLIDE_MS, 0f)
        val v = max(0f, velocityPxPerMs)
        var ms = max(MIN_GLIDE_MS, fullMs)
        var slope = v * ms / remainingPx
        if (slope > MAX_START_SLOPE) {
            ms = max(MIN_GLIDE_MS, (MAX_START_SLOPE * remainingPx / v).toInt())
            slope = min(MAX_START_SLOPE, v * ms / remainingPx)
        }
        return Glide(ms, slope)
    }

    /**
     * A glide [ms] long that starts with slope [startSlope] (the fraction of the way per fraction
     * of the time: the finger's speed) and ends at rest.
     */
    class Glide(val ms: Int, val startSlope: Float) {
        /** The fraction of the way at [fraction] of the time (both 0..1). */
        fun at(fraction: Float): Float {
            val t = fraction.coerceIn(0f, 1f)
            val t2 = t * t
            val t3 = t2 * t
            return (t3 - 2f * t2 + t) * startSlope + (3f * t2 - 2f * t3)
        }
    }
}
