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
    private val recorder = object : SyncRecorder {
        override suspend fun playlistChanged(localId: Long) {
            recorded += localId
        }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    /** A new process: a new repository on the same database. */
    private fun repo() = LibraryRepository(db.libraryDao(), recorder) { 5_000L }

    /** A playlist as an older version stored it (kind from the video's isMusic). */
    private suspend fun oldPlaylist(name: String, kind: PlaylistKind, builtIn: String? = null): Long =
        db.libraryDao().insertPlaylist(PlaylistEntity(name = name, kind = kind.name, builtIn = builtIn, createdAt = 1_000L))

    private suspend fun kindOf(id: Long) = db.libraryDao().getPlaylist(id)!!.kind

    @Test
    fun `music playlists become YouTube's once`() = runBlocking {
        val songs = oldPlaylist("Songs", PlaylistKind.MUSIC)
        val videos = oldPlaylist("Videos", PlaylistKind.VIDEO)
        val more = oldPlaylist("More songs", PlaylistKind.MUSIC)
        assertFalse(LegacyPlaylistKinds.done(context))

        assertEquals(2, LegacyPlaylistKinds.runOnce(context, repo()))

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

        assertEquals(0, LegacyPlaylistKinds.runOnce(context, repo()))

        assertEquals("MUSIC", kindOf(liked))
        assertEquals("VIDEO", kindOf(later))
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `a second start changes nothing`() = runBlocking {
        val songs = oldPlaylist("Songs", PlaylistKind.MUSIC)
        assertEquals(1, LegacyPlaylistKinds.runOnce(context, repo()))
        recorded.clear()
        // A MUSIC row that appears later (a synced or restored one) is not the pass's business.
        val synced = oldPlaylist("From elsewhere", PlaylistKind.MUSIC)

        assertEquals(0, LegacyPlaylistKinds.runOnce(context, repo()))

        assertEquals("VIDEO", kindOf(songs))
        assertEquals("MUSIC", kindOf(synced))
        assertTrue(recorded.isEmpty())
    }

    @Test
    fun `a music playlist made after the pass stays music`() = runBlocking {
        LegacyPlaylistKinds.runOnce(context, repo())
        // The Music tab's "+" after the update.
        val mix = repo().createPlaylist("Mix", PlaylistKind.MUSIC)
        recorded.clear()

        LegacyPlaylistKinds.runOnce(context, repo())

        assertEquals("MUSIC", kindOf(mix))
        assertTrue(recorded.isEmpty())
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
