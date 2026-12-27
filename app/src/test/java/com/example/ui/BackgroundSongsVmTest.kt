package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.OfflineItemEntity
import com.example.data.UserPreferencesRepository
import com.example.data.WebVideoState
import com.example.offline.BackgroundBack
import com.example.offline.NetworkMonitor
import com.example.offline.QueueSong
import com.example.offline.UpNextCache
import com.example.testing.HangGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.time.Duration

/**
 * "Play saved songs in the background" in the ViewModel (BackgroundSongsRule): armed at the song
 * playing while hidden, the switch at its end to the saved songs of YouTube Music's queue, the
 * list topped up, and the way back to the page (app shown, next song not saved, Next tapped).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundSongsVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val plays = ArrayList<OfflinePlayRequest>()
    private val appends = ArrayList<List<OfflineItemEntity>>()
    private val opens = ArrayList<PlayerOpen>()

    private val ids = listOf("bgSong00001", "bgSong00002", "bgSong00003", "bgSong00004", "bgSong00005", "bgSong00006")
    private val list = "RDAMVMbgSong00001"

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        scope.cancel()
        viewModels.clear()
    }

    private fun newViewModel(enabled: Boolean = true): StreamShieldViewModel {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        vm.toggleBackgroundSavedSongs(enabled)
        settle({ vm.preferences.value.backgroundSavedSongs == enabled })
        // Offline: the up-next cache and SponsorBlock ask nothing over the network here (the
        // switch itself does not need a connection).
        vm.setOnline(false)
        scope.launch { vm.offlinePlayRequests.collect { plays += it } }
        scope.launch { vm.offlineAppendRequests.collect { appends += it } }
        scope.launch { vm.openUrlRequests.collect { opens += it } }
        return vm
    }

    private fun StreamShieldViewModel.setOnline(online: Boolean) {
        val field = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }
        val monitor = field.get(this) as NetworkMonitor
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(monitor, online)
    }

    private fun StreamShieldViewModel.upNext(): UpNextCache =
        StreamShieldViewModel::class.java.getDeclaredField("upNext").apply { isAccessible = true }.get(this) as UpNextCache

    private fun song(i: Int) = QueueSong(ids[i], "Song $i", "Artist", "UCartist", 200)

    /** The up-next cache holds songs [indices] (files in the app's cache). */
    private fun StreamShieldViewModel.save(vararg indices: Int) {
        // Not the cache's own folder, which the ViewModel empties at its start (on another thread).
        val dir = File(app.cacheDir, "bgsongs-test").apply { mkdirs() }
        indices.forEach { i ->
            val file = File(dir, "${ids[i]}.webm").apply { writeBytes(ByteArray(64)) }
            upNext().putForTests(song(i), file)
        }
    }

    private fun StreamShieldViewModel.queue() {
        val items = JSONArray()
        ids.forEachIndexed { i, id ->
            items.put(JSONObject().put("id", id).put("title", "Song $i").put("artist", "Artist").put("channelId", "UCartist").put("dur", 200))
        }
        onMusicUpcoming(JSONObject().put("list", list).put("items", items).toString())
        settle(maxMs = 50)
    }

    private fun page(i: Int, pos: Int, playing: Boolean, ended: Boolean = false) = WebVideoState(
        videoId = ids[i], url = "https://music.youtube.com/watch?v=${ids[i]}&list=$list", title = "Song $i",
        channel = "Artist", durationSec = 200, lengthSec = 200, positionSec = pos, isPlaying = playing, ended = ended
    )

    /** The app's player reports item [item] (as OfflinePlayerController does). */
    private fun StreamShieldViewModel.offline(item: OfflineItemEntity, pos: Int, playing: Boolean, ended: Boolean = false) {
        onOfflineState(WebVideoState.ofDownload(item, durationSec = 200, positionSec = pos, isPlaying = playing, ended = ended))
        settle(maxMs = 50)
    }

    /** Advances the clock (the hidden time and the one-second ticks). */
    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /** Song 1 plays on the page, the app has been hidden long enough: armed at song 1. */
    private fun armed(vm: StreamShieldViewModel) {
        vm.queue()
        vm.onVideoState(page(0, 150, playing = true))
        vm.setAppVisible(false)
        pass(16_000)
        assertEquals(ids[0], vm.pageEndHold.value)
    }

    @Test
    fun `hidden, the song's end hands over to the saved songs, the list grows, and showing the app goes back after the song`() {
        val vm = newViewModel()
        vm.save(1, 2)
        armed(vm)
        // Made ready ahead, paused: the next two songs of the queue.
        val ready = plays.last()
        assertFalse(ready.play)
        assertEquals(listOf(ids[1], ids[2]), ready.items.map { it.videoId })

        vm.onVideoState(page(0, 200, playing = false, ended = true))
        settle(maxMs = 50)
        assertEquals(PlaybackSource.OFFLINE, vm.playbackSource.value)
        assertEquals("", vm.pageEndHold.value)
        val start = plays.last()
        assertTrue(start.play)
        assertEquals(listOf(ids[1], ids[2]), start.items.map { it.videoId })
        assertTrue(vm.standingInForMusic)

        // Song 2 plays in the app's player: counted, listed as music in the history like a YouTube Music play.
        val item2 = start.items[0]
        vm.offline(item2, 0, playing = true)
        assertEquals(ids[1], vm.videoState.value.videoId)
        assertTrue(vm.videoState.value.isMusic)
        assertEquals(1, vm.backgroundSongsDiagnostics.value.played)

        // Song 4 saved meanwhile: added at the end of the list (2, 3, then 4).
        vm.save(3)
        settle(maxMs = 50)
        assertEquals(listOf(ids[3]), appends.lastOrNull()?.map { it.videoId })

        // Shown: the song finishes, then the page continues with the queue's next song (3), in the page.
        vm.setAppVisible(true)
        settle(maxMs = 50)
        assertTrue(vm.offlinePauseAtEnd.value)
        vm.offline(item2, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        val open = opens.last()
        assertTrue(open.url, open.url.startsWith("https://music.youtube.com/watch?v=${ids[2]}&list=$list"))
        assertEquals(ids[2], vm.videoState.value.videoId)
        assertEquals(BackgroundBack.APP_SHOWN.text, vm.backgroundSongsDiagnostics.value.back)
        assertTrue(vm.backgroundSongsDiagnostics.value.line { "12:00" }!!.startsWith("1 played, last switch 12:00 (app opened)"))
    }

    @Test
    fun `the list runs out hidden and the page continues with the first song not saved`() {
        val vm = newViewModel()
        vm.save(1)
        armed(vm)
        vm.onVideoState(page(0, 200, playing = false, ended = true))
        settle(maxMs = 50)
        val item2 = plays.last().items.single()
        vm.offline(item2, 0, playing = true)
        vm.offline(item2, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        assertTrue(opens.last().url.startsWith("https://music.youtube.com/watch?v=${ids[2]}&list="))
        assertEquals(BackgroundBack.NOT_SAVED.text, vm.backgroundSongsDiagnostics.value.back)
        assertFalse(vm.standingInForMusic)
    }

    @Test
    fun `Next goes to the next saved song while hidden, and to the page after the last one`() {
        val vm = newViewModel()
        vm.save(1, 2)
        armed(vm)
        vm.onVideoState(page(0, 200, playing = false, ended = true))
        settle(maxMs = 50)
        val items = plays.last().items
        vm.offline(items[0], 30, playing = true)
        // Song 3 follows on the list: the app's player takes Next.
        assertFalse(vm.returnToMusicOnTap(next = true, currentId = ids[1], positionMs = 30_000, durationMs = 200_000, ended = false))
        // Play is the app's player's own.
        assertFalse(vm.returnToMusicOnTap(next = false, currentId = ids[1], positionMs = 30_000, durationMs = 200_000, ended = false))
        vm.offline(items[1], 10, playing = true)
        // Nothing saved after song 3: YouTube Music's page continues with song 4.
        assertTrue(vm.returnToMusicOnTap(next = true, currentId = ids[2], positionMs = 10_000, durationMs = 200_000, ended = false))
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        assertTrue(opens.last().url.startsWith("https://music.youtube.com/watch?v=${ids[3]}&list="))
        assertEquals(BackgroundBack.NEXT_TAPPED.text, vm.backgroundSongsDiagnostics.value.back)
    }

    @Test
    fun `not armed while the setting is off`() {
        val off = newViewModel(enabled = false)
        off.save(1)
        off.queue()
        off.onVideoState(page(0, 150, playing = true))
        off.setAppVisible(false)
        pass(16_000)
        assertEquals("", off.pageEndHold.value)
    }

    @Test
    fun `not armed when the next song is not saved or the app shows again`() {
        val vm = newViewModel()
        vm.save(2)
        vm.queue()
        vm.onVideoState(page(0, 150, playing = true))
        vm.setAppVisible(false)
        pass(16_000)
        // Song 2 is not saved: the page plays on (strictly the queue's order).
        assertEquals("", vm.pageEndHold.value)
        vm.save(1)
        pass(1_000)
        assertEquals(ids[0], vm.pageEndHold.value)
        // Shown before the end: the page goes on by itself, nothing switches at the end.
        vm.setAppVisible(true)
        settle(maxMs = 50)
        assertEquals("", vm.pageEndHold.value)
        vm.onVideoState(page(0, 200, playing = false, ended = true))
        settle(maxMs = 50)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        assertEquals(0L, vm.backgroundSongsDiagnostics.value.switchAt)
    }

    @Test
    fun `the setting is off by default and in backups`() = runBlocking {
        val repo = UserPreferencesRepository(app)
        assertFalse(repo.preferencesFlow.first().backgroundSavedSongs)
        repo.setBackgroundSavedSongs(true)
        assertTrue(repo.toBackupJson(repo.preferencesFlow.first()).getBoolean("backgroundSavedSongs"))
        repo.restoreFromBackup(JSONObject().put("backgroundSavedSongs", false))
        assertFalse(repo.preferencesFlow.first().backgroundSavedSongs)
        repo.restoreFromBackup(JSONObject())
        assertFalse(repo.preferencesFlow.first().backgroundSavedSongs)
    }
}
