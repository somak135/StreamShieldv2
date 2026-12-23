package com.example.recommend

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * The title and channel (or artist) name of each pick a list showed, kept on this phone so that
 * later signals that read titles (a word match, an on-phone model) can be tested on weeks of past
 * outcomes (the [RecLog] it belongs to) on the day they are built. Nothing reads it yet.
 *
 * Privacy: the file is in [Context.getNoBackupFilesDir], which Android's Auto Backup and device
 * transfer leave out (the rest of the app's files are uploaded to the user's Google account), it
 * is not in the app's own backup file, it is cleared with the watch history (with its [RecLog]),
 * and titles are never written to logcat.
 *
 * One JSON line per pick (id, when last shown, title, channel), kept in memory and appended in
 * batches with the [RecLog] ([flush]), never one write per pick. The file is rewritten with the
 * newest line of each video, none older than [KEEP_DAYS] days (as the [RecLog]) and at most
 * [MAX_ENTRIES] videos, once its oldest line is a day past that age or it has grown by
 * [GROWTH_BYTES] since it was last rewritten.
 */
class RecTitleLog(private val context: Context, private val name: String) {

    data class Entry(val id: String, val at: Long, val title: String, val channel: String)

    private val file: File get() = File(context.noBackupFilesDir, name)

    /** Lines not yet written, with when each pick was shown. */
    private val pending = ArrayList<Pair<Long, String>>()

    // Guarded by LOCK.
    /** When the file's oldest line was shown ([UNKNOWN]: not read yet; [Long.MAX_VALUE]: empty). */
    private var oldestAt = UNKNOWN
    /** The file's size when it was last rewritten, or first looked at. */
    private var baseSize = UNKNOWN

    /** A pick on screen for the first time in a list: its title and channel (or artist) name. */
    @Synchronized
    fun shown(id: String, at: Long, title: String, channel: String) {
        if (id.isBlank() || (title.isBlank() && channel.isBlank())) return
        val line = JSONObject().put("id", id).put("at", at).put("ti", title.take(MAX_TEXT)).put("ch", channel.take(MAX_TEXT))
        pending.add(at to line.toString())
    }

    /** Appends what was kept in memory, and tidies the file when it is due (IO thread). */
    fun flush(now: Long = System.currentTimeMillis()) {
        val lines: List<Pair<Long, String>>
        synchronized(this) {
            if (pending.isEmpty()) return
            lines = ArrayList(pending)
            pending.clear()
        }
        synchronized(LOCK) {
            try {
                val f = file
                if (baseSize == UNKNOWN) baseSize = if (f.exists()) f.length() else 0L
                if (oldestAt == UNKNOWN) oldestAt = oldestIn(f)
                f.parentFile?.mkdirs()
                f.appendText(lines.joinToString("\n", postfix = "\n") { it.second })
                oldestAt = minOf(oldestAt, lines.minOf { it.first })
                if (oldestAt < now - (KEEP_DAYS + 1) * DAY_MS || f.length() - baseSize > GROWTH_BYTES) rewrite(f, now)
            } catch (_: Exception) {
                // Best effort: a few missing titles only mean a little less to test on later.
            }
        }
    }

    /** The newest entry of each video (IO thread). */
    fun read(): Map<String, Entry> {
        flush()
        val out = HashMap<String, Entry>()
        synchronized(LOCK) {
            val f = file
            if (!f.exists()) return out
            try {
                f.forEachLine { line ->
                    val e = parse(line) ?: return@forEachLine
                    if ((out[e.id]?.at ?: Long.MIN_VALUE) <= e.at) out[e.id] = e
                }
            } catch (_: Exception) {
            }
        }
        return out
    }

    fun clear() {
        synchronized(this) { pending.clear() }
        synchronized(LOCK) {
            file.delete()
            oldestAt = UNKNOWN
            baseSize = UNKNOWN
        }
    }

    /** Forgets the picks shown before [time] (ms): another device cleared the history then (IO thread). */
    fun clearBefore(time: Long) {
        flush()
        synchronized(LOCK) {
            try {
                val f = file
                if (!f.exists()) return
                val kept = f.readLines().filter { line -> parse(line)?.let { it.at >= time } == true }
                val tmp = File(context.noBackupFilesDir, "$name.tmp")
                tmp.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"))
                if (!tmp.renameTo(f)) {
                    f.writeText(tmp.readText())
                    tmp.delete()
                }
                baseSize = f.length()
                oldestAt = kept.firstNotNullOfOrNull { parse(it)?.at } ?: Long.MAX_VALUE
            } catch (_: Exception) {
            }
        }
    }

    private fun rewrite(f: File, now: Long) {
        val kept = compact(f.readLines(), now)
        val tmp = File(context.noBackupFilesDir, "$name.tmp")
        tmp.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText())
            tmp.delete()
        }
        baseSize = f.length()
        oldestAt = kept.firstOrNull()?.let { parse(it)?.at } ?: Long.MAX_VALUE
    }

    /** When the first (oldest) line of [f] was shown; [Long.MAX_VALUE] if there is none. */
    private fun oldestIn(f: File): Long {
        if (!f.exists()) return Long.MAX_VALUE
        return f.bufferedReader().use { r ->
            generateSequence { r.readLine() }.firstNotNullOfOrNull { parse(it) }?.at ?: Long.MAX_VALUE
        }
    }

    companion object {
        /** As long as the [RecLog] keeps what was shown, so every logged pick has its title. */
        const val KEEP_DAYS = RecLog.KEEP_DAYS
        const val MAX_ENTRIES = 20_000
        const val GROWTH_BYTES = 1_000_000L
        /** YouTube's titles and channel names are at most 100 characters. */
        private const val MAX_TEXT = 200
        private const val UNKNOWN = -1L
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val LOCK = Any()

        /** The title log that goes with the [RecLog] file [logName] (rec_home.jsonl -> rec_home_titles.jsonl). */
        fun fileFor(logName: String): String = logName.removeSuffix(".jsonl") + "_titles.jsonl"

        /**
         * The lines to keep: the newest of each video, none shown more than [KEEP_DAYS] days
         * before [now], at most [max] videos (the most recently shown), oldest first.
         */
        fun compact(lines: List<String>, now: Long, max: Int = MAX_ENTRIES): List<String> {
            val cutoff = now - KEEP_DAYS * DAY_MS
            val newest = HashMap<String, Pair<Long, String>>()
            for (line in lines) {
                val e = parse(line) ?: continue
                if (e.at < cutoff) continue
                if ((newest[e.id]?.first ?: Long.MIN_VALUE) <= e.at) newest[e.id] = e.at to line
            }
            return newest.values.sortedBy { it.first }.takeLast(max).map { it.second }
        }

        private fun parse(line: String): Entry? = try {
            val o = JSONObject(line)
            val id = o.optString("id")
            if (id.isBlank()) null else Entry(id, o.optLong("at"), o.optString("ti"), o.optString("ch"))
        } catch (_: Exception) {
            null
        }
    }
}
