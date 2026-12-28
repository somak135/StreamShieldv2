package com.example.offline

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.testing.HangGuard
import com.example.ui.OfflinePlayRequest
import com.example.ui.StreamShieldViewModel
import com.example.ui.TestViewModels
import com.example.ui.settle
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File

/**
 * Volume levelling in the app's player ([OfflinePlayerController.applyVolume]): a saved song's
 * loudness is looked up when the song starts, so a value the cache learns after the song joined
 * the list (its own IOS request ends after the song is playable) is still used, and the user's
 * own downloads play at 1.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedSongVolumeTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()
    private var activity: ActivityController<ComponentActivity>? = null
    private var controller: OfflinePlayerController? = null

    private val ids = listOf("volSong0001", "volSong0002", "volSong0003")

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        controller?.release()
        activity?.pause()?.stop()?.destroy()
        viewModels.clear()
    }

    private fun StreamShieldViewModel.upNext(): UpNextCache =
        StreamShieldViewModel::class.java.getDeclaredField("upNext").apply { isAccessible = true }.get(this) as UpNextCache

    /** Offline: the up-next cache asks nothing over the network here. */
    private fun StreamShieldViewModel.setOffline() {
        val monitor = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }.get(this) as NetworkMonitor
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(monitor, false)
    }

    @Suppress("UNCHECKED_CAST")
    private fun StreamShieldViewModel.requestPlay(request: OfflinePlayRequest) {
        val flow = StreamShieldViewModel::class.java.getDeclaredField("_offlinePlayRequests")
            .apply { isAccessible = true }.get(this) as MutableSharedFlow<OfflinePlayRequest>
        check(flow.tryEmit(request))
    }

    private fun file(i: Int): File {
        // Not the cache's own folder, which the ViewModel empties at its start (on another thread).
        val dir = File(app.cacheDir, "volume-test").apply { mkdirs() }
        return File(dir, "${ids[i]}.webm").apply { writeBytes(ByteArray(64)) }
    }

    private fun song(i: Int) = QueueSong(ids[i], "Song $i", "Artist", "UCartist", 200)

    @Test
    fun `a loudness learned after the song joined the list is used`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        vm.setOffline()
        val cache = vm.upNext()
        val files = (0..2).map { file(it) }
        // Song 0 is known at 6 dB above the target; song 1's loudness is not known yet when the
        // list is made.
        cache.putForTests(song(0), files[0], loudnessDb = 6.0)
        cache.putForTests(song(1), files[1])
        val items = (0..1).map { assertNotNull(cache.item(ids[it])); cache.item(ids[it])!! }
        // A download of the user's own of song 0, which the cache also holds (levelled at 6 dB):
        // only the origin keeps it at volume 1.
        val own = items[0].copy(id = "own-1", origin = com.example.data.OfflineOrigin.MANUAL.name, location = files[2].absolutePath)
        assertNotNull(cache.levelling(own.videoId))

        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val player = OfflinePlayerController(activity!!.get(), vm).also { controller = it }.player
        settle(maxMs = 100)
        // Made ready, not played (the page is the player here, so a file that cannot be read is
        // not skipped).
        vm.requestPlay(OfflinePlayRequest(items + own, 0, play = false))
        settle({ player.mediaItemCount == 3 })
        assertEquals(3, player.mediaItemCount)
        assertEquals(SongLoudness.volumeFor(6.0), player.volume, 0.0001f)

        // The cache's own request answers now, with song 1 already on the list.
        cache.putForTests(song(1), files[1], loudnessDb = 3.0)
        player.seekTo(1, 0L)
        settle({ player.volume == SongLoudness.volumeFor(3.0) }, maxMs = 2_000)
        assertEquals(SongLoudness.volumeFor(3.0), player.volume, 0.0001f)

        // The user's own download plays at 1, though the cache holds the same song levelled.
        player.seekTo(2, 0L)
        settle({ player.volume == 1f }, maxMs = 2_000)
        assertEquals(1f, player.volume, 0.0001f)
    }

    @Test
    fun `own downloaded songs are levelled, videos never, the switch acts at once`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        vm.setOffline()
        val cache = vm.upNext()
        val files = (0..2).map { file(it) }
        cache.putForTests(song(0), files[0], loudnessDb = 6.0)
        val saved = cache.item(ids[0])!!
        // A downloaded song of the user's own, 4 dB above YouTube Music's target, and a video
        // download with a value (none is ever kept for one): only the song is levelled.
        val own = saved.copy(
            id = com.example.data.OfflineItemEntity.idFor(ids[1], true), videoId = ids[1],
            origin = com.example.data.OfflineOrigin.MANUAL.name, location = files[1].absolutePath, mimeType = "audio/ogg"
        )
        val video = own.copy(id = com.example.data.OfflineItemEntity.idFor(ids[2], false), videoId = ids[2], audioOnly = false, location = files[2].absolutePath)
        val store = DownloadLoudness(app)
        store.keep(own.id, SongLoudness.MUSIC_TARGET_LKFS + 4.0)
        store.keep(video.id, SongLoudness.MUSIC_TARGET_LKFS + 8.0)

        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val player = OfflinePlayerController(activity!!.get(), vm).also { controller = it }.player
        settle(maxMs = 100)
        vm.requestPlay(OfflinePlayRequest(listOf(saved, own, video), 1, play = false))
        settle({ player.mediaItemCount == 3 })
        assertEquals(SongLoudness.volumeFor(4.0), player.volume, 0.0001f)
        player.seekTo(2, 0L)
        settle({ player.volume == 1f }, maxMs = 2_000)
        assertEquals(1f, player.volume, 0.0001f)
        player.seekTo(1, 0L)
        settle({ player.volume == SongLoudness.volumeFor(4.0) }, maxMs = 2_000)

        // Off: the song playing goes to 1 at once, and so does a saved song.
        vm.toggleVolumeLevelling(false)
        settle({ player.volume == 1f }, maxMs = 2_000)
        assertEquals(1f, player.volume, 0.0001f)
        player.seekTo(0, 0L)
        settle(maxMs = 200)
        assertEquals(1f, player.volume, 0.0001f)
        // On again: at once too.
        vm.toggleVolumeLevelling(true)
        settle({ player.volume == SongLoudness.volumeFor(6.0) }, maxMs = 2_000)
        assertEquals(SongLoudness.volumeFor(6.0), player.volume, 0.0001f)
    }
}
