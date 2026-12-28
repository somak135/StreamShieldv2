package com.example.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/*
 * Database version 3: downloads, the listening log used by smart downloads, and the songs the
 * user removed from smart downloads. Same conventions as LibraryEntities.kt (plain primary keys,
 * no indices or defaults) so the hand-written migration stays easy to check. Version 6 adds the
 * listening log's index on `startedAt` and its `flags` column, declared in both the entity and the
 * migration (StreamShieldDatabase.MIGRATION_5_6). Version 10 adds `offline_items.fromMusicTab`
 * (StreamShieldDatabase.MIGRATION_9_10), its default also in both.
 */

/** A downloaded (or downloading) video or song. */
@Entity(tableName = "offline_items")
data class OfflineItemEntity(
    /** "<videoId>:a" for audio only, "<videoId>:v" for video. */
    @PrimaryKey val id: String,
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    val isMusic: Boolean,
    val audioOnly: Boolean,
    /**
     * Requested video height (e.g. 720). Audio only: the audio chosen in the download sheet
     * (com.example.download.AudioChoice.stored: 0 AAC, as every row made before 27 Dec 2026; 1
     * Opus). Smart downloads always take Opus (OfflineDownloader.audioChoiceOf).
     */
    val targetHeight: Int,
    /** What was actually saved, e.g. "720p", "AAC · 128 kbps" or "Opus · 148 kbps" (StreamChoice.audioLabel). */
    val qualityLabel: String,
    /** [OfflineOrigin] name. */
    val origin: String,
    /** [OfflineStatus] name. */
    val status: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    /** content:// URI (Movies / Music folder) or an absolute file path (inside the app). */
    val location: String,
    val mimeType: String,
    val error: String,
    val createdAt: Long,
    val completedAt: Long,
    /** Smart downloads: [SmartSection] name and rank at the last refresh; empty / 0 otherwise. */
    val smartSection: String,
    val smartRank: Int,
    /**
     * Downloaded in the Music tab (database version 10): YouTube Music's page in the player, or
     * the Music tab's Quick picks; also set on a song of the up-next cache (never stored) whose
     * title and artist both came from YouTube Music's queue ([com.example.offline.UpNextCache.named]).
     * Such a download keeps the title and artist YouTube Music showed
     * ([com.example.download.OfflineDownloader.keptNames]); others get YouTube's ("Artist - Song
     * (Official Video)" by the uploader for a music video). On a download made by hand, once set,
     * the mark stays: asking for the same download again in the Music tab sets it, asking again in
     * the normal player does not clear it (StreamShieldViewModel.enqueueDownload). Smart downloads
     * are not marked: test build 51 marked those on an "Artist - Topic" channel, for a feature
     * since removed (data/ListenBrainzCleanup.kt); such marks are left and never read (keptNames,
     * enqueueDownload and [WebVideoState.ofDownload] skip smart rows).
     */
    @ColumnInfo(defaultValue = "0") val fromMusicTab: Boolean = false
) {
    val isDone: Boolean get() = status == OfflineStatus.DONE.name
    val isSmart: Boolean get() = origin == OfflineOrigin.SMART.name
    val progress: Float get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    companion object {
        fun idFor(videoId: String, audioOnly: Boolean) = videoId + if (audioOnly) ":a" else ":v"
    }
}

enum class OfflineOrigin { MANUAL, SMART }

enum class OfflineStatus { QUEUED, DOWNLOADING, DONE, FAILED }

enum class SmartSection { YOUR_MUSIC, DISCOVER }

/** Seconds actually played of a video, summed over its plays (a query result). */
data class ListenedTotal(val videoId: String, val listenedSec: Int, val durationSec: Int)

/**
 * One play of a video or song: when it started and how far it got (listening log). Kept for good
 * (the Music Recap reads a year); recommendations read the last 90 days through the index on
 * [startedAt].
 */
@Entity(tableName = "play_events", indices = [Index("startedAt")])
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoId: String,
    val startedAt: Long,
    /** Seconds listened in this play (furthest point reached minus the starting point). */
    val listenedSec: Int,
    val durationSec: Int,
    /** Reached the end, or at least 80 % of the duration. */
    val completed: Boolean,
    val isMusic: Boolean,
    /**
     * What happened in the play's first 30 s (version 6): 1 = interrupted (a call or another
     * app's sound took the audio, or it stopped by itself with the screen off), 2 = stalled
     * waiting for data, or left while still starting
     * ([com.example.recommend.RecRanker.INTERRUPTED], [com.example.recommend.RecRanker.FAILED],
     * [com.example.recommend.PlayInterruptions]).
     */
    @ColumnInfo(defaultValue = "0") val flags: Int = 0
)

/** A song the user deleted from smart downloads; it is not downloaded again for 60 days. */
@Entity(tableName = "smart_removed")
data class SmartRemovedEntity(
    @PrimaryKey val videoId: String,
    val removedAt: Long
)

@Dao
interface OfflineDao {
    @Query("SELECT * FROM offline_items ORDER BY createdAt DESC")
    fun observeItems(): Flow<List<OfflineItemEntity>>

    @Query("SELECT * FROM offline_items WHERE id = :id LIMIT 1")
    suspend fun getItem(id: String): OfflineItemEntity?

    @Query("SELECT * FROM offline_items")
    suspend fun allItems(): List<OfflineItemEntity>

    @Query("SELECT * FROM offline_items WHERE origin = 'SMART'")
    suspend fun smartItems(): List<OfflineItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: OfflineItemEntity)

    /**
     * A download's progress, written by its fetch only while the row is still of [origin], the
     * kind it is fetched as (see [markDone]): a smart download asked for by hand meanwhile is a
     * regular download, perhaps finished already, whose status this must not change.
     */
    @Query(
        "UPDATE offline_items SET status = :status, downloadedBytes = :downloaded, totalBytes = :total " +
            "WHERE id = :id AND origin = :origin"
    )
    suspend fun updateProgress(id: String, origin: String, status: String, downloaded: Long, total: Long)

    @Query("UPDATE offline_items SET status = :status, error = :error WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, error: String)

    /** [updateStatus] from a download's fetch: only while the row is still of [origin] ([updateProgress]). */
    @Query("UPDATE offline_items SET status = :status, error = :error WHERE id = :id AND origin = :origin")
    suspend fun updateStatusOf(id: String, origin: String, status: String, error: String)

    /**
     * A finished download, saved under [title] and [channelName]. Only while the row is
     * still of [origin], the kind the download was fetched as: a smart download asked for by hand
     * meanwhile became a regular download (its own file, perhaps YouTube Music's names), which
     * this must not overwrite. Returns the rows changed: 0 when the row is gone or changed kind.
     */
    @Query(
        "UPDATE offline_items SET status = 'DONE', error = '', location = :location, mimeType = :mimeType, " +
            "qualityLabel = :qualityLabel, totalBytes = :size, downloadedBytes = :size, completedAt = :completedAt, " +
            "title = :title, channelName = :channelName, durationSec = :durationSec " +
            "WHERE id = :id AND origin = :origin"
    )
    suspend fun markDone(
        id: String,
        origin: String,
        location: String,
        mimeType: String,
        qualityLabel: String,
        size: Long,
        completedAt: Long,
        title: String,
        channelName: String,
        durationSec: Int
    ): Int

    @Query("UPDATE offline_items SET smartSection = :section, smartRank = :rank WHERE id = :id")
    suspend fun updateSmartRank(id: String, section: String, rank: Int)

    /**
     * A finished download asked for again in the Music tab: the same file is marked as one from
     * there ([OfflineItemEntity.fromMusicTab]) and takes YouTube Music's title and artist, as a
     * new download from there would (StreamShieldViewModel.enqueueDownload).
     */
    @Query("UPDATE offline_items SET fromMusicTab = 1, title = :title, channelName = :channelName WHERE id = :id")
    suspend fun markFromMusicTab(id: String, title: String, channelName: String)

    @Query("DELETE FROM offline_items WHERE id = :id")
    suspend fun deleteItem(id: String)

    /** [deleteItem] from a download's fetch: only while the row is still of [origin] ([updateProgress]). */
    @Query("DELETE FROM offline_items WHERE id = :id AND origin = :origin")
    suspend fun deleteItemOf(id: String, origin: String): Int

    // ---- listening log ----

    @Insert
    suspend fun insertPlay(event: PlayEventEntity): Long

    @Query(
        "UPDATE play_events SET listenedSec = :listenedSec, durationSec = :durationSec, completed = :completed, " +
            "flags = flags | :flags WHERE id = :id"
    )
    suspend fun updatePlay(id: Long, listenedSec: Int, durationSec: Int, completed: Boolean, flags: Int = 0)

    /** Adds [flags] to a play ([PlayEventEntity.flags]). */
    @Query("UPDATE play_events SET flags = flags | :flags WHERE id = :id")
    suspend fun addPlayFlags(id: Long, flags: Int)

    @Query("SELECT * FROM play_events WHERE isMusic = 1")
    suspend fun musicPlays(): List<PlayEventEntity>

    /**
     * Time actually played per video, over all its plays (recommendations' "watched"): this
     * device's play log plus what other devices played of it (sync's `sync_heard`).
     */
    @Query(
        "SELECT videoId, SUM(listenedSec) AS listenedSec, MAX(durationSec) AS durationSec FROM (" +
            "SELECT videoId, listenedSec, durationSec FROM play_events " +
            "UNION ALL SELECT videoId, sec AS listenedSec, durationSec FROM sync_heard" +
            ") GROUP BY videoId"
    )
    suspend fun listenedTotals(): List<ListenedTotal>

    /**
     * As [listenedTotals], with this device's plays started at or after [since] only (through the
     * index; other devices' totals carry no time and all count): what recommendations read.
     */
    @Query(
        "SELECT videoId, SUM(listenedSec) AS listenedSec, MAX(durationSec) AS durationSec FROM (" +
            "SELECT videoId, listenedSec, durationSec FROM play_events WHERE startedAt >= :since " +
            "UNION ALL SELECT videoId, sec AS listenedSec, durationSec FROM sync_heard" +
            ") GROUP BY videoId"
    )
    suspend fun listenedTotalsSince(since: Long): List<ListenedTotal>

    /** Videos with a play started at or after [since] that was interrupted or stalled ([PlayEventEntity.flags]). */
    @Query("SELECT DISTINCT videoId FROM play_events WHERE startedAt >= :since AND flags != 0")
    suspend fun troubledSince(since: Long): List<String>

    /** Plays started at or after [since] (recommendations' log of what was opened). */
    @Query("SELECT * FROM play_events WHERE startedAt >= :since")
    suspend fun playsSince(since: Long): List<PlayEventEntity>

    /**
     * Music plays started in [from, to) (ms since 1970), through the index on `startedAt`: one
     * Music Recap's period ([com.example.recap.MusicRecapRule]).
     */
    @Query(
        "SELECT videoId, startedAt, listenedSec, completed, flags FROM play_events " +
            "WHERE startedAt >= :from AND startedAt < :to AND isMusic = 1"
    )
    suspend fun musicPlaysBetween(from: Long, to: Long): List<com.example.recap.RecapPlay>

    /** When the first music play still in the log started; null without any (the Recap's earliest month). */
    @Query("SELECT MIN(startedAt) FROM play_events WHERE isMusic = 1")
    suspend fun firstMusicPlayAt(): Long?

    /** Removes the plays [ids] (the Recap's test plays, [com.example.recap.RecapTestSeed]). */
    @Query("DELETE FROM play_events WHERE id IN (:ids)")
    suspend fun deletePlays(ids: List<Long>)

    /** Removes every play of [videoIds] (the Recap's made-up test songs). */
    @Query("DELETE FROM play_events WHERE videoId IN (:videoIds)")
    suspend fun deletePlaysOf(videoIds: List<String>)

    @Query("DELETE FROM play_events")
    suspend fun clearPlays()

    // ---- songs removed from smart downloads ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRemoved(entry: SmartRemovedEntity)

    @Query("SELECT videoId FROM smart_removed WHERE removedAt >= :since")
    suspend fun removedSince(since: Long): List<String>
}
