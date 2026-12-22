package com.example.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Holds the full-screen video (the page's full-screen element) and takes a downward swipe on it,
 * as the YouTube app does in full screen (upright or sideways): the video follows the finger and,
 * past [EXIT_DP] or a quick flick, full screen ends ([onExit]); otherwise it slides back. Taps,
 * double taps, sideways moves and upward moves stay the page's, and so do the top and bottom
 * bands where the full-screen controls sit (title and buttons, seek bar and actions).
 */
class FullscreenDragLayout(context: Context) : FrameLayout(context) {
    /** The swipe went far or fast enough: leave full screen. */
    var onExit: () -> Unit = {}

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density

    private var downX = 0f
    private var downY = 0f
    private var candidate = false
    private var dragging = false
    private var tracker: VelocityTracker? = null

    private fun content() = if (childCount > 0) getChildAt(0) else null

    private fun addMovement(ev: MotionEvent) {
        val tr = tracker ?: return
        val raw = MotionEvent.obtain(ev)
        raw.setLocation(ev.rawX, ev.rawY)
        tr.addMovement(raw)
        raw.recycle()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                downX = ev.rawX
                downY = ev.rawY
                candidate = ev.y > height * TOP_BAND && ev.y < height * (1 - BOTTOM_BAND)
                if (candidate) {
                    tracker = VelocityTracker.obtain()
                    addMovement(ev)
                }
            }
            MotionEvent.ACTION_MOVE -> if (candidate && !dragging) {
                addMovement(ev)
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                when {
                    abs(dx) > touchSlop && abs(dx) >= abs(dy) -> reset()
                    dy < -touchSlop -> reset()
                    dy > touchSlop && dy > abs(dx) * 1.3f -> {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!dragging) reset()
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")    // a swipe, not a click
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(ev)
        addMovement(ev)
        val dy = max(0f, ev.rawY - downY)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> content()?.let {
                it.translationY = dy * FOLLOW
                it.alpha = 1f - min(0.5f, dy / max(1f, height.toFloat()))
            }
            MotionEvent.ACTION_UP -> {
                val velocity = tracker?.let {
                    it.computeCurrentVelocity(1)
                    it.yVelocity / density
                } ?: 0f
                if (dy / density >= EXIT_DP || velocity >= EXIT_VELOCITY) onExit() else settle()
                reset()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                settle()
                reset()
            }
        }
        return true
    }

    /** Slides the video back where it was. */
    private fun settle() {
        content()?.animate()?.translationY(0f)?.alpha(1f)?.setDuration(SETTLE_MS)?.start()
    }

    private fun reset() {
        candidate = false
        dragging = false
        tracker?.recycle()
        tracker = null
    }

    companion object {
        /** Bands left to the page's full-screen controls (share of the height). */
        const val TOP_BAND = 0.12f
        const val BOTTOM_BAND = 0.2f
        const val EXIT_DP = 100f
        /** dp per ms (as PlayerDragLayout's minimize flick). */
        const val EXIT_VELOCITY = 0.8f
        /** The video follows the finger at this share of its movement. */
        const val FOLLOW = 0.6f
        const val SETTLE_MS = 200L
    }
}
