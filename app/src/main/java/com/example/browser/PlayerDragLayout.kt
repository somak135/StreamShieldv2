package com.example.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max

/**
 * Holds the player WebView and takes a downward drag that starts on the video away from the page,
 * the way the YouTube app's watch page does: once the finger has moved more than Android's touch
 * slop, mostly downward, the page gets a cancel and the drag is reported from here, on the main
 * thread, without the round trip through the page script (which followed the finger a frame or
 * two late, and later still when the page was busy).
 *
 * The video is the top 16:9 of the page (video pages show it at the very top, shield.js
 * WATCH_TOP_CSS). Taps, double taps, sideways moves (the seek bar) and upward moves stay the
 * page's, and so does the strip along the video's bottom edge where the seek bar sits. Distances
 * are reported in dp, which is the page's CSS px, so the thresholds match the page script's.
 */
class PlayerDragLayout(context: Context) : FrameLayout(context) {
    /** Read at the start of each touch: a video page is open and may be minimized by a drag. */
    var dragEnabled: () -> Boolean = { false }

    /** The drag so far (dp below where it was taken over, so the page does not jump). */
    var onDrag: (distanceDp: Float) -> Unit = {}

    /**
     * The finger was lifted (or the drag cancelled): distance in dp from where it went down,
     * speed in dp per ms (down > 0).
     */
    var onRelease: (distanceDp: Float, velocityDpPerMs: Float, cancelled: Boolean) -> Unit = { _, _, _ -> }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val seekStripPx = SEEK_STRIP_DP * density

    private var downX = 0f
    private var downY = 0f
    private var startY = 0f
    private var lastDistanceDp = 0f
    private var candidate = false
    private var dragging = false
    private var tracker: VelocityTracker? = null

    private fun videoBottomPx(): Float = width * 9f / 16f - seekStripPx

    // Positions are taken on the screen (raw), not in this view: the view itself slides down with
    // the drag, so its own coordinates would see the finger hardly move (the YouTube app's drag
    // uses raw coordinates for the same reason).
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
                candidate = ev.y < videoBottomPx() && dragEnabled()
                // The speed is tracked from the touch-down: a quick flick may be taken over on
                // its last move only, and two points would give no speed.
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
                    // Sideways (seek bar, swipes) or upward: the page's own gesture.
                    abs(dx) > touchSlop && abs(dx) >= abs(dy) -> reset()
                    dy < -touchSlop -> reset()
                    dy > touchSlop && dy > abs(dx) * 1.3f -> {
                        dragging = true
                        startY = ev.rawY
                        lastDistanceDp = 0f
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!dragging) reset()
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")    // a drag, not a click
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(ev)
        addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                lastDistanceDp = max(0f, ev.rawY - startY) / density
                onDrag(lastDistanceDp)
            }
            MotionEvent.ACTION_UP -> {
                // The decision counts from where the finger went down (as the YouTube app's fling
                // check does): a quick flick can be past the slop in its first move already.
                val totalDp = max(0f, ev.rawY - downY) / density
                val velocity = tracker?.let {
                    it.computeCurrentVelocity(1)    // px per ms
                    it.yVelocity / density
                } ?: 0f
                onRelease(totalDp, velocity, false)
                reset()
            }
            // A second finger or the system took the gesture: no minimize.
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                onRelease(lastDistanceDp, 0f, true)
                reset()
            }
        }
        return true
    }

    private fun reset() {
        candidate = false
        dragging = false
        tracker?.recycle()
        tracker = null
    }

    companion object {
        /** Along the video's bottom edge: YouTube's seek bar, left to the page. */
        const val SEEK_STRIP_DP = 24f
    }
}
