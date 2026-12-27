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
 * The switch to downloaded songs with YouTube Music's search page showing and the song in its
 * player bar (no id in the address): the reports shield.js sends there reach the switch
 * (`trackForFallback`, `fallbackTick`, `startFallback`). No download is on the phone, so a switch
 * shows as Diagnostics' "no downloaded songs to play" line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicStandInVmTest {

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
        return vm
    }

    private fun StreamShieldViewModel.setOnline(online: Boolean) {
        val field = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }
        val monitor = field.get(this) as NetworkMonitor
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(monitor, online)
    }

    private fun StreamShieldViewModel.switchedFrom(): String =
        StreamShieldViewModel::class.java.getDeclaredField("fallbackFromId").apply { isAccessible = true }.get(this) as String

    /** Runs the one-second ticks for [realMs] of wall time (the switch's waits use the wall clock). */
    private fun tick(vm: StreamShieldViewModel, realMs: Long, done: () -> Boolean = { false }) {
        val until = System.currentTimeMillis() + realMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            settle(maxMs = 50)
            if (done()) return
            Thread.sleep(150)
        }
    }

    private val search = "https://music.youtube.com/search?q=abba"

    private fun song(id: String, pos: Int, length: Int, playing: Boolean, ended: Boolean = false) = WebVideoState(
        videoId = id, url = search, title = "Song $id", channel = "Artist", durationSec = length, lengthSec = length,
        positionSec = pos, isPlaying = playing, ended = ended
    )

    @Test
    fun `ended song under a search page switches`() {
        val vm = newViewModel()
        vm.setOnline(true)
        vm.onVideoState(song("standCur001", 205, 215, playing = true))
        vm.onVideoState(song("standCur001", 215, 215, playing = false, ended = true))
        vm.setOnline(false)
        tick(vm, 6_000) { vm.fallbackDiagnostics.value.at != 0L }
        val d = vm.fallbackDiagnostics.value
        assertTrue(d.toString(), d.reason.startsWith("no connection when the song ended"))
        assertEquals("standCur001", vm.switchedFrom())
    }

    @Test
    fun `moved on without data under a search page switches from the next song`() {
        val vm = newViewModel()
        vm.setOnline(true)
        vm.onVideoState(song("standCur001", 205, 215, playing = true))
        vm.onVideoState(song("standCur001", 215, 215, playing = false, ended = true))
        // YouTube Music moved on: its player names the next song, at 0:00, no length.
        vm.onVideoState(song("standNext01", 0, 0, playing = false))
        vm.setOnline(false)
        tick(vm, 6_000) { vm.fallbackDiagnostics.value.at != 0L }
        val d = vm.fallbackDiagnostics.value
        assertTrue(d.toString(), d.reason.startsWith("no connection when the song ended"))
        // From the song that did not start: a download of it would play first, from 0:00.
        assertEquals("standNext01", vm.switchedFrom())
    }

    @Test
    fun `the reports sent before never switched`() {
        val vm = newViewModel()
        vm.setOnline(true)
        vm.onVideoState(song("standCur001", 205, 215, playing = true))
        // Before: blank at the song's end, then the last song at 0:00 with no length.
        vm.onVideoState(song("", 0, 0, playing = false, ended = true))
        vm.onVideoState(song("standCur001", 0, 0, playing = false))
        vm.setOnline(false)
        tick(vm, 3_500)
        assertEquals(0L, vm.fallbackDiagnostics.value.at)
        assertEquals("", vm.switchedFrom())
    }
}
