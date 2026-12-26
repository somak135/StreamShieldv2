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
 * notice and a Retry button ([retry]). After [DEADLINE_MS] the timed retries stop, but the notice
 * stays and a working connection still loads the page again.
 *
 * Main thread only (WebView callbacks and [scope] on the main dispatcher).
 */
class PageLoadRetry(
    private val webView: WebView,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope
) {
    private var url: String? = null
    private var attempt = 0
    private var firstFailureAt = 0L
    private var failed = false
    private var timer: Job? = null

    private val _failure = MutableStateFlow<String?>(null)

    /** The address of the page whose load failed and that waits to be loaded again; null otherwise. */
    val failure: StateFlow<String?> = _failure.asStateFlow()

    /** A failed page is waiting to be loaded again (its error page is showing). */
    val pending: Boolean get() = url != null

    init {
        // A working connection again (e.g. mobile data after the Wi-Fi went): retry now.
        scope.launch { online.drop(1).collect { if (it && url != null && failed) retryNow() } }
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
        }
        failed = true
        _failure.value = failedUrl
        timer?.cancel()
        timer = null
        // Past the deadline: no more timed tries, but the page still waits for a connection (or
        // the notice's Retry), so the error page never shows uncovered.
        if (now - firstFailureAt >= DEADLINE_MS) return
        val wait = delayMs(attempt++, Math.random())
        timer = scope.launch {
            delay(wait)
            retryNow()
        }
    }

    /** The page finished loading: done unless this load failed as well. */
    fun onPageFinished(finishedUrl: String?) {
        if (!failed && finishedUrl == url) cancel()
    }

    fun cancel() {
        timer?.cancel()
        timer = null
        url = null
        attempt = 0
        failed = false
        _failure.value = null
    }

    /** The notice's Retry: loads the failed page again now (it stays failed if that fails too). */
    fun retry() {
        if (url == null) return
        // A fresh start for the timed tries (they may have stopped at the deadline).
        attempt = 0
        firstFailureAt = SystemClock.elapsedRealtime()
        retryNow()
    }

    private fun retryNow() {
        val target = url ?: return
        timer?.cancel()
        timer = null
        failed = false
        webView.loadUrl(target)
    }

    companion object {
        const val FIRST_DELAY_MS = 1_000L
        const val MAX_DELAY_MS = 30_000L
        const val DEADLINE_MS = 120_000L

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
