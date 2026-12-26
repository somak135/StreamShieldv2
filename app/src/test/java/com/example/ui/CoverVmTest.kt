package com.example.ui

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.OfflineItemEntity
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.service.BackgroundPlaybackService
import com.example.testing.HangGuard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The song's cover reaches the playback service: a song names itself and the page's artwork (a
 * download its saved picture), a video names nothing, and the artwork arriving later sends one
 * more update, not one per report.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoverVmTest {

    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        settle({ vm.preferencesLoaded.value })
        return vm
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun updates(): List<Intent> {
        val out = ArrayList<Intent>()
        while (true) {
            val next = shadowOf(app).nextStartedService ?: break
            if (next.component?.className == BackgroundPlaybackService::class.java.name && next.action == BackgroundPlaybackService.ACTION_UPDATE) out.add(next)
        }
        return out
    }

    private fun Intent.coverId() = getStringExtra(BackgroundPlaybackService.EXTRA_COVER_ID)
    private fun Intent.coverArt() = getStringExtra(BackgroundPlaybackService.EXTRA_COVER_ART)
    private fun Intent.coverFile() = getStringExtra(BackgroundPlaybackService.EXTRA_COVER_FILE)

    @Test
    fun `a song's cover goes to the service, a video's does not`() {
        val vm = newViewModel()
        updates()
        val at = System.currentTimeMillis()
        val art = "https://yt3.googleusercontent.com/abc=w544-h544-l90-rj"
        val song = WebVideoState(videoId = "covSongA001", url = "https://music.youtube.com/watch?v=covSongA001",
            title = "A song", channel = "Artist", lengthSec = 231, isPlaying = true, anchorMs = 0L, anchorAt = at, anchorRate = 1f)
        // The page's title before its player response: no artwork yet.
        vm.onVideoState(song)
        settle()
        val first = updates()
        assertEquals(1, first.size)
        assertEquals("covSongA001", first[0].coverId())
        assertEquals("", first[0].coverArt())
        // The artwork arrives: one update, then steady reports send nothing.
        vm.onVideoState(song.copy(artUrl = art))
        vm.onVideoState(song.copy(artUrl = art, positionSec = 10, frameShown = true))
        vm.onVideoState(song.copy(artUrl = art, positionSec = 20, frameShown = true))
        settle()
        val withArt = updates()
        assertEquals(1, withArt.size)
        assertEquals(art, withArt[0].coverArt())

        // A video, even with a picture in its state: no cover.
        vm.onVideoState(WebVideoState(videoId = "covVideo001", url = "https://m.youtube.com/watch?v=covVideo001",
            title = "A video", channel = "Channel", lengthSec = 600, isPlaying = true, anchorMs = 0L, anchorAt = at + 1, anchorRate = 1f,
            artUrl = "https://i.ytimg.com/vi/covVideo001/hq720.jpg"))
        settle()
        val video = updates()
        assertEquals(1, video.size)
        assertEquals("", video[0].coverId())
        assertEquals("", video[0].coverArt())
    }

    @Test
    fun `a downloaded song names its saved picture`() {
        val vm = newViewModel()
        updates()
        val item = OfflineItemEntity(id = "covSongB001:a", videoId = "covSongB001", title = "B song", channelId = "UCx",
            channelName = "Artist", durationSec = 180, isMusic = true, audioOnly = true, targetHeight = 0, qualityLabel = "",
            origin = "MANUAL", status = "DONE", totalBytes = 1L, downloadedBytes = 1L, location = "/x/b.m4a", mimeType = "audio/mp4",
            error = "", createdAt = 1L, completedAt = 1L, smartSection = "", smartRank = 0)
        vm.onVideoState(WebVideoState.ofDownload(item, durationSec = 180, positionSec = 0, isPlaying = true, ended = false,
            anchorMs = 0L, anchorAt = System.currentTimeMillis(), anchorRate = 1f))
        settle()
        val sent = updates()
        assertEquals(1, sent.size)
        assertEquals("covSongB001", sent[0].coverId())
        assertTrue(sent[0].coverFile().orEmpty().replace('\\', '/').endsWith("/thumbs/covSongB001.jpg"))
    }

    @Test
    fun `the page's artwork is read from the state`() {
        val s = com.example.browser.BrowserController.parseState(org.json.JSONObject(
            """{"videoId":"abc","art":"https://yt3.googleusercontent.com/x=w544-h544"}"""
        ))!!
        assertEquals("https://yt3.googleusercontent.com/x=w544-h544", s.artUrl)
        assertEquals("", com.example.browser.BrowserController.parseState(org.json.JSONObject("""{"videoId":"abc"}"""))!!.artUrl)
    }
}
