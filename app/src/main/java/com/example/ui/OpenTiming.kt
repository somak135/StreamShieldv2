package com.example.ui

import com.example.data.WebVideoState

/**
 * A video the app asked the player page to open, for Settings → Diagnostics (elapsed realtime,
 * ms; 0: not yet): the tap ([at]), when its page started loading or it opened inside the loaded
 * page ([pageStartedAt]), and when the page first reported it playing ([playingAt]) and its
 * first frame drawn ([frameAt]). [shown]: the page has reported this video since its page
 * started (the address is the video's), so a report of another video after that means the page
 * moved on.
 */
internal data class OpenRequest(
    val videoId: String,
    val at: Long,
    val pageStartedAt: Long = 0L,
    val playingAt: Long = 0L,
    val frameAt: Long = 0L,
    val shown: Boolean = false
) {
    /** From the tap until the page started (ms; -1: unknown). */
    val tapToPageMs: Int get() = since(pageStartedAt)
    /** From the tap until the page said the video plays (ms; -1: not yet). */
    val tapToPlayingMs: Int get() = since(playingAt)
    /** From the tap until the video's first frame was drawn (ms; -1: not yet). */
    val tapToFrameMs: Int get() = since(frameAt)

    private fun since(t: Long): Int = if (t > 0L) (t - at).toInt() else -1
}

/**
 * The app's own start times of a video it opened ("Tap to playing", "Tap to first frame"), the
 * same for every open: a page loaded into the empty or warmed-up player page (the first video
 * after app start), a video opened inside the loaded page, a reload. The page's own times count
 * from the page's start for a loaded page but from the tap for a video opened inside the page, so
 * they cannot be compared across the two; these can.
 */
internal object OpenTiming {

    /**
     * Times are taken only this long after the tap (ms): the app retries a failed page for
     * 2 minutes (PageLoadRetry), and a video that starts later (the user pressed play on a page
     * left unstarted) did not start from this tap.
     */
    const val TIMED_FOR_MS = 120_000L

    /**
     * [open] after the player page reported [state] at [now]: the first "playing" and the first
     * frame drawn are kept.
     *
     * "Playing" is the page's 'playing' event for this video (its start time, `startMs`, is
     * known), not `isPlaying`: that one is "not paused", true as soon as YouTube calls play()
     * while the video still waits for data (a stripped pre-roll waits ~5 s there), and in an
     * in-page open the address names the new video while the old one still plays. A first frame
     * drawn (watched from a 'playing' event) also says it plays: the page's start time can miss
     * the first 'playing' of an in-page open, and "playing" must not come after the first frame.
     *
     * Reports before the new page started are the old page's (reopening the video that was
     * loaded reloads the page) and do not count. The open is over (null) when the page shows
     * another video after it played, drew a frame or was reported at all since its page started:
     * a later visit to the same video inside the page (Back, a mix, autoplay) is not given this
     * tap's times.
     */
    fun afterReport(open: OpenRequest?, state: WebVideoState, now: Long): OpenRequest? {
        val videoId = state.videoId
        if (open == null || videoId.isBlank()) return open
        if (videoId != open.videoId) return if (open.playingAt > 0L || open.frameAt > 0L || open.shown) null else open
        if (open.pageStartedAt == 0L) return open
        val timing = now - open.at <= TIMED_FOR_MS
        val playingAt = if (open.playingAt == 0L && timing && (state.startMs >= 0 || state.frameShown)) now else open.playingAt
        val frameAt = if (open.frameAt == 0L && timing && state.frameShown) now else open.frameAt
        return if (playingAt == open.playingAt && frameAt == open.frameAt && open.shown) {
            open
        } else {
            open.copy(playingAt = playingAt, frameAt = frameAt, shown = true)
        }
    }

    /** [videoId]'s page started loading, or it began opening inside the loaded page, at [now]. */
    fun started(open: OpenRequest?, videoId: String, now: Long): OpenRequest? =
        if (open != null && open.videoId == videoId && open.pageStartedAt == 0L) open.copy(pageStartedAt = now) else open

    /**
     * The page already showed [videoId] when the app opened it (the open answered "same": it only
     * expands and plays). Nothing started, so the open timed is the one that did start it
     * ([before], the open replaced by this tap) if it was for this video, else none.
     */
    fun afterSameVideo(current: OpenRequest?, before: OpenRequest?, videoId: String): OpenRequest? =
        if (current != null && current.videoId == videoId && current.pageStartedAt == 0L) {
            before?.takeIf { it.videoId == videoId }
        } else {
            current
        }

    /**
     * Tapped again while the page still brings [videoId] from an earlier open (the open answered
     * "watching"): that open goes on, so it stays the one timed, from its own tap ([before]).
     * Started by the page itself (a video tapped in the page): this tap is timed from [now].
     */
    fun afterStillComing(current: OpenRequest?, before: OpenRequest?, videoId: String, now: Long): OpenRequest? =
        if (current != null && current.videoId == videoId && current.pageStartedAt == 0L) {
            before?.takeIf { it.videoId == videoId } ?: started(current, videoId, now)
        } else {
            current
        }

    /**
     * The player page loads [videoId] after all, at [now] (its in-page open did not arrive,
     * InPageOpenFallback): still timed from the user's tap, so a start the network held up does
     * not look faster than it was; the page start and any times wait for the new page.
     */
    fun reopening(open: OpenRequest?, videoId: String, now: Long): OpenRequest =
        open?.takeIf { it.videoId == videoId }?.copy(pageStartedAt = 0L, playingAt = 0L, frameAt = 0L, shown = false)
            ?: OpenRequest(videoId, now)
}
