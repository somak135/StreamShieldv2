package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.scrobble.ScrobbleRule
import com.example.sync.SyncDao
import com.example.sync.SyncHeardEntity
import com.example.sync.SyncPlaylistIdEntity
import com.example.sync.SyncRecordEntity

/** Table of the original app's (simulated) downloads; unused, kept so the schema stays the same. */
@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String,
    val qualityOptionId: String,
    val qualityBadge: String,
    val formatContainer: String, // MP4, WEBM, M4A, OPUS
    val fileExtension: String,
    val isAudioOnly: Boolean,
    val durationSeconds: Int,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val storageSavedBytes: Long,
    val status: String, // DOWNLOADING, PAUSED, COMPLETED, FAILED
    val localFilePath: String,
    val sourceStreamUrl: String,
    val sourcePageUrl: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val url: String,
    val category: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "watch_history")
data class WatchHistoryEntity(
    @PrimaryKey val videoUrl: String,
    val title: String,
    val channelName: String,
    val playbackSpeedUsed: Float,
    val visitedAt: Long = System.currentTimeMillis()
)

@Dao
interface BookmarkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Query("SELECT * FROM bookmarks ORDER BY createdAt ASC")
    suspend fun allBookmarks(): List<BookmarkEntity>

    @Query("DELETE FROM bookmarks")
    suspend fun clearBookmarks()
}

@Dao
interface WatchHistoryDao {
    @Query("DELETE FROM watch_history")
    suspend fun clearAllHistory()
}

@Database(
    entities = [
        DownloadEntity::class, BookmarkEntity::class, WatchHistoryEntity::class,
        VideoEntity::class, WatchEntryEntity::class, SubscriptionEntity::class, FeedItemEntity::class,
        PlaylistEntity::class, PlaylistItemEntity::class, FeedbackEntity::class, SearchHistoryEntity::class,
        OfflineItemEntity::class, PlayEventEntity::class, SmartRemovedEntity::class,
        SyncRecordEntity::class, SyncPlaylistIdEntity::class, SyncHeardEntity::class,
        UploadBaselineEntity::class, NotifiedUploadEntity::class
    ],
    version = 10,
    exportSchema = false
)
abstract class StreamShieldDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun libraryDao(): LibraryDao
    abstract fun offlineDao(): OfflineDao
    abstract fun syncDao(): SyncDao

    companion object {
        @Volatile
        private var INSTANCE: StreamShieldDatabase? = null

        /**
         * Version 2 adds the local library tables. The SQL must match the entity classes exactly
         * (Room validates the schema after migrating); `LibraryTest` checks this.
         * The old `watch_history` rows are copied into `videos` / `watch_entries`.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `videos` (`videoId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`channelId` TEXT NOT NULL, `channelName` TEXT NOT NULL, `durationSec` INTEGER NOT NULL, " +
                        "`viewCount` INTEGER NOT NULL, `isMusic` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `watch_entries` (`videoId` TEXT NOT NULL, `positionSec` INTEGER NOT NULL, " +
                        "`durationSec` INTEGER NOT NULL, `watchedFraction` REAL NOT NULL, `firstWatchedAt` INTEGER NOT NULL, " +
                        "`lastWatchedAt` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `isMusic` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `subscriptions` (`channelId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`subscribedAt` INTEGER NOT NULL, `lastRefreshedAt` INTEGER NOT NULL, `stale` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`channelId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `feed_items` (`videoId` TEXT NOT NULL, `channelId` TEXT NOT NULL, " +
                        "`channelName` TEXT NOT NULL, `title` TEXT NOT NULL, `publishedAt` INTEGER NOT NULL, " +
                        "`viewCount` INTEGER NOT NULL, PRIMARY KEY(`videoId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `kind` TEXT NOT NULL, `builtIn` TEXT, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_items` (`playlistId` INTEGER NOT NULL, `videoId` TEXT NOT NULL, " +
                        "`position` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `videoId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `feedback` (`targetId` TEXT NOT NULL, `type` TEXT NOT NULL, " +
                        "`targetType` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`targetId`, `type`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `search_history` (`query` TEXT NOT NULL, `lastUsedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`query`))"
                )
                // Carry over v1 history (video ids are the 11 characters after "v=").
                db.execSQL(
                    "INSERT OR IGNORE INTO `videos` (videoId, title, channelId, channelName, durationSec, viewCount, isMusic, updatedAt) " +
                        "SELECT substr(videoUrl, instr(videoUrl, 'v=') + 2, 11), title, '', channelName, 0, 0, 0, visitedAt " +
                        "FROM watch_history WHERE instr(videoUrl, 'v=') > 0"
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO `watch_entries` (videoId, positionSec, durationSec, watchedFraction, firstWatchedAt, " +
                        "lastWatchedAt, playCount, isMusic) " +
                        "SELECT substr(videoUrl, instr(videoUrl, 'v=') + 2, 11), 0, 0, 0.0, visitedAt, visitedAt, 1, 0 " +
                        "FROM watch_history WHERE instr(videoUrl, 'v=') > 0"
                )
            }
        }

        /** Version 3: downloads, the listening log and removed smart downloads (OfflineEntities.kt). */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `offline_items` (`id` TEXT NOT NULL, `videoId` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `channelId` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                        "`durationSec` INTEGER NOT NULL, `isMusic` INTEGER NOT NULL, `audioOnly` INTEGER NOT NULL, " +
                        "`targetHeight` INTEGER NOT NULL, `qualityLabel` TEXT NOT NULL, `origin` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, `totalBytes` INTEGER NOT NULL, `downloadedBytes` INTEGER NOT NULL, " +
                        "`location` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `error` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `completedAt` INTEGER NOT NULL, `smartSection` TEXT NOT NULL, " +
                        "`smartRank` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `play_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`videoId` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `listenedSec` INTEGER NOT NULL, " +
                        "`durationSec` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `isMusic` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `smart_removed` (`videoId` TEXT NOT NULL, `removedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))"
                )
            }
        }

        /** Version 4: feed items know whether they are Shorts (from the feed's link). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feed_items` ADD COLUMN `isShort` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Version 5: library sync (`com.example.sync`, SyncEntities.kt): the version of every
         * synced record, custom playlists' sync ids and what other devices played.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_records` (`type` TEXT NOT NULL, `key` TEXT NOT NULL, `u` INTEGER NOT NULL, " +
                        "`d` TEXT NOT NULL, `x` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, `extra` TEXT NOT NULL DEFAULT '', " +
                        "PRIMARY KEY(`type`, `key`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_playlist_ids` (`localId` INTEGER NOT NULL, `syncId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`localId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_heard` (`videoId` TEXT NOT NULL, `deviceId` TEXT NOT NULL, " +
                        "`sec` INTEGER NOT NULL, `durationSec` INTEGER NOT NULL, PRIMARY KEY(`videoId`, `deviceId`))"
                )
            }
        }

        /**
         * Version 6 (recommendations, December 2026): the listening log is read for the last 90
         * days through an index on `startedAt` (the log itself is kept) and notes what happened in
         * a play's first 30 s (`flags`); `sync_heard` notes when another device's seconds last
         * grew (`at`). Existing rows get 0 for both.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `play_events` ADD COLUMN `flags` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_play_events_startedAt` ON `play_events` (`startedAt`)")
                db.execSQL("ALTER TABLE `sync_heard` ADD COLUMN `at` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Version 7 (24 December 2026): a video's row knows whether it is a Short (`isShort`), so
         * For you counts a liked or disliked Short half (ForYouRule version 8) after the Shorts
         * tab forgot it. Existing rows get 0 (marked later where the app still knows: the Shorts
         * tab's seen list, the subscriptions' feeds, a `short` an older version kept from sync).
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `videos` ADD COLUMN `isShort` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Version 8 (better Subscriptions, December 2026): feed items know their kind (video,
         * Short, live stream; existing Shorts become kind 1, the rest 0 until the next refresh
         * tells), feed items are indexed by channel and by time, subscriptions note feed misses
         * and gone channels ([GoneRule]), and two tables serve the new upload alerts (baselines
         * and alerts sent). All local, none synced.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feed_items` ADD COLUMN `kind` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `feed_items` SET `kind` = 1 WHERE `isShort` = 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feed_items_channelId` ON `feed_items` (`channelId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feed_items_publishedAt` ON `feed_items` (`publishedAt`)")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `missStreak` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `firstMissAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `goneState` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `goneText` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `goneCheckedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `goneNotifiedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `subscriptions` ADD COLUMN `pageAskedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `upload_baselines` (`channelId` TEXT NOT NULL, `lastSeenAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`channelId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notified_uploads` (`videoId` TEXT NOT NULL, `notifiedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`videoId`))"
                )
            }
        }

        /**
         * Version 9 (25 December 2026): imported history more than 90 days old stays on this
         * phone, out of library sync (`watch_entries.localOnly`, and `localSince`, the time a
         * watch clear is measured against; see [WatchEntryEntity]). Existing rows get 0: they
         * sync as before.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watch_entries` ADD COLUMN `localOnly` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `watch_entries` ADD COLUMN `localSince` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Version 10 (25 December 2026): a download knows whether it is a song from YouTube
         * Music's side of the app (`offline_items.fromMusicTab`, see [OfflineItemEntity]), because
         * ListenBrainz hears only of songs (the owner's decision). Smart downloads on one artist's
         * "Artist - Topic" channel (YouTube Music's songs, Art Tracks; not "Various Artists -
         * Topic") get 1, as new ones do; smart downloads of music videos ("Artist - Song (Official
         * Video)" by an artist's or label's channel) get 0 ([ScrobbleRule.ART_TRACK_CHANNEL_SQL];
         * the same test as [OfflineDao.markSmartSongs], which also fixes, once, databases that came
         * to this version when every smart download got 1). A download made by hand before this
         * version does not tell whether it was made in the Music tab or in the normal player (both
         * were saved alike, as music), so it gets 0: a music video from the normal player would
         * otherwise go to ListenBrainz under its YouTube title. Downloaded again in the Music tab,
         * such a song counts: the download that is there gets the mark and YouTube Music's names,
         * without being fetched again (StreamShieldViewModel.enqueueDownload). The up-next cache is
         * never stored, so it has no rows here.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `offline_items` ADD COLUMN `fromMusicTab` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `offline_items` SET `fromMusicTab` = 1 WHERE `origin` = 'SMART' AND " + ScrobbleRule.ART_TRACK_CHANNEL_SQL)
            }
        }

        fun getInstance(context: Context): StreamShieldDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StreamShieldDatabase::class.java,
                    "streamshield_offline.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
