package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.data.VideoEntity
import com.example.data.WatchEntryEntity
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.sync.MemorySyncStateStore
import com.example.sync.SyncEngine
import com.example.sync.SyncRecordEntity
import com.example.sync.SyncState
import com.example.sync.SyncTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException
import java.security.SecureRandom

/**
 * "Continue on another device" in the ViewModel: a card dismissed before the app was started
 * again stays dismissed (the look reads the stored settings, not the defaults), and playback
 * stopping in the background pushes only for a video left part way.
 * (Short test name: Robolectric names its temp folder after it, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContinueVmTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)
    private val db get() = StreamShieldDatabase.getInstance(app)

    /** The app's one engine (SyncEngine.getInstance), replaced here by one that syncs. */
    private val engineField = SyncEngine::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var savedEngine: Any? = null
    private lateinit var engine: SyncEngine

    private val self = "selfDeviceIdAAAAAAAAAA"
    private val laptop = "laptopDeviceIdBBBBBBBB"

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        savedEngine = engineField.get(null)
        // Sync on, as this device, with the laptop's name known; no post box answers (every
        // request fails at once, nothing leaves the test).
        val store = MemorySyncStateStore()
        store.putString("device_id", self)
        SyncState(store, "Phone", SecureRandom()).apply {
            begin(ByteArray(32) { 7 }, "https://sync.test", System.currentTimeMillis())
            deviceNames = mapOf(laptop to "Laptop")
        }
        val offline = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("offline") }).build()
        engine = SyncEngine(db, store, offline)
        engineField.set(null, engine)
        runBlocking(Dispatchers.IO) {
            db.libraryDao().clearWatchEntries()
            db.syncDao().deleteType(SyncTypes.WATCH)
            db.syncDao().markAllClean()
            prefs.setContinueOffers(true)
            prefs.setContinueDismissed("")
            prefs.setHistoryPaused(false)
        }
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        engineField.set(null, savedEngine)
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        return ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
    }

    /** Runs the main looper (and waits for the IO threads) until [done] or [maxMs]. */
    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** A video the laptop left at 10:00 five minutes ago, as sync stores it; returns its `l`. */
    private fun watchedOnLaptop(): Long = runBlocking(Dispatchers.IO) {
        val l = System.currentTimeMillis() - 5 * 60_000L
        db.libraryDao().upsertVideo(VideoEntity("videoLAPTOP", "A long talk", "UClaptopxxxxxxxxxxxxxxxx", "Talks", 1800, 0, false, l))
        db.libraryDao().upsertWatchEntry(WatchEntryEntity("videoLAPTOP", 600, 1800, 600f / 1800, l, l, 1, false))
        db.syncDao().upsert(SyncRecordEntity(SyncTypes.WATCH, "videoLAPTOP", l, laptop, x = false, dirty = false))
        l
    }

    @Test
    fun `card shows at start`() {
        watchedOnLaptop()
        val vm = newViewModel()
        settle({ vm.continueOffer.value != null })
        val offer = vm.continueOffer.value
        assertEquals("videoLAPTOP", offer?.videoId)
        assertEquals("Laptop", offer?.deviceName)
        assertEquals(600, offer?.positionSec)
    }

    @Test
    fun `dismissed stays after restart`() {
        val l = watchedOnLaptop()
        runBlocking { prefs.setContinueDismissed("videoLAPTOP@$l") }
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        settle(maxMs = 1_500)
        assertNull(vm.continueOffer.value)
    }

    @Test
    fun `pause pushes once`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        settle(maxMs = 500)
        vm.setAppVisible(false)
        settle(maxMs = 500)
        // Nothing waited when the app was left: no sync yet (its 30 s gap would hide the push).
        assertNull(engine.status.value.lastError)
        fun pushes() = ShadowLog.getLogsForTag("StreamShield").count { it.msg == "Sync: pushed on playback stop" }

        // A song paused part way and a song that ended: no other device would offer them.
        val song = WebVideoState(videoId = "songAAAAAA1", url = "https://music.youtube.com/watch?v=songAAAAAA1", title = "Song", channel = "Artist", durationSec = 200)
        vm.onVideoState(song.copy(isPlaying = true, positionSec = 30))
        vm.onVideoState(song.copy(isPlaying = false, positionSec = 60))
        vm.onVideoState(song.copy(isPlaying = true, positionSec = 60))
        vm.onVideoState(song.copy(isPlaying = false, ended = true, positionSec = 200))
        settle(maxMs = 500)
        // A video that ended (and moves on to the next).
        val ended = WebVideoState(videoId = "videoENDED1", url = "https://m.youtube.com/watch?v=videoENDED1", title = "Ends", channel = "Chan", durationSec = 300)
        vm.onVideoState(ended.copy(isPlaying = true, positionSec = 280))
        vm.onVideoState(ended.copy(isPlaying = false, ended = true, positionSec = 300))
        settle(maxMs = 500)
        // Progress written while it plays (here: its channel arriving), not a stop.
        val video = WebVideoState(videoId = "videoMIDDLE", url = "https://m.youtube.com/watch?v=videoMIDDLE", title = "Middle", channel = "Chan", durationSec = 1800)
        vm.onVideoState(video.copy(isPlaying = true, positionSec = 590))
        vm.onVideoState(video.copy(isPlaying = true, positionSec = 600, channelId = "UCmiddlexxxxxxxxxxxxxxxx"))
        settle(maxMs = 500)
        assertEquals(0, pushes())

        // Paused part way with the app hidden: one push.
        vm.onVideoState(video.copy(isPlaying = false, positionSec = 612, channelId = "UCmiddlexxxxxxxxxxxxxxxx"))
        settle({ pushes() == 1 })
        settle(maxMs = 300)
        assertEquals(1, pushes())
    }
}
