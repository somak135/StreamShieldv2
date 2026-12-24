package com.example.browser

import com.example.browser.InPageOpenFallback.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the player page does when a video opened inside the loaded page did not arrive. */
class InPageOpenFallbackTest {
    private val video = InPageOpenFallback.Open("u3obOA0Xgqg", "https://m.youtube.com/watch?v=u3obOA0Xgqg&t=42", musicSong = false)
    private val always: (String) -> Boolean = { true }

    @Test
    fun `a failed open is loaded at once when the network is up, once`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.Load(video), f.failed(video.videoId, video.videoId, wanted = true, online = true, now = 0L))
        // A second report of the same open (or a late one) does nothing.
        assertEquals(Decision.Ignore, f.failed(video.videoId, video.videoId, wanted = true, online = true, now = 10L))
    }

    @Test
    fun `with the network down it waits and loads when the network is back`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.WaitForNetwork, f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 1_000L))
        assertTrue(f.isWaiting)
        assertEquals(video, f.networkBack(video.videoId, now = 7_000L, wanted = always))
        assertFalse(f.isWaiting)
        assertNull("loaded once", f.networkBack(video.videoId, now = 8_000L, wanted = always))
    }

    @Test
    fun `a report about another video than the last open is ignored`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.Ignore, f.failed("otherVideo1", "otherVideo1", wanted = true, online = true, now = 0L))
        // The open itself is still looked after.
        assertEquals(Decision.Load(video), f.failed(video.videoId, video.videoId, wanted = true, online = true, now = 0L))
    }

    @Test
    fun `nothing happens without an open, or after another load or open`() {
        val f = InPageOpenFallback()
        assertEquals(Decision.Ignore, f.failed(video.videoId, video.videoId, wanted = true, online = true, now = 0L))
        f.started(video)
        f.cancel()
        assertEquals(Decision.Ignore, f.failed(video.videoId, video.videoId, wanted = true, online = true, now = 0L))
        // Waiting for the network, then the app opens something else: nothing is loaded later.
        f.started(video)
        f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 0L)
        val song = InPageOpenFallback.Open("song0000001", "https://music.youtube.com/watch?v=song0000001", musicSong = true)
        f.started(song)
        assertFalse(f.isWaiting)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = always))
    }

    @Test
    fun `the page showing another video by now is left alone`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.Ignore, f.failed(video.videoId, "tappedInPage", wanted = true, online = true, now = 0L))
        // ... also when that happens while waiting for the network.
        f.started(video)
        f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 0L)
        assertNull(f.networkBack("tappedInPage", now = 1_000L, wanted = always))
        assertFalse(f.isWaiting)
    }

    @Test
    fun `a video no longer wanted is not loaded`() {
        val f = InPageOpenFallback()
        f.started(video)
        // Closed, or downloaded songs play instead.
        assertEquals(Decision.Ignore, f.failed(video.videoId, video.videoId, wanted = false, online = true, now = 0L))
        f.started(video)
        f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = { false }))
    }

    @Test
    fun `a video that waited too long for the network is not started by itself`() {
        val f = InPageOpenFallback()
        f.started(video)
        f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = InPageOpenFallback.WAIT_MAX_MS + 1, wanted = always))
        f.started(video)
        f.failed(video.videoId, video.videoId, wanted = true, online = false, now = 0L)
        assertEquals(video, f.networkBack(video.videoId, now = InPageOpenFallback.WAIT_MAX_MS, wanted = always))
    }

    @Test
    fun `a song keeps what it needs to be started after the load`() {
        val f = InPageOpenFallback()
        val song = InPageOpenFallback.Open("song0000001", "https://music.youtube.com/watch?v=song0000001&list=RDAMVMsong0000001", musicSong = true)
        f.started(song)
        val d = f.failed(song.videoId, song.videoId, wanted = true, online = true, now = 0L)
        assertEquals(Decision.Load(song), d)
        assertTrue((d as Decision.Load).open.musicSong)
    }
}
