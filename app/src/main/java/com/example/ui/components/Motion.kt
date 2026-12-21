package com.example.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import kotlin.math.PI
import kotlin.math.cos

/**
 * Durations and curves for the app's own transitions: the YouTube app's values (version 21.18,
 * 2026-12-21), so moving between screens feels the same. Only the numbers are YouTube's.
 */
object Motion {
    /** A video page opened from a list slides up from the bottom ("reveal from bottom"). */
    const val PLAYER_OPEN_MS = 335

    /**
     * Full player <-> mini-player. From rest the whole time runs (fast-out-slow-in); after a drag
     * only the part still to go runs, slowing down ([DecelerateEasing]).
     */
    const val PLAYER_MIN_MAX_MS = 410

    /** The floating mini-player closed ("down and out"), with [EmphasizedDecelerate]. */
    const val PLAYER_DISMISS_MS = 500

    /** Emphasized decelerate (0.05, 0, 0, 1). */
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0f, 0f, 1f)

    /** How much the video page fades as it slides down (alpha left at the bottom: 1 - this). */
    const val PLAYER_SLIDE_FADE = 0.6f

    /** Pushing or popping a page (browse page, Library sub-screens): a fade with a 5% zoom. */
    const val PAGE_MS = 150
    const val PAGE_ZOOM = 0.05f
}

/** Android's AccelerateDecelerateInterpolator. */
val AccelerateDecelerateEasing = Easing { t -> (cos((t + 1) * PI) / 2.0 + 0.5).toFloat() }

/** Android's DecelerateInterpolator (factor 1). */
val DecelerateEasing = Easing { t -> 1f - (1f - t) * (1f - t) }

/** Milliseconds left of a [total] ms transition that is [done] (0..1) of the way there. */
fun remainingMs(total: Int, done: Float): Int = (total * (1f - done.coerceIn(0f, 1f))).toInt().coerceAtLeast(1)
