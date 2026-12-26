package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.sync.SyncRecorder
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
 * The one-time pass that gives YouTube back the playlists older versions stored as YouTube
 * Music's (LegacyPlaylistKinds), and the app's backup file marking its kinds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyPlaylistKindsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private val recorded = ArrayList<Long>()
    /** Makes recording throw, as a failing pass would. */
    private var failRecording = false
    private val recorder = object : SyncRecorder {
        override suspend fun playlistChanged(localId: Long) {
            check(!failRecording) { "recording failed" }
            recorded += localId
        }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private companion object {
        /** When the view model that runs the pass was made (its `madeAt`). */
        const val START = 3_000L
    }

    /** A new process: a new repository on the same database; its clock reads [at]. */
    private fun repo(at: Long = 5_000L) = LibraryRepository(db.libraryDao(), recorder) { at }

    /** A playlist as an older version stored it (kind from the video's isMusic). */
    private suspend fun oldPlaylist(name: String, kind: PlaylistKind, builtIn: String? = null, createdAt: Long = 1_000L): Long =
        db.libraryDao().insertPlaylist(PlaylistEntity(name = name, kind = kind.name, builtIn = builtIn, createdAt = createdAt))

    private val kindPrefs get() = context.getSharedPreferences(LegacyPlaylistKinds.PREFS, Context.MODE_PRIVATE)

    private suspend fun kindOf(id: Long) = db.libraryDao().getPlaylist(id)!!.kind

    @Test
    fun `music playlists become YouTube's once`() = runBlocking {
        val songs = oldPlaylist("Songs", PlaylistKind.MUSIC)
        val videos = oldPlaylist("Videos", PlaylistKind.VIDEO)
        val more = oldPlaylist("More songs", PlaylistKind.MUSIC)
        assertFalse(LegacyPlaylistKinds.done(context))

        assertEquals(2, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("VIDEO", kindOf(songs))
        assertEquals("VIDEO", kindOf(more))
        assertEquals("VIDEO", kindOf(videos))
        // Each changed playlist is recorded for sync (its pl record carries the kind), no other.
        assertEquals(listOf(songs, more), recorded)
        assertTrue(LegacyPlaylistKinds.done(context))
    }

    @Test
    fun `built-in lists are left alone`() = runBlocking {
        // Built-in lists are always stored VIDEO; one stored otherwise would still not be touched.
        val liked = oldPlaylist("Liked videos", PlaylistKind.MUSIC, BuiltInPlaylist.LIKED.name)
        val later = oldPlaylist("Watch later", PlaylistKind.VIDEO, BuiltInPlaylist.WATCH_LATER.name)

        assertEquals(0, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("MUSIC", kindOf(liked))
        assertEquals("VIDEO", kindOf(later))
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `a second start changes nothing`() = runBlocking {
        val songs = oldPlaylist("Songs", PlaylistKind.MUSIC)
        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo(), START))
        recorded.clear()
        // A MUSIC row that appears later (a synced or restored one) is not the pass's business.
        val synced = oldPlaylist("From elsewhere", PlaylistKind.MUSIC)

        assertEquals(0, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("VIDEO", kindOf(songs))
        assertEquals("MUSIC", kindOf(synced))
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `a music playlist made after the pass stays music`() = runBlocking {
        LegacyPlaylistKinds.runOnce(context, repo(), START)
        // The Music tab's "+" after the update.
        val mix = repo().createPlaylist("Mix", PlaylistKind.MUSIC)
        recorded.clear()

        LegacyPlaylistKinds.runOnce(context, repo(), START)

        assertEquals("MUSIC", kindOf(mix))
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `a music playlist made before the pass reads is kept`() = runBlocking {
        // The view model started at START; its pass (off the main thread) has not read the table
        // yet when a YouTube Music playlist is made, in the same millisecond and later, and one
        // made on another device after START arrives by sync (it keeps its own createdAt).
        val old = oldPlaylist("Songs", PlaylistKind.MUSIC)
        val sameMs = repo(at = START).createPlaylist("Same moment", PlaylistKind.MUSIC)
        val later = repo(at = START + 2_000L).createPlaylist("Mix", PlaylistKind.MUSIC)
        val synced = oldPlaylist("From the laptop", PlaylistKind.MUSIC, createdAt = START + 1L)
        recorded.clear()

        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("VIDEO", kindOf(old))
        assertEquals("MUSIC", kindOf(sameMs))
        assertEquals("MUSIC", kindOf(later))
        assertEquals("MUSIC", kindOf(synced))
        assertEquals(listOf(old), recorded)
    }

    @Test
    fun `a failed pass keeps its first start for the next try`() = runBlocking {
        val old = oldPlaylist("Songs", PlaylistKind.MUSIC)
        failRecording = true
        assertEquals(0, LegacyPlaylistKinds.runOnce(context, repo(), START))
        assertFalse(LegacyPlaylistKinds.done(context))
        assertEquals(START, kindPrefs.getLong(LegacyPlaylistKinds.BEFORE_KEY, 0L))
        failRecording = false
        // Made with this version in the session whose pass failed.
        val mix = repo(at = START + 60_000L).createPlaylist("Mix", PlaylistKind.MUSIC)

        // The next start (a later view model) tries again with the first start's time.
        LegacyPlaylistKinds.runOnce(context, repo(), START + 120_000L)

        assertTrue(LegacyPlaylistKinds.done(context))
        assertEquals("VIDEO", kindOf(old))
        assertEquals("MUSIC", kindOf(mix))
    }

    @Test
    fun `the earliest start is used`() = runBlocking {
        // A second view model's pass ran first and failed, storing its later start; the first
        // view model's pass then runs with its own, earlier one.
        kindPrefs.edit().putLong(LegacyPlaylistKinds.BEFORE_KEY, START + 3_000L).commit()
        val old = oldPlaylist("Songs", PlaylistKind.MUSIC)
        val mix = oldPlaylist("Mix", PlaylistKind.MUSIC, createdAt = START + 1_000L)

        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("VIDEO", kindOf(old))
        assertEquals("MUSIC", kindOf(mix))
        assertEquals(START, kindPrefs.getLong(LegacyPlaylistKinds.BEFORE_KEY, 0L))
    }

    @Test
    fun `the earliest start of the process is used`() = runBlocking {
        // Two view models in one process: the first was made at START, the second later, and the
        // second's pass takes the lock first (nothing stored yet).
        LegacyPlaylistKinds.noteStart(START)
        LegacyPlaylistKinds.noteStart(START + 5_000L)
        val old = oldPlaylist("Songs", PlaylistKind.MUSIC)
        // Made in the first view model's session.
        val mix = repo(at = START + 1_000L).createPlaylist("Mix", PlaylistKind.MUSIC)
        recorded.clear()

        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo(), START + 5_000L))

        assertEquals("VIDEO", kindOf(old))
        assertEquals("MUSIC", kindOf(mix))
        assertEquals(listOf(old), recorded)
        assertEquals(START, kindPrefs.getLong(LegacyPlaylistKinds.BEFORE_KEY, 0L))
    }

    @Test
    fun `a playlist from a wrong clock is turned too`() = runBlocking {
        // An older version's playlist dated more than a day after this start: the clock is behind
        // now (or was ahead then). It was not made since, and would otherwise refuse YouTube videos.
        val future = oldPlaylist("Songs", PlaylistKind.MUSIC, createdAt = START + LegacyPlaylistKinds.CLOCK_FAULT_MS + 1L)
        // Up to a day after the start counts as made since (strict, as the start itself).
        val edge = oldPlaylist("Edge", PlaylistKind.MUSIC, createdAt = START + LegacyPlaylistKinds.CLOCK_FAULT_MS)
        val mix = repo(at = START + 1_000L).createPlaylist("Mix", PlaylistKind.MUSIC)
        recorded.clear()

        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo(), START))

        assertEquals("VIDEO", kindOf(future))
        assertEquals("MUSIC", kindOf(edge))
        assertEquals("MUSIC", kindOf(mix))
        assertEquals(listOf(future), recorded)
        assertTrue(LegacyPlaylistKinds.done(context))
        // A YouTube video now goes into it.
        assertTrue(repo().addToPlaylist(future, "vid00000001", PlaylistKind.VIDEO))
    }

    @Test
    fun `old backups restore music playlists as YouTube's`() = runBlocking {
        val prefs = UserPreferencesRepository(context)
        // Written by this version: marked, so a YouTube Music playlist stays one.
        repo().createPlaylist("Mix", PlaylistKind.MUSIC)
        val json = BackupManager(db, prefs) { 10_000L }.export()
        assertTrue(JSONObject(json).getBoolean(BackupManager.KINDS_BY_SURFACE))
        val to = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        BackupManager(to, prefs) { 20_000L }.import(json, ImportMode.REPLACE)
        assertEquals("MUSIC", to.libraryDao().allPlaylists().single { it.name == "Mix" }.kind)

        // From an older version (no marker): its MUSIC came from a music video's isMusic.
        val older = """{"app":"StreamShield","format":1,"playlists":[
            {"name":"Songs","kind":"MUSIC","builtIn":null,"createdAt":1,"items":["vid00000001"]},
            {"name":"Videos","kind":"VIDEO","builtIn":null,"createdAt":2,"items":[]}]}"""
        BackupManager(to, prefs) { 30_000L }.import(older, ImportMode.MERGE)
        val byName = to.libraryDao().allPlaylists().associateBy { it.name }
        assertEquals("VIDEO", byName.getValue("Songs").kind)
        assertEquals("VIDEO", byName.getValue("Videos").kind)
        assertEquals("MUSIC", byName.getValue("Mix").kind)
        to.close()
    }
}
