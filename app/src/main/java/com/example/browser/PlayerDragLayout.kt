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
 *
 * A downward drag that starts below the video is taken too when the page says it may be
 * ([uprightAllowed]: a video page at its top, no YouTube panel open): it moves the video into
 * upright full screen ([onUprightDrag], [onUprightRelease]; see UprightTransition).
 *
 * On YouTube Music's song screen ([musicDragEnabled]) a downward drag anywhere above the
 * progress bar is taken the same way when the page agreed to the touch ([musicAllowed]): it
 * minimizes the song as YouTube Music's ⌄ does ([onMusicDrag], [onMusicRelease]; see [MusicSwipe]).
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

    /**
     * A drag below the video may move it into upright full screen: the page agreed for the
     * touch that went down at [downTime] (uptime ms).
     */
    var uprightAllowed: (downTime: Long) -> Boolean = { false }

    /** A drag below the video was taken (it starts moving the video). */
    var onUprightStart: () -> Unit = {}

    /** The finger is [dyPx] below where it touched. */
    var onUprightDrag: (dyPx: Float) -> Unit = {}

    var onUprightRelease: (velocityDpPerMs: Float, cancelled: Boolean) -> Unit = { _, _ -> }

    /** Read at the start of each touch: YouTube Music's song screen is shown full size. */
    var musicDragEnabled: () -> Boolean = { false }

    /**
     * The page agreed that the touch that went down at [downTime] (uptime ms), [downYPx] from
     * this view's top, may start the swipe down (it is above the progress bar).
     */
    var musicAllowed: (downTime: Long, downYPx: Float) -> Boolean = { _, _ -> false }

    /** The swipe down on the song screen was taken. */
    var onMusicStart: () -> Unit = {}

    /** The swipe so far (dp below where it was taken, so the screen does not jump). */
    var onMusicDrag: (distanceDp: Float) -> Unit = {}

    /** As [onRelease], for the song screen's swipe. */
    var onMusicRelease: (distanceDp: Float, velocityDpPerMs: Float, cancelled: Boolean) -> Unit = { _, _, _ -> }

    // Read when used: MainActivity handles density changes itself (Display size), so this view
    // outlives them, and the app turns the distances back into px with the density of the moment.
    // A density kept from the start would move the page off the finger and shift the thresholds.
    private val touchSlop: Int get() = ViewConfiguration.get(context).scaledTouchSlop
    private val density: Float get() = resources.displayMetrics.density
    private val seekStripPx: Float get() = SEEK_STRIP_DP * density

    private var downX = 0f
    private var downY = 0f
    /** Where the touch went down in this view (the page's agreement names a place in it). */
    private var downViewY = 0f
    private var startY = 0f
    private var lastDistanceDp = 0f
    private var candidate = false
    private var dragging = false
    /** The touch went down below the video (an upright full-screen drag, if it becomes one). */
    private var below = false
    /** The touch went down on YouTube Music's song screen (its swipe down, if it becomes one). */
    private var music = false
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
                downViewY = ev.y
                candidate = dragEnabled()
                below = candidate && ev.y > width * 9f / 16f
                if (candidate && !below && ev.y >= videoBottomPx()) candidate = false
                // YouTube Music's song screen (never at the same time as a video page).
                if (!candidate && musicDragEnabled()) {
                    candidate = true
                    music = true
                }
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
                    dy > touchSlop && dy > abs(dx) * 1.3f -> when {
                        music -> when {
                            musicAllowed(ev.downTime, downViewY) -> {
                                dragging = true
                                startY = ev.rawY
                                lastDistanceDp = 0f
                                parent?.requestDisallowInterceptTouchEvent(true)
                                onMusicStart()
                            }
                            // The page's answer comes from its own touch handler, as below the video.
                            ev.eventTime - ev.downTime > UPRIGHT_WAIT_MS -> reset()
                        }
                        !below -> {
                            dragging = true
                            startY = ev.rawY
                            lastDistanceDp = 0f
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        uprightAllowed(ev.downTime) -> {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            onUprightStart()
                        }
                        // The page's answer comes from its own touch handler; past this the
                        // drag stays the page's.
                        ev.eventTime - ev.downTime > UPRIGHT_WAIT_MS -> reset()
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
        if (below) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> onUprightDrag(max(0f, ev.rawY - downY))
                MotionEvent.ACTION_UP -> {
                    onUprightRelease(velocityDpPerMs(), false)
                    reset()
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    onUprightRelease(0f, true)
                    reset()
                }
            }
            return true
        }
        val drag = if (music) onMusicDrag else onDrag
        val release = if (music) onMusicRelease else onRelease
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                lastDistanceDp = max(0f, ev.rawY - startY) / density
                drag(lastDistanceDp)
            }
            MotionEvent.ACTION_UP -> {
                // The decision counts from where the finger went down (as the YouTube app's fling
                // check does): a quick flick can be past the slop in its first move already.
                val totalDp = max(0f, ev.rawY - downY) / density
                release(totalDp, velocityDpPerMs(), false)
                reset()
            }
            // A second finger or the system took the gesture: no minimize.
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                release(lastDistanceDp, 0f, true)
                reset()
            }
        }
        return true
    }

    /** The finger's speed now (dp per ms, down > 0). */
    private fun velocityDpPerMs(): Float = tracker?.let {
        it.computeCurrentVelocity(1)    // px per ms
        it.yVelocity / density
    } ?: 0f

    private fun reset() {
        candidate = false
        dragging = false
        below = false
        music = false
        tracker?.recycle()
        tracker = null
    }

    companion object {
        /** Along the video's bottom edge: YouTube's seek bar, left to the page. */
        const val SEEK_STRIP_DP = 24f
        /** How long a drag below the video waits for the page's agreement. */
        const val UPRIGHT_WAIT_MS = 250L
    }
}
