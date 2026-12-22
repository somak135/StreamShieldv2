package com.example.browser

import android.webkit.WebViewClient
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

    @Test
    fun `only YouTube pages are retried`() {
        assertTrue(PageLoadRetry.isYouTube("https://music.youtube.com/watch?v=abc"))
        assertTrue(PageLoadRetry.isYouTube("https://m.youtube.com/results?search_query=x"))
        assertTrue(PageLoadRetry.isYouTube("https://youtube.com/"))
        assertFalse(PageLoadRetry.isYouTube("https://example.com/youtube.com"))
        assertFalse(PageLoadRetry.isYouTube("https://notyoutube.com/"))
    }
}
