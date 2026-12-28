package com.example.offline

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.data.UserPreferencesRepository
import com.example.testing.HangGuard
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Volume levelling of the user's own downloaded songs ([DownloadLoudness]): which downloads are
 * levelled, the kept values, the backfill of songs downloaded before, and the setting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadLoudnessTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val day = 24L * 60 * 60 * 1000

    private fun item(
        videoId: String,
        audioOnly: Boolean = true,
        isMusic: Boolean = true,
        origin: OfflineOrigin = OfflineOrigin.MANUAL,
        mimeType: String = "audio/ogg",
        done: Boolean = true,
        completedAt: Long = 1_000L
    ) = OfflineItemEntity(
        id = OfflineItemEntity.idFor(videoId, audioOnly),
        videoId = videoId,
        title = "Title",
        channelId = "UCartist",
        channelName = "Artist",
        durationSec = 200,
        isMusic = isMusic,
        audioOnly = audioOnly,
        targetHeight = if (audioOnly) 1 else 720,
        qualityLabel = "",
        origin = origin.name,
        status = if (done) OfflineStatus.DONE.name else OfflineStatus.QUEUED.name,
        totalBytes = 0L,
        downloadedBytes = 0L,
        location = "/x/$videoId",
        mimeType = mimeType,
        error = "",
        createdAt = 0L,
        completedAt = completedAt,
        smartSection = "",
        smartRank = 0
    )

    @Test
    fun onlySongDownloadsAreLevelled() {
        assertTrue(DownloadLoudness.levels(item("song0000001")))
        assertTrue(DownloadLoudness.levels(item("song0000002", origin = OfflineOrigin.SMART)))
        // Videos, also music videos with their picture, and audio of other videos: never.
        assertFalse(DownloadLoudness.levels(item("vid00000001", audioOnly = false)))
        assertFalse(DownloadLoudness.levels(item("vid00000002", audioOnly = false, isMusic = false)))
        assertFalse(DownloadLoudness.levels(item("talk0000001", isMusic = false)))
        // Songs saved for later are the up-next cache's.
        assertFalse(DownloadLoudness.levels(item("song0000003").copy(origin = UpNextCache.ORIGIN)))
    }

    @Test
    fun theSavedFormatComesFromTheFileType() {
        assertEquals(140, DownloadLoudness.itagOf(item("a", mimeType = "audio/mp4")))
        assertEquals(251, DownloadLoudness.itagOf(item("a", mimeType = "audio/webm")))
        assertEquals(251, DownloadLoudness.itagOf(item("a", mimeType = "audio/ogg")))
        assertNull(DownloadLoudness.itagOf(item("a", mimeType = "")))
    }

    @Test
    fun aKeptValueLevelsTheSongAsYouTubeMusicWould() {
        val store = DownloadLoudness(app)
        val song = item("keptSong001")
        assertNull(store.levelling(song))
        // 4 dB above YouTube Music's target of -7 LKFS.
        store.keep(song.id, -3.0)
        val (db, volume) = store.levelling(song)!!
        assertEquals(4.0, db, 1e-6)
        assertEquals(SongLoudness.volumeFor(4.0), volume, 1e-6f)
        // Quieter than the target: never made louder.
        store.keep(song.id, -12.0)
        assertEquals(1f, store.levelling(song)!!.second, 0f)
        // A video with a value (none is ever kept for one) still plays at 1.
        val video = item("keptSong001", audioOnly = false)
        store.keep(video.id, 0.0)
        assertNull(store.levelling(video))
        // Another instance (the downloader's) sees the same values.
        assertEquals(-12.0, DownloadLoudness(app).absoluteLkfs(song.id)!!, 1e-6)
        store.forget(song.id)
        assertNull(store.levelling(song))
    }

    @Test
    fun aMissIsAskedAgainAfterAWeek() {
        val store = DownloadLoudness(app)
        val song = item("missSong001")
        val now = 100 * day
        assertTrue(store.wanted(song, now))
        store.missed(song.id, now)
        assertFalse(store.wanted(song, now + 6 * day))
        assertTrue(store.wanted(song, now + 7 * day))
        // Not finished, a video, or already known: not wanted.
        assertFalse(store.wanted(item("missSong002", done = false), now))
        assertFalse(store.wanted(item("missSong003", audioOnly = false), now))
        store.keep(song.id, -5.0)
        assertFalse(store.wanted(song, now + 30 * day))
    }

    @Test
    fun pruneDropsValuesOfDeletedDownloads() {
        val store = DownloadLoudness(app)
        store.keep("gone0000001:a", -5.0)
        store.missed("gone0000002:a", 1L)
        store.keep("live0000001:a", -6.0)
        store.prune(setOf("live0000001:a"))
        assertNull(store.absoluteLkfs("gone0000001:a"))
        assertNotNull(store.absoluteLkfs("live0000001:a"))
        assertTrue(store.wanted(item("gone0000002"), 2L))
    }

    @Test
    fun backfillAsksNewestFirstUpToItsLimit() = runBlocking {
        val store = DownloadLoudness(app)
        val songs = (1..5).map { item("fill000000$it", completedAt = it * 1_000L, mimeType = "audio/mp4") }
        val known = item("fill0000009").also { store.keep(it.id, -4.0) }
        val video = item("fill0000008", audioOnly = false)
        val asked = mutableListOf<String>()
        val run = store.backfill(songs + known + video, max = 3, gapMs = 0L, online = { true }, now = { 10 * day }) { id ->
            asked += id
            // The AAC format's own value is taken over the video's.
            SongLoudness.Reading(mapOf(140 to -2.0, 251 to -1.0), overall = -1.5)
        }
        assertEquals(listOf("fill0000005", "fill0000004", "fill0000003"), asked)
        assertEquals(DownloadLoudness.Run(asked = 3, found = 3, stoppedOffline = false), run)
        assertEquals(-2.0, store.absoluteLkfs(songs[4].id)!!, 1e-6)
        assertNull(store.absoluteLkfs(songs[0].id))
        // The next run asks only the two still unknown.
        asked.clear()
        store.backfill(songs + known + video, max = 3, gapMs = 0L, online = { true }, now = { 10 * day }) { id ->
            asked += id
            null
        }
        assertEquals(listOf("fill0000002", "fill0000001"), asked)
        // Both found nothing while online: marked, not asked again within the week.
        assertFalse(store.wanted(songs[0], 12 * day))
    }

    @Test
    fun backfillStopsWithoutMarkingWhenTheConnectionGoes() = runBlocking {
        val store = DownloadLoudness(app)
        val songs = (1..3).map { item("offl000000$it", completedAt = it * 1_000L) }
        var online = true
        val run = store.backfill(songs, max = 10, gapMs = 0L, online = { online }, now = { 10 * day }) { _ ->
            online = false
            null
        }
        assertEquals(DownloadLoudness.Run(asked = 1, found = 0, stoppedOffline = true), run)
        // The song asked about is asked again next time.
        assertTrue(store.wanted(songs[2], 10 * day))
    }

    @Test
    fun theSettingIsOnByDefaultAndInBackups() = runBlocking {
        val repo = UserPreferencesRepository(app)
        assertTrue(repo.preferencesFlow.first().volumeLevelling)
        repo.setVolumeLevelling(false)
        assertFalse(repo.preferencesFlow.first().volumeLevelling)
        assertFalse(repo.toBackupJson(repo.preferencesFlow.first()).getBoolean("volumeLevelling"))
        repo.restoreFromBackup(JSONObject().put("volumeLevelling", true))
        assertTrue(repo.preferencesFlow.first().volumeLevelling)
        // A backup without it leaves it as it is.
        repo.setVolumeLevelling(false)
        repo.restoreFromBackup(JSONObject())
        assertFalse(repo.preferencesFlow.first().volumeLevelling)
    }
}
