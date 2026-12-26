package com.example.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Music tab's Liked songs ([LibraryRepository.likedSongs]): liked and music, newest like first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LikedSongsTest {

    @Test
    fun `liked songs are the liked music, newest like first`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build()
        var clock = 1_000L
        val repo = LibraryRepository(db.libraryDao()) { clock }
        val chan = "UC" + "a".repeat(22)
        repo.rememberVideo("songOld0001", "Old song", chan, "Artist - Topic", 200, 0, isMusic = true)
        repo.rememberVideo("video000001", "A video", chan, "Channel", 600, 0, isMusic = false)
        repo.rememberVideo("songNew0001", "New song", chan, "Artist", 180, 0, isMusic = true)
        // A row not marked music, but played as music (its watch row says so).
        repo.rememberVideo("musicPlay01", "Played song", chan, "Artist", 190, 0, isMusic = false)
        repo.recordProgress("musicPlay01", 100, 190, isMusic = true, newSession = true)
        repo.rememberVideo("shortSong01", "A Short", chan, "Artist", 30, 0, isMusic = true, isShort = true)
        repo.rememberVideo("laterSong01", "Saved song", chan, "Artist", 200, 0, isMusic = true)

        repo.ensureBuiltInPlaylists()
        suspend fun likeAt(at: Long, id: String) {
            clock = at
            repo.toggleBuiltIn(BuiltInPlaylist.LIKED, id, currentlyIn = false)
        }
        likeAt(2_000L, "songOld0001")
        likeAt(3_000L, "video000001")
        likeAt(4_000L, "songNew0001")
        likeAt(5_000L, "musicPlay01")
        likeAt(6_000L, "shortSong01")
        likeAt(7_000L, "noRow000001")   // no video row: nothing to show
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "laterSong01", currentlyIn = false)

        val liked = repo.likedSongs().first()
        assertEquals(listOf("musicPlay01", "songNew0001", "songOld0001"), liked.map { it.videoId })
        assertEquals("New song", liked[1].title)
        assertEquals("Artist - Topic", liked[2].channelName)

        // A song moved to the top of Liked videos by hand still counts by when it was liked.
        val likedId = repo.builtInPlaylistId(BuiltInPlaylist.LIKED)
        db.libraryDao().setItemPosition(likedId, "songOld0001", -1)
        assertEquals(listOf("musicPlay01", "songNew0001", "songOld0001"), repo.likedSongs().first().map { it.videoId })

        // Unliked: gone; the limit keeps the newest.
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "songNew0001", currentlyIn = true)
        assertEquals(listOf("musicPlay01", "songOld0001"), repo.likedSongs().first().map { it.videoId })
        assertEquals(listOf("musicPlay01"), repo.likedSongs(limit = 1).first().map { it.videoId })
        db.close()
    }
}
