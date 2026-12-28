package com.example.browser

import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Loads a YouTube page again after its loading failed on a network error. Found 2026-12-22: Wi-Fi
 * dropping a second after a song was opened aborted the page (net::ERR_CONNECTION_ABORTED), and
 * WebView kept its "Webpage not available" page until the user did something, so the song never
 * played; the YouTube Music app played it in 1.3 s. As the YouTube apps retry their requests
 * (InnerTube: from 1 s, doubling, at most 30 s apart, for 2 minutes), the page is loaded again
 * at once when a working connection appears, else after [delayMs].
 *
 * While a failed page waits, [failure] names it: the app covers WebView's own error page ("Webpage
 * not available ... net::ERR_INTERNET_DISCONNECTED", dark text on the black player) with its own
 * notice and a Retry button ([retry]). After [DEADLINE_MS] the timed retries stop; a working
 * connection coming back still loads the page for up to [NETWORK_WAIT_MS] after the first failure
 * (as long as an in-page open waits, [InPageOpenFallback.WAIT_MAX_MS]), then only Retry does. The
 * notice stays until the page loads or another one starts. Nothing is loaded by itself while the
 * page is no longer wanted ([stillWanted] of its address: its mini-player closed, a download
 * playing, the Shorts tab in front), or a closed video would start again behind the tabs when the
 * connection came back.
 *
 * Main thread only (WebView callbacks and [scope] on the main dispatcher).
 */
class PageLoadRetry(
    private val webView: WebView,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    /**
     * Runs just before every load it makes itself (a timed try, the connection back, Retry): the
     * player page is woken there if it rested (PageRestRule), or a page loaded into a resting
     * WebView started its video hidden and Chromium refused the start (review of idea 4, 1).
     * Before [stillWanted], so a trailing lambda stays [stillWanted].
     */
    private val beforeLoad: () -> Unit = {},
    private val stillWanted: (String) -> Boolean = { true }
) {
    /**
     * A failed page waiting to be loaded again: its address, whether timed tries are still made
     * ([timedTries]: until [DEADLINE_MS] after the first failure or after Retry, while wanted),
     * and whether a working connection coming back still loads it ([loadsWhenOnline]: for
     * [NETWORK_WAIT_MS]).
     */
    data class Failure(val url: String, val timedTries: Boolean, val loadsWhenOnline: Boolean)

    private var url: String? = null
    private var attempt = 0
    private var firstFailureAt = 0L
    private var failed = false
    private var timer: Job? = null
    private var windowEnd: Job? = null

    private val _failure = MutableStateFlow<Failure?>(null)

    /** The page whose load failed and that waits to be loaded again; null otherwise. */
    val failure: StateFlow<Failure?> = _failure.asStateFlow()

    /** A failed page is waiting to be loaded again (its error page is showing). */
    val pending: Boolean get() = url != null

    init {
        // A working connection again (e.g. mobile data after the Wi-Fi went): retry now.
        scope.launch { online.drop(1).collect { if (it && url != null && failed) networkBack() } }
    }

    /** WebView started loading [startedUrl]: another page than the one to retry ends the retries. */
    fun onPageStarted(startedUrl: String?) {
        if (url != null && startedUrl != url) cancel()
        failed = false
    }

    /** The main frame failed to load [failedUrl] with WebView's [errorCode]. */
    fun onMainFrameError(failedUrl: String, errorCode: Int) {
        if (!retryable(errorCode) || !isYouTube(failedUrl)) return
        val now = SystemClock.elapsedRealtime()
        if (failedUrl != url) {
            url = failedUrl
            attempt = 0
            firstFailureAt = now
            scheduleWindowEnd(now)
        }
        failed = true
        timer?.cancel()
        timer = null
        // Past the deadline: no more timed tries, but the notice stays (with Retry), so the error
        // page never shows uncovered.
        val timed = now - firstFailureAt < DEADLINE_MS
        publish(timedTries = timed)
        if (!timed) return
        val wait = delayMs(attempt++, Math.random())
        timer = scope.launch {
            delay(wait)
            timer = null
            if (stillWanted(failedUrl)) retryNow() else publish(timedTries = false)
        }
    }

    /** The page finished loading: done unless this load failed as well. */
    fun onPageFinished(finishedUrl: String?) {
        if (!failed && finishedUrl == url) cancel()
    }

    fun cancel() {
        timer?.cancel()
        timer = null
        windowEnd?.cancel()
        windowEnd = null
        url = null
        attempt = 0
        failed = false
        _failure.value = null
    }

    /** The notice's Retry: loads the failed page again now (it stays failed if that fails too). */
    fun retry() {
        if (url == null) return
        // A fresh start for the timed tries and the wait for a connection (they may have ended).
        attempt = 0
        firstFailureAt = SystemClock.elapsedRealtime()
        scheduleWindowEnd(firstFailureAt)
        publish(timedTries = true)
        retryNow()
    }

    /** A working connection again: loads the page now, if it still waits for one and is wanted. */
    private fun networkBack() {
        val target = url ?: return
        if (SystemClock.elapsedRealtime() - firstFailureAt > NETWORK_WAIT_MS || !stillWanted(target)) return
        retryNow()
    }

    private fun publish(timedTries: Boolean) {
        val target = url ?: return
        val loads = SystemClock.elapsedRealtime() - firstFailureAt <= NETWORK_WAIT_MS
        _failure.value = Failure(target, timedTries, loads)
    }

    /** Says so when the wait for a connection ends ([Failure.loadsWhenOnline] turns false). */
    private fun scheduleWindowEnd(now: Long) {
        windowEnd?.cancel()
        val left = firstFailureAt + NETWORK_WAIT_MS - now
        windowEnd = scope.launch {
            delay(left + 1)
            windowEnd = null
            publish(timedTries = _failure.value?.timedTries == true && timer != null)
        }
    }

    private fun retryNow() {
        val target = url ?: return
        timer?.cancel()
        timer = null
        failed = false
        beforeLoad()
        webView.loadUrl(target)
    }

    companion object {
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 30_000L
        const val DEADLINE_MS = 120_000L
        /** How long after the first failure (or Retry) a returning connection still loads the page by itself. */
        const val NETWORK_WAIT_MS = 5 * 60_000L

        /** 1 s, 2 s, 4 s ... at most 30 s, each made up to half as long again by [jitter] (0..1). */
        fun delayMs(attempt: Int, jitter: Double): Long {
            val base = (FIRST_DELAY_MS shl attempt.coerceIn(0, 5)).coerceAtMost(MAX_DELAY_MS)
            return (base * (1.0 + 0.5 * jitter.coerceIn(0.0, 1.0))).toLong()
        }

        /** Errors a later attempt can get past (not a bad address or a refused scheme). */
        fun retryable(errorCode: Int): Boolean = when (errorCode) {
            WebViewClient.ERROR_UNKNOWN, WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_IO, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE,
            WebViewClient.ERROR_TOO_MANY_REQUESTS -> true
            else -> false
        }

        fun isYouTube(url: String): Boolean {
            val host = try {
                android.net.Uri.parse(url).host.orEmpty()
            } catch (_: Exception) {
                ""
            }
            return host == "youtube.com" || host.endsWith(".youtube.com")
        }
    }
}
