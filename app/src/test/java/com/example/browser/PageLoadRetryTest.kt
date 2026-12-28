package com.example.browser

import android.webkit.WebView
import android.webkit.WebViewClient
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertNull
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When a failed page load is tried again (the YouTube apps' InnerTube retry timing). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageLoadRetryTest {

    @Test
    fun `waits double each time from 1 s, at most 30 s`() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (0..6).map { PageLoadRetry.delayMs(it, 0.0) })
    }

    @Test
    fun `jitter makes a wait at most half as long again`() {
        assertEquals(1_500L, PageLoadRetry.delayMs(0, 1.0))
        assertEquals(45_000L, PageLoadRetry.delayMs(9, 1.0))
        assertEquals(1_000L, PageLoadRetry.delayMs(0, -3.0))
    }

    @Test
    fun `network errors are retried, a bad address is not`() {
        assertTrue(PageLoadRetry.retryable(WebViewClient.ERROR_UNKNOWN))
        assertTrue(PageLoadRetry.retryable(WebViewClient.ERROR_HOST_LOOKUP))
        assertTrue(PageLoadRetry.retryable(WebViewClient.ERROR_CONNECT))
        assertTrue(PageLoadRetry.retryable(WebViewClient.ERROR_TIMEOUT))
        assertFalse(PageLoadRetry.retryable(WebViewClient.ERROR_BAD_URL))
        assertFalse(PageLoadRetry.retryable(WebViewClient.ERROR_UNSUPPORTED_SCHEME))
    }

    private val url = "https://m.youtube.com/watch?v=abc12345678"

    @Test
    fun `a failed page is named until it loads, also between tries`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val webView = WebView(RuntimeEnvironment.getApplication())
        val online = MutableStateFlow(false)
        val retry = PageLoadRetry(webView, online, scope)
        assertNull(retry.failure.value)
        retry.onPageStarted(url)
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        retry.onPageFinished(url)
        assertEquals(url, retry.failure.value?.url)
        // The timed try loads it again; while it loads (and fails again) the notice stays.
        idleFor(2_000)
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        retry.onPageStarted(url)
        assertEquals(url, retry.failure.value?.url)
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        retry.onPageFinished(url)
        assertEquals(url, retry.failure.value?.url)
        // The connection is back: loaded at once, and the notice goes when the page has loaded.
        online.value = true
        idleFor(0)
        retry.onPageStarted(url)
        retry.onPageFinished(url)
        assertNull(retry.failure.value)
        scope.cancel()
    }

    @Test
    fun `another page ends the notice, a bad address never shows it`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val retry = PageLoadRetry(WebView(RuntimeEnvironment.getApplication()), MutableStateFlow(false), scope)
        retry.onMainFrameError(url, WebViewClient.ERROR_CONNECT)
        assertEquals(url, retry.failure.value?.url)
        retry.onPageStarted("https://m.youtube.com/watch?v=other000001")
        assertNull(retry.failure.value)
        retry.onMainFrameError(url, WebViewClient.ERROR_BAD_URL)
        assertNull(retry.failure.value)
        scope.cancel()
    }

    @Test
    fun `after two minutes the timed tries stop but the notice stays, and Retry tries again`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val webView = WebView(RuntimeEnvironment.getApplication())
        val retry = PageLoadRetry(webView, MutableStateFlow(false), scope)
        retry.onMainFrameError(url, WebViewClient.ERROR_TIMEOUT)
        // The timed tries come and fail, until two minutes have passed.
        repeat(12) {
            idleFor(31_000)
            retry.onMainFrameError(url, WebViewClient.ERROR_TIMEOUT)
        }
        assertEquals(url, retry.failure.value?.url)
        assertTrue(retry.pending)
        // Past the deadline and the wait for a connection: the notice says Retry is needed.
        assertFalse(retry.failure.value!!.timedTries)
        assertFalse(retry.failure.value!!.loadsWhenOnline)
        webView.loadUrl("about:blank")
        idleFor(120_000)
        assertEquals("about:blank", shadowOf(webView).lastLoadedUrl)
        retry.retry()
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        assertEquals(PageLoadRetry.Failure(url, timedTries = true, loadsWhenOnline = true), retry.failure.value)
        scope.cancel()
    }

    @Test
    fun `a connection back after five minutes loads nothing, the notice stays`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val webView = WebView(RuntimeEnvironment.getApplication())
        val online = MutableStateFlow(false)
        val retry = PageLoadRetry(webView, online, scope)
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        repeat(12) {
            idleFor(31_000)
            retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        }
        webView.loadUrl("about:blank")
        idleFor(60_000)
        online.value = true
        idleFor(0)
        assertEquals("about:blank", shadowOf(webView).lastLoadedUrl)
        assertEquals(url, retry.failure.value?.url)
        scope.cancel()
    }

    @Test
    fun `a page no longer wanted is not loaded by itself, Retry still loads it`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val webView = WebView(RuntimeEnvironment.getApplication())
        val online = MutableStateFlow(false)
        var wanted = true
        val retry = PageLoadRetry(webView, online, scope) { wanted }
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        // Closed (or the Shorts tab, or a download) before the first timed try.
        wanted = false
        webView.loadUrl("about:blank")
        idleFor(2_000)
        assertEquals("about:blank", shadowOf(webView).lastLoadedUrl)
        assertFalse(retry.failure.value!!.timedTries)
        online.value = true
        idleFor(0)
        assertEquals("about:blank", shadowOf(webView).lastLoadedUrl)
        // Wanted again (back from the Shorts tab): a connection change loads it.
        wanted = true
        online.value = false
        idleFor(0)
        online.value = true
        idleFor(0)
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        webView.loadUrl("about:blank")
        wanted = false
        retry.retry()
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        scope.cancel()
    }

    /** Review of idea 4, finding 1: every load it makes itself is preceded by [beforeLoad] (the player page's wake). */
    @Test
    fun `its own loads are announced first`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val webView = WebView(RuntimeEnvironment.getApplication())
        val online = MutableStateFlow(false)
        val seen = ArrayList<String?>()
        val retry = PageLoadRetry(webView, online, scope, beforeLoad = { seen += shadowOf(webView).lastLoadedUrl })
        webView.loadUrl("about:blank")
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        idleFor(2_000)
        assertEquals("the timed try, before its load", listOf<String?>("about:blank"), seen)
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        webView.loadUrl("about:blank")
        online.value = true
        idleFor(0)
        assertEquals("the connection back", 2, seen.size)
        assertEquals(url, shadowOf(webView).lastLoadedUrl)
        retry.onMainFrameError(url, WebViewClient.ERROR_HOST_LOOKUP)
        retry.retry()
        assertEquals("Retry", 3, seen.size)
        scope.cancel()
    }

    private fun idleFor(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test
    fun `only YouTube pages are retried`() {
        assertTrue(PageLoadRetry.isYouTube("https://music.youtube.com/watch?v=abc"))
        assertTrue(PageLoadRetry.isYouTube("https://m.youtube.com/results?search_query=x"))
        assertTrue(PageLoadRetry.isYouTube("https://youtube.com/"))
        assertFalse(PageLoadRetry.isYouTube("https://example.com/youtube.com"))
        assertFalse(PageLoadRetry.isYouTube("https://notyoutube.com/"))
    }
}
