package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which opens may play in the native player (Stage 0), when it gives up, and Diagnostics' line. */
class NativeVideoRuleTest {
    private val now = 1_800_000_000_000L
    private val watch = "https://m.youtube.com/watch?v=dQw4w9WgXcQ"

    private fun reason(
        url: String = watch,
        on: Boolean = true,
        queued: Boolean = false,
        captions: Boolean = false,
        fellBackAt: Long? = null,
        wallUntil: Long = 0L
    ) = NativeVideoRule.webReason(on, url, queued, captions, fellBackAt, wallUntil, now)

    @Test
    fun anOrdinaryVideoGoesNative() {
        assertNull(reason())
        assertNull(reason("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=83s"))
        assertNull(reason("https://youtube.com/watch?feature=share&v=dQw4w9WgXcQ"))
    }

    @Test
    fun offStaysOnThePage() {
        assertEquals("off", reason(on = false))
    }

    @Test
    fun shortsMusicAndOtherPagesStay() {
        assertEquals("Short", reason("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("YouTube Music", reason("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("not a video page", reason("https://m.youtube.com/results?search_query=x"))
        assertEquals("not a video page", reason("https://m.youtube.com/watch?v=short"))
        assertEquals("not a video page", reason("offline:12"))
        assertEquals("not a video page", reason("https://example.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun mixesPlaylistsTheQueueAndCaptionsStay() {
        assertEquals("playlist or mix", reason("$watch&list=RDdQw4w9WgXcQ&index=2"))
        assertNull(reason("$watch&list="))
        assertEquals("queue", reason(queued = true))
        assertEquals("captions on", reason(captions = true))
    }

    @Test
    fun aVideoThatFellBackStaysOnThePageForADay() {
        assertEquals("fell back today", reason(fellBackAt = now - 1_000L))
        assertEquals("fell back today", reason(fellBackAt = now - NativeVideoRule.FALLBACK_MEMORY_MS + 1))
        assertNull(reason(fellBackAt = now - NativeVideoRule.FALLBACK_MEMORY_MS))
    }

    @Test
    fun aBotCheckPausesEveryVideo() {
        assertEquals("bot check", reason(wallUntil = now + 1))
        assertNull(reason(wallUntil = now))
    }

    @Test
    fun videoIdAndWatchAddress() {
        assertEquals("dQw4w9WgXcQ", NativeVideoRule.videoIdOf("$watch#x"))
        assertNull(NativeVideoRule.videoIdOf("https://m.youtube.com/watch?list=RD"))
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", NativeVideoRule.watchUrl("dQw4w9WgXcQ", 42))
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", NativeVideoRule.watchUrl("dQw4w9WgXcQ", 0))
    }

    @Test
    fun theWatchdogGivesUpAfterEightSecondsWithTheNetworkUp() {
        val since = now - NativeFallbackRule.STALL_MS
        assertFalse(NativeFallbackRule.stalled(since, now, online = true))
        assertTrue(NativeFallbackRule.stalled(since - 1, now, online = true))
        assertFalse("offline it waits", NativeFallbackRule.stalled(since - 60_000L, now, online = false))
        assertFalse("not waiting", NativeFallbackRule.stalled(0L, now, online = true))
    }

    @Test
    fun causes() {
        assertEquals("HTTP 403", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.HTTP, 403))
        assertEquals("decoder", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.DECODER))
        assertEquals("network", NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.NETWORK))
        assertEquals("bot check", NativeFallbackRule.extractionCause("ReCaptchaException"))
        assertEquals("bot check", NativeFallbackRule.extractionCause("SignInConfirmNotBotException"))
        assertEquals("age restricted", NativeFallbackRule.extractionCause("AgeRestrictedContentException"))
        assertEquals("extraction: ContentNotAvailableException", NativeFallbackRule.extractionCause("ContentNotAvailableException"))
    }

    @Test
    fun theMemoryKeepsFallbacksAndPausesAfterABotCheck() {
        val memory = NativeFallbackMemory(maxVideos = 2)
        memory.noteFallback("aaaaaaaaaaa", "HTTP 403", now)
        assertEquals(now, memory.lastFallbackAt("aaaaaaaaaaa"))
        assertEquals(0L, memory.wallUntil)
        memory.noteFallback("bbbbbbbbbbb", "bot check", now)
        assertEquals(now + NativeVideoRule.WALL_PAUSE_MS, memory.wallUntil)
        memory.noteFallback("ccccccccccc", "stall", now)
        assertNull("the oldest goes past the limit", memory.lastFallbackAt("aaaaaaaaaaa"))
    }

    @Test
    fun diagnosticsLine() {
        assertNull(NativeVideoStats.line(NativeVideoStats.Stats()))
        assertEquals(
            "3 played, 2 fell back (HTTP 403 1, stall 1)",
            NativeVideoStats.line(NativeVideoStats.Stats(played = 3, fellBack = linkedMapOf("HTTP 403" to 1, "stall" to 1)))
        )
        assertEquals("1 played, 0 fell back", NativeVideoStats.line(NativeVideoStats.Stats(played = 1)))
    }
}
