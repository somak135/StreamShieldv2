package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.offline.NetworkMonitor
import com.example.testing.HangGuard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Lower idle drain (idea 4) in the ViewModel: the player page rests after 2 minutes paused by the
 * user in the background (PageRestRule), never during the autoplay gap, in PiP, in front or after
 * a pause the user did not ask for; and the one-second loop runs only while something needs it
 * (TickNeedRule), with the sleep timer and the downloads stand-in's switch still on time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IdleDrainVmTest {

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

    private fun newViewModel(): StreamShieldViewModel {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        settle(maxMs = 50)
        return vm
    }

    /** Moves the main looper's clock by [ms] (delays, elapsed realtime), in half seconds. */
    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /** A video of 300 s at [pos]. */
    private fun video(pos: Int, playing: Boolean, userPaused: Boolean = false, ended: Boolean = false) = WebVideoState(
        videoId = "idleVideo01", url = "https://m.youtube.com/watch?v=idleVideo01", title = "A video",
        channel = "A channel", durationSec = 300, lengthSec = 300, positionSec = pos,
        isPlaying = playing, pageUserPaused = userPaused, ended = ended
    )

    /** Hidden, the video played and was paused by the user at 1:40. */
    private fun pausedHidden(vm: StreamShieldViewModel = newViewModel()): StreamShieldViewModel {
        vm.setAppVisible(false)
        settle(maxMs = 50)
        vm.onVideoState(video(100, playing = true))
        settle(maxMs = 50)
        vm.onVideoState(video(100, playing = false, userPaused = true))
        settle(maxMs = 50)
        return vm
    }

    @Test
    fun `paused in the background rests after 2 min`() {
        val vm = pausedHidden()
        pass(119_000)
        assertFalse(vm.playerPageResting.value)
        pass(2_000)
        assertTrue(vm.playerPageResting.value)
        assertTrue(vm.idleDiagnostics.value.resting)
        assertEquals(1, vm.idleDiagnostics.value.rests)
        // Shown again: awake at once.
        vm.setAppVisible(true)
        settle(maxMs = 50)
        assertFalse(vm.playerPageResting.value)
    }

    @Test
    fun `a wake restarts the 2 minutes`() {
        val vm = pausedHidden()
        pass(121_000)
        assertTrue(vm.playerPageResting.value)
        vm.wakePlayerPage()
        assertFalse(vm.playerPageResting.value)
        // The play did not happen (still paused): the next report starts the 2 minutes again.
        vm.onVideoState(video(101, playing = false, userPaused = true))
        settle(maxMs = 50)
        pass(60_000)
        assertFalse(vm.playerPageResting.value)
        pass(61_000)
        assertTrue(vm.playerPageResting.value)
        assertEquals(2, vm.idleDiagnostics.value.rests)
    }

    /** Review of idea 4, nit 3: a wake whose play never reports does not keep the page awake for good. */
    @Test
    fun `a wake without a report rests again`() {
        val vm = pausedHidden()
        pass(121_000)
        assertTrue(vm.playerPageResting.value)
        vm.wakePlayerPage()
        assertFalse(vm.playerPageResting.value)
        pass(121_000)
        assertTrue("2 minutes after the wake", vm.playerPageResting.value)
    }

    /** Review of idea 4, nit 4: with background play off the page was not kept alive: no rest counted. */
    @Test
    fun `no rest counted without background play`() {
        val vm = newViewModel()
        vm.toggleBackgroundPlay(false)
        settle({ !vm.preferences.value.backgroundPlayEnabled })
        pausedHidden(vm)
        pass(121_000)
        assertEquals(0, vm.idleDiagnostics.value.rests)
        assertFalse(vm.idleDiagnostics.value.resting)
    }

    @Test
    fun `playing again before 2 min never rests`() {
        val vm = pausedHidden()
        pass(90_000)
        vm.onVideoState(video(100, playing = true))
        settle(maxMs = 50)
        pass(60_000)
        assertFalse(vm.playerPageResting.value)
        assertEquals(0, vm.idleDiagnostics.value.rests)
    }

    @Test
    fun `a pause not by the user never rests`() {
        val vm = newViewModel()
        vm.setAppVisible(false)
        settle(maxMs = 50)
        vm.onVideoState(video(100, playing = true))
        settle(maxMs = 50)
        // A call took the sound: paused, not by the user; it may resume by itself.
        vm.onVideoState(video(100, playing = false))
        settle(maxMs = 50)
        pass(180_000)
        assertFalse(vm.playerPageResting.value)
    }

    @Test
    fun `in PiP or in front it never rests`() {
        val vm = newViewModel()
        vm.setPipMode(true)
        pausedHidden(vm)
        pass(180_000)
        assertFalse("PiP", vm.playerPageResting.value)

        val shown = newViewModel()
        shown.onVideoState(video(100, playing = true))
        shown.onVideoState(video(100, playing = false, userPaused = true))
        settle(maxMs = 50)
        pass(180_000)
        assertFalse("in front", shown.playerPageResting.value)
    }

    @Test
    fun `the autoplay gap is not a pause`() {
        val vm = newViewModel()
        vm.setAppVisible(false)
        settle(maxMs = 50)
        vm.onVideoState(video(298, playing = true))
        settle(maxMs = 50)
        // The video ended in the background: "playing" for up to 30 s while the next one comes.
        vm.onVideoState(video(300, playing = false, ended = true))
        settle(maxMs = 50)
        pass(29_000)
        assertFalse(vm.playerPageResting.value)
        // Nothing came: the gap ends at 30 s, and the 2 minutes count from there.
        pass(2_000)
        pass(115_000)
        assertFalse(vm.playerPageResting.value)
        pass(6_000)
        assertTrue(vm.playerPageResting.value)
    }

    /** "Still watching?" off (on by default: then anything playing runs the loop). */
    private fun noStillWatching(vm: StreamShieldViewModel) {
        vm.setStillWatchingMinutes(0)
        settle({ vm.preferences.value.stillWatchingMinutes == 0 })
        settle(maxMs = 50)
    }

    @Test
    fun `the loop does not run while idle`() {
        val vm = newViewModel()
        settle(maxMs = 100)
        noStillWatching(vm)
        pass(3_000)
        assertFalse(vm.tickerRunningForTests())
        // A video playing, "Still watching?" off: nothing needs it either.
        vm.onVideoState(video(100, playing = true))
        settle(maxMs = 50)
        pass(2_000)
        assertFalse(vm.tickerRunningForTests())
        assertFalse(vm.idleDiagnostics.value.tickerRunning)
    }

    @Test
    fun `the sleep timer fires on time and the loop stops`() {
        val vm = newViewModel()
        noStillWatching(vm)
        assertFalse(vm.tickerRunningForTests())
        vm.setSleepTimer(1)
        settle(maxMs = 50)
        assertTrue(vm.tickerRunningForTests())
        assertEquals("1 min", vm.sleepLabel.value)
        pass(59_000)
        assertEquals("1 min", vm.sleepLabel.value)
        pass(1_500)
        // Paused within a second of its time, and nothing needs the loop any more.
        assertEquals("", vm.sleepLabel.value)
        pass(2_000)
        assertFalse(vm.tickerRunningForTests())
    }

    @Test
    fun `still watching runs the loop only while playing`() {
        val vm = newViewModel()
        vm.setStillWatchingMinutes(15)
        settle({ vm.preferences.value.stillWatchingMinutes == 15 })
        assertFalse(vm.tickerRunningForTests())
        vm.onVideoState(video(100, playing = true))
        settle(maxMs = 50)
        assertTrue(vm.tickerRunningForTests())
        vm.onVideoState(video(100, playing = false, userPaused = true))
        settle(maxMs = 50)
        pass(2_000)
        assertFalse(vm.tickerRunningForTests())
    }

    private fun StreamShieldViewModel.setOnline(online: Boolean) {
        val field = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }
        val monitor = field.get(this) as NetworkMonitor
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(monitor, online)
    }

    private fun song(pos: Int, playing: Boolean, ended: Boolean = false, userPaused: Boolean = false) = WebVideoState(
        videoId = "idleSong001", url = "https://music.youtube.com/watch?v=idleSong001", title = "A song",
        channel = "An artist", durationSec = 215, lengthSec = 215, positionSec = pos, isPlaying = playing,
        ended = ended, pageUserPaused = userPaused
    )

    @Test
    fun `a song runs the loop and the stand-in switch is on time`() {
        val vm = newViewModel()
        vm.setOnline(true)
        assertFalse(vm.tickerRunningForTests())
        vm.onVideoState(song(205, playing = true))
        settle(maxMs = 50)
        assertTrue("YouTube Music plays", vm.tickerRunningForTests())
        vm.onVideoState(song(215, playing = false, ended = true))
        vm.setOnline(false)
        // FallbackRule: 1.5 s after the end with no connection (the waits use the wall clock).
        val until = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < until && vm.fallbackDiagnostics.value.at == 0L) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            settle(maxMs = 50)
            Thread.sleep(150)
        }
        val d = vm.fallbackDiagnostics.value
        assertTrue(d.toString(), d.reason.startsWith("no connection when the song ended"))
    }

    private fun setField(vm: StreamShieldViewModel, name: String, value: Long) =
        StreamShieldViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }.setLong(vm, value)

    /**
     * Review of idea 4, weak test: the stand-in's wait for a start keeps the loop running by
     * itself, past the up-next window. The loop is stopped first; the way back to YouTube Music
     * (continueOnPage) starts it; with its window made to have passed, only the wait keeps it, and
     * the switch still comes when the song has not started for 10 s.
     */
    @Test
    fun `the stand-in's wait alone keeps the loop`() {
        val vm = newViewModel()
        vm.setOnline(true)
        vm.onVideoState(song(100, playing = true))
        settle(maxMs = 50)
        vm.onVideoState(song(100, playing = false, userPaused = true))
        settle(maxMs = 50)
        setField(vm, "lastWebPlayingAt", System.currentTimeMillis() - 80_000L)
        pass(2_000)
        assertFalse("stopped first", vm.tickerRunningForTests())
        val next = WebVideoState(
            videoId = "idleSong002", url = "https://music.youtube.com/watch?v=idleSong002", title = "Next",
            channel = "An artist", durationSec = 200, lengthSec = 200
        )
        StreamShieldViewModel::class.java.getDeclaredMethod(
            "continueOnPage", String::class.java, WebVideoState::class.java, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Long::class.javaPrimitiveType
        ).apply { isAccessible = true }.invoke(vm, next.url, next, false, false, 15_000L)
        settle(maxMs = 50)
        assertTrue("started by the way back", vm.tickerRunningForTests())
        // The up-next window as if long gone: only the wait for the start is left.
        setField(vm, "lastWebPlayingAt", System.currentTimeMillis() - 80_000L)
        pass(3_000)
        assertTrue("the wait keeps it", vm.tickerRunningForTests())
        assertEquals(0L, vm.fallbackDiagnostics.value.at)
        // 10 s without a start (FallbackRule's wall clock): the switch is tried at the next tick.
        setField(vm, "notPlayingSince", System.currentTimeMillis() - 11_000L)
        val until = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < until && vm.fallbackDiagnostics.value.at == 0L) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            settle(maxMs = 50)
            Thread.sleep(100)
        }
        assertTrue(vm.fallbackDiagnostics.value.toString(), vm.fallbackDiagnostics.value.at > 0L)
    }

    @Test
    fun `a paused song stops the loop after the up-next window`() {
        val vm = newViewModel()
        vm.onVideoState(song(100, playing = true))
        settle(maxMs = 50)
        assertTrue(vm.tickerRunningForTests())
        vm.onVideoState(song(100, playing = false, userPaused = true))
        settle(maxMs = 50)
        pass(2_000)
        // Within the up-next window (the cache is told to stop 60 s after the music stopped).
        assertTrue(vm.tickerRunningForTests())
        // The window uses the wall clock: the last play as if 80 s ago.
        StreamShieldViewModel::class.java.getDeclaredField("lastWebPlayingAt").apply { isAccessible = true }
            .setLong(vm, System.currentTimeMillis() - 80_000L)
        pass(2_000)
        assertFalse(vm.tickerRunningForTests())
        // Playing again starts it at once.
        vm.onVideoState(song(101, playing = true))
        settle(maxMs = 50)
        assertTrue(vm.tickerRunningForTests())
    }

    /**
     * Idea 4 test, item 4: after a background saved-songs (or stand-in) run, closing the downloads
     * mini-player left the session on (only a web session was ended), so the one-second loop ran
     * for good with nothing playing. Closing it ends that session, and the loop stops.
     */
    @Test
    fun `closing the saved songs mini-player stops the loop`() {
        val vm = newViewModel()
        vm.setOnline(false)
        vm.setAppVisible(false)
        settle(maxMs = 50)
        fun flag(name: String, value: Boolean) =
            StreamShieldViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }.setBoolean(vm, value)
        // As startBackgroundSongs leaves it: saved songs in the downloads player.
        flag("fallbackActive", true)
        flag("fallbackBackground", true)
        @Suppress("UNCHECKED_CAST")
        (StreamShieldViewModel::class.java.getDeclaredField("_playbackSource").apply { isAccessible = true }.get(vm)
            as kotlinx.coroutines.flow.MutableStateFlow<PlaybackSource>).value = PlaybackSource.OFFLINE
        StreamShieldViewModel::class.java.getDeclaredMethod("ensureTicker").apply { isAccessible = true }.invoke(vm)
        settle(maxMs = 50)
        pass(3_000)
        assertTrue("the saved songs session keeps it", vm.tickerRunningForTests())

        // The mini-player's close: a pause, then the dismissal (MainActivity).
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        vm.dismissMiniPlayer()
        settle(maxMs = 50)
        pass(2_000)
        assertFalse("the session ended", vm.standingInForMusic)
        assertFalse("the loop stopped", vm.tickerRunningForTests())
    }
}
