package com.example.recommend

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The local log of shown titles (step 0 of the AI plan): kept out of Android's backups, written
 * in batches with the [RecLog], bounded, cleared with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecTitleLogTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = System.currentTimeMillis()
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RecLog(context, "rec_test.jsonl").clear()
    }

    private fun titleFile() = File(context.noBackupFilesDir, "rec_test_titles.jsonl")

    @Test
    fun `titles of shown picks are kept apart, out of backups, and written only on flush`() {
        val log = RecLog(context, "rec_test.jsonl")
        log.shown("relatedVid1", now, 3, 0, mapOf("rel" to 2.0), "First video", "Chan One")
        log.shown("relatedVid2", now + 1, 3, 1, emptyMap(), "Second", "Chan Two")
        // Batched: nothing on disk before a flush.
        assertFalse(titleFile().exists())
        log.flush()
        assertTrue(titleFile().exists())
        assertEquals(context.noBackupFilesDir, titleFile().parentFile)
        // The backed-up log itself has no titles.
        val logText = File(context.filesDir, "rec_test.jsonl").readText()
        assertFalse(logText.contains("First video"))
        assertFalse(logText.contains("Chan One"))
        assertFalse(File(context.filesDir, "rec_test_titles.jsonl").exists())

        val titles = RecLog(context, "rec_test.jsonl").titles.read()
        assertEquals(setOf("relatedVid1", "relatedVid2"), titles.keys)
        assertEquals("First video", titles.getValue("relatedVid1").title)
        assertEquals("Chan One", titles.getValue("relatedVid1").channel)
        assertEquals(now + 1, titles.getValue("relatedVid2").at)
        // The rest of the log is as before.
        val (shown, _) = RecLog(context, "rec_test.jsonl").read()
        assertEquals(listOf("relatedVid1", "relatedVid2"), shown.map { it.id })
    }

    @Test
    fun `clearing the log with the history clears the titles`() {
        val log = RecLog(context, "rec_test.jsonl")
        log.shown("relatedVid1", now, 1, 0, emptyMap(), "A title", "A channel")
        log.flush()
        log.shown("relatedVid2", now, 1, 1, emptyMap(), "Not yet written", "B channel")
        log.clear()
        assertFalse(titleFile().exists())
        log.flush()
        assertTrue(RecLog(context, "rec_test.jsonl").titles.read().isEmpty())
    }

    @Test
    fun `history cleared on another device clears what was logged before it`() {
        val log = RecLog(context, "rec_test.jsonl")
        log.shown("relatedVid1", now - 2 * day, 1, 0, emptyMap(), "Old title", "Old channel")
        log.opened("relatedVid1", now - 2 * day + 1)
        log.shown("relatedVid2", now, 2, 0, emptyMap(), "New title", "New channel")
        log.flush()
        log.shown("relatedVid3", now - day, 2, 1, emptyMap(), "Not yet written", "C")
        log.clearBefore(now - day / 2)
        val (shown, opened) = RecLog(context, "rec_test.jsonl").read()
        assertEquals(listOf("relatedVid2"), shown.map { it.id })
        assertTrue(opened.isEmpty())
        assertEquals(setOf("relatedVid2"), RecLog(context, "rec_test.jsonl").titles.read().keys)
        // Home's topics too.
        val topics = HomeTopics(context)
        topics.clear()
        topics.record(TopicVideo("oldVideo01", "UCa", "A", "Music", emptyList(), now - 2 * day))
        topics.record(TopicVideo("newVideo01", "UCb", "B", "Music", emptyList(), now))
        topics.removeBefore(now - day / 2)
        assertEquals(listOf("newVideo01"), HomeTopics(context).all().map { it.videoId })
        topics.clear()
    }

    @Test
    fun `a pick without a title or channel is not logged, long text is cut`() {
        val titles = RecTitleLog(context, "rec_test_titles.jsonl")
        titles.shown("relatedVid1", now, "", "")
        titles.shown("relatedVid2", now, "x".repeat(500), "Chan")
        titles.flush()
        val read = titles.read()
        assertEquals(setOf("relatedVid2"), read.keys)
        assertEquals(200, read.getValue("relatedVid2").title.length)
    }

    @Test
    fun `the newest line of each video is read`() {
        val titles = RecTitleLog(context, "rec_test_titles.jsonl")
        titles.shown("relatedVid1", now - day, "Old title", "Chan")
        titles.shown("relatedVid1", now, "New title", "Chan")
        titles.flush()
        assertEquals("New title", titles.read().getValue("relatedVid1").title)
        assertEquals(2, titleFile().readLines().size)
    }

    @Test
    fun `compacting keeps the newest line of each video, within 90 days and the limit`() {
        fun line(id: String, at: Long, title: String = "T $id") =
            JSONObject().put("id", id).put("at", at).put("ti", title).put("ch", "C").toString()
        val lines = listOf(
            line("old", now - 91 * day),
            line("a", now - 10 * day, "a first"),
            line("b", now - 5 * day),
            "not json",
            line("a", now - day, "a again"),
            line("c", now)
        )
        val kept = RecTitleLog.compact(lines, now)
        assertEquals(listOf("b", "a", "c"), kept.map { JSONObject(it).getString("id") })
        assertEquals("a again", JSONObject(kept[1]).getString("ti"))
        // At most [max] videos: the most recently shown.
        assertEquals(listOf("a", "c"), RecTitleLog.compact(lines, now, max = 2).map { JSONObject(it).getString("id") })
    }

    @Test
    fun `the file drops titles older than 90 days once a day`() {
        val f = titleFile()
        f.parentFile?.mkdirs()
        val old = JSONObject().put("id", "oldVideo001").put("at", now - 92 * day).put("ti", "Old").put("ch", "C").toString()
        f.writeText(old + "\n")
        val titles = RecTitleLog(context, "rec_test_titles.jsonl")
        titles.shown("newVideo001", now, "New", "C")
        titles.flush(now)
        assertEquals(setOf("newVideo001"), titles.read().keys)
        assertEquals(1, f.readLines().size)
    }

    @Test
    fun `the title log's file goes with the log's name`() {
        assertEquals("rec_home_titles.jsonl", RecTitleLog.fileFor(RecLog.HOME_FILE))
        assertEquals("rec_music_titles.jsonl", RecTitleLog.fileFor(RecLog.MUSIC_FILE))
    }
}
