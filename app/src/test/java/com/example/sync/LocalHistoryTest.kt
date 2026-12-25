package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.BackupManager
import com.example.data.ImportMode
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import com.example.data.UserPreferencesRepository
import com.example.data.WatchEntryEntity
import com.example.imports.ImportCollector
import com.example.imports.ImportItem
import com.example.imports.ImportResult
import com.example.imports.ImportTexts
import com.example.imports.ImportWriter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.SecureRandom

/**
 * Local history (the owner's decision, 25 December 2026; SPEC 3 and 4): imported history more
 * than 90 days old stays on the phone that imported it, out of library sync, so an import of any
 * size works with sync on. Test names stay short (Robolectric's database paths on Windows).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalHistoryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var clock = 1_798_000_000_000L
    private val box = FakePostBox { clock }
    private val opened = ArrayList<StreamShieldDatabase>()

    inner class Phone(name: String) {
        val db: StreamShieldDatabase = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java)
            .allowMainThreadQueries().build().also { opened += it }
        val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), name)
        val repo = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        val dao get() = db.libraryDao()

        suspend fun sync(): SyncResult = engine.syncNow().also { assertTrue(it.message, it.ok) }

        suspend fun import(vararg rows: Pair<String, Long>, syncOn: Boolean = engine.isOn, budget: Int = SyncBudget.RECORDS): Pair<ImportWriter.HistoryPlan, ImportResult> {
            val c = collector(*rows)
            val writer = ImportWriter(db, repo) { clock }
            val plan = writer.planHistory(c, syncOn, budget)
            return plan to writer.write(c, plan)
        }

        suspend fun history(): Set<String> = dao.recentHistory(100_000).mapTo(HashSet()) { it.videoId }
        suspend fun local(): Set<String> = dao.allWatchEntries().filter { it.localOnly }.mapTo(HashSet()) { it.videoId }
        suspend fun versioned(): Set<String> = db.syncDao().ofType(SyncTypes.WATCH).mapTo(HashSet()) { it.key }
    }

    @After
    fun close() = opened.forEach { it.close() }

    private fun collector(vararg rows: Pair<String, Long>): ImportCollector {
        val c = ImportCollector()
        for ((id, at) in rows) c.add(ImportItem.Watch(id, title = "Video $id", channelId = CHAN, channelName = "Chan", time = at))
        runBlocking { c.finish() }
        return c
    }

    private fun daysAgo(days: Int) = clock - days * DAY

    /** Every record [phone] sent to the post box (all its deltas). */
    private fun sentBy(phone: Phone): List<SyncRecord> {
        val secret = (SyncCodec.parseQr(phone.engine.inviteQr()!!) as SyncCodec.Qr.Invite).secret
        val keys = SyncCrypto.deriveKeys(secret)
        return box.deltas(keys.spaceId).filter { it.device == phone.engine.deviceId }
            .flatMap { SyncCodec.openBatch(keys, it.device, it.kind, it.blob).records }
    }

    private fun localEntry(id: String, at: Long, position: Int = 500, fraction: Float = 0.95f, plays: Int = 3) =
        WatchEntryEntity(id, position, 600, fraction, at, at, plays, false, localOnly = true)

    @Test
    fun `old imports stay, recent ones sync`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        val (plan, result) = a.import(
            "old00000001" to daysAgo(400), "old00000002" to daysAgo(91),
            "new00000001" to daysAgo(89), "new00000002" to daysAgo(1),
            // Without a viewing time: counts as old.
            "und00000001" to 0L
        )
        assertEquals(5, plan.kept.size)
        assertEquals(3, plan.local)
        assertEquals(0, plan.leftOut)
        assertEquals(2, plan.recordsAfter)
        assertEquals(5, result.historyAdded)
        assertEquals(3, result.historyLocal)
        assertEquals(setOf("old00000001", "old00000002", "und00000001"), a.local())
        // Imported while syncing: each keeps the time its version would have carried.
        assertEquals(listOf(clock), a.dao.allWatchEntries().filter { it.localOnly }.map { it.localSince }.distinct())
        assertEquals(0L, a.dao.getWatchEntry("new00000001")!!.localSince)
        // All five in History; only the recent two have versions to send.
        assertEquals(5, a.history().size)
        assertEquals(setOf("new00000001", "new00000002"), a.versioned())
        assertEquals(2, a.engine.refreshStatus().pending)
        assertEquals(2, a.dao.syncedRowCount())
        assertEquals(3, a.dao.localHistoryCount())
        assertEquals(3, a.engine.localHistoryCount())
        // Importing the same file again changes nothing and sends nothing.
        val (_, again) = a.import(
            "old00000001" to daysAgo(400), "old00000002" to daysAgo(91),
            "new00000001" to daysAgo(89), "new00000002" to daysAgo(1), "und00000001" to 0L
        )
        assertEquals(ImportResult(historyLocal = 3), again)
        assertEquals(2, a.engine.refreshStatus().pending)
    }

    @Test
    fun `the import texts`() {
        val local = "History older than 90 days stays on this phone (36,000 videos): other devices get the last 90 days."
        assertEquals(local, ImportTexts.localHistoryText(36_000))
        assertEquals(
            "History older than 90 days stays on this phone (1 video): other devices get the last 90 days.",
            ImportTexts.localHistoryText(1)
        )
        val c = collector("old00000001" to daysAgo(400), "new00000001" to daysAgo(1))
        val body = ImportTexts.body(c.summary(), 0, 0, 0, localHistory = 36_000)
        assertTrue(body, body.contains("\n\n$local\n\n"))
        assertFalse(body, body.contains("stay out"))
        // Without local history (sync off, or nothing old) it says nothing about it.
        assertFalse(ImportTexts.body(c.summary(), 0).contains("stays on this phone"))
        assertEquals(
            "Imported 40,000 watched videos. $local",
            ImportTexts.done(ImportResult(historyAdded = 40_000, historyLocal = 36_000))
        )
        assertEquals("Imported 2 watched videos", ImportTexts.done(ImportResult(historyAdded = 2)))
        // Even the history that syncs over the budget: its oldest stay out (rare).
        assertEquals(
            "Imported 13 watched videos (2 videos from the last 90 days left out for sync). " +
                "History older than 90 days stays on this phone (10 videos): other devices get the last 90 days.",
            ImportTexts.done(ImportResult(historyAdded = 13, historyLeftOut = 2, historyLocal = 10))
        )
    }

    @Test
    fun `without sync old imports are kept local too`() = runBlocking {
        val a = Phone("Phone")
        val (plan, result) = a.import("old00000001" to daysAgo(200), "new00000001" to daysAgo(2), syncOn = false)
        assertEquals(1, plan.local)
        assertEquals(1, plan.recordsAfter)
        // Not said without sync, but marked: sync can be turned on later at any size.
        assertEquals(0, result.historyLocal)
        assertEquals(setOf("old00000001"), a.local())
        // Without sync it counts by its own time, as joining marks a record.
        assertEquals(0L, a.dao.getWatchEntry("old00000001")!!.localSince)
        assertTrue(a.engine.startNew(URL).ok)
        assertEquals(setOf("new00000001"), a.versioned())
        assertEquals(listOf("watch|new00000001"), sentBy(a).filter { it.t == SyncTypes.WATCH }.map { it.id })
    }

    @Test
    fun `the budget counts only what syncs`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        a.repo.subscribe(CHAN, "Chan")
        val recent = (1..5).map { "new0000000$it" to daysAgo(it) }
        val old = (0 until 10).map { "old000000$it$it" to daysAgo(100 + it) }
        // Room for 4 records: the subscription and the 3 newest recent videos; every old one.
        val (plan, result) = a.import(*(recent + old).toTypedArray(), budget = 4)
        assertEquals(13, plan.kept.size)
        assertEquals(2, plan.leftOut)
        assertEquals(10, plan.local)
        assertEquals(4, plan.recordsAfter)
        assertEquals(2, result.historyLeftOut)
        assertEquals(10, result.historyLocal)
        assertEquals(setOf("new00000001", "new00000002", "new00000003"), a.versioned())
        assertEquals(4, a.dao.syncedRowCount())
        assertEquals(10, a.dao.localHistoryCount())
        assertNull(a.engine.tooLargeToSync())
    }

    @Test
    fun `start and join with a big local history`() = runBlocking {
        val n = SyncBudget.RECORDS + 1
        fun big(prefix: String) = List(n) { i -> localEntry(prefix + i.toString().padStart(8, '0'), daysAgo(200) - i) }
        val a = Phone("Phone")
        a.dao.upsertWatchEntries(big("loc"))
        a.repo.recordProgress("own00000001", 30, 600, false, newSession = true)
        assertNull(a.engine.tooLargeToSync())
        val started = a.engine.startNew(URL)
        assertTrue(started.message, started.ok)
        // Only its own watching is versioned and sent; a snapshot fits and holds no local history.
        assertEquals(setOf("own00000001"), a.versioned())
        assertEquals(listOf("watch|own00000001"), sentBy(a).filter { it.t == SyncTypes.WATCH }.map { it.id })
        assertTrue(a.engine.snapshotNow().ok)
        val lib = SyncLibrary(a.db, { a.engine.deviceId }, { clock }, SecureRandom())
        assertEquals(listOf("watch|own00000001"), lib.snapshotRecords(0).filter { it.t == SyncTypes.WATCH }.map { it.id })
        assertEquals(n + 1, a.history().size)

        // Another phone with a big local history of its own joins; each keeps its own.
        clock += 1000
        val b = Phone("Tablet")
        b.dao.upsertWatchEntries(big("bbb"))
        b.repo.recordProgress("own00000002", 60, 600, false, newSession = true)
        val joined = b.engine.joinFromInvite(a.engine.inviteQr()!!)
        assertTrue(joined.message, joined.ok)
        a.sync()
        assertEquals(setOf("own00000001", "own00000002"), b.versioned())
        assertEquals(setOf("own00000001", "own00000002"), a.versioned())
        assertEquals(n + 2, a.history().size)
        assertEquals(n + 2, b.history().size)
        assertEquals(listOf("watch|own00000002"), sentBy(b).filter { it.t == SyncTypes.WATCH }.map { it.id })
        // The synced part alone over the budget is still refused.
        val c = Phone("Laptop")
        c.dao.upsertWatchEntries(List(n) { i -> localEntry("ccc" + i.toString().padStart(8, '0'), 1L).copy(localOnly = false) })
        assertEquals(SyncBudget.tooLargeMessage(n), c.engine.joinFromInvite(a.engine.inviteQr()!!).message)
        assertFalse(c.engine.isOn)
    }

    @Test
    fun `join and snapshot leave local rows out`() = runBlocking {
        val a = Phone("Phone")
        a.dao.upsertWatchEntries(listOf(localEntry("old00000001", daysAgo(200)), localEntry("old00000002", daysAgo(300))))
        a.repo.recordProgress("own00000001", 30, 600, false, newSession = true)
        val lib = SyncLibrary(a.db, { "selfDeviceAAAAAAAAAAAAA" }, { clock }, SecureRandom())
        assertEquals(1, lib.markAllForJoin())
        assertEquals(listOf("watch|own00000001"), lib.preparePush(10).map { it.id })
        assertEquals(listOf("watch|own00000001"), lib.snapshotRecords(0).filter { it.t == SyncTypes.WATCH }.map { it.id })
        assertEquals(setOf("own00000001"), a.versioned())
        // A restore records what changed: local rows are not part of it.
        assertTrue(lib.liveFingerprints().keys.none { it.startsWith("watch|old") })
    }

    @Test
    fun `a clear removes local rows by their time`() = runBlocking {
        val a = Phone("Phone")
        a.dao.upsertWatchEntries(
            listOf(
                localEntry("old00000001", daysAgo(200)), localEntry("old00000002", daysAgo(100)),
                // Made local history while syncing: the time its version would have carried counts too.
                localEntry("old00000003", daysAgo(200)).copy(localSince = daysAgo(140)),
                localEntry("old00000004", daysAgo(200)).copy(localSince = daysAgo(160))
            )
        )
        val lib = SyncLibrary(a.db, { "selfDeviceAAAAAAAAAAAAA" }, { clock }, SecureRandom())
        // Another device cleared its history 150 days ago (by its clock).
        lib.apply(listOf(SyncRecord(SyncTypes.CLEAR, SyncTypes.WATCH, daysAgo(150), OTHER, false)))
        assertNull(a.dao.getWatchEntry("old00000001"))
        assertNotNull(a.dao.getWatchEntry("old00000002"))
        assertNull(a.dao.getWatchEntry("old00000004"))
        assertEquals(setOf("old00000002", "old00000003"), a.local())
        assertEquals(emptySet<String>(), a.versioned())
        // This device's own Clear history takes it too.
        a.repo.clearHistory()
        assertEquals(emptySet<String>(), a.history())
    }

    @Test
    fun `a remote record makes a local row ordinary`() = runBlocking {
        val a = Phone("Phone")
        val self = "selfDeviceAAAAAAAAAAAAA"
        val old = daysAgo(200)
        a.dao.upsertWatchEntries(
            listOf(localEntry("old00000001", old, position = 590, fraction = 0.98f, plays = 3).copy(localSince = daysAgo(1)), localEntry("old00000002", old))
        )
        val lib = SyncLibrary(a.db, { self }, { clock }, SecureRandom())
        val body = mapOf(
            "p" to 120L, "n" to 600L, "f" to 0.2, "f0" to clock, "l" to clock, "m" to false,
            "plays" to mapOf(OTHER to 1L), "heard" to mapOf(OTHER to 100L), "ti" to "A video", "ci" to CHAN, "cn" to "Chan"
        )
        assertEquals(1, lib.apply(listOf(SyncRecord(SyncTypes.WATCH, "old00000001", clock, OTHER, false, body))))
        val w = a.dao.getWatchEntry("old00000001")!!
        assertFalse(w.localOnly)
        assertEquals(0L, w.localSince)
        // The newer watching's place; the larger furthest point and this phone's plays stay.
        assertEquals(120, w.positionSec)
        assertEquals(clock, w.lastWatchedAt)
        assertEquals(0.98f, w.watchedFraction)
        assertEquals(4, w.playCount)
        assertEquals(old, w.firstWatchedAt)
        // It has a version now, and what the other device lacks is sent back.
        val sent = lib.preparePush(10).single()
        assertEquals("watch|old00000001", sent.id)
        assertEquals(0.98, sent.double("f"), 0.0001)
        assertEquals(mapOf(OTHER to 1L, self to 3L), sent.counts("plays"))
        assertEquals(clock, sent.u)
        // A removal on another device that is newer than a local row's own time removes it.
        lib.apply(listOf(SyncRecord.tombstone(SyncTypes.WATCH, "old00000002", daysAgo(10), OTHER)))
        assertNull(a.dao.getWatchEntry("old00000002"))
        // An older one does not, and the row is then an ordinary one (with its own time).
        a.dao.upsertWatchEntry(localEntry("old00000003", old))
        lib.apply(listOf(SyncRecord.tombstone(SyncTypes.WATCH, "old00000003", daysAgo(300), OTHER)))
        assertFalse(a.dao.getWatchEntry("old00000003")!!.localOnly)
        assertEquals(old, lib.preparePush(10).single { it.k == "old00000003" }.u)
    }

    @Test
    fun `watching a local row again makes it ordinary`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        a.dao.upsertWatchEntries(listOf(localEntry("old00000001", daysAgo(200)), localEntry("old00000002", daysAgo(200))))
        assertEquals(0, a.engine.refreshStatus().pending)
        clock += 1000
        a.repo.recordProgress("old00000001", 42, 600, false, newSession = true)
        assertFalse(a.dao.getWatchEntry("old00000001")!!.localOnly)
        assertEquals(4, a.dao.getWatchEntry("old00000001")!!.playCount)
        assertEquals(setOf("old00000001"), a.versioned())
        // Removing a local row from History is this phone's alone: no removal is sent.
        a.repo.deleteHistoryEntry("old00000002")
        assertNull(a.dao.getWatchEntry("old00000002"))
        assertEquals(setOf("old00000001"), a.versioned())
        a.sync()
        assertEquals(listOf("watch|old00000001"), sentBy(a).filter { it.t == SyncTypes.WATCH }.map { it.id })
        // Also with sync off: watched again, it syncs once sync is on.
        val b = Phone("Tablet")
        b.dao.upsertWatchEntry(localEntry("old00000003", daysAgo(200)))
        b.repo.recordProgress("old00000003", 42, 600, false, newSession = true)
        assertFalse(b.dao.getWatchEntry("old00000003")!!.localOnly)
    }

    @Test
    fun `a removed video imported old syncs as before`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        a.repo.recordProgress("gone0000001", 30, 600, false, newSession = true)
        a.repo.deleteHistoryEntry("gone0000001")
        assertTrue(a.db.syncDao().get(SyncTypes.WATCH, "gone0000001")!!.x)
        clock += 1000
        // A local row never has a version: this one is imported as an ordinary row (a new version).
        val (plan, _) = a.import("gone0000001" to daysAgo(200), "old00000001" to daysAgo(200))
        assertEquals(1, plan.local)
        assertEquals(setOf("old00000001"), a.local())
        assertFalse(a.db.syncDao().get(SyncTypes.WATCH, "gone0000001")!!.x)
        // Local history the import brings into the last 90 days becomes ordinary.
        a.import("old00000001" to daysAgo(3))
        assertEquals(emptySet<String>(), a.local())
        assertTrue("old00000001" in a.versioned())
    }

    @Test
    fun `a restore keeps the local mark`() = runBlocking {
        val prefs = UserPreferencesRepository(context)
        val a = Phone("Phone")
        a.dao.upsertWatchEntries(listOf(localEntry("old00000001", daysAgo(200)), localEntry("old00000002", daysAgo(200))))
        a.repo.recordProgress("own00000001", 30, 600, false, newSession = true)
        val json = BackupManager(a.db, prefs) { clock }.export()
        val history = org.json.JSONObject(json).getJSONArray("history")
        val marks = (0 until history.length()).associate { history.getJSONObject(it).let { o -> o.getString("videoId") to o.has("localOnly") } }
        assertEquals(mapOf("old00000001" to true, "old00000002" to true, "own00000001" to false), marks)

        // Restored on a syncing phone that holds a version of one of them: that one is ordinary.
        val b = Phone("Tablet")
        assertTrue(b.engine.startNew(URL).ok)
        b.repo.recordProgress("old00000002", 10, 600, false, newSession = true)
        b.repo.deleteHistoryEntry("old00000002")
        BackupManager(b.db, prefs, b.engine.recorder) { clock }.import(json, ImportMode.REPLACE)
        assertEquals(setOf("old00000001"), b.local())
        assertEquals(setOf("old00000001", "old00000002", "own00000001"), b.history())
        assertEquals(setOf("old00000002", "own00000001"), b.versioned())
        // Restored while syncing: the time a version written now would carry.
        assertEquals(clock, b.dao.getWatchEntry("old00000001")!!.localSince)
        // Without sync: 0 (by its own time).
        val d = Phone("Laptop")
        BackupManager(d.db, prefs, d.engine.recorder) { clock }.import(json, ImportMode.MERGE)
        assertEquals(setOf("old00000001", "old00000002"), d.local())
        assertEquals(0L, d.dao.getWatchEntry("old00000001")!!.localSince)

        // A file from another phone that watched one of them last week (not local history there):
        // that newer viewing makes the row ordinary and it syncs; an older viewing leaves it local.
        clock += 60_000
        b.dao.upsertWatchEntry(localEntry("old00000009", daysAgo(200)))
        val c = Phone("Other")
        c.dao.upsertWatchEntries(
            listOf(
                WatchEntryEntity("old00000001", 100, 600, 0.2f, daysAgo(7), daysAgo(7), 1, false),
                WatchEntryEntity("old00000009", 10, 600, 0.1f, daysAgo(300), daysAgo(300), 1, false)
            )
        )
        val other = BackupManager(c.db, prefs) { clock }.export()
        BackupManager(b.db, prefs, b.engine.recorder) { clock }.import(other, ImportMode.MERGE)
        val w = b.dao.getWatchEntry("old00000001")!!
        assertFalse(w.localOnly)
        assertEquals(0L, w.localSince)
        assertEquals(daysAgo(7), w.lastWatchedAt)
        assertEquals(setOf("old00000009"), b.local())
        assertEquals(setOf("old00000001", "old00000002", "own00000001"), b.versioned())
        // old00000009 changed (its first viewing moved earlier): written now, while syncing.
        assertEquals(clock, b.dao.getWatchEntry("old00000009")!!.localSince)
    }

    @Test
    fun `a clear before a syncing import leaves it`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        val b = Phone("Tablet")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        // B clears its history: the space's clear.
        clock += 60_000
        b.repo.recordProgress("own00000001", 30, 600, false, newSession = true)
        b.repo.clearHistory()
        b.sync()
        a.sync()
        val cleared = a.db.syncDao().get(SyncTypes.CLEAR, SyncTypes.WATCH)!!.u
        // A imports after it, with sync on.
        clock += 60_000
        val imported = clock
        a.import("old00000001" to daysAgo(400), "old00000002" to daysAgo(100), "new00000001" to daysAgo(30))
        assertEquals(setOf("old00000001", "old00000002"), a.local())
        assertTrue(a.dao.getWatchEntry("old00000001")!!.localSince > cleared)
        a.sync()
        b.sync()
        assertEquals(setOf("new00000001"), b.history())

        // A stops and joins again: joining forgets its copy of the clear and the pull brings it
        // back. The import stays whole, its local history as its ordinary rows.
        clock += 60_000
        assertTrue(a.engine.stop().ok)
        val joined = a.engine.joinFromInvite(b.engine.inviteQr()!!)
        assertTrue(joined.message, joined.ok)
        assertEquals(cleared, a.db.syncDao().get(SyncTypes.CLEAR, SyncTypes.WATCH)!!.u)
        assertEquals(setOf("old00000001", "old00000002", "new00000001"), a.history())
        assertEquals(setOf("old00000001", "old00000002"), a.local())
        assertEquals(setOf("new00000001"), a.versioned())

        // A clear made on an offline device before the import, arriving late, leaves it too.
        val lib = SyncLibrary(a.db, { a.engine.deviceId }, { clock }, SecureRandom())
        assertEquals(1, lib.apply(listOf(SyncRecord(SyncTypes.CLEAR, SyncTypes.WATCH, imported - 1, OTHER, false))))
        assertEquals(setOf("old00000001", "old00000002", "new00000001"), a.history())
        // One made after the import takes it all (the end-to-end test below goes through B).
        lib.apply(listOf(SyncRecord(SyncTypes.CLEAR, SyncTypes.WATCH, clock + 1, OTHER, false)))
        assertEquals(emptySet<String>(), a.history())
        assertEquals(0, a.dao.localHistoryCount())
    }

    @Test
    fun `importing before joining, the space's clear counts`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        clock += 60_000
        a.repo.recordProgress("own00000001", 30, 600, false, newSession = true)
        a.repo.clearHistory()
        a.sync()
        // B imports with sync off after that clear, then joins. As joining marks its ordinary
        // rows with their own time (SPEC 4: history older than the space's clear stays out of
        // it, whichever device brings it), its local history counts by its own time too: what is
        // older than the clear goes, local and ordinary alike; what is newer stays.
        clock += 60_000
        val b = Phone("Tablet")
        b.import(
            "old00000001" to daysAgo(400), "new00000001" to daysAgo(30), "new00000002" to clock - 1_000,
            syncOn = false
        )
        assertEquals(setOf("old00000001"), b.local())
        assertEquals(0L, b.dao.getWatchEntry("old00000001")!!.localSince)
        val joined = b.engine.joinFromInvite(a.engine.inviteQr()!!)
        assertTrue(joined.message, joined.ok)
        assertEquals(setOf("new00000002"), b.history())
        assertEquals(0, b.dao.localHistoryCount())
    }

    @Test
    fun `end to end, a clear elsewhere takes local rows`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        a.import(
            "old00000001" to daysAgo(400), "old00000002" to daysAgo(200), "old00000003" to daysAgo(100),
            "new00000001" to daysAgo(30), "new00000002" to daysAgo(1)
        )
        a.sync()
        val b = Phone("Tablet")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        // B gets the last 90 days only.
        assertEquals(setOf("new00000001", "new00000002"), b.history())
        assertEquals(setOf("watch|new00000001", "watch|new00000002"), sentBy(a).filter { it.t == SyncTypes.WATCH }.map { it.id }.toSet())

        clock += 60_000
        b.repo.clearHistory()
        b.sync()
        a.sync()
        assertEquals(emptySet<String>(), a.history())
        assertEquals(0, a.dao.localHistoryCount())
    }

    @Test
    fun `a Short elsewhere is never offered to continue`() = runBlocking {
        val a = Phone("Phone")
        assertTrue(a.engine.startNew(URL).ok)
        val b = Phone("Tablet")
        assertTrue(b.engine.joinFromInvite(a.engine.inviteQr()!!).ok)
        clock += 60_000
        b.repo.rememberVideo("short000001", "A Short", CHAN, "Chan", 50, 0, false, isShort = true)
        b.repo.recordProgress("short000001", 20, 50, false, newSession = true)
        b.sync()
        a.sync()
        val none = a.engine.continueOffer(clock, "", "")
        assertNull(none.offer)
        assertEquals("a Short", none.reason)
        // A video watched before to the end and now left mid-way there is offered.
        clock += 60_000
        b.repo.rememberVideo("video000001", "A talk", CHAN, "Chan", 1200, 0, false)
        b.repo.recordProgress("video000001", 1200, 1200, false, newSession = true)
        b.repo.recordProgress("video000001", 240, 1200, false, newSession = true)
        b.sync()
        a.sync()
        assertEquals(1f, a.dao.getWatchEntry("video000001")!!.watchedFraction)
        assertEquals(240, a.engine.continueOffer(clock, "", "").offer!!.positionSec)
    }

    private companion object {
        const val URL = "https://sync.test"
        const val DAY = 24L * 60 * 60 * 1000
        const val CHAN = "UCaaaaaaaaaaaaaaaaaaaaaa"
        const val OTHER = "otherDeviceBBBBBBBBBBBB"
    }
}
