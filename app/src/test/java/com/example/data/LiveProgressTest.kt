package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ui.SubscriptionChips
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A stream live now has no length and no resume point: its live window (often an hour, the media
 * element's duration) is never stored as its length, and it is never "Continue watching".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveProgressTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `a live stream keeps no length, position or watched share`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val repo = LibraryRepository(db.libraryDao()) { 10_000L }
        // What an older build stored from the live window, then the same stream watched again.
        repo.rememberVideo("live0000001", "Live now", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 3600, 0, false)
        repo.recordProgress("live0000001", 60, 3600, false, newSession = true)
        repo.rememberVideo("live0000001", "Live now", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 3600, 0, false, live = true)
        repo.recordProgress("live0000001", 120, 3600, false, newSession = true, live = true)
        val entry = db.libraryDao().getWatchEntry("live0000001")!!
        assertEquals(0, entry.durationSec)
        assertEquals(0, entry.positionSec)
        assertEquals(0f, entry.watchedFraction, 0f)
        assertEquals(2, entry.playCount)
        assertEquals(0, db.libraryDao().getVideo("live0000001")!!.durationSec)
        // Listed in History, never offered to continue (You tab, Subscriptions chip, resume).
        val listed = repo.recentHistory(5).single()
        assertEquals("live0000001", listed.videoId)
        assertEquals(0, listed.durationSec)
        assertFalse(SubscriptionChips.isInProgress(entry))
        // Watched, though: the Subscriptions tab's Unwatched chip leaves it out.
        assertFalse(SubscriptionChips.isUnwatched(entry))
        assertEquals(0, ResumeRule.resumeAt(entry.positionSec, entry.durationSec, entry.watchedFraction, false))
        db.close()
    }

    @Test
    fun `a finished stream is an ordinary video`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val repo = LibraryRepository(db.libraryDao()) { 10_000L }
        repo.rememberVideo("vod00000001", "Streamed", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 5400, 0, false)
        repo.recordProgress("vod00000001", 1200, 5400, false, newSession = true)
        val entry = db.libraryDao().getWatchEntry("vod00000001")!!
        assertEquals(5400, entry.durationSec)
        assertTrue(SubscriptionChips.isInProgress(entry))
        db.close()
    }

    @Test
    fun `the player's state gives a live stream no length`() {
        val live = WebVideoState(videoId = "live0000001", lengthSec = 0, durationSec = 3600, isLive = true)
        assertEquals(0, live.bestDurationSec)
        assertEquals(3600, live.copy(isLive = false).bestDurationSec)
        assertEquals(5400, WebVideoState(videoId = "vod00000001", lengthSec = 5400, durationSec = 5401).bestDurationSec)
    }
}
