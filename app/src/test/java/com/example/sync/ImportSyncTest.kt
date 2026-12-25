package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import com.example.imports.ImportCollector
import com.example.imports.ImportScanner
import com.example.imports.ImportWriter
import com.example.imports.SyncBudget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.security.SecureRandom

/**
 * A big import and library sync (SPEC 4, 5): its records go out in deltas of at most
 * `recordsPerBatch`, and the history it adds is held to what a device's snapshot (four parts) can
 * carry, so the post box can still compact the space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportSyncTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private var clock = 1_798_000_000_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun takeout(n: Int): String = "[" + (0 until n).joinToString(",") { i ->
        val id = "imp" + i.toString().padStart(8, '0')
        """{"header":"YouTube","title":"Watched Video number $i about ${WORDS[i % WORDS.size]} and ${WORDS[(i * 7) % WORDS.size]}",""" +
            """"titleUrl":"https://www.youtube.com/watch?v=$id","subtitles":[{"name":"Channel ${i % 97}","url":"https://www.youtube.com/channel/UC${(i % 97).toString().padStart(22, 'c')}"}],""" +
            """"time":"2026-${(i % 12 + 1).toString().padStart(2, '0')}-${(i % 28 + 1).toString().padStart(2, '0')}T${(i % 24).toString().padStart(2, '0')}:00:00Z"}"""
    } + "]"

    @Test
    fun `a large import goes out in small deltas and its snapshot still fits`() = runBlocking {
        val box = FakePostBox { clock }
        // Four parts of about 40 kB of records each: room for about 500 watch records.
        val config = SyncEngine.Config(recordsPerBatch = 100, snapshotPartBytes = 40_000)
        val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), "Phone", config)
        assertTrue(engine.startNew("https://sync.test").ok)
        val library = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        library.subscribe("UCaaaaaaaaaaaaaaaaaaaaaa", "Mine")

        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(takeout(1500).toByteArray()), "watch-history.json", c)
        c.finish()
        val writer = ImportWriter(db, library) { clock }
        val plan = writer.planHistory(c, syncOn = true, budget = 400)
        assertEquals(399, plan.kept.size)
        assertEquals(1101, plan.leftOut)
        val result = writer.write(c, plan)
        assertEquals(399, result.historyAdded)
        assertTrue(db.syncDao().dirtyCount() >= 399)

        clock += 1000
        val synced = engine.syncNow()
        assertTrue(synced.message, synced.ok)
        val space = box.spaces.keys.single()
        val deltas = box.deltas(space)
        assertTrue("in pieces: ${deltas.size} deltas", deltas.size >= 4)
        for (d in deltas) {
            val batch = SyncCodec.openBatch(SyncCrypto.deriveKeys(stateSecret(engine)), d.device, d.kind, d.blob)
            assertTrue(batch.records.size <= 100)
            assertTrue(d.blob.length <= config.maxBlobChars)
        }
        assertEquals(0, db.syncDao().dirtyCount())
        val snapshot = engine.snapshotNow()
        assertTrue(snapshot.message, snapshot.ok)
    }

    @Test
    fun `without the limit the same import would not fit in a snapshot`() = runBlocking {
        val box = FakePostBox { clock }
        val config = SyncEngine.Config(recordsPerBatch = 500, snapshotPartBytes = 40_000)
        val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), "Phone", config)
        assertTrue(engine.startNew("https://sync.test").ok)
        val library = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(takeout(1500).toByteArray()), "watch-history.json", c)
        c.finish()
        val writer = ImportWriter(db, library) { clock }
        writer.write(c, writer.planHistory(c, syncOn = false))
        assertTrue(engine.syncNow().ok)
        assertEquals(SyncEngine.SNAPSHOT_TOO_LARGE, engine.snapshotNow().message)
    }

    /**
     * [SyncBudget.RECORDS] watch records, sealed as a snapshot is, fill well under four parts of
     * 1.5 MB (SPEC 5), even with titles half again as long or in other scripts.
     */
    @Test
    fun `the record budget fits four snapshot parts with room to spare`() {
        val keys = SyncCrypto.deriveKeys(ByteArray(32) { it.toByte() })
        val device = "AbCdEfGhIjKlMnOpQrStUv"
        val rnd = java.util.Random(7)
        fun id(n: Int) = (1..n).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"[rnd.nextInt(64)] }.joinToString("")
        val channels = List(400) { "UC" + id(22) to "${WORDS[rnd.nextInt(WORDS.size)]} ${WORDS[rnd.nextInt(WORDS.size)]}" }
        val n = 3000
        val records = List(n) { i ->
            val (ci, cn) = channels[rnd.nextInt(channels.size)]
            val title = (1..(4 + rnd.nextInt(9))).joinToString(" ") { WORDS[rnd.nextInt(WORDS.size)] } + if (i % 5 == 0) " 東京の夜景と音楽" else ""
            val at = 1_700_000_000_000L + rnd.nextInt(Int.MAX_VALUE) * 50L
            SyncRecord(
                "watch", id(11), clock + i, device, false,
                mapOf(
                    "p" to 0L, "n" to (60 + rnd.nextInt(3000)).toLong(), "f" to 0.95, "f0" to at, "l" to at, "m" to false,
                    "plays" to mapOf(device to (1 + rnd.nextInt(3)).toLong()), "heard" to emptyMap<String, Long>(),
                    "ti" to title, "ci" to ci, "cn" to cn
                )
            )
        }
        val sealed = SyncCodec.sealBatch(keys, device, SyncCodec.KIND_SNAPSHOT, SyncCodec.encodeBatch(device, "Phone", clock, records))
        val perRecord = sealed.length.toDouble() / n
        val capacity = SyncEngine.MAX_SNAPSHOT_PARTS * 1_500_000
        println("A sealed watch record: %.1f characters; %,d fit in a snapshot".format(perRecord, (capacity / perRecord).toInt()))
        assertTrue("about $perRecord characters a record", SyncBudget.RECORDS * perRecord * 1.5 < capacity)
    }

    @Test
    fun `details an import fills in leave other records' versions as they were`() = runBlocking {
        val engine = SyncEngine(db, MemorySyncStateStore(), FakePostBox { clock }.client(), { clock }, SecureRandom(), "Phone")
        assertTrue(engine.startNew("https://sync.test").ok)
        val library = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        // Liked before the app knew anything about the video: the item shows no title.
        val liked = library.builtInPlaylistId(com.example.data.BuiltInPlaylist.LIKED)
        library.addToPlaylist(liked, "imp00000001")
        assertTrue(engine.syncNow().ok)
        val lib = SyncLibrary(db, { engine.deviceId }, { clock }, SecureRandom())
        val before = lib.snapshotRecords(0).single { it.t == "pli" }
        assertEquals("", before.str("ti"))

        clock += 1000
        val c = ImportCollector()
        ImportScanner(context.cacheDir).read(ByteArrayInputStream(takeout(3).toByteArray()), "watch-history.json", c)
        c.finish()
        val writer = ImportWriter(db, library) { clock }
        writer.write(c, writer.planHistory(c, syncOn = true))
        assertEquals("Video number 1 about live and travel", db.libraryDao().getVideo("imp00000001")!!.title)
        // The item's version is unchanged (it is not sent again); the new watch record has the title.
        val after = lib.snapshotRecords(0).associateBy { it.id }
        assertEquals(before.canonical, after.getValue(before.id).canonical)
        assertEquals("Video number 1 about live and travel", after.getValue("watch|imp00000001").str("ti"))
        assertEquals(setOf("watch|imp00000000", "watch|imp00000001", "watch|imp00000002"), lib.preparePush(10).map { it.id }.toSet())
    }

    private fun stateSecret(engine: SyncEngine): ByteArray {
        // The invitation code holds the secret (SPEC 6): ss-sync:1:invite:<url>:<secret>.
        val qr = engine.inviteQr()!!
        return SyncBase64.decodeUrl(qr.substringAfterLast(':'))
    }

    companion object {
        private val WORDS = listOf(
            "music", "live", "official", "video", "physics", "space", "cooking", "travel", "guitar", "lesson",
            "review", "unboxing", "history", "science", "explained", "minutes", "best", "moments", "tutorial", "beginners"
        )
    }
}
