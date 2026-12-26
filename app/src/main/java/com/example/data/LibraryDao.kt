package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Queries for the local library tables in [LibraryEntities.kt]. */
@Dao
abstract class LibraryDao {

    // ---- videos ------------------------------------------------------------------------------

    @Query("SELECT * FROM videos WHERE videoId = :videoId LIMIT 1")
    abstract suspend fun getVideo(videoId: String): VideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertVideo(video: VideoEntity)

    /** True if a subscription feed links [videoId] as a Short (/shorts/...). */
    @Query("SELECT EXISTS(SELECT 1 FROM feed_items WHERE videoId = :videoId AND isShort = 1)")
    abstract suspend fun isShortFeedItem(videoId: String): Boolean

    /** Those of [videoIds] the library has a row for that is not marked as a Short yet. */
    @Query("SELECT videoId FROM videos WHERE isShort = 0 AND videoId IN (:videoIds)")
    abstract suspend fun unmarkedVideoIds(videoIds: List<String>): List<String>

    // ---- watch history -----------------------------------------------------------------------

    @Query("SELECT * FROM watch_entries WHERE videoId = :videoId LIMIT 1")
    abstract suspend fun getWatchEntry(videoId: String): WatchEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertWatchEntry(entry: WatchEntryEntity)

    @Query("DELETE FROM watch_entries WHERE videoId = :videoId")
    abstract suspend fun deleteWatchEntry(videoId: String)

    @Query("DELETE FROM watch_entries")
    abstract suspend fun clearWatchEntries()

    @Query(
        """
        SELECT w.videoId AS videoId,
               COALESCE(v.title, '') AS title,
               COALESCE(v.channelId, '') AS channelId,
               COALESCE(v.channelName, '') AS channelName,
               CASE WHEN w.durationSec > 0 THEN w.durationSec ELSE COALESCE(v.durationSec, 0) END AS durationSec,
               w.positionSec AS positionSec,
               w.watchedFraction AS watchedFraction,
               w.lastWatchedAt AS lastWatchedAt,
               w.playCount AS playCount,
               w.isMusic AS isMusic,
               COALESCE(v.isShort, 0) AS isShort
        FROM watch_entries w LEFT JOIN videos v ON v.videoId = w.videoId
        ORDER BY w.lastWatchedAt DESC
        LIMIT :limit
        """
    )
    abstract fun observeHistory(limit: Int): Flow<List<WatchedVideo>>

    @Query(
        """
        SELECT w.videoId AS videoId,
               COALESCE(v.title, '') AS title,
               COALESCE(v.channelId, '') AS channelId,
               COALESCE(v.channelName, '') AS channelName,
               CASE WHEN w.durationSec > 0 THEN w.durationSec ELSE COALESCE(v.durationSec, 0) END AS durationSec,
               w.positionSec AS positionSec,
               w.watchedFraction AS watchedFraction,
               w.lastWatchedAt AS lastWatchedAt,
               w.playCount AS playCount,
               w.isMusic AS isMusic,
               COALESCE(v.isShort, 0) AS isShort
        FROM watch_entries w LEFT JOIN videos v ON v.videoId = w.videoId
        ORDER BY w.lastWatchedAt DESC
        LIMIT :limit
        """
    )
    abstract suspend fun recentHistory(limit: Int): List<WatchedVideo>

    // ---- subscriptions -----------------------------------------------------------------------

    @Query("SELECT * FROM subscriptions ORDER BY name COLLATE NOCASE ASC")
    abstract fun observeSubscriptions(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions")
    abstract suspend fun allSubscriptions(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE channelId = :channelId LIMIT 1")
    abstract suspend fun getSubscription(channelId: String): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSubscription(subscription: SubscriptionEntity): Long

    /** A refresh that worked: also ends a run of feed misses ([GoneRule]). */
    @Query(
        "UPDATE subscriptions SET name = :name, lastRefreshedAt = :at, stale = :stale, missStreak = 0, firstMissAt = 0 " +
            "WHERE channelId = :channelId"
    )
    abstract suspend fun markRefreshed(channelId: String, name: String, at: Long, stale: Boolean)

    /**
     * Read from the channel's page while its feed fails (FeedFallbackRule): a page does not prove
     * the channel exists, so a run of feed misses stays ([GoneRule]).
     */
    @Query("UPDATE subscriptions SET name = :name, lastRefreshedAt = :at, stale = :stale WHERE channelId = :channelId")
    abstract suspend fun markReadKeepingMisses(channelId: String, name: String, at: Long, stale: Boolean)

    @Query("UPDATE subscriptions SET stale = 1 WHERE channelId = :channelId")
    abstract suspend fun markStale(channelId: String)

    /** Feed misses and the gone state ([GoneRule.Health]); local columns, not synced. */
    @Query(
        "UPDATE subscriptions SET missStreak = :missStreak, firstMissAt = :firstMissAt, goneState = :goneState, " +
            "goneText = :goneText, goneCheckedAt = :goneCheckedAt, goneNotifiedAt = :goneNotifiedAt, " +
            "pageAskedAt = :pageAskedAt WHERE channelId = :channelId"
    )
    abstract suspend fun setSubscriptionHealth(
        channelId: String,
        missStreak: Int,
        firstMissAt: Long,
        goneState: Int,
        goneText: String,
        goneCheckedAt: Long,
        goneNotifiedAt: Long,
        pageAskedAt: Long
    )

    @Query("UPDATE subscriptions SET goneNotifiedAt = :at WHERE channelId = :channelId")
    abstract suspend fun setGoneNotified(channelId: String, at: Long)

    @Query("DELETE FROM subscriptions WHERE channelId = :channelId")
    abstract suspend fun deleteSubscriptionRow(channelId: String)

    @Query("DELETE FROM feed_items WHERE channelId = :channelId")
    abstract suspend fun deleteFeedForChannel(channelId: String)

    /** Also from sync (another device unsubscribed): the channel's alert baseline goes too. */
    @Transaction
    open suspend fun unsubscribe(channelId: String) {
        deleteSubscriptionRow(channelId)
        deleteFeedForChannel(channelId)
        deleteBaseline(channelId)
    }

    // ---- subscription feed -------------------------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertFeedItems(items: List<FeedItemEntity>)

    /** Replaces one channel's feed in a single transaction (the RSS feed holds its latest ~15). */
    @Transaction
    open suspend fun replaceFeedForChannel(channelId: String, items: List<FeedItemEntity>) {
        deleteFeedForChannel(channelId)
        insertFeedItems(items)
    }

    /**
     * The subscriptions' newest [limit] uploads. With [hideShorts] the Shorts are left out here,
     * before the limit, so the limit counts what is shown (it used to be applied first, and a
     * Shorts-heavy list kept few videos).
     */
    @Query(
        """
        SELECT f.* FROM feed_items f INNER JOIN subscriptions s ON s.channelId = f.channelId
        WHERE (:hideShorts = 0 OR f.kind != 1)
        ORDER BY f.publishedAt DESC
        LIMIT :limit
        """
    )
    abstract fun observeFeed(limit: Int, hideShorts: Boolean): Flow<List<FeedItemEntity>>

    /**
     * Seconds played per channel, over this device's plays started at or after [since] (through
     * the play log's time index; the videos table names the channel). The feed fallback's priority.
     */
    @Query(
        "SELECT v.channelId AS channelId, SUM(p.listenedSec) AS seconds FROM play_events p " +
            "JOIN videos v ON v.videoId = p.videoId WHERE p.startedAt >= :since AND v.channelId != '' GROUP BY v.channelId"
    )
    abstract suspend fun channelPlaySecondsSince(since: Long): List<ChannelPlayTime>

    /** One channel's stored feed items (a refresh keeps older videos when its Videos feed fails). */
    @Query("SELECT * FROM feed_items WHERE channelId = :channelId")
    abstract suspend fun feedForChannel(channelId: String): List<FeedItemEntity>

    /** Every Short in the subscriptions' feeds, also while "Hide Shorts" keeps them out of [observeFeed]. */
    @Query("SELECT videoId FROM feed_items WHERE kind = 1")
    abstract fun observeFeedShortIds(): Flow<List<String>>

    /** Watch rows of the subscriptions' feed items (the Subscriptions tab's chips and progress bars). */
    @Query("SELECT w.* FROM watch_entries w INNER JOIN feed_items f ON f.videoId = w.videoId")
    abstract fun observeFeedWatchEntries(): Flow<List<WatchEntryEntity>>

    // ---- new upload alerts (UploadAlerts.kt; this phone's own) -------------------------------

    @Query("SELECT * FROM upload_baselines")
    abstract suspend fun allBaselines(): List<UploadBaselineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertBaselines(rows: List<UploadBaselineEntity>)

    @Query("DELETE FROM upload_baselines WHERE channelId = :channelId")
    abstract suspend fun deleteBaseline(channelId: String)

    @Query("DELETE FROM upload_baselines")
    abstract suspend fun clearBaselines()

    /**
     * After a refresh the user could see: each alert baseline moves up to the newest upload now
     * in its channel's feed, so nothing already shown in the app is announced later.
     */
    @Query(
        """
        UPDATE upload_baselines SET lastSeenAt = MAX(lastSeenAt,
            COALESCE((SELECT MAX(f.publishedAt) FROM feed_items f WHERE f.channelId = upload_baselines.channelId), 0))
        """
    )
    abstract suspend fun advanceBaselinesToFeed()

    /**
     * The feed items since [since] of channels with a baseline count as decided (as if announced
     * at [now]): a time read from a channel's page is only near the upload's, so an exact time the
     * feed gives later can be after the baseline that item set, and the alert check must not take
     * it for new.
     */
    @Query(
        """
        INSERT OR IGNORE INTO notified_uploads (videoId, notifiedAt)
        SELECT f.videoId, :now FROM feed_items f INNER JOIN upload_baselines b ON b.channelId = f.channelId
        WHERE f.publishedAt > :since
        """
    )
    abstract suspend fun decideFeedSince(since: Long, now: Long)

    /** After a refresh the user could see: baselines up to the feed, its recent uploads decided. */
    @Transaction
    open suspend fun advanceBaselinesAndDecide(since: Long, now: Long) {
        advanceBaselinesToFeed()
        decideFeedSince(since, now)
    }

    @Query("SELECT videoId FROM notified_uploads WHERE videoId IN (:videoIds)")
    abstract suspend fun notifiedAmong(videoIds: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertNotified(rows: List<NotifiedUploadEntity>)

    @Query("DELETE FROM notified_uploads WHERE notifiedAt < :before")
    abstract suspend fun pruneNotified(before: Long)

    @Query("DELETE FROM notified_uploads")
    abstract suspend fun clearNotified()

    /** Those of [videoIds] with a watch row (opened on this phone, or on another one through sync). */
    @Query("SELECT videoId FROM watch_entries WHERE videoId IN (:videoIds)")
    abstract suspend fun watchedAmong(videoIds: List<String>): List<String>

    // ---- playlists ---------------------------------------------------------------------------

    /**
     * Every playlist with its size and first entry (the Liked list's songs included; the You tab
     * counts its videos only, [LibraryRepository.youTabPlaylists]). Reads only the playlist tables:
     * it is collected for the ViewModel's whole life, and a join with `videos` or `watch_entries`
     * would run it again at every progress write during playback.
     */
    @Query(
        """
        SELECT p.id AS id, p.name AS name, p.kind AS kind, p.builtIn AS builtIn,
               (SELECT COUNT(*) FROM playlist_items i WHERE i.playlistId = p.id) AS itemCount,
               (SELECT i.videoId FROM playlist_items i WHERE i.playlistId = p.id
                ORDER BY i.position ASC, i.addedAt ASC LIMIT 1) AS firstVideoId
        FROM playlists p
        ORDER BY (p.builtIn IS NULL) ASC, p.createdAt ASC
        """
    )
    abstract fun observePlaylistSummaries(): Flow<List<PlaylistSummary>>

    /**
     * The YouTube Music playlists' songs in order (with their lengths), for the Music tab's
     * "Your playlists" cards (cover, number of songs, total length).
     */
    @Query(
        """
        SELECT i.playlistId AS playlistId, i.videoId AS videoId, COALESCE(v.durationSec, 0) AS durationSec
        FROM playlist_items i
        JOIN playlists p ON p.id = i.playlistId
        LEFT JOIN videos v ON v.videoId = i.videoId
        WHERE p.builtIn IS NULL AND p.kind = 'MUSIC'
        ORDER BY i.playlistId ASC, i.position ASC, i.addedAt ASC
        """
    )
    abstract fun observeMusicPlaylistEntries(): Flow<List<MusicPlaylistEntry>>

    @Query("SELECT * FROM playlists WHERE builtIn = :builtIn LIMIT 1")
    abstract suspend fun getBuiltInPlaylist(builtIn: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    abstract suspend fun getPlaylist(id: Long): PlaylistEntity?

    @Insert
    abstract suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id AND builtIn IS NULL")
    abstract suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id AND builtIn IS NULL")
    abstract suspend fun deletePlaylistRow(id: Long)

    /**
     * The user's own playlists (never the built-in lists) stored with [kind] and made before
     * [before] or after [after] (`createdAt`, ms since 1970, both strict).
     */
    @Query("SELECT id FROM playlists WHERE builtIn IS NULL AND kind = :kind AND (createdAt < :before OR createdAt > :after) ORDER BY id")
    abstract suspend fun userPlaylistIdsOfKind(kind: String, before: Long, after: Long): List<Long>

    @Query("UPDATE playlists SET kind = :kind WHERE id = :id AND builtIn IS NULL")
    abstract suspend fun setPlaylistKind(id: Long, kind: String)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    abstract suspend fun clearPlaylistItems(playlistId: Long)

    @Transaction
    open suspend fun deletePlaylist(id: Long) {
        val playlist = getPlaylist(id) ?: return
        if (playlist.builtIn != null) return
        clearPlaylistItems(id)
        deletePlaylistRow(id)
    }

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_items WHERE playlistId = :playlistId")
    abstract suspend fun maxPosition(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertPlaylistItem(item: PlaylistItemEntity): Long

    @Transaction
    open suspend fun appendToPlaylist(playlistId: Long, videoId: String, now: Long) {
        insertPlaylistItem(PlaylistItemEntity(playlistId, videoId, maxPosition(playlistId) + 1, now))
    }

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId")
    abstract suspend fun removeFromPlaylist(playlistId: Long, videoId: String)

    @Query("UPDATE playlist_items SET position = :position WHERE playlistId = :playlistId AND videoId = :videoId")
    abstract suspend fun setItemPosition(playlistId: Long, videoId: String, position: Int)

    @Query(
        """
        SELECT i.playlistId AS playlistId, i.videoId AS videoId, i.position AS position,
               COALESCE(v.title, '') AS title,
               COALESCE(v.channelId, '') AS channelId,
               COALESCE(v.channelName, '') AS channelName,
               COALESCE(v.durationSec, 0) AS durationSec,
               COALESCE(v.isShort, 0) AS isShort
        FROM playlist_items i LEFT JOIN videos v ON v.videoId = i.videoId
        WHERE i.playlistId = :playlistId
        ORDER BY i.position ASC, i.addedAt ASC
        """
    )
    abstract fun observePlaylistVideos(playlistId: Long): Flow<List<PlaylistVideo>>

    /**
     * The Music tab's Liked songs: the Liked list's songs (a video row marked music, or a music
     * watch row), not Shorts, newest like first. A like with no video row is left out (nothing
     * to show for it).
     */
    @Query(
        """
        SELECT i.playlistId AS playlistId, i.videoId AS videoId, i.position AS position,
               v.title AS title, v.channelId AS channelId, v.channelName AS channelName,
               v.durationSec AS durationSec, v.isShort AS isShort
        FROM playlist_items i
        JOIN playlists p ON p.id = i.playlistId
        JOIN videos v ON v.videoId = i.videoId
        WHERE p.builtIn = 'LIKED' AND """ + LIKED_SONG + """
        ORDER BY i.addedAt DESC, i.position DESC
        LIMIT :limit
        """
    )
    abstract fun observeLikedSongs(limit: Int): Flow<List<PlaylistVideo>>

    /**
     * The You tab's Liked videos: the Liked list without its songs (those are the Music tab's
     * Liked songs, [observeLikedSongs]: exactly the entries this leaves out), in the list's order.
     * A like with no video row stays here.
     */
    @Query(
        """
        SELECT i.playlistId AS playlistId, i.videoId AS videoId, i.position AS position,
               COALESCE(v.title, '') AS title,
               COALESCE(v.channelId, '') AS channelId,
               COALESCE(v.channelName, '') AS channelName,
               COALESCE(v.durationSec, 0) AS durationSec,
               COALESCE(v.isShort, 0) AS isShort
        FROM playlist_items i
        JOIN playlists p ON p.id = i.playlistId
        LEFT JOIN videos v ON v.videoId = i.videoId
        WHERE p.builtIn = 'LIKED' AND NOT """ + LIKED_SONG + """
        ORDER BY i.position ASC, i.addedAt ASC
        """
    )
    abstract fun observeLikedVideos(): Flow<List<PlaylistVideo>>

    @Query("SELECT playlistId FROM playlist_items WHERE videoId = :videoId")
    abstract fun observePlaylistsContaining(videoId: String): Flow<List<Long>>

    // ---- feedback ----------------------------------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertFeedback(feedback: FeedbackEntity)

    @Query("DELETE FROM feedback WHERE targetId = :targetId AND type = :type")
    abstract suspend fun deleteFeedback(targetId: String, type: String)

    @Query("SELECT * FROM feedback")
    abstract suspend fun allFeedback(): List<FeedbackEntity>

    @Query("SELECT targetId FROM feedback WHERE type = :type")
    abstract fun observeFeedbackTargets(type: String): Flow<List<String>>

    // ---- search history ----------------------------------------------------------------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertSearch(entry: SearchHistoryEntity)

    @Query("SELECT * FROM search_history ORDER BY lastUsedAt DESC LIMIT :limit")
    abstract fun observeRecentSearches(limit: Int): Flow<List<SearchHistoryEntity>>

    @Query("DELETE FROM search_history WHERE query = :query")
    abstract suspend fun deleteSearch(query: String)

    // ---- backup / restore --------------------------------------------------------------------

    @Query("SELECT * FROM videos")
    abstract suspend fun allVideos(): List<VideoEntity>

    /** The known videos of these channels (recommendations: the artists of hidden channels). */
    @Query("SELECT * FROM videos WHERE channelId IN (:channelIds)")
    abstract suspend fun videosOfChannels(channelIds: List<String>): List<VideoEntity>

    @Query("SELECT * FROM watch_entries")
    abstract suspend fun allWatchEntries(): List<WatchEntryEntity>

    /** When a video (or song) was last watched at least halfway (recommendations keep up). */
    @Query("SELECT MAX(lastWatchedAt) FROM watch_entries WHERE isMusic = :music AND watchedFraction >= 0.5")
    abstract suspend fun latestWatchedAt(music: Boolean): Long?

    @Query("SELECT * FROM playlists")
    abstract suspend fun allPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId ASC, position ASC, addedAt ASC")
    abstract suspend fun allPlaylistItems(): List<PlaylistItemEntity>

    @Query("SELECT * FROM search_history")
    abstract suspend fun allSearches(): List<SearchHistoryEntity>

    @Query("SELECT * FROM feed_items")
    abstract suspend fun allFeedItems(): List<FeedItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSubscriptions(items: List<SubscriptionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertVideos(items: List<VideoEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertWatchEntries(items: List<WatchEntryEntity>)

    // ---- imports (com.example.imports): rows read a batch at a time ----------------------------

    @Query("SELECT * FROM watch_entries WHERE videoId IN (:videoIds)")
    abstract suspend fun watchEntriesFor(videoIds: List<String>): List<WatchEntryEntity>

    @Query("SELECT videoId FROM watch_entries WHERE videoId IN (:videoIds)")
    abstract suspend fun watchedIdsAmong(videoIds: List<String>): List<String>

    @Query("SELECT * FROM videos WHERE videoId IN (:videoIds)")
    abstract suspend fun videosFor(videoIds: List<String>): List<VideoEntity>

    /** The songs (not Shorts) the library knows, most recently seen first (the Recap's test plays). */
    @Query("SELECT * FROM videos WHERE isMusic = 1 AND isShort = 0 ORDER BY updatedAt DESC LIMIT :limit")
    abstract suspend fun recentMusicVideos(limit: Int): List<VideoEntity>

    /** Removes the rows of [videoIds] (the Recap's made-up test songs). */
    @Query("DELETE FROM videos WHERE videoId IN (:videoIds)")
    abstract suspend fun deleteVideos(videoIds: List<String>)

    @Query("SELECT channelId FROM subscriptions WHERE channelId IN (:channelIds)")
    abstract suspend fun subscribedAmong(channelIds: List<String>): List<String>

    @Query("SELECT `query` FROM search_history WHERE `query` IN (:queries)")
    abstract suspend fun searchesAmong(queries: List<String>): List<String>

    @Query("SELECT COUNT(*) FROM search_history")
    abstract suspend fun searchCount(): Int

    @Query("SELECT MIN(lastWatchedAt) FROM watch_entries WHERE lastWatchedAt > 0")
    abstract suspend fun oldestWatchedAt(): Long?

    @Query("SELECT MIN(lastUsedAt) FROM search_history WHERE lastUsedAt > 0")
    abstract suspend fun oldestSearchAt(): Long?

    @Query("SELECT * FROM search_history WHERE `query` = :query LIMIT 1")
    abstract suspend fun getSearch(query: String): SearchHistoryEntity?

    @Query("UPDATE subscriptions SET name = :name WHERE channelId = :channelId")
    abstract suspend fun renameSubscription(channelId: String, name: String)

    @Query("SELECT videoId FROM playlist_items WHERE playlistId = :playlistId")
    abstract suspend fun playlistVideoIds(playlistId: Long): List<String>

    @Query("SELECT * FROM playlists WHERE builtIn IS NULL AND name = :name AND kind = :kind ORDER BY createdAt ASC LIMIT 1")
    abstract suspend fun customPlaylistNamed(name: String, kind: String): PlaylistEntity?

    /** Those of [videoIds] (at most 500) that are local history ([WatchEntryEntity.localOnly]). */
    @Query("SELECT videoId FROM watch_entries WHERE localOnly = 1 AND videoId IN (:videoIds)")
    abstract suspend fun localWatchIdsAmong(videoIds: List<String>): List<String>

    /**
     * Those of [videoIds] (at most 500) this device holds a sync version of (a `watch` record in
     * `sync_records`, a removal too): such a video is never made local history.
     */
    @Query("SELECT `key` FROM sync_records WHERE `type` = 'watch' AND `key` IN (:videoIds)")
    abstract suspend fun versionedWatchIdsAmong(videoIds: List<String>): List<String>

    /** How many watched videos stay on this phone, out of sync (Settings → Sync → Devices). */
    @Query("SELECT COUNT(*) FROM watch_entries WHERE localOnly = 1")
    abstract suspend fun localHistoryCount(): Int

    /** The watch entries library sync sees: every one but local history. */
    @Query("SELECT * FROM watch_entries WHERE localOnly = 0")
    abstract suspend fun syncedWatchEntries(): List<WatchEntryEntity>

    /**
     * A record for [videoId] arrived from another device: its local history becomes an ordinary
     * row. One primary-key update, which changes nothing in a library without local history.
     */
    @Query("UPDATE watch_entries SET localOnly = 0, localSince = 0 WHERE videoId = :videoId AND localOnly = 1")
    abstract suspend fun endLocalHistory(videoId: String)

    /**
     * A watch `clear` at [u] arrived: removes the local history it covers, every row whose own
     * time and [WatchEntryEntity.localSince] are both below it (SPEC 3/4), in one statement.
     */
    @Query("DELETE FROM watch_entries WHERE localOnly = 1 AND lastWatchedAt < :u AND localSince < :u")
    abstract suspend fun deleteLocalHistoryBefore(u: Long): Int

    /**
     * Rows that are records for library sync (SPEC 3), to keep an import within what a snapshot
     * carries. Local history ([WatchEntryEntity.localOnly]) is not.
     */
    @Query(
        """
        SELECT (SELECT COUNT(*) FROM watch_entries WHERE localOnly = 0) + (SELECT COUNT(*) FROM subscriptions) +
               (SELECT COUNT(*) FROM playlist_items) + (SELECT COUNT(*) FROM playlists WHERE builtIn IS NULL) +
               (SELECT COUNT(*) FROM search_history) + (SELECT COUNT(*) FROM feedback)
        """
    )
    abstract suspend fun syncedRowCount(): Int

    @Query("DELETE FROM videos")
    abstract suspend fun clearVideos()

    @Query("DELETE FROM subscriptions")
    abstract suspend fun clearSubscriptions()

    @Query("DELETE FROM feed_items")
    abstract suspend fun clearFeed()

    @Query("DELETE FROM playlist_items")
    abstract suspend fun clearAllPlaylistItems()

    @Query("DELETE FROM playlists")
    abstract suspend fun clearPlaylists()

    @Query("DELETE FROM feedback")
    abstract suspend fun clearFeedback()

    @Query("DELETE FROM search_history")
    abstract suspend fun clearSearches()

    /** Empties every library table (used by "Replace" when restoring a backup). */
    @Transaction
    open suspend fun clearLibrary() {
        clearVideos()
        clearWatchEntries()
        clearSubscriptions()
        clearFeed()
        clearAllPlaylistItems()
        clearPlaylists()
        clearFeedback()
        clearSearches()
    }

    companion object {
        /**
         * A Liked list entry `i` (with its video row `v`) that is a song: a video row marked music
         * or a music watch row, not a Short. The Music tab's Liked songs are these, the You tab's
         * Liked videos all the others (a like with no video row among them).
         */
        const val LIKED_SONG =
            "(v.videoId IS NOT NULL AND v.isShort = 0 AND (v.isMusic = 1 OR EXISTS " +
                "(SELECT 1 FROM watch_entries w WHERE w.videoId = i.videoId AND w.isMusic = 1)))"
    }
}
