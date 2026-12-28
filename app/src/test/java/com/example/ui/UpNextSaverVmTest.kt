package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.NetworkKind
import com.example.data.WebVideoState
import com.example.download.AudioCandidate
import com.example.download.Container
import com.example.download.DownloadPlan
import com.example.offline.ListenClock
import com.example.offline.NetworkMonitor
import com.example.offline.SongLoudness
import com.example.offline.UpNextCache
import com.example.testing.HangGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.Collections

/**
 * The music data saver's wiring in the ViewModel (UpNextRule): the up-next cache saves nothing
 * before the song playing has played 30 s, and fetches as many songs ahead as the network in use
 * allows (3 on mobile data, 4 on Wi-Fi). The cache's network parts are this test's own
 * ([UpNextCache.SongSource]), so what was looked up shows what the ViewModel asked for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpNextSaverVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val viewModels = TestViewModels()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val ids = listOf("saverSong01", "saverSong02", "saverSong03", "saverSong04", "saverSong05")
    private val list = "RDAMVMsaverSong01"

    /** Looks up and "downloads" every song at once, and records what was looked up. */
    private class Source : UpNextCache.SongSource {
        val looked: MutableList<String> = Collections.synchronizedList(ArrayList())
        private val plan = DownloadPlan(
            null, AudioCandidate("https://example.invalid/videoplayback?itag=251", 160_000, "opus", Container.WEBM, true), Container.WEBM, ""
        )

        override fun lookup(videoId: String): UpNextCache.SongSource.Found {
            looked += videoId
            return UpNextCache.SongSource.Found(200, "Title", "Channel", plan)
        }

        override fun download(url: String, part: File, stop: () -> Boolean) = part.writeBytes(ByteArray(64))
        override fun loudness(videoId: String): SongLoudness.Reading? = null
    }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        scope.cancel()
        viewModels.clear()
        UpNextCache.clearDir(app)
    }

    private fun StreamShieldViewModel.field(name: String) =
        StreamShieldViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun StreamShieldViewModel.network() = field("network").get(this) as NetworkMonitor

    private fun StreamShieldViewModel.setOnline(online: Boolean) {
        NetworkMonitor::class.java.getDeclaredMethod("set", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(network(), online)
    }

    @Suppress("UNCHECKED_CAST")
    private fun StreamShieldViewModel.setKind(kind: NetworkKind) {
        (NetworkMonitor::class.java.getDeclaredField("_kind").apply { isAccessible = true }.get(network()) as MutableStateFlow<NetworkKind>).value = kind
        settle(maxMs = 50)
    }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    /** Waits for the cache's worker (another thread), running the main looper meanwhile. */
    private fun waitFor(done: () -> Boolean): Boolean {
        settle(done, maxMs = 5_000)
        return done()
    }

    private fun page(pos: Int) = WebVideoState(
        videoId = ids[0], url = "https://music.youtube.com/watch?v=${ids[0]}&list=$list", title = "Song 0",
        channel = "Artist", durationSec = 200, lengthSec = 200, positionSec = pos, isPlaying = true
    )

    @Test
    fun `saves nothing before 30 s, then 3 ahead on mobile data`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        assertTrue(vm.preferences.value.upNextCacheEnabled)
        // The ViewModel empties the cache's folder at its start (another thread).
        settle(maxMs = 300)
        val source = Source()
        vm.field("upNext").set(vm, UpNextCache(app, scope, source))
        vm.setOnline(true)
        vm.setKind(NetworkKind.MOBILE)

        val items = JSONArray()
        ids.forEachIndexed { i, id ->
            items.put(JSONObject().put("id", id).put("title", "Song $i").put("artist", "Artist").put("channelId", "UCartist").put("dur", 200))
        }
        vm.onMusicUpcoming(JSONObject().put("list", list).put("items", items).toString())
        vm.onVideoState(page(10))
        pass(3_000)
        vm.onVideoState(page(20))
        pass(2_000)
        // The song has played a few seconds: skipping through songs saves nothing.
        assertTrue(source.looked.toString(), source.looked.isEmpty())

        // 30 s of playing (the clock counts wall time, which the test cannot move).
        vm.field("listenClock").set(vm, ListenClock().apply { note(ids[0], true, System.currentTimeMillis() - 31_000L) })
        pass(2_000)
        assertTrue(source.looked.toString(), waitFor { source.looked.size == 3 })
        Thread.sleep(300)
        pass(1_000)
        assertEquals(ids.subList(1, 4), source.looked.toList())
        assertFalse(source.looked.contains(ids[4]))

        // Wi-Fi: the 4th ahead too.
        vm.setKind(NetworkKind.WIFI)
        assertTrue(source.looked.toString(), waitFor { source.looked.contains(ids[4]) })
    }

    /**
     * Final review of 28 Dec 2026, finding 3: a song YouTube Music plays that its upcoming list
     * does not hold saves nothing (unchanged), but no longer silently: one logcat line per song and
     * a Diagnostics hint while it lasts, cleared once the list holds the song.
     */
    @Test
    fun `a song missing from the upcoming list is shown`() {
        val vm = viewModels.make(app)
        settle({ vm.preferencesLoaded.value })
        settle(maxMs = 300)
        val source = Source()
        val cache = UpNextCache(app, scope, source)
        vm.field("upNext").set(vm, cache)
        vm.setOnline(true)
        org.robolectric.shadows.ShadowLog.clear()

        // The list of another radio: the song playing (ids[0]) is not in it.
        val items = JSONArray()
        ids.drop(1).forEachIndexed { i, id ->
            items.put(JSONObject().put("id", id).put("title", "Song $i").put("artist", "Artist").put("channelId", "UCartist").put("dur", 200))
        }
        vm.onMusicUpcoming(JSONObject().put("list", list).put("items", items).toString())
        vm.onVideoState(page(10))
        pass(2_000)
        vm.onVideoState(page(20))
        pass(16_000)
        assertTrue("noted", cache.stats.value.queueMissSince > 0)
        val lines = org.robolectric.shadows.ShadowLog.getLogsForTag("StreamShield").map { it.msg }
            .filter { it.startsWith("Up next: the song playing") }
        assertEquals(lines.toString(), 1, lines.size)
        assertTrue(lines[0], lines[0].contains(ids[0]))
        assertTrue(source.looked.isEmpty())

        // The list now holds it: the hint goes.
        val full = JSONArray()
        ids.forEachIndexed { i, id ->
            full.put(JSONObject().put("id", id).put("title", "Song $i").put("artist", "Artist").put("channelId", "UCartist").put("dur", 200))
        }
        vm.onMusicUpcoming(JSONObject().put("list", list).put("items", full).toString())
        vm.onVideoState(page(30))
        pass(16_000)
        assertEquals(0L, cache.stats.value.queueMissSince)
    }
}
