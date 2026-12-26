package com.example.sync

import com.example.data.PlaylistKind
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import com.example.data.WatchEntryEntity
import com.example.imports.ImportCollector
import com.example.imports.ImportScanner
import com.example.imports.ImportWriter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /**
     * A Takeout history of [n] videos, all watched within the last 90 days (the history that
     * syncs; older imported history stays on the phone, LocalHistoryTest), [i] hours apart.
     */
    private fun takeout(n: Int): String = "[" + (0 until n).joinToString(",") { i ->
        val id = "imp" + i.toString().padStart(8, '0')
        val time = java.time.Instant.ofEpochMilli(clock - (i % (80 * 24) + 1) * 3_600_000L).toString()
        """{"header":"YouTube","title":"Watched Video number $i about ${WORDS[i % WORDS.size]} and ${WORDS[(i * 7) % WORDS.size]}",""" +
            """"titleUrl":"https://www.youtube.com/watch?v=$id","subtitles":[{"name":"Channel ${i % 97}","url":"https://www.youtube.com/channel/UC${(i % 97).toString().padStart(22, 'c')}"}],""" +
            """"time":"$time"}"""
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
     * [SyncBudget.RECORDS] watch records, sealed as a snapshot is, fit four parts of 1.5 MB
     * (SPEC 5) [HEADROOM] times over, whatever the titles' script: titles of words drawn from
     * 20,000 made-up ones (Latin, Cyrillic) or characters from 3,000 Chinese ones, the r-th most
     * common with weight 1 / (r + 1) as in real text, and 3,000 channels watched evenly (real
     * histories repeat their channels far more). Even titles drawn evenly, which gzip can hardly
     * shrink, still fit. Measured December 2026: 134 / 155 / 169 characters a record (Latin /
     * Cyrillic / Chinese), 162 / 190 / 194 drawn evenly.
     */
    @Test
    fun `the record budget fits four snapshot parts with room to spare, whatever the script`() {
        val keys = SyncCrypto.deriveKeys(ByteArray(32) { it.toByte() })
        val device = "AbCdEfGhIjKlMnOpQrStUv"
        val rnd = java.util.Random(7)
        fun id(n: Int) = (1..n).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"[rnd.nextInt(64)] }.joinToString("")
        fun word(letters: String) = (1..(3 + rnd.nextInt(8))).map { letters[rnd.nextInt(letters.length)] }.joinToString("")
        val latin = List(20_000) { word("abcdefghijklmnopqrstuvwxyz").replaceFirstChar { it.uppercase() } }
        val cyrillic = List(20_000) { word("абвгдежзийклмнопрстуфхцчшщыьэюя") }
        // Zipf: the r-th most common word (character) is drawn with weight 1 / (r + 1), as in real text.
        fun zipf(size: Int): () -> Int {
            val cumulative = DoubleArray(size)
            var sum = 0.0
            for (r in 0 until size) { sum += 1.0 / (r + 1); cumulative[r] = sum }
            return { val x = rnd.nextDouble() * sum; java.util.Arrays.binarySearch(cumulative, x).let { if (it < 0) -it - 1 else it }.coerceAtMost(size - 1) }
        }
        val zw = zipf(20_000)
        val zc = zipf(3000)
        // Name, title maker, how many times over the budget must fit.
        val scripts = listOf<Triple<String, () -> String, Double>>(
            Triple("Latin", { (1..(4 + rnd.nextInt(9))).joinToString(" ") { latin[zw()] } }, HEADROOM),
            Triple("Cyrillic", { (1..(4 + rnd.nextInt(9))).joinToString(" ") { cyrillic[zw()] } }, HEADROOM),
            Triple("Chinese", { (1..(8 + rnd.nextInt(23))).map { (0x4E00 + zc()).toChar() }.joinToString("") }, HEADROOM),
            Triple("Latin drawn evenly", { (1..(4 + rnd.nextInt(9))).joinToString(" ") { latin[rnd.nextInt(latin.size)] } }, 1.0),
            Triple("Cyrillic drawn evenly", { (1..(4 + rnd.nextInt(9))).joinToString(" ") { cyrillic[rnd.nextInt(cyrillic.size)] } }, 1.0),
            Triple("Chinese drawn evenly", { (1..(8 + rnd.nextInt(23))).map { (0x4E00 + rnd.nextInt(3000)).toChar() }.joinToString("") }, 1.0)
        )
        val capacity = SyncEngine.MAX_SNAPSHOT_PARTS * 1_500_000
        val n = 3000
        val failed = ArrayList<String>()
        for ((script, title, headroom) in scripts) {
            val channels = List(3000) { "UC" + id(22) to title().take(30) }
            val records = List(n) { i ->
                val (ci, cn) = channels[rnd.nextInt(channels.size)]
                val at = 1_700_000_000_000L + rnd.nextInt(Int.MAX_VALUE) * 50L
                SyncRecord(
                    "watch", id(11), clock + i, device, false,
                    mapOf(
                        "p" to rnd.nextInt(3000).toLong(), "n" to (60 + rnd.nextInt(3000)).toLong(), "f" to 0.95, "f0" to at, "l" to at, "m" to false,
                        "plays" to mapOf(device to (1 + rnd.nextInt(3)).toLong()), "heard" to emptyMap<String, Long>(),
                        "ti" to title(), "ci" to ci, "cn" to cn
                    )
                )
            }
            val sealed = SyncCodec.sealBatch(keys, device, SyncCodec.KIND_SNAPSHOT, SyncCodec.encodeBatch(device, "Phone", clock, records))
            val perRecord = sealed.length.toDouble() / n
            println("%s titles: a sealed watch record is %.1f characters; %,d fit in a snapshot".format(script, perRecord, (capacity / perRecord).toInt()))
            if (SyncBudget.RECORDS * perRecord * headroom >= capacity) failed += "$script: %.1f characters a record".format(perRecord)
        }
        assertTrue(failed.joinToString("; "), failed.isEmpty())
    }

    @Test
    fun `a library larger than sync can carry is neither started nor joined`() = runBlocking {
        val box = FakePostBox { clock }
        // Another device's library to join.
        val otherDb = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        try {
            val other = SyncEngine(otherDb, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), "Laptop")
            assertTrue(other.startNew("https://sync.test").ok)
            val invite = other.inviteQr()!!
            val spaces = box.spaces.keys.toSet()

            // A large import made while sync was off.
            val dao = db.libraryDao()
            val n = SyncBudget.RECORDS + 1
            dao.upsertWatchEntries(List(n) { i -> WatchEntryEntity("big" + i.toString().padStart(8, '0'), 0, 0, 1f, 1L, 1L, 1, false) })
            val engine = SyncEngine(db, MemorySyncStateStore(), box.client(), { clock }, SecureRandom(), "Phone")
            val started = engine.startNew("https://sync.test")
            assertFalse(started.ok)
            assertEquals(SyncBudget.tooLargeMessage(n), started.message)
            val joined = engine.joinFromInvite(invite)
            assertFalse(joined.ok)
            assertEquals(SyncBudget.tooLargeMessage(n), joined.message)
            // Nothing marked or sent, no space made, the library as it was.
            assertFalse(engine.isOn)
            assertEquals(spaces, box.spaces.keys.toSet())
            assertEquals(0, db.syncDao().dirtyCount())
            assertEquals(n, dao.allWatchEntries().size)
            // At the limit it may start.
            dao.deleteWatchEntry("big00000000")
            assertNull(engine.tooLargeToSync())
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun `details an import fills in leave other records' versions as they were`() = runBlocking {
        val engine = SyncEngine(db, MemorySyncStateStore(), FakePostBox { clock }.client(), { clock }, SecureRandom(), "Phone")
        assertTrue(engine.startNew("https://sync.test").ok)
        val library = LibraryRepository(db.libraryDao(), engine.recorder) { clock }
        // Liked before the app knew anything about the video: the item shows no title.
        val liked = library.builtInPlaylistId(com.example.data.BuiltInPlaylist.LIKED)
        library.addToPlaylist(liked, "imp00000001", PlaylistKind.VIDEO)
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
        /** The record budget must fit this many times over (the library grows after an import). */
        private const val HEADROOM = 1.35

        private val WORDS = listOf(
            "music", "live", "official", "video", "physics", "space", "cooking", "travel", "guitar", "lesson",
            "review", "unboxing", "history", "science", "explained", "minutes", "best", "moments", "tutorial", "beginners"
        )
    }
}
