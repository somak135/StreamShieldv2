package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.UserPreferencesRepository
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.scrobble.ListenBrainz
import com.example.scrobble.ListenBrainzWorker
import com.example.widget.MusicWidget
import com.example.widget.MusicWidgetStore
import kotlinx.coroutines.runBlocking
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
 * The ViewModel's listening log feeds ListenBrainz (a song counted once, at half its length, with
 * the start time; videos never) and the music widget (songs only).
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobbleVmTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        ListenBrainz.resetForTest()
        ListenBrainzWorker.resetForTest()
        runBlocking {
            prefs.setHistoryPaused(false)
            prefs.setListenBrainzEnabled(true)
            prefs.setListenBrainzNowPlaying(false)
            // No SponsorBlock lookups for the made-up songs (nothing leaves the test).
            prefs.setSponsorSkipEnabled(false)
        }
        ListenBrainz.get(app).store.save("test-token", "tester")
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        runBlocking {
            prefs.setListenBrainzEnabled(false)
            prefs.setSponsorSkipEnabled(true)
        }
        ListenBrainz.get(app).queue.clear()
        ListenBrainz.resetForTest()
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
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

    /** Plays [state] from [from] to [to] s, paused at the end (each pause is written to the log). */
    private fun StreamShieldViewModel.play(state: WebVideoState, from: Int, to: Int) {
        onVideoState(state.copy(isPlaying = true, positionSec = from))
        onVideoState(state.copy(isPlaying = false, positionSec = to))
    }

    @Test
    fun `a song counts once at half`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && vm.preferences.value.listenBrainzEnabled })
        val queue = ListenBrainz.get(app).queue
        val song = WebVideoState(
            videoId = "songAAAAAA1", url = "https://music.youtube.com/watch?v=songAAAAAA1",
            title = "One More Time", channel = "Daft Punk - Topic", durationSec = 200, lengthSec = 200
        )
        val before = System.currentTimeMillis() / 1000
        vm.play(song, 0, 40)
        vm.play(song, 40, 80)
        settle(maxMs = 300)
        assertEquals(0, queue.count())   // 80 s of 200: not yet
        vm.play(song, 80, 101)
        settle({ queue.count() == 1 })
        val listen = queue.peek(5).single()
        assertEquals("Daft Punk", listen.artist)
        assertEquals("One More Time", listen.track)
        assertEquals(200, listen.durationSec)
        assertEquals("music.youtube.com", listen.service)
        // listened_at is when the play started, not when it counted.
        assertTrue(listen.listenedAt in before..(System.currentTimeMillis() / 1000))
        // Once per play.
        vm.play(song, 101, 140)
        settle(maxMs = 300)
        assertEquals(1, queue.count())

        // A music video in the normal player is not a song: never sent, and the widget keeps the song.
        val video = WebVideoState(
            videoId = "videoAAAAA1", url = "https://m.youtube.com/watch?v=videoAAAAA1",
            title = "Artist - Song (Official Video)", channel = "Label", category = "Music", durationSec = 200, lengthSec = 200
        )
        vm.play(video, 0, 40)
        vm.play(video, 40, 80)
        vm.play(video, 80, 120)
        settle(maxMs = 300)
        assertEquals(1, queue.count())
        val widget = MusicWidgetStore(app).read()
        assertEquals("songAAAAAA1", widget.videoId)
        assertEquals("Daft Punk", widget.artist)
        assertFalse(widget.playing)
        assertEquals("songAAAAAA1", MusicWidget.lastState(app).videoId)
    }

    @Test
    fun `nothing while off or skipped`() {
        runBlocking { prefs.setListenBrainzEnabled(false) }
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && !vm.preferences.value.listenBrainzEnabled })
        val queue = ListenBrainz.get(app).queue
        val song = WebVideoState(
            videoId = "songBBBBBB1", url = "https://music.youtube.com/watch?v=songBBBBBB1",
            title = "Song", channel = "Artist", durationSec = 200, lengthSec = 200
        )
        vm.play(song, 0, 40)
        vm.play(song, 40, 80)
        vm.play(song, 80, 120)
        settle(maxMs = 300)
        assertEquals(0, queue.count())
        // On, but the song is skipped through (a seek is not listening).
        runBlocking { prefs.setListenBrainzEnabled(true) }
        settle({ vm.preferences.value.listenBrainzEnabled })
        val next = song.copy(videoId = "songBBBBBB2", url = "https://music.youtube.com/watch?v=songBBBBBB2")
        vm.play(next, 0, 10)
        vm.play(next, 150, 190)
        settle(maxMs = 300)
        assertEquals(0, queue.count())
    }
}
