package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.service.BackgroundPlaybackService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The media notification's position: the page's anchor reaches the playback service with its
 * time and speed, and only when playback jumps (a seek, a pause, a speed change, a new song),
 * never for the steady reports in between.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotifPositionVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        settle({ vm.preferencesLoaded.value })
        return vm
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** The playback service's updates since the last call. */
    private fun updates(): List<Intent> {
        val out = ArrayList<Intent>()
        while (true) {
            val next = shadowOf(app).nextStartedService ?: break
            if (next.component?.className == BackgroundPlaybackService::class.java.name && next.action == "com.example.action.BG_UPDATE") out.add(next)
        }
        return out
    }

    private fun Intent.position() = getLongExtra(BackgroundPlaybackService.EXTRA_POSITION, -99L)
    private fun Intent.speed() = getFloatExtra(BackgroundPlaybackService.EXTRA_SPEED, -1f)
    private fun Intent.updateTime() = getLongExtra(BackgroundPlaybackService.EXTRA_UPDATE_TIME, Long.MIN_VALUE)

    @Test
    fun `only jumps reach the notification`() {
        val vm = newViewModel()
        updates()
        val at = System.currentTimeMillis() - 3_000L
        val song = WebVideoState(videoId = "posSongA001", url = "https://music.youtube.com/watch?v=posSongA001",
            title = "A song", channel = "Artist", durationSec = 231, lengthSec = 231, isPlaying = true,
            anchorMs = 0L, anchorAt = at, anchorRate = 1f)
        // Both clocks around the call (the service update is sent inside it).
        val elapsedBefore = SystemClock.elapsedRealtime()
        val wallBefore = System.currentTimeMillis()
        vm.onVideoState(song)
        val elapsedAfter = SystemClock.elapsedRealtime()
        val wallAfter = System.currentTimeMillis()
        settle()
        val first = updates()
        assertEquals(1, first.size)
        assertEquals(0L, first[0].position())
        assertEquals(1f, first[0].speed())
        assertEquals(231, first[0].getIntExtra("extra_duration", 0))
        // The page's moment 3 s ago, on Android's clock.
        val earliest = elapsedBefore - (wallAfter - at)
        val latest = elapsedAfter - (wallBefore - at)
        assertTrue("update time ${first[0].updateTime()} not in $earliest..$latest",
            first[0].updateTime() in (earliest - 50L)..(latest + 50L))

        // Steady playback: the 10 s steps and the first frame are reported, the anchor is the same.
        vm.onVideoState(song.copy(positionSec = 10, frameShown = true))
        vm.onVideoState(song.copy(positionSec = 20, frameShown = true))
        settle()
        assertEquals(0, updates().size)

        // A seek near the end.
        val sought = song.copy(positionSec = 200, frameShown = true, anchorMs = 208_000L, anchorAt = at + 2_000L)
        vm.onVideoState(sought)
        settle()
        val seek = updates()
        assertEquals(1, seek.size)
        assertEquals(208_000L, seek[0].position())

        // A speed change.
        val faster = sought.copy(anchorMs = 209_000L, anchorAt = at + 2_800L, anchorRate = 1.25f)
        vm.onVideoState(faster)
        settle()
        val rate = updates()
        assertEquals(1, rate.size)
        assertEquals(1.25f, rate[0].speed())

        // A pause: not moving.
        val paused = faster.copy(isPlaying = false, positionSec = 210, anchorMs = 210_400L, anchorAt = at + 2_900L, anchorRate = 0f)
        vm.onVideoState(paused)
        settle()
        val pause = updates()
        assertEquals(1, pause.size)
        assertFalse(pause[0].getBooleanExtra("extra_playing", true))
        assertEquals(210_400L, pause[0].position())
        assertEquals(0f, pause[0].speed())

        // The next song.
        val next = WebVideoState(videoId = "posSongB001", url = "https://music.youtube.com/watch?v=posSongB001",
            title = "B song", channel = "Artist", durationSec = 180, lengthSec = 180, isPlaying = true,
            anchorMs = 0L, anchorAt = at + 3_000L, anchorRate = 1f)
        vm.onVideoState(next)
        settle()
        val song2 = updates()
        assertEquals(1, song2.size)
        assertEquals("B song", song2[0].getStringExtra("extra_title"))
        assertEquals(0L, song2[0].position())
        assertEquals(1f, song2[0].speed())
    }

    @Test
    fun `page anchor is read from the state`() {
        val s = com.example.browser.BrowserController.parseState(org.json.JSONObject(
            """{"videoId":"abc","anchorMs":208123,"anchorAt":1798000000000,"anchorRate":1.25,"live":true}"""
        ))!!
        assertEquals(208_123L, s.anchorMs)
        assertEquals(1_798_000_000_000L, s.anchorAt)
        assertEquals(1.25f, s.anchorRate)
        assertTrue(s.isLive)
        // An older page script: no anchor.
        val old = com.example.browser.BrowserController.parseState(org.json.JSONObject("""{"videoId":"abc"}"""))!!
        assertEquals(-1L, old.anchorMs)
        assertEquals(0f, old.anchorRate)
        assertFalse(old.isLive)
    }

    @Test
    fun `live streams send no position`() {
        val vm = newViewModel()
        updates()
        val stream = WebVideoState(videoId = "posLive0001", url = "https://m.youtube.com/watch?v=posLive0001",
            title = "Live", channel = "Channel", durationSec = 7200, isPlaying = true, isLive = true,
            anchorMs = 7_000_000L, anchorAt = System.currentTimeMillis(), anchorRate = 1f)
        vm.onVideoState(stream)
        settle()
        val live = updates()
        assertEquals(1, live.size)
        assertEquals(-1L, live[0].position())
        assertEquals(0f, live[0].speed())
        assertEquals(0, live[0].getIntExtra("extra_duration", -1))

        // A stall and its end re-anchor the page, but the stream has no position: nothing to send.
        vm.onVideoState(stream.copy(anchorMs = 7_004_000L, anchorAt = System.currentTimeMillis(), anchorRate = 0f))
        vm.onVideoState(stream.copy(anchorMs = 7_004_100L, anchorAt = System.currentTimeMillis() + 1, anchorRate = 1f))
        settle()
        assertEquals(0, updates().size)
    }

    @Test
    fun `a song not loaded yet does not count`() {
        val vm = newViewModel()
        updates()
        // The page names the next song before its player holds it: no position (-1), playing.
        vm.onVideoState(WebVideoState(videoId = "posSongC001", url = "https://music.youtube.com/watch?v=posSongC001",
            title = "C song", channel = "Artist", durationSec = 231, lengthSec = 250, isPlaying = true,
            anchorMs = -1L, anchorAt = 0L, anchorRate = 0f))
        settle()
        val first = updates()
        assertEquals(1, first.size)
        assertEquals(250, first[0].getIntExtra("extra_duration", 0))
        assertEquals(-1L, first[0].position())
        assertEquals(0f, first[0].speed())
    }
}
