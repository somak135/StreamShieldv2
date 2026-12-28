package com.example.ui

/**
 * When the ViewModel's one-second loop runs (idea 4, "lower idle drain", E7; the owner's approval
 * of 28 Dec 2026). This KDoc is the specification.
 *
 * The loop (`fallbackTick`, `upNextListenTick`, `sleepTick`, `stillWatchingTick`, and through
 * `fallbackTick` the background saved songs' `backgroundTick` and arming) used to run every second
 * for the process's whole life. It now runs only while one of these needs it ([needed]):
 * - **the sleep timer** counts minutes (`endsAt` set; an end-of-video timer acts on the player's
 *   reports and needs no loop);
 * - **"Still watching?"**: its question shows (its countdown), or it is on and something plays
 *   (the question is due after the minutes without a touch);
 * - **the downloads stand-in or the background saved songs play** (FallbackRule.mayReturn, the
 *   saved songs' list and page wake), i.e. their session is on (paused included); closing their
 *   mini-player ends it (`dismissMiniPlayer`), or the loop ran for good after such a run;
 * - **a song is armed or prepared** for the background saved songs (BackgroundSongsRule);
 * - **YouTube Music plays a song on the page**: a stall becomes a switch to downloaded songs after
 *   FallbackRule's 5-10 s, the background saved songs are armed as the song nears its end, the
 *   up-next cache starts after 30 s of listening (UpNextRule);
 * - **the stand-in waits for a song to start** (FallbackRule's 10 s `NOT_STARTING`, or 1.5 s with
 *   no connection), until it has decided for that song;
 * - **the up-next cache's pause window**: for [UP_NEXT_WINDOW_MS] after YouTube Music last played,
 *   so that its 15 s refresh tells the cache to stop fetching once the music has stopped for 60 s
 *   (as it did with the loop always running).
 *
 * It is started at once whenever one of these may have begun (the player's report, a change of
 * the playback source, the timer, the question, the settings, the app shown or hidden), so no
 * start is missed: a timer or the stand-in's switch fires within a second of its time, as before.
 * It stops after a tick that finds no need left.
 */
object TickNeedRule {
    /** YouTube Music's up-next refresh tells the cache to stop 60 s after the music stopped; plus one 15 s refresh. */
    const val UP_NEXT_WINDOW_MS = 60_000L + 16_000L

    /** What [needed] looks at (see the rule). */
    data class Inputs(
        val sleepTimerCounting: Boolean = false,
        val stillWatchingAsked: Boolean = false,
        val stillWatchingOn: Boolean = false,
        val playing: Boolean = false,
        val standingIn: Boolean = false,
        val backgroundArmed: Boolean = false,
        val webSongPlaying: Boolean = false,
        val standInWaiting: Boolean = false,
        /** ms since YouTube Music last played on the page (web source, no stand-in); -1 if never. */
        val sinceSongPlayedMs: Long = -1L
    )

    /**
     * [Inputs.sinceSongPlayedMs] from the wall clock: ms from [lastPlayedAt] to [now], -1 when
     * nothing played ([lastPlayedAt] 0) or the clock went back since (a negative age read as 0
     * kept the loop running until the clock caught up; review of idea 4, nit 5).
     */
    fun sinceMs(now: Long, lastPlayedAt: Long): Long =
        if (lastPlayedAt <= 0L || now < lastPlayedAt) -1L else now - lastPlayedAt

    fun needed(i: Inputs): Boolean =
        i.sleepTimerCounting || i.stillWatchingAsked || (i.stillWatchingOn && i.playing) ||
            i.standingIn || i.backgroundArmed || i.webSongPlaying || i.standInWaiting ||
            (i.sinceSongPlayedMs in 0..UP_NEXT_WINDOW_MS)
}
