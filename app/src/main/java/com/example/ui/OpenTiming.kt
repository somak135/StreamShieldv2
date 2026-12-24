package com.example.ui

/**
 * A video the app asked the player page to open, for Settings → Diagnostics (elapsed realtime,
 * ms; 0: not yet): the tap ([at]), when its page started loading or it opened inside the loaded
 * page ([pageStartedAt]), and when the page first reported it playing ([playingAt]) and its
 * first frame drawn ([frameAt]).
 */
internal data class OpenRequest(
    val videoId: String,
    val at: Long,
    val pageStartedAt: Long = 0L,
    val playingAt: Long = 0L,
    val frameAt: Long = 0L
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
     * [open] after the player page reported [videoId] as [playing] / with its first frame drawn
     * ([frame]) at [now]: the first of each is kept. Reports before the new page started are the
     * old page's (reopening the video that was loaded reloads the page) and do not count. Once the
     * opened video has played and the page shows another one, the open is over (null), so a later
     * visit to the same video inside the page is not given this tap's times.
     */
    fun afterReport(open: OpenRequest?, videoId: String, playing: Boolean, frame: Boolean, now: Long): OpenRequest? {
        if (open == null || videoId.isBlank()) return open
        if (videoId != open.videoId) return if (open.playingAt > 0L || open.frameAt > 0L) null else open
        if (open.pageStartedAt == 0L) return open
        val playingAt = if (open.playingAt == 0L && playing) now else open.playingAt
        val frameAt = if (open.frameAt == 0L && frame) now else open.frameAt
        return if (playingAt == open.playingAt && frameAt == open.frameAt) open else open.copy(playingAt = playingAt, frameAt = frameAt)
    }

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
}
