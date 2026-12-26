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
        assertEquals(Decision.Load(video), f.failed(video.videoId, "network", wanted = true, online = true, now = 0L))
        // A second report of the same open (or a late one) does nothing.
        assertEquals(Decision.Ignore, f.failed(video.videoId, "network", wanted = true, online = true, now = 10L))
    }

    @Test
    fun `with the network down it waits and loads when the network is back`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.WaitForNetwork, f.failed(video.videoId, "network", wanted = true, online = false, now = 1_000L))
        assertTrue(f.isWaiting)
        assertEquals(video, f.networkBack(video.videoId, now = 7_000L, wanted = always))
        assertFalse(f.isWaiting)
        assertNull("loaded once", f.networkBack(video.videoId, now = 8_000L, wanted = always))
    }

    @Test
    fun `a report about another video than the last open is ignored`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.Ignore, f.failed("otherVideo1", "network", wanted = true, online = true, now = 0L))
        // The open itself is still looked after.
        assertEquals(Decision.Load(video), f.failed(video.videoId, "network", wanted = true, online = true, now = 0L))
    }

    @Test
    fun `nothing happens without an open, or after another load or open`() {
        val f = InPageOpenFallback()
        assertEquals(Decision.Ignore, f.failed(video.videoId, "network", wanted = true, online = true, now = 0L))
        f.started(video)
        f.cancel()
        assertEquals(Decision.Ignore, f.failed(video.videoId, "network", wanted = true, online = true, now = 0L))
        // Waiting for the network, then the app opens something else: nothing is loaded later.
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        val song = InPageOpenFallback.Open("song0000001", "https://music.youtube.com/watch?v=song0000001", musicSong = true)
        f.started(song)
        assertFalse(f.isWaiting)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = always))
    }

    @Test
    fun `a page that moved on to another video while waiting for the network is left alone`() {
        // (At the failure itself the page reports only while it shows the video.)
        val f = InPageOpenFallback()
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertNull(f.networkBack("tappedInPage", now = 1_000L, wanted = always))
        assertFalse(f.isWaiting)
    }

    @Test
    fun `a video no longer wanted is not loaded`() {
        val f = InPageOpenFallback()
        f.started(video)
        // Closed, or downloaded songs play instead.
        assertEquals(Decision.Ignore, f.failed(video.videoId, "network", wanted = false, online = true, now = 0L))
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = { false }))
    }

    @Test
    fun `the Shorts tab in front, a failed open is not loaded behind the Short`() {
        // As BrowserController asks it: the web player playing, the mini-player not closed.
        fun wanted(shortsShown: Boolean) = { id: String ->
            InPageOpenFallback.stillWanted(id, webPlayback = true, closedFor = "", shortsShown = shortsShown)
        }
        assertTrue(wanted(false)(video.videoId))
        assertFalse("Shorts tab in front", wanted(true)(video.videoId))
        assertFalse("closed", InPageOpenFallback.stillWanted(video.videoId, webPlayback = true, closedFor = video.videoId, shortsShown = false))
        assertFalse("a download plays", InPageOpenFallback.stillWanted(video.videoId, webPlayback = false, closedFor = "", shortsShown = false))

        // Failed while offline; the person goes to the Shorts tab (its coming into view drops
        // the open); the network comes back: nothing is loaded.
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.WaitForNetwork, f.failed(video.videoId, "network", wanted = wanted(false)(video.videoId), online = false, now = 0L))
        f.cancel()
        assertFalse(f.isWaiting)
        assertNull(f.networkBack(video.videoId, now = 5_000L, wanted = wanted(false)))
        // Waiting, the network comes back while the tab is still in front: not loaded either.
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = 5_000L, wanted = wanted(true)))
        // A failure reported online after the tab came into view (no data, blank; YouTube
        // Music's later retry): not loaded at once.
        val n = f.started(video)
        assertEquals(Decision.Ignore, f.failed(video.videoId, "no data", wanted = wanted(true)(video.videoId), online = true, now = 0L))
        assertFalse(f.loadedAlready(n))
        assertFalse(f.isCurrent(n))
    }

    @Test
    fun `a video that waited too long for the network is not started by itself`() {
        val f = InPageOpenFallback()
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = InPageOpenFallback.WAIT_MAX_MS + 1, wanted = always))
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertEquals(video, f.networkBack(video.videoId, now = InPageOpenFallback.WAIT_MAX_MS, wanted = always))
    }

    @Test
    fun `a failure whose answer came is loaded at once even when android sees no network`() {
        // Android's check (VALIDATED) can fail on a network YouTube works on: "blank" and
        // "no data" had YouTube's answer, so they never wait for it.
        for (why in listOf("blank", "no data")) {
            val f = InPageOpenFallback()
            f.started(video)
            assertEquals(why, Decision.Load(video), f.failed(video.videoId, why, wanted = true, online = false, now = 0L))
            assertFalse(f.isWaiting)
        }
        // Nothing reached YouTube (requests that ended without an answer, e.g. cancelled, are
        // "no answer"): wait for the network.
        for (why in listOf("network", "stalled", "timeout", "no answer")) {
            val f = InPageOpenFallback()
            f.started(video)
            assertEquals(why, Decision.WaitForNetwork, f.failed(video.videoId, why, wanted = true, online = false, now = 0L))
            assertTrue(InPageOpenFallback.waitsForNetwork(why))
        }
        assertFalse(InPageOpenFallback.waitsForNetwork("no data"))
        assertFalse(InPageOpenFallback.waitsForNetwork("blank"))
        // Online, every reason loads at once.
        for (why in listOf("network", "stalled", "timeout", "no answer", "blank", "no data")) {
            val f = InPageOpenFallback()
            f.started(video)
            assertEquals(why, Decision.Load(video), f.failed(video.videoId, why, wanted = true, online = true, now = 0L))
        }
    }

    @Test
    fun `the page's late answer to an open already loaded is recognised`() {
        // With the network down the failure can come before the answer to the open: the answer
        // must then not act as if the open went on in the page.
        val f = InPageOpenFallback()
        val first = f.started(video)
        assertFalse(f.loadedAlready(first))
        f.failed(video.videoId, "network", wanted = true, online = true, now = 0L)
        f.cancel()   // load() cancels
        assertTrue(f.loadedAlready(first))
        // The next open is a new one.
        val second = f.started(video)
        assertFalse(f.loadedAlready(second))
        // Loaded when the network came back: recognised too.
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertFalse(f.loadedAlready(second))
        assertEquals(video, f.networkBack(video.videoId, now = 1_000L, wanted = always))
        assertTrue(f.loadedAlready(second))
        // Not loaded (no longer wanted): not marked.
        val third = f.started(video)
        f.failed(video.videoId, "network", wanted = false, online = true, now = 0L)
        assertFalse(f.loadedAlready(third))
        assertFalse(f.loadedAlready(0))
    }

    @Test
    fun `tapped again while the page still brings it, the open stays looked after`() {
        // The page answers "watching": the app started the same open again and keeps it.
        val f = InPageOpenFallback()
        f.started(video)
        val again = f.started(video)
        assertEquals(Decision.Load(video), f.failed(video.videoId, "stalled", wanted = true, online = true, now = 0L))
        assertTrue(f.loadedAlready(again))
    }

    @Test
    fun `two opens in a row, the first one's check does nothing`() {
        // Tap A, Back, tap B within 1.5 s: A's delayed check (has the address changed?) sees
        // B's address and must not load A over B.
        val f = InPageOpenFallback()
        val song = InPageOpenFallback.Open("song0000001", "https://music.youtube.com/watch?v=song0000001", musicSong = true)
        val first = f.started(video)
        assertTrue(f.isCurrent(first))
        f.cancel()   // open() cancels before starting the next
        val second = f.started(song)
        assertFalse("replaced by the second open", f.isCurrent(first))
        assertTrue(f.isCurrent(second))
        // Any other load (a music search, the music home) replaces it too.
        f.cancel()
        assertFalse(f.isCurrent(second))
        // Loaded instead already: no longer current either.
        val third = f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = true, now = 0L)
        assertFalse(f.isCurrent(third))
        // Waiting for the network it is still the current open, until loaded.
        val fourth = f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertTrue(f.isCurrent(fourth))
        f.networkBack(video.videoId, now = 1_000L, wanted = always)
        assertFalse(f.isCurrent(fourth))
        assertFalse(f.isCurrent(0))
    }

    @Test
    fun `an open waiting for the network whose page came after all is not loaded`() {
        // YouTube Music's second retry brought the song (or a stalled request finished) before
        // Android saw the network: loading it then would start it over.
        val f = InPageOpenFallback()
        f.started(video)
        assertEquals(Decision.WaitForNetwork, f.failed(video.videoId, "network", wanted = true, online = false, now = 0L))
        assertFalse("another video's arrival", f.arrived("otherVideo1"))
        assertTrue(f.isWaiting)
        assertTrue(f.arrived(video.videoId))
        assertFalse(f.isWaiting)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = always))
        // An open not waiting is left as it is.
        val n = f.started(video)
        assertFalse(f.arrived(video.videoId))
        assertTrue(f.isCurrent(n))
    }

    @Test
    fun `a song keeps what it needs to be started after the load`() {
        val f = InPageOpenFallback()
        val song = InPageOpenFallback.Open("song0000001", "https://music.youtube.com/watch?v=song0000001&list=RDAMVMsong0000001", musicSong = true)
        f.started(song)
        val d = f.failed(song.videoId, "network", wanted = true, online = true, now = 0L)
        assertEquals(Decision.Load(song), d)
        assertTrue((d as Decision.Load).open.musicSong)
    }

    @Test
    fun `an open waiting for the network shows the notice until something else happens`() {
        val f = InPageOpenFallback()
        f.started(video)
        assertNull(f.notice.value)
        // Online: loaded at once, no notice.
        f.failed(video.videoId, "network", wanted = true, online = true, now = 0L)
        assertNull(f.notice.value)
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertEquals(InPageOpenFallback.Waiting(video, loadsWhenOnline = true), f.notice.value)
        // Its page came after all; or a new open; or the network is back and it is loaded.
        f.arrived(video.videoId)
        assertNull(f.notice.value)
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        f.started(video)
        assertNull(f.notice.value)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertEquals(video, f.networkBack(video.videoId, now = 1_000L, wanted = always))
        assertNull(f.notice.value)
        // Not wanted any more (closed, Shorts): no notice either.
        f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertNull(f.networkBack(video.videoId, now = 1_000L, wanted = { false }))
        assertNull(f.notice.value)
        f.started(video)
        f.failed(video.videoId, "network", wanted = false, online = false, now = 0L)
        assertNull(f.notice.value)
    }

    @Test
    fun `after five minutes the notice asks for Retry, which loads the open once`() {
        val f = InPageOpenFallback()
        val number = f.started(video)
        f.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        f.expire(InPageOpenFallback.WAIT_MAX_MS)
        assertEquals(true, f.notice.value?.loadsWhenOnline)
        f.expire(InPageOpenFallback.WAIT_MAX_MS + 1)
        assertEquals(InPageOpenFallback.Waiting(video, loadsWhenOnline = false), f.notice.value)
        // The network comes back too late: nothing is loaded by itself, the notice stays.
        assertNull(f.networkBack(video.videoId, now = InPageOpenFallback.WAIT_MAX_MS + 2, wanted = always))
        assertEquals(false, f.notice.value?.loadsWhenOnline)
        assertEquals(video, f.retryNotice())
        assertNull(f.notice.value)
        assertNull(f.retryNotice())
        // Retry while still waiting: the page's late answer to that open is known to be loaded over.
        val f2 = InPageOpenFallback()
        val n2 = f2.started(video)
        f2.failed(video.videoId, "network", wanted = true, online = false, now = 0L)
        assertEquals(video, f2.retryNotice())
        assertTrue(f2.loadedAlready(n2))
        assertFalse(f2.isWaiting)
        assertFalse(f.loadedAlready(number + 1))
    }
}
