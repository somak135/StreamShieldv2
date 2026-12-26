package com.example.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A download playing never renames a song the library has ([LibraryRepository.keepsNames]): its
 * title, channel and length stay YouTube Music's, and only blanks are filled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadDetailsTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StreamShieldDatabase::class.java)
        .allowMainThreadQueries().build()
    private val repo = LibraryRepository(db.libraryDao())
    private val ytTitle = "Queen \u2013 Bohemian Rhapsody (Official Video Remastered)"

    @After
    fun tearDown() = db.close()

    private fun row(id: String) = runBlocking { db.libraryDao().getVideo(id)!! }

    @Test
    fun `a download keeps a song's names`() = runBlocking {
        repo.rememberVideo("song0000001", "Bohemian Rhapsody", "UCq", "Queen", 360, 0, isMusic = true)
        repo.rememberVideo("song0000001", ytTitle, "UCo", "Queen Official", 359, 0, isMusic = true, fromDownload = true)
        row("song0000001").let {
            assertEquals(listOf("Bohemian Rhapsody", "UCq", "Queen"), listOf(it.title, it.channelId, it.channelName))
            assertEquals(360, it.durationSec)
        }
        // A download not marked music, of a row that is a song: kept too.
        repo.rememberVideo("song0000001", ytTitle, "UCo", "Queen Official", 359, 0, isMusic = false, fromDownload = true)
        assertEquals("Bohemian Rhapsody", row("song0000001").title)
        // YouTube Music's page itself still updates the row (not a download).
        repo.rememberVideo("song0000001", "Bohemian Rhapsody (Remastered 2011)", "UCq", "Queen", 355, 0, isMusic = true)
        assertEquals("Bohemian Rhapsody (Remastered 2011)" to 355, row("song0000001").let { it.title to it.durationSec })
    }

    @Test
    fun `a download fills only the blanks`() = runBlocking {
        // A row liked before its details were known.
        repo.rememberVideo("song0000002", "DURA!", "", "", 0, 0, isMusic = true)
        repo.rememberVideo("song0000002", "Daddy Yankee - Dura (Official Video)", "UCd", "Daddy Yankee", 119, 0, isMusic = true, fromDownload = true)
        row("song0000002").let {
            assertEquals(listOf("DURA!", "UCd", "Daddy Yankee"), listOf(it.title, it.channelId, it.channelName))
            assertEquals(119, it.durationSec)
        }
        // No row yet: the download's details.
        repo.rememberVideo("song0000003", "New song", "UCn", "Singer", 200, 0, isMusic = true, fromDownload = true)
        assertEquals("New song" to 200, row("song0000003").let { it.title to it.durationSec })
    }

    @Test
    fun `a download keeps a song's watched length`() = runBlocking {
        fun watch(id: String) = runBlocking { db.libraryDao().getWatchEntry(id)!! }
        // Played on YouTube Music (2:00), then from Downloads (the file says 1:59).
        repo.rememberVideo("song0000004", "DURA!", "UCd", "Daddy Yankee", 120, 0, isMusic = true)
        repo.recordProgress("song0000004", 30, 120, isMusic = true, newSession = true)
        repo.recordProgress("song0000004", 119, 119, isMusic = true, newSession = true, fromDownload = true)
        assertEquals(120, watch("song0000004").durationSec)
        assertEquals(2, watch("song0000004").playCount)
        // First played from Downloads: the song row's length, not the file's.
        repo.rememberVideo("song0000005", "Song", "UCs", "Singer", 200, 0, isMusic = true)
        repo.recordProgress("song0000005", 10, 199, isMusic = false, newSession = true, fromDownload = true)
        assertEquals(200, watch("song0000005").durationSec)
        // No length known anywhere: the file's.
        repo.recordProgress("song0000006", 10, 150, isMusic = true, newSession = true, fromDownload = true)
        assertEquals(150, watch("song0000006").durationSec)
        // A video's download and YouTube Music's page itself update the length as before.
        repo.rememberVideo("video000002", "Video", "UCv", "Channel", 600, 0, isMusic = false)
        repo.recordProgress("video000002", 10, 600, isMusic = false, newSession = true)
        repo.recordProgress("video000002", 10, 601, isMusic = false, newSession = true, fromDownload = true)
        assertEquals(601, watch("video000002").durationSec)
        repo.recordProgress("song0000004", 30, 121, isMusic = true, newSession = false)
        assertEquals(121, watch("song0000004").durationSec)
    }

    @Test
    fun `a video's download updates as before`() = runBlocking {
        // A video (not music) downloaded: YouTube's names either way, the file's length.
        repo.rememberVideo("video000001", "Old title", "UCv", "Channel", 600, 0, isMusic = false)
        repo.rememberVideo("video000001", "New title", "UCv", "Channel", 601, 0, isMusic = false, fromDownload = true)
        assertEquals("New title" to 601, row("video000001").let { it.title to it.durationSec })
    }
}
