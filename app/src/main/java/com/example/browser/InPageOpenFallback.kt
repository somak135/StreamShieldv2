package com.example.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the player page does when a video or song it opened inside the loaded page
 * ([BrowserController.open], shield.js `openInPage`) did not arrive. Found 2026-12-24 on the
 * emulator: the network went at the moment a video was tapped; m.youtube.com had already changed
 * the address, its request for the video's page failed, and the page stayed empty for good (the
 * player 0x0, no text; once the sound played with nothing on screen). YouTube Music tries a
 * failed song twice more (~5 and ~10 s later), then gives up ("Oops, something went wrong") and
 * never starts the song. The app's own check (has the address changed within 1.5 s?) passed, and
 * [PageLoadRetry] only sees page loads.
 *
 * The page script watches each in-page open and reports one whose page did not come
 * (`onOpenFailed` with a reason, [failed]). Then the address is loaded instead, as any page the
 * app opens: at once if the network is up ([PageLoadRetry] takes over if that load fails too),
 * else, for a failure that says nothing reached YouTube ([waitsForNetwork]), as soon as it is
 * back, for up to [WAIT_MAX_MS]. A failure whose answer came (nothing drawn, or an answer without
 * the page) is loaded at once even when Android does not see a working network: Android's
 * check can fail on networks YouTube works on. Only the open the app made last counts (looked
 * after from before it is sent to the page: with the network down its failure comes within
 * ~50 ms, before the page's answer to the open), only while the page still shows that video,
 * and only if it is still wanted (not closed, no download playing instead, the Shorts tab not in
 * front: [stillWanted]; the tab coming into view drops the open, [cancel]). Each open has a
 * number ([started]), so the app can tell that its answer from the page came after the open was
 * already loaded ([loadedAlready]), and that a check scheduled for it is about an open a newer
 * open or load has replaced ([isCurrent]: two quick taps loaded the first video over the second).
 * An open waiting for the network whose page came after all (YouTube Music's later retry, a
 * stalled request that finished; the page reports it, [arrived]) is not loaded over it.
 * An open that works costs nothing here.
 *
 * While an open waits for the network, [notice] names it: m.youtube.com shows an empty page with
 * its own small "You're offline" message, so the app shows the same notice as for a page load
 * that failed ([PageLoadRetry]), with Retry ([retryNotice]). After [WAIT_MAX_MS] (or when the
 * network came back after that) the notice stays with Retry only ([expire]); it goes with a new
 * open or load, the open's page arriving after all, or the open no longer wanted.
 *
 * Main thread only. Times are elapsed realtime (ms).
 */
class InPageOpenFallback {

    /** An in-page open: the video or song [videoId], from the address [url]. */
    data class Open(val videoId: String, val url: String, val musicSong: Boolean)

    sealed class Decision {
        /** Nothing to do (not the current open, or no longer wanted). */
        object Ignore : Decision()
        /** The network is down: load once it is back ([networkBack]). */
        object WaitForNetwork : Decision()
        /** Load [open]'s address now. */
        data class Load(val open: Open) : Decision()
    }

    /** An open that failed while the network was down; [loadsWhenOnline] until [WAIT_MAX_MS]. */
    data class Waiting(val open: Open, val loadsWhenOnline: Boolean)

    private val _notice = MutableStateFlow<Waiting?>(null)

    /** The open the app's no-connection notice is about, or null. */
    val notice: StateFlow<Waiting?> = _notice.asStateFlow()

    private var open: Open? = null
    private var openNumber = 0
    private var waiting: Open? = null
    private var waitingNumber = 0
    private var waitingSince = 0L
    private var lastNumber = 0
    /** The number of the last open this loaded ([Decision.Load], [networkBack]). */
    private var loadedNumber = 0

    /** An open is waiting for the network. */
    val isWaiting: Boolean get() = waiting != null

    /**
     * The app opened [open] inside the page (it replaces any earlier one). Returns the open's
     * number, for [loadedAlready].
     */
    fun started(open: Open): Int {
        this.open = open
        waiting = null
        _notice.value = null
        openNumber = ++lastNumber
        return openNumber
    }

    /** The open numbered [number] ([started]) was loaded instead already. */
    fun loadedAlready(number: Int): Boolean = number != 0 && number == loadedNumber

    /**
     * The open numbered [number] is still the one looked after: no newer open or load replaced
     * it ([started], [cancel]), and it was not loaded instead already.
     */
    fun isCurrent(number: Int): Boolean = number != 0 && open != null && openNumber == number

    /** The app loads a page or opens something else: an earlier open is no longer looked after. */
    fun cancel() {
        open = null
        waiting = null
        _notice.value = null
    }

    /**
     * The page reports that [videoId]'s page did not arrive, because of [why] (shield.js:
     * network, stalled, timeout, no answer, no data, blank). [wanted]: the video is still to be
     * played (not closed, the web player still the one playing); [online]: the app sees a working
     * network. (The page reports only while its address shows the video, or no video at all on
     * YouTube Music, whose address can show other pages while a song plays; WebView's own address
     * can still lag behind then: the report may come ~50 ms after the open.)
     */
    fun failed(videoId: String, why: String, wanted: Boolean, online: Boolean, now: Long): Decision {
        val o = open ?: return Decision.Ignore
        if (o.videoId != videoId) return Decision.Ignore
        if (!wanted) {
            cancel()
            return Decision.Ignore
        }
        if (online || !waitsForNetwork(why)) {
            loadedNumber = openNumber
            cancel()
            return Decision.Load(o)
        }
        waiting = o
        waitingNumber = openNumber
        waitingSince = now
        _notice.value = Waiting(o, loadsWhenOnline = true)
        return Decision.WaitForNetwork
    }

    /**
     * The page reports that [videoId]'s page came after all, after it was reported failed: an
     * open of it waiting for the network is dropped (loading it would start it over). True if
     * one was dropped.
     */
    fun arrived(videoId: String): Boolean {
        if (waiting?.videoId != videoId) return false
        cancel()
        return true
    }

    /**
     * The network is back: the open to load now, if one waits, the page still shows it, it is
     * still wanted ([wanted] of its video id) and it has not waited longer than [WAIT_MAX_MS].
     */
    fun networkBack(shownId: String?, now: Long, wanted: (String) -> Boolean): Open? {
        val o = waiting ?: return null
        val since = waitingSince
        val number = waitingNumber
        cancel()
        if (shownId != o.videoId || !wanted(o.videoId)) return null
        if (now - since > WAIT_MAX_MS) {
            // Too late to start by itself; the page is still empty, so the notice stays with Retry.
            _notice.value = Waiting(o, loadsWhenOnline = false)
            return null
        }
        loadedNumber = number
        return o
    }

    /** [WAIT_MAX_MS] may have passed: the notice then says Retry is needed. */
    fun expire(now: Long) {
        val o = waiting ?: return
        if (now - waitingSince > WAIT_MAX_MS) _notice.value = Waiting(o, loadsWhenOnline = false)
    }

    /** The notice's Retry: the open to load now (the notice goes; a load that fails is [PageLoadRetry]'s). */
    fun retryNotice(): Open? {
        val o = _notice.value?.open ?: return null
        val number = if (waiting == o) waitingNumber else 0
        cancel()
        if (number != 0) loadedNumber = number
        return o
    }

    companion object {
        /** A video that waited this long for the network is not started by itself any more. */
        const val WAIT_MAX_MS = 5 * 60_000L

        /**
         * Reasons (shield.js `openFailed`) that say nothing reached YouTube: a network error, a
         * request without any answer (still in flight: "stalled"; ended without one, e.g.
         * cancelled: "no answer"), no request at all. With them a load waits for the network
         * when Android sees none; "no data" and "blank" had YouTube's answer, so the network works.
         */
        private val NETWORK_REASONS = setOf("network", "stalled", "timeout", "no answer")

        fun waitsForNetwork(why: String): Boolean = why in NETWORK_REASONS

        /**
         * [videoId] still wants to play, so its failed open may be loaded: the web player is the
         * one playing ([webPlayback], no download instead), its mini-player was not closed
         * ([closedFor]: the video it was closed on) and the Shorts tab is not in front
         * ([shortsShown]: its Short plays there and the player waits, paused; a load would
         * start the video behind it).
         */
        fun stillWanted(videoId: String, webPlayback: Boolean, closedFor: String, shortsShown: Boolean): Boolean =
            webPlayback && closedFor != videoId && !shortsShown
    }
}
