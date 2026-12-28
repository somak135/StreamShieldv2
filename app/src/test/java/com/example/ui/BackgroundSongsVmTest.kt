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
import com.example.service.BackgroundPlaybackService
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

    /** Advances the clock (the hidden time and the one-second ticks). */
    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /**
     * Song 1 plays on the page in its last 20 s (the saved songs are made ready only then), the
     * app has been hidden long enough: armed at song 1.
     */
    private fun armed(vm: StreamShieldViewModel) {
        vm.queue()
        vm.onVideoState(page(0, 185, playing = true))
        vm.setAppVisible(false)
        pass(16_000)
        assertEquals(ids[0], vm.pageEndHold.value)
    }

    /** Armed, then song 1 ends on the page: the saved songs play in the app's player. */
    private fun switched(vm: StreamShieldViewModel): List<OfflineItemEntity> {
        armed(vm)
        vm.onVideoState(page(0, 200, playing = false, ended = true))
        settle(maxMs = 50)
        assertEquals(PlaybackSource.OFFLINE, vm.playbackSource.value)
        return plays.last().items
    }

    @Test
    fun `made ready only in the armed song's last seconds`() {
        val vm = newViewModel()
        vm.save(1, 2)
        vm.queue()
        vm.onVideoState(page(0, 100, playing = true))
        vm.setAppVisible(false)
        pass(16_000)
        // Armed, but 100 s to go: nothing made ready yet (a ready player keeps its codec set up).
        assertEquals(ids[0], vm.pageEndHold.value)
        assertTrue(plays.isEmpty())
        vm.onVideoState(page(0, 185, playing = true))
        pass(1_000)
        assertFalse(plays.last().play)
        assertEquals(listOf(ids[1], ids[2]), plays.last().items.map { it.videoId })
    }

    @Test
    fun `a saved copy that fails sends the page to that song`() {
        val vm = newViewModel()
        vm.save(1, 2)
        val items = switched(vm)
        vm.offline(items[0], 40, playing = true)
        assertTrue(vm.onBackgroundSongFailed(ids[1], 40_000L))
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        val open = opens.last()
        assertTrue(open.url, open.url.startsWith("https://music.youtube.com/watch?v=${ids[1]}&list=$list"))
        assertTrue(open.url, open.url.endsWith("&t=40"))
        assertEquals(BackgroundBack.FAILED.text, vm.backgroundSongsDiagnostics.value.back)
        // Not this mode any more: the stand-in's own handling (skip to the next file) applies.
        assertFalse(vm.onBackgroundSongFailed(ids[2], 0L))
    }

    @Test
    fun `the page is woken before the last saved song ends`() {
        val vm = newViewModel()
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 100, playing = true)
        pass(1_000)
        assertFalse(vm.playerPageWake.value)
        vm.offline(item, 195, playing = true)
        pass(1_000)
        assertTrue(vm.playerPageWake.value)
        vm.offline(item, 200, playing = false, ended = true)
        assertFalse(vm.playerPageWake.value)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
    }

    @Test
    fun `back hidden, the stand-in waits 30 s for the page`() {
        val vm = newViewModel()
        // Song 4 saved too: what the stand-in plays after the page's song 3 (not saved) fails to start.
        vm.save(1, 3)
        val item = switched(vm).single()
        vm.offline(item, 0, playing = true)
        vm.setOnline(true)
        serviceUpdates()
        vm.offline(item, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        // The page has not started the song for 11 s of wall clock (the stand-in's "not starting"
        // counts on it): before, the stand-in started now.
        val notPlaying = StreamShieldViewModel::class.java.getDeclaredField("notPlayingSince").apply { isAccessible = true }
        notPlaying.set(vm, System.currentTimeMillis() - 11_000L)
        pass(2_000)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        // 30 s after the way back (elapsed realtime): the stand-in starts as before.
        pass(29_000)
        settle({ vm.playbackSource.value == PlaybackSource.OFFLINE })
        assertEquals(PlaybackSource.OFFLINE, vm.playbackSource.value)
        // The notification said "playing" all along, from the way back to the stand-in: a "paused"
        // in between took the service out of the foreground, which Android does not give back
        // while hidden (and Android 17 muted the stand-in).
        val told = serviceUpdates()
        assertTrue(told.isNotEmpty())
        assertTrue(told.toString(), told.all { it })
    }

    @Test
    fun `a pause on the way back is a pause`() {
        val vm = newViewModel()
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 0, playing = true)
        vm.offline(item, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        serviceUpdates()
        // The user pauses from the notification while the page has not started song 3 yet: the
        // way back's "playing" (up to 45 s) ends, and the page's report is a pause.
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        vm.onVideoState(page(2, 0, playing = false))
        settle(maxMs = 50)
        assertEquals(false, serviceUpdates().lastOrNull())
    }

    @Test
    fun `a pause on the way back reaches the service at once`() {
        val vm = newViewModel()
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 0, playing = true)
        vm.offline(item, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        serviceUpdates()
        // A pause from inside the app (the sleep timer, "Still watching?") while the way back's
        // hold says "playing" and the page has not reported since: the service is told "paused"
        // now, not at the page's next report (the notification, foreground and wake lock stayed).
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        assertEquals(listOf(false), serviceUpdates())
        // Another pause sends nothing more (the same signature).
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        assertEquals(emptyList<Boolean>(), serviceUpdates())
    }

    /** Saved song 2 played to its end while hidden: on the way back to the page at song 3. */
    private fun wayBack(vm: StreamShieldViewModel) {
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 0, playing = true)
        // Online: offline, the stand-in would take over 1.5 s (wall clock) into the way back.
        vm.setOnline(true)
        vm.offline(item, 200, playing = false, ended = true)
        assertEquals(PlaybackSource.WEB, vm.playbackSource.value)
        serviceUpdates()
    }

    @Test
    fun `YouTube Music starting a song paused on the way back`() {
        val vm = newViewModel()
        var pauses = 0
        scope.launch { vm.webPauseRequests.collect { pauses++ } }
        wayBack(vm)
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        assertEquals(listOf(false), serviceUpdates())
        // The page took its time; then YouTube Music starts the song it navigated to by itself
        // (the page's pause stops only the app's own starts): paused again, never "playing" on
        // the notification (out of the foreground since the pause, it could not return).
        pass(2_000)
        vm.onVideoState(page(2, 0, playing = true))
        settle(maxMs = 50)
        assertEquals(1, pauses)
        assertFalse(vm.videoState.value.isPlaying)
        assertEquals(ids[2], vm.videoState.value.videoId)
        val told = serviceUpdates()
        assertTrue(told.toString(), told.none { it })
        // The page's paused report; then the user plays it: theirs, not paused again.
        vm.onVideoState(page(2, 0, playing = false).copy(pageUserPaused = true))
        settle(maxMs = 50)
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PLAY)
        settle(maxMs = 50)
        vm.onVideoState(page(2, 1, playing = true))
        settle(maxMs = 50)
        assertEquals(1, pauses)
        assertEquals(true, serviceUpdates().lastOrNull())
    }

    @Test
    fun `Play after a pause on the way back lets the song play`() {
        val vm = newViewModel()
        var pauses = 0
        scope.launch { vm.webPauseRequests.collect { pauses++ } }
        wayBack(vm)
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PLAY)
        settle(maxMs = 50)
        vm.onVideoState(page(2, 0, playing = true))
        settle(maxMs = 50)
        assertEquals(0, pauses)
        assertTrue(vm.videoState.value.isPlaying)
        assertEquals(true, serviceUpdates().lastOrNull())
    }

    @Test
    fun `a pause on the way back reaches the widget`() {
        val vm = newViewModel()
        wayBack(vm)
        assertTrue(com.example.widget.MusicWidget.lastState(app).playing)
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        // The widget shows what the notification does, not "playing" until the page's next report.
        assertFalse(com.example.widget.MusicWidget.lastState(app).playing)
    }

    @Test
    fun `a pause just after the switch keeps the song's name`() {
        val vm = newViewModel()
        vm.save(1, 2)
        switched(vm)
        // The app's player has not reported yet: the state is blank.
        assertEquals("", vm.videoState.value.videoId)
        serviceUpdates()
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        // No update with a blank title (shown as "YouTube", no cover): the app's player's paused
        // report follows with the song's name.
        assertEquals(emptyList<Boolean>(), serviceUpdates())
    }

    @Test
    fun `a pause near the end does not keep the page woken`() {
        val vm = newViewModel()
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 195, playing = true)
        pass(1_000)
        assertTrue(vm.playerPageWake.value)
        // Paused 5 s before the end: the time left stands still, and the page would stay woken
        // (running as if seen) for as long as the pause lasts.
        vm.offline(item, 195, playing = false)
        pass(1_000)
        assertFalse(vm.playerPageWake.value)
        vm.offline(item, 196, playing = true)
        pass(1_000)
        assertTrue(vm.playerPageWake.value)
    }

    @Test
    fun `a video in between is not listening time`() {
        val vm = newViewModel()
        vm.onVideoState(page(0, 10, playing = true))
        // The user opens a YouTube video in the player page: the song never reports its pause.
        vm.onVideoState(
            WebVideoState(
                videoId = "aVideo00001", url = "https://m.youtube.com/watch?v=aVideo00001", title = "A video",
                channel = "A channel", durationSec = 600, lengthSec = 600, positionSec = 5, isPlaying = true
            )
        )
        settle(maxMs = 50)
        val clockField = StreamShieldViewModel::class.java.getDeclaredField("listenClock").apply { isAccessible = true }
        val clock = clockField.get(vm) as com.example.offline.ListenClock
        // Three minutes of the video (the wall clock does not move with the test's clock).
        com.example.offline.ListenClock::class.java.getDeclaredField("playingSince").apply { isAccessible = true }
            .set(clock, System.currentTimeMillis() - 180_000L)
        // The song again (from History): its 30 s count from now, not from before the video.
        vm.onVideoState(page(0, 10, playing = true))
        settle(maxMs = 50)
        val heard = clock.heardMs(ids[0], System.currentTimeMillis())
        assertTrue("heard $heard ms", heard < com.example.offline.UpNextRule.LISTEN_FIRST_MS)
    }

    @Test
    fun `Stop does not start the service again`() {
        val vm = newViewModel()
        vm.save(1)
        val item = switched(vm).single()
        vm.offline(item, 0, playing = true)
        serviceUpdates()
        // The page (here the app's player) has not reported the stop yet: still "playing".
        com.example.service.PlaybackCommands.send(com.example.service.PlaybackCommand.STOP)
        settle(maxMs = 50)
        assertEquals(emptyList<Boolean>(), serviceUpdates())
    }

    @Test
    fun `a half-saved next song survives the moment after the switch`() {
        val vm = newViewModel()
        vm.save(1, 2)
        val items = switched(vm)
        // The app's player has not reported yet.
        assertEquals("", vm.videoState.value.videoId)
        vm.setOnline(true)
        // The next song is being saved (a running fetch).
        val fetching = kotlinx.coroutines.Job()
        UpNextCache::class.java.getDeclaredField("worker").apply { isAccessible = true }.set(vm.upNext(), fetching)
        try {
            // A queue report (or the 15 s tick) in that moment: before, "not playing" stopped it.
            vm.queue()
            assertTrue(fetching.isActive)
            // Playing: the running fetch finishes (no new one before the song played 30 s).
            vm.offline(items[0], 0, playing = true)
            vm.queue()
            assertTrue(fetching.isActive)
            // The user's pause: it stops, as before.
            vm.offline(items[0], 5, playing = false)
            vm.queue()
            assertFalse(fetching.isActive)
        } finally {
            fetching.cancel()
        }
    }

    @Test
    fun `a seek in the app's player keeps the notification playing`() {
        val vm = newViewModel()
        vm.save(1, 2)
        val items = switched(vm)
        vm.offline(items[0], 100, playing = true)
        // Past the switch's own "playing" hold.
        pass(11_000)
        serviceUpdates()
        // SponsorBlock skips the song's last seconds: ExoPlayer buffers a moment after the seek
        // (not playing, still meant to): the service is not told "paused" (it left the
        // foreground there, and hidden could not return).
        vm.onOfflineState(WebVideoState.ofDownload(items[0], durationSec = 200, positionSec = 199,
            isPlaying = false, ended = false, anchorMs = 199_700L, anchorAt = System.currentTimeMillis(), playRequested = true))
        settle(maxMs = 50)
        vm.offline(items[0], 199, playing = true)
        // Not empty: the seek's report (its new anchor) is sent, and as "playing".
        val told = serviceUpdates()
        assertTrue(told.isNotEmpty())
        assertTrue(told.toString(), told.all { it })
        // The user's pause is a pause.
        vm.onOfflineState(WebVideoState.ofDownload(items[0], durationSec = 200, positionSec = 150,
            isPlaying = false, ended = false, playRequested = false))
        settle(maxMs = 50)
        assertEquals(false, serviceUpdates().lastOrNull())
    }

    @Test
    fun `another player taking the sound goes to this mode's line`() {
        val vm = newViewModel()
        vm.save(1)
        switched(vm)
        vm.onOfflineSoundTaken()
        assertTrue(vm.backgroundSongsDiagnostics.value.soundTakenAt > 0L)
        assertEquals("", vm.fallbackDiagnostics.value.stopped)
    }

    @Test
    fun `switch at the end, list grows, back after the song when shown`() {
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
    fun `list runs out hidden, page continues with the next song`() {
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
    fun `Next stays saved while hidden, page after the last`() {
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
    fun `not armed when next not saved or the app shows`() {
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
