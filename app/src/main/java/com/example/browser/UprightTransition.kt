package com.example.browser

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.max

/**
 * The move into (and out of) upright full screen, as the YouTube app does it for a swipe that
 * starts below the video: the page slides down with the finger, black opens above the video and
 * the content below it darkens; let go far or fast enough and the video settles in the middle of
 * a black screen, where full screen then takes over in the same place (no jump); otherwise it
 * slides back. Leaving full screen plays the same move backwards.
 *
 * The page itself ([page], the player WebView, whose video is its top 16:9) is moved with
 * `translationY`; a [Curtain] on the window draws the black around the video.
 */
class UprightTransition(private val activity: Activity, private val page: View) {

    /** Black above the video, and black of [dim] (0..1) below it; the video's own rect stays clear. */
    private class Curtain(context: Context) : View(context) {
        var pageTop = 0f
        var holeTop = 0f
        var holeBottom = 0f
        var dim = 0f
        /** A still of the full-screen video, shown in the hole until the page shows it again. */
        var still: Bitmap? = null
        var stillAlpha = 0f
        private val paint = Paint().apply { color = Color.BLACK }
        private val stillPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()

        override fun onDraw(canvas: Canvas) {
            paint.alpha = 255
            if (holeTop > pageTop) canvas.drawRect(0f, pageTop, width.toFloat(), holeTop, paint)
            paint.alpha = (dim.coerceIn(0f, 1f) * 255).toInt()
            if (paint.alpha > 0) canvas.drawRect(0f, holeBottom, width.toFloat(), height.toFloat(), paint)
            val s = still ?: return
            if (stillAlpha <= 0f) return
            stillPaint.alpha = (stillAlpha.coerceIn(0f, 1f) * 255).toInt()
            dst.set(0f, holeTop, width.toFloat(), holeBottom)
            canvas.drawBitmap(s, null, dst, stillPaint)
        }
    }

    private var curtain: Curtain? = null
    private var animation: FrameAnimation? = null
    /** The video's top in the window when the page is not moved, and its height. */
    private var startTop = 0f
    private var videoHeight = 0f
    /** How far the page moves for the video to sit in the middle of the screen. */
    private var travel = 1f
    private var offset = 0f

    val active: Boolean get() = curtain != null

    /** Share of the way to the middle (0..1). */
    val progress: Float get() = if (travel > 0f) offset / travel else 0f

    /** Puts the curtain up, the page where it is (a swipe begins). */
    fun begin() {
        animation?.cancel()
        if (curtain == null) {
            val decor = activity.window.decorView as? ViewGroup ?: return
            val c = Curtain(activity)
            decor.addView(c, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            curtain = c
            decor.viewTreeObserver.addOnPreDrawListener(keepInPlace)
        }
        measure()
        apply(page.translationY, 0f)
    }

    private fun measure() {
        val decor = activity.window.decorView
        val loc = IntArray(2)
        page.getLocationInWindow(loc)
        startTop = loc[1] - page.translationY
        videoHeight = page.width * 9f / 16f
        travel = max(1f, (decor.height - videoHeight) / 2f - startTop)
    }

    private fun apply(offset: Float, dim: Float) {
        val c = curtain ?: return
        this.offset = offset
        page.translationY = offset
        c.pageTop = startTop
        c.holeTop = startTop + offset
        c.holeBottom = startTop + offset + videoHeight
        c.dim = dim
        c.invalidate()
    }

    /** The finger has moved [dyPx] down since it touched. */
    fun drag(dyPx: Float) {
        if (curtain == null) return
        val o = (dyPx * FOLLOW).coerceIn(0f, travel)
        apply(o, DRAG_DIM * (o / travel))
    }

    /** Let go: far enough, or a flick down ([velocityDpPerMs]), goes on into full screen. */
    fun shouldCommit(velocityDpPerMs: Float): Boolean =
        velocityDpPerMs > -FLICK_BACK && (progress >= COMMIT_PROGRESS || velocityDpPerMs >= FLICK)

    /**
     * Settles the video in the middle on black, then [onSettled] (full screen takes over there).
     * It goes on at the finger's speed ([velocityDpPerMs]) and slows to a stop (a cubic Hermite
     * curve from that speed to 0): a fixed easing jumped from the finger's pace to several times
     * it on the first frame after letting go.
     */
    fun commit(velocityDpPerMs: Float, onSettled: () -> Unit) {
        if (curtain == null) return
        val from = offset
        val fromDim = curtain?.dim ?: 0f
        val delta = travel - from
        if (delta <= 1f) {
            apply(travel, 1f)
            onSettled()
            return
        }
        val ms = SETTLE_MS
        val speed = max(0f, velocityDpPerMs) * page.resources.displayMetrics.density * FOLLOW    // px per ms
        // Tangent at the start, in px over the whole move; at most 3 x the distance (no overshoot).
        val m0 = (speed * ms).coerceAtMost(3f * delta)
        animate(ms, { t ->
            val t2 = t * t
            val t3 = t2 * t
            val p = (2 * t3 - 3 * t2 + 1) * from + (t3 - 2 * t2 + t) * m0 + (-2 * t3 + 3 * t2) * travel
            val f = ((p - from) / delta).coerceIn(0f, 1f)
            apply(p, fromDim + (1f - fromDim) * f)
        }, onSettled, LINEAR)
    }

    /** Slides back (a short swipe, or full screen did not come), and takes the curtain down. */
    fun cancel() {
        if (curtain == null) return
        val from = offset
        val fromDim = curtain?.dim ?: 0f
        animate(BACK_MS, { f -> apply(from * (1f - f), fromDim * (1f - f)) }, end = { finish() })
    }

    /**
     * Leaving full screen: puts the page where the full-screen video was (the middle, plus
     * [extraPx] if the video was being swiped down) on black, then slides it back up.
     */
    fun reverse(extraPx: Float, still: Bitmap? = null) {
        begin()
        val c = curtain ?: return
        // Exactly where the full-screen video was on the screen (it may have been swiped down a
        // little), held there in screen terms: the page moves down when the system bars come
        // back, so its position is read again before every frame ([keepInPlace]).
        val fromAbs = (activity.window.decorView.height - videoHeight) / 2f + max(0f, extraPx)
        c.still = still
        c.stillAlpha = if (still != null) 1f else 0f
        absolute = true
        holeAbs = fromAbs
        dimNow = 1f
        applyAbsolute()
        // The page needs a moment to lay itself out again after full screen: hold (on the still
        // of the video) until it says it has ([pageReady]) or [HOLD_MAX_MS], then slide, the still
        // fading into the page's own video. Eased in and out: frames dropped at the start (the
        // page is busy) then cost little movement.
        waitingForPage = {
            waitingForPage = null
            val stillFrom = curtain?.stillAlpha ?: 0f
            animate(EXIT_MS, { f ->
                // Normally already faded (pageReady); if the page never said, it fades here.
                curtain?.stillAlpha = (stillFrom - f * 3f).coerceAtLeast(0f)
                holeAbs = fromAbs + (pageTopNow() - fromAbs) * f
                dimNow = 1f - f
                applyAbsolute()
            }, { finish() }, EASE_IN_OUT)
        }
        animate(HOLD_MAX_MS, {}, { waitingForPage?.let { whenSmooth(it) } })
    }

    private var waitingForPage: (() -> Unit)? = null

    /** Leaving full screen: the hole's place is kept in screen terms ([holeAbs]). */
    private var absolute = false
    private var holeAbs = 0f
    private var dimNow = 0f
    private val keepInPlace = android.view.ViewTreeObserver.OnPreDrawListener {
        if (absolute) applyAbsolute()
        true
    }

    /** Where the page's top is in the window when not moved (it changes with the system bars). */
    private fun pageTopNow(): Float {
        val loc = IntArray(2)
        page.getLocationInWindow(loc)
        return loc[1] - page.translationY
    }

    private fun applyAbsolute() {
        val c = curtain ?: return
        val top = pageTopNow()
        val translation = holeAbs - top
        val changed = startTop != top || page.translationY != translation || c.holeTop != holeAbs || c.dim != dimNow
        startTop = top
        offset = translation
        if (page.translationY != translation) page.translationY = translation
        c.pageTop = top
        c.holeTop = holeAbs
        c.holeBottom = holeAbs + videoHeight
        c.dim = dimNow
        if (changed) c.invalidate()
    }

    /**
     * The page has laid itself out after leaving full screen: the move back starts once frames
     * come on time again (two in a row within [SMOOTH_FRAME_MS]; at most [SMOOTH_WAIT_MS]). The
     * page and the app are busy right after full screen; started earlier, the first frames of the
     * move were dropped and it jumped.
     */
    fun pageReady() {
        val go = waitingForPage ?: return
        animation?.cancel()
        // The page shows the video again behind the still: let the still go now (the video kept
        // playing, so a still that stayed into the move would show two pictures at once).
        curtain?.let { c ->
            ValueAnimator.ofFloat(c.stillAlpha, 0f).setDuration(STILL_FADE_MS).apply {
                addUpdateListener { v ->
                    c.stillAlpha = v.animatedValue as Float
                    c.invalidate()
                }
                start()
            }
        }
        whenSmooth(go)
    }

    private fun whenSmooth(action: () -> Unit) {
        val choreographer = android.view.Choreographer.getInstance()
        val started = System.nanoTime()
        var last = 0L
        var onTime = 0
        val callback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (waitingForPage == null) return    // finished meanwhile
                if (last != 0L && frameTimeNanos - last <= SMOOTH_FRAME_MS * 1_000_000) onTime++ else onTime = 0
                last = frameTimeNanos
                if (onTime >= 2 || System.nanoTime() - started > SMOOTH_WAIT_MS * 1_000_000) action()
                else choreographer.postFrameCallback(this)
            }
        }
        choreographer.postFrameCallback(callback)
    }

    /** The video's rect on the window now (where the curtain leaves it clear). */
    fun holeRect(): android.graphics.Rect {
        val c = curtain ?: return android.graphics.Rect()
        return android.graphics.Rect(0, c.holeTop.toInt(), c.width, c.holeBottom.toInt())
    }

    /** Where the video sits in full screen (the middle of the window, 16:9), plus [extraPx]. */
    fun centredVideoRect(extraPx: Float): android.graphics.Rect {
        val decor = activity.window.decorView
        val h = decor.width * 9f / 16f
        val top = (decor.height - h) / 2f + extraPx
        return android.graphics.Rect(0, top.toInt().coerceAtLeast(0), decor.width, (top + h).toInt().coerceAtMost(decor.height))
    }

    /** Takes the curtain down and puts the page back (full screen covers it, or the move ended). */
    fun finish() {
        waitingForPage = null
        absolute = false
        if (curtain != null) activity.window.decorView.viewTreeObserver.removeOnPreDrawListener(keepInPlace)
        animation?.cancel()
        animation = null
        curtain?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.still = null
        }
        curtain = null
        offset = 0f
        page.translationY = 0f
    }

    private fun animate(ms: Long, step: (Float) -> Unit, end: () -> Unit, easing: android.animation.TimeInterpolator = DECELERATE) {
        animation?.cancel()
        val a = FrameAnimation(ms, step, end, easing)
        animation = a
        a.start()
    }

    /**
     * Runs [step] once per frame for [ms], eased by [easing], then [end]. Clocked by the frames
     * drawn rather than by the time: right after full screen the page and the app are busy, the
     * first frames reach the screen late and the next ones catch up, and an animation that
     * follows the clock then jumps (measured: two double steps at the start of the move back). A
     * frame that comes one or two frames late moves here as much as an on-time one (at most
     * [ABSORB_FRAMES] of them per animation, so a slow phone still ends about on time; a longer
     * stall catches up). The first frame already moves, so a move continues the finger's without a
     * pause.
     */
    private inner class FrameAnimation(
        private val ms: Long,
        private val step: (Float) -> Unit,
        private val end: () -> Unit,
        private val easing: android.animation.TimeInterpolator,
    ) : android.view.Choreographer.FrameCallback {
        private val periodNs = (1_000_000_000f / (activity.window.decorView.display?.refreshRate?.takeIf { it >= 30f } ?: 60f)).toLong()
        private var lastNs = 0L
        private var doneNs = 0L
        private var absorbed = 0
        private var cancelled = false

        fun start() = android.view.Choreographer.getInstance().postFrameCallback(this)

        fun cancel() {
            cancelled = true
            android.view.Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (cancelled) return
            val elapsed = if (lastNs == 0L) periodNs else frameTimeNanos - lastNs
            lastNs = frameTimeNanos
            doneNs += when {
                elapsed <= periodNs * 3 / 2 -> elapsed
                elapsed <= periodNs * 7 / 2 && absorbed < ABSORB_FRAMES -> { absorbed++; periodNs }
                else -> elapsed
            }
            val f = (doneNs / (ms * 1_000_000f)).coerceAtMost(1f)
            step(easing.getInterpolation(f))
            if (f < 1f) {
                android.view.Choreographer.getInstance().postFrameCallback(this)
            } else {
                cancelled = true
                if (animation === this) animation = null
                end()
            }
        }
    }

    companion object {
        /** The page follows the finger at half its movement (as in the YouTube app). */
        const val FOLLOW = 0.5f
        /** How dark the content below the video gets while dragging (it goes black on commit). */
        const val DRAG_DIM = 0.7f
        const val COMMIT_PROGRESS = 0.3f
        /** dp per ms, down (as the minimize flick) / up (a swipe pulled back). */
        const val FLICK = 0.8f
        const val FLICK_BACK = 0.3f
        const val SETTLE_MS = 320L
        const val BACK_MS = 220L
        const val EXIT_MS = 380L
        /** The longest wait for the page after leaving full screen. */
        const val HOLD_MAX_MS = 500L
        const val SMOOTH_FRAME_MS = 25L
        const val SMOOTH_WAIT_MS = 120L
        const val STILL_FADE_MS = 120L
        /** Late frames per animation that move only one frame's step ([FrameAnimation]). */
        const val ABSORB_FRAMES = 3
        private val DECELERATE = DecelerateInterpolator(1.5f)
        private val LINEAR = android.view.animation.LinearInterpolator()
        private val EASE_IN_OUT = android.view.animation.AccelerateDecelerateInterpolator()
    }
}

/**
 * Black with a still of the video at [rect] (window coordinates), laid over the full-screen view
 * while the page lays itself out for full screen (its first frames show the page as it was),
 * then faded away.
 */
class StillCover(context: Context, private val still: Bitmap?, private val rect: android.graphics.Rect) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        still?.let { canvas.drawBitmap(it, null, RectF(rect), paint) }
    }
}
