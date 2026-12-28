package com.example.offline

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.OfflineItemEntity
import com.example.data.WebVideoState
import com.example.engine.SponsorSegment
import com.example.testing.HangGuard
import com.example.ui.OfflinePlayRequest
import com.example.ui.PlaybackSource
import com.example.ui.StreamShieldViewModel
import com.example.ui.TestViewModels
import com.example.ui.settle
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

/**
 * The app's player ([OfflinePlayerController], a real ExoPlayer under Robolectric, as
 * SavedSongVolumeTest) in the paths "Play saved songs in the background" depends on: a list made
 * ready ahead starts in place at the switch, songs saved later join its end in order, an empty
 * request lets a made-ready list go only while nothing plays, a file that cannot be played is
 * left to the page while the page is the player (and sends the page to that song in the
 * background mode), and SponsorBlock's non-music parts are skipped only once playing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflinePlayerPathsTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()
    private var activity: ActivityController<ComponentActivity>? = null
    private var controller: OfflinePlayerController? = null

    private val ids = listOf("pathSong001", "pathSong002", "pathSong003", "pathSong004", "pathSong005")
    private val list = "RDAMVMpathSong001"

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

    // ---- the ViewModel's side --------------------------------------------------------------

    private fun StreamShieldViewModel.field(name: String) =
        StreamShieldViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun StreamShieldViewModel.upNext(): UpNextCache = field("upNext").get(this) as UpNextCache

    /** Offline: the up-next cache and SponsorBlock ask nothing over the network here. */
    private fun StreamShieldViewModel.setOffline() {
        val monitor = field("network").get(this) as NetworkMonitor
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(monitor, false)
    }

    @Suppress("UNCHECKED_CAST")
    private fun StreamShieldViewModel.requestPlay(request: OfflinePlayRequest) =
        check((field("_offlinePlayRequests").get(this) as MutableSharedFlow<OfflinePlayRequest>).tryEmit(request))

    @Suppress("UNCHECKED_CAST")
    private fun StreamShieldViewModel.requestAppend(items: List<OfflineItemEntity>) =
        check((field("_offlineAppendRequests").get(this) as MutableSharedFlow<List<OfflineItemEntity>>).tryEmit(items))

    @Suppress("UNCHECKED_CAST")
    private fun StreamShieldViewModel.setSkips(parts: Map<String, List<SponsorSegment>>) {
        (field("_offlineSkips").get(this) as MutableStateFlow<Map<String, List<SponsorSegment>>>).value = parts
    }

    /** A WAV file of [seconds] of silence (ExoPlayer plays it without a codec). */
    private fun wav(i: Int, seconds: Int = 10): File {
        // Not the cache's own folder, which the ViewModel empties at its start (on another thread).
        val dir = File(app.cacheDir, "paths-test").apply { mkdirs() }
        val rate = 8_000
        val data = rate * seconds * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        return File(dir, "${ids[i]}.wav").apply { writeBytes(b.array()) }
    }

    /** A file that cannot be played. */
    private fun broken(i: Int): File =
        File(File(app.cacheDir, "paths-test").apply { mkdirs() }, "${ids[i]}.webm").apply { writeBytes(ByteArray(64)) }

    private fun song(i: Int) = QueueSong(ids[i], "Song $i", "Artist", "UCartist", 200)

    /** The up-next cache holds song [i] as [file]; the item the app's player gets. */
    private fun StreamShieldViewModel.save(i: Int, file: File = wav(i)): OfflineItemEntity {
        upNext().putForTests(song(i), file, mimeType = "audio/wav")
        return assertNotNullItem(upNext().item(ids[i]))
    }

    private fun assertNotNullItem(item: OfflineItemEntity?): OfflineItemEntity {
        assertNotNull(item)
        return item!!
    }

    private fun newViewModel(backgroundSongs: Boolean = false): StreamShieldViewModel {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        if (backgroundSongs) {
            vm.toggleBackgroundSavedSongs(true)
            settle({ vm.preferences.value.backgroundSavedSongs })
        }
        vm.setOffline()
        return vm
    }

    /** The app's player for [vm]; counts the lists set on it (setMediaItems). */
    private fun newPlayer(vm: StreamShieldViewModel): Pair<Player, IntArray> {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val player = OfflinePlayerController(activity!!.get(), vm).also { controller = it }.player
        val listsSet = IntArray(1)
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) listsSet[0]++
            }
        })
        settle(maxMs = 100)
        return player to listsSet
    }

    /**
     * As [settle], but moving the clock on in small steps: ExoPlayer's playback thread works in
     * delayed messages (every 10 ms while buffering), which Robolectric's clock holds back, so a
     * file's failure is noticed only as time passes.
     */
    private fun settleTicking(done: () -> Boolean, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            if (done()) return
            Thread.sleep(5)
        }
    }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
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

    private fun page(pos: Int, playing: Boolean, ended: Boolean = false) = WebVideoState(
        videoId = ids[0], url = "https://music.youtube.com/watch?v=${ids[0]}&list=$list", title = "Song 0",
        channel = "Artist", durationSec = 200, lengthSec = 200, positionSec = pos, isPlaying = playing, ended = ended
    )

    /** Song 0 plays on the page in its last 20 s while the app is hidden: armed, the saved songs made ready. */
    private fun StreamShieldViewModel.armAndMakeReady(player: Player) {
        queue()
        onVideoState(page(185, playing = true))
        setAppVisible(false)
        pass(16_000)
        assertEquals(ids[0], pageEndHold.value)
        settle({ player.mediaItemCount > 0 })
    }

    // ---- the tests ---------------------------------------------------------------------------

    @Test
    fun `made ready ahead, the list starts in place at the switch`() {
        val vm = newViewModel(backgroundSongs = true)
        vm.save(1)
        vm.save(2)
        val (player, listsSet) = newPlayer(vm)
        vm.armAndMakeReady(player)
        settle({ player.playbackState != Player.STATE_IDLE && player.mediaItemCount == 2 })
        assertEquals(2, player.mediaItemCount)
        assertEquals(false, player.playWhenReady)
        val setBefore = listsSet[0]

        // Song 0 ends on the page: the saved songs play, from the list made ready (no new list:
        // a new one at the switch is a gap, or a restart at 0).
        vm.onVideoState(page(200, playing = false, ended = true))
        settle({ player.playWhenReady })
        assertEquals(PlaybackSource.OFFLINE, vm.playbackSource.value)
        assertTrue(player.playWhenReady)
        assertEquals(setBefore, listsSet[0])
        assertEquals(2, player.mediaItemCount)
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals("upnext:" + ids[1], player.getMediaItemAt(0).mediaId)

        // A song saved meanwhile joins the end of the list.
        vm.save(3)
        settle({ player.mediaItemCount == 3 })
        assertEquals(listOf(1, 2, 3).map { "upnext:" + ids[it] }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
        assertEquals(0, player.currentMediaItemIndex)
    }

    @Test
    fun `a saved copy that cannot play sends the page to it`() {
        val vm = newViewModel(backgroundSongs = true)
        vm.save(1, broken(1))
        vm.save(2)
        val (player, _) = newPlayer(vm)
        vm.armAndMakeReady(player)
        vm.onVideoState(page(200, playing = false, ended = true))
        // The app's player fails on song 1: YouTube Music's page plays that song instead.
        settleTicking({ vm.playbackSource.value == PlaybackSource.WEB })
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        assertEquals(BackgroundBack.FAILED.text, vm.backgroundSongsDiagnostics.value.back)
        // Not skipped to song 2 (the page plays song 1, then its own queue).
        assertEquals(0, player.currentMediaItemIndex)
    }

    @Test
    fun `while the page plays, made-ready lists wait in order`() {
        val vm = newViewModel()
        val items = listOf(vm.save(0, broken(0)), vm.save(1), vm.save(2), vm.save(3))
        val (player, _) = newPlayer(vm)

        // Made ready (the page is the player): a file that cannot play is not skipped, as that
        // would start the list over YouTube Music's page.
        vm.requestPlay(OfflinePlayRequest(items.take(2), 0, play = false))
        settleTicking({ player.playerError != null })
        assertNotNull(player.playerError)
        settleTicking({ false }, maxMs = 300)
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals(false, player.playWhenReady)

        // Nothing plays here: an empty request lets the made-ready list go.
        vm.requestPlay(OfflinePlayRequest(emptyList(), 0, play = false))
        settle({ player.mediaItemCount == 0 })
        assertEquals(0, player.mediaItemCount)

        // A list and songs added right after it: added once the list is set, in order.
        vm.requestPlay(OfflinePlayRequest(items.subList(1, 3), 0, play = false))
        vm.requestAppend(listOf(items[3]))
        settle({ player.mediaItemCount == 3 })
        assertEquals((1..3).map { "upnext:" + ids[it] }, (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })

        // Playing: an empty request leaves the list alone.
        vm.requestPlay(OfflinePlayRequest(items.drop(1), 0, play = true))
        settle({ player.playWhenReady })
        vm.requestPlay(OfflinePlayRequest(emptyList(), 0, play = false))
        settle(maxMs = 300)
        assertEquals(3, player.mediaItemCount)
        assertTrue(player.playWhenReady)
    }

    @Test
    fun `non-music parts are skipped only once playing`() {
        val vm = newViewModel()
        val first = listOf(vm.save(0))
        val second = listOf(vm.save(1))
        val (player, _) = newPlayer(vm)
        vm.setSkips(
            mapOf(
                ids[0] to listOf(SponsorSegment(2.0, 5.0, "music_offtopic", "skip", "part-1")),
                // A part to the song's end (10 s).
                ids[1] to listOf(SponsorSegment(8.0, 10.0, "music_offtopic", "skip", "part-2"))
            )
        )
        settle(maxMs = 50)

        // Made ready inside a part: not skipped (the switch starts it, or it is let go).
        vm.requestPlay(OfflinePlayRequest(first, 0, startMs = 3_000L, play = false))
        settle({ player.duration > 0 })
        settle(maxMs = 200)
        assertEquals(3_000L, player.currentPosition)
        assertEquals(0, vm.backgroundSongsDiagnostics.value.skipped)

        // Started in place there: skipped to the part's end.
        vm.requestPlay(OfflinePlayRequest(first, 0, startMs = 3_000L, play = true))
        settle({ player.currentPosition >= 5_000L })
        assertTrue("${player.currentPosition}", player.currentPosition in 5_000L..5_400L)
        assertEquals(1, vm.backgroundSongsDiagnostics.value.skipped)

        // A part that runs to the song's end leaves its last 300 ms to play, so the song ends as
        // songs do (a pause at its end, the way back to the page).
        vm.requestPlay(OfflinePlayRequest(second, 0, startMs = 8_500L, play = false))
        settle({ player.getMediaItemAt(0).mediaId == "upnext:" + ids[1] && player.duration > 0 })
        settle(maxMs = 200)
        assertEquals(8_500L, player.currentPosition)
        vm.requestPlay(OfflinePlayRequest(second, 0, startMs = 8_500L, play = true))
        settle({ player.currentPosition >= 9_700L })
        val duration = player.duration
        assertTrue("$duration", duration in 9_900L..10_100L)
        assertTrue("${player.currentPosition}", player.currentPosition in (duration - 300L)..(duration - 100L))
        assertEquals(2, vm.backgroundSongsDiagnostics.value.skipped)
    }
}
