package com.example.sync

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.example.data.FeedbackEntity
import com.example.data.ListenedTotal
import com.example.data.PlaylistItemEntity
import com.example.data.SearchHistoryEntity

/*
 * Database version 5: what sync keeps besides the library itself. Same conventions as
 * LibraryEntities.kt: plain primary keys, no indices, and defaults declared in both the entity
 * and the migration (StreamShieldDatabase.MIGRATION_4_5).
 */

/**
 * The version this device holds of every synced record (SPEC 3): `(u, d, x)` of the winning
 * version, whether it still has to be sent ([dirty]), and [extra]: a JSON object (or empty) with
 * what the library tables cannot hold. That is a record's unknown fields (kept and sent on), the
 * other devices' play counts of a `watch` (`plays`), a playlist item's exact `pos` when the local
 * whole-number position cannot be it, this device's listening of a video up to its last removal
 * from history (never sent, [SyncLibrary.HEARD_BEFORE]), while sync is off a fingerprint of
 * what a record read when it stopped (never sent, [SyncLibrary.AT_STOP]), and the whole body of records with no table to live in
 * ("detached": `clear` records, unknown types, the built-in playlists' own records, and items of
 * a playlist that is not on this device).
 */
@Entity(tableName = "sync_records", primaryKeys = ["type", "key"])
data class SyncRecordEntity(
    val type: String,
    val key: String,
    val u: Long,
    val d: String,
    val x: Boolean,
    val dirty: Boolean,
    @ColumnInfo(defaultValue = "''") val extra: String = ""
)

/** A custom playlist's sync id (16 random bytes, base64url); the built-in lists use their names. */
@Entity(tableName = "sync_playlist_ids")
data class SyncPlaylistIdEntity(
    @PrimaryKey val localId: Long,
    val syncId: String
)

/**
 * Seconds of a video other devices played (`heard` of a `watch` record); "For you" counts them.
 * [at] (database version 6; local, never sent): when they last grew, as the record's last-watched
 * time then; the learned ranking counts another device's playing within a day of an opening.
 */
@Entity(tableName = "sync_heard", primaryKeys = ["videoId", "deviceId"])
data class SyncHeardEntity(
    val videoId: String,
    val deviceId: String,
    val sec: Int,
    val durationSec: Int,
    @ColumnInfo(defaultValue = "0") val at: Long = 0L
)

/**
 * One of the newest watch entries with the header of its sync version (null: no version row,
 * this device's own), for "Continue on another device" ([SyncDao.newestWatches], [ContinueRule]).
 */
data class ContinueRow(
    val videoId: String,
    val title: String,
    val channelName: String,
    val positionSec: Int,
    val durationSec: Int,
    val watchedFraction: Float,
    val lastWatchedAt: Long,
    val isMusic: Boolean,
    val device: String?,
    val tombstone: Boolean?,
    val isShort: Boolean = false
) {
    fun toCandidate(selfId: String) = ContinueCandidate(
        videoId, title, channelName, positionSec, durationSec, watchedFraction, lastWatchedAt, isMusic,
        device ?: selfId, tombstone ?: false, isShort
    )
}

@Dao
interface SyncDao {
    // ---- sync_records ------------------------------------------------------------------------

    @Query("SELECT * FROM sync_records WHERE `type` = :type AND `key` = :key LIMIT 1")
    suspend fun get(type: String, key: String): SyncRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SyncRecordEntity)

    /** Versions of several keys of one type (an import's batch; at most 500 keys). */
    @Query("SELECT * FROM sync_records WHERE `type` = :type AND `key` IN (:keys)")
    suspend fun getMany(type: String, keys: List<String>): List<SyncRecordEntity>

    @Query("DELETE FROM sync_records WHERE `type` = :type AND `key` = :key")
    suspend fun delete(type: String, key: String)

    @Query("SELECT * FROM sync_records WHERE dirty = 1 LIMIT :limit")
    suspend fun dirty(limit: Int): List<SyncRecordEntity>

    @Query("SELECT COUNT(*) FROM sync_records WHERE dirty = 1")
    suspend fun dirtyCount(): Int

    /** Marks a sent record clean unless it changed (got a new version) while it was being sent. */
    @Query("UPDATE sync_records SET dirty = 0 WHERE `type` = :type AND `key` = :key AND u = :u AND d = :d")
    suspend fun markClean(type: String, key: String, u: Long, d: String)

    @Query("UPDATE sync_records SET dirty = 0")
    suspend fun markAllClean()

    @Query("UPDATE sync_records SET dirty = 1")
    suspend fun markAllDirty()

    /** Every tombstone and `clear` record: the removals of a space this device synced with before. */
    @Query("DELETE FROM sync_records WHERE x = 1 OR `type` = 'clear'")
    suspend fun forgetRemovals()

    @Query("SELECT * FROM sync_records WHERE `type` = :type")
    suspend fun ofType(type: String): List<SyncRecordEntity>

    @Query("SELECT * FROM sync_records")
    suspend fun all(): List<SyncRecordEntity>

    @Query("SELECT COUNT(*) FROM sync_records")
    suspend fun count(): Int

    @Query("SELECT MAX(u) FROM sync_records WHERE `type` = :type")
    suspend fun maxU(type: String): Long?

    @Query("DELETE FROM sync_records WHERE `type` = :type")
    suspend fun deleteType(type: String)

    /** Items of one playlist (keys `<playlist id>|…`); substr, because `_` is a LIKE wildcard. */
    @Query("SELECT * FROM sync_records WHERE `type` = 'pli' AND substr(`key`, 1, length(:prefix)) = :prefix")
    suspend fun withKeyPrefix(prefix: String): List<SyncRecordEntity>

    /**
     * The [limit] most recently watched entries with their watch version's `d` and `x`
     * ("Continue on another device"; a few times per session: after a sync brought watches, when
     * the app comes to the front).
     */
    @Query(
        """
        SELECT w.videoId AS videoId,
               COALESCE(v.title, '') AS title,
               COALESCE(v.channelName, '') AS channelName,
               w.positionSec AS positionSec,
               w.durationSec AS durationSec,
               w.watchedFraction AS watchedFraction,
               w.lastWatchedAt AS lastWatchedAt,
               w.isMusic AS isMusic,
               s.d AS device,
               s.x AS tombstone,
               COALESCE(v.isShort, 0) AS isShort
        FROM watch_entries w
        LEFT JOIN videos v ON v.videoId = w.videoId
        LEFT JOIN sync_records s ON s.`type` = 'watch' AND s.`key` = w.videoId
        ORDER BY w.lastWatchedAt DESC
        LIMIT :limit
        """
    )
    suspend fun newestWatches(limit: Int): List<ContinueRow>

    // ---- sync_playlist_ids -------------------------------------------------------------------

    @Query("SELECT syncId FROM sync_playlist_ids WHERE localId = :localId LIMIT 1")
    suspend fun syncIdFor(localId: Long): String?

    @Query("SELECT localId FROM sync_playlist_ids WHERE syncId = :syncId LIMIT 1")
    suspend fun localIdFor(syncId: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistId(row: SyncPlaylistIdEntity)

    @Query("DELETE FROM sync_playlist_ids WHERE localId = :localId")
    suspend fun deletePlaylistId(localId: Long)

    @Query("DELETE FROM sync_playlist_ids WHERE syncId = :syncId")
    suspend fun deletePlaylistIdsFor(syncId: String)

    @Query("SELECT * FROM sync_playlist_ids")
    suspend fun allPlaylistIds(): List<SyncPlaylistIdEntity>

    // ---- sync_heard --------------------------------------------------------------------------

    @Query("SELECT * FROM sync_heard WHERE videoId = :videoId")
    suspend fun heardFor(videoId: String): List<SyncHeardEntity>

    @Query("SELECT * FROM sync_heard")
    suspend fun allHeard(): List<SyncHeardEntity>

    @Query("DELETE FROM sync_heard WHERE videoId = :videoId")
    suspend fun deleteHeard(videoId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHeard(rows: List<SyncHeardEntity>)

    @Query("DELETE FROM sync_heard")
    suspend fun clearHeard()

    /** This device's own listening per video (the play log only, without other devices). */
    @Query("SELECT videoId, SUM(listenedSec) AS listenedSec, MAX(durationSec) AS durationSec FROM play_events GROUP BY videoId")
    suspend fun ownListenedTotals(): List<ListenedTotal>

    /** This device's plays started before [before] (another device cleared the history then). */
    @Query("DELETE FROM play_events WHERE startedAt < :before")
    suspend fun deletePlaysBefore(before: Long)

    /** The old history table's rows from before [before] (cleared with the history, as on this device). */
    @Query("DELETE FROM watch_history WHERE visitedAt < :before")
    suspend fun deleteOldHistoryBefore(before: Long)

    // ---- library rows LibraryDao has no query for ---------------------------------------------

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId LIMIT 1")
    suspend fun playlistItem(playlistId: Long, videoId: String): PlaylistItemEntity?

    /** Those of [videoIds] (at most 500) that are in the playlist. */
    @Query("SELECT videoId FROM playlist_items WHERE playlistId = :playlistId AND videoId IN (:videoIds)")
    suspend fun playlistItemIdsAmong(playlistId: Long, videoIds: List<String>): List<String>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    suspend fun playlistItems(playlistId: Long): List<PlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistItem(item: PlaylistItemEntity)

    @Query("UPDATE playlists SET name = :name, kind = :kind, createdAt = :createdAt WHERE id = :id AND builtIn IS NULL")
    suspend fun updatePlaylist(id: Long, name: String, kind: String, createdAt: Long)

    /** Name and time only: when the channel was last refreshed and whether that failed stay. */
    @Query("UPDATE subscriptions SET name = :name, subscribedAt = :subscribedAt WHERE channelId = :channelId")
    suspend fun updateSubscription(channelId: String, name: String, subscribedAt: Long)

    @Query("SELECT * FROM feedback WHERE targetId = :targetId AND type = :type LIMIT 1")
    suspend fun feedback(targetId: String, type: String): FeedbackEntity?

    @Query("SELECT * FROM search_history WHERE `query` = :query LIMIT 1")
    suspend fun search(query: String): SearchHistoryEntity?

    @Query("DELETE FROM search_history")
    suspend fun clearSearches()
}
