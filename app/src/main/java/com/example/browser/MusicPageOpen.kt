package com.example.browser

import java.net.URI
import java.net.URLDecoder

/**
 * How the player page opens a YouTube Music page the app asks for (the Music tab's search, an
 * artist tap, an album or playlist from the music home), [BrowserController.openMusicPage].
 *
 * Loading the address ended the YouTube Music website and the song playing in it: the app then
 * started the song again after the load, without YouTube Music's player bar (a phone, build 51,
 * 2026-12-26), or the song stopped for good. The website keeps playing while it moves between its
 * own pages, so when YouTube Music is loaded such a page opens inside it, through the navigation
 * its own links and search box use (shield.js `openMusicPage`), and the song goes on with YouTube
 * Music's player bar at the bottom of the page. Anything else is loaded as before: no YouTube
 * Music page loaded (a YouTube video in the player page, nothing yet), a page still loading or
 * showing a load error, or an address the page cannot turn into one of its own navigations.
 */
object MusicPageOpen {
    private const val MUSIC_HOST = "music.youtube.com"

    /** What the app does with the page's answer to `openMusicPage`. */
    enum class Step {
        /** YouTube Music is navigating; [BrowserController] checks after [CHECK_MS] that it took it. */
        WATCH,

        /** The page shows it already: nothing to do. */
        NOTHING,

        /** Not possible in the page: the address is loaded. */
        LOAD
    }

    /** After an 'ok': YouTube Music has sent its request by then, or it never took the navigation. */
    const val CHECK_MS = 1500L

    /**
     * [url] is a YouTube Music page the loaded page can open itself (as shield.js
     * `musicPageEndpoint` reads it): a search with words, an artist or channel (`/channel/UC…`),
     * a playlist or album list (`/playlist?list=…`) or a browse page (`/browse/<id>`). A song
     * (`/watch`) is not: songs have their own in-page open ([BrowserController.open]).
     */
    fun isPage(url: String): Boolean {
        val uri = parse(url) ?: return false
        if (uri.host != MUSIC_HOST || (uri.scheme != "https" && uri.scheme != "http")) return false
        val path = uri.rawPath.orEmpty().trimEnd('/')
        return when {
            path == "/search" -> !query(uri, "q").isNullOrBlank()
            path == "/playlist" -> query(uri, "list")?.matches(LIST_ID) == true
            else -> CHANNEL.matches(path) || BROWSE.matches(path)
        }
    }

    /**
     * Opened inside the loaded page: [target] is such a page ([isPage]) and the player page holds
     * a finished YouTube Music page ([current] on music.youtube.com, [progress] 100, no load error
     * being retried, [retryPending]). A YouTube video there (m.youtube.com) is loaded over as
     * before: the video stops, as it did.
     */
    fun inPage(target: String, current: String?, progress: Int, retryPending: Boolean): Boolean {
        if (!isPage(target) || retryPending || progress < 100) return false
        val here = current?.let(::parse) ?: return false
        return here.host == MUSIC_HOST
    }

    /** The page's answer to `openMusicPage` ('ok', 'same', anything else). */
    fun step(answer: String?): Step = when (answer?.trim('"')) {
        "ok" -> Step.WATCH
        "same" -> Step.NOTHING
        else -> Step.LOAD
    }

    /** What the app does after a look at how the navigation goes ([afterCheck]). */
    enum class Check {
        /** YouTube Music has the page (or its own answer for it): nothing more to do. */
        DONE,

        /** Its request is still on the way: look again after [RECHECK_MS]. */
        AGAIN,

        /** It failed (or never went, or stalled): the address is loaded. */
        LOAD,

        /** It found no connection and there is none: look again when the network is back. */
        WAIT_FOR_NETWORK
    }

    /** Between two looks while YouTube Music's request is on the way. */
    const val RECHECK_MS = 3000L

    /**
     * A request still on the way this long (looks answering 'waiting' in a row) is taken as
     * stalled: loaded.
     * Long, because a slow connection that still moves is better served by YouTube Music's one
     * request than by loading the whole website again.
     */
    const val STALL_MS = 60_000L

    /** A page that found no connection is loaded when the network comes back within this long. */
    const val OFFLINE_WAIT_MS = 5 * 60_000L

    /**
     * The answer of `musicPageGoing()` ([first]: the look [CHECK_MS] after the open; [sinceOpenMs]
     * since the open; [waitingMs] since the first of the looks in a row that answered 'waiting',
     * this one included, else 0; [online] as `NetworkMonitor` says now). A request that ended with an error
     * answer, or with no answer while the phone is online, is loaded at once (as a failed load would
     * be retried, [PageLoadRetry]); with no answer offline, when the network comes back (the song
     * plays on from what it has meanwhile). 'no' after the first look: the page was replaced since
     * (its own load), nothing of this open is left to finish.
     */
    fun afterCheck(answer: String?, first: Boolean, sinceOpenMs: Long, waitingMs: Long, online: Boolean): Check = when (answer?.trim('"')) {
        // (The first LOAD of a failed request asks inside the page once more: askAgainFirst.)
        "yes" -> Check.DONE
        "waiting" -> if (waitingMs >= STALL_MS) Check.LOAD else Check.AGAIN
        "failed" -> Check.LOAD
        "network" -> when {
            online -> Check.LOAD
            sinceOpenMs >= OFFLINE_WAIT_MS -> Check.DONE
            else -> Check.WAIT_FOR_NETWORK
        }
        else -> if (first) Check.LOAD else Check.DONE
    }

    /**
     * A [Check.LOAD] for a request that failed ('failed', 'network') first asks inside the page once
     * more ([again]: this open was that second ask, so it loads now). YouTube Music never asks again
     * by itself: it changes the address and leaves the old page under it (seen on the emulator,
     * 2026-12-26), and asking again keeps the song playing where a load restarts it. A request
     * that never came ('no') or stalled is loaded at once.
     */
    fun askAgainFirst(answer: String?, again: Boolean): Boolean =
        !again && answer?.trim('"').let { it == "failed" || it == "network" }

    private val CHANNEL = Regex("^/channel/UC[A-Za-z0-9_-]{10,}$")
    private val BROWSE = Regex("^/browse/[A-Za-z0-9_-]{2,}$")
    private val LIST_ID = Regex("^[A-Za-z0-9_-]{2,}$")

    private fun parse(url: String): URI? = try {
        URI(url)
    } catch (_: Exception) {
        null
    }

    private fun query(uri: URI, name: String): String? {
        val raw = uri.rawQuery ?: return null
        for (part in raw.split('&')) {
            val eq = part.indexOf('=')
            val key = if (eq < 0) part else part.substring(0, eq)
            if (key != name) continue
            val value = if (eq < 0) "" else part.substring(eq + 1)
            return try {
                URLDecoder.decode(value, "UTF-8")
            } catch (_: Exception) {
                value
            }
        }
        return null
    }
}
