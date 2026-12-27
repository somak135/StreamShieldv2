package com.example.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.StreamShieldDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.security.SecureRandom

/**
 * The storage round trip of sync/test-vectors.json (`roundtrip`, SPEC 2 to 4): a batch applied
 * to an empty library and read back as for a snapshot gives every record back as it came.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncRoundTripTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private val case: Map<String, Any?> get() = TestVectors.obj("roundtrip")

    @Suppress("UNCHECKED_CAST")
    private val raw: List<Map<String, Any?>> get() = case["records"] as List<Map<String, Any?>>

    @Suppress("UNCHECKED_CAST")
    private val expect: Map<String, Any?> get() = case["expect"] as Map<String, Any?>

    private val self: String get() = case["deviceId"] as String
    private val now: Long get() = SyncJson.long(case["now"])!!

    private fun library() = SyncLibrary(db, { self }, { now }, SecureRandom())

    /** The records as the engine gets them: one batch's JSON from another device, parsed. */
    private fun batchRecords(): List<SyncRecord> {
        val json = SyncJson.write(mapOf("v" to 1, "device" to "y08JWa7SF86jZW8D6ruiNw", "name" to "Laptop", "at" to now, "records" to raw))
        val batch = SyncCodec.decodeBatch(json.toByteArray(Charsets.UTF_8))
        assertEquals(0, batch.unreadable)
        assertEquals(raw.size, batch.records.size)
        return batch.records
    }

    /** Read back as for a snapshot (the engine's tombstone cutoff), then through batch JSON as another device reads it. */
    private suspend fun readBack(lib: SyncLibrary): Map<String, Map<String, Any?>> {
        val records = lib.snapshotRecords(now - SyncEngine.Config().tombstoneKeepMs)
        val wire = SyncCodec.decodeBatch(SyncCodec.encodeBatch(self, "Test phone", now, records)).records
        assertEquals(records.size, wire.size)
        // In memory and on the wire alike.
        for ((a, b) in records.zip(wire)) assertSameJson(a.id, a.toJson(), b.toJson())
        val out = LinkedHashMap<String, Map<String, Any?>>()
        for (r in wire) {
            assertNull("${r.id} read back twice", out.put(r.id, r.toJson()))
        }
        return out
    }

    @Test
    fun `vectors roundtrip comes back as it came`() = runBlocking {
        val lib = library()
        val records = batchRecords()
        lib.apply(records)
        assertEquals("nothing to send after the apply", 0, lib.pendingCount())

        val got = readBack(lib)
        assertEquals("nothing to send after the read-back", 0, lib.pendingCount())
        checkBack(got)

        // Applying the same batch again changes nothing and leaves nothing to send.
        assertEquals(0, lib.apply(batchRecords()))
        assertEquals(0, lib.pendingCount())
        val again = readBack(lib)
        assertEquals(got.keys, again.keys)
        for (id in got.keys) assertSameJson("$id (again)", got[id], again[id])
        assertEquals(0, lib.pendingCount())
    }

    @Test
    fun `vectors roundtrip comes back the same in any order and batching`() = runBlocking {
        val records = batchRecords()
        val orders = listOf(
            "reversed, one batch" to listOf(records.reversed()),
            "one record per batch" to records.map { listOf(it) },
            "reversed, one record per batch" to records.reversed().map { listOf(it) }
        ) + (1..5).map { seed -> "shuffled ($seed), batches of 4" to records.shuffled(java.util.Random(seed.toLong())).chunked(4) }
        for ((name, batches) in orders) {
            db.clearAllTables()
            val lib = library()
            for (batch in batches) lib.apply(batch)
            assertEquals("$name: nothing to send", 0, lib.pendingCount())
            val got = readBack(lib)
            try {
                checkBack(got)
            } catch (e: AssertionError) {
                throw AssertionError("$name: ${e.message}", e)
            }
            assertEquals("$name: again", 0, lib.apply(records))
            assertEquals("$name: nothing to send", 0, lib.pendingCount())
            // The library shows the song's newest details (its watch), not those of the older like.
            assertEquals(name, "Midnight Drive (Official Audio)", db.libraryDao().getVideo("jt11YkNrjI8")!!.title)
        }
    }

    @Test
    fun `the library shows a video's newest details whatever order its records arrive in`() = runBlocking {
        fun rec(json: String) = SyncRecord.fromJson(SyncJson.parse(json))!!
        val item = rec("""{"t":"pli","k":"WATCH_LATER|vid00000001","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"Old","ci":"UCa","cn":"A","n":100,"m":false}""")
        val watch = rec("""{"t":"watch","k":"vid00000001","u":20,"d":"C","x":false,"p":5,"n":120,"f":0.5,"f0":20,"l":20,"m":false,"plays":{"C":1},"heard":{"C":60},"ti":"New","ci":"UCa","cn":"A"}""")
        // Newer, but with the page title shown before the real one is known.
        val placeholder = rec("""{"t":"pli","k":"LIKED|vid00000001","u":30,"d":"B","x":false,"pos":0,"at":30,"ti":"YouTube","ci":"UCa","cn":"A","n":0,"m":false}""")
        val orders = listOf(listOf(item, watch, placeholder), listOf(watch, item, placeholder), listOf(placeholder, item, watch), listOf(placeholder, watch, item))
        for (order in orders) {
            db.clearAllTables()
            val lib = library()
            for (r in order) lib.apply(listOf(r))
            val video = db.libraryDao().getVideo("vid00000001")!!
            val name = order.joinToString { it.id }
            assertEquals(name, "New", video.title)
            assertEquals(name, 120, video.durationSec)
            // Each record still keeps its own details.
            val got = readBack(lib)
            for (r in order) assertSameJson("$name: ${r.id}", r.toJson(), got[r.id])
        }
    }

    @Test
    fun `unknown fields and other devices' counts go out again with a local change`() = runBlocking {
        val lib = library()
        lib.apply(batchRecords())
        val libDao = db.libraryDao()
        // This device plays the song once more, renames nothing, and moves a playlist item.
        val w = libDao.getWatchEntry("jt11YkNrjI8")!!
        libDao.upsertWatchEntry(w.copy(positionSec = 30, lastWatchedAt = now, playCount = w.playCount + 1))
        lib.recordLocal(SyncTypes.WATCH, "jt11YkNrjI8")
        db.syncDao().updateSubscription("UCi25gHN2XGSxfOXHND5uXvw", "Café Rêverie 2", 1796487644002)
        lib.recordLocal(SyncTypes.SUB, "UCi25gHN2XGSxfOXHND5uXvw")
        val roadTrip = db.syncDao().localIdFor("S0KtI6NLPZPhupUAz7b9Aw")!!
        lib.renumberIfNeeded(roadTrip)
        val pushed = lib.preparePush(500).associateBy { it.id }

        val watch = pushed.getValue("watch|jt11YkNrjI8")
        assertEquals(self, watch.d)
        assertSameJson("zq", listOf(1L, "two", true, 0.5), watch.body["zq"])
        assertEquals(mapOf("Rjj4yXrwie3MpYFCPACqWQ" to 9L, "y08JWa7SF86jZW8D6ruiNw" to 3L, self to 1L), watch.counts("plays"))
        assertEquals(mapOf("Rjj4yXrwie3MpYFCPACqWQ" to 1873L, "y08JWa7SF86jZW8D6ruiNw" to 590L), watch.counts("heard"))
        val sub = pushed.getValue("sub|UCi25gHN2XGSxfOXHND5uXvw")
        assertEquals("Café Rêverie 2", sub.str("name"))
        assertSameJson("zz", mapOf("a" to 1L), sub.body["zz"])
        // Renumbered to 0, 1, 2 in the same order (the third already was 2), the unknown field stays.
        val item = pushed.getValue("pli|S0KtI6NLPZPhupUAz7b9Aw|2Sy26YIlKbY")
        assertEquals(0L, item.long("pos"))
        assertSameJson("zn", mapOf("note" to "for the trip", "star" to true), item.body["zn"])
        assertEquals(1L, pushed.getValue("pli|S0KtI6NLPZPhupUAz7b9Aw|ltuP7fimhEc").long("pos"))
        assertFalse(pushed.containsKey("pli|S0KtI6NLPZPhupUAz7b9Aw|2vUwyW_HUCg"))
        // The record of a type this version does not know is still in the snapshot, unchanged.
        val future = raw.first { it["t"] == "future" }
        assertSameJson("future", future, readBack(lib).getValue("future|kh6jdiSJbYs#754"))
    }

    @Test
    fun `records of one video keep their own details`() = runBlocking {
        val lib = library()
        fun rec(json: String) = SyncRecord.fromJson(SyncJson.parse(json))!!
        val item = rec("""{"t":"pli","k":"WATCH_LATER|vid00000001","u":10,"d":"B","x":false,"pos":0,"at":10,"ti":"Old","ci":"UCa","cn":"A","n":100,"m":false}""")
        val liked = rec("""{"t":"pli","k":"LIKED|vid00000001","u":11,"d":"B","x":false,"pos":0,"at":11,"ti":"Old","ci":"UCa","cn":"A","n":100,"m":false}""")
        // Watched later: renamed, another channel name, its full length known, and it is music.
        val watch = rec("""{"t":"watch","k":"vid00000001","u":20,"d":"C","x":false,"p":5,"n":120,"f":0.5,"f0":20,"l":20,"m":true,"plays":{"C":1},"heard":{"C":60},"ti":"New","ci":"UCa","cn":"A2"}""")
        lib.apply(listOf(item, liked))
        lib.apply(listOf(watch))
        val got = readBack(lib)
        for (r in listOf(item, liked, watch)) assertSameJson(r.id, r.toJson(), got[r.id])
        // The library shows the latest details.
        val video = db.libraryDao().getVideo("vid00000001")!!
        assertEquals("New", video.title)
        assertEquals(120, video.durationSec)
        assertTrue(video.isMusic)
        // Nothing changed, nothing to send.
        assertEquals(0, lib.apply(listOf(item, liked, watch)))
        assertEquals(0, lib.pendingCount())
        // A newer version of the item brings the old title back: the watch keeps "New".
        val item2 = rec("""{"t":"pli","k":"WATCH_LATER|vid00000001","u":30,"d":"B","x":false,"pos":0,"at":10,"ti":"Old","ci":"UCa","cn":"A","n":100,"m":false}""")
        lib.apply(listOf(item2))
        val got2 = readBack(lib)
        for (r in listOf(item2, liked, watch)) assertSameJson(r.id, r.toJson(), got2[r.id])
        assertEquals("Old", db.libraryDao().getVideo("vid00000001")!!.title)
    }

    @Test
    fun `vectors roundtrip shows what the library shows`() = runBlocking {
        library().apply(batchRecords())
        val dao = db.syncDao()
        val libDao = db.libraryDao()
        // The item listed before its playlist is shown in it once it arrived.
        val lateNight = dao.localIdFor("xi539KxXEf4PntPb9Pof-w")
        assertNotNull(lateNight)
        assertEquals("MUSIC", libDao.getPlaylist(lateNight!!)!!.kind)
        assertEquals(listOf("wj-ez4PDvVU"), dao.playlistItems(lateNight).map { it.videoId })
        // The deleted playlist and its item are not shown.
        assertNull(dao.localIdFor("r3Psr7WD_d8bfTv8MSvE_w"))
        assertTrue(libDao.allPlaylistItems().none { it.videoId == "slXPFUeBXTQ" })
        // pos 1.5 sits between 1 and 2.
        val roadTrip = dao.localIdFor("S0KtI6NLPZPhupUAz7b9Aw")!!
        assertEquals(listOf("2Sy26YIlKbY", "ltuP7fimhEc", "2vUwyW_HUCg"), dao.playlistItems(roadTrip).map { it.videoId })
        // The search older than the clear is not shown; the newer one is.
        assertNull(libDao.getSearch("paper plane that flies far"))
        assertNotNull(libDao.getSearch("piano cover 夜に駆ける"))
        assertNull(libDao.getSearch("how to fix a bike chain"))
        // The song: other devices' counts reach the play count and the listening totals.
        assertEquals(12, libDao.getWatchEntry("jt11YkNrjI8")!!.playCount)
        assertEquals(1873 + 590, db.offlineDao().listenedTotals().first { it.videoId == "jt11YkNrjI8" }.listenedSec)
        assertNull(libDao.getWatchEntry("zFDLuJXLi2g"))
        // Feedback and subscriptions.
        assertEquals("CHANNEL", dao.feedback("UCGpzNMzVO4YghAYvwRHIXew", "HIDE_CHANNEL")!!.targetType)
        assertNull(dao.feedback("pF9O1Y_8iak", "DISLIKED"))
        assertEquals("Café Rêverie", libDao.getSubscription("UCi25gHN2XGSxfOXHND5uXvw")!!.name)
        assertNull(libDao.getSubscription("UCgzuhArynBy2bcGQvMjibeQ"))
    }

    /** `back`, `notBack` and `nothingElse` of the case. */
    private fun checkBack(got: Map<String, Map<String, Any?>>) {
        val byId = raw.associateBy { "${it["t"]}|${it["k"]}" }
        @Suppress("UNCHECKED_CAST")
        val back = expect["back"] as List<String>
        @Suppress("UNCHECKED_CAST")
        val notBack = (expect["notBack"] as Map<String, Any?>).keys
        for (id in back) {
            val want = byId[id] ?: error("$id is not in records")
            assertNotNull("$id did not come back", got[id])
            assertSameJson(id, want, got[id])
        }
        val clearU = SyncJson.long(byId.getValue("clear|search")["u"])!!
        for (id in notBack) {
            val have = got[id] ?: continue
            assertEquals("$id must not come back live", true, have["x"])
            assertTrue("$id: a tombstone at or after the clear", SyncJson.long(have["u"])!! >= clearU)
        }
        val extra = got.keys - back.toSet() - notBack
        assertTrue("nothing else comes back: $extra", extra.isEmpty())
    }

    /**
     * The case's `equal`: numbers as numbers (1 = 1.0), booleans stay booleans, objects as maps,
     * lists item by item, strings exactly; no field missing, none added.
     */
    private fun assertSameJson(path: String, want: Any?, got: Any?) {
        when (want) {
            is Map<*, *> -> {
                if (got !is Map<*, *>) fail("$path: object expected, got $got")
                got as Map<*, *>
                assertEquals("$path: fields", want.keys.map { it.toString() }.toSortedSet(), got.keys.map { it.toString() }.toSortedSet())
                for (key in want.keys) assertSameJson("$path.$key", want[key], got[key])
            }
            is List<*> -> {
                if (got !is List<*>) fail("$path: list expected, got $got")
                got as List<*>
                assertEquals("$path: length", want.size, got.size)
                want.forEachIndexed { i, item -> assertSameJson("$path[$i]", item, got[i]) }
            }
            is Number -> {
                if (got !is Number) fail("$path: number $want expected, got $got")
                assertEquals("$path: $want expected, got $got", 0, BigDecimal(want.toString()).compareTo(BigDecimal(got.toString())))
            }
            is Boolean -> {
                assertFalse("$path: boolean $want expected, got $got", got !is Boolean)
                assertEquals(path, want, got)
            }
            else -> assertEquals(path, want, got)
        }
    }
}
