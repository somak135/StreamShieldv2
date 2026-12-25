package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.scrobble.ListenBrainz
import com.example.scrobble.ListenBrainzUi
import com.example.scrobble.ListenBrainzWorker
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.widget.MusicWidgetState
import com.example.widget.MusicWidgetStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * The music widget's Play after the app's player had gone (StreamShieldViewModel.playLastSong):
 * the Music tab before any song, a song on YouTube Music opened there, a downloaded song played
 * from the phone (the list read from the database at a cold start), or played where it is when
 * still loaded; and the ListenBrainz token check given a token with characters it cannot hold.
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetVmTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        ListenBrainz.resetForTest()
        ListenBrainzWorker.resetForTest()
        // No SponsorBlock lookups for the made-up songs (nothing leaves the test).
        runBlocking { prefs.setSponsorSkipEnabled(false) }
    }

    @After
    fun tearDown() {
        scope.cancel()
        stores.forEach { it.clear() }
        runBlocking { prefs.setSponsorSkipEnabled(true) }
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

    private fun download(videoId: String) = OfflineItemEntity(
        id = OfflineItemEntity.idFor(videoId, audioOnly = true), videoId = videoId, title = "Downloaded", channelId = "",
        channelName = "Artist", durationSec = 200, isMusic = true, audioOnly = true, targetHeight = 0, qualityLabel = "Audio",
        origin = OfflineOrigin.MANUAL.name, status = OfflineStatus.DONE.name, totalBytes = 1, downloadedBytes = 1,
        location = "/nowhere", mimeType = "audio/mp4", error = "", createdAt = 1L, completedAt = 1L, smartSection = "", smartRank = 0
    )

    @Test
    fun `widget Play plays the last song`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        val opened = Collections.synchronizedList(mutableListOf<String>())
        val offline = Collections.synchronizedList(mutableListOf<OfflinePlayRequest>())
        val commands = Collections.synchronizedList(mutableListOf<PlaybackCommand>())
        scope.launch { vm.openUrlRequests.collect { opened += it.url } }
        scope.launch { vm.offlinePlayRequests.collect { offline += it } }
        scope.launch { PlaybackCommands.flow.collect { commands += it } }

        // Nothing played yet: the Music tab.
        vm.playLastSong()
        settle(maxMs = 200)
        assertEquals(AppTab.MUSIC, vm.currentTab.value)
        assertTrue(opened.isEmpty() && offline.isEmpty())

        // A song on YouTube Music: opened there, as a tapped song.
        MusicWidgetStore(app).write(MusicWidgetState(videoId = "songCCCCCC1", title = "Song", artist = "Artist"))
        vm.selectTab(AppTab.HOME)
        vm.playLastSong()
        settle({ opened.isNotEmpty() })
        assertEquals(listOf("https://music.youtube.com/watch?v=songCCCCCC1"), opened.toList())
        assertEquals(AppTab.MUSIC, vm.currentTab.value)

        // A downloaded song still on the phone: played from it, the list read from the database.
        val item = download("songDDDDDD1")
        runBlocking { StreamShieldDatabase.getInstance(app).offlineDao().upsertItem(item) }
        MusicWidgetStore(app).write(MusicWidgetState(videoId = item.videoId, title = "Downloaded", artist = "Artist", offlineId = item.id))
        vm.playLastSong()
        settle({ offline.isNotEmpty() })
        val request = offline.single()
        assertEquals(item.id, request.items[request.index].id)
        assertEquals(PlaybackSource.OFFLINE, vm.playbackSource.value)
        assertEquals(1, opened.size)

        // Still loaded (the app was only in the background): played where it is.
        vm.onOfflineState(
            WebVideoState(
                videoId = item.videoId, url = "offline:" + item.id, title = "Downloaded", channel = "Artist",
                category = "Music", durationSec = 200, lengthSec = 200
            )
        )
        commands.clear()
        vm.playLastSong()
        settle({ commands.isNotEmpty() }, maxMs = 1_000)
        assertEquals(listOf(PlaybackCommand.PLAY), commands.toList())
        assertTrue(vm.offlineExpanded.value)
        assertEquals(1, offline.size)

        // The download is gone: the song on YouTube Music.
        MusicWidgetStore(app).write(MusicWidgetState(videoId = "songEEEEEE1", title = "Song", artist = "Artist", offlineId = "songEEEEEE1:a"))
        vm.playLastSong()
        settle({ opened.size == 2 })
        assertEquals("https://music.youtube.com/watch?v=songEEEEEE1", opened.last())
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        assertEquals(1, offline.size)
    }

    @Test
    fun `odd token is unknown`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        var ui = ListenBrainzUi()
        scope.launch { vm.listenBrainzUi.collect { ui = it } }
        // A character a token cannot hold (OkHttp throws on it in a header): no request, no crash.
        vm.checkListenBrainzToken("0f1e2d3c-tokén")
        settle({ ui.status == ListenBrainzUi.UNKNOWN_TOKEN }, maxMs = 2_000)
        assertEquals(ListenBrainzUi.UNKNOWN_TOKEN, ui.status)
        assertEquals("", ListenBrainz.get(app).store.token)
        // Only invisible characters: nothing left to check.
        vm.checkListenBrainzToken("\u200b")
        settle({ ui.status == ListenBrainzUi.UNKNOWN_TOKEN }, maxMs = 500)
        assertEquals(ListenBrainzUi.UNKNOWN_TOKEN, ui.status)
    }
}
