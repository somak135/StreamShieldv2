package com.example.browser

/**
 * What the player page does when a video or song it opened inside the loaded page
 * ([BrowserController.open], shield.js `openInPage`) did not arrive. Found 2026-12-24 on the
 * emulator: the network went at the moment a video was tapped; m.youtube.com had already changed
 * the address, its request for the video's page failed, and the page stayed empty for good (the
 * player 0x0, no text; once the sound played with nothing on screen). YouTube Music showed "Oops,
 * something went wrong" and never started the song. The app's own check (has the address
 * changed within 1.5 s?) passed, and [PageLoadRetry] only sees page loads.
 *
 * The page script watches each in-page open and reports one whose page did not come
 * (`onOpenFailed`: its request failed on the network, or nothing was drawn once its requests
 * were done). Then the address is loaded instead, as any page the app opens: at once if the
 * network is up ([PageLoadRetry] takes over if that load fails too), else as soon as it is back,
 * for up to [WAIT_MAX_MS]. Only the open the app made last counts (looked after from before it
 * is sent to the page: with the network down its failure comes within ~50 ms), only while the
 * page still shows that video, and only if it is still wanted (not closed, no download playing
 * instead).
 * An open that works costs nothing here.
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

    private var open: Open? = null
    private var waiting: Open? = null
    private var waitingSince = 0L

    /** An open is waiting for the network. */
    val isWaiting: Boolean get() = waiting != null

    /** The app opened [open] inside the page (it replaces any earlier one). */
    fun started(open: Open) {
        this.open = open
        waiting = null
    }

    /** The app loads a page or opens something else: an earlier open is no longer looked after. */
    fun cancel() {
        open = null
        waiting = null
    }

    /**
     * The page reports that [videoId]'s page did not arrive. [wanted]: the video is still to be
     * played (not closed, the web player still the one playing); [online]: the app sees a working
     * network. (The page reports only while its address shows the video; WebView's own address
     * can still lag behind then: the report may come ~50 ms after the open.)
     */
    fun failed(videoId: String, wanted: Boolean, online: Boolean, now: Long): Decision {
        val o = open ?: return Decision.Ignore
        if (o.videoId != videoId) return Decision.Ignore
        if (!wanted) {
            cancel()
            return Decision.Ignore
        }
        if (online) {
            cancel()
            return Decision.Load(o)
        }
        waiting = o
        waitingSince = now
        return Decision.WaitForNetwork
    }

    /**
     * The network is back: the open to load now, if one waits, the page still shows it, it is
     * still wanted ([wanted] of its video id) and it has not waited longer than [WAIT_MAX_MS].
     */
    fun networkBack(shownId: String?, now: Long, wanted: (String) -> Boolean): Open? {
        val o = waiting ?: return null
        val since = waitingSince
        cancel()
        if (now - since > WAIT_MAX_MS) return null
        return if (shownId == o.videoId && wanted(o.videoId)) o else null
    }

    companion object {
        /** A video that waited this long for the network is not started by itself any more. */
        const val WAIT_MAX_MS = 5 * 60_000L
    }
}
