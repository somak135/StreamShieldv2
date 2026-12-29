package com.example.nativeplayer

import kotlin.math.abs

/**
 * Make-before-break: the hand-over to the page's player for breaks that come with media still
 * buffered (the fallback audit of 28 Dec 2026, proposal A; the owner's principle of 28 Dec 2026:
 * "if youtube blocks the native player, app should fallback to webview player as seamlessly as
 * possible").
 *
 * Until then every fallback stopped the native player at once and had the page's player load the
 * video: 0.3-1.5 s of silence, ~5.3 s on a video with a scheduled pre-roll (the page's fresh load
 * meets YouTube's SABR backoff, AGENTS "Slow video starts"), measured on the emulator on 28 Dec.
 * But most breaks come with media left: a refused address (403/410 after the renewals) shows only
 * when the buffer runs out (Media3 reports a load error only once a renderer cannot play), the
 * check ahead finds limited addresses ~45 s of playable media before the minute, a renewal meets
 * the bot check, a caption fetch fails, the experiment is switched off. For those ([prepares])
 * the native player plays on while the page's player loads the video paused and muted at a point
 * a little ahead ([targetMs]: the native position plus [leadMs], never past what the native player
 * has buffered), and the switch happens once ([decide]): when the page is ready there and the
 * native position has reached it, at once when the native buffer ran out, the native player waits
 * for data, the user paused or sought, or [CAP_MS] passed. The page then seeks to the native
 * position if it is more than [SYNC_MS] away ([pageSeeks]) and plays; the native player stops first
 * (never two sounds).
 *
 * The lead follows Flow's PrerollWait (github.com/Flow-Tube/Flow, GPL-3.0, player/stream/
 * PrerollWait.kt): YouTube's media server holds a video's bytes back for about 0.8 x the START
 * placement's skip offset (at most 8 s) after a /player answer that scheduled a pre-roll; the page
 * reads that from the response it stripped at the open (shield.js `prerollWaitMs`).
 *
 * Pure, tested on the JVM (NativeSwitchRuleTest).
 */
object NativeSwitchRule {
    /** The lead without a scheduled pre-roll (ms): the page's /player answer and first data. */
    const val LEAD_MS = 2_000L

    /** The lead at most (ms; Flow's MAX_WAIT_MS). */
    const val MAX_LEAD_MS = 8_000L

    /** Added to a pre-roll's wait: the answer itself and the first data after it (ms). */
    const val PREROLL_MARGIN_MS = 1_500L

    /** Less than this buffered ahead of the position: nothing to gain, today's hand-over (ms). */
    const val MIN_AHEAD_MS = 1_500L

    /** The page waits this far inside the native buffer's end at most (ms). */
    const val BUFFER_MARGIN_MS = 500L

    /** Switched at once after this long, ready or not (ms). */
    const val CAP_MS = 20_000L

    /** At the switch the page seeks to the native position only when further than this from it (ms). */
    const val SYNC_MS = 300L

    /** The native position counts as at the point this close before it (ms; the check's granularity). */
    const val AT_POINT_MS = 80L

    /** The page is looked at this often while it prepares (ms). */
    const val CHECK_MS = 500L

    /**
     * Breaks that come with media left to play: a refused address after the renewals (HTTP 403 /
     * 410), addresses still limited after the renewals, a renewal stopped by the bot check, a
     * caption fetch that failed while playing, and the experiment switched off. Stalls with no
     * buffer, decoder errors and failures at the open keep today's hand-over.
     */
    fun prepares(cause: String): Boolean = when (cause) {
        "HTTP 403", "HTTP 410",
        NativeFallbackRule.LIMITED, NativeFallbackRule.BOT_CHECK,
        NativeFallbackRule.CAPTIONS, NativeFallbackRule.CAPTIONS_EXPIRED,
        NativeVideoPlayer.SWITCHED_OFF -> true
        else -> false
    }

    /**
     * The native player may play on while the page prepares: its streams prepared, it has played,
     * playing is wanted (a paused video is handed over as before: nothing to bridge), not at its
     * end and not held for the network.
     */
    fun eligible(prepared: Boolean, everPlayed: Boolean, wantPlay: Boolean, ended: Boolean, held: Boolean): Boolean =
        prepared && everPlayed && wantPlay && !ended && !held

    /** How far ahead the page's player waits ([prerollWaitMs]: YouTube's hold-back after a scheduled pre-roll, 0: none). */
    fun leadMs(prerollWaitMs: Long): Long =
        if (prerollWaitMs <= 0L) LEAD_MS else (prerollWaitMs + PREROLL_MARGIN_MS).coerceIn(LEAD_MS, MAX_LEAD_MS)

    /**
     * Where the page's player waits (ms of the video), or null when too little is buffered ahead
     * of [positionMs] ([bufferedMs]: the native buffer's end) to bridge anything.
     */
    fun targetMs(positionMs: Long, bufferedMs: Long, prerollWaitMs: Long): Long? {
        if (bufferedMs - positionMs < MIN_AHEAD_MS) return null
        return minOf(positionMs + leadMs(prerollWaitMs), bufferedMs - BUFFER_MARGIN_MS).coerceAtLeast(positionMs)
    }

    /** What the page's player says while it prepares (shield.js `nativePrepareState`). */
    enum class Page { LOADING, READY, STUCK, GONE }

    fun pageOf(word: String): Page = when (word) {
        "ready" -> Page.READY
        "stuck" -> Page.STUCK
        "gone" -> Page.GONE
        else -> Page.LOADING
    }

    enum class Action {
        /** Not yet: look again after [Decision.nextCheckMs]. */
        WAIT,

        /** The page is ready at the point and the native position has reached it. */
        SWITCH,

        /** Now, ready or not (the buffer ran out, the native player waits, the user acted, the cap). */
        SWITCH_NOW,

        /** The page shows another video: nothing to switch to (the native player plays on). */
        ABANDON,

        /**
         * Today's hand-over at once, not to the prepared page: offline with the native buffer run
         * out and the page not ready (its network wait, HandoverWaiting, then hands it over).
         */
        HAND_OVER
    }

    data class Decision(val action: Action, val why: String, val nextCheckMs: Long = CHECK_MS)

    /**
     * The switch decision, each time the page is looked at. [nativeMs]: the native position;
     * [atMs]: where the page waits; [sinceMs]: since the preparing began; [nativeWaiting]: the
     * native player waits for data; [drained]: its buffer ran out (a player error came);
     * [userActed]: the user paused, played or sought; [speed]: the playback speed (when to look
     * again); [online]: Android reports a working network.
     *
     * Offline, a page that is not ready cannot become ready (review of release-final, finding 2:
     * a switch to it left m.youtube on "An error occurred" for good, the 4702 problem the network
     * wait was made for): the native player plays on from its buffer (ABANDON; a pause, play or
     * seek stays with it too), and once that buffer ran out the video is handed over the old way
     * (HAND_OVER), which waits for the network before the page is asked.
     */
    fun decide(
        page: Page, nativeMs: Long, atMs: Long, sinceMs: Long,
        nativeWaiting: Boolean, drained: Boolean, userActed: Boolean, speed: Float = 1f, online: Boolean = true
    ): Decision = when {
        page == Page.GONE -> Decision(Action.ABANDON, "the page shows another video")
        !online && page != Page.READY && drained && !userActed -> Decision(Action.HAND_OVER, "offline, the native buffer ran out, the page not ready")
        !online && page != Page.READY -> Decision(Action.ABANDON, "offline, the page cannot load it")
        userActed -> Decision(Action.SWITCH_NOW, "the user's pause, play or seek")
        drained -> Decision(Action.SWITCH_NOW, "the native buffer ran out")
        sinceMs >= CAP_MS -> Decision(Action.SWITCH_NOW, "not ready after ${CAP_MS / 1000} s")
        page != Page.READY -> Decision(Action.WAIT, "the page loads")
        nativeWaiting -> Decision(Action.SWITCH_NOW, "the native player waits for data, the page is ready")
        nativeMs >= atMs - AT_POINT_MS -> Decision(Action.SWITCH, "at the point")
        else -> {
            val left = ((atMs - nativeMs) / speed.coerceAtLeast(0.1f)).toLong()
            Decision(Action.WAIT, "ready, the native position not at the point yet", left.coerceIn(20L, CHECK_MS))
        }
    }

    /** At the switch, the page's player seeks to the native position ([pageMs]: where it is). */
    fun pageSeeks(pageMs: Long, nativeMs: Long): Boolean = abs(pageMs - nativeMs) > SYNC_MS
}
