package com.example.ui

/**
 * When the player page may rest in the background (idea 4, "lower idle drain", E6; the owner's
 * approval of 28 Dec 2026). This KDoc is the specification.
 *
 * The player page's WebView is kept "visible" to Chromium while the app is hidden so that it can
 * play there ([com.example.browser.KeepAliveWebView.keepAlive]). Before this rule that also held
 * for a paused video or song, so its timers ran at full speed for as long as it stayed paused
 * (measured on the emulator: 0.8-1.0 % of a core in the background, paused).
 *
 * The page **may rest** ([mayRest]) when all of these hold:
 * - the app is hidden and not in PiP;
 * - the page is the player ([PlaybackSource.WEB]: not while downloads or saved songs play, when
 *   the page is not kept alive anyway, apart from the background saved songs' wake);
 * - it has a video or song (a blank state, between two videos or while a page loads, never rests);
 * - nothing plays or is asked to play (`isPlaying`, `playRequested`);
 * - it is paused by the user (`pageUserPaused`: the page's own pause, the app's pause, the
 *   notification, the sleep timer, "Still watching?") or it ended. A pause the user did not ask
 *   for (a call took the sound, YouTube's own) never rests, so the page can resume by itself;
 * - the playback service is not told "playing" (the 30 s autoplay gap between two videos, the
 *   holds of a switch between players, a seek's buffering all count as playing);
 * - the downloads stand-in is not waiting for the song to start (FallbackRule's 10 s), and no song
 *   is armed for the background saved songs (BackgroundSongsRule).
 *
 * The page **rests** ([restsNow]) once those have held without a break for [REST_AFTER_MS]
 * (2 minutes; the wait runs on uptime, so in deep sleep it can last longer in real time): then it
 * is no longer kept alive, and the WebView tells Chromium the real window visibility (as for a
 * closed video). Any break starts the 2 minutes again, and so does every wake (a play that the
 * page never reports leaves it to rest again 2 minutes later). Diagnostics counts a rest only
 * where it changes something (background play on, the mini-player not closed).
 *
 * **Woken before any play.** Every path that can start playback on the page (the playback
 * commands from the notification, lock screen, headset, widget and the app; opening or loading a
 * video or song; the way back from downloaded songs; YouTube Music's queue; the native player's
 * hand-over and its next video; a failed page loaded again by PageLoadRetry) wakes it first
 * (keepAlive back to true, the 2 minutes reset), and then plays. Everything sent to the page
 * within [WAKE_SETTLE_MS] of a wake (commands, the in-page open, the hand-over, YouTube Music's
 * queue, the config) waits until then, in the order sent, so the play reaches a page Chromium
 * already treats as shown.
 */
object PageRestRule {
    /** Paused (and hidden) this long without a break: the page rests. */
    const val REST_AFTER_MS = 2 * 60_000L

    /** After a wake from rest, page commands wait this long (in order) for Chromium to show the page. */
    const val WAKE_SETTLE_MS = 150L

    /** What [mayRest] looks at (see the rule). */
    data class Inputs(
        val hidden: Boolean,
        val pip: Boolean,
        val webSource: Boolean,
        val hasMedia: Boolean,
        val playing: Boolean,
        val userPaused: Boolean,
        val ended: Boolean,
        val servicePlaying: Boolean,
        val standInWaiting: Boolean,
        val endHoldArmed: Boolean
    )

    /** The page may start its 2 minutes towards rest now. */
    fun mayRest(i: Inputs): Boolean =
        i.hidden && !i.pip && i.webSource && i.hasMedia && !i.playing && (i.userPaused || i.ended) &&
            !i.servicePlaying && !i.standInWaiting && !i.endHoldArmed

    /** It may rest since [candidateSince] (elapsed realtime, 0: not now): rests at [now]? */
    fun restsNow(candidateSince: Long, now: Long): Boolean =
        candidateSince > 0L && now - candidateSince >= REST_AFTER_MS

    /**
     * The player page's WebView kept "visible" to Chromium: in PiP always; with background play on,
     * while it has web media that does not rest, or while the background saved songs wake it.
     */
    fun keepAlive(pip: Boolean, backgroundPlay: Boolean, media: Boolean, resting: Boolean, wake: Boolean): Boolean =
        pip || (backgroundPlay && ((media && !resting) || wake))
}

/**
 * Settings → Diagnostics: "Idle" (idea 4). [restingSince]: when the player page last began to
 * rest (ms since 1970, 0 never); [resting]: rests now; [rests]: how often it rested since the app
 * started; [tickerRunning]: the one-second loop runs now ([TickNeedRule]); [tickerStarts]: how
 * often it started.
 */
data class IdleDiagnostics(
    val resting: Boolean = false,
    val restingSince: Long = 0L,
    val rests: Int = 0,
    val tickerRunning: Boolean = false,
    val tickerStarts: Int = 0
) {
    fun line(clock: (Long) -> String = com.example.offline.BackgroundSongsDiagnostics::clockOf): String {
        val page = when {
            resting -> "page resting since ${clock(restingSince)}"
            rests > 0 -> "page awake (last rest ${clock(restingSince)})"
            else -> "page awake"
        }
        val restCount = if (rests > 0) ", rested $rests ${if (rests == 1) "time" else "times"}" else ""
        val loop = if (tickerRunning) "running" else "stopped"
        return "$page$restCount · one-second loop $loop ($tickerStarts starts)"
    }
}
