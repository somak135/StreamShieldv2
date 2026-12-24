package com.example.recommend

import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * A list's saved file (for_you.json, music_for_you.json), written only when something it keeps
 * changed ([changed]) and the text differs from what was written last (E4).
 *
 * Two saves can run at once (the app going to the background while a refresh saves), each making
 * its snapshot outside any lock. Each save takes the change count before its snapshot ([begin])
 * and writes only if no newer snapshot was written meanwhile ([write]), so the older one can never
 * be the last written; a change made while a snapshot is made is written by the next save.
 */
internal class SavedFile(private val dir: File, private val name: String) {
    private val changes = AtomicLong()
    /** The change count of the snapshot written last (or read at start). */
    @Volatile
    private var written = 0L
    /** What was written last: its length and 64-bit hash ([textHash]). Under [lock]. */
    private var length = -1
    private var hash = 0L
    private val lock = Any()

    val file: File get() = File(dir, name)

    /** Something the file keeps changed. */
    fun changed() {
        changes.incrementAndGet()
    }

    /** Changed since the last write. */
    val dirty: Boolean get() = changes.get() != written

    /** Before a snapshot is made: its change count, or null when nothing changed since the last write. */
    fun begin(): Long? {
        val count = changes.get()
        return if (count == written) null else count
    }

    /**
     * Writes [text], the snapshot taken at [count] ([begin]): not if a newer one was written
     * meanwhile, nor if it equals what was written last. Returns whether the file was written.
     * Throws if writing fails (nothing is marked written then, so the next save tries again).
     */
    fun write(count: Long, text: String): Boolean {
        synchronized(lock) {
            if (count <= written) return false
            val h = textHash(text)
            val same = text.length == length && h == hash
            if (!same) {
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) {
                    file.writeText(text)
                    tmp.delete()
                }
                length = text.length
                hash = h
            }
            written = count
            return !same
        }
    }

    /** The file's [text] as read at start: the same is not written again. */
    fun read(text: String) {
        synchronized(lock) {
            length = text.length
            hash = textHash(text)
        }
    }

    companion object {
        /** 64-bit FNV-1a over the text's chars (no copy of the text is made). */
        fun textHash(text: String): Long {
            var h = -0x340d631b7bdddcdbL   // 14695981039346656037
            for (i in text.indices) {
                h = h xor text[i].code.toLong()
                h *= 0x100000001b3L
            }
            return h
        }
    }
}
