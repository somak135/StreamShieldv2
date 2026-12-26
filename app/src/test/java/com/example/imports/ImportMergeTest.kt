package com.example.imports

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BuiltInPlaylist
import com.example.data.LibraryRepository
import com.example.data.PlaylistKind
import com.example.data.StreamShieldDatabase
import com.example.data.SubscriptionEntity
import com.example.data.SubscriptionFeedClient
import com.example.data.VideoEntity
import com.example.data.WatchEntryEntity
import com.example.imports.ImportFixtures.DESPACITO
import com.example.imports.ImportFixtures.GANGNAM
import com.example.imports.ImportFixtures.KURZGESAGT
import com.example.imports.ImportFixtures.RICK
import com.example.imports.ImportFixtures.RICK_CHANNEL
import com.example.imports.ImportFixtures.VERITASIUM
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
import java.io.ByteArrayInputStream
import java.io.File

/** How an import meets the library: what is there wins, it only adds, and a second run changes nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportMergeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private lateinit var library: LibraryRepository
    private val clock = SubscriptionFeedClient.parseIso8601("2026-12-24T12:00:00Z")
    private val day = 24L * 60 * 60 * 1000
    /** A live stream in the NewPipe fixture's Favourites, never watched. */
    private val LOFI_LIVE = "jfKfPfyJRdk"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        library = LibraryRepository(db.libraryDao()) { clock }
    }

    @After
    fun tearDown() = db.close()

    private fun import(vararg files: Pair<ByteArray, String>): ImportResult = runBlocking {
        val c = ImportCollector()
        val scanner = ImportScanner(File(context.cacheDir, "import-merge"))
        for ((bytes, name) in files) scanner.read(ByteArrayInputStream(bytes), name, c)
        c.finish { ids -> db.libraryDao().videosFor(ids).associate { it.videoId to it.title } }
        val writer = ImportWriter(db, library) { clock }
        writer.write(c, writer.planHistory(c, syncOn = false))
    }

    private fun everything(): List<Pair<ByteArray, String>> {
        val np = ImportFixtures.newPipeDb(File(context.cacheDir, "merge-np.db"), "import/newpipe_schema_9.sql", 9)
        return listOf(
            ImportFixtures.takeoutZipEn() to "takeout.zip",
            ImportFixtures.takeoutZipDe() to "takeout-de.zip",
            ImportFixtures.takeoutHistoryHtml.toByteArray() to "watch-history.html",
            np.readBytes() to "newpipe.db",
            ImportFixtures.libreTube.toByteArray() to "libretube.json",
            ImportFixtures.freeTubeProfiles.toByteArray() to "profiles.db",
            ImportFixtures.freeTubeHistory.toByteArray() to "history.db",
            ImportFixtures.freeTubePlaylists.toByteArray() to "playlists.db",
            ImportFixtures.freeTubeSearch.toByteArray() to "search.db"
        )
    }

    /** The whole library as text. */
    private fun dump(): String = runBlocking {
        val dao = db.libraryDao()
        listOf(
            dao.allVideos().sortedBy { it.videoId },
            dao.allWatchEntries().sortedBy { it.videoId },
            dao.allSubscriptions().sortedBy { it.channelId },
            dao.allPlaylists().sortedBy { it.id },
            dao.allPlaylistItems(),
            dao.allSearches().sortedBy { it.query }
        ).joinToString("\n")
    }

    @Test
    fun `importing the same files again changes nothing`() {
        val first = import(*everything().toTypedArray())
        assertEquals(29, first.historyAdded)
        assertEquals(3, first.subscriptionsAdded)
        val before = dump()
        val second = import(*everything().toTypedArray())
        assertEquals(ImportResult(), second)
        assertEquals(before, dump())
    }

    @Test
    fun `an existing entry never goes backwards`() = runBlocking {
        val dao = db.libraryDao()
        val oct15 = SubscriptionFeedClient.parseIso8601("2026-10-15T00:00:00Z")
        val dec20 = SubscriptionFeedClient.parseIso8601("2026-12-20T00:00:00Z")
        dao.upsertWatchEntry(WatchEntryEntity(RICK, 100, 213, 0.47f, oct15, dec20, 1, false))
        dao.upsertVideo(VideoEntity(RICK, "Rick Astley - Never Gonna Give You Up (Official Video)", "", "", 213, 0, false, 5L))
        import(ImportFixtures.takeoutHistoryEn.toByteArray() to "watch-history.json")
        val w = dao.getWatchEntry(RICK)!!
        assertEquals("watched on this phone after Takeout's views: position and time stay", 100, w.positionSec)
        assertEquals(dec20, w.lastWatchedAt)
        assertEquals("the first view was earlier", SubscriptionFeedClient.parseIso8601("2026-10-01T09:00:00Z"), w.firstWatchedAt)
        assertEquals(2, w.playCount)
        assertEquals(0.95f, w.watchedFraction)
        val v = dao.getVideo(RICK)!!
        assertEquals("the app's title wins", "Rick Astley - Never Gonna Give You Up (Official Video)", v.title)
        assertEquals("a blank channel is filled", RICK_CHANNEL, v.channelId)
        assertEquals(5L, v.updatedAt)
    }

    @Test
    fun `a newer viewing moves the time, and the position only when the import knows one`() = runBlocking {
        val dao = db.libraryDao()
        val sep1 = SubscriptionFeedClient.parseIso8601("2026-09-01T00:00:00Z")
        dao.upsertWatchEntry(WatchEntryEntity(RICK, 50, 213, 0.2f, sep1, sep1, 4, false))
        import(ImportFixtures.takeoutHistoryEn.toByteArray() to "watch-history.json")
        var w = dao.getWatchEntry(RICK)!!
        assertEquals(SubscriptionFeedClient.parseIso8601("2026-11-02T10:00:00Z"), w.lastWatchedAt)
        assertEquals("Takeout has no position", 50, w.positionSec)
        assertEquals("plays only grow", 4, w.playCount)
        // FreeTube knows where it was left, later still.
        import(ImportFixtures.freeTubeHistory.toByteArray() to "history.db")
        w = dao.getWatchEntry(RICK)!!
        assertEquals(1796000000000L, w.lastWatchedAt)
        assertEquals(213, w.positionSec)
        assertEquals(1f, w.watchedFraction)
    }

    @Test
    fun `subscriptions keep their names, blank names are filled, none is removed`() = runBlocking {
        val dao = db.libraryDao()
        dao.insertSubscription(SubscriptionEntity(KURZGESAGT, "Kurzgesagt (mine)", 1L, 0L, false))
        dao.insertSubscription(SubscriptionEntity(VERITASIUM, "", 1L, 0L, false))
        dao.insertSubscription(SubscriptionEntity("UCaaaaaaaaaaaaaaaaaaaaaa", "Not in the file", 1L, 0L, false))
        val result = import(ImportFixtures.subscriptionsEn.toByteArray() to "subscriptions.csv")
        assertEquals(0, result.subscriptionsAdded)
        val subs = dao.allSubscriptions().associateBy { it.channelId }
        assertEquals("Kurzgesagt (mine)", subs.getValue(KURZGESAGT).name)
        assertEquals("Veritasium, Science", subs.getValue(VERITASIUM).name)
        assertEquals(3, subs.size)
    }

    @Test
    fun `built-in lists, Favorites as its own playlist, playlists found again by name`() = runBlocking {
        val dao = db.libraryDao()
        val chill = library.createPlaylist("Chill", PlaylistKind.VIDEO)
        library.addToPlaylist(chill, GANGNAM, PlaylistKind.VIDEO)
        val result = import(
            ImportFixtures.watchLaterCsv.toByteArray() to "Watch later-videos.csv",
            ImportFixtures.freeTubePlaylists.toByteArray() to "playlists.db",
            ImportFixtures.libreTube.toByteArray() to "libretube.json",
            ImportFixtures.takeoutLikes.toByteArray() to "likes.json"
        )
        val lists = dao.allPlaylists()
        val watchLater = lists.single { it.builtIn == BuiltInPlaylist.WATCH_LATER.name }
        val liked = lists.single { it.builtIn == BuiltInPlaylist.LIKED.name }
        val items = dao.allPlaylistItems().groupBy { it.playlistId }
        assertEquals(listOf(GANGNAM, RICK), items.getValue(watchLater.id).sortedBy { it.position }.map { it.videoId })
        assertEquals(listOf(GANGNAM), items.getValue(liked.id).map { it.videoId })
        val favorites = lists.single { it.name == "Favorites" }
        assertEquals(null, favorites.builtIn)
        assertEquals(listOf(DESPACITO), items.getValue(favorites.id).map { it.videoId })
        // "Chill" was there: the import's song goes after what it held.
        assertEquals(1, lists.count { it.name == "Chill" && it.kind == PlaylistKind.VIDEO.name })
        assertEquals(listOf(GANGNAM, ImportFixtures.QUEEN_SONG), items.getValue(chill).sortedBy { it.position }.map { it.videoId })
        assertEquals("Favorites and Piped list are new", 2, result.playlistsCreated)
        assertEquals("Bohemian Rhapsody", dao.getVideo(ImportFixtures.QUEEN_SONG)!!.title)
    }

    @Test
    fun `history without times goes to the bottom, in its order`() = runBlocking {
        val dao = db.libraryDao()
        val jan2020 = SubscriptionFeedClient.parseIso8601("2020-01-01T00:00:00Z")
        dao.upsertWatchEntry(WatchEntryEntity("oldvideo001", 0, 0, 1f, jan2020, jan2020, 1, false))
        import(ImportFixtures.libreTube.toByteArray() to "libretube.json")
        val rick = dao.getWatchEntry(RICK)!!
        val despacito = dao.getWatchEntry(DESPACITO)!!
        val gangnam = dao.getWatchEntry(GANGNAM)!!
        assertTrue(rick.lastWatchedAt <= jan2020 - day)
        assertTrue(rick.lastWatchedAt > despacito.lastWatchedAt)
        assertTrue(despacito.lastWatchedAt > gangnam.lastWatchedAt)
        assertEquals(dao.recentHistory(10).first().videoId, "oldvideo001")
        // Positions from the file; no position: watched.
        assertEquals(141, despacito.positionSec)
        assertEquals(0.5f, despacito.watchedFraction, 0.001f)
        assertEquals(0.95f, gangnam.watchedFraction)
        // An empty library: at the latest 400 days ago (out of the recommendations' 90 days).
        dao.clearLibrary()
        import(ImportFixtures.libreTube.toByteArray() to "libretube.json")
        assertTrue(dao.getWatchEntry(RICK)!!.lastWatchedAt <= clock - 400 * day)
    }

    @Test
    fun `searches, a later time wins and those without one go below`() = runBlocking {
        val dao = db.libraryDao()
        library.recordSearch("lofi")
        import(ImportFixtures.freeTubeSearch.toByteArray() to "search.db", ImportFixtures.libreTube.toByteArray() to "lt.json")
        assertEquals("the phone's own search is later", clock, dao.getSearch("lofi")!!.lastUsedAt)
        assertTrue(dao.getSearch("lofi hip hop")!!.lastUsedAt <= clock - 400 * day)
    }

    @Test
    fun `an imported library backs up as a stream and the backup is recognised as StreamShield's`() = runBlocking {
        import(*everything().toTypedArray())
        val backup = com.example.data.BackupManager(db, com.example.data.UserPreferencesRepository(context)) { clock }
        val out = java.io.ByteArrayOutputStream()
        backup.export(out)
        val text = out.toString("UTF-8")
        assertTrue("app comes first", text.startsWith("{\"app\":\"StreamShield\""))
        val summary = backup.summarize(text)
        assertEquals(db.libraryDao().allWatchEntries().size, summary.history)
        assertEquals(db.libraryDao().allSubscriptions().size, summary.subscriptions)
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(out.toByteArray()), "streamshield-backup.json", c)
        assertTrue(c.summary().ownBackup)
        assertTrue(c.summary().isEmpty)
    }

    @Test
    fun `titles the files did not give are asked for, only blank ones, and not for long without answers`() = runBlocking {
        val dao = db.libraryDao()
        import(ImportFixtures.watchLaterCsv.toByteArray() to "Watch later-videos.csv")
        dao.upsertVideo(VideoEntity(RICK, "Rick Astley - Never Gonna Give You Up", RICK_CHANNEL, "Rick Astley", 213, 0, false, 5L))
        val asked = ArrayList<String>()
        val found = TitleBackfill { id ->
            synchronized(asked) { asked += id }
            if (id == GANGNAM) "PSY - GANGNAM STYLE (강남스타일) M/V" to "officialpsy" else null
        }.fill(db, library, listOf(GANGNAM, RICK))
        assertEquals(1, found)
        assertEquals("a known title is not asked for", listOf(GANGNAM), asked)
        val v = dao.getVideo(GANGNAM)!!
        assertEquals("PSY - GANGNAM STYLE (강남스타일) M/V", v.title)
        assertEquals("officialpsy", v.channelName)
        // No answers at all (no network): it stops after three rounds.
        asked.clear()
        TitleBackfill { id -> synchronized(asked) { asked += id }; null }.fill(db, library, List(40) { ImportFixtures.videoId(it) })
        assertEquals(3 * TitleBackfill.PARALLEL, asked.size)
    }

    @Test
    fun `with sync on, history beyond what a snapshot carries stays out, the newest first`() = runBlocking {
        val dao = db.libraryDao()
        dao.upsertWatchEntry(WatchEntryEntity(RICK, 0, 0, 1f, 1L, 1L, 1, false))
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(ImportFixtures.takeoutWrapped(30) { "Watched $it" }.toByteArray()), "w.json", c)
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(ImportFixtures.takeoutHistoryEn.toByteArray()), "w2.json", c)
        c.finish()
        val writer = ImportWriter(db, library) { clock }
        // 1 row in the library, 32 videos in the files (Rick is there already), room for 11 in all.
        val plan = writer.planHistory(c, syncOn = true, budget = 11)
        assertEquals(32, c.history.size)
        assertEquals("Rick (already there) and the 10 newest", 11, plan.kept.size)
        assertTrue(plan.kept.any { it.videoId == RICK })
        assertEquals(21, plan.leftOut)
        val newest = c.history.values.filter { it.videoId != RICK }.sortedByDescending { it.last }.take(10).map { it.videoId }.toSet()
        assertEquals(newest, plan.kept.map { it.videoId }.filter { it != RICK }.toSet())
        assertEquals(32, writer.planHistory(c, syncOn = false).kept.size)
        val result = writer.write(c, plan)
        assertEquals(21, result.historyLeftOut)
        assertEquals(11, dao.allWatchEntries().size)
    }

    // ---- found by the review (December 2026) ------------------------------------------------

    @Test
    fun `undated playlist videos are not taken for videos saved now`() = runBlocking {
        val dao = db.libraryDao()
        val np = ImportFixtures.newPipeDb(File(context.cacheDir, "merge-np-seeds.db"), "import/newpipe_schema_9.sql", 9)
        import(np.readBytes() to "newpipe.db")
        val favourites = dao.allPlaylists().single { it.name == "Favourites" }
        val items = dao.allPlaylistItems().filter { it.playlistId == favourites.id }.sortedBy { it.position }
        assertEquals(listOf(RICK, LOFI_LIVE), items.map { it.videoId })
        // Below everything, out of the recommendations' 90 days, a second apart in the playlist's order.
        assertTrue(items.all { it.addedAt <= clock - 400 * day })
        assertTrue(items[0].addedAt > items[1].addedAt)
        // The live stream was never watched: saved "just now" it would be a strong For you seed.
        val user = com.example.recommend.ForYouRepository(context) { db }.userSignals(clock)
        assertTrue(user.watches.any { it.videoId == LOFI_LIVE && it.saved })
        val seeds = com.example.recommend.ForYouRule.seedPool(user.watches, clock).map { it.first.videoId }
        assertFalse(LOFI_LIVE in seeds)
        // The app's own saves still count as now.
        library.addToPlaylist(favourites.id, GANGNAM, PlaylistKind.VIDEO)
        assertEquals(clock, dao.allPlaylistItems().single { it.videoId == GANGNAM }.addedAt)
    }

    @Test
    fun `with sync on, searches only while the library holds few, and rows it has cost nothing`() = runBlocking {
        val dao = db.libraryDao()
        library.subscribe(KURZGESAGT, "Kurzgesagt")
        for (i in 0 until 5) dao.upsertSearch(com.example.data.SearchHistoryEntity("query $i", clock - i * 1000L))
        fun collector(): ImportCollector {
            val c = ImportCollector()
            ImportScanner(context.cacheDir).read(ByteArrayInputStream(ImportFixtures.takeoutWrapped(30) { "Watched $it" }.toByteArray()), "w.json", c)
            for (i in 0 until 1500) c.add(ImportItem.Search("query $i", clock - i * 1000L))
            c.add(ImportItem.Subscription(KURZGESAGT, "Kurzgesagt"))
            runBlocking { c.finish() }
            return c
        }
        val writer = ImportWriter(db, library) { clock }
        // 6 records in the library, room for 1,026: the known subscription and searches cost
        // nothing, new searches go up to 1,000 in the library, the 25 newest videos fill the rest.
        val c = collector()
        val plan = writer.planHistory(c, syncOn = true, budget = 1026)
        assertEquals(1000, plan.searches.size)
        assertEquals("query 0", plan.searches.first())
        assertEquals("query 999", plan.searches.last())
        assertEquals(500, plan.searchesLeftOut)
        assertEquals(25, plan.kept.size)
        assertEquals(5, plan.leftOut)
        assertEquals(1026, plan.recordsAfter)
        assertTrue(ImportTexts.body(c.summary(), plan.leftOut, plan.searchesLeftOut).contains("the 5 oldest watched videos from the last 90 days and the 500 oldest searches stay out"))
        val first = writer.write(c, plan)
        assertEquals(995, first.searchesAdded)
        assertEquals(1026, dao.syncedRowCount())
        // The same file again: nothing more.
        val again = collector()
        val second = writer.write(again, writer.planHistory(again, syncOn = true, budget = 1026))
        assertEquals(ImportResult(historyLeftOut = 5), second)
        assertEquals(1026, dao.syncedRowCount())
    }

    @Test
    fun `without sync everything is imported, and the summary says when sync could not carry it`() = runBlocking {
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(ImportFixtures.takeoutWrapped(30) { "Watched $it" }.toByteArray()), "w.json", c)
        for (i in 0 until 1500) c.add(ImportItem.Search("query $i", clock - i * 1000L))
        c.finish()
        val plan = ImportWriter(db, library) { clock }.planHistory(c, syncOn = false)
        assertEquals(30, plan.kept.size)
        assertEquals(1500, plan.searches.size)
        assertEquals(1530, plan.recordsAfter)
        assertFalse(ImportTexts.body(c.summary(), 0, 0, plan.recordsAfter).contains("turn sync on"))
        val big = ImportTexts.body(c.summary(), 0, 0, com.example.sync.SyncBudget.RECORDS + 1)
        assertTrue(big.contains("After this import the library has about ${formatCount(com.example.sync.SyncBudget.RECORDS + 1)} items that would sync, too many to turn sync on later."))
    }
}
