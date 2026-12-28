package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.service.BackgroundPlaybackService
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.testing.HangGuard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The playback service's "playing" holds and the user's pause, with the app hidden: a pause in a
 * video's last seconds starts no autoplay gap (the re-sync at the pause once reset the gap from
 * the state before the pause, which still said "playing"), and the native player's hand-over
 * hold re-syncs the service when it runs out, as the other holds do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceHoldVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        viewModels.clear()
    }

    /** What the playback service was told since the last call: playing (true) or paused, in order. */
    private fun serviceUpdates(): List<Boolean> {
        val out = ArrayList<Boolean>()
        while (true) {
            val next = shadowOf(app).nextStartedService ?: break
            if (next.component?.className == BackgroundPlaybackService::class.java.name && next.action == BackgroundPlaybackService.ACTION_UPDATE) {
                out.add(next.getBooleanExtra(BackgroundPlaybackService.EXTRA_PLAYING, false))
            }
        }
        return out
    }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /** A video of 300 s at [pos]. */
    private fun page(pos: Int, playing: Boolean, userPaused: Boolean = false) = WebVideoState(
        videoId = "holdVideo01", url = "https://m.youtube.com/watch?v=holdVideo01", title = "A video",
        channel = "A channel", durationSec = 300, lengthSec = 300, positionSec = pos,
        isPlaying = playing, pageUserPaused = userPaused
    )

    /** Hidden, the video playing at [pos]: the service told "playing". */
    private fun playingHidden(pos: Int): StreamShieldViewModel {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        vm.setAppVisible(false)
        settle(maxMs = 50)
        vm.onVideoState(page(pos, playing = true))
        settle(maxMs = 50)
        assertEquals(listOf(true), serviceUpdates())
        return vm
    }

    @Test
    fun `a pause in the last seconds starts no autoplay gap`() {
        val vm = playingHidden(298)
        // The lock screen's Pause, then the page's paused report 1 s before the end.
        PlaybackCommands.send(PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        vm.onVideoState(page(299, playing = false, userPaused = true))
        settle(maxMs = 50)
        // A pause at once, not 30 s of "playing" (foreground and wake lock) waiting for a next video.
        assertEquals(listOf(false), serviceUpdates())
        pass(31_000)
        assertEquals(emptyList<Boolean>(), serviceUpdates())
        assertEquals("", vm.autoplayDiagnostics.value.gapResult)
    }

    @Test
    fun `the user's own pause near the end starts no gap`() {
        val vm = playingHidden(298)
        // The page reports the user's pause (no command reached the app first).
        vm.onVideoState(page(299, playing = false, userPaused = true))
        settle(maxMs = 50)
        assertEquals(listOf(false), serviceUpdates())
        pass(31_000)
        assertEquals("", vm.autoplayDiagnostics.value.gapResult)
    }

    @Test
    fun `a pause during a hold does not end the autoplay gap`() {
        val vm = playingHidden(298)
        // A hold is on (the native player handed over), so the pause re-syncs the service, from
        // the state before the page's paused report (still "playing").
        vm.holdForPlayerSwitch()
        PlaybackCommands.send(PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        // The paused report does not say it was the user's (the native player's own pause).
        vm.onVideoState(page(299, playing = false))
        settle(maxMs = 50)
        // The gap stays over (the user paused): a pause, no new 30 s hold.
        assertEquals(listOf(false), serviceUpdates())
        pass(31_000)
        assertEquals("", vm.autoplayDiagnostics.value.gapResult)
    }

    @Test
    fun `the native hand-over hold runs out`() {
        val vm = playingHidden(100)
        vm.holdForPlayerSwitch()
        // The page's player has the video but does not play it (an error, a stalled load), and
        // then reports nothing more: "playing" for the hold's 20 s only.
        vm.onVideoState(page(100, playing = false))
        settle(maxMs = 50)
        assertEquals(emptyList<Boolean>(), serviceUpdates().filter { !it })
        pass(21_000)
        assertEquals(false, serviceUpdates().lastOrNull())
    }
}
