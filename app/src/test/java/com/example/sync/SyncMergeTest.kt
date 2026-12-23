package com.example.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Last writer wins, the watch merge and clears (SPEC 3), against the vectors and random records. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncMergeTest {

    @Test
    fun `vectors merge cases give the expected record both ways round`() {
        val cases = TestVectors.list("merge")
        assertTrue(cases.size >= 12)
        for (case in cases) {
            val name = case["name"] as String
            val local = TestVectors.record(case["local"])
            val incoming = TestVectors.record(case["incoming"])!!
            val expected = TestVectors.record(case["expected"])!!
            assertEquals(name, expected.canonical, SyncMerge.merge(local, incoming).canonical)
            if (local != null) assertEquals("$name (swapped)", expected.canonical, SyncMerge.merge(incoming, local).canonical)
        }
    }

    @Test
    fun `vectors clears remove older records of that type only`() {
        for (case in TestVectors.list("clears")) {
            val clear = TestVectors.record(case["clear"])!!
            @Suppress("UNCHECKED_CAST")
            val records = (case["records"] as List<Any?>).map { TestVectors.record(it)!! }
            val deleted = records.filter { SyncMerge.covers(clear, it) }.map { it.id }.toSet()
            val kept = records.filterNot { SyncMerge.covers(clear, it) }.map { it.id }.toSet()
            assertEquals(case["name"] as String, (case["expectedDeleted"] as List<*>).toSet(), deleted)
            assertEquals(case["name"] as String, (case["expectedKept"] as List<*>).toSet(), kept)
        }
    }

    @Test
    fun `a clear never covers a newer record, another type or as a tombstone`() {
        val clear = SyncRecord("clear", "watch", 100, "A", false)
        assertTrue(SyncMerge.covers(clear, SyncRecord("watch", "v", 99, "Z", false)))
        assertFalse(SyncMerge.covers(clear, SyncRecord("watch", "v", 100, "0", false)))
        assertFalse(SyncMerge.covers(clear, SyncRecord("search", "q", 1, "A", false)))
        assertFalse(SyncMerge.covers(clear.with(x = true), SyncRecord("watch", "v", 1, "A", false)))
        // Clears themselves merge by the larger u.
        val newer = SyncRecord("clear", "watch", 200, "B", false)
        assertEquals(newer, SyncMerge.merge(clear, newer))
        assertEquals(newer, SyncMerge.merge(newer, clear))
    }

    @Test
    fun `unknown fields are kept and a live watch beats a tombstone as it is`() {
        val old = SyncRecord.fromJson(SyncJson.parse("""{"t":"sub","k":"UC1","u":1,"d":"A","x":false,"name":"n","at":1,"future":{"a":1}}"""))!!
        val new = SyncRecord.fromJson(SyncJson.parse("""{"t":"sub","k":"UC1","u":2,"d":"A","x":false,"name":"m","at":1}"""))!!
        assertEquals(mapOf("future" to mapOf("a" to 1L)), old.unknownFields())
        assertEquals(new, SyncMerge.merge(old, new))
        // A watch's unknown fields follow the newer version, as with last-writer-wins.
        val w1 = SyncRecord.fromJson(SyncJson.parse("""{"t":"watch","k":"v","u":1,"d":"A","x":false,"p":1,"zz":"old"}"""))!!
        val w2 = SyncRecord.fromJson(SyncJson.parse("""{"t":"watch","k":"v","u":2,"d":"B","x":false,"p":2,"zz":"kept"}"""))!!
        val w3 = SyncRecord.fromJson(SyncJson.parse("""{"t":"watch","k":"v","u":3,"d":"B","x":false,"p":3}"""))!!
        assertEquals("kept", SyncMerge.merge(w1, w2).body["zz"])
        assertFalse(SyncMerge.merge(w2, w3).body.containsKey("zz"))
        val unknownType = SyncRecord.fromJson(SyncJson.parse("""{"t":"later","k":"x","u":5,"d":"A","y":1}"""))!!
        assertEquals(unknownType, SyncMerge.merge(null, unknownType))
    }

    @Test
    fun `random records merge commutatively, associatively and idempotently`() {
        val random = Random(7)
        for (type in listOf("watch", "sub", "fb", "pl", "pli", "search", "clear", "future")) {
            val pool = List(40) { randomVersion(type, random) }
            repeat(3000) {
                val a = pool[random.nextInt(pool.size)]
                val b = pool[random.nextInt(pool.size)]
                val c = pool[random.nextInt(pool.size)]
                val ab = SyncMerge.merge(a, b)
                assertEquals("$type commutative", ab.canonical, SyncMerge.merge(b, a).canonical)
                if (type != "watch" || !removalBetween(a, b, c)) {
                    assertEquals("$type associative", SyncMerge.merge(ab, c).canonical, SyncMerge.merge(a, SyncMerge.merge(b, c)).canonical)
                }
                assertEquals("$type idempotent", a.canonical, SyncMerge.merge(a, a).canonical)
                assertEquals("$type absorbs", ab.canonical, SyncMerge.merge(ab, b).canonical)
            }
        }
    }

    /**
     * SPEC 3: a live watch that beats a removal is taken as it is. So with a removal newer than
     * one watch and older than another, the result depends on whether the older watch was
     * combined in before the removal arrived (only counts, fractions and titles differ). The
     * winner, position and tombstone state are the same either way:
     */
    private fun removalBetween(vararg r: SyncRecord): Boolean =
        r.any { t -> t.x && r.any { !it.x && SyncMerge.compare(it, t) < 0 } && r.any { !it.x && SyncMerge.compare(it, t) > 0 } }

    @Test
    fun `with a removal between two watches the order only changes counts`() {
        val newer = SyncRecord("watch", "v", 4, "A", false, mapOf("p" to 40L, "l" to 4L, "plays" to mapOf("A" to 1L)))
        val removal = SyncRecord.tombstone("watch", "v", 3, "B")
        val older = SyncRecord("watch", "v", 2, "C", false, mapOf("p" to 20L, "l" to 2L, "plays" to mapOf("C" to 5L)))
        val left = SyncMerge.merge(SyncMerge.merge(newer, older), removal)
        val right = SyncMerge.merge(newer, SyncMerge.merge(older, removal))
        for (r in listOf(left, right)) {
            assertEquals(4L, r.u)
            assertEquals("A", r.d)
            assertFalse(r.x)
            assertEquals(40L, r.long("p"))
        }
        assertEquals(mapOf("A" to 1L), right.counts("plays"))
        assertEquals(mapOf("A" to 1L, "C" to 5L), left.counts("plays"))
    }

    /**
     * A copy of some version of one record. A version (u, d) has one content; copies of a watch
     * version differ only in the fields devices combine and raise (counts, fractions, music).
     */
    private fun randomVersion(type: String, random: Random): SyncRecord {
        val u = random.nextLong(1, 7)
        val d = listOf("A", "B", "C")[random.nextInt(3)]
        val seed = (u * 31 + d.hashCode()).toInt()
        val x = seed % 5 == 0
        val k = "key"
        if (x) return SyncRecord.tombstone(type, k, u, d)
        val body = LinkedHashMap<String, Any?>()
        when (type) {
            "watch" -> {
                body["p"] = (seed % 600).toLong()
                body["n"] = 600L
                body["l"] = u * 1000
                body["f"] = listOf(0L, 0.25, 0.5, 1L)[random.nextInt(4)]
                body["f0"] = listOf(0L, 100L, 200L)[random.nextInt(3)]
                body["m"] = random.nextBoolean()
                body["plays"] = listOf("A", "B", "C").filter { random.nextBoolean() }.associateWith { random.nextLong(0, 5) }
                body["heard"] = listOf("A", "B", "C").filter { random.nextBoolean() }.associateWith { random.nextLong(0, 500) }
                // A video's title (channel) is the same everywhere, or not known yet when a version was made.
                // (Were two older versions' titles different, which one fills a newer version's empty
                // title would depend on the order: SPEC 3's "the other's" names no tie-break.)
                for ((i, f) in listOf("ti", "ci", "cn").withIndex()) body[f] = if ((seed shr i) % 2 == 0) "$f of the video" else ""
                if (seed % 3 == 0) body["future"] = "f$u$d"
            }
            else -> {
                body["name"] = "n$u$d"
                body["at"] = u * 10
                if (seed % 3 == 0) body["future"] = listOf(u, d)
            }
        }
        return SyncRecord(type, k, u, d, false, body)
    }
}
