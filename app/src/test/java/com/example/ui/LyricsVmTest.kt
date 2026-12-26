package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.UserPreferencesRepository
import com.example.data.WebVideoState
import com.example.lyrics.FakeLyricsHttp
import com.example.lyrics.HttpAnswer
import com.example.lyrics.LyricsCache
import com.example.lyrics.LyricsFinder
import com.example.lyrics.LyricsService
import com.example.lyrics.LyricsStatus
import com.example.lyrics.PageLyricTimes
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Synced lyrics in the ViewModel: off, the Lyrics button does nothing and nothing is asked; on,
 * the sheet looks the song up, hands the page its line times and takes the page's line; turning
 * the setting off closes it. (Short test name: Robolectric names its temp folder after it, and
 * Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)
    private val instanceField = LyricsService::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var savedService: Any? = null
    private val http = FakeLyricsHttp()
    private val song = WebVideoState(
        videoId = "FXovf5dsRTw", url = "https://music.youtube.com/watch?v=FXovf5dsRTw", title = "Despacito",
        channel = "Luis Fonsi", lengthSec = 229, durationSec = 229, isPlaying = true
    )

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        savedService = instanceField.get(null)
        val dir = File(app.cacheDir, "lyrics-test").apply { deleteRecursively() }
        instanceField.set(null, LyricsService(LyricsCache(dir), LyricsFinder(http, "StreamShield/test (x)", { "1.0" }, sleep = {}), online = { true }))
        http.lrclibGet = HttpAnswer(
            200,
            """{"trackName":"Despacito","artistName":"Luis Fonsi","duration":229,"instrumental":false,"plainLyrics":"A","syncedLyrics":"[00:06.54] A\n[00:08.74] B"}"""
        )
        runBlocking { prefs.setSyncedLyrics(true) }
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        instanceField.set(null, savedService)
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
        runBlocking { prefs.setSyncedLyrics(true) }
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun `off asks nothing`() {
        runBlocking { prefs.setSyncedLyrics(false) }
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && !vm.preferences.value.syncedLyrics })
        vm.onVideoState(song)
        vm.openLyrics()
        settle(maxMs = 300)
        assertFalse(vm.lyricsOpen.value)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun `on looks up`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && vm.preferences.value.syncedLyrics })
        vm.onVideoState(song)
        settle(maxMs = 200)
        assertTrue("nothing is asked before the sheet opens", http.calls.isEmpty())
        vm.openLyrics()
        settle({ vm.lyrics.value.status == LyricsStatus.FOUND })
        assertEquals(1, http.calls.size)
        assertTrue(vm.lyricsOpen.value)
        settle({ vm.lyricPageTimes.value != null })
        assertEquals(PageLyricTimes("FXovf5dsRTw", "[6540,8740]"), vm.lyricPageTimes.value)
        vm.onLyricLine("FXovf5dsRTw", 1)
        assertEquals(1, vm.lyricLine.value)

        vm.toggleSyncedLyrics(false)
        settle({ !vm.lyricsOpen.value })
        assertFalse(vm.lyricsOpen.value)
        settle({ vm.lyricPageTimes.value == null })
        assertNull(vm.lyricPageTimes.value)
    }
}
