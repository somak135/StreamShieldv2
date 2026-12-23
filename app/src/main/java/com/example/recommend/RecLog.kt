package com.example.recommend

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * What a recommendation list showed and what was opened from it, kept on the phone for the
 * learned ranking ([RecRanker]) and the numbers in Settings. One line per event (JSON) in a file
 * of its own per list (Home, Music); events are kept in memory and appended in batches
 * ([flush], from the repositories' saves), never one write per event. Older than
 * [KEEP_DAYS] days is dropped when the file grows past [MAX_BYTES]. Cleared with the history.
 *
 * - shown: a video or song was on screen for the first time in a list (generation), with its
 *   place and the numbers the ranking used for it ([features]);
 * - opened: it was opened from the list.
 * How long it was then watched comes from the play log (play_events). The titles and channel
 * names of what was shown go to a file of their own that stays out of Android's backups
 * ([titles], [RecTitleLog]); it is written and cleared with this one.
 */
class RecLog(private val context: Context, private val name: String) {

    data class Shown(val id: String, val at: Long, val generation: Int, val position: Int, val features: Map<String, Double>)
    data class Opened(val id: String, val at: Long)

    private val file: File get() = File(context.filesDir, name)
    private val pending = ArrayList<String>()

    /** The titles and channel names of what was shown (no-backup storage). */
    val titles = RecTitleLog(context, RecTitleLog.fileFor(name))

    /**
     * A pick on screen for the first time in a list; its [title] and [channel] (or artist) name go
     * to [titles] only.
     */
    @Synchronized
    fun shown(id: String, at: Long, generation: Int, position: Int, features: Map<String, Double>, title: String = "", channel: String = "") {
        val f = JSONObject()
        features.forEach { (k, v) -> if (v.isFinite()) f.put(k, Math.round(v * 1000) / 1000.0) }
        pending.add(
            JSONObject().put("t", "s").put("id", id).put("at", at).put("g", generation).put("p", position).put("f", f).toString()
        )
        titles.shown(id, at, title, channel)
    }

    /** An opening is rare and worth keeping: written at once (on a background thread). */
    fun opened(id: String, at: Long) {
        synchronized(this) { pending.add(JSONObject().put("t", "o").put("id", id).put("at", at).toString()) }
        WRITER.execute { flush() }
    }

    /** Appends what was kept in memory, titles too (IO thread). */
    fun flush() {
        titles.flush()
        val lines: List<String>
        synchronized(this) {
            if (pending.isEmpty()) return
            lines = ArrayList(pending)
            pending.clear()
        }
        synchronized(LOCK) {
            try {
                file.appendText(lines.joinToString("\n", postfix = "\n"))
                if (file.length() > MAX_BYTES) prune(System.currentTimeMillis())
            } catch (_: Exception) {
                // Best effort: losing a few events only means a little less to learn from.
            }
        }
    }

    /** Events since [since] (ms), oldest first (IO thread). */
    fun read(since: Long = 0L): Pair<List<Shown>, List<Opened>> {
        flush()
        val shown = ArrayList<Shown>()
        val opened = ArrayList<Opened>()
        synchronized(LOCK) {
            if (!file.exists()) return shown to opened
            try {
                file.forEachLine { line ->
                    val o = try {
                        JSONObject(line)
                    } catch (_: Exception) {
                        return@forEachLine
                    }
                    val at = o.optLong("at")
                    if (at < since) return@forEachLine
                    when (o.optString("t")) {
                        "s" -> {
                            val f = o.optJSONObject("f")
                            val features = HashMap<String, Double>()
                            f?.keys()?.forEach { k -> features[k] = f.optDouble(k) }
                            shown.add(Shown(o.optString("id"), at, o.optInt("g"), o.optInt("p"), features))
                        }
                        "o" -> opened.add(Opened(o.optString("id"), at))
                    }
                }
            } catch (_: Exception) {
            }
        }
        return shown to opened
    }

    /** Forgets everything (with the watch history), the titles too. */
    fun clear() {
        synchronized(this) { pending.clear() }
        synchronized(LOCK) { file.delete() }
        titles.clear()
    }

    /** Forgets what happened before [time] (ms): another device cleared the history then; the titles too (IO thread). */
    fun clearBefore(time: Long) {
        flush()
        synchronized(LOCK) {
            try {
                if (file.exists()) keepSince(time)
            } catch (_: Exception) {
            }
        }
        titles.clearBefore(time)
    }

    private fun prune(now: Long) = keepSince(now - KEEP_DAYS * DAY_MS)

    /** Rewrites the file with the events at or after [cutoff] (at most [MAX_LINES]); under [LOCK]. */
    private fun keepSince(cutoff: Long) {
        val kept = file.readLines().filter { line ->
            try {
                JSONObject(line).optLong("at") >= cutoff
            } catch (_: Exception) {
                false
            }
        }.takeLast(MAX_LINES)
        val tmp = File(context.filesDir, "$name.tmp")
        tmp.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    companion object {
        const val HOME_FILE = "rec_home.jsonl"
        const val MUSIC_FILE = "rec_music.jsonl"
        const val KEEP_DAYS = 90L
        private const val MAX_BYTES = 3_000_000L
        private const val MAX_LINES = 20_000
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val LOCK = Any()
        private val WRITER = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
}
