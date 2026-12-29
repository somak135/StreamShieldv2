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
 * **A page ready late** (final check of 28 Dec 2026 on the emulator, build 5501): the page's paused
 * player was ready 1.0-2.4 s after it was asked without a pre-roll and 5.5-6.7 s with a 4 s
 * predicted wait, so with the old leads (2 s; wait + 1.5 s) the native position had passed the
 * point in 3 of 9 runs, and the switch made the page seek. A seek of m.youtube's player costs
 * silence even inside what it has buffered (its traces: 0.55 s for a 0.08 s seek with 20 s
 * buffered ahead, 1.25 s and 2.9 s for 1.2-1.3 s seeks inside the buffer on dQw4w9WgXcQ, 0.8 s for
 * an 8.6 s one on aqz-KE-bpKQ; the pre-roll's hold-back applies only to a fresh answer's first
 * media request, not to these). So the leads now cover the measured readiness ([LEAD_MS] 3 s;
 * the wait + [PREROLL_MARGIN_MS] 3 s), the switch point is where the page actually waits (its
 * reported time), and a page ready after the native position passed that point by more than
 * [SYNC_MS] is moved, still paused and muted, to the native position plus [RETARGET_LEAD_MS]
 * ([Action.RETARGET], at most [MAX_RETARGETS] times, only while the native buffer reaches there
 * and before [CAP_MS]): its seek then happens while the native player still plays, and the switch
 * needs none. Only when that is not possible does the switch seek the page as before. Offline the
 * page can play only what it has buffered (its range, `pageStartMs`..`pageBufferedMs` in [decide]):
 * a ready page whose range does not hold the native position, or ends before the native buffer
 * does, counts as not ready (review of 5308de4..cb33eb7, finding 1: it would have stalled offline
 * where the native player still had media, or been sought back before what it holds).
 *
 * Pure, tested on the JVM (NativeSwitchRuleTest).
 */
object NativeSwitchRule {
    /** The lead without a scheduled pre-roll (ms): the page's /player answer and first data. */
    const val LEAD_MS = 3_000L

    /** The lead at most (ms): Flow's MAX_WAIT_MS (8 s) plus [PREROLL_MARGIN_MS]. */
    const val MAX_LEAD_MS = 11_000L

    /**
     * Added to a pre-roll's wait: the answer itself, the first data after it and the player's own
     * first seek to the point (ms; ready 1.5-2.7 s after a 4 s wait on the emulator).
     */
    const val PREROLL_MARGIN_MS = 3_000L

    /**
     * A page ready after the native position passed its point is moved this far ahead of the
     * native position (ms): its paused seek took 0.55-2.9 s on the emulator, plus one look's slack.
     */
    const val RETARGET_LEAD_MS = 4_000L

    /** A move closer than this to the native position would not finish in time: the switch seeks instead (ms). */
    const val MIN_RETARGET_MS = 2_000L

    /** The page is moved at most this often per preparing; then the switch seeks it, as before. */
    const val MAX_RETARGETS = 2

    /** Offline, the page's buffer must reach this far past the native position for a seek inside it (ms). */
    const val PAGE_COVER_MS = 1_000L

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

        /**
         * The page was ready, but the native position passed its point: it moves (paused, muted)
         * to [Decision.targetMs] while the native player plays on, and is waited for again.
         */
        RETARGET,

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

    data class Decision(val action: Action, val why: String, val nextCheckMs: Long = CHECK_MS, val targetMs: Long = -1L)

    /**
     * The switch decision, each time the page is looked at. [nativeMs]: the native position;
     * [atMs]: where the page was asked to wait; [sinceMs]: since the preparing began;
     * [nativeWaiting]: the native player waits for data; [drained]: its buffer ran out (a player
     * error came); [userActed]: the user paused, played or sought; [speed]: the playback speed
     * (when to look again); [online]: Android reports a working network; [pageMs]: where the
     * page's player is (its media's time, -1 unknown); [pageBufferedMs]: the end of what it has
     * buffered there (-1 unknown); [pageStartMs]: the start of that buffered range (-1 unknown);
     * [nativeBufferedMs]: the end of the native buffer (-1 unknown);
     * [retargets]: how often the page was moved already.
     *
     * Offline, a page that is not ready cannot become ready (review of release-final, finding 2:
     * a switch to it left m.youtube on "An error occurred" for good, the 4702 problem the network
     * wait was made for): the native player plays on from its buffer (ABANDON; a pause, play or
     * seek stays with it too), and once that buffer ran out the video is handed over the old way
     * (HAND_OVER), which waits for the network before the page is asked. Offline a ready page
     * counts only when its buffered range ([pageStartMs]..[pageBufferedMs]) holds the native
     * position ([PAGE_COVER_MS] past it) and reaches at least as far as the native buffer
     * ([nativeBufferedMs]), or the native player has nothing left ([drained], [nativeWaiting]):
     * else it would play its shorter buffer and stall where the native player still had media,
     * or be sought back before what it holds. A page ready ahead of the native position with such
     * a buffer is waited for (the native position comes into its range), unless the user acted or
     * the native player waits or ran out.
     *
     * Ready, the switch point is where the page waits ([pageMs], else [atMs]). The native position
     * past it by more than [SYNC_MS] (the page was ready late): [Action.RETARGET] to the native
     * position plus [RETARGET_LEAD_MS] (never past the native buffer's end less
     * [BUFFER_MARGIN_MS], offline never past the page's buffer less that), while fewer than
     * [MAX_RETARGETS] moves were made, the move is at least [MIN_RETARGET_MS] ahead and it ends
     * before [CAP_MS]; else the switch, with the page's seek.
     */
    fun decide(
        page: Page, nativeMs: Long, atMs: Long, sinceMs: Long,
        nativeWaiting: Boolean, drained: Boolean, userActed: Boolean, speed: Float = 1f, online: Boolean = true,
        pageMs: Long = -1L, pageBufferedMs: Long = -1L, nativeBufferedMs: Long = -1L, retargets: Int = 0,
        pageStartMs: Long = -1L
    ): Decision {
        if (page == Page.GONE) return Decision(Action.ABANDON, "the page shows another video")
        // Offline, a ready page can only play what it holds.
        if (!online) {
            val ready = page == Page.READY && pageBufferedMs >= 0L
            val outlasts = ready && (drained || nativeWaiting || (nativeBufferedMs >= 0L && pageBufferedMs >= nativeBufferedMs))
            val covers = ready && pageBufferedMs >= nativeMs + PAGE_COVER_MS
            val holds = covers && pageStartMs >= 0L && pageStartMs <= nativeMs + SYNC_MS
            val ahead = ready && pageStartMs > nativeMs + SYNC_MS
            when {
                holds && outlasts -> Unit
                ahead && outlasts && !userActed && !drained && !nativeWaiting -> {
                    val left = ((pageStartMs - nativeMs) / speed.coerceAtLeast(0.1f)).toLong()
                    return Decision(Action.WAIT, "offline, the page holds from ahead of the native position", left.coerceIn(20L, CHECK_MS))
                }
                drained && !userActed -> return Decision(Action.HAND_OVER, "offline, the native buffer ran out, the page cannot play there")
                else -> return Decision(Action.ABANDON, if (ready) "offline, the page holds less than the native player" else "offline, the page cannot load it")
            }
        }
        val point = if (page == Page.READY && pageMs >= 0L) pageMs else atMs
        return when {
            userActed -> Decision(Action.SWITCH_NOW, "the user's pause, play or seek")
            drained -> Decision(Action.SWITCH_NOW, "the native buffer ran out")
            sinceMs >= CAP_MS -> Decision(Action.SWITCH_NOW, "not ready after ${CAP_MS / 1000} s")
            page != Page.READY -> Decision(Action.WAIT, "the page loads")
            nativeWaiting -> Decision(Action.SWITCH_NOW, "the native player waits for data, the page is ready")
            nativeMs - point > SYNC_MS -> {
                val target = retargetMs(nativeMs, nativeBufferedMs, if (online) -1L else pageBufferedMs)
                val late = nativeMs - point
                if (target != null && retargets < MAX_RETARGETS && sinceMs + (target - nativeMs) < CAP_MS) {
                    Decision(Action.RETARGET, "the page ready $late ms behind the native position", targetMs = target)
                } else {
                    val inside = pageBufferedMs >= nativeMs + PAGE_COVER_MS
                    Decision(Action.SWITCH, "past the point by $late ms, the page seeks ${if (inside) "inside" else "beyond"} its buffer")
                }
            }
            nativeMs >= point - AT_POINT_MS -> Decision(Action.SWITCH, "at the point")
            else -> {
                val left = ((point - nativeMs) / speed.coerceAtLeast(0.1f)).toLong()
                Decision(Action.WAIT, "ready, the native position not at the point yet", left.coerceIn(20L, CHECK_MS))
            }
        }
    }

    /**
     * Where a page ready late moves to: [nativeMs] + [RETARGET_LEAD_MS], never past the native
     * buffer's end ([nativeBufferedMs]; -1 unknown: nothing to bridge) nor, offline, the page's own
     * ([pageBufferedMs], -1 online: not limited) less [BUFFER_MARGIN_MS]; null when that leaves
     * less than [MIN_RETARGET_MS].
     */
    fun retargetMs(nativeMs: Long, nativeBufferedMs: Long, pageBufferedMs: Long = -1L): Long? {
        if (nativeBufferedMs < 0L) return null
        var end = nativeBufferedMs - BUFFER_MARGIN_MS
        if (pageBufferedMs >= 0L) end = minOf(end, pageBufferedMs - BUFFER_MARGIN_MS)
        val target = minOf(nativeMs + RETARGET_LEAD_MS, end)
        return if (target - nativeMs >= MIN_RETARGET_MS) target else null
    }

    /** At the switch, the page's player seeks to the native position ([pageMs]: where it is). */
    fun pageSeeks(pageMs: Long, nativeMs: Long): Boolean = abs(pageMs - nativeMs) > SYNC_MS
}
