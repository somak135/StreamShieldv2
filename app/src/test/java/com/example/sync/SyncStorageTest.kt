package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackupManager
import com.example.data.BuiltInPlaylist
import com.example.data.FeedItemEntity
import com.example.data.FeedbackType
import com.example.data.ImportMode
import com.example.data.LibraryRepository
import com.example.data.PlayEventEntity
import com.example.data.PlaylistKind
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.data.VideoEntity
import com.example.imports.ImportCollector
import com.example.imports.ImportScanner
import com.example.imports.ImportWriter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom
import java.util.concurrent.Executor

/** Sync's tables, the recorder (local changes) and the applier (merged records into the library). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncStorageTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private var clock = 1_767_000_000_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun library(self: String = "me") = SyncLibrary(db, { self }, { clock }, SecureRandom())

    private fun rec(json: String): SyncRecord = SyncRecord.fromJson(SyncJson.parse(json))!!

    /** An engine that syncs (with a pretend post box), and the library repository it records. */
    private fun syncingRepo(): Pair<SyncEngine, LibraryRepository> = runBlocking {
        val box = FakePostBox { clock }
        val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), "Test phone")
        assertTrue(engine.startNew("https://sync.test").ok)
        engine to LibraryRepository(db.libraryDao(), engine.recorder) { clock }
    }

    @Test
    fun `listened totals add other devices' seconds`() = runBlocking {
        val offline = db.offlineDao()
        offline.insertPlay(PlayEventEntity(videoId = "vid", startedAt = 1, listenedSec = 100, durationSec = 300, completed = false, isMusic = false))
        offline.insertPlay(PlayEventEntity(videoId = "vid", startedAt = 2, listenedSec = 50, durationSec = 300, completed = false, isMusic = false))
        db.syncDao().insertHeard(listOf(SyncHeardEntity("vid", "laptop", 120, 300), SyncHeardEntity("other", "laptop", 30, 60)))
        val totals = offline.listenedTotals().associateBy { it.videoId }
        assertEquals(270, totals.getValue("vid").listenedSec)
        assertEquals(300, totals.getValue("vid").durationSec)
        assertEquals(30, totals.getValue("other").listenedSec)
        assertEquals(150, db.syncDao().ownListenedTotals().single().listenedSec)
    }

    @Test
    fun `nothing is recorded while sync is off`() = runBlocking {
        val engine = SyncEngine(db, MemorySyncStateStore(), FakePostBox { clock }.client(), { clock }, SecureRandom(), "Test phone")
        val repo = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        repo.recordProgress("vid00000001", 10, 100, false, newSession = true)
        repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan")
        assertEquals(0, db.syncDao().all().size)
    }

    @Test
    fun `local changes get new versions of this device`() = runBlocking {
        val (engine, repo) = syncingRepo()
        val dao = db.syncDao()
        val me = engine.deviceId

        repo.recordProgress("vid00000001", 10, 100, false, newSession = true)
        val first = dao.get("watch", "vid00000001")!!
        assertEquals(clock, first.u)
        assertEquals(me, first.d)
        assertFalse(first.x)
        assertTrue(first.dirty)
        // The clock did not move: u still grows (u = max(now, previous u + 1)).
        repo.recordProgress("vid00000001", 20, 100, false, newSession = false)
        assertEquals(clock + 1, dao.get("watch", "vid00000001")!!.u)
        repo.deleteHistoryEntry("vid00000001")
        assertTrue(dao.get("watch", "vid00000001")!!.x)

        assertTrue(repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan"))
        assertFalse(dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.x)
        clock += 1000
        repo.saveChannelFeed("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan renamed", emptyList())
        assertEquals(clock, dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.u)
        repo.unsubscribe("UCaaaaaaaaaaaaaaaaaaaaaa")
        assertTrue(dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.x)

        repo.setFeedback("vid00000002", FeedbackType.DISLIKED, true)
        assertFalse(dao.get("fb", "DISLIKED:vid00000002")!!.x)
        repo.setFeedback("vid00000002", FeedbackType.DISLIKED, false)
        assertTrue(dao.get("fb", "DISLIKED:vid00000002")!!.x)

        repo.recordSearch("  lofi beats  ")
        assertFalse(dao.get("search", "lofi beats")!!.x)
        repo.deleteSearch("lofi beats")
        assertTrue(dao.get("search", "lofi beats")!!.x)

        // Playlists: a random sync id; built-in lists by name.
        val id = repo.createPlaylist("Mix", PlaylistKind.MUSIC)
        val syncId = dao.syncIdFor(id)!!
        assertEquals(22, syncId.length)
        assertFalse(dao.get("pl", syncId)!!.x)
        repo.renamePlaylist(id, "Mix 2")
        repo.rememberVideo("vid00000003", "Song", "UCbbbbbbbbbbbbbbbbbbbbbb", "Band", 200, 0, true)
        repo.addToPlaylist(id, "vid00000003", PlaylistKind.MUSIC)
        repo.addToPlaylist(id, "vid00000004", PlaylistKind.MUSIC)
        assertFalse(dao.get("pli", "$syncId|vid00000003")!!.x)
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, "vid00000003", currentlyIn = false)
        assertFalse(dao.get("pli", "WATCH_LATER|vid00000003")!!.x)
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000003", currentlyIn = false)
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, "vid00000003", currentlyIn = true)
        assertTrue(dao.get("pli", "LIKED|vid00000003")!!.x)

        // Moving swaps two items; both get new versions.
        val before = dao.get("pli", "$syncId|vid00000004")!!.u
        clock += 1000
        val items = db.libraryDao().allPlaylistItems().filter { it.playlistId == id }
        repo.moveInPlaylist(items.map { com.example.data.PlaylistVideo(id, it.videoId, it.position, "", "", "", 0) }, 1, -1)
        assertTrue(dao.get("pli", "$syncId|vid00000004")!!.u > before)
        assertEquals(listOf("vid00000004", "vid00000003"), dao.playlistItems(id).map { it.videoId })

        // Deleting the playlist: a tombstone; its items keep their content for a possible return.
        repo.deletePlaylist(id)
        assertTrue(dao.get("pl", syncId)!!.x)
        assertNull(dao.syncIdFor(id))
        val stashed = SyncLibrary.parseExtra(dao.get("pli", "$syncId|vid00000003")!!.extra)
        assertEquals("Song", stashed["ti"])
        assertEquals(true, stashed["m"])
        val kept = library(me).snapshotRecords(0).first { it.id == "pli|$syncId|vid00000003" }
        assertFalse(kept.x)
        assertEquals("Song", kept.str("ti"))

        // Clearing history: one clear record newer than every watch record; their rows go.
        repo.recordProgress("vid00000005", 10, 100, false, newSession = true)
        val newest = dao.get("watch", "vid00000005")!!.u
        repo.clearHistory()
        val clear = dao.get("clear", "watch")!!
        assertTrue(clear.u > newest)
        assertTrue(dao.ofType("watch").isEmpty())
        // A later watch is newer than the clear even with a slow clock.
        repo.recordProgress("vid00000006", 10, 100, false, newSession = true)
        assertTrue(dao.get("watch", "vid00000006")!!.u > clear.u)
        engine.stop()
        assertEquals(0, dao.dirtyCount())
    }

    @Test
    fun `joining marks live records with their own time unless they changed since sync stopped`() = runBlocking {
        val (engine, repo) = syncingRepo()
        val dao = db.syncDao()
        val chan = "UCaaaaaaaaaaaaaaaaaaaaaa"
        repo.subscribe(chan, "Chan")
        clock += 1_000
        repo.recordProgress("vid00000001", 10, 100, false, newSession = true)
        repo.recordProgress("vid00000002", 20, 100, false, newSession = true)
        val id = repo.createPlaylist("Mix", PlaylistKind.VIDEO)
        val syncId = dao.syncIdFor(id)!!
        clock += 60_000
        repo.renamePlaylist(id, "Mix 2") // a version newer than the playlist's own time
        val renamed = dao.get("pl", syncId)!!.u
        assertTrue(engine.syncNow().ok)
        clock += 1_000
        repo.recordSearch("lofi") // not sent yet when sync stops
        val searched = dao.get("search", "lofi")!!.u
        assertTrue(engine.stop().ok)
        // Sent records note what they read when sync stopped; one still to be sent does not.
        assertTrue(SyncLibrary.parseExtra(dao.get("sub", chan)!!.extra).containsKey(SyncLibrary.AT_STOP))
        assertFalse(SyncLibrary.parseExtra(dao.get("search", "lofi")!!.extra).containsKey(SyncLibrary.AT_STOP))
        // A note never reaches a record.
        assertFalse(library(engine.deviceId).snapshotRecords(0).any { r -> r.body.keys.any { it.startsWith("~") } })

        // While sync is off (nothing recorded): a rename and a removal.
        clock += 60_000
        repo.renamePlaylist(id, "Mix 3")
        repo.deleteHistoryEntry("vid00000002")
        clock += 60_000
        library(engine.deviceId).markAllForJoin()
        // Unchanged: its own time (SPEC 4).
        assertEquals(db.libraryDao().getSubscription(chan)!!.subscribedAt, dao.get("sub", chan)!!.u)
        assertEquals(db.libraryDao().getWatchEntry("vid00000001")!!.lastWatchedAt, dao.get("watch", "vid00000001")!!.u)
        // Changed while off, or never sent: newer than the version it had, so the change is not
        // lost to the space's copy of that version.
        assertEquals(renamed + 1, dao.get("pl", syncId)!!.u)
        assertEquals(searched + 1, dao.get("search", "lofi")!!.u)
        // Removed while off: forgotten, not a tombstone to send (joining only adds).
        assertNull(dao.get("watch", "vid00000002"))
        assertTrue(dao.all().none { it.x || it.extra.contains(SyncLibrary.AT_STOP) })
        assertTrue(dao.all().all { it.dirty && it.d == engine.deviceId })
    }

    @Test
    fun `joining again keeps an unchanged record's version as it is, whoever made it`() = runBlocking {
        // "me" sorts after "B": with a version of its own, a tie of `u` would go to this device.
        val lib = library("me")
        val watch = rec("""{"t":"watch","k":"vid1","u":$clock,"d":"B","x":false,"p":12.5,"n":600,"f":0.5,"f0":$clock,"l":$clock,"m":false,"plays":{"B":1},"heard":{"B":12},"ti":"T","ci":"UCc","cn":"C"}""")
        val sub = rec("""{"t":"sub","k":"UCaaaaaaaaaaaaaaaaaaaaaa","u":$clock,"d":"B","x":false,"name":"Chan","at":$clock}""")
        // Its own time is older than its version (a rename): marked with its own time, as before.
        val search = rec("""{"t":"search","k":"lofi","u":${clock + 5},"d":"B","x":false,"at":$clock}""")
        lib.apply(listOf(watch, sub, search))
        lib.markStopped()
        clock += 60_000
        lib.markAllForJoin()
        val dao = db.syncDao()
        // Own time = the version's `u`: that version, its maker and exact position included, to
        // be sent in case the space lacks it; the space's copy then changes nothing anywhere.
        assertSnapshotIs(listOf(watch, sub, search.with(u = clock - 60_000, d = "me")), lib)
        assertTrue(dao.all().all { it.dirty && !it.extra.contains(SyncLibrary.AT_STOP) })
        assertEquals(0, lib.apply(listOf(watch, sub)))
        assertFalse(dao.get("watch", "vid1")!!.dirty || dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.dirty)
    }

    @Test
    fun `applied records reach the tables and read back exactly`() = runBlocking {
        val lib = library()
        val dao = db.syncDao()
        db.libraryDao().upsertVideo(VideoEntity("vid1", "Old title", "", "", 0, 0, false, 1))
        val records = listOf(
            rec("""{"t":"watch","k":"vid1","u":200,"d":"B","x":false,"p":12.5,"n":600,"f":0.16666666666666666,"f0":100,"l":200,"m":false,"plays":{"B":2},"heard":{"B":90},"ti":"","ci":"UCc","cn":"C","zz":"future"}"""),
            rec("""{"t":"sub","k":"UCaaaaaaaaaaaaaaaaaaaaaa","u":5,"d":"B","x":false,"name":"Chan","at":5}"""),
            rec("""{"t":"fb","k":"HIDE_CHANNEL:UCx","u":6,"d":"B","x":false,"at":6}"""),
            rec("""{"t":"fb","k":"LOVED:vid1","u":6,"d":"B","x":false,"at":6,"tt":"video"}"""),
            rec("""{"t":"pl","k":"plOne","u":7,"d":"B","x":false,"name":"Mix","kind":"WEIRD","at":7}"""),
            rec("""{"t":"pli","k":"plOne|v1","u":8,"d":"B","x":false,"pos":1.5,"at":8,"ti":"T1","ci":"","cn":"","n":60,"m":false}"""),
            rec("""{"t":"pli","k":"plOne|v2","u":9,"d":"B","x":false,"pos":1,"at":9,"ti":"T2","ci":"","cn":"","n":60,"m":false}"""),
            rec("""{"t":"pli","k":"plOne|v3","u":9,"d":"B","x":false,"pos":3,"at":9,"ti":"T3","ci":"","cn":"","n":60,"m":true}"""),
            rec("""{"t":"pli","k":"plTwo|v9","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"T9","ci":"","cn":"","n":60,"m":false}"""),
            rec("""{"t":"pl","k":"WATCH_LATER","u":1,"d":"B","x":false,"name":"Watch Later","kind":"VIDEO","at":1}"""),
            rec("""{"t":"pli","k":"LIKED|v5","u":11,"d":"B","x":false,"pos":0,"at":11,"ti":"T5","ci":"UCd","cn":"D","n":61,"m":false}"""),
            rec("""{"t":"search","k":"lofi","u":12,"d":"B","x":false,"at":12}"""),
            rec("""{"t":"later","k":"x","u":13,"d":"B","x":false,"what":[1,2]}"""),
            rec("""{"t":"sub","k":"UCgone","u":3,"d":"B","x":true}""")
        )
        assertEquals(records.size, lib.apply(records))

        // The tables.
        val w = db.libraryDao().getWatchEntry("vid1")!!
        assertEquals(12, w.positionSec)
        assertEquals(2, w.playCount)
        assertEquals("Old title", db.libraryDao().getVideo("vid1")!!.title)
        // When the seconds last grew: the record's last-watched time (local, for the learned ranking).
        assertEquals(listOf(SyncHeardEntity("vid1", "B", 90, 600, at = 200)), dao.heardFor("vid1"))
        assertEquals("CHANNEL", dao.feedback("UCx", "HIDE_CHANNEL")!!.targetType)
        assertNull(dao.feedback("vid1", "LOVED"))
        val plOne = dao.localIdFor("plOne")!!
        assertEquals("VIDEO", db.libraryDao().getPlaylist(plOne)!!.kind)
        assertEquals(listOf("v2" to 0, "v1" to 1, "v3" to 2), dao.playlistItems(plOne).map { it.videoId to it.position })
        assertNull(dao.localIdFor("plTwo"))
        assertEquals("Watch later", db.libraryDao().getBuiltInPlaylist("WATCH_LATER")!!.name)
        val liked = db.libraryDao().getBuiltInPlaylist("LIKED")!!.id
        assertNotNull(dao.playlistItem(liked, "v5"))
        assertEquals("D", db.libraryDao().getVideo("v5")!!.channelName)

        // Read back: exactly what was applied, tables or not.
        assertSnapshotIs(records, lib)
        // Applying the same again changes nothing.
        assertEquals(0, lib.apply(records))
        assertSnapshotIs(records, lib)

        // The playlist that was missing arrives: its item comes out of the row.
        val plTwo = rec("""{"t":"pl","k":"plTwo","u":14,"d":"B","x":false,"name":"Two","kind":"MUSIC","at":14}""")
        lib.apply(listOf(plTwo))
        assertEquals(listOf("v9"), dao.playlistItems(dao.localIdFor("plTwo")!!).map { it.videoId })
        assertSnapshotIs(records + plTwo, lib)

        // plOne is deleted elsewhere, then brought back by a newer rename: the items return.
        val gone = rec("""{"t":"pl","k":"plOne","u":20,"d":"C","x":true}""")
        lib.apply(listOf(gone))
        assertNull(dao.localIdFor("plOne"))
        assertSnapshotIs(records.filterNot { it.id == "pl|plOne" } + plTwo + gone, lib)
        val back = rec("""{"t":"pl","k":"plOne","u":30,"d":"B","x":false,"name":"Mix again","kind":"VIDEO","at":7}""")
        lib.apply(listOf(back))
        val again = dao.localIdFor("plOne")!!
        assertEquals(listOf("v2", "v1", "v3"), dao.playlistItems(again).map { it.videoId })
        assertSnapshotIs(records.filterNot { it.id == "pl|plOne" } + plTwo + back, lib)

        // Before a local change to that playlist its items get plain numbers (new versions of this device).
        lib.renumberIfNeeded(again)
        val renumbered = lib.snapshotRecords(0).filter { it.id.startsWith("pli|plOne|") }.associateBy { it.k }
        assertEquals(listOf(0L, 1L, 2L), listOf("plOne|v2", "plOne|v1", "plOne|v3").map { renumbered.getValue(it).long("pos") })
        assertTrue(renumbered.values.all { it.d == "me" && dao.get("pli", it.k)!!.dirty })
        assertEquals(listOf("v2", "v1", "v3"), dao.playlistItems(again).map { it.videoId })
    }

    private suspend fun assertSnapshotIs(expected: List<SyncRecord>, lib: SyncLibrary) {
        val want = expected.associate { it.id to SyncLibrary.normalize(it).canonical }
        val got = lib.snapshotRecords(0).associate { it.id to it.canonical }
        assertEquals(want.keys.sorted(), got.keys.sorted())
        for (key in want.keys) assertEquals(key, want[key], got[key])
    }

    @Test
    fun `merging keeps the newer position and both devices' counts`() = runBlocking {
        val repo = LibraryRepository(db.libraryDao(), { clock })
        repo.recordProgress("vid1", 100, 600, false, newSession = true)
        val lib = library("me")
        lib.markAllForJoin()
        // Another device watched further and later.
        lib.apply(listOf(rec("""{"t":"watch","k":"vid1","u":${clock + 5000},"d":"B","x":false,"p":300,"n":600,"f":0.5,"f0":${clock - 100},"l":${clock + 5000},"m":false,"plays":{"B":3},"heard":{"B":280},"ti":"T","ci":"","cn":""}""")))
        val w = db.libraryDao().getWatchEntry("vid1")!!
        assertEquals(300, w.positionSec)
        assertEquals(4, w.playCount)
        assertEquals(clock - 100, w.firstWatchedAt)
        // Still to be sent (it now holds this device's play too).
        assertTrue(db.syncDao().get("watch", "vid1")!!.dirty)
        val pushed = lib.preparePush(10).single()
        assertEquals(mapOf("B" to 3L, "me" to 1L), pushed.counts("plays"))
    }

    @Test
    fun `vectors clears applied to the library`() = runBlocking {
        for (case in TestVectors.list("clears")) {
            for (order in listOf("records first", "clear first")) {
                db.clearAllTables()
                val lib = library()
                val clear = TestVectors.record(case["clear"])!!
                @Suppress("UNCHECKED_CAST")
                val records = (case["records"] as List<Any?>).map { TestVectors.record(it)!! }
                if (order == "records first") {
                    lib.apply(records)
                    lib.apply(listOf(clear))
                } else {
                    lib.apply(listOf(clear))
                    lib.apply(records)
                }
                val present = lib.snapshotRecords(0).filter { !it.x && it.t != "clear" }.map { it.id }.toSet()
                assertEquals(order, (case["expectedKept"] as List<*>).toSet(), present)
                for (id in case["expectedDeleted"] as List<*>) {
                    val key = (id as String).substringAfter('|')
                    assertNull(order, db.libraryDao().getWatchEntry(key))
                }
            }
        }
    }

    @Test
    fun `backup imports and takeout record what they changed`() = runBlocking {
        val (engine, repo) = syncingRepo()
        repo.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Chan")
        val dao = db.syncDao()
        clock += 1000
        val before = dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.u
        val backup = BackupManager(db, UserPreferencesRepository(context), engine.recorder) { clock }
        val json = """{"app":"StreamShield","format":1,"subscriptions":[{"channelId":"UCbbbbbbbbbbbbbbbbbbbbbb","name":"B","subscribedAt":5}],
            "history":[{"videoId":"vid00000009","positionSec":5,"durationSec":50,"watchedFraction":0.1,"firstWatchedAt":3,"lastWatchedAt":4,"playCount":1}],
            "playlists":[{"name":"Imported","kind":"VIDEO","builtIn":null,"createdAt":2,"items":["vid00000009"]}]}"""
        backup.import(json, ImportMode.MERGE)
        assertFalse(dao.get("sub", "UCbbbbbbbbbbbbbbbbbbbbbb")!!.x)
        assertFalse(dao.get("watch", "vid00000009")!!.x)
        val imported = db.libraryDao().allPlaylists().first { it.name == "Imported" }
        val syncId = dao.syncIdFor(imported.id)!!
        assertTrue(dao.get("pli", "$syncId|vid00000009")!!.dirty)
        // Untouched records keep their version.
        assertEquals(before, dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.u)

        backup.import(json, ImportMode.REPLACE)
        assertTrue(dao.get("sub", "UCaaaaaaaaaaaaaaaaaaaaaa")!!.x)

        // An import from another app (Takeout) records each row it writes.
        val takeout = """[{"header":"YouTube","title":"Watched A video","titleUrl":"https://www.youtube.com/watch?v=takeout0001","time":"2026-01-01T00:00:00Z"}]"""
        val collector = ImportCollector()
        ImportScanner(context.cacheDir).read(takeout.byteInputStream(), "watch-history.json", collector)
        collector.finish()
        val writer = ImportWriter(db, repo) { clock }
        val result = writer.write(collector, writer.planHistory(collector, syncOn = true))
        assertEquals(1, result.historyAdded)
        assertTrue(dao.get("watch", "takeout0001")!!.dirty)
        assertEquals("A video", db.libraryDao().getVideo("takeout0001")!!.title)
    }

    @Test
    fun `details written here leave other devices' versions as they came`() = runBlocking {
        val (engine, repo) = syncingRepo()
        val lib = library(engine.deviceId)
        val v = "vid00000001"
        val chan = "UCbbbbbbbbbbbbbbbbbbbbbb"
        val liked = rec("""{"t":"pli","k":"LIKED|$v","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"Midnight Drive","ci":"$chan","cn":"Band","n":200,"m":true}""")
        val later = rec("""{"t":"pli","k":"WATCH_LATER|$v","u":11,"d":"B","x":false,"pos":0,"at":11,"ti":"Midnight Drive","ci":"$chan","cn":"Band","n":200,"m":true}""")
        val watch = rec("""{"t":"watch","k":"$v","u":12,"d":"B","x":false,"p":50,"n":200,"f":0.25,"f0":12,"l":12,"m":true,"plays":{"B":1},"heard":{"B":50},"ti":"Midnight Drive","ci":"$chan","cn":"Band"}""")
        lib.apply(listOf(liked, later, watch))
        assertSnapshotIs(listOf(liked, later, watch), lib)

        // A new playback session: the page names the video differently (as ViewModel.writeProgress
        // writes it). The library shows the new details; no version's content changes.
        clock += 1000
        repo.rememberVideo(v, "Midnight Drive (Official Audio)", chan, "Band - Topic", 201, 0, true)
        assertEquals("Midnight Drive (Official Audio)", db.libraryDao().getVideo(v)!!.title)
        assertSnapshotIs(listOf(liked, later, watch), lib)
        assertEquals(0, lib.pendingCount())

        // The progress written right after is a change of the watch: a new version with the new
        // details. The items keep the versions they came with.
        repo.recordProgress(v, 30, 201, true, newSession = true)
        val now = lib.snapshotRecords(0).associateBy { it.id }
        for (r in listOf(liked, later)) assertEquals(r.id, SyncLibrary.normalize(r).canonical, now.getValue(r.id).canonical)
        val w = now.getValue("watch|$v")
        assertEquals(engine.deviceId, w.d)
        assertEquals("Midnight Drive (Official Audio)", w.str("ti"))
        assertEquals("Band - Topic", w.str("cn"))
        assertEquals(201L, w.long("n"))
        assertEquals(listOf("watch|$v"), lib.preparePush(10).map { it.id })

        // A local change of an item sends the details the library shows now.
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, v, currentlyIn = true)
        repo.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, v, currentlyIn = false)
        assertEquals("Midnight Drive (Official Audio)", lib.snapshotRecords(0).first { it.id == "pli|WATCH_LATER|$v" }.str("ti"))
        assertEquals(liked.canonical, lib.snapshotRecords(0).first { it.id == liked.id }.canonical)
    }

    @Test
    fun `a Short mark goes out with each record's next version and never comes off`() = runBlocking {
        val (engine, repo) = syncingRepo()
        val lib = library(engine.deviceId)
        val v = "short000001"
        val chan = "UCbbbbbbbbbbbbbbbbbbbbbb"
        // Another device's watch and Watch later item, from before anyone knew it is a Short.
        val watch = rec("""{"t":"watch","k":"$v","u":10,"d":"B","x":false,"p":20,"n":40,"f":0.5,"f0":10,"l":10,"m":false,"plays":{"B":1},"heard":{"B":20},"ti":"A Short","ci":"$chan","cn":"Band"}""")
        val later = rec("""{"t":"pli","k":"WATCH_LATER|$v","u":11,"d":"B","x":false,"pos":0,"at":11,"ti":"A Short","ci":"$chan","cn":"Band","n":40,"m":false}""")
        lib.apply(listOf(watch, later))
        assertFalse(db.libraryDao().getVideo(v)!!.isShort)

        // Liked here in the Shorts tab: the row is marked; the versions that came keep their content.
        clock += 1000
        repo.rememberVideo(v, "A Short", chan, "Band", 40, 0, false, isShort = true)
        assertTrue(db.libraryDao().getVideo(v)!!.isShort)
        assertSnapshotIs(listOf(watch, later), lib)
        assertEquals(0, lib.pendingCount())
        repo.toggleBuiltIn(BuiltInPlaylist.LIKED, v, currentlyIn = false)
        // The watch sends it with its next version (the next progress); the item that came keeps its version.
        repo.recordProgress(v, 30, 40, false, newSession = false)
        val pushed = lib.preparePush(10).associateBy { it.id }
        assertEquals(setOf("watch|$v", "pli|LIKED|$v"), pushed.keys)
        assertEquals(true, pushed.getValue("watch|$v").body["short"])
        assertEquals(true, pushed.getValue("pli|LIKED|$v").body["short"])
        assertEquals(SyncLibrary.normalize(later).canonical, lib.snapshotRecords(0).first { it.id == later.id }.canonical)

        // A newer version from a device that does not know (the extension) does not unmark the video.
        val later2 = rec("""{"t":"pli","k":"WATCH_LATER|$v","u":${clock + 5000},"d":"C","x":false,"pos":0,"at":11,"ti":"A Short","ci":"$chan","cn":"Band","n":40,"m":false}""")
        lib.apply(listOf(later2))
        assertTrue(db.libraryDao().getVideo(v)!!.isShort)
        assertEquals(SyncLibrary.normalize(later2).canonical, lib.snapshotRecords(0).first { it.id == later.id }.canonical)
        // An older watch without it combines with this device's: still a Short (short = or).
        val olderWatch = rec("""{"t":"watch","k":"$v","u":12,"d":"D","x":false,"p":5,"n":40,"f":0.1,"f0":12,"l":12,"m":false,"plays":{"D":1},"heard":{"D":5},"ti":"A Short","ci":"$chan","cn":"Band"}""")
        lib.apply(listOf(olderWatch))
        assertEquals(true, lib.snapshotRecords(0).first { it.id == "watch|$v" }.body["short"])
    }

    @Test
    fun `records that say short mark the video, other values count as none`() = runBlocking {
        val lib = library()
        val chan = "UCbbbbbbbbbbbbbbbbbbbbbb"
        val liked = rec("""{"t":"pli","k":"LIKED|short000001","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"A Short","ci":"$chan","cn":"Band","n":30,"m":false,"short":true}""")
        val watched = rec("""{"t":"watch","k":"short000002","u":11,"d":"B","x":false,"p":5,"n":20,"f":0.25,"f0":11,"l":11,"m":false,"plays":{"B":1},"heard":{"B":5},"ti":"Two","ci":"$chan","cn":"Band","short":true}""")
        val notSaid = rec("""{"t":"pli","k":"WATCH_LATER|video000001","u":12,"d":"B","x":false,"pos":0,"at":12,"ti":"A video","ci":"$chan","cn":"Band","n":600,"m":false,"short":false}""")
        val odd = rec("""{"t":"pli","k":"WATCH_LATER|video000002","u":13,"d":"B","x":false,"pos":1,"at":13,"ti":"B video","ci":"$chan","cn":"Band","n":600,"m":false,"short":"yes"}""")
        // On a record type without it, `short` is an unknown field like any: kept as it came.
        val sub = rec("""{"t":"sub","k":"$chan","u":14,"d":"B","x":false,"name":"Band","at":14,"short":false}""")
        val records = listOf(liked, watched, notSaid, odd, sub)
        lib.apply(records)
        val dao = db.libraryDao()
        assertTrue(dao.getVideo("short000001")!!.isShort)
        assertTrue(dao.getVideo("short000002")!!.isShort)
        assertFalse(dao.getVideo("video000001")!!.isShort)
        assertFalse(dao.getVideo("video000002")!!.isShort)
        assertFalse(SyncLibrary.normalize(notSaid).body.containsKey("short"))
        assertEquals(false, SyncLibrary.normalize(sub).body["short"])
        assertSnapshotIs(records, lib)
        assertEquals(0, lib.apply(records))
        assertEquals(0, lib.pendingCount())
    }

    @Test
    fun `a short an older app kept as an unknown field still goes out`() = runBlocking {
        val lib = library()
        val v = "short000001"
        // As an app from before the field left it: the video's row unmarked, `short` in the row's extra.
        lib.apply(listOf(rec("""{"t":"pli","k":"LIKED|$v","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"A Short","ci":"","cn":"Band","n":30,"m":false}""")))
        db.libraryDao().upsertVideo(db.libraryDao().getVideo(v)!!.copy(isShort = false))
        val row = db.syncDao().get("pli", "LIKED|$v")!!
        db.syncDao().upsert(row.copy(extra = """{"short":true}"""))
        assertEquals(true, lib.snapshotRecords(0).first { it.id == "pli|LIKED|$v" }.body["short"])
        // A local change of the item keeps it.
        lib.recordLocal(SyncTypes.PLI, "LIKED|$v")
        val pushed = lib.preparePush(10).single()
        assertEquals("me", pushed.d)
        assertEquals(true, pushed.body["short"])
    }

    /**
     * As an app from before `short` left them: a liked item that came with `short` (kept as an
     * unknown field in the row's extra) and a watch without it; the video's row is not marked.
     */
    private suspend fun legacyShort(lib: SyncLibrary, v: String): List<SyncRecord> {
        val chan = "UCbbbbbbbbbbbbbbbbbbbbbb"
        val liked = """{"t":"pli","k":"LIKED|$v","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"A Short","ci":"$chan","cn":"Band","n":30,"m":false"""
        val watch = rec("""{"t":"watch","k":"$v","u":11,"d":"C","x":false,"p":5,"n":30,"f":0.2,"f0":11,"l":11,"m":false,"plays":{"C":1},"heard":{"C":5},"ti":"A Short","ci":"$chan","cn":"Band"}""")
        // Applied without it here, then left as that app kept it.
        lib.apply(listOf(rec("$liked}"), watch))
        val row = db.syncDao().get("pli", "LIKED|$v")!!
        assertEquals("", row.extra)
        db.syncDao().upsert(row.copy(extra = """{"short":true}"""))
        assertFalse(db.libraryDao().getVideo(v)!!.isShort)
        return listOf(rec("""$liked,"short":true}"""), watch)
    }

    @Test
    fun `a video an older app kept short for is marked once, each record keeping its content`() = runBlocking {
        val lib = library()
        val v = "short000001"
        val records = legacyShort(lib, v)
        assertEquals(true, records[0].body["short"])
        assertSnapshotIs(records, lib)

        assertEquals(1, lib.markLegacyShorts())
        assertTrue(db.libraryDao().getVideo(v)!!.isShort)
        // The watch came without `short` and keeps that until its next version; nothing to send.
        assertSnapshotIs(records, lib)
        assertEquals(0, lib.pendingCount())
        assertEquals(0, lib.markLegacyShorts())
        // Its next version says it.
        lib.recordLocal(SyncTypes.WATCH, v)
        assertEquals(true, lib.preparePush(10).single().body["short"])
    }

    @Test
    fun `the first sync after the update marks them, later syncs do not look again`() = runBlocking {
        val v = "short000001"
        legacyShort(library(), v)
        val engine = SyncEngine(db, MemorySyncStateStore(), FakePostBox { clock }.client(), { clock }, SecureRandom(), "Test phone")
        assertTrue(engine.startNew("https://sync.test").ok)
        val dao = db.libraryDao()
        assertTrue(dao.getVideo(v)!!.isShort)
        // Done once: a row unmarked afterwards (only a test does that) is not looked at again.
        dao.upsertVideo(dao.getVideo(v)!!.copy(isShort = false))
        assertTrue(engine.syncNow().ok)
        assertFalse(dao.getVideo(v)!!.isShort)
    }

    @Test
    fun `Shorts already in the library are marked from a feed or a list, records keeping their content`() = runBlocking {
        val (engine, repo) = syncingRepo()
        val lib = library(engine.deviceId)
        val chan = "UCbbbbbbbbbbbbbbbbbbbbbb"
        // Another device's liked item and watch of a Short, and of a video; nothing marks them.
        val liked = rec("""{"t":"pli","k":"LIKED|short000001","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"A Short","ci":"$chan","cn":"Band","n":30,"m":false}""")
        val watch = rec("""{"t":"watch","k":"short000002","u":11,"d":"B","x":false,"p":5,"n":20,"f":0.25,"f0":11,"l":11,"m":false,"plays":{"B":1},"heard":{"B":5},"ti":"Two","ci":"$chan","cn":"Band"}""")
        val video = rec("""{"t":"pli","k":"LIKED|video000001","u":12,"d":"B","x":false,"pos":1,"at":12,"ti":"A video","ci":"$chan","cn":"Band","n":600,"m":false}""")
        lib.apply(listOf(liked, watch, video))
        val dao = db.libraryDao()
        assertFalse(dao.getVideo("short000001")!!.isShort)

        // The channel's feed lists the first as a Short; the Shorts tab saw the second (and one
        // the library does not have, which gets no row).
        repo.saveChannelFeed(chan, "Band", listOf(FeedItemEntity("short000001", chan, "Band", "A Short", clock, 0, isShort = true)))
        repo.markShorts(listOf("short000002", "short000009"))
        assertTrue(dao.getVideo("short000001")!!.isShort)
        assertTrue(dao.getVideo("short000002")!!.isShort)
        assertFalse(dao.getVideo("video000001")!!.isShort)
        assertEquals(null, dao.getVideo("short000009"))
        // What came keeps its content, and nothing is sent for the marks alone.
        assertSnapshotIs(listOf(liked, watch, video), lib)
        assertEquals(0, lib.pendingCount())
    }

    @Test
    fun `only a change of a video's details goes through sync`() = runBlocking {
        val calls = ArrayList<String>()
        val recorder = object : SyncRecorder {
            override suspend fun <T> videoDetailsChanging(videoId: String, write: suspend () -> T): T {
                calls += videoId
                return write()
            }
        }
        val repo = LibraryRepository(db.libraryDao(), recorder) { clock }
        val v = "vid00000001"
        // Nothing known yet, nothing a record would show.
        repo.rememberVideo(v, "", "", "", 0, 5, false)
        assertEquals(emptyList<String>(), calls)
        // New details (a missing row reads as empty ones).
        repo.rememberVideo(v, "Title", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 600, 10, false)
        assertEquals(listOf(v), calls)
        // The same details again, or blanks that keep them: the plain write of every playback.
        repo.rememberVideo(v, "Title", "", "", 0, 20, false)
        repo.rememberVideo(v, "YouTube", "UCaaaaaaaaaaaaaaaaaaaaaa", "Chan", 600, 0, false)
        assertEquals(listOf(v), calls)
        assertEquals(20L, db.libraryDao().getVideo(v)!!.viewCount)
        // Now known to be music.
        repo.rememberVideo(v, "", "", "", 0, 0, true)
        assertEquals(listOf(v, v), calls)
        assertTrue(db.libraryDao().getVideo(v)!!.isMusic)
    }

    @Test
    fun `a video's new details find its playlist items by key`() = runBlocking {
        val queries = ArrayList<Pair<String, List<Any?>>>()
        val callback = object : RoomDatabase.QueryCallback {
            override fun onQuery(sqlQuery: String, bindArgs: List<Any?>) {
                synchronized(queries) { queries += sqlQuery to bindArgs.toList() }
            }
        }
        val logged = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback(callback, Executor { it.run() })
            .build()
        try {
            val lib = SyncLibrary(logged, { "me" }, { clock }, SecureRandom())
            val v = "vid00000001"
            val records = listOf(
                rec("""{"t":"pl","k":"plOne","u":7,"d":"B","x":false,"name":"Mix","kind":"MUSIC","at":7}"""),
                rec("""{"t":"pli","k":"plOne|$v","u":8,"d":"B","x":false,"pos":0,"at":8,"ti":"Old","ci":"","cn":"A","n":60,"m":true}"""),
                rec("""{"t":"pli","k":"LIKED|$v","u":9,"d":"B","x":false,"pos":0,"at":9,"ti":"Old","ci":"","cn":"A","n":60,"m":true}"""),
                rec("""{"t":"pli","k":"LIKED|vid00000002","u":9,"d":"B","x":false,"pos":1,"at":9,"ti":"Other","ci":"","cn":"A","n":60,"m":true}""")
            )
            lib.apply(records)
            synchronized(queries) { queries.clear() }
            // Another device's watch renames the video: its items are looked up, by key only.
            val watch = rec("""{"t":"watch","k":"$v","u":20,"d":"C","x":false,"p":5,"n":61,"f":0.1,"f0":20,"l":20,"m":true,"plays":{"C":1},"heard":{"C":5},"ti":"New","ci":"","cn":"A2"}""")
            lib.apply(listOf(watch))
            val itemReads = synchronized(queries) { queries.toList() }
                .filter { (sql, _) -> sql.trimStart().startsWith("SELECT", ignoreCase = true) && "playlist_items" in sql }
            assertTrue("the items were looked up", itemReads.isNotEmpty())
            for ((sql, args) in itemReads) {
                val plan = ArrayList<String>()
                logged.openHelper.readableDatabase.query(SimpleSQLiteQuery("EXPLAIN QUERY PLAN $sql", args.toTypedArray())).use { c ->
                    val detail = c.getColumnIndexOrThrow("detail")
                    while (c.moveToNext()) plan += c.getString(detail)
                }
                assertTrue("$sql reads all items: $plan", plan.none { Regex("^SCAN (TABLE )?playlist_items\\b").containsMatchIn(it) })
            }
            // Each record still reads back as it came.
            val got = lib.snapshotRecords(0).associate { it.id to it.canonical }
            for (r in records + watch) assertEquals(r.id, SyncLibrary.normalize(r).canonical, got[r.id])
        } finally {
            logged.close()
        }
    }
}
