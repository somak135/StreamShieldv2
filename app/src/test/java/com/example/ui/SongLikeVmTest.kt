package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.StreamShieldDatabase
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.flow.first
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
 * Song likes: the thumb on YouTube Music's song screen (onPageLikeTap) keeps the song as music,
 * so it shows in the Music tab's Liked songs; the Music tab's menus add and remove it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SongLikeVmTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val chan = "UC" + "m".repeat(22)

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

    /** Runs the main looper (and waits for the IO threads) until [done] or 5 s. */
    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private val dao get() = StreamShieldDatabase.getInstance(app).libraryDao()
    private fun video(id: String) = runBlocking { dao.getVideo(id) }
    /** This test's liked songs (the database is the process's, shared with other tests). */
    private fun likedSongIds(prefix: String = "like") =
        runBlocking { dao.observeLikedSongs(100).first().map { it.videoId }.filter { it.startsWith(prefix) } }

    @Test
    fun `a song liked on its page is kept as music`() {
        val vm = newViewModel()
        vm.onVideoState(WebVideoState(videoId = "likeSongA01", url = "https://music.youtube.com/watch?v=likeSongA01",
            title = "A song", channel = "Artist", channelId = chan, isPlaying = true))
        vm.onPageLikeTap("likeSongA01", "like")
        settle({ "likeSongA01" in likedSongIds() })
        assertTrue(video("likeSongA01")!!.isMusic)
        assertEquals("A song", video("likeSongA01")!!.title)
        assertEquals(listOf("likeSongA01"), likedSongIds())
        settle({ vm.pageLikeState("likeSongA01") == "like" })
        assertEquals("like", vm.pageLikeState("likeSongA01"))

        // Autoplay moved on and the page's thumb was tapped before its state report came: still a song.
        Thread.sleep(600)   // taps closer than 0.5 s are taken as one
        vm.onPageLikeTap("likeSongB01", "like")
        settle({ "likeSongB01" in likedSongIds() })
        assertTrue(video("likeSongB01")!!.isMusic)
        assertEquals(listOf("likeSongB01", "likeSongA01"), likedSongIds())

        // Tapped again: unliked.
        Thread.sleep(600)
        vm.onPageLikeTap("likeSongA01", "like")
        settle({ "likeSongA01" !in likedSongIds() })
        assertEquals(listOf("likeSongB01"), likedSongIds())

        // A video liked on m.youtube is not a song.
        Thread.sleep(600)
        vm.onVideoState(WebVideoState(videoId = "likeVideo01", url = "https://m.youtube.com/watch?v=likeVideo01",
            title = "A video", channel = "Channel", channelId = chan, isPlaying = true))
        vm.onPageLikeTap("likeVideo01", "like")
        settle({ vm.pageLikeState("likeVideo01") == "like" })
        assertFalse(video("likeVideo01")!!.isMusic)
        assertEquals(listOf("likeSongB01"), likedSongIds())
    }

    @Test
    fun `the Music tab menus add and remove liked songs`() {
        val vm = newViewModel()
        val song = DownloadTarget("menuSong001", "Menu song", "Artist - Topic", chan, 180, isMusic = true, fromMusicTab = true)
        vm.toggleLikedSong(song)
        settle({ "menuSong001" in vm.likedIds.value })
        assertTrue(video("menuSong001")!!.isMusic)
        assertEquals(listOf("menuSong001"), likedSongIds("menu"))
        assertEquals("like", vm.pageLikeState("menuSong001"))

        vm.toggleLikedSong(song)
        settle({ "menuSong001" !in vm.likedIds.value })
        assertEquals(emptyList<String>(), likedSongIds("menu"))
        assertEquals("", vm.pageLikeState("menuSong001"))
    }
}
