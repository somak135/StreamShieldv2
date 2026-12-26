package com.example.ui

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.BuiltInPlaylist
import com.example.data.LibraryRepository
import com.example.data.PlaylistKind
import com.example.data.PlaylistKindRule
import com.example.data.StreamShieldDatabase
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Save sheets and the Music tab's playlists in the view model: a song's Save to playlist
 * (YouTube Music's ⋮) opens the app's sheet, playlists are made of the sheet's kind and take
 * nothing of the other kind, the Music tab lists YouTube Music's, the You tab's Liked videos
 * leave the liked songs out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicPlaylistsVmTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private val chan = "UC" + "p".repeat(22)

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

    private val repo get() = LibraryRepository(StreamShieldDatabase.getInstance(app).libraryDao())

    private fun playlistNamed(name: String) = runBlocking { repo.playlists.first().firstOrNull { it.name == name } }
    private fun itemsOf(id: Long) = runBlocking { repo.playlistVideos(id).first().map { it.videoId } }

    @Test
    fun `a song's Save opens the music sheet`() {
        val vm = newViewModel()
        val song = com.example.browser.BrowserController.parseMusicSave(
            """{"id":"saveSong001","title":"A song","artist":"Artist","channelId":"$chan","dur":201}"""
        )!!
        vm.onMusicSave(song)
        val target = vm.musicSaveTarget.value!!
        assertEquals("saveSong001", target.videoId)
        assertEquals("A song", target.title)
        assertEquals("Artist", target.channelName)
        assertEquals(201, target.durationSec)
        assertTrue(target.isMusic)
        vm.closeMusicSave()
        assertNull(vm.musicSaveTarget.value)
        // A bare id works too; anything else is no song.
        assertEquals("saveSong002", com.example.browser.BrowserController.parseMusicSave("saveSong002")!!.videoId)
        assertNull(com.example.browser.BrowserController.parseMusicSave("""{"id":"bad"}"""))
        assertNull(com.example.browser.BrowserController.parseMusicSave(""))
    }

    @Test
    fun `sheets make and fill playlists of their kind`() {
        val vm = newViewModel()
        val song = DownloadTarget("kindSong001", "Song", "Artist", chan, 200, isMusic = true, fromMusicTab = true)
        val video = DownloadTarget("kindVideo01", "Video", "Channel", chan, 600)
        vm.createPlaylistWith(song, "VmSongs", PlaylistKind.MUSIC)
        vm.createPlaylistWith(video, "VmVideos", PlaylistKind.VIDEO)
        settle({ playlistNamed("VmSongs") != null && playlistNamed("VmVideos") != null })
        val songs = playlistNamed("VmSongs")!!
        val videos = playlistNamed("VmVideos")!!
        assertEquals(PlaylistKind.MUSIC.name, songs.kind)
        assertEquals(PlaylistKind.VIDEO.name, videos.kind)
        settle({ itemsOf(songs.id).isNotEmpty() && itemsOf(videos.id).isNotEmpty() })
        // The music sheet cannot put a song into the YouTube list, nor YouTube's sheet a video into the music one.
        vm.toggleInPlaylist(song, videos.id, currentlyIn = false, kind = PlaylistKind.MUSIC)
        vm.toggleInPlaylist(video, songs.id, currentlyIn = false, kind = PlaylistKind.VIDEO)
        vm.toggleInPlaylist(DownloadTarget("kindSong002", "Song 2", "Artist", chan, 180, isMusic = true), songs.id, false, PlaylistKind.MUSIC)
        settle({ itemsOf(songs.id).size == 2 })
        Thread.sleep(200)
        settle({ false }, maxMs = 300)
        assertEquals(listOf("kindSong001", "kindSong002"), itemsOf(songs.id))
        assertEquals(listOf("kindVideo01"), itemsOf(videos.id))
        // The You tab's New playlist is a YouTube one; the Music tab's a YouTube Music one.
        vm.createPlaylist("VmYouList")
        vm.createMusicPlaylist("VmMusicList")
        settle({ playlistNamed("VmYouList") != null && playlistNamed("VmMusicList") != null })
        assertEquals(PlaylistKind.VIDEO.name, playlistNamed("VmYouList")!!.kind)
        assertEquals(PlaylistKind.MUSIC.name, playlistNamed("VmMusicList")!!.kind)
    }

    @Test
    fun `the Music tab lists only music playlists`() {
        val vm = newViewModel()
        val job = vm.viewModelScope.launch { vm.musicPlaylists.collect {} }
        runBlocking {
            val songs = repo.createPlaylist("ShelfSongs", PlaylistKind.MUSIC)
            repo.createPlaylist("ShelfVideos", PlaylistKind.VIDEO)
            repo.rememberVideo("shelfSong01", "One", chan, "Artist", 200, 0, isMusic = true)
            repo.rememberVideo("shelfSong02", "Two", chan, "Artist", 100, 0, isMusic = true)
            repo.addToPlaylist(songs, "shelfSong01", PlaylistKind.MUSIC)
            repo.addToPlaylist(songs, "shelfSong02", PlaylistKind.MUSIC)
        }
        settle({ vm.musicPlaylists.value.any { it.name == "ShelfSongs" && it.songCount == 2 } })
        val names = vm.musicPlaylists.value.map { it.name }
        assertTrue("ShelfSongs" in names)
        assertTrue("ShelfVideos" !in names)
        val card = vm.musicPlaylists.value.first { it.name == "ShelfSongs" }
        assertEquals(300, card.totalSec)
        assertEquals(listOf("shelfSong01", "shelfSong02"), card.coverIds)
        // ... and the You tab only YouTube's.
        val all = runBlocking { repo.playlists.first() }
        val you = PlaylistKindRule.youTab(all).map { it.name }
        assertTrue("ShelfVideos" in you && "ShelfSongs" !in you)
        // Opening one shows it over the Music tab's home; Back closes it.
        vm.openMusicPlaylist(card.id)
        assertEquals(MusicListRoute.Playlist(card.id), vm.musicList.value)
        vm.closeMusicList()
        assertNull(vm.musicList.value)
        vm.openLikedSongs()
        assertEquals(MusicListRoute.LikedSongs, vm.musicList.value)
        job.cancel()
    }

    @Test
    fun `the You tab's Liked videos leave songs out`() {
        val vm = newViewModel()
        runBlocking {
            repo.rememberVideo("lvSongX0001", "Song", chan, "Artist", 200, 0, isMusic = true)
            repo.rememberVideo("lvVideoX001", "Video", chan, "Channel", 600, 0, isMusic = false)
            repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "lvSongX0001", currentlyIn = false)
            repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "lvVideoX001", currentlyIn = false)
        }
        val likedId = runBlocking { repo.builtInPlaylistId(BuiltInPlaylist.LIKED) }
        var shown: List<String> = emptyList()
        val job = vm.viewModelScope.launch { vm.playlistItemsFlow(likedId).collect { list -> shown = list.map { it.videoId } } }
        settle({ "lvVideoX001" in shown })
        assertTrue("lvVideoX001" in shown)
        assertTrue("lvSongX0001" !in shown)
        job.cancel()
    }
}
