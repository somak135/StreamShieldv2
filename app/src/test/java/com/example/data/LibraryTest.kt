package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.sync.SyncHeardEntity
import com.example.sync.SyncPlaylistIdEntity
import com.example.sync.SyncRecordEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Builds a version-1 database exactly as Room created it, then opens it with the current version (migrations 1 → 10). */
    @Test
    fun `migration 1 to 2 keeps old history and matches the entities`() = runBlocking {
        val name = "migration-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                    "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                    "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                    "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                    "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                    "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                    "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                    "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
            )
            db.execSQL("INSERT INTO watch_history VALUES ('https://m.youtube.com/watch?v=abcdefghijk', 'Old video', 'Old channel', 1.0, 1000)")
            db.version = 1
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(
                StreamShieldDatabase.MIGRATION_1_2, StreamShieldDatabase.MIGRATION_2_3, StreamShieldDatabase.MIGRATION_3_4,
                StreamShieldDatabase.MIGRATION_4_5, StreamShieldDatabase.MIGRATION_5_6, StreamShieldDatabase.MIGRATION_6_7,
                StreamShieldDatabase.MIGRATION_7_8, StreamShieldDatabase.MIGRATION_8_9, StreamShieldDatabase.MIGRATION_9_10
            )
            .allowMainThreadQueries()
            .build()
        val history = room.libraryDao().recentHistory(10)
        assertEquals(1, history.size)
        assertEquals("abcdefghijk", history[0].videoId)
        assertEquals("Old video", history[0].title)
        assertEquals("Old channel", history[0].channelName)
        // Version 7: the old video is not known to be a Short.
        assertFalse(room.libraryDao().getVideo("abcdefghijk")!!.isShort)
        // Version 5's sync tables are there and work (Room checked them against the entities).
        val sync = room.syncDao()
        sync.upsert(SyncRecordEntity("watch", "abcdefghijk", 1000, "dev", x = false, dirty = true))
        assertEquals("", sync.get("watch", "abcdefghijk")!!.extra)
        sync.insertPlaylistId(SyncPlaylistIdEntity(1, "syncid"))
        assertEquals(1L, sync.localIdFor("syncid"))
        sync.insertHeard(listOf(SyncHeardEntity("abcdefghijk", "dev", 30, 60)))
        assertEquals(30, room.offlineDao().listenedTotals().single().listenedSec)
        // Version 6: the play log's flags and index on startedAt, sync_heard's time.
        val offline = room.offlineDao()
        val id = offline.insertPlay(PlayEventEntity(videoId = "abcdefghijk", startedAt = 5_000, listenedSec = 10, durationSec = 60, completed = false, isMusic = false))
        offline.updatePlay(id, 12, 60, false, flags = 1)
        assertEquals(listOf("abcdefghijk"), offline.troubledSince(0))
        // Flags are written as they are learned and add up; progress keeps them.
        offline.addPlayFlags(id, 2)
        offline.updatePlay(id, 12, 60, false)
        assertEquals(3, offline.playsSince(0).single().flags)
        assertEquals(42, offline.listenedTotalsSince(0).single().listenedSec)
        assertEquals(30, offline.listenedTotalsSince(6_000).single().listenedSec)   // the other device's only
        assertEquals(0L, sync.heardFor("abcdefghijk").single().at)
        assertTrue(indexes(room, "play_events").contains("index_play_events_startedAt"))
        room.close()
    }

    /** The indexes of [table] (names). */
    private fun indexes(room: StreamShieldDatabase, table: String): List<String> {
        val out = ArrayList<String>()
        room.openHelper.readableDatabase.query("PRAGMA index_list(`$table`)").use { c ->
            val name = c.getColumnIndex("name")
            while (c.moveToNext()) out += c.getString(name)
        }
        return out
    }

    /**
     * A version-5 database with plays and other devices' seconds (made by the migrations up to 5,
     * as on the phones), opened with version 6: everything is kept, the new columns are 0, the
     * index is there (Room checks the rest against the entities).
     */
    @Test
    fun `migration 5 to 6 keeps the play log and adds flags, the index and the heard time`() = runBlocking {
        val name = "migration-5-6.db"
        context.deleteDatabase(name)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                            "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                            "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                            "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                            "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                            "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
                    )
                    StreamShieldDatabase.MIGRATION_1_2.migrate(db)
                    StreamShieldDatabase.MIGRATION_2_3.migrate(db)
                    StreamShieldDatabase.MIGRATION_3_4.migrate(db)
                    StreamShieldDatabase.MIGRATION_4_5.migrate(db)
                    db.execSQL("INSERT INTO play_events (videoId, startedAt, listenedSec, durationSec, completed, isMusic) VALUES ('song0000001', 1000, 200, 240, 1, 1)")
                    db.execSQL("INSERT INTO play_events (videoId, startedAt, listenedSec, durationSec, completed, isMusic) VALUES ('video000001', 2000, 15, 600, 0, 0)")
                    db.execSQL("INSERT INTO sync_heard (videoId, deviceId, sec, durationSec) VALUES ('video000001', 'laptop', 120, 600)")
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).let { helper ->
            helper.writableDatabase.version
            helper.close()
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(StreamShieldDatabase.MIGRATION_5_6, StreamShieldDatabase.MIGRATION_6_7, StreamShieldDatabase.MIGRATION_7_8, StreamShieldDatabase.MIGRATION_8_9, StreamShieldDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        val offline = room.offlineDao()
        val plays = offline.playsSince(0).sortedBy { it.startedAt }
        assertEquals(listOf("song0000001", "video000001"), plays.map { it.videoId })
        assertEquals(listOf(0, 0), plays.map { it.flags })
        assertEquals(listOf(200, 15), plays.map { it.listenedSec })
        assertEquals(listOf(SyncHeardEntity("video000001", "laptop", 120, 600, at = 0L)), room.syncDao().heardFor("video000001"))
        assertEquals(135, offline.listenedTotalsSince(0).first { it.videoId == "video000001" }.listenedSec)
        assertTrue(offline.troubledSince(0).isEmpty())
        assertTrue(indexes(room, "play_events").contains("index_play_events_startedAt"))
        // The index serves the 90-day read.
        val plan = StringBuilder()
        room.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN SELECT * FROM play_events WHERE startedAt >= 1500").use { c ->
            while (c.moveToNext()) plan.append(c.getString(c.columnCount - 1))
        }
        assertTrue(plan.toString(), plan.contains("index_play_events_startedAt"))
        room.close()
    }

    /**
     * A version-6 database with videos (made by the migrations up to 6, as on the phones), opened
     * with version 7: the videos are kept and not known to be Shorts; a Short can then be marked
     * (Room checks the rest against the entities).
     */
    @Test
    fun `migration 6 to 7 keeps the videos and adds the Short mark`() = runBlocking {
        val name = "migration-6-7.db"
        context.deleteDatabase(name)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(6) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                            "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                            "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                            "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                            "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                            "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
                    )
                    StreamShieldDatabase.MIGRATION_1_2.migrate(db)
                    StreamShieldDatabase.MIGRATION_2_3.migrate(db)
                    StreamShieldDatabase.MIGRATION_3_4.migrate(db)
                    StreamShieldDatabase.MIGRATION_4_5.migrate(db)
                    StreamShieldDatabase.MIGRATION_5_6.migrate(db)
                    db.execSQL(
                        "INSERT INTO videos (videoId, title, channelId, channelName, durationSec, viewCount, isMusic, updatedAt) " +
                            "VALUES ('video000001', 'A video', 'UCaaaaaaaaaaaaaaaaaaaaaa', 'Chan', 600, 10, 0, 1000)"
                    )
                    db.execSQL(
                        "INSERT INTO videos (videoId, title, channelId, channelName, durationSec, viewCount, isMusic, updatedAt) " +
                            "VALUES ('short000001', 'A Short', 'UCaaaaaaaaaaaaaaaaaaaaaa', 'Chan', 30, 0, 0, 2000)"
                    )
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).let { helper ->
            helper.writableDatabase.version
            helper.close()
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(StreamShieldDatabase.MIGRATION_6_7, StreamShieldDatabase.MIGRATION_7_8, StreamShieldDatabase.MIGRATION_8_9, StreamShieldDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        val dao = room.libraryDao()
        val videos = dao.allVideos().sortedBy { it.videoId }
        assertEquals(listOf("short000001", "video000001"), videos.map { it.videoId })
        assertEquals(listOf("A Short", "A video"), videos.map { it.title })
        assertEquals(listOf(false, false), videos.map { it.isShort })
        // Liked in the Shorts tab: marked, and a later write that does not know keeps the mark.
        val repo = LibraryRepository(dao) { 5_000L }
        repo.rememberVideo("short000001", "A Short", "", "", 0, 0, false, isShort = true)
        repo.rememberVideo("short000001", "A Short (renamed)", "", "", 31, 0, false)
        val short = dao.getVideo("short000001")!!
        assertTrue(short.isShort)
        assertEquals("A Short (renamed)", short.title)
        assertFalse(dao.getVideo("video000001")!!.isShort)
        room.close()
    }

    /**
     * A version-7 database with subscriptions and feed items (made by the migrations up to 7, as
     * on the phones), opened with version 8: everything is kept, feed Shorts become kind 1 and the
     * rest 0, feed items get their indices, subscriptions get no misses and are not gone, and the
     * alert tables work (Room checks the rest against the entities).
     */
    @Test
    fun `migration 7 to 8 keeps the feed and subscriptions and adds kinds, gone channels and alerts`() = runBlocking {
        val name = "migration-7-8.db"
        context.deleteDatabase(name)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                            "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                            "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                            "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                            "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                            "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
                    )
                    StreamShieldDatabase.MIGRATION_1_2.migrate(db)
                    StreamShieldDatabase.MIGRATION_2_3.migrate(db)
                    StreamShieldDatabase.MIGRATION_3_4.migrate(db)
                    StreamShieldDatabase.MIGRATION_4_5.migrate(db)
                    StreamShieldDatabase.MIGRATION_5_6.migrate(db)
                    StreamShieldDatabase.MIGRATION_6_7.migrate(db)
                    db.execSQL(
                        "INSERT INTO subscriptions (channelId, name, subscribedAt, lastRefreshedAt, stale) " +
                            "VALUES ('UCaaaaaaaaaaaaaaaaaaaaaa', 'Chan', 1000, 2000, 1)"
                    )
                    db.execSQL(
                        "INSERT INTO feed_items (videoId, channelId, channelName, title, publishedAt, viewCount, isShort) " +
                            "VALUES ('video000001', 'UCaaaaaaaaaaaaaaaaaaaaaa', 'Chan', 'A video', 5000, 10, 0)"
                    )
                    db.execSQL(
                        "INSERT INTO feed_items (videoId, channelId, channelName, title, publishedAt, viewCount, isShort) " +
                            "VALUES ('short000001', 'UCaaaaaaaaaaaaaaaaaaaaaa', 'Chan', 'A Short', 6000, 0, 1)"
                    )
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).let { helper ->
            helper.writableDatabase.version
            helper.close()
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(StreamShieldDatabase.MIGRATION_7_8, StreamShieldDatabase.MIGRATION_8_9, StreamShieldDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        val dao = room.libraryDao()
        val sub = dao.allSubscriptions().single()
        assertEquals(SubscriptionEntity("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 1000, 2000, stale = true), sub)
        assertFalse(sub.isGone)
        val kinds = dao.allFeedItems().associate { it.videoId to (it.kind to it.isShort) }
        assertEquals(mapOf("video000001" to (FeedKind.VIDEO to false), "short000001" to (FeedKind.SHORT to true)), kinds)
        // Hide Shorts in the query: the Short is left out.
        val repo = LibraryRepository(dao) { 10_000L }
        assertEquals(listOf("video000001"), repo.feed(10, hideShorts = true).first().map { it.videoId })
        // The new columns and tables work.
        repo.setChannelHealth(
            "UCaaaaaaaaaaaaaaaaaaaaaa",
            GoneRule.Health(missStreak = 2, firstMissAt = 3, gone = true, goneText = "gone", goneCheckedAt = 4, pageAskedAt = 6)
        )
        assertEquals("gone", dao.getSubscription("UCaaaaaaaaaaaaaaaaaaaaaa")!!.goneText)
        assertEquals(6L, dao.getSubscription("UCaaaaaaaaaaaaaaaaaaaaaa")!!.pageAskedAt)
        repo.saveAlertBaselines(mapOf("UCaaaaaaaaaaaaaaaaaaaaaa" to 5_000L))
        repo.recordNotified(listOf("video000001"))
        assertEquals(mapOf("UCaaaaaaaaaaaaaaaaaaaaaa" to 5_000L), repo.alertBaselines())
        assertEquals(setOf("video000001"), repo.notifiedAmong(listOf("video000001", "short000001")))
        // The feed's indices (a refresh reads and replaces one channel's rows).
        assertTrue(indexes(room, "feed_items").containsAll(listOf("index_feed_items_channelId", "index_feed_items_publishedAt")))
        room.close()
    }

    /**
     * A version-8 database with watched videos (made by the migrations up to 8, as on the
     * phones), opened with version 9: the videos are kept and sync as before (not local history);
     * local history can then be written, counted and left out of what syncs.
     */
    @Test
    fun `migration 8 to 9 keeps history and adds the local history mark`() = runBlocking {
        val name = "migration-8-9.db"
        context.deleteDatabase(name)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                            "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                            "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                            "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                            "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                            "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
                    )
                    StreamShieldDatabase.MIGRATION_1_2.migrate(db)
                    StreamShieldDatabase.MIGRATION_2_3.migrate(db)
                    StreamShieldDatabase.MIGRATION_3_4.migrate(db)
                    StreamShieldDatabase.MIGRATION_4_5.migrate(db)
                    StreamShieldDatabase.MIGRATION_5_6.migrate(db)
                    StreamShieldDatabase.MIGRATION_6_7.migrate(db)
                    StreamShieldDatabase.MIGRATION_7_8.migrate(db)
                    db.execSQL(
                        "INSERT INTO watch_entries (videoId, positionSec, durationSec, watchedFraction, firstWatchedAt, lastWatchedAt, playCount, isMusic) " +
                            "VALUES ('video000001', 30, 600, 0.05, 1000, 2000, 1, 0)"
                    )
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).let { helper ->
            helper.writableDatabase.version
            helper.close()
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(StreamShieldDatabase.MIGRATION_8_9, StreamShieldDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        val dao = room.libraryDao()
        assertEquals(WatchEntryEntity("video000001", 30, 600, 0.05f, 1000, 2000, 1, false), dao.getWatchEntry("video000001"))
        assertFalse(dao.getWatchEntry("video000001")!!.localOnly)
        assertEquals(0L, dao.getWatchEntry("video000001")!!.localSince)
        assertEquals(1, dao.syncedRowCount())
        // The new columns work: local history is counted apart and is not what syncs.
        dao.upsertWatchEntry(WatchEntryEntity("video000002", 0, 0, 0.95f, 500, 500, 1, false, localOnly = true, localSince = 700))
        assertEquals(1, dao.localHistoryCount())
        assertEquals(1, dao.syncedRowCount())
        assertEquals(listOf("video000001"), dao.syncedWatchEntries().map { it.videoId })
        assertEquals(listOf("video000002"), dao.localWatchIdsAmong(listOf("video000001", "video000002")))
        // A clear goes by both times: at 600 the row stays (made local at 700), ordinary rows are not touched.
        assertEquals(0, dao.deleteLocalHistoryBefore(600))
        assertEquals(700L, dao.getWatchEntry("video000002")!!.localSince)
        dao.upsertWatchEntry(WatchEntryEntity("video000003", 0, 0, 0.95f, 500, 500, 1, false, localOnly = true))
        assertEquals(1, dao.deleteLocalHistoryBefore(600))
        assertNull(dao.getWatchEntry("video000003"))
        dao.endLocalHistory("video000002")
        assertEquals(0, dao.localHistoryCount())
        assertEquals(0L, dao.getWatchEntry("video000002")!!.localSince)
        // History shows both, as before.
        assertEquals(2, dao.recentHistory(10).size)
        room.close()
    }

    /**
     * A version-9 database with downloads (made by the migrations up to 9, as on the phones),
     * opened with version 10: every download is kept; smart downloads on an "Artist - Topic"
     * channel become songs for ListenBrainz, smart music videos and downloads made by hand do not
     * (those cannot tell the Music tab from the normal player), and new rows keep the mark.
     */
    @Test
    fun `migration 9 to 10 marks smart songs`() = runBlocking {
        val name = "migration-9-10.db"
        context.deleteDatabase(name)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(9) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `videoId` TEXT NOT NULL, " +
                            "`title` TEXT NOT NULL, `channelName` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `qualityOptionId` TEXT NOT NULL, " +
                            "`qualityBadge` TEXT NOT NULL, `formatContainer` TEXT NOT NULL, `fileExtension` TEXT NOT NULL, " +
                            "`isAudioOnly` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
                            "`downloadedBytes` INTEGER NOT NULL, `storageSavedBytes` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                            "`localFilePath` TEXT NOT NULL, `sourceStreamUrl` TEXT NOT NULL, `sourcePageUrl` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                            "`url` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `watch_history` (`videoUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `channelName` TEXT NOT NULL, " +
                            "`playbackSpeedUsed` REAL NOT NULL, `visitedAt` INTEGER NOT NULL, PRIMARY KEY(`videoUrl`))"
                    )
                    StreamShieldDatabase.MIGRATION_1_2.migrate(db)
                    StreamShieldDatabase.MIGRATION_2_3.migrate(db)
                    StreamShieldDatabase.MIGRATION_3_4.migrate(db)
                    StreamShieldDatabase.MIGRATION_4_5.migrate(db)
                    StreamShieldDatabase.MIGRATION_5_6.migrate(db)
                    StreamShieldDatabase.MIGRATION_6_7.migrate(db)
                    StreamShieldDatabase.MIGRATION_7_8.migrate(db)
                    StreamShieldDatabase.MIGRATION_8_9.migrate(db)
                    fun download(id: String, origin: String, music: Int, audio: Int, channel: String = "Channel") = db.execSQL(
                        "INSERT INTO offline_items (id, videoId, title, channelId, channelName, durationSec, isMusic, audioOnly, " +
                            "targetHeight, qualityLabel, origin, status, totalBytes, downloadedBytes, location, mimeType, error, " +
                            "createdAt, completedAt, smartSection, smartRank) VALUES " +
                            "('$id', '${id.substringBefore(':')}', 'Title', '', '$channel', 200, $music, $audio, " +
                            "0, '', '$origin', 'DONE', 1, 1, '/nowhere', 'audio/mp4', '', 1000, 2000, '', 0)"
                    )
                    // Smart downloads (an Art Track, a music video, a compilation's song), then a song
                    // and a video downloaded by hand.
                    download("smart000001:a", "SMART", music = 1, audio = 1, channel = "Singer - Topic")
                    download("smart000002:a", "SMART", music = 1, audio = 1, channel = "SingerVEVO")
                    download("smart000003:a", "SMART", music = 1, audio = 1, channel = "Various Artists - Topic")
                    download("songs000001:a", "MANUAL", music = 1, audio = 1, channel = "Singer - Topic")
                    download("video000001:v", "MANUAL", music = 0, audio = 0)
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).let { helper ->
            helper.writableDatabase.version
            helper.close()
        }

        val room = Room.databaseBuilder(context, StreamShieldDatabase::class.java, name)
            .addMigrations(StreamShieldDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        val offline = room.offlineDao()
        assertEquals(5, offline.allItems().size)
        val smart = offline.getItem("smart000001:a")!!
        assertTrue(smart.isSmart && smart.fromMusicTab)
        val smartVideo = offline.getItem("smart000002:a")!!
        assertTrue(smartVideo.isSmart && smartVideo.isMusic)
        assertFalse(smartVideo.fromMusicTab)
        assertFalse(offline.getItem("smart000003:a")!!.fromMusicTab)
        val song = offline.getItem("songs000001:a")!!
        assertTrue(song.isMusic)
        assertFalse(song.fromMusicTab)
        assertFalse(offline.getItem("video000001:v")!!.fromMusicTab)
        assertEquals("Title", song.title)
        assertEquals("/nowhere", song.location)
        // The migration and the pass at start agree: nothing left to fix.
        assertEquals(0, offline.markSmartSongs())
        // The smart downloads' query is untouched.
        assertEquals(listOf("smart000001:a", "smart000002:a", "smart000003:a"), offline.smartItems().map { it.id }.sorted())
        // New rows keep the mark; one written without it gets the column's default.
        offline.upsertItem(song.copy(id = "songs000002:a", videoId = "songs000002", fromMusicTab = true))
        assertTrue(offline.getItem("songs000002:a")!!.fromMusicTab)
        room.openHelper.writableDatabase.execSQL(
            "INSERT INTO offline_items (id, videoId, title, channelId, channelName, durationSec, isMusic, audioOnly, " +
                "targetHeight, qualityLabel, origin, status, totalBytes, downloadedBytes, location, mimeType, error, " +
                "createdAt, completedAt, smartSection, smartRank) VALUES " +
                "('songs000003:a', 'songs000003', 'T', '', 'C', 200, 1, 1, 0, '', 'MANUAL', 'DONE', 1, 1, '', '', '', 1, 1, '', 0)"
        )
        assertFalse(offline.getItem("songs000003:a")!!.fromMusicTab)
        room.close()
    }

    /**
     * Smart downloads are songs for ListenBrainz only on an "Artist - Topic" channel: rows the first
     * version 10 marked all alike are fixed by the pass at start (in SQL, the same test as
     * ScrobbleRule.isArtTrackChannel), and a finished download is marked on the names it is saved
     * under. Downloads made by hand keep their mark.
     */
    @Test
    fun `smart song marks`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val offline = db.offlineDao()
        fun item(n: Int, origin: OfflineOrigin, channel: String, mark: Boolean, done: Boolean = true) = OfflineItemEntity(
            id = "vid0000000$n:a", videoId = "vid0000000$n", title = "Title", channelId = "", channelName = channel,
            durationSec = 200, isMusic = true, audioOnly = true, targetHeight = 0, qualityLabel = "", origin = origin.name,
            status = if (done) OfflineStatus.DONE.name else OfflineStatus.QUEUED.name, totalBytes = 1, downloadedBytes = 1,
            location = "", mimeType = "", error = "", createdAt = 1, completedAt = 1, smartSection = "", smartRank = 0,
            fromMusicTab = mark
        )
        // Names the SQL test must judge as ScrobbleRule.isArtTrackChannel does.
        val channels = listOf(
            "Singer - Topic", "SingerVEVO", "Universal Music", "Singer - topic", "Singer -Topic", "Singer - Topic ",
            " - Topic", "Topic", "Beyoncé - Topic", "Singer - Topic - Live", "Various Artists - Topic",
            "The Various Artists - Topic", "various artists - Topic"
        )
        channels.forEachIndexed { i, channel -> offline.upsertItem(item(i, OfflineOrigin.SMART, channel, mark = true)) }
        // A smart Art Track not marked yet (chosen under the artist's name), and downloads made by hand.
        offline.upsertItem(item(10, OfflineOrigin.SMART, "Singer - Topic", mark = false, done = false).copy(id = "smartsong10:a"))
        offline.upsertItem(item(11, OfflineOrigin.MANUAL, "SingerVEVO", mark = true).copy(id = "musictab011:a"))
        offline.upsertItem(item(12, OfflineOrigin.MANUAL, "Singer - Topic", mark = false).copy(id = "fromplay012:a"))

        val wrong = channels.count { !com.example.scrobble.ScrobbleRule.isArtTrackChannel(it) } + 1
        assertEquals(wrong, offline.markSmartSongs())
        channels.forEachIndexed { i, channel ->
            assertEquals(channel, com.example.scrobble.ScrobbleRule.isArtTrackChannel(channel), offline.getItem("vid0000000$i:a")!!.fromMusicTab)
        }
        assertTrue(offline.getItem("smartsong10:a")!!.fromMusicTab)
        assertTrue(offline.getItem("musictab011:a")!!.fromMusicTab)
        assertFalse(offline.getItem("fromplay012:a")!!.fromMusicTab)
        // Once right, running it again changes nothing.
        assertEquals(0, offline.markSmartSongs())

        // Saved: a smart download takes the mark the downloader gives (NewPipe's uploader); a
        // download made by hand keeps its own, also one set while it was downloading.
        suspend fun done(id: String, origin: OfflineOrigin, channel: String, smartSong: Boolean) =
            offline.markDone(id, origin.name, "/x", "audio/mp4", "Audio", 1, 2, "Song", channel, 200, smartSong)
        offline.upsertItem(item(13, OfflineOrigin.SMART, "Singer", mark = false, done = false).copy(id = "smartdone13:a"))
        assertEquals(1, done("smartdone13:a", OfflineOrigin.SMART, "Singer - Topic", smartSong = true))
        assertTrue(offline.getItem("smartdone13:a")!!.let { it.isDone && it.fromMusicTab && it.channelName == "Singer - Topic" })
        offline.upsertItem(item(14, OfflineOrigin.SMART, "Singer - Topic", mark = true, done = false).copy(id = "smartdone14:a"))
        done("smartdone14:a", OfflineOrigin.SMART, "SingerVEVO", smartSong = false)
        assertFalse(offline.getItem("smartdone14:a")!!.fromMusicTab)
        offline.upsertItem(item(15, OfflineOrigin.MANUAL, "Singer", mark = true, done = false).copy(id = "musictab015:a"))
        done("musictab015:a", OfflineOrigin.MANUAL, "Singer", smartSong = false)
        assertTrue(offline.getItem("musictab015:a")!!.fromMusicTab)
        offline.upsertItem(item(16, OfflineOrigin.MANUAL, "SingerVEVO", mark = false, done = false).copy(id = "fromplay016:a"))
        done("fromplay016:a", OfflineOrigin.MANUAL, "Singer - Topic", smartSong = true)
        assertFalse(offline.getItem("fromplay016:a")!!.fromMusicTab)
        assertEquals(0, offline.markSmartSongs())

        // A smart download asked for by hand in the Music tab while it was fetched: the row is now
        // a regular download with YouTube Music's names. The smart fetch's save changes nothing
        // (its file is deleted), so the regular download fetches its own and keeps those names.
        val fetched = item(17, OfflineOrigin.SMART, "SingerVEVO", mark = false, done = false).copy(id = "replaced017:a")
        offline.upsertItem(fetched)
        val askedFor = fetched.copy(origin = OfflineOrigin.MANUAL.name, title = "Song", channelName = "Singer", fromMusicTab = true)
        offline.upsertItem(askedFor)
        assertEquals(0, done("replaced017:a", OfflineOrigin.SMART, "SingerVEVO", smartSong = false))
        assertEquals(askedFor, offline.getItem("replaced017:a"))
        assertEquals(0, done("nowhere0018:a", OfflineOrigin.SMART, "Singer - Topic", smartSong = true))
        db.close()
    }

    /**
     * OfflineDownloader.markSaved: a finished download is saved under the names of its row as it
     * is when saved, and only while the row is of the kind it was fetched as; the fetch's other
     * writes (progress, status, a skip) too.
     */
    @Test
    fun `saved downloads`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val offline = db.offlineDao()
        fun item(id: String, origin: OfflineOrigin, title: String, channel: String, mark: Boolean) = OfflineItemEntity(
            id = "$id:a", videoId = id, title = title, channelId = "", channelName = channel, durationSec = 200, isMusic = true,
            audioOnly = true, targetHeight = 0, qualityLabel = "", origin = origin.name, status = OfflineStatus.DOWNLOADING.name,
            totalBytes = 0, downloadedBytes = 0, location = "", mimeType = "", error = "", createdAt = 1, completedAt = 0,
            smartSection = "", smartRank = 0, fromMusicTab = mark
        )
        // What NewPipe reads: YouTube's title and uploader.
        suspend fun save(fetchedAs: OfflineItemEntity, title: String, channel: String) = com.example.download.OfflineDownloader.markSaved(
            offline, fetchedAs, title, channel, "/saved", "audio/mp4", "Audio", 5, 200, 9
        )

        // Smart downloads: a song only on an Art Track's channel, by NewPipe's uploader.
        val artTrack = item("smart000001", OfflineOrigin.SMART, "Song", "Singer", mark = false).also { offline.upsertItem(it) }
        assertEquals("Song" to "Singer - Topic", save(artTrack, "Song", "Singer - Topic"))
        assertTrue(offline.getItem(artTrack.id)!!.let { it.isDone && it.fromMusicTab && it.location == "/saved" })
        val musicVideo = item("smart000002", OfflineOrigin.SMART, "Song", "Singer - Topic", mark = true).also { offline.upsertItem(it) }
        assertEquals("Singer - Song (Official Video)" to "SingerVEVO", save(musicVideo, "Singer - Song (Official Video)", "SingerVEVO"))
        assertFalse(offline.getItem(musicVideo.id)!!.fromMusicTab)

        // Asked for by hand in the Music tab while the smart download was fetched: left alone.
        val smart = item("smart000003", OfflineOrigin.SMART, "Singer - Song (Official Video)", "SingerVEVO", mark = false)
        offline.upsertItem(smart)
        val manual = smart.copy(origin = OfflineOrigin.MANUAL.name, title = "Song", channelName = "Singer", fromMusicTab = true,
            status = OfflineStatus.QUEUED.name)
        offline.upsertItem(manual)
        assertNull(save(smart, "Singer - Song (Official Video)", "SingerVEVO"))
        assertEquals(manual, offline.getItem(manual.id))
        // Its own fetch then keeps YouTube Music's names, and the mark.
        assertEquals("Song" to "Singer", save(manual, "Singer - Song (Official Video)", "SingerVEVO"))
        val finished = offline.getItem(manual.id)!!
        assertTrue(finished.isDone && finished.fromMusicTab && finished.title == "Song" && finished.channelName == "Singer")
        // The smart fetch still running writes nothing to it: progress, a failure, a stop, a skip.
        offline.updateProgress(manual.id, OfflineOrigin.SMART.name, OfflineStatus.DOWNLOADING.name, 1, 2)
        offline.updateStatusOf(manual.id, OfflineOrigin.SMART.name, OfflineStatus.FAILED.name, "No connection")
        offline.updateStatusOf(manual.id, OfflineOrigin.SMART.name, OfflineStatus.QUEUED.name, "")
        assertEquals(0, offline.deleteItemOf(manual.id, OfflineOrigin.SMART.name))
        assertEquals(finished, offline.getItem(manual.id))
        // Its own fetch's writes still arrive.
        offline.updateStatusOf(musicVideo.id, OfflineOrigin.SMART.name, OfflineStatus.FAILED.name, "No connection")
        assertEquals("No connection", offline.getItem(musicVideo.id)!!.error)
        offline.updateProgress(musicVideo.id, OfflineOrigin.SMART.name, OfflineStatus.DOWNLOADING.name, 1, 2)
        assertEquals(OfflineStatus.DOWNLOADING.name, offline.getItem(musicVideo.id)!!.status)
        assertEquals(1, offline.deleteItemOf(musicVideo.id, OfflineOrigin.SMART.name))

        // Downloaded in the normal player, then asked for again in the Music tab while fetched:
        // saved under YouTube Music's names, as the row has them now.
        val fromPlayer = item("manual00004", OfflineOrigin.MANUAL, "Singer - Song (Official Video)", "SingerVEVO", mark = false)
        offline.upsertItem(fromPlayer)
        offline.upsertItem(fromPlayer.copy(title = "Song", channelName = "Singer", fromMusicTab = true))
        assertEquals("Song" to "Singer", save(fromPlayer, "Singer - Song (Official Video)", "SingerVEVO"))
        assertTrue(offline.getItem(fromPlayer.id)!!.let { it.isDone && it.fromMusicTab && it.title == "Song" })
        // Only in the normal player: YouTube's names, no song.
        val plain = item("manual00005", OfflineOrigin.MANUAL, "Song", "Singer", mark = false).also { offline.upsertItem(it) }
        assertEquals("Singer - Song (Official Video)" to "SingerVEVO", save(plain, "Singer - Song (Official Video)", "SingerVEVO"))
        assertFalse(offline.getItem(plain.id)!!.fromMusicTab)

        // Deleted while it was fetched: nothing saved.
        val deleted = item("smart000006", OfflineOrigin.SMART, "Song", "Singer - Topic", mark = true)
        assertNull(save(deleted, "Song", "Singer - Topic"))
        assertNull(offline.getItem(deleted.id))
        db.close()
    }

    @Test
    fun `a video a subscription feed links as a Short is marked when its row is written`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val repo = LibraryRepository(db.libraryDao()) { 10_000L }
        val chan = "UCaaaaaaaaaaaaaaaaaaaaaa"
        repo.saveChannelFeed(
            chan, "Chan",
            listOf(
                FeedItemEntity("short000001", chan, "Chan", "A Short", 5_000L, 0, isShort = true),
                FeedItemEntity("video000001", chan, "Chan", "A video", 5_000L, 0)
            )
        )
        repo.rememberVideo("short000001", "A Short", chan, "Chan", 30, 0, false)
        repo.rememberVideo("video000001", "A video", chan, "Chan", 600, 0, false)
        assertTrue(db.libraryDao().getVideo("short000001")!!.isShort)
        assertFalse(db.libraryDao().getVideo("video000001")!!.isShort)
        // markShort marks a row the library has, and makes none for a video it does not have.
        repo.markShort("video000001")
        repo.markShort("unknown0001")
        assertTrue(db.libraryDao().getVideo("video000001")!!.isShort)
        assertEquals(null, db.libraryDao().getVideo("unknown0001"))
        db.close()
    }

    @Test
    fun `history and playlist rows carry the Short mark (no queue actions for Shorts)`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val repo = LibraryRepository(db.libraryDao()) { 10_000L }
        repo.rememberVideo("short000001", "A Short", "", "", 30, 0, false, isShort = true)
        repo.rememberVideo("video000001", "A video", "", "", 600, 0, false)
        repo.recordProgress("short000001", 10, 30, false, newSession = true)
        repo.recordProgress("video000001", 10, 600, false, newSession = true)
        // Watched without a row in videos (LEFT JOIN): not a Short.
        repo.recordProgress("unknown0001", 10, 600, false, newSession = true)
        val history = repo.recentHistory(5).associate { it.videoId to it.isShort }
        assertEquals(mapOf("short000001" to true, "video000001" to false, "unknown0001" to false), history)
        assertEquals(history, repo.history(5).first().associate { it.videoId to it.isShort })

        repo.ensureBuiltInPlaylists()
        val liked = repo.builtInPlaylistId(BuiltInPlaylist.LIKED)
        repo.addToPlaylist(liked, "short000001", PlaylistKind.VIDEO)
        repo.addToPlaylist(liked, "video000001", PlaylistKind.VIDEO)
        repo.addToPlaylist(liked, "unknown0001", PlaylistKind.VIDEO)
        assertEquals(
            mapOf("short000001" to true, "video000001" to false, "unknown0001" to false),
            repo.playlistVideos(liked).first().associate { it.videoId to it.isShort }
        )
        db.close()
    }

    @Test
    fun `backups keep the Short mark, older backups restore without it`() = runBlocking {
        val prefs = UserPreferencesRepository(context)
        val from = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        val repo = LibraryRepository(from.libraryDao()) { 10_000L }
        repo.rememberVideo("short000001", "A Short", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 30, 0, false, isShort = true)
        repo.rememberVideo("video000001", "A video", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 600, 0, false)
        val json = BackupManager(from, prefs) { 10_000L }.export()
        from.close()
        val videos = org.json.JSONObject(json).getJSONArray("videos")
        val byId = (0 until videos.length()).map { videos.getJSONObject(it) }.associateBy { it.getString("videoId") }
        assertTrue(byId.getValue("short000001").getBoolean("isShort"))
        // Written only for Shorts, as older apps never wrote it.
        assertFalse(byId.getValue("video000001").has("isShort"))

        val to = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        BackupManager(to, prefs) { 20_000L }.import(json, ImportMode.REPLACE)
        assertTrue(to.libraryDao().getVideo("short000001")!!.isShort)
        assertFalse(to.libraryDao().getVideo("video000001")!!.isShort)

        // A backup from before the mark: not known to be a Short; merged in, it never unmarks one.
        val older = """{"app":"StreamShield","format":1,"videos":[
            {"videoId":"short000001","title":"A Short","channelId":"","channelName":"","durationSec":30,"viewCount":0,"isMusic":false,"updatedAt":1},
            {"videoId":"short000002","title":"Another","channelId":"","channelName":"","durationSec":20,"viewCount":0,"isMusic":false,"updatedAt":1}]}"""
        BackupManager(to, prefs) { 30_000L }.import(older, ImportMode.MERGE)
        assertTrue(to.libraryDao().getVideo("short000001")!!.isShort)
        assertFalse(to.libraryDao().getVideo("short000002")!!.isShort)
        to.close()
    }

    @Test
    fun `history, subscriptions and playlists round trip`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        var clock = 10_000L
        val repo = LibraryRepository(db.libraryDao()) { clock }

        repo.rememberVideo("vid00000001", "Title", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 600, 10, false)
        repo.recordProgress("vid00000001", 120, 600, false, newSession = true)
        clock += 1_000
        repo.recordProgress("vid00000001", 60, 600, false, newSession = false)
        val entry = repo.recentHistory(5).single()
        assertEquals(60, entry.positionSec)
        assertEquals(0.2f, entry.watchedFraction, 0.001f) // furthest point is kept
        assertEquals(1, entry.playCount)
        assertEquals("Chan", entry.channelName)

        // Empty values never overwrite known ones.
        repo.rememberVideo("vid00000001", "", "", "", 0, 0, false)
        assertEquals("Title", repo.recentHistory(5).single().title)

        assertTrue(repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan"))
        assertFalse(repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan"))
        assertFalse(repo.subscribe("not-a-channel", "x"))
        repo.saveChannelFeed(
            "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan",
            listOf(FeedItemEntity("feedvid0001", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", "New", 5_000L, 3))
        )
        assertEquals(1, db.libraryDao().allSubscriptions().size)
        repo.unsubscribe("UCaaaaaaaaaaaaaaaaaaaaaa")
        assertTrue(db.libraryDao().allSubscriptions().isEmpty())

        repo.ensureBuiltInPlaylists()
        repo.ensureBuiltInPlaylists()
        val laterId = repo.builtInPlaylistId(BuiltInPlaylist.WATCH_LATER)
        assertTrue(repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "vid00000001", currentlyIn = false))
        assertNotNull(db.libraryDao().getPlaylist(laterId))
        val custom = repo.createPlaylist("Mix", PlaylistKind.VIDEO)
        repo.addToPlaylist(custom, "vid00000001", PlaylistKind.VIDEO)
        repo.addToPlaylist(custom, "vid00000002", PlaylistKind.VIDEO)
        repo.deletePlaylist(laterId) // built-in: ignored
        assertNotNull(db.libraryDao().getPlaylist(laterId))
        db.close()
    }

    @Test
    fun `rss feed is parsed`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
             <title>Some Channel</title>
             <author><name>Some Channel</name></author>
             <entry>
              <yt:videoId>AAAAAAAAAAA</yt:videoId>
              <yt:channelId>UCbbbbbbbbbbbbbbbbbbbbbb</yt:channelId>
              <title>First &amp; best</title>
              <published>2026-10-20T15:00:12+02:00</published>
              <media:group><media:title>First</media:title><media:community><media:statistics views="1234"/></media:community></media:group>
             </entry>
             <entry>
              <yt:videoId>BBBBBBBBBBB</yt:videoId>
              <link rel="alternate" href="https://www.youtube.com/shorts/BBBBBBBBBBB"/>
              <title>Second</title>
              <published>2026-10-19T00:00:00Z</published>
             </entry>
            </feed>
        """.trimIndent()
        val feed = SubscriptionFeedClient.parse("UCbbbbbbbbbbbbbbbbbbbbbb", xml)!!
        assertEquals("Some Channel", feed.channelName)
        assertEquals(2, feed.items.size)
        assertEquals("First & best", feed.items[0].title)
        assertEquals(1234L, feed.items[0].viewCount)
        assertEquals("Some Channel", feed.items[1].channelName)
        assertEquals(false, feed.items[0].isShort)
        assertEquals(true, feed.items[1].isShort)
        // 15:00:12 at +02:00 is 13:00:12 UTC.
        assertEquals(SubscriptionFeedClient.parseIso8601("2026-10-20T13:00:12Z"), feed.items[0].publishedAt)
    }

    @Test
    fun `video pages hide the tabs, every other page keeps them`() {
        assertTrue(isYouTubeVideoPage("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(isYouTubeVideoPage("https://m.youtube.com/shorts/abcdefghijk"))
        assertTrue(isYouTubeVideoPage("https://www.youtube.com/live/abcdefghijk"))
        assertTrue(isYouTubeVideoPage("https://www.youtube.com/embed/abcdefghijk"))
        assertFalse(isYouTubeVideoPage("https://m.youtube.com/results?search_query=lofi"))
        assertFalse(isYouTubeVideoPage("https://m.youtube.com/channel/UCcccccccccccccccccccccc"))
        assertFalse(isYouTubeVideoPage("https://m.youtube.com/@somechannel/live"))
        assertFalse(isYouTubeVideoPage("https://m.youtube.com/"))
        assertFalse(isYouTubeVideoPage("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(isYouTubeVideoPage("https://example.com/watch?v=dQw4w9WgXcQ"))
    }
}
