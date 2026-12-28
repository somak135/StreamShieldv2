package com.example.nativeplayer

/**
 * The native video player experiment, Stage 0 (Settings → Diagnostics → "Native video player
 * (experiment)", off by default; the owner's go-ahead of 27 Dec 2026 for "its first stage"): an
 * ordinary video the app opens in the player page plays in the app's own ExoPlayer on a
 * SurfaceView over the page's video area, and YouTube's page below it keeps the title, buttons,
 * description, comments and related videos (shield.js strips that video's streams, so the page's
 * player neither plays nor downloads it). Whenever the native path cannot play, the page's own
 * player takes over at the same point ([NativeFallbackRule]).
 *
 * This rule decides, when the app opens a video, whether it may go native at all. Only an
 * ordinary YouTube video page qualifies; everything the native player of Stage 0 cannot match
 * stays on the page's player, which already does it:
 * - Shorts, whatever the address: the Shorts tab and `/shorts/` pages, and a Short opened as
 *   `/watch?v=` that the app knows as one ([webReason]'s `knownShort`: seen in the Shorts tab, a
 *   subscription feed's Short, or YouTube's `/shorts/` answer this process). The library's
 *   `videos.isShort` is asked right after the start, and once the streams come the extraction
 *   asks NewPipe's `isShortFormContent` (false for a lookup by id) and, for an upright video of up
 *   to 3 minutes, YouTube's `/shorts/` address ([ShortsAddressCheck]); any of them hands the Short
 *   to the page before it plays, counted as staying on the page, not as a fallback (the native
 *   player has no Shorts end: the page's next() went to a `/shorts/` page that failed to load;
 *   final checks of 28 Dec 2026). YouTube Music songs and the downloads player;
 * - a mix or playlist (`list=`: the page knows the next item, the native player does not yet);
 * - videos waiting in the app's play queue (the queue's end-of-video handling reads the page);
 * - a video that fell back to the page in the last day ([FALLBACK_MEMORY_MS]: it would flap);
 * - every video for a while after YouTube's bot check stopped the extraction ([WALL_PAUSE_MS]:
 *   more requests from the same address could bring the check onto the page too);
 * - every video for [NativeFallbackMemory.GATE_MS] after [NativeFallbackMemory.GATE_AFTER]
 *   fallbacks within that time because YouTube refused the streams (HTTP 403, or addresses still
 *   limited to the first minute after their renewals): each further native open would most
 *   likely break the same way a few seconds in, so the page's player plays them from the start.
 *   As Flow's client gate (ClientGateTracker, 30 minutes, process-wide; github.com/Flow-Tube/Flow,
 *   GPL-3.0); the fallback audit of 28 Dec 2026.
 * Live streams are known only after the extraction (NewPipe's stream type) and fall back then;
 * the page also never strips a stream it sees is live (shield.js `stripForNative`). Captions no
 * longer keep a video on the page (28 Dec 2026): the native player shows YouTube's own caption
 * track ([NativeCaptionRule]); a video whose track gives no text while captions are wanted goes
 * to the page then ([NativeFallbackRule.CAPTIONS]), and while YouTube refuses this phone's caption
 * requests ([NativeCaptionLimit], 30 min after an HTTP 429) a video opened with captions wanted
 * stays on the page's player from the start.
 *
 * Pure (no Android state), so it is tested on the JVM. The reasons are short words for
 * Diagnostics and logcat; null means the video may play natively.
 */
object NativeVideoRule {
    /** A video that fell back is left to the page this long (ms). */
    const val FALLBACK_MEMORY_MS = 24 * 60 * 60_000L

    /** After YouTube's bot check stopped an extraction, nothing is extracted for this long (ms). */
    const val WALL_PAUSE_MS = 2 * 60 * 60_000L

    /**
     * Why [url] stays on the page's player (null: it may go native). [on]: the experiment's
     * switch; [queued]: videos wait in the app's play queue; [lastFallbackAt]: when this video last fell back (ms,
     * null: never); [wallUntil]: extraction paused after a bot check until then (ms); [knownShort]:
     * the app knows the video as a Short, whatever the address names; [captionsRefused]: captions
     * are wanted and YouTube refuses this phone's caption requests now ([NativeCaptionLimit]);
     * [gateUntil]: native opens paused after repeated stream refusals until then (ms,
     * [NativeFallbackMemory.gateUntil]).
     */
    fun webReason(
        on: Boolean,
        url: String,
        queued: Boolean,
        lastFallbackAt: Long?,
        wallUntil: Long,
        now: Long,
        knownShort: Boolean = false,
        captionsRefused: Boolean = false,
        gateUntil: Long = 0L
    ): String? {
        if (!on) return "off"
        val host = hostOf(url)
        if (host == "music.youtube.com") return "YouTube Music"
        if (host !in VIDEO_HOSTS) return "not a video page"
        val path = pathOf(url)
        if (path.startsWith("/shorts/")) return "Short"
        if (path != "/watch") return "not a video page"
        if (videoIdOf(url) == null) return "not a video page"
        if (knownShort) return "Short"
        if (!paramOf(url, "list").isNullOrBlank()) return "playlist or mix"
        if (queued) return "queue"
        if (captionsRefused) return "captions refused"
        if (lastFallbackAt != null && now - lastFallbackAt in 0 until FALLBACK_MEMORY_MS) return "fell back today"
        if (now < wallUntil) return "bot check"
        if (now < gateUntil) return "streams refused"
        return null
    }

    /** The video id of a watch address (11 characters), or null. */
    fun videoIdOf(url: String): String? = paramOf(url, "v")?.takeIf { ID.matches(it) }

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val VIDEO_HOSTS = setOf("m.youtube.com", "www.youtube.com", "youtube.com")

    // Parsed by hand: android.net.Uri is a stub in JVM unit tests.
    private fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').lowercase()

    private fun pathOf(url: String): String {
        val rest = url.substringAfter("://", "")
        val slash = rest.indexOf('/')
        if (slash < 0) return "/"
        return rest.substring(slash).substringBefore('?').substringBefore('#')
    }

    private fun paramOf(url: String, name: String): String? {
        val query = url.substringBefore('#').substringAfter('?', "")
        if (query.isEmpty()) return null
        return query.split('&').firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "")
    }

    /**
     * A notice about the page at [noticeUrl] (a failed load, an open waiting for the network) may
     * cover the player while the native player has [nativeId] (null: none) only when it is about
     * that video: the error page of another address (a Short's `/shorts/` page reached after the
     * native video's end) covered the next native video's picture until a page load (final check
     * of 28 Dec 2026).
     */
    fun noticeShown(noticeUrl: String, nativeId: String?): Boolean =
        nativeId == null || anyVideoIdOf(noticeUrl) == nativeId

    /** The video a watch or `/shorts/` address names, or null. */
    fun anyVideoIdOf(url: String): String? = videoIdOf(url)
        ?: pathOf(url).takeIf { it.startsWith("/shorts/") }?.removePrefix("/shorts/")?.substringBefore('/')?.takeIf { ID.matches(it) }

    /** "https://m.youtube.com/watch?v=<id>" with the time to start at (seconds; none at 0). */
    fun watchUrl(videoId: String, startSec: Int): String =
        "https://m.youtube.com/watch?v=$videoId" + if (startSec > 0) "&t=${startSec}s" else ""
}

/**
 * When the native player gives up and the page's player takes over (Stage 0; the critique of the
 * design asked for a watchdog besides errors: YouTube has cut some token-free clients about a
 * minute into a video). The causes are short words, counted in Diagnostics.
 */
object NativeFallbackRule {
    /** Waiting for data longer than this with the network up gives up (ms). */
    const val STALL_MS = 8_000L

    /** What kind of error the player reported (from PlaybackException's code and cause). */
    enum class ErrorKind { HTTP, DECODER, NETWORK, SOURCE, OTHER }

    /**
     * True when playback has waited for data since [waitingSince] (ms; 0: not waiting) for
     * longer than [STALL_MS] while the phone has a network: the native path is not getting the
     * video (a refused or cut stream), so the page tries. Offline the wait goes on: the page could
     * not do better, and ExoPlayer goes on by itself when the connection is back. [onlineForMs]:
     * how long the network has been up; the wait counts only from then (a wait that began offline
     * gave up the moment the network came back, before ExoPlayer could fetch anything; the 4702
     * test, 27 Dec 2026).
     */
    fun stalled(waitingSince: Long, now: Long, online: Boolean, onlineForMs: Long = Long.MAX_VALUE): Boolean =
        waitingSince > 0L && online && now - waitingSince > STALL_MS && onlineForMs > STALL_MS

    /**
     * The stall watchdog's clock after the player's events ([stalled]'s `waitingSince`; ms since
     * 1970, 0: not waiting). [waiting]: buffering with playing wanted; [held]: held for the
     * network (the player idle after its error, still counted as waiting); [playing]: the player
     * plays. A player that plays waits for nothing, whatever else is still marked: after a wait
     * held for the network, the event that says "plays again" came in the same batch as the one
     * that ends the hold, and a check made before the hold ended kept the old clock, so the
     * watchdog fell back ~8 s into the resumed video (4704 re-test, 27 Dec 2026).
     */
    fun waitingClock(waitingSince: Long, now: Long, waiting: Boolean, held: Boolean, playing: Boolean): Long = when {
        playing -> 0L
        waiting -> if (waitingSince == 0L) now else waitingSince
        held -> waitingSince
        else -> 0L
    }

    /** The cause of a player error for Diagnostics ("HTTP 403", "decoder", "network", ...). */
    fun errorCause(kind: ErrorKind, httpStatus: Int = 0): String = when (kind) {
        ErrorKind.HTTP -> if (httpStatus > 0) "HTTP $httpStatus" else "HTTP"
        ErrorKind.DECODER -> "decoder"
        ErrorKind.NETWORK -> "network"
        ErrorKind.SOURCE -> "stream"
        ErrorKind.OTHER -> "player error"
    }

    /**
     * The first extraction of a process waits this long (ms): NewPipe starts cold there and
     * fetches YouTube's player script, and a cold process on slow mobile data could pass the 6 s
     * of later ones ([NativeVideoPlayer.EXTRACT_TIMEOUT_MS]; reviewer finding 4 of release-final).
     */
    const val FIRST_EXTRACT_TIMEOUT_MS = 10_000L

    /** How long an extraction may take before the page's player takes over ([firstInProcess]: none has succeeded yet). */
    fun extractTimeoutMs(firstInProcess: Boolean): Long =
        if (firstInProcess) FIRST_EXTRACT_TIMEOUT_MS else NativeVideoPlayer.EXTRACT_TIMEOUT_MS

    /** YouTube's bot check stopped an extraction or a renewal (pauses native extractions: NativeFallbackMemory). */
    const val BOT_CHECK = "bot check"

    /** The check ahead found the addresses still limited to the first minute after its renewals (NativeStreamAddresses). */
    const val LIMITED = "limited addresses"

    /** Captions were to show and YouTube gave none for the video's track (NativeCaptionSource): the page shows its own. */
    const val CAPTIONS = "captions"

    /**
     * Captions were to show and YouTube refused the caption address itself (403/404/410: its
     * signature expired, CC turned on hours into the video): the page shows its own, and the video
     * is not remembered as fallen back (its next open has fresh addresses; review of the native
     * polish, finding 7).
     */
    const val CAPTIONS_EXPIRED = "captions address expired"

    /** Captions are wanted but none of the video's tracks fits ([NativeCaptionRule.pick]): the page shows YouTube's own choice. */
    const val CAPTIONS_NO_TRACK = "no fitting caption track"

    /** The hand-over came for captions: the page's player shows them for that video (BrowserController.showCaptionsOnPage). */
    fun isCaptions(cause: String): Boolean = cause == CAPTIONS || cause == CAPTIONS_EXPIRED || cause == CAPTIONS_NO_TRACK

    /** A fallback with [cause] is remembered for the day ([NativeFallbackMemory]): not a switch-off, nor an expired caption address. */
    fun remembered(cause: String): Boolean = cause != NativeVideoPlayer.SWITCHED_OFF && cause != CAPTIONS_EXPIRED

    /** The cause of a failed extraction, from the exception's simple class name. */
    fun extractionCause(exceptionName: String): String = when {
        isWall(exceptionName) -> BOT_CHECK
        exceptionName.contains("AgeRestricted") -> "age restricted"
        exceptionName.isBlank() -> "extraction"
        else -> "extraction: $exceptionName"
    }

    /** YouTube asked to confirm "not a bot" (NewPipe's ReCaptcha / SignInConfirmNotBot exceptions). */
    fun isWall(exceptionName: String): Boolean = exceptionName.contains("ReCaptcha") || exceptionName.contains("NotBot")
}

/**
 * The videos that fell back recently and the pause after a bot check, in memory for as long as
 * the process lives ([NativeVideoRule.FALLBACK_MEMORY_MS], [NativeVideoRule.WALL_PAUSE_MS]).
 * Main thread only.
 */
class NativeFallbackMemory(private val maxVideos: Int = 200) {
    private val fellBack = LinkedHashMap<String, Long>()
    var wallUntil = 0L
        private set

    /** Native opens are paused until then after repeated stream refusals (ms; [NativeVideoRule.webReason]). */
    var gateUntil = 0L
        private set

    /** When the recent fallbacks for refused streams happened (ms), the last [GATE_AFTER] at most. */
    private val refusals = ArrayDeque<Long>()

    fun lastFallbackAt(videoId: String): Long? = fellBack[videoId]

    fun noteFallback(videoId: String, cause: String, now: Long) {
        fellBack.remove(videoId)
        fellBack[videoId] = now
        while (fellBack.size > maxVideos) fellBack.remove(fellBack.keys.first())
        if (cause == NativeFallbackRule.BOT_CHECK) wallUntil = now + NativeVideoRule.WALL_PAUSE_MS
        if (refused(cause)) {
            refusals.addLast(now)
            while (refusals.size > GATE_AFTER) refusals.removeFirst()
            if (refusals.size >= GATE_AFTER && now - refusals.first() in 0..GATE_MS) {
                gateUntil = now + GATE_MS
                refusals.clear()
            }
        }
    }

    companion object {
        /** Stream refusals within [GATE_MS] that pause native opens. */
        const val GATE_AFTER = 2

        /** How long refusals count together, and how long native opens are then paused (ms). */
        const val GATE_MS = 30 * 60_000L

        /** YouTube refused the streams themselves (not the network, a decoder or a stall). */
        fun refused(cause: String): Boolean = cause == NativeFallbackRule.LIMITED || cause == "HTTP 403"
    }
}

/**
 * How the native player's state reads to the rest of the app (review of Stage 0, 27 Dec 2026).
 * Pure: the player's states are Media3's `Player.STATE_*` numbers. Tested on the JVM.
 */
object NativePlaybackRule {
    /**
     * "Playing" as the page reports it (`!video.paused`): asked to play and playing or waiting
     * for data. ExoPlayer's own `isPlaying` is false while it buffers; reported as the page's
     * "playing", every rebuffer (and the start after each seek) read as a pause, and the
     * notification service left the foreground, which Android 12+ does not let it re-enter with
     * the screen off. The waiting shows instead as `anchorRate` 0 and `stallAt`.
     *
     * [extracting]: the streams are still being fetched (no media yet): playing if it is wanted,
     * as the page's own player reports a video it is loading. [suppressed]: playback is held by
     * the system (another app's call has the sound), where the page's video would be paused too.
     */
    fun reportsPlaying(extracting: Boolean, wantPlay: Boolean, playWhenReady: Boolean, state: Int, suppressed: Boolean): Boolean {
        if (extracting) return wantPlay
        return playWhenReady && !suppressed && (state == STATE_READY || state == STATE_BUFFERING)
    }

    /**
     * A play/pause toggle (the overlay's button, the mini-player, the notification, PiP) pauses
     * when playing is wanted, never judged by "is playing now": while buffering or extracting that
     * is false and the tap played instead, so the user could not pause. An ended video plays again.
     */
    fun togglePauses(wantPlay: Boolean, ended: Boolean): Boolean = wantPlay && !ended

    /** The position tick (reports and the stall watchdog) runs only while playback is wanted. */
    fun tickDue(playWhenReady: Boolean, state: Int): Boolean =
        playWhenReady && (state == STATE_READY || state == STATE_BUFFERING)

    /**
     * Where the page's player takes over after a fallback (seconds): the native position when the
     * native player had this video's streams ([prepared]; 0 too: the user restarted it), else the
     * time the start was asked for ([openStartSec]: the open's own, or a seek made since, 0
     * included; the player may still hold nothing, or another video's last position). Review of
     * round 2 (life-10): a 0 the user chose was replaced by the open's `t=`.
     */
    fun handoverSec(prepared: Boolean, positionMs: Long, openStartSec: Int): Int =
        if (prepared) (positionMs / 1000L).toInt().coerceAtLeast(0) else openStartSec.coerceAtLeast(0)

    /**
     * Where the page should continue a video the native player let go without a fallback
     * (shield.js `nativeLetGo`, for Back): the position, but 0 for a video that ended or was
     * within [com.example.data.ResumeRule.END_MARGIN_SEC] of its end (review of round 2, page-4:
     * the page jumped such a video to its end whenever it came back, and its autoplay moved on at
     * once). [durationMs] 0: not known.
     */
    fun letGoSec(positionMs: Long, durationMs: Long, ended: Boolean): Int {
        if (ended) return 0
        val sec = (positionMs / 1000L).toInt().coerceAtLeast(0)
        val length = (durationMs / 1000L).toInt()
        if (length > 0 && sec >= length - com.example.data.ResumeRule.END_MARGIN_SEC) return 0
        return sec
    }

    /**
     * The check ahead may renew limited addresses ([NativeStreamAddresses.checkAhead]) once the
     * video has played [RENEW_AHEAD_AFTER_MS] past where its streams started ([startMs]): each
     * renewal is a whole extraction (about four requests), and an open left within seconds never
     * reaches the limited minute (review finding data-5; it renewed at once, whether or not the
     * video would play). With the player's 40 s read ahead its loader crosses the minute at about
     * 0:20, which leaves 15 s for up to three renewals 3 s apart; a refusal of the player's own
     * request meanwhile renews at once and lets the check ahead renew too
     * ([NativeStreamAddresses.renew]).
     *
     * Streams that start past the first minute (a resume from History or Continue, a link with a
     * time) may renew ahead at once ([renewAheadAtOnce]): a limited extraction cannot play a second
     * there, so waiting for play would leave only the player's own [NativeStreamAddresses.PLAYER_RENEWALS]
     * (verifier of the round 2 fixes, P1: fallbacks of such opens rose from about 1.6 % to 4 %).
     */
    fun renewAheadNow(everPlayed: Boolean, positionMs: Long, startMs: Long): Boolean =
        renewAheadAtOnce(startMs) || (everPlayed && positionMs - startMs >= RENEW_AHEAD_AFTER_MS)

    /** Streams starting at [startMs] (ms of the video) are past the limited first minute: see [renewAheadNow]. */
    fun renewAheadAtOnce(startMs: Long): Boolean = startMs >= NativeAddressRule.TRIAL_S * 1_000L

    /** See [renewAheadNow] (ms of the video). */
    const val RENEW_AHEAD_AFTER_MS = 5_000L

    // Media3's Player.STATE_* (kept here so the rule stays free of Media3 for the JVM tests).
    const val STATE_IDLE = 1
    const val STATE_BUFFERING = 2
    const val STATE_READY = 3
    const val STATE_ENDED = 4
}

/**
 * The page's reports right after a fallback (review of Stage 0, finding 7; no time limit since the
 * 4702 test, 27 Dec 2026, where a page that played from 0:02 overwrote History's 3:07 with 0:50).
 * Until the page's player has the video at the handover point (loadVideoById, up to ~13 s with a
 * pre-roll scheduled, longer on a bad connection), its reports of that video can say "position 0,
 * not playing": history, Continue, the recommendation log, the play log and the interruption flags
 * would then take a rewind or a second start. So:
 * - for the first [HOLD_MS] those reports are dropped ([Verdict.DROP]); the notification stays
 *   "playing" meanwhile (StreamShieldViewModel.holdForPlayerSwitch);
 * - after that they go to the app with the position raised to the handover point
 *   ([Verdict.RAISE]): the app follows the page's playing state, but a lower position never
 *   overwrites the stored one, however long the page takes;
 * - it ends when the page reports a position at or past the point (in the page's 10 s steps
 *   while playing), when the user seeks (the page's player touched and sought, or the app's own
 *   seek: [clear]), or when another video is opened or handed over.
 * Main thread only.
 */
class NativeHandover {
    /** What happens to one of the page's reports. */
    enum class Verdict { PASS, DROP, RAISE }

    private var videoId: String? = null
    private var atSec = 0
    private var since = 0L

    /** Held now (for tests and Diagnostics). */
    val holding: String? get() = videoId

    /** The handover point of the video held (seconds; 0: none). */
    val pointSec: Int get() = if (videoId != null) atSec else 0

    /** [id] was handed to the page's player at [atSec] (nothing is held for a start at 0). */
    fun begin(id: String, atSec: Int, now: Long) {
        if (atSec <= 0) {
            clear()
            return
        }
        videoId = id
        this.atSec = atSec
        since = now
    }

    /** Over: reached, the user sought, or another video. */
    fun clear() {
        videoId = null
        atSec = 0
        since = 0L
    }

    /** What to do with the page's report of [reportedId] at [positionSec] (RAISE: pass it at [pointSec]). */
    fun judge(reportedId: String, positionSec: Int, now: Long): Verdict {
        val held = videoId ?: return Verdict.PASS
        if (reportedId != held) return Verdict.PASS
        // The page reports positions in 10 s steps while playing (floor), exactly while paused.
        if (positionSec >= atSec / 10 * 10) {
            clear()
            return Verdict.PASS
        }
        return if (now - since < HOLD_MS) Verdict.DROP else Verdict.RAISE
    }

    /** Whether the page's report goes to the app at all (false: dropped). */
    fun passes(reportedId: String, positionSec: Int, now: Long): Boolean = judge(reportedId, positionSec, now) != Verdict.DROP

    companion object {
        /** The page's reports of the video are dropped this long after a fallback, then raised (ms). */
        const val HOLD_MS = 20_000L
    }
}

/**
 * A network error of the native player (no answer, a connection cut or not made; not an HTTP
 * status such as 403, where an answer came and the page's own client may get the video). Found in
 * the 4702 test (27 Dec 2026): with no connection the player gave up after ~17 s and handed the
 * video to the page's player, which loaded it offline and was left on YouTube's "An error
 * occurred", or played it from the start once the network came back. Now the native player keeps
 * the video and waits: offline, until the network is back (NetworkMonitor); online, it tries
 * again [RETRIES] times after [retryDelayMs] (2, 4 and 8 s: just after a connection comes back,
 * names and connections may still fail). Offline longer than [WAIT_MAX_MS] (as an in-page open
 * waits for the network: InPageOpenFallback, PageLoadRetry), the video goes to the page's player
 * once the network is back, never while offline. A failed extraction waits for the network the
 * same way. Pure; tested on the JVM.
 */
object NativeNetworkRule {
    enum class Action { WAIT_FOR_NETWORK, RETRY, FALL_BACK }

    /** Tries again while online after network errors, before the page's player takes over. */
    const val RETRIES = 3

    /** The first try again waits this long (ms), each next one twice as long. */
    const val RETRY_BASE_MS = 2_000L

    /** Offline longer than this, the page's player takes over once the network is back (ms). */
    const val WAIT_MAX_MS = 5 * 60_000L

    /** After a player error ([networkKind]: a network error, not an HTTP status or a decoder). */
    fun afterError(networkKind: Boolean, online: Boolean, retries: Int): Action = when {
        !networkKind -> Action.FALL_BACK
        !online -> Action.WAIT_FOR_NETWORK
        retries < RETRIES -> Action.RETRY
        else -> Action.FALL_BACK
    }

    /** After a failed or slow extraction: offline it waits for the network, online the page tries. */
    fun afterExtractionFailed(online: Boolean): Action = if (online) Action.FALL_BACK else Action.WAIT_FOR_NETWORK

    /** The wait before try number [retries] + 1 (ms). */
    fun retryDelayMs(retries: Int): Long = RETRY_BASE_MS shl retries.coerceIn(0, 4)

    /** The network is back after [offlineMs] of waiting: try again, or hand over after a long wait. */
    fun onNetworkBack(offlineMs: Long): Action = if (offlineMs > WAIT_MAX_MS) Action.FALL_BACK else Action.RETRY
}

/**
 * After a fallback, the app looks at the page's player until it plays the video at the handover
 * point (BrowserController's handover watch; 4702 test, 27 Dec 2026: after a handover just as the
 * network came back, m.youtube's player was left on "An error occurred" for good: no media, state
 * -1, no player response; loadVideoById did not take on a page whose address had `&t=`). The page
 * answers what its player does ([Page], shield.js `nativeHandoverState`); then:
 * - another video shown: the watch ends;
 * - the user touched the player and sought: the user's position wins (the report guard ends);
 * - the video at or past the point (within [NEAR_S]): done;
 * - after [WATCH_MAX_MS]: the watch ends (the report guard stays);
 * - the video playing or paused well before the point: sought there, once;
 * - offline: it waits (nothing is reloaded without a network);
 * - no media (an error, nothing loaded) after [STUCK_AFTER_MS], or still loading after
 *   [LOADING_MAX_MS]: the page is loaded again at the point (`&t=`, as InPageOpenFallback does),
 *   once.
 * Pure; tested on the JVM.
 */
object NativeHandoverWatch {
    enum class Action { WAIT, DONE, USER, SEEK, RELOAD, STOP }

    /** What the page's player does with the video handed over. */
    enum class Page { PLAYING, PAUSED, LOADING, STUCK, GONE }

    /** Looked at this often (ms). */
    const val CHECK_MS = 3_000L

    /** No media this long after the handover: the page is loaded again (ms). */
    const val STUCK_AFTER_MS = 8_000L

    /** Still loading this long (a stripped pre-roll's backoff alone takes ~13 s): loaded again (ms). */
    const val LOADING_MAX_MS = 25_000L

    /** The watch ends after this long (ms). */
    const val WATCH_MAX_MS = 120_000L

    /** Within this of the point counts as there (s; the page's reports come in 10 s steps). */
    const val NEAR_S = 10

    fun decide(
        page: Page, positionSec: Int, pointSec: Int, userSought: Boolean, sinceMs: Long,
        online: Boolean, sought: Boolean, reloaded: Boolean
    ): Action = when {
        page == Page.GONE -> Action.STOP
        userSought -> Action.USER
        (page == Page.PLAYING || page == Page.PAUSED) && positionSec >= pointSec - NEAR_S -> Action.DONE
        sinceMs >= WATCH_MAX_MS -> Action.STOP
        page == Page.PLAYING || page == Page.PAUSED -> if (sought) Action.WAIT else Action.SEEK
        !online || reloaded -> Action.WAIT
        page == Page.STUCK && sinceMs >= STUCK_AFTER_MS -> Action.RELOAD
        page == Page.LOADING && sinceMs >= LOADING_MAX_MS -> Action.RELOAD
        else -> Action.WAIT
    }

    /** The page's word ('playing', 'paused', 'loading', 'stuck', 'gone'); anything else: loading. */
    fun pageOf(word: String): Page = when (word) {
        "playing" -> Page.PLAYING
        "paused" -> Page.PAUSED
        "stuck" -> Page.STUCK
        "gone" -> Page.GONE
        else -> Page.LOADING
    }
}

/**
 * The app's SponsorBlock segments in the native player (review of Stage 0, finding 10): only the
 * automatic skips. Segments whose category is set to Skip and whose action is "skip" are jumped
 * over; Button, mute, the highlight mark, the chips and Undo are the page's and not done natively
 * yet. Pure; tested on the JVM.
 */
object NativeSponsorRule {
    /** One part to jump over, in ms. */
    data class Skip(val startMs: Long, val endMs: Long, val category: String)

    /** A skip that lands this close to the end of the part does nothing (ms; as the page's). */
    const val MIN_SKIP_MS = 1_000L

    /**
     * The parts of [segments] (start s, end s, category, action) that are skipped automatically
     * with SponsorBlock [enabled] and each category's [modes] ("skip" / "button" / ...): action
     * "skip" and mode "skip" only, at least a second long.
     */
    fun skips(segments: List<Segment>, enabled: Boolean, modes: Map<String, String>): List<Skip> {
        if (!enabled) return emptyList()
        return segments.filter { it.action == "skip" && modes[it.category] == "skip" && it.end - it.start >= 1.0 }
            .map { Skip((it.start * 1000).toLong(), (it.end * 1000).toLong(), it.category) }
            .sortedBy { it.startMs }
    }

    /** Where to jump from [positionMs] (null: not inside a part to skip). */
    fun target(positionMs: Long, skips: List<Skip>): Skip? =
        skips.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - MIN_SKIP_MS }

    /** The next part's start after [positionMs] (null: none left). */
    fun nextStart(positionMs: Long, skips: List<Skip>): Long? =
        skips.firstOrNull { it.startMs > positionMs }?.startMs

    /** A segment as SponsorBlockClient gives it (seconds). */
    data class Segment(val start: Double, val end: Double, val category: String, val action: String)
}
