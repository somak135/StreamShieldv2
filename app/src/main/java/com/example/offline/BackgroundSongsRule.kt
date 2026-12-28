package com.example.offline

/** Why the app's player handed the music back to YouTube Music's page ([BackgroundSongsRule]). */
enum class BackgroundBack(val text: String) {
    /** The next song of the queue was not saved (yet). */
    NOT_SAVED("next song not saved"),
    /** Nothing left in the queue the app knew (defensive: the last queue song stays the page's). */
    QUEUE_END("queue ran out"),
    /** The app came to the front: the song that played finished first. */
    APP_SHOWN("app opened"),
    /** Next was tapped with no saved song after it, or with the app in front. */
    NEXT_TAPPED("Next tapped"),
    /** The app's player could not play a saved copy: the page plays that song itself. */
    FAILED("saved copy did not play")
}

/** What [BackgroundSongsRule.mayPlay] looks at, read when it decides. */
data class BackgroundConditions(
    /** Settings → Music & downloads → "Play saved songs in the background". */
    val enabled: Boolean,
    /** "Keep next songs ready" (the up-next cache, which saves the songs). */
    val upNextOn: Boolean,
    val appVisible: Boolean,
    val pip: Boolean,
    /** How long the app has been hidden (not visible, not in PiP), ms; 0 while it shows. */
    val hiddenForMs: Long,
    /** YouTube Music's page is the player (not a download, not the offline stand-in). */
    val webSource: Boolean,
    /** The page plays a YouTube Music song (not a video page, not Shorts). */
    val musicSong: Boolean,
    /** The song plays (or has just ended: the moment of the switch). Not paused by the user. */
    val playing: Boolean,
    /** Videos wait in the app's own play queue. */
    val appQueue: Boolean,
    /** A sleep timer set to stop at the end of the song (or video). */
    val sleepAtEnd: Boolean,
    /** The Shorts tab is in front. */
    val shortsShown: Boolean,
    /** Downloaded songs already stand in (the offline stand-in, or this mode). */
    val standingIn: Boolean
)

/**
 * "Play saved songs in the background" (the owner's idea 1, 27 Dec 2026). With the screen off,
 * YouTube Music's web page costs 8-12 % of a CPU core and ~10 MB of data a minute, while the
 * up-next cache ([UpNextCache]) has already saved the next songs of its queue. So:
 *
 * - **When.** Only while [mayPlay]: the setting and "Keep next songs ready" on, the app hidden for
 *   at least [HIDDEN_MS] (not in PiP), YouTube Music's page playing a song, no videos in the app's
 *   queue, no sleep timer to the end of the song, the Shorts tab not in front and no downloaded
 *   songs standing in already.
 * - **Where.** At the end of the song that plays, never in the middle: the page is told which song
 *   ([armFor], shield.js `config.endHold`) and stays on it when it ends; the app's player then
 *   plays the songs of YouTube Music's own queue after it, in its order, that are saved
 *   ([savedRun]): it stops at the first song that is not saved. The last song of the queue the
 *   page reported is never played by the app ([savedRun] leaves it out), so the page always has
 *   a song to continue with, and at an album's end YouTube Music's own autoplay continues there.
 *   Saved songs found later are added at the end while the run is unbroken ([savedRun] from the
 *   last song added).
 * - **Back to the page** ([nextOnPage], inside the loaded page with the queue's list): when the
 *   next song is not saved, at the end of the songs listed; when the app comes to the front, at
 *   the end of the song that plays ([BackgroundBack.APP_SHOWN]); and at a tap on Next with no
 *   saved song after the one playing or with the app in front ([nextStaysSaved]).
 */
object BackgroundSongsRule {
    /** The app must have been hidden this long before it takes over (a quick look at the phone does not count). */
    const val HIDDEN_MS = 15_000L

    /**
     * The saved songs are made ready (paused) in the app's player only this close to the armed
     * song's end ([prepareNow]): a ready player keeps its codec and audio output set up.
     */
    const val PREPARE_AHEAD_MS = 20_000L

    /**
     * The player page is woken this long before the last saved song ends with the app hidden
     * ([wakePage]), so the way back starts on a page that is running again.
     */
    const val WAKE_AHEAD_MS = 10_000L

    /**
     * Back on the page while hidden: how long it may take to start the song before the offline
     * stand-in starts (FallbackRule's 10 s is for a page that was playing all along).
     */
    const val RETURN_START_MS = 30_000L

    /**
     * How long the notification stays "playing" on the way back while hidden, so the service
     * stays in the foreground (Android 12+ does not let it return from the background): past
     * [RETURN_START_MS], until the stand-in had its chance to start ([STAND_IN_START_MS] for its
     * switch, which reads the history first). Ending with [RETURN_START_MS] sent "paused" a moment
     * before the stand-in's "playing", which Android then refused, and Android 17 muted the
     * stand-in (emulator, 27 Dec 2026). The page playing, the stand-in starting or the user's
     * pause end it sooner.
     */
    const val STAND_IN_START_MS = 15_000L
    const val RETURN_HOLD_MS = RETURN_START_MS + STAND_IN_START_MS

    /** Time left in a song of [durationMs] at [positionMs]; null when the length is not known. */
    fun leftMs(durationMs: Long, positionMs: Long): Long? =
        if (durationMs <= 0L) null else (durationMs - positionMs.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** The saved songs are made ready now: within [PREPARE_AHEAD_MS] of the end, or the length not known. */
    fun prepareNow(leftMs: Long?): Boolean = leftMs == null || leftMs <= PREPARE_AHEAD_MS

    /**
     * The player page is woken: the app hidden, the app's player on the last song it has listed
     * (the page continues after it), meaning to play ([playing]: playing, or buffering to play)
     * and within [WAKE_AHEAD_MS] of its end. Paused there, the time left stands still, and the
     * page would stay woken (running as if seen) for as long as the pause lasts.
     */
    fun wakePage(hidden: Boolean, onLastListed: Boolean, leftMs: Long?, playing: Boolean): Boolean =
        hidden && onLastListed && playing && leftMs != null && leftMs <= WAKE_AHEAD_MS

    fun mayPlay(c: BackgroundConditions): Boolean =
        c.enabled && c.upNextOn && !c.appVisible && !c.pip && c.hiddenForMs >= HIDDEN_MS &&
            c.webSource && c.musicSong && c.playing && !c.appQueue && !c.sleepAtEnd && !c.shortsShown && !c.standingIn

    /** The queue's songs after [currentId] (its first place), in order; empty if it is not in [queue]. */
    fun after(queue: List<String>, currentId: String): List<String> {
        val at = queue.indexOf(currentId)
        return if (currentId.isBlank() || at < 0) emptyList() else queue.subList(at + 1, queue.size).toList()
    }

    /**
     * The saved songs that play after [fromId]: the queue's next songs while each is saved,
     * stopping at the first that is not, and never the queue's last song (the page continues with
     * it, see the rule).
     */
    fun savedRun(queue: List<String>, fromId: String, saved: (String) -> Boolean): List<String> {
        val next = after(queue, fromId).dropLast(1)
        return next.takeWhile(saved)
    }

    /** The song whose end the app takes over ("" for none): the one playing, when the song after it is saved. */
    fun armFor(c: BackgroundConditions, currentId: String, queue: List<String>, saved: (String) -> Boolean): String =
        if (mayPlay(c) && savedRun(queue, currentId, saved).isNotEmpty()) currentId else ""

    /** Where YouTube Music's page continues after [lastPlayedId] (the queue's next song), or null. */
    fun nextOnPage(queue: List<String>, lastPlayedId: String): String? = after(queue, lastPlayedId).firstOrNull()

    /** Why the app's player gave the music back at the end of [lastPlayedId]. */
    fun backAtEnd(appShown: Boolean, queue: List<String>, lastPlayedId: String): BackgroundBack = when {
        appShown -> BackgroundBack.APP_SHOWN
        nextOnPage(queue, lastPlayedId) == null -> BackgroundBack.QUEUE_END
        else -> BackgroundBack.NOT_SAVED
    }

    /**
     * A tap on Next while the app's player plays: it goes on to its next saved song ([hasNextSaved])
     * while the app is hidden; otherwise (none saved, or the app in front) YouTube Music's page
     * continues with the queue's next song.
     */
    fun nextStaysSaved(appVisible: Boolean, pip: Boolean, hasNextSaved: Boolean): Boolean =
        !appVisible && !pip && hasNextSaved
}

/** Settings → Diagnostics: "Background saved songs: N played, last switch 14:02 (app opened)". */
data class BackgroundSongsDiagnostics(
    /** Songs the app's player played this way since the app started. */
    val played: Int = 0,
    /** The last switch from the page to the app's player (ms since 1970), 0 if none. */
    val switchAt: Long = 0L,
    /** Why it went back to the page the last time ("" while it still plays). */
    val back: String = "",
    /** Non-music parts (SponsorBlock) skipped in the app's player. */
    val skipped: Int = 0,
    /** When another player last took the sound from the app's player in this mode (ms since 1970), 0 if never. */
    val soundTakenAt: Long = 0L
) {
    /** The line, or null before the first switch. [clock] formats a time as "14:02". */
    fun line(clock: (Long) -> String = ::clockOf): String? {
        if (switchAt <= 0L) return null
        val back = if (back.isBlank()) "playing now" else back
        val skips = if (skipped > 0) ", $skipped non-music parts skipped" else ""
        val taken = if (soundTakenAt > 0L) ", another player took the sound at ${clock(soundTakenAt)}" else ""
        return "$played played, last switch ${clock(switchAt)} ($back)$skips$taken"
    }

    companion object {
        fun clockOf(at: Long): String =
            java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
    }
}
