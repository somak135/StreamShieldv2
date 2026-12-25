package com.example.recommend

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.exp
import kotlin.random.Random

/**
 * The learner's housekeeping (L4), the log's pruning (E1), saving only what changed and the
 * places logged with a list (E4, L1), and the compact read giving exactly the same fit (E5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecHousekeepingTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    /** Rows where relevance and recency matter, as a log would give them. */
    private fun synthetic(r: RecRanker, n: Int, random: Random): List<RecRanker.Row> = (1..n).map {
        val rel = random.nextDouble() * 2.5
        val pop = random.nextDouble() * 0.25
        val x = r.vector(mapOf("rel" to rel, "pop" to pop, "imp" to random.nextInt(3).toDouble(), "age" to random.nextDouble() * 30), random.nextInt(60))
        val logit = -4.0 + 1.6 * rel + 0.5 * pop - 0.4 * x[r.names.indexOf("imp") + 1]
        RecRanker.Row(x, if (random.nextDouble() < 1 / (1 + exp(-logit))) 1 else 0, if (random.nextInt(10) == 0) 2.0 else 1.0)
    }

    // ---- L4 ------------------------------------------------------------------------------------

    @Test
    fun `newton stops early at the same estimate`() {
        val now = 1_000L * day
        for (r in listOf(RecRanker.home(), RecRanker.music())) {
            val rows = synthetic(r, 3000, Random(3))
            val early = r.fit(rows, now)!!
            // No early stop: every step it is allowed.
            val full = r.fit(rows, now, maxIterations = 60, tolerance = 0.0)!!
            assertTrue("${early.iterations} steps", early.iterations in 2..10)
            assertEquals(60, full.iterations)
            for (i in early.theta.indices) assertEquals(full.theta[i], early.theta[i], 1e-6)
            for (i in early.chol.indices) assertEquals(full.chol[i], early.chol[i], 1e-6)
            assertEquals(3000, early.rows)
        }
    }

    @Test
    fun `newton stops only on a full step, at the same estimate on hard rows`() {
        // Large values and weights: Newton's first steps from the prior overshoot and are halved.
        val now = 1_000L * day
        for (r in listOf(RecRanker.home(), RecRanker.music())) {
            val random = Random(7)
            val rows = (1..400).map {
                val rel = random.nextDouble() * 40 - 20
                val x = r.vector(mapOf("rel" to rel, "pop" to random.nextDouble() * 30, "imp" to random.nextInt(8).toDouble()), random.nextInt(60))
                RecRanker.Row(x, if (rel > 0 || random.nextInt(20) == 0) 1 else 0, if (random.nextInt(3) == 0) 2.0 else 1.5)
            }
            val early = r.fit(rows, now)!!
            val full = r.fit(rows, now, maxIterations = 200, tolerance = 0.0)!!
            for (i in early.theta.indices) assertEquals(full.theta[i], early.theta[i], 1e-6)
            for (i in early.chol.indices) assertEquals(full.chol[i], early.chol[i], 1e-6)
        }
    }

    @Test
    fun `clearing the history fits again at once, also after a failed fit`() = runBlocking<Unit> {
        val now = System.currentTimeMillis()
        val r = RecRanker.home()
        val name = "rec_model_clear_test.json"
        File(context.filesDir, name).delete()
        val log = RecLog(context, "rec_clear_test.jsonl").also { it.clear() }
        val learner = RecLearner(context, r, name, music = false)
        var calls = 0
        learner.fitter = { _, _ -> calls++; null }
        learner.current(log, now)
        assertEquals(1, calls)
        // Not tried again within 6 h ...
        learner.current(log, now + hour)
        assertEquals(1, calls)
        // ... unless the history was cleared.
        learner.clear()
        learner.fitter = { d, t -> calls++; r.fit(d, t) }
        learner.current(log, now + hour)
        assertEquals(2, calls)
        learner.clear()
        log.clear()
    }

    @Test
    fun `a fit that cannot be solved gives nothing instead of the prior`() {
        val r = RecRanker.home()
        val rows = synthetic(r, 50, Random(1)).map { RecRanker.Row(it.x.copyOf().also { x -> x[2] = Double.NaN }, it.y, it.weight) }
        assertNull(r.fit(rows, 0L))
    }

    @Test
    fun `the learner keeps its last model when a fit fails`() = runBlocking<Unit> {
        val now = System.currentTimeMillis()
        val r = RecRanker.home()
        val name = "rec_model_keep_test.json"
        val file = File(context.filesDir, name)
        // A model learned earlier, now old enough to be fitted again.
        val old = r.fit(synthetic(r, 500, Random(1)), now - 7 * hour)!!
        file.writeText(r.toJson(old).toString())
        val log = RecLog(context, "rec_keep_test.jsonl").also { it.clear() }
        val learner = RecLearner(context, r, name, music = false)
        var calls = 0
        learner.fitter = { _, _ -> calls++; null }
        val kept = learner.current(log, now)
        assertEquals(1, calls)
        assertArrayEquals(old.theta, kept.theta, 0.0)
        assertEquals(old.rows, kept.rows)
        // The file is not written over, and the fit is not tried again at once.
        assertEquals(old.fittedAt, r.fromJson(JSONObject(file.readText()))!!.fittedAt)
        learner.current(log, now + hour)
        assertEquals(1, calls)
        learner.fitter = { d, t -> calls++; r.fit(d, t) }
        learner.current(log, now + 7 * hour)
        assertEquals(2, calls)
        // Nothing learned before and the fit fails: the rule (the prior).
        val none = RecLearner(context, r, "rec_model_none_test.json", music = false).also { it.fitter = { _, _ -> null } }
        File(context.filesDir, "rec_model_none_test.json").delete()
        assertEquals(0, none.current(log, now).rows)
    }

    // ---- E1 ------------------------------------------------------------------------------------

    @Test
    fun `pruning keeps the newest lines that fit in the bytes allowed`() {
        val lines = (0 until 100).map { """{"t":"s","id":"v$it","at":${1000 + it},"g":1,"f":{"rel":1.5}}""" } +
            """{"t":"s","id":"damaged""" + """{"t":"o","id":"vLast","at":2000}"""
        val bytes = lines.take(100).map { it.length + 1 }
        // 90 days: from at 1010; 50 lines at most; 1000 bytes at most.
        val kept = RecLog.keptLines(lines, cutoff = 1010, maxLines = 50, maxBytes = 1000)
        assertEquals("""{"t":"o","id":"vLast","at":2000}""", kept.last())
        val keptBytes = kept.sumOf { it.length + 1 }
        assertTrue(keptBytes <= 1000)
        // The next older line would not have fit; all kept are the newest, in order.
        val firstKept = lines.indexOf(kept.first())
        assertTrue(keptBytes + bytes[firstKept - 1] > 1000)
        assertEquals(lines.subList(firstKept, 100) + lines.last(), kept)
        // The line count and the cutoff bound it as well.
        assertEquals(50, RecLog.keptLines(lines, 1010, 50, 1_000_000).size)
        assertEquals(91, RecLog.keptLines(lines, 1010, 1000, 1_000_000).size)
        // Only "at" is read.
        assertEquals(1234L, RecLog.atOf("""{"t":"o","id":"x","at":1234,"g":1,"sf":"q"}"""))
        assertNull(RecLog.atOf("""{"t":"s","id":"x"}"""))
    }

    @Test
    fun `a log past 4 MB is pruned to 3 MB at once, newest kept`() {
        val now = System.currentTimeMillis()
        val name = "rec_prune_test.jsonl"
        val log = RecLog(context, name).also { it.clear() }
        val file = File(context.filesDir, name)
        val f = mapOf("sub" to 0.0, "rel" to 1.234, "chup" to 0.0, "nb" to 0.0, "srch" to 0.0, "fresh" to 0.0, "pop" to 0.2,
            "chan" to 0.5, "imp" to 1.0, "new" to 0.0, "age" to 3.25, "score" to 2.75)
        val n = 24_000
        for (i in 0 until n) log.shown("v%010d".format(i), now - (n - i) * 1000L, 1, i, f, page = 0, channelKey = "UCchannel${i % 50}")
        log.flush()
        assertTrue("${file.length()} bytes", file.length() <= RecLog.KEEP_BYTES)
        assertTrue("${file.length()} bytes", file.length() > RecLog.KEEP_BYTES - 1_000)
        val (shown, _) = log.read()
        assertEquals("v%010d".format(n - 1), shown.last().id)
        assertEquals(shown.size, shown.map { it.id }.distinct().size)
        // Well under the trigger now: the next lines do not rewrite it.
        val before = file.length()
        log.shown("vNext000001", now, 2, 0, f)
        log.flush()
        assertTrue(file.length() > before)
        log.clear()
    }

    // ---- E4 and L1: what the repositories save and log ----------------------------------------

    private fun videoJson(id: String, channelId: String) = JSONObject().put("id", id).put("title", "T $id").put("channelId", channelId)
        .put("channelName", "C").put("dur", 600).put("views", 1000).put("pub", 0).put("pubText", "").put("short", false).put("src", "RELATED")

    @Test
    fun `for you is written only when something in it changed, and logs places`() = runBlocking<Unit> {
        val file = File(context.filesDir, "for_you.json")
        // A list saved by the version before places (page 0, in order, when read).
        file.writeText(
            JSONObject().put("v", 2).put("at", System.currentTimeMillis()).put("gen", 3)
                .put("items", JSONArray().put(videoJson("videoAAAAAA", "UCaaaaaaaaaaaaaaaaaaaaaa")).put(videoJson("videoBBBBBB", "UCbbbbbbbbbbbbbbbbbbbbbb")))
                .toString()
        )
        RecLog(context, RecLog.HOME_FILE).clear()
        val repo = ForYouRepository(context)
        repo.load()
        val old = 1_000_000_000L
        file.setLastModified(old)
        repo.persist()
        assertEquals("nothing changed: not written", old, file.lastModified())

        // "Not interested" on the first, then the second is seen: its place is still 1.
        repo.remove("videoAAAAAA")
        file.setLastModified(old)
        repo.markSeen(listOf("videoBBBBBB"))
        repo.persist()
        assertTrue("written", file.lastModified() != old)
        val root = JSONObject(file.readText())
        assertEquals("videoBBBBBB", root.getJSONArray("seen").getString(0))
        assertEquals(1, root.getJSONObject("places").getJSONArray("videoBBBBBB").getInt(1))

        // An opening that changes nothing saved: not written again.
        file.setLastModified(old)
        repo.opened("videoCCCCCC", RecLog.SURFACE_HOME_CHIP)
        repo.persist()
        assertEquals(old, file.lastModified())

        repo.opened("videoBBBBBB", RecLog.SURFACE_HOME)
        val (shown, opened) = repo.readLog(0L)
        val s = shown.single()
        assertEquals(listOf(3, 0, 1), listOf(s.generation, s.page, s.position))
        assertEquals(RecLog.channelHash("UCbbbbbbbbbbbbbbbbbbbbbb"), s.channel)
        val o = opened.single { it.id == "videoBBBBBB" }
        assertEquals(listOf(3, 0, 1), listOf(o.generation, o.page, o.place))
        assertEquals(RecLog.SURFACE_HOME, o.surface)
        assertEquals(RecLog.SURFACE_HOME_CHIP, opened.single { it.id == "videoCCCCCC" }.surface)
        repo.clearLog()
        file.delete()
    }

    @Test
    fun `a pick played from the queue is logged against the list it was queued from`() = runBlocking<Unit> {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(
            JSONObject().put("v", 2).put("at", System.currentTimeMillis()).put("gen", 5)
                .put("items", JSONArray().put(videoJson("videoAAAAAA", "UCaaaaaaaaaaaaaaaaaaaaaa")).put(videoJson("videoBBBBBB", "UCbbbbbbbbbbbbbbbbbbbbbb")))
                .toString()
        )
        RecLog(context, RecLog.HOME_FILE).clear()
        val repo = ForYouRepository(context)
        repo.load()
        repo.markSeen(listOf("videoAAAAAA", "videoBBBBBB"))
        // Queued from For you: where it was then.
        assertEquals(Triple(5, 0, 1), repo.placeOf("videoBBBBBB"))
        assertEquals(null, repo.placeOf("notInTheList"))
        // Plays from the queue while list 5 is still the current one: logged with it, and it is
        // not counted as shown in the next list (no impression).
        repo.openedFromQueue("videoBBBBBB", RecLog.SURFACE_HOME, 5, 0, 1)
        repo.persist()
        fun seenIn() = JSONObject(file.readText()).getJSONArray("seen").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(listOf("videoAAAAAA"), seenIn())
        // A pick queued from an older list (4) plays now: logged against that list, and the
        // current list's bookkeeping is left alone.
        repo.openedFromQueue("videoAAAAAA", RecLog.SURFACE_HOME_CHIP, 4, 1, 7)
        repo.persist()
        assertEquals(listOf("videoAAAAAA"), seenIn())
        val (shown, opened) = repo.readLog(0L)
        assertEquals(listOf(5, 0, 1, "h"), opened.single { it.id == "videoBBBBBB" }.let { listOf(it.generation, it.page, it.place, it.surface) })
        assertEquals(listOf(4, 1, 7, "hc"), opened.single { it.id == "videoAAAAAA" }.let { listOf(it.generation, it.page, it.place, it.surface) })
        // The learner matches the first to its showing and does not credit list 5's showing of the second.
        val sB = shown.single { it.id == "videoBBBBBB" }
        val sA = shown.single { it.id == "videoAAAAAA" }
        val openings = RecRanker.Openings(opened, RecLog.SURFACE_HOME)
        assertEquals("videoBBBBBB", openings.match(sB.id, sB.at, sB.generation, sB.page)?.id)
        assertEquals(null, openings.match(sA.id, sA.at, sA.generation, sA.page))
        repo.clearLog()
        file.delete()
    }

    @Test
    fun `an opening from a chip matches the pick's showing on for you`() = runBlocking<Unit> {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(
            JSONObject().put("v", 2).put("at", System.currentTimeMillis()).put("gen", 5)
                .put("items", JSONArray().put(videoJson("videoAAAAAA", "UCaaaaaaaaaaaaaaaaaaaaaa")).put(videoJson("videoBBBBBB", "UCbbbbbbbbbbbbbbbbbbbbbb")))
                .toString()
        )
        RecLog(context, RecLog.HOME_FILE).clear()
        val repo = ForYouRepository(context)
        repo.load()
        // On screen in For you; an id that is not in the list is left out.
        repo.markSeen(listOf("uploadCCCCC", "videoBBBBBB"))
        repo.persist()
        val seen = JSONObject(file.readText()).getJSONArray("seen")
        assertEquals(listOf("videoBBBBBB"), (0 until seen.length()).map { seen.getString(it) })

        // Then opened from Recent or New to you (Home's chips report nothing as shown themselves).
        repo.opened("videoBBBBBB", RecLog.SURFACE_HOME_CHIP)
        val (shown, opened) = repo.readLog(0L)
        val s = shown.single()
        assertEquals("the list, page and place it has in For you", listOf(5, 0, 1), listOf(s.generation, s.page, s.position))
        val lines = File(context.filesDir, RecLog.HOME_FILE).readLines().filter { it.contains("\"t\":\"s\"") }
        assertEquals("no surface on shown lines", 0, lines.count { it.contains("\"sf\"") })
        val o = opened.single()
        assertEquals(listOf(5, 0, 1), listOf(o.generation, o.page, o.place))
        // The learner finds the chip's opening for that shown line.
        assertEquals(o, RecRanker.Openings(opened, RecLog.SURFACE_HOME).match(s.id, s.at, s.generation, s.page))
        repo.clearLog()
        file.delete()
    }

    @Test
    fun `a pick opened from home is not counted as shown again when home reports it once more`() = runBlocking<Unit> {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(
            JSONObject().put("v", 2).put("at", System.currentTimeMillis()).put("gen", 5)
                .put("items", JSONArray().put(videoJson("videoAAAAAA", "UCaaaaaaaaaaaaaaaaaaaaaa")).put(videoJson("videoBBBBBB", "UCbbbbbbbbbbbbbbbbbbbbbb")))
                .toString()
        )
        RecLog(context, RecLog.HOME_FILE).clear()
        val repo = ForYouRepository(context)
        repo.load()
        repo.markSeen(listOf("videoAAAAAA", "videoBBBBBB"))
        repo.opened("videoBBBBBB")
        // Home comes back from the video and reports what is on screen again.
        repo.markSeen(listOf("videoAAAAAA", "videoBBBBBB"))
        repo.persist()
        fun seenIn(f: File) = JSONObject(f.readText()).getJSONArray("seen").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals("no impression for the opened pick in the next list", listOf("videoAAAAAA"), seenIn(file))
        // Also after the app was restarted.
        val again = ForYouRepository(context)
        again.load()
        again.markSeen(listOf("videoBBBBBB"))
        again.persist()
        assertEquals(listOf("videoAAAAAA"), seenIn(file))
        // Still logged as shown once, and opened.
        val (shown, opened) = again.readLog(0L)
        assertEquals(listOf("videoAAAAAA", "videoBBBBBB"), shown.map { it.id }.sorted())
        assertEquals(listOf("videoBBBBBB"), opened.map { it.id })
        again.clearLog()
        file.delete()
    }

    @Test
    fun `a pick opened from a chip before for you showed it is not logged as shown afterwards`() = runBlocking<Unit> {
        val file = File(context.filesDir, "for_you.json")
        file.writeText(
            JSONObject().put("v", 2).put("at", System.currentTimeMillis()).put("gen", 5)
                .put("items", JSONArray().put(videoJson("videoAAAAAA", "UCaaaaaaaaaaaaaaaaaaaaaa")).put(videoJson("videoBBBBBB", "UCbbbbbbbbbbbbbbbbbbbbbb")))
                .toString()
        )
        RecLog(context, RecLog.HOME_FILE).clear()
        val repo = ForYouRepository(context)
        repo.load()
        // Opened from New to you (Home's chips report nothing as shown), then For you shows it.
        repo.opened("videoBBBBBB", RecLog.SURFACE_HOME_CHIP)
        repo.markSeen(listOf("videoAAAAAA", "videoBBBBBB"))
        repo.persist()
        fun seenIn(f: File) = JSONObject(f.readText()).getJSONArray("seen").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals("no impression for it", listOf("videoAAAAAA"), seenIn(file))
        // A shown line after the opening would never match it (openings count from the showing
        // on): the learner would take the opened video as passed over.
        val (shown, opened) = repo.readLog(0L)
        assertEquals("no shown line for it", listOf("videoAAAAAA"), shown.map { it.id })
        assertEquals(RecLog.SURFACE_HOME_CHIP, opened.single().surface)
        val later = System.currentTimeMillis() + 2 * day
        val outcomes = RecRanker.outcomes(shown, opened, RecRanker.Evidence(), later, RecLog.SURFACE_HOME)
        assertEquals(listOf("videoAAAAAA" to RecRanker.Outcome.IGNORED), outcomes.map { it.first.id to it.second })
        // Also after the app was restarted.
        val again = ForYouRepository(context)
        again.load()
        again.markSeen(listOf("videoBBBBBB"))
        again.persist()
        assertEquals(listOf("videoAAAAAA"), seenIn(file))
        assertEquals(listOf("videoAAAAAA"), again.readLog(0L).first.map { it.id })
        again.clearLog()
        file.delete()
    }

    @Test
    fun `a song opened from quick picks is not counted as shown again when the home reports it once more`() = runBlocking<Unit> {
        val file = File(context.filesDir, "music_for_you.json")
        fun song(id: String) = JSONObject().put("id", id).put("title", "S").put("artist", "Artist").put("channelId", "UCaaaaaaaaaaaaaaaaaaaaaa")
            .put("dur", 200).put("views", 10).put("pub", 0).put("short", false).put("src", "ARTIST")
        file.writeText(JSONObject().put("v", 1).put("at", System.currentTimeMillis()).put("gen", 7)
            .put("items", JSONArray().put(song("songAAAAAAA")).put(song("songBBBBBBB"))).toString())
        RecLog(context, RecLog.MUSIC_FILE).clear()
        val repo = MusicForYouRepository(context)
        repo.load()
        repo.markSeen(listOf("songAAAAAAA", "songBBBBBBB"))
        repo.opened("songBBBBBBB")
        repo.markSeen(listOf("songAAAAAAA", "songBBBBBBB"))
        repo.persist()
        val seen = JSONObject(file.readText()).getJSONArray("seen")
        assertEquals(listOf("songAAAAAAA"), (0 until seen.length()).map { seen.getString(it) })
        repo.clearLog()
        file.delete()
    }

    @Test
    fun `two saves at once never leave the older snapshot written`() {
        val dir = File(context.filesDir, "saved_test").also { it.deleteRecursively(); it.mkdirs() }
        val saved = SavedFile(dir, "list.json")
        assertNull("nothing changed", saved.begin())
        saved.read("""{"v":0}""")
        // An unchanged text is not written again.
        saved.changed()
        assertTrue(!saved.write(saved.begin()!!, """{"v":0}""") && !saved.file.exists() && !saved.dirty)

        // Save A takes its snapshot, a change comes, save B takes a newer one and writes first:
        // A's older snapshot must not overwrite it, and nothing is left unwritten.
        saved.changed()
        val a = saved.begin()!!
        saved.changed()
        val b = saved.begin()!!
        assertTrue(saved.write(b, """{"v":2}"""))
        assertTrue(!saved.write(a, """{"v":1}"""))
        assertEquals("""{"v":2}""", saved.file.readText())
        assertTrue(!saved.dirty)

        // A writes first, then the change after its snapshot is still to be written.
        saved.changed()
        val c = saved.begin()!!
        saved.changed()
        assertTrue(saved.write(c, """{"v":3}"""))
        assertTrue(saved.dirty)
        assertTrue(saved.write(saved.begin()!!, """{"v":4}"""))
        assertEquals("""{"v":4}""", saved.file.readText())
        assertNull(saved.begin())

        // A write that fails leaves it changed (the next save tries again).
        val broken = SavedFile(File(dir, "missing/dir"), "list.json")
        broken.changed()
        val d = broken.begin()!!
        assertTrue(runCatching { broken.write(d, "{}") }.isFailure)
        assertTrue(broken.dirty)
        // The hash is 64-bit FNV-1a: texts of the same length and String hash differ.
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertTrue(SavedFile.textHash("Aa") != SavedFile.textHash("BB"))
        dir.deleteRecursively()
    }

    @Test
    fun `quick picks log the shelf a song was tapped on`() = runBlocking<Unit> {
        val file = File(context.filesDir, "music_for_you.json")
        val song = JSONObject().put("id", "songAAAAAAA").put("title", "S").put("artist", "Artist - Topic").put("channelId", "UCaaaaaaaaaaaaaaaaaaaaaa")
            .put("dur", 200).put("views", 10).put("pub", 0).put("short", false).put("src", "ARTIST")
        file.writeText(JSONObject().put("v", 1).put("at", System.currentTimeMillis()).put("gen", 7).put("items", JSONArray().put(song)).toString())
        RecLog(context, RecLog.MUSIC_FILE).clear()
        val repo = MusicForYouRepository(context)
        repo.load()
        repo.markSeen(listOf("songAAAAAAA"))
        repo.opened("songAAAAAAA", RecLog.SURFACE_NEW_RELEASES)
        repo.opened("songAAAAAAA", RecLog.SURFACE_QUICK_PICKS)
        repo.opened("notInList1", RecLog.SURFACE_FORGOTTEN)
        val (shown, opened) = repo.readLog(0L)
        assertEquals(RecLog.channelHash("artist"), shown.single().channel)
        assertEquals(listOf(RecLog.SURFACE_NEW_RELEASES, RecLog.SURFACE_QUICK_PICKS), opened.map { it.surface })
        assertTrue(opened.all { it.generation == 7 && it.page == 0 && it.place == 0 })
        repo.clearLog()
        file.delete()
    }

    // ---- E5 ------------------------------------------------------------------------------------

    /**
     * A log as weeks of use leave it: lists and pages, older lines, openings of every kind.
     * Openings are written as [RecLog.opened] writes them, but here, in order (it writes them on
     * a thread of its own).
     */
    private fun writeFixture(log: RecLog, name: String, rows: Int, now: Long, random: Random): RecRanker.Evidence {
        val keys = listOf("sub", "rel", "chup", "nb", "srch", "fresh", "pop", "chan", "imp", "new", "age", "score", "art", "sim", "next", "artist")
        val plays = ArrayList<RecRanker.Play>()
        val rejected = HashMap<String, List<Long>>()
        val liked = HashMap<String, Long>()
        val file = File(context.filesDir, name)
        for (i in 0 until rows) {
            val id = "v%010d".format(random.nextInt(rows / 2))
            val at = now - 80 * day + i * (79 * day / rows)
            val f = HashMap<String, Double>()
            for (k in keys) if (random.nextInt(3) > 0) f[k] = when (k) {
                "imp" -> random.nextInt(4).toDouble()
                "new", "next" -> random.nextInt(2).toDouble()
                "age" -> if (random.nextInt(10) == 0) -1.0 else random.nextDouble() * 60
                else -> random.nextDouble() * 3 - 0.5
            }
            val g = i / 300
            if (i % 7 == 0) {
                // A line from before pages and channel hashes ("p" is the place).
                log.flush()
                val o = JSONObject().put("t", "s").put("id", id).put("at", at).put("g", g).put("p", i % 200)
                    .put("f", JSONObject(f.mapValues { Math.round(it.value * 1000) / 1000.0 } as Map<*, *>))
                file.appendText(o.toString() + "\n")
            } else {
                log.shown(id, at, g, i % 200, f, page = (i / 100) % 3, channelKey = "UCchannel${random.nextInt(40)}")
            }
            fun openingLine(o: JSONObject) {
                log.flush()
                file.appendText(o.toString() + "\n")
            }
            when (random.nextInt(12)) {
                0 -> {
                    val sf = if (random.nextInt(4) == 0) RecLog.SURFACE_HOME_CHIP else RecLog.SURFACE_HOME
                    val openAt = at + random.nextInt(60) * 60_000L
                    openingLine(JSONObject().put("t", "o").put("id", id).put("at", openAt).put("g", g).put("pg", (i / 100) % 3).put("p0", i % 200).put("sf", sf))
                    val sec = listOf(0, 5, 20, 45, 200, 400, 900)[random.nextInt(7)]
                    if (sec > 0) plays += RecRanker.Play(id, openAt + 5_000L, sec, 600, if (random.nextInt(5) == 0) RecRanker.INTERRUPTED else 0)
                }
                // An opening from before lists were logged.
                1 -> openingLine(JSONObject().put("t", "o").put("id", id).put("at", at + 30 * 60_000L))
                2 -> rejected[id] = listOf(at + random.nextInt(48) * hour)
                3 -> liked[id] = at + random.nextInt(48) * hour
            }
        }
        log.flush()
        val hidden = mapOf(RecLog.channelHash("UCchannel3") to listOf(now - 40 * day))
        val heard = mapOf("v%010d".format(1) to listOf(RecRanker.Heard(300, 600, now - 50 * day)))
        return RecRanker.Evidence(plays, rejected, hidden, liked, heard)
    }

    @Test
    fun `the compact read fits exactly what the map read fits`() {
        val now = System.currentTimeMillis()
        for (r in listOf(RecRanker.home(), RecRanker.music())) {
            val name = "rec_compact_test.jsonl"
            val log = RecLog(context, name).also { it.clear() }
            val evidence = writeFixture(log, name, 3_000, now, Random(11))
            val since = now - RecLog.KEEP_DAYS * day
            // As the learner read it before: a map per line, then rows.
            val (shown, opened) = log.read(since)
            val before = r.fit(r.rows(RecRanker.outcomes(shown, opened, evidence, now, RecLog.SURFACE_HOME)), now)!!
            // Straight into numbers.
            val (rows, opened2) = log.readCompact(since, r)
            val outcomes = RecRanker.outcomes(rows, RecRanker.Openings(opened2, RecLog.SURFACE_HOME), evidence, now)
            val after = r.fit(r.design(rows, outcomes), now)!!
            assertEquals(shown.size, rows.size)
            assertEquals(opened, opened2)
            for (i in shown.indices) {
                assertEquals(shown[i].id, rows.ids[i])
                assertEquals(shown[i].page, rows.page[i])
                assertEquals(shown[i].channel, rows.channel[i])
                assertArrayEquals(r.vector(shown[i].features, shown[i].position), rows.x.copyOfRange(i * rows.width, (i + 1) * rows.width), 0.0)
            }
            assertTrue(before.rows > 1000)
            assertEquals(before.rows, after.rows)
            assertEquals(before.positives, after.positives)
            assertArrayEquals(before.theta, after.theta, 0.0)
            assertArrayEquals(before.chol, after.chol, 0.0)
            log.clear()
        }
    }

    @Test
    fun `channel hashes are written with 16 hex digits and older shorter ones still read`() {
        // A channel key whose hash starts with a zero digit (toHexString used to drop it).
        val key = (0 until 10_000).asSequence().map { "UCleadingzero$it" }.first { RecLog.channelHash(it) ushr 60 == 0L }
        val hash = RecLog.channelHash(key)
        assertEquals(16, RecLog.hashText(hash).length)
        assertTrue(RecLog.hashText(hash).startsWith("0"))
        assertEquals("0000000000000001", RecLog.hashText(1L))
        assertEquals("ffffffffffffffff", RecLog.hashText(-1L))

        val name = "rec_hash_test.jsonl"
        val log = RecLog(context, name).also { it.clear() }
        log.shown("videoAAAAAA", 100L, 1, 0, mapOf("rel" to 1.0), channelKey = key)
        log.flush()
        val written = JSONObject(File(context.filesDir, name).readLines().single()).getString("ch")
        assertEquals(RecLog.hashText(hash), written)
        // A line from before, with the leading zeros dropped, reads as the same hash.
        File(context.filesDir, name).appendText(
            """{"t":"s","id":"videoBBBBBB","at":101,"g":1,"pg":0,"p0":1,"ch":"${java.lang.Long.toHexString(hash)}","f":{"rel":1}}""" + "\n"
        )
        val (shown, _) = log.read(0L)
        assertEquals(listOf(hash, hash), shown.map { it.channel })
        val (rows, _) = log.readCompact(0L, RecRanker.home())
        assertEquals(listOf(hash, hash), rows.channel.toList())
        log.clear()
    }

    @Test
    fun `the compact reader reads odd lines as the map reader does and skips damaged ones`() {
        val name = "rec_odd_test.jsonl"
        val log = RecLog(context, name).also { it.clear() }
        val lines = listOf(
            """{"t":"s","id":"v1","at":100,"g":2,"pg":1,"p0":7,"ch":"af63dc4c8601ec8c","f":{"rel":1.234,"pop":0.2,"age":3.5,"imp":2,"new":1}}""",
            // Whitespace, escapes, numbers in every form, values that are not numbers, unknown fields.
            """ { "t" : "s" , "id" : "v\u0032x" , "at" : 101 , "g" : 2 , "p" : 3 , "x" : {"a":[1,2,{"b":null}],"c":"}"} , "f" : { "re\u006c" : "1.5" , "pop" : 1.0E-4 , "chan" : -0.0 , "sub" : -0 , "nb" : true , "srch" : null , "fresh" : 12345678901234567890 , "imp" : 0.30000000000000004 , "age" : -1 , "zz" : [1] } } """,
            // A later "f" replaces the first; an unknown type; a damaged and a glued line.
            """{"t":"s","id":"v3","at":102,"g":2,"f":{"rel":9},"f":{"pop":0.125}}""",
            """{"t":"x","id":"v4","at":103}""",
            """{"t":"s","id":"v5","at":104,"g":2,"f":{"rel":1.2""",
            """{"t":"s","id":"v6","at":105,"g":2,"f":{"rel":1.2{"t":"s","id":"v7","at":106,"g":2,"f":{}}""",
            """{"t":"o","id":"v1","at":110,"g":2,"pg":1,"p0":7,"sf":"h"}""",
            """{"t":"o","id":"v2x","at":111}""",
            ""
        )
        File(context.filesDir, name).writeText(lines.joinToString("\n", postfix = "\n"))
        for (r in listOf(RecRanker.home(), RecRanker.music())) {
            val (shown, opened) = log.read(0L)
            val (rows, opened2) = log.readCompact(0L, r)
            assertEquals(listOf("v1", "v2x", "v3"), shown.map { it.id })
            assertEquals(shown.map { it.id }, rows.ids.toList())
            assertEquals(opened, opened2)
            for (i in shown.indices) {
                assertEquals(shown[i].at, rows.at[i])
                assertEquals(shown[i].generation, rows.generation[i])
                assertEquals(shown[i].page, rows.page[i])
                assertEquals(shown[i].position, rows.position[i])
                assertEquals(shown[i].channel, rows.channel[i])
                val expected = r.vector(shown[i].features, shown[i].position)
                val got = rows.x.copyOfRange(i * rows.width, (i + 1) * rows.width)
                for (k in expected.indices) assertEquals("${shown[i].id} $k", java.lang.Double.doubleToRawLongBits(expected[k]), java.lang.Double.doubleToRawLongBits(got[k]))
            }
        }
        log.clear()
    }

    /**
     * The refit's time and memory before and after E5 on 15,000 rows (desktop JVM). Run by hand:
     * `REC_MEASURE=1 ./gradlew --no-daemon testDebugUnitTest --tests '*RecHousekeepingTest.measure*'`.
     */
    @Test
    fun `measure the refit on 15000 rows`() {
        org.junit.Assume.assumeTrue(System.getenv("REC_MEASURE") == "1")
        val now = System.currentTimeMillis()
        val r = RecRanker.home()
        val name = "rec_measure.jsonl"
        val log = RecLog(context, name).also { it.clear() }
        val evidence = writeFixture(log, name, 15_000, now, Random(5))
        val since = now - RecLog.KEEP_DAYS * day
        val file = File(context.filesDir, name)
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val runtime = Runtime.getRuntime()
        fun used(): Long {
            repeat(4) { System.gc(); Thread.sleep(50) }
            return runtime.totalMemory() - runtime.freeMemory()
        }
        fun mapRead(): Any {
            val (shown, opened) = log.read(since)
            val rows = r.rows(RecRanker.outcomes(shown, opened, evidence, now, RecLog.SURFACE_HOME))
            return Triple(shown, opened, rows)
        }
        fun compactRead(): Any {
            val (rows, opened) = log.readCompact(since, r)
            val out = RecRanker.outcomes(rows, RecRanker.Openings(opened, RecLog.SURFACE_HOME), evidence, now)
            return Triple(rows, opened, r.design(rows, out))
        }
        val lines = StringBuilder("file ${file.length()} bytes, ${file.readLines().size} lines\n")
        for ((label, read) in listOf("map (before E5)" to ::mapRead, "compact (E5)" to ::compactRead)) {
            repeat(3) { read() }   // warm up
            val base = used()
            val held = read()
            val retained = used() - base
            java.lang.ref.Reference.reachabilityFence(held)
            val times = ArrayList<Long>()
            var allocated = 0L
            repeat(7) {
                val a0 = bean.getThreadAllocatedBytes(Thread.currentThread().id)
                val t0 = System.nanoTime()
                read()
                times += (System.nanoTime() - t0) / 1_000
                allocated = bean.getThreadAllocatedBytes(Thread.currentThread().id) - a0
            }
            times.sort()
            lines.append("$label: read+label+rows median ${times[3] / 1000.0} ms (min ${times[0] / 1000.0}), held during the fit ${retained / 1024} KB, allocated ${allocated / 1024} KB\n")
        }
        // Newton: the old 12 fixed steps against the early stop (the same rows).
        val (rows, opened) = log.readCompact(since, r)
        val d = r.design(rows, RecRanker.outcomes(rows, RecRanker.Openings(opened, RecLog.SURFACE_HOME), evidence, now))
        for ((label, fit) in listOf<Pair<String, () -> RecRanker.Model?>>(
            "fit, 12 steps (before L4)" to { r.fit(d, now, maxIterations = 12, tolerance = 0.0) },
            "fit, early stop (L4)" to { r.fit(d, now) }
        )) {
            repeat(3) { fit() }
            val times = (1..7).map { val t0 = System.nanoTime(); fit(); (System.nanoTime() - t0) / 1_000 }.sorted()
            lines.append("$label: median ${times[3] / 1000.0} ms, ${fit()!!.iterations} steps, ${d.n} rows\n")
        }
        println("REC_MEASURE\n$lines")
        File(System.getProperty("java.io.tmpdir"), "rec_measure.txt").writeText(lines.toString())
        log.clear()
    }
}
