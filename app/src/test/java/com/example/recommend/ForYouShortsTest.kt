package com.example.recommend

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BuiltInPlaylist
import com.example.data.FeedItemEntity
import com.example.data.FeedbackType
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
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
 * For you reads which liked, saved and disliked videos are Shorts from the library (ForYouRule
 * version 8: their likes and dislikes count half): the Short mark on the video's row, or a
 * subscription feed that links the video as /shorts/ (which also marks the row when it is saved).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ForYouShortsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_767_000_000_000L
    private val chan = "UC" + "a".repeat(22)
    private val other = "UC" + "b".repeat(22)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `liked, saved and disliked Shorts in the library reach the rule as Shorts`() = runBlocking {
        val repo = LibraryRepository(db.libraryDao()) { now - day }
        // Liked in the Shorts tab (the row is marked), and a video liked as usual, same channel.
        repo.rememberVideo("short000001", "A Short", chan, "Chan", 30, 0, false, isShort = true)
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "short000001", currentlyIn = false)
        repo.rememberVideo("video000001", "A video", chan, "Chan", 600, 0, false)
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "video000001", currentlyIn = false)
        // Saved from the Shorts tab, then written again by something that does not know: still a Short.
        repo.rememberVideo("short000002", "Saved Short", chan, "Chan", 20, 0, false, isShort = true)
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "short000002", currentlyIn = false)
        repo.rememberVideo("short000002", "Saved Short", chan, "Chan", 20, 0, false)
        // Another channel: a disliked Short and a disliked video.
        repo.rememberVideo("short000003", "Disliked Short", other, "Other", 15, 0, false, isShort = true)
        repo.setFeedback("short000003", FeedbackType.DISLIKED, true)
        repo.rememberVideo("video000002", "Disliked video", other, "Other", 600, 0, false)
        repo.setFeedback("video000002", FeedbackType.DISLIKED, true)
        // Liked before its channel's feed said it is a Short: the feed marks the row, and the mark
        // stays when the Short leaves the feed.
        repo.rememberVideo("short000004", "Feed Short", other, "Other", 0, 0, false)
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "short000004", currentlyIn = false)
        assertFalse(db.libraryDao().getVideo("short000004")!!.isShort)
        repo.saveChannelFeed(other, "Other", listOf(FeedItemEntity("short000004", other, "Other", "Feed Short", now - 2 * day, 0, isShort = true)))
        assertTrue(db.libraryDao().getVideo("short000004")!!.isShort)
        repo.saveChannelFeed(other, "Other", emptyList())
        assertTrue(db.libraryDao().getVideo("short000004")!!.isShort)
        // A row from before rows were marked, its feed saved before this version: the feed tells.
        repo.rememberVideo("short000006", "Old Short", chan, "Chan", 0, 0, false)
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "short000006", currentlyIn = false)
        db.libraryDao().replaceFeedForChannel(chan, listOf(FeedItemEntity("short000006", chan, "Chan", "Old Short", now - 2 * day, 0, isShort = true)))
        assertFalse(db.libraryDao().getVideo("short000006")!!.isShort)

        val user = ForYouRepository(context) { db }.userSignals(now)
        val byId = user.watches.associateBy { it.videoId }
        val likedShort = byId.getValue("short000001")
        assertTrue(likedShort.liked && likedShort.isShort)
        val likedVideo = byId.getValue("video000001")
        assertTrue(likedVideo.liked && !likedVideo.isShort)
        val savedShort = byId.getValue("short000002")
        assertTrue(savedShort.saved && savedShort.isShort)
        assertTrue(byId.getValue("short000004").isShort)
        assertTrue(byId.getValue("short000006").isShort)
        assertEquals(listOf(false, true), user.dislikedChannels.getValue(other).map { it.isShort }.sorted())
        assertTrue(user.dislikedChannels.getValue(other).all { it.at == now - day })

        // What that does to the rule: the channel gets 1 + 0.5 for its two likes (not 2), the other
        // channel 0.5 for its liked Short; 1.5 disliked videos do not leave it out.
        val raw = ForYouRule.rawChannelScores(user.watches, emptySet(), emptySet(), now)
        assertEquals(1.5, raw.getValue(chan), 1e-9)
        assertEquals(0.5, raw.getValue(other), 1e-9)
        assertEquals(emptySet<String>(), ForYouRule.leftOutByDislikes(user.dislikedChannels))
        val fade = ForYouRule.decay(day, ForYouRule.REJECTION_HALF_LIFE_DAYS)
        assertEquals(0.25 * 1.5 * fade, ForYouRule.rejectionPenalty(ForYouRule.fadedDislikes(user.dislikedChannels, now).getValue(other), 0.0), 1e-9)
        // One more disliked Short: 2, left out.
        repo.rememberVideo("short000005", "Another Short", other, "Other", 15, 0, false, isShort = true)
        repo.setFeedback("short000005", FeedbackType.DISLIKED, true)
        val again = ForYouRepository(context) { db }.userSignals(now)
        assertEquals(setOf(other), ForYouRule.leftOutByDislikes(again.dislikedChannels))
    }
}
