package com.example.data

/**
 * Where a video you open continues, as in the YouTube app (agreed November 2026): from where you
 * stopped, if you watched at least [MIN_POSITION_SEC] and stopped before [MAX_FRACTION] of it and
 * more than [END_MARGIN_SEC] before its end; otherwise from the start. Music (YouTube Music and
 * music videos) always starts from the beginning, and so do live streams (no length).
 *
 * Applies to videos you pick (a list in the app, search results, a channel or playlist page, a
 * link, a video tapped in the player page); autoplay, mixes and playlists moving on start at 0:00.
 * A link that already names a time (`t=` / `start=`) keeps it.
 */
object ResumeRule {
    const val MIN_POSITION_SEC = 10
    const val MAX_FRACTION = 0.9f
    const val END_MARGIN_SEC = 10

    /** Seconds to continue from, or 0 for the start. */
    fun resumeAt(positionSec: Int, durationSec: Int, watchedFraction: Float, isMusic: Boolean): Int {
        if (isMusic || durationSec <= 0 || positionSec < MIN_POSITION_SEC) return 0
        if (watchedFraction >= MAX_FRACTION || positionSec >= durationSec - END_MARGIN_SEC) return 0
        return positionSec
    }

    private val START_PARAM = Regex("[?&](t|start)=")

    /** The link already names where to start. */
    fun hasStartTime(url: String): Boolean = START_PARAM.containsMatchIn(url.substringBefore('#'))

    private val START_VALUE = Regex("[?&](?:t|start)=([^&#]*)")
    private val HOURS_MINUTES_SECONDS = Regex("(?:(\\d{1,6})h)?(?:(\\d{1,6})m)?(?:(\\d{1,7})s?)?")

    /**
     * Where the link says to start, in seconds (`t=83s`, `t=1m23s`, `t=1h2m`, `t=83`, `start=83`),
     * or null when it names no time (or 0, or one that cannot be read).
     */
    fun startSec(url: String): Int? {
        val raw = START_VALUE.find(url.substringBefore('#'))?.groupValues?.get(1)?.lowercase()
        if (raw.isNullOrEmpty()) return null
        val m = HOURS_MINUTES_SECONDS.matchEntire(raw) ?: return null
        val (h, min, s) = m.destructured
        val total = (h.toLongOrNull() ?: 0L) * 3600 + (min.toLongOrNull() ?: 0L) * 60 + (s.toLongOrNull() ?: 0L)
        return if (total > 0) total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else null
    }

    /**
     * The player page already shows [url]'s video (BrowserController.open, the page's answer
     * 'same'): the second to jump to when [url]'s time was asked for ([asked]: a "Continue" card
     * from another device, a link that names a time), else null, and it plays on from where it
     * is. Nothing navigates there, so the `t=` alone would do nothing; a resume point the app
     * added itself would only jump the video back a little.
     */
    fun seekWhenShown(url: String, asked: Boolean): Int? = if (asked) startSec(url) else null

    /**
     * The player page is still bringing [url]'s video from an earlier in-page open that starts
     * at [comingFromSec] (null: at no named time; BrowserController.open, the page's answer
     * 'watching'): true when [url]'s time was asked for ([asked]) and is another one, so the page
     * is loaded at that time instead. YouTube starts a loaded page at its `t=`; a seek at once
     * would land on the video still in the player, and one when the new video loads would race
     * YouTube's own start at the earlier time.
     */
    fun reloadWhileComing(url: String, asked: Boolean, comingFromSec: Int?): Boolean {
        if (!asked) return false
        val want = startSec(url) ?: return false
        return want != comingFromSec
    }

    /** A watch page link (not Shorts, live or YouTube Music), which a start time can be added to. */
    fun isWatchLink(url: String): Boolean {
        val path = url.substringAfter("://", "").substringAfter('/', "").substringBefore('?').substringBefore('#')
        val host = url.substringAfter("://", "").substringBefore('/')
        return path == "watch" && (host == "m.youtube.com" || host == "www.youtube.com" || host == "youtube.com")
    }

    /** [url] starting at [sec] seconds (YouTube's own `t=` parameter). */
    fun withStart(url: String, sec: Int): String {
        val base = url.substringBefore('#')
        val fragment = if (url.contains('#')) "#" + url.substringAfter('#') else ""
        val sep = if (base.contains('?')) "&" else "?"
        return "$base${sep}t=${sec}s$fragment"
    }
}
