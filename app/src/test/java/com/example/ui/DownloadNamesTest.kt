package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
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
import com.example.download.OfflineDownloader
import com.example.offline.QueueSong
import com.example.offline.UpNextCache
import com.example.recommend.ChannelAvatars
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * A download made in the Music tab keeps the title and artist YouTube Music showed
 * ([OfflineItemEntity.fromMusicTab], OfflineDownloader.keptNames); other downloads get YouTube's
 * names. (Short test names: Robolectric names its temp folder after them, and Windows paths stop
 * at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadNamesTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val prefs get() = UserPreferencesRepository(app)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        // No SponsorBlock lookups for the made-up songs (nothing leaves the test).
        runBlocking { prefs.setSponsorSkipEnabled(false) }
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        runBlocking { prefs.setSponsorSkipEnabled(true) }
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

    private fun download(videoId: String, origin: String, fromMusicTab: Boolean, music: Boolean = true) = OfflineItemEntity(
        id = OfflineItemEntity.idFor(videoId, audioOnly = true), videoId = videoId, title = "Title", channelId = "",
        channelName = "Channel", durationSec = 200, isMusic = music, audioOnly = true, targetHeight = 0, qualityLabel = "Audio",
        origin = origin, status = OfflineStatus.DONE.name, totalBytes = 1, downloadedBytes = 1, location = "/nowhere",
        mimeType = "audio/mp4", error = "", createdAt = 1L, completedAt = 1L, smartSection = "", smartRank = 0,
        fromMusicTab = fromMusicTab
    )

    private fun played(item: OfflineItemEntity) = WebVideoState.ofDownload(item, durationSec = 200, positionSec = 60, isPlaying = true, ended = false)

    /** The ViewModel's private enqueueDownload (what the quality sheet's choice calls), audio only. */
    private fun StreamShieldViewModel.enqueue(target: DownloadTarget) {
        StreamShieldViewModel::class.java
            .getDeclaredMethod("enqueueDownload", DownloadTarget::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(this, target, 0)
    }

    @Test
    fun `the Download button marks Music tab songs`() {
        // YouTube Music's page: marked. The normal player: never, music videos included.
        val page = WebVideoState(videoId = "vid00000001", url = "https://music.youtube.com/watch?v=vid00000001", title = "Song")
        assertTrue(downloadTargetOf(page).fromMusicTab)
        val video = page.copy(url = "https://m.youtube.com/watch?v=vid00000001", category = "Music")
        assertFalse(downloadTargetOf(video).fromMusicTab)
        assertTrue(downloadTargetOf(video).isMusic)
        // A download from the Music tab, or an up-next song, playing in the app's player: marked.
        assertTrue(downloadTargetOf(played(download("vid00000001", OfflineOrigin.MANUAL.name, fromMusicTab = true))).fromMusicTab)
        assertTrue(downloadTargetOf(played(download("vid00000001", UpNextCache.ORIGIN, fromMusicTab = true))).fromMusicTab)
        // A download from the normal player, or a smart download: not.
        val fromPlayer = played(download("vid00000001", OfflineOrigin.MANUAL.name, fromMusicTab = false))
        assertEquals("offline:vid00000001:a", fromPlayer.url)
        assertTrue(fromPlayer.isMusic && fromPlayer.isSong)
        assertFalse(downloadTargetOf(fromPlayer).fromMusicTab)
        assertFalse(downloadTargetOf(played(download("vid00000001", OfflineOrigin.SMART.name, fromMusicTab = false))).fromMusicTab)
        // A smart download test build 51 marked (an "Artist - Topic" song): the mark is not read.
        assertFalse(downloadTargetOf(played(download("vid00000001", OfflineOrigin.SMART.name, fromMusicTab = true))).fromMusicTab)
        // Only a download carries the mark: the pages never set it.
        assertFalse(downloadTargetOf(video.copy(fromMusicTab = true)).fromMusicTab)
        // Download in Quick picks: YouTube Music's title and artist, marked.
        val pick = downloadTargetOf(MusicSong("vid00000002", "Pick", "Singer", "UCx", 200, 0L, 0L, false, MusicSource.RELATED))
        assertEquals(listOf("Pick", "Singer"), listOf(pick.title, pick.channelName))
        assertTrue(pick.isMusic && pick.fromMusicTab)
    }

    @Test
    fun `a Music tab download keeps YouTube Music's names`() {
        // What NewPipe reads for a music video: YouTube's title, by the uploader.
        fun kept(item: OfflineItemEntity) = OfflineDownloader.keptNames(item, "Singer - Song (Official Video)", "SingerVEVO")
        val youTube = "Singer - Song (Official Video)" to "SingerVEVO"
        // Downloaded in the Music tab: the title and artist YouTube Music showed there.
        val musicTab = download("vid00000001", OfflineOrigin.MANUAL.name, fromMusicTab = true).copy(title = "Song", channelName = "Singer")
        assertEquals("Song" to "Singer", kept(musicTab))
        // In the normal player, and smart downloads (names from the library or YouTube's lists): YouTube's.
        assertEquals(youTube, kept(musicTab.copy(fromMusicTab = false)))
        assertEquals(youTube, kept(musicTab.copy(origin = OfflineOrigin.SMART.name)))
        // A blank name is filled from the other side.
        assertEquals("Singer - Song (Official Video)" to "Singer", kept(musicTab.copy(title = "")))
        assertEquals("Song" to "Singer", OfflineDownloader.keptNames(musicTab.copy(fromMusicTab = false), null, ""))
    }

    @Test
    fun `Music tab lists mark their downloads`() {
        // Liked songs and the Music tab's playlists (shelf, screen, a row's Download, the list's
        // Download): YouTube Music's names from the library, kept by the download.
        val song = com.example.data.PlaylistVideo(1L, "dllistAAAA1", 0, "Bohemian Rhapsody", "UCq", "Queen", 360)
        val target = musicTabDownloadTarget(song)
        assertTrue(target.fromMusicTab && target.isMusic)
        assertEquals(listOf("dllistAAAA1", "Bohemian Rhapsody", "Queen", "UCq"), listOf(target.videoId, target.title, target.channelName, target.channelId))
        assertEquals(360, target.durationSec)
        // So the download keeps them, whatever YouTube calls the video.
        val row = download("dllistAAAA1", OfflineOrigin.MANUAL.name, fromMusicTab = target.fromMusicTab)
            .copy(title = target.title, channelName = target.channelName)
        assertEquals("Bohemian Rhapsody" to "Queen",
            OfflineDownloader.keptNames(row, "Queen \u2013 Bohemian Rhapsody (Official Video Remastered)", "Queen Official"))

        // A playlist's Download (every song, audio only) stores the mark.
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        val dao = StreamShieldDatabase.getInstance(app).offlineDao()
        fun stored(videoId: String) = runBlocking { dao.getItem(OfflineItemEntity.idFor(videoId, audioOnly = true)) }
        vm.downloadSongs(listOf(song, song.copy(videoId = "dllistBBBB1", title = "DURA!", channelName = "Daddy Yankee")))
        settle({ stored("dllistAAAA1") != null && stored("dllistBBBB1") != null })
        stored("dllistAAAA1")!!.let {
            assertTrue(it.fromMusicTab)
            assertEquals("Bohemian Rhapsody" to "Queen", it.title to it.channelName)
        }
        assertTrue(stored("dllistBBBB1")!!.fromMusicTab)
    }

    @Test
    fun `a download played keeps the song's names`() {
        // Found 26 Dec 2026: a song downloaded with YouTube's names, played from Downloads,
        // renamed the library's row (every list) and changed its length by a second.
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        val library = com.example.data.LibraryRepository(StreamShieldDatabase.getInstance(app).libraryDao())
        fun video(id: String) = runBlocking { StreamShieldDatabase.getInstance(app).libraryDao().getVideo(id) }
        runBlocking { library.rememberVideo("dlplayAAAA1", "Bohemian Rhapsody", "UCq", "Queen", 360, 0, isMusic = true) }
        val youTubeNamed = download("dlplayAAAA1", OfflineOrigin.MANUAL.name, fromMusicTab = false)
            .copy(title = "Queen \u2013 Bohemian Rhapsody (Official Video Remastered)", channelName = "Queen Official", channelId = "UCo")
        vm.onVideoState(WebVideoState.ofDownload(youTubeNamed, durationSec = 359, positionSec = 5, isPlaying = true, ended = false))
        // The watch row is written with the metadata (same coroutine, after it).
        val watchDao = StreamShieldDatabase.getInstance(app).libraryDao()
        settle({ runBlocking { watchDao.getWatchEntry("dlplayAAAA1") } != null })
        video("dlplayAAAA1")!!.let {
            assertEquals(listOf("Bohemian Rhapsody", "Queen", "UCq"), listOf(it.title, it.channelName, it.channelId))
            assertEquals(360, it.durationSec)
        }
        // History reads the watch row's length first: it keeps the song's too.
        assertEquals(360, runBlocking { watchDao.getWatchEntry("dlplayAAAA1") }!!.durationSec)
        assertEquals(360, runBlocking { library.recentHistory(10) }.first { it.videoId == "dlplayAAAA1" }.durationSec)
    }

    @Test
    fun `downloads store the mark`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        val dao = StreamShieldDatabase.getInstance(app).offlineDao()
        fun row(videoId: String) = runBlocking { dao.getItem(OfflineItemEntity.idFor(videoId, audioOnly = true)) }

        // The player's Download button on YouTube Music's page: marked.
        vm.onVideoState(WebVideoState(
            videoId = "dlsongAAAA1", url = "https://music.youtube.com/watch?v=dlsongAAAA1",
            title = "Song", channel = "Singer", durationSec = 200, lengthSec = 200
        ))
        vm.enqueue(downloadTargetOf(vm.videoState.value))
        settle({ row("dlsongAAAA1") != null })
        assertTrue(row("dlsongAAAA1")!!.fromMusicTab)
        // The same button on a music video in the normal player: music, not marked.
        vm.onVideoState(WebVideoState(
            videoId = "dlvideoAAA1", url = "https://m.youtube.com/watch?v=dlvideoAAA1",
            title = "Singer - Song (Official Video)", channel = "SingerVEVO", category = "Music", durationSec = 200, lengthSec = 200
        ))
        vm.enqueue(downloadTargetOf(vm.videoState.value))
        settle({ row("dlvideoAAA1") != null })
        assertFalse(row("dlvideoAAA1")!!.fromMusicTab)
        assertTrue(row("dlvideoAAA1")!!.isMusic)
        // Download in Quick picks.
        vm.enqueue(downloadTargetOf(MusicSong("dlpickAAAA1", "Pick", "Singer", "", 200, 0L, 0L, false, MusicSource.RELATED)))
        settle({ row("dlpickAAAA1") != null })
        assertTrue(row("dlpickAAAA1")!!.fromMusicTab)

        // A finished download from the normal player, asked for again in the Music tab: the same
        // file gets the mark and YouTube Music's names, and is not fetched again.
        val file = java.io.File(app.filesDir, "dlagain.m4a").apply { writeText("x") }
        val done = download("dlagainAAA1", OfflineOrigin.MANUAL.name, fromMusicTab = false)
            .copy(title = "Singer - Again (Official Video)", channelName = "SingerVEVO", location = file.absolutePath)
        runBlocking { dao.upsertItem(done) }
        vm.enqueue(DownloadTarget("dlagainAAA1", "Again", "Singer", isMusic = true, fromMusicTab = true))
        settle({ row("dlagainAAA1")?.fromMusicTab == true })
        row("dlagainAAA1")!!.let {
            assertTrue(it.fromMusicTab)
            assertEquals("Again" to "Singer", it.title to it.channelName)
            assertEquals(OfflineStatus.DONE.name to file.absolutePath, it.status to it.location)
        }
        // Asked for again in the normal player: it keeps the mark and the names.
        vm.enqueue(DownloadTarget("dlagainAAA1", "Singer - Again (Official Video)", "SingerVEVO", isMusic = true))
        settle(maxMs = 300)
        assertTrue(row("dlagainAAA1")!!.fromMusicTab)
        assertEquals("Again", row("dlagainAAA1")!!.title)

        // A Music tab download that has not finished, asked for in the normal player: fetched
        // again, still marked, with the names it had.
        val queued = download("dlqueueAAA1", OfflineOrigin.MANUAL.name, fromMusicTab = true)
            .copy(title = "Queued song", channelName = "Singer", status = OfflineStatus.QUEUED.name, location = "")
        runBlocking { dao.upsertItem(queued) }
        vm.enqueue(DownloadTarget("dlqueueAAA1", "Singer - Queued song (Official Video)", "SingerVEVO", isMusic = true))
        // Written again (a new row's time) when enqueueDownload has run.
        settle({ row("dlqueueAAA1")?.createdAt != 1L })
        row("dlqueueAAA1")!!.let {
            assertTrue(it.fromMusicTab)
            assertEquals("Queued song" to "Singer", it.title to it.channelName)
            assertEquals(OfflineStatus.QUEUED.name, it.status)
        }
        // A smart download asked for in the normal player becomes a regular download, not marked.
        val smart = download("dlsmartBBB1", OfflineOrigin.SMART.name, fromMusicTab = false)
            .copy(title = "Singer - Video (Official Video)", channelName = "SingerVEVO", location = "")
        runBlocking { dao.upsertItem(smart) }
        vm.enqueue(DownloadTarget("dlsmartBBB1", "Singer - Video (Official Video)", "SingerVEVO", isMusic = true))
        settle({ row("dlsmartBBB1")?.origin == OfflineOrigin.MANUAL.name })
        assertFalse(row("dlsmartBBB1")!!.fromMusicTab)
        // The same for a smart download test build 51 marked: it takes the player's names, unmarked.
        val marked = download("dlsmartCCC1", OfflineOrigin.SMART.name, fromMusicTab = true)
            .copy(title = "Song", channelName = "Singer - Topic", location = "")
        runBlocking { dao.upsertItem(marked) }
        vm.enqueue(DownloadTarget("dlsmartCCC1", "Singer - Song (Official Video)", "SingerVEVO", isMusic = true))
        settle({ row("dlsmartCCC1")?.origin == OfflineOrigin.MANUAL.name })
        row("dlsmartCCC1")!!.let {
            assertFalse(it.fromMusicTab)
            assertEquals("Singer - Song (Official Video)" to "SingerVEVO", it.title to it.channelName)
        }
    }

    @Test
    fun `up-next songs are marked only when the queue named them`() {
        val queued = QueueSong("vid00000004", "Song", "Singer", "UCx", 200)
        // YouTube Music's queue gave both names: marked, whatever YouTube calls the video.
        assertEquals(queued to true, UpNextCache.named(queued, "Singer - Song (Official Video)", "SingerVEVO"))
        // A blank name is filled from YouTube's, and the song is not marked: its download then
        // takes YouTube's names whole ("Song" by "SingerVEVO" would be half of each).
        assertEquals(
            queued.copy(artist = "SingerVEVO") to false,
            UpNextCache.named(queued.copy(artist = ""), "Singer - Song (Official Video)", "SingerVEVO")
        )
        assertEquals(
            queued.copy(title = "Singer - Song (Official Video)") to false,
            UpNextCache.named(queued.copy(title = ""), "Singer - Song (Official Video)", "SingerVEVO")
        )
        assertEquals(queued.copy(title = "", artist = "") to false, UpNextCache.named(queued.copy(title = "", artist = ""), null, null))

        // The cached song as the offline player takes it carries that mark.
        val cache = UpNextCache(app, CoroutineScope(Dispatchers.Unconfined))
        @Suppress("UNCHECKED_CAST")
        val entries = UpNextCache::class.java.getDeclaredField("entries").apply { isAccessible = true }
            .get(cache) as MutableMap<String, UpNextCache.Entry>
        val file = java.io.File(app.cacheDir, "upnext-test.m4a").apply { writeText("x") }
        entries["vid00000004"] = UpNextCache.Entry(queued, file, 1L, "audio/mp4", 1L, queueNamed = true)
        entries["vid00000005"] = UpNextCache.Entry(queued.copy(videoId = "vid00000005", artist = "SingerVEVO"), file, 1L, "audio/mp4", 1L, queueNamed = false)
        assertTrue(cache.item("vid00000004")!!.fromMusicTab)
        assertTrue(downloadTargetOf(played(cache.item("vid00000004")!!)).fromMusicTab)
        assertFalse(cache.item("vid00000005")!!.fromMusicTab)
        assertFalse(downloadTargetOf(played(cache.item("vid00000005")!!)).fromMusicTab)
        file.delete()
    }
}
