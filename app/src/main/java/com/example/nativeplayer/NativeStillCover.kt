package com.example.nativeplayer

/**
 * When the native picture's last frame, held over the page after a fallback
 * ([NativeVideoPlayer.still]), goes away (the fallback audit of 28 Dec 2026, item C: the page
 * showed YouTube's "An error occurred" of the stripped response, then black, for the 1.5-6 s its
 * player needed to take over).
 *
 * It goes once the page's own player has drawn the video's first frame: a report of that video
 * with `frame` true, but only after the page forgot the native first frame it was told of
 * (shield.js `nativeFallback` clears it when its player loads the video, so a report with
 * `frame` false comes first) or the page answered 'later' (it had the video's streams all along,
 * its picture is its own). Also after [MAX_MS] (a paused handover may draw nothing new), except
 * while the handover waits for the network ([due]'s `waiting`; the clock starts again when it is
 * handed over, [restart]). Another video, a touch, PiP or the app's own load of another page take
 * it away at once (BrowserController). Main thread only; pure, tested on the JVM.
 */
class NativeStillCover {
    /** The video the still shows (null: none). */
    var videoId: String? = null
        private set
    private var since = 0L
    private var pageForgot = false

    fun show(id: String, now: Long) {
        videoId = id
        since = now
        pageForgot = false
    }

    fun clear() {
        videoId = null
        pageForgot = false
    }

    /** The handover's clock starts again (handed over after a wait for the network). */
    fun restart(now: Long) {
        if (videoId != null) since = now
    }

    /** The page's answer to the handover ('ok', 'later', 'no', 'gone'): true when the still goes now. */
    fun answer(answer: String?): Boolean {
        if (videoId == null) return false
        return when (answer) {
            "later" -> {
                pageForgot = true
                false
            }
            "ok", "no" -> false
            // The page shows another video, or no page answered: nothing of this video to wait for.
            else -> true
        }
    }

    /** A page report of [id] with its first-frame flag [frame]: true when the still goes now. */
    fun report(id: String, frame: Boolean): Boolean {
        if (videoId == null || id != videoId) return false
        if (!frame) {
            pageForgot = true
            return false
        }
        return pageForgot
    }

    /** True when the still has been up [MAX_MS] ([waiting]: the handover waits for the network). */
    fun due(now: Long, waiting: Boolean): Boolean = videoId != null && !waiting && now - since >= MAX_MS

    companion object {
        /** The still stays at most this long after the handover (ms). */
        const val MAX_MS = 10_000L
    }
}
