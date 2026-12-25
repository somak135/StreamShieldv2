package com.example.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lyrics kept on the phone, one small JSON file per song (`<videoId>.json`, 3-8 KB), in
 * `noBackupFilesDir/lyrics`: lyrics can be fetched again and are other people's text, so they stay
 * out of Android's backups, the app's backup file and sync. Not cleared with the watch history
 * (lyrics are not history).
 *  - At most [cap] songs ([CAP], about 3 MB); past that the least recently read go first (a read
 *    touches the file's time).
 *  - "No lyrics" is remembered too, and looked up again after [MISS_RECHECK_MS] (LRCLIB gains
 *    records).
 *  - Downloaded songs' lyrics are in [keptDir] (`lyrics/kept`): never evicted, deleted with the
 *    download ([dropKept]), and read before the cache, so a downloaded song shows its lyrics
 *    without a connection.
 */
class LyricsCache(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val cap: Int = CAP
) {
    private val keptDir: File get() = File(dir, KEPT)

    /** What the phone knows about a song: its lyrics, or that nobody had any ([at]: when). */
    sealed interface Entry {
        data class Hit(val lyrics: Lyrics) : Entry
        data class Miss(val at: Long) : Entry
    }

    /** The song's saved lyrics or a recent miss; null when not known (or the miss is old). */
    @Synchronized
    fun read(videoId: String): Entry? {
        if (!VIDEO_ID.matches(videoId)) return null
        File(keptDir, "$videoId.json").takeIf { it.isFile }?.let { file ->
            decode(file)?.let { return it }
        }
        val file = File(dir, "$videoId.json")
        if (!file.isFile) return null
        val entry = decode(file) ?: run { file.delete(); return null }
        if (entry is Entry.Miss && now() - entry.at >= MISS_RECHECK_MS) return null
        // Least recently read go first when the cache is full.
        file.setLastModified(now())
        return entry
    }

    /** Saved lyrics only (a miss or nothing: null). */
    fun lyrics(videoId: String): Lyrics? = (read(videoId) as? Entry.Hit)?.lyrics

    @Synchronized
    fun write(videoId: String, lyrics: Lyrics) {
        if (!VIDEO_ID.matches(videoId)) return
        writeFile(File(dir, "$videoId.json"), encode(lyrics))
        trim()
    }

    @Synchronized
    fun writeMiss(videoId: String) {
        if (!VIDEO_ID.matches(videoId)) return
        writeFile(File(dir, "$videoId.json"), JSONObject().put("v", 1).put("at", now()).put("none", true).toString())
        trim()
    }

    /** A downloaded song's lyrics: kept until the download is deleted. */
    @Synchronized
    fun keep(videoId: String, lyrics: Lyrics) {
        if (!VIDEO_ID.matches(videoId)) return
        writeFile(File(keptDir, "$videoId.json"), encode(lyrics))
    }

    /** True if [videoId]'s lyrics are kept for a download. */
    fun isKept(videoId: String): Boolean = VIDEO_ID.matches(videoId) && File(keptDir, "$videoId.json").isFile

    /** The download of [videoId] is gone: so are its kept lyrics. */
    @Synchronized
    fun dropKept(videoId: String) {
        if (!VIDEO_ID.matches(videoId)) return
        File(keptDir, "$videoId.json").delete()
    }

    /** The songs whose lyrics are kept for a download (one directory listing). */
    fun keptIds(): List<String> =
        keptDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.map { it.name.removeSuffix(".json") }?.filter { VIDEO_ID.matches(it) }.orEmpty()

    /**
     * Drops kept lyrics whose download is gone ([downloaded]: the ids still downloaded); once at
     * start, for a delete that raced the lookup or a process that ended in between. Returns how
     * many went.
     */
    fun pruneKept(downloaded: Set<String>): Int {
        var dropped = 0
        keptIds().forEach { id -> if (id !in downloaded) { dropKept(id); dropped++ } }
        return dropped
    }

    /** Songs in the cache (not counting downloads' kept lyrics). */
    fun size(): Int = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0

    private fun trim() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return
        if (files.size <= cap) return
        files.sortedBy { it.lastModified() }.take(files.size - cap).forEach { it.delete() }
    }

    private fun writeFile(file: File, text: String) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            file.setLastModified(now())
        } catch (_: Exception) {
            // Best effort: the lyrics are fetched again next time.
        }
    }

    private fun decode(file: File): Entry? = try {
        val o = JSONObject(file.readText())
        if (o.optBoolean("none")) {
            Entry.Miss(o.optLong("at"))
        } else {
            val array = o.optJSONArray("lines") ?: JSONArray()
            val lines = (0 until array.length()).mapNotNull { i ->
                val line = array.optJSONArray(i) ?: return@mapNotNull null
                LyricLine(line.optLong(0, -1L), line.optString(1))
            }
            Entry.Hit(
                Lyrics(
                    lines = lines,
                    synced = o.optBoolean("synced"),
                    source = o.optString("src"),
                    credit = o.optString("credit"),
                    instrumental = o.optBoolean("instrumental")
                )
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun encode(lyrics: Lyrics): String {
        val lines = JSONArray()
        lyrics.lines.forEach { lines.put(JSONArray().put(it.startMs).put(it.text)) }
        return JSONObject()
            .put("v", 1)
            .put("at", now())
            .put("src", lyrics.source)
            .put("credit", lyrics.credit)
            .put("synced", lyrics.synced)
            .put("instrumental", lyrics.instrumental)
            .put("lines", lines)
            .toString()
    }

    companion object {
        const val CAP = 600
        /** A miss is looked up again after a week. */
        const val MISS_RECHECK_MS = 7L * 24 * 60 * 60 * 1000
        const val KEPT = "kept"
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

        fun dirOf(noBackupDir: File): File = File(noBackupDir, "lyrics")
    }
}
