package com.example.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.annotation.Config

/**
 * YouTube's and YouTube Music's playlists are never mixed (PlaylistKindRule, the owner's decision
 * of 26 Dec 2026): what a playlist takes follows the surface it is saved from; the You tab shows
 * YouTube's lists and Liked videos without the liked songs; the Music tab its own lists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaylistKindsTest {

    private lateinit var db: StreamShieldDatabase
    private lateinit var repo: LibraryRepository
    private var clock = 1_000L
    private val chan = "UC" + "k".repeat(22)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build()
        repo = LibraryRepository(db.libraryDao()) { clock }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun items(id: Long) = repo.playlistVideos(id).first().map { it.videoId }

    @Test
    fun `adds follow the surface kind`() = runBlocking {
        val videos = repo.createPlaylist("Videos", PlaylistKind.VIDEO)
        val songs = repo.createPlaylist("Songs", PlaylistKind.MUSIC)
        assertTrue(repo.addToPlaylist(videos, "video000001", PlaylistKind.VIDEO))
        assertTrue(repo.addToPlaylist(songs, "song0000001", PlaylistKind.MUSIC))
        // A YouTube video into a YouTube Music playlist, a song into a YouTube one: refused.
        assertFalse(repo.addToPlaylist(songs, "video000002", PlaylistKind.VIDEO))
        assertFalse(repo.addToPlaylist(videos, "song0000002", PlaylistKind.MUSIC))
        assertEquals(listOf("video000001"), items(videos))
        assertEquals(listOf("song0000001"), items(songs))
        // A playlist that is gone takes nothing.
        assertFalse(repo.addToPlaylist(9_999L, "video000003", PlaylistKind.VIDEO))
    }

    @Test
    fun `built-in lists take what they should`() = runBlocking {
        repo.ensureBuiltInPlaylists()
        val later = repo.builtInPlaylistId(BuiltInPlaylist.WATCH_LATER)
        val liked = repo.builtInPlaylistId(BuiltInPlaylist.LIKED)
        // Watch later stays a YouTube list.
        assertFalse(repo.addToPlaylist(later, "song0000001", PlaylistKind.MUSIC))
        assertFalse(repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "song0000001", currentlyIn = false, from = PlaylistKind.MUSIC))
        assertTrue(repo.addToPlaylist(later, "video000001", PlaylistKind.VIDEO))
        // Liked takes both (YouTube's likes and liked songs).
        assertTrue(repo.addToPlaylist(liked, "video000002", PlaylistKind.VIDEO))
        assertTrue(repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "song0000002", currentlyIn = false, from = PlaylistKind.MUSIC))
        assertEquals(listOf("video000001"), items(later))
        assertEquals(listOf("video000002", "song0000002"), items(liked))
    }

    @Test
    fun `a playlist keeps the kind it was made with`() = runBlocking {
        val songs = repo.createPlaylist("Road trip", PlaylistKind.MUSIC)
        repo.renamePlaylist(songs, "Road trip 2")
        assertEquals(PlaylistKind.MUSIC, PlaylistKind.of(db.libraryDao().getPlaylist(songs)!!.kind))
        assertEquals("Road trip 2", repo.playlistName(songs))
        // An unknown stored kind reads as YouTube's.
        assertEquals(PlaylistKind.VIDEO, PlaylistKind.of("SOMETHING"))
        assertEquals(PlaylistKind.VIDEO, PlaylistKind.of(null))
    }

    @Test
    fun `the Liked list splits into videos and songs`() = runBlocking {
        repo.rememberVideo("song0000001", "A song", chan, "Artist - Topic", 200, 0, isMusic = true)
        repo.rememberVideo("video000001", "A video", chan, "Channel", 600, 0, isMusic = false)
        // Played as music (its watch row says so): a song.
        repo.rememberVideo("played00001", "Played", chan, "Artist", 190, 0, isMusic = false)
        repo.recordProgress("played00001", 100, 190, isMusic = true, newSession = true)
        // A music Short stays with the videos (the Music tab leaves Shorts out).
        repo.rememberVideo("short000001", "Short", chan, "Artist", 30, 0, isMusic = true, isShort = true)
        repo.ensureBuiltInPlaylists()
        for (id in listOf("song0000001", "video000001", "played00001", "short000001", "norow000001")) {
            clock += 1_000
            repo.toggleBuiltIn(BuiltInPlaylist.LIKED, id, currentlyIn = false)
        }
        val songs = repo.likedSongs().first().map { it.videoId }.toSet()
        val videos = repo.likedVideos().first().map { it.videoId }
        assertEquals(setOf("song0000001", "played00001"), songs)
        assertEquals(listOf("video000001", "short000001", "norow000001"), videos)
        // Every like is in exactly one of the two.
        assertTrue(songs.intersect(videos.toSet()).isEmpty())
        // The You tab's card counts the videos only, and shows the first video; the list itself
        // (read for the ViewModel's whole life, from the playlist tables only) counts every like.
        val liked = repo.youTabPlaylists.first().first { it.builtIn == BuiltInPlaylist.LIKED.name }
        assertEquals(3, liked.itemCount)
        assertEquals("video000001", liked.firstVideoId)
        assertEquals(5, repo.playlists.first().first { it.builtIn == BuiltInPlaylist.LIKED.name }.itemCount)
    }

    @Test
    fun `the You tab and the sheets list their kind`() = runBlocking {
        repo.ensureBuiltInPlaylists()
        repo.createPlaylist("Videos", PlaylistKind.VIDEO)
        clock += 1
        repo.createPlaylist("Songs", PlaylistKind.MUSIC)
        val all = repo.playlists.first()
        assertEquals(listOf("Watch later", "Liked videos", "Videos"), PlaylistKindRule.youTab(all).map { it.name })
        assertEquals(listOf("Watch later", "Videos"), PlaylistKindRule.shownIn(all, PlaylistKind.VIDEO, withWatchLater = true).map { it.name })
        assertEquals(listOf("Videos"), PlaylistKindRule.shownIn(all, PlaylistKind.VIDEO, withWatchLater = false).map { it.name })
        assertEquals(listOf("Songs"), PlaylistKindRule.shownIn(all, PlaylistKind.MUSIC, withWatchLater = true).map { it.name })
    }

    @Test
    fun `music playlist entries are the music lists in order`() = runBlocking {
        repo.rememberVideo("song0000001", "One", chan, "Artist", 200, 0, isMusic = true)
        repo.rememberVideo("song0000002", "Two", chan, "Artist", 100, 0, isMusic = true)
        val videos = repo.createPlaylist("Videos", PlaylistKind.VIDEO)
        val songs = repo.createPlaylist("Songs", PlaylistKind.MUSIC)
        repo.addToPlaylist(videos, "video000001", PlaylistKind.VIDEO)
        repo.addToPlaylist(songs, "song0000002", PlaylistKind.MUSIC)
        repo.addToPlaylist(songs, "song0000001", PlaylistKind.MUSIC)
        repo.addToPlaylist(songs, "unknown0001", PlaylistKind.MUSIC)
        val entries = repo.musicPlaylistEntries.first()
        assertEquals(listOf("song0000002", "song0000001", "unknown0001"), entries.map { it.videoId })
        assertEquals(listOf(100, 200, 0), entries.map { it.durationSec })
        assertTrue(entries.all { it.playlistId == songs })
    }

    @Test
    fun `a dragged song moves and the list is numbered again`() = runBlocking {
        val songs = repo.createPlaylist("Songs", PlaylistKind.MUSIC)
        for (id in listOf("song0000001", "song0000002", "song0000003", "song0000004")) repo.addToPlaylist(songs, id, PlaylistKind.MUSIC)
        repo.moveInPlaylistTo(repo.playlistVideos(songs).first(), 0, 2)
        assertEquals(listOf("song0000002", "song0000003", "song0000001", "song0000004"), items(songs))
        repo.moveInPlaylistTo(repo.playlistVideos(songs).first(), 3, 0)
        assertEquals(listOf("song0000004", "song0000002", "song0000003", "song0000001"), items(songs))
        assertEquals(listOf(0, 1, 2, 3), repo.playlistVideos(songs).first().map { it.position })
        // Out of range or onto itself: nothing.
        repo.moveInPlaylistTo(repo.playlistVideos(songs).first(), 1, 1)
        repo.moveInPlaylistTo(repo.playlistVideos(songs).first(), 5, 0)
        assertEquals(listOf("song0000004", "song0000002", "song0000003", "song0000001"), items(songs))
    }
}
