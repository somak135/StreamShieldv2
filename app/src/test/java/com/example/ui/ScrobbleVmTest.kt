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
import com.example.offline.FallbackTrigger
import com.example.recommend.ChannelAvatars
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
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

    /** A finished download, marked as each way of downloading marks it ([OfflineItemEntity.fromMusicTab]). */
    private fun download(videoId: String, origin: OfflineOrigin, fromMusicTab: Boolean) = OfflineItemEntity(
        id = OfflineItemEntity.idFor(videoId, audioOnly = true), videoId = videoId, title = "Title $videoId", channelId = "",
        channelName = "Artist - Topic", durationSec = 200, isMusic = true, audioOnly = true, targetHeight = 0, qualityLabel = "Audio",
        origin = origin.name, status = OfflineStatus.DONE.name, totalBytes = 1, downloadedBytes = 1, location = "/nowhere",
        mimeType = "audio/mp4", error = "", createdAt = 1L, completedAt = 1L, smartSection = "", smartRank = 0,
        fromMusicTab = fromMusicTab
    )

    /** Plays [item] in the app's player past half its length (each pause is written to the log). */
    private fun StreamShieldViewModel.playDownloaded(item: OfflineItemEntity) {
        playDownload(item, listOf(item))
        for ((from, to) in listOf(0 to 40, 40 to 80, 80 to 101)) {
            onOfflineState(WebVideoState.ofDownload(item, durationSec = 200, positionSec = from, isPlaying = true, ended = false))
            onOfflineState(WebVideoState.ofDownload(item, durationSec = 200, positionSec = to, isPlaying = false, ended = false))
        }
    }

    @Test
    fun `only YouTube Music downloads count`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && vm.preferences.value.listenBrainzEnabled })
        val queue = ListenBrainz.get(app).queue
        // A song on YouTube Music's page.
        val page = WebVideoState(
            videoId = "songFFFFFF1", url = "https://music.youtube.com/watch?v=songFFFFFF1",
            title = "Page song", channel = "Artist - Topic", durationSec = 200, lengthSec = 200
        )
        vm.play(page, 0, 40)
        vm.play(page, 40, 80)
        vm.play(page, 80, 101)
        settle({ queue.count() == 1 })

        // A music video downloaded in the normal player: played past half, never sent. It is still
        // a song for the widget, and still music for the listening log.
        val fromPlayer = download("vidGGGGGGG1", OfflineOrigin.MANUAL, fromMusicTab = false)
        vm.playDownloaded(fromPlayer)
        settle({ MusicWidgetStore(app).read().videoId == fromPlayer.videoId }, maxMs = 1_000)
        assertEquals(1, queue.count())
        assertEquals(fromPlayer.videoId, MusicWidgetStore(app).read().videoId)

        // Downloaded in the Music tab, and a smart download of a song (an Art Track): sent, as downloaded songs.
        vm.playDownloaded(download("songHHHHHH1", OfflineOrigin.MANUAL, fromMusicTab = true))
        settle({ queue.count() == 2 })
        vm.playDownloaded(download("songIIIIII1", OfflineOrigin.SMART, fromMusicTab = true))
        settle({ queue.count() == 3 })
        // A late listen of the normal player's download would show here.
        settle(maxMs = 300)
        assertEquals(3, queue.count())
        val listens = queue.peek(5)
        assertEquals(listOf("Page song", "Title songHHHHHH1", "Title songIIIIII1"), listens.map { it.track })
        assertEquals(listOf("music.youtube.com", "", ""), listens.map { it.service })
        assertEquals(listOf("Artist", "Artist", "Artist"), listens.map { it.artist })
        // The log (one consumer, in order) has every play as music, the normal player's download too.
        val plays = runBlocking { StreamShieldDatabase.getInstance(app).offlineDao().musicPlays() }.map { it.videoId }
        assertTrue(plays.containsAll(listOf("songFFFFFF1", "vidGGGGGGG1", "songHHHHHH1", "songIIIIII1")))
    }

    @Test
    fun `old smart marks`() {
        // Smart downloads the first database version 10 marked alike: an Art Track ("Artist -
        // Topic") and a music video saved under YouTube's names by a label's channel.
        val dao = StreamShieldDatabase.getInstance(app).offlineDao()
        val artTrack = download("smartATV001", OfflineOrigin.SMART, fromMusicTab = true)
            .copy(title = "Smart song", channelName = "Singer - Topic")
        val musicVideo = download("smartOMV001", OfflineOrigin.SMART, fromMusicTab = true)
            .copy(title = "Singer - Other song (Official Video)", channelName = "Universal Music")
        runBlocking {
            dao.upsertItem(artTrack)
            dao.upsertItem(musicVideo)
        }
        fun row(item: OfflineItemEntity) = runBlocking { dao.getItem(item.id)!! }
        // The app's start fixes them: the music video is no song for ListenBrainz.
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && vm.preferences.value.listenBrainzEnabled && !row(musicVideo).fromMusicTab })
        assertFalse(row(musicVideo).fromMusicTab)
        assertTrue(row(artTrack).fromMusicTab)
        val queue = ListenBrainz.get(app).queue
        val before = queue.count()
        // Played past half: the music video is not sent, the Art Track is, as the song by the artist.
        vm.playDownloaded(row(musicVideo))
        settle({ MusicWidgetStore(app).read().videoId == musicVideo.videoId }, maxMs = 1_000)
        assertEquals(before, queue.count())
        vm.playDownloaded(row(artTrack))
        settle({ queue.count() == before + 1 })
        // A late listen of the music video would show here: only the Art Track is queued.
        settle(maxMs = 300)
        assertEquals(before + 1, queue.count())
        val listens = queue.peek(before + 5)
        assertTrue(listens.none { it.track.contains("Official Video") })
        val listen = listens.last()
        assertEquals("Smart song" to "Singer", listen.track to listen.artist)

        // The fix runs once: a smart download marked as a song later (by another rule) keeps its
        // mark at the next start.
        val later = download("smartLTR001", OfflineOrigin.SMART, fromMusicTab = true).copy(channelName = "Singer")
        runBlocking { dao.upsertItem(later) }
        val next = newViewModel()
        settle({ next.preferencesLoaded.value })
        settle(maxMs = 300)
        assertTrue(row(later).fromMusicTab)
    }

    @Test
    fun `a stand-in keeps the page song`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value && vm.preferences.value.listenBrainzEnabled })
        val queue = ListenBrainz.get(app).queue
        // The song YouTube Music plays was once downloaded in the normal player (no song of its own).
        val item = download("songJJJJJJ1", OfflineOrigin.MANUAL, fromMusicTab = false)
        runBlocking { StreamShieldDatabase.getInstance(app).offlineDao().upsertItem(item) }
        settle({ vm.offlineItems.value.any { it.id == item.id } })
        val page = WebVideoState(
            videoId = "songJJJJJJ1", url = "https://music.youtube.com/watch?v=songJJJJJJ1",
            title = "Page song", channel = "Singer - Topic", durationSec = 200, lengthSec = 200
        )
        val before = System.currentTimeMillis() / 1000
        vm.play(page, 0, 40)
        vm.play(page, 40, 80)
        settle(maxMs = 300)
        // YouTube Music waits for data at 80 s: the download stands in from there and passes half.
        StreamShieldViewModel::class.java
            .getDeclaredMethod("startFallback", FallbackTrigger::class.java, String::class.java, WebVideoState::class.java)
            .apply { isAccessible = true }
            .invoke(vm, FallbackTrigger.STALLED, page.videoId, page.copy(positionSec = 80))
        settle({ vm.playbackSource.value == PlaybackSource.OFFLINE })
        vm.onOfflineState(WebVideoState.ofDownload(item, durationSec = 200, positionSec = 80, isPlaying = true, ended = false))
        vm.onOfflineState(WebVideoState.ofDownload(item, durationSec = 200, positionSec = 101, isPlaying = false, ended = false))
        // One play, counted once, under the page's names and with its start.
        settle({ queue.count() == 1 })
        val listen = queue.peek(5).single()
        assertEquals("Page song", listen.track)
        assertEquals("Singer", listen.artist)
        assertTrue(listen.listenedAt in before..(System.currentTimeMillis() / 1000))
    }

    /** [StreamShieldViewModel.confirmDownload]'s step without the quality lookup (no network in tests). */
    private fun StreamShieldViewModel.enqueue(target: DownloadTarget) {
        StreamShieldViewModel::class.java
            .getDeclaredMethod("enqueueDownload", DownloadTarget::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(this, target, 0)
    }

    @Test
    fun `downloads store the mark`() {
        val vm = newViewModel()
        settle({ vm.preferencesLoaded.value })
        val dao = StreamShieldDatabase.getInstance(app).offlineDao()
        fun row(videoId: String) = runBlocking { dao.getItem(OfflineItemEntity.idFor(videoId, audioOnly = true)) }

        // The player's Download button on YouTube Music's page: a song from the Music tab.
        vm.onVideoState(WebVideoState(
            videoId = "dlsongAAAA1", url = "https://music.youtube.com/watch?v=dlsongAAAA1",
            title = "Song", channel = "Singer", durationSec = 200, lengthSec = 200
        ))
        vm.enqueue(downloadTargetOf(vm.videoState.value))
        settle({ row("dlsongAAAA1") != null })
        assertTrue(row("dlsongAAAA1")!!.fromMusicTab)
        // The same button on a music video in the normal player: music, but no song from there.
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
        val done = download("dlagainAAA1", OfflineOrigin.MANUAL, fromMusicTab = false)
            .copy(title = "Singer - Again (Official Video)", channelName = "SingerVEVO", location = file.absolutePath)
        runBlocking { dao.upsertItem(done) }
        vm.enqueue(DownloadTarget("dlagainAAA1", "Again", "Singer", isMusic = true, fromMusicTab = true))
        settle({ row("dlagainAAA1")?.fromMusicTab == true })
        row("dlagainAAA1")!!.let {
            assertTrue(it.fromMusicTab)
            assertEquals("Again" to "Singer", it.title to it.channelName)
            assertEquals(OfflineStatus.DONE.name to file.absolutePath, it.status to it.location)
        }
        // Asked for again in the normal player: it stays a song from there.
        vm.enqueue(DownloadTarget("dlagainAAA1", "Singer - Again (Official Video)", "SingerVEVO", isMusic = true))
        settle(maxMs = 300)
        assertTrue(row("dlagainAAA1")!!.fromMusicTab)
        assertEquals("Again", row("dlagainAAA1")!!.title)

        // A smart download asked for in the normal player becomes a regular download, still a
        // song, with the names it had.
        val smart = download("dlsmartAAA1", OfflineOrigin.SMART, fromMusicTab = true)
            .copy(title = "Smart song", channelName = "Singer - Topic", location = "")
        runBlocking { dao.upsertItem(smart) }
        vm.enqueue(DownloadTarget("dlsmartAAA1", "Singer - Smart song (Official Video)", "SingerVEVO", isMusic = true))
        settle({ row("dlsmartAAA1")?.origin == OfflineOrigin.MANUAL.name })
        row("dlsmartAAA1")!!.let {
            assertTrue(it.fromMusicTab)
            assertEquals("Smart song" to "Singer - Topic", it.title to it.channelName)
            assertEquals(OfflineStatus.QUEUED.name, it.status)
        }
        // A smart download of a music video (no song) asked for in the normal player: no song either.
        val smartVideo = download("dlsmartBBB1", OfflineOrigin.SMART, fromMusicTab = false)
            .copy(title = "Singer - Video (Official Video)", channelName = "SingerVEVO", location = "")
        runBlocking { dao.upsertItem(smartVideo) }
        vm.enqueue(DownloadTarget("dlsmartBBB1", "Singer - Video (Official Video)", "SingerVEVO", isMusic = true))
        settle({ row("dlsmartBBB1")?.origin == OfflineOrigin.MANUAL.name })
        assertFalse(row("dlsmartBBB1")!!.fromMusicTab)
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
