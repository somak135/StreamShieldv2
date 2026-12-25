package com.example.scrobble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * Listens waiting to go to ListenBrainz, oldest first, kept in [file] (one JSON object a line, in
 * `noBackupFilesDir`: out of Android's backups and transfers). At most [MAX] (the oldest go first
 * past that), so a long time without a connection or a signed-out token loses only the oldest.
 *
 * Batched as the app's other logs: a change is written [saveDelayMs] after it (one write for
 * several changes), or at once by [saveNow] (leaving the app, the sender's end). [onAdded] runs
 * after a write that holds a new listen (the sender is started then). Any thread; the file is
 * read once, on first use.
 */
class ScrobbleQueue(
    private val file: File,
    private val scope: CoroutineScope,
    private val saveDelayMs: Long = SAVE_DELAY_MS,
    private val onAdded: () -> Unit = {}
) {
    private val lock = Any()
    private var entries: ArrayDeque<Listen>? = null
    private var dirty = false
    private var added = false
    private var saveJob: Job? = null
    private val _size = MutableStateFlow(0)

    /** How many listens wait (0 until the file was read: [count] reads it). */
    val size: StateFlow<Int> = _size.asStateFlow()

    /** How many listens wait (reads the file the first time). */
    fun count(): Int = synchronized(lock) { loaded().size }

    /** Up to [max] of the oldest listens. */
    fun peek(max: Int): List<Listen> = synchronized(lock) { loaded().take(max) }

    /** Adds [listen] at the end (once: the same start, artist and title is there already). */
    fun add(listen: Listen) {
        synchronized(lock) {
            val q = loaded()
            if (q.any { it == listen }) return
            q.addLast(listen)
            while (q.size > MAX) q.removeFirst()
            added = true
            changed(q)
        }
    }

    /** Takes [sent] out (sent, or refused for good). */
    fun remove(sent: Collection<Listen>) {
        if (sent.isEmpty()) return
        synchronized(lock) {
            val q = loaded()
            val set = sent.toHashSet()
            if (q.removeAll { it in set }) changed(q)
        }
    }

    /** Forgets every waiting listen (the watch history was cleared, the token removed). Written at once. */
    fun clear() {
        synchronized(lock) {
            entries = ArrayDeque()
            added = false
            dirty = false
            saveJob?.cancel()
            saveJob = null
            _size.value = 0
            file.delete()
        }
    }

    /** Forgets listens started before [beforeMs] (another device cleared the history up to then). */
    fun clearBefore(beforeMs: Long) {
        synchronized(lock) {
            val q = loaded()
            if (q.removeAll { it.listenedAt * 1000 < beforeMs }) changed(q)
        }
    }

    /** Writes a change waiting for its delayed write now (blocking; a background thread). */
    fun saveNow() {
        val runAdded = synchronized(lock) {
            saveJob?.cancel()
            saveJob = null
            write()
        }
        if (runAdded) onAdded()
    }

    private fun changed(q: ArrayDeque<Listen>) {
        dirty = true
        _size.value = q.size
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            delay(saveDelayMs)
            val runAdded = synchronized(lock) {
                saveJob = null
                write()
            }
            if (runAdded) onAdded()
        }
    }

    /** Under [lock]: writes the queue if it changed; true when it held a new listen. */
    private fun write(): Boolean {
        if (!dirty) return false
        val q = entries ?: return false
        try {
            if (q.isEmpty()) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.bufferedWriter().use { out -> q.forEach { out.write(toLine(it)); out.write("\n") } }
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }
            dirty = false
        } catch (_: Exception) {
            // Kept in memory; written with the next change.
        }
        val wasAdded = added
        added = false
        return wasAdded && q.isNotEmpty()
    }

    /** Under [lock]: the queue, read from [file] the first time. */
    private fun loaded(): ArrayDeque<Listen> {
        entries?.let { return it }
        val q = ArrayDeque<Listen>()
        try {
            if (file.exists()) file.forEachLine { line -> fromLine(line)?.let(q::addLast) }
        } catch (_: Exception) {
        }
        while (q.size > MAX) q.removeFirst()
        entries = q
        _size.value = q.size
        return q
    }

    companion object {
        const val MAX = 5000
        const val SAVE_DELAY_MS = 3_000L

        internal fun toLine(l: Listen): String = JSONObject()
            .put("at", l.listenedAt)
            .put("a", l.artist)
            .put("t", l.track)
            .put("d", l.durationSec)
            .apply { if (l.service.isNotEmpty()) put("s", l.service) }
            .toString()

        internal fun fromLine(line: String): Listen? = try {
            if (line.isBlank()) null
            else {
                val o = JSONObject(line)
                val listen = Listen(o.getLong("at"), o.getString("a"), o.getString("t"), o.optInt("d"), o.optString("s"))
                listen.takeIf { it.artist.isNotBlank() && it.track.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }
}
