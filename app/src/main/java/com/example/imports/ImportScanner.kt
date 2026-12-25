package com.example.imports

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Reads one picked file (or a zip or tar entry inside it) and hands what it finds to a sink. The
 * kind is told by the first bytes ([ImportSniffer]); the name only helps to name a playlist
 * (Takeout's `<name>-videos.csv`) and to tell likes from the old history. Everything is streamed:
 * a Takeout zip is read entry by entry (photos and videos in it are passed over unread), JSON
 * element by element, HTML cell by cell. A SQLite database (NewPipe) is copied to [tempDir] to be
 * opened, and deleted afterwards. A file that cannot be read counts as one
 * [SkipReason.UNREADABLE]; what it gave before the damage is kept.
 */
class ImportScanner(private val tempDir: File) {

    fun read(input: InputStream, name: String, sink: ImportSink) = readStream(input, name, sink, depth = 0)

    private fun readStream(input: InputStream, name: String, sink: ImportSink, depth: Int) {
        val stream = BufferedInputStream(NonClosing(input), 64 * 1024)
        stream.mark(ImportSniffer.HEAD_BYTES)
        val head = ByteArray(ImportSniffer.HEAD_BYTES)
        var n = 0
        while (n < head.size) {
            val r = stream.read(head, n, head.size - n)
            if (r < 0) break
            n += r
        }
        stream.reset()
        val kind = ImportSniffer.sniff(head, n)
        try {
            when (kind) {
                ImportSniffer.Kind.ZIP -> if (depth < MAX_DEPTH) readZip(stream, sink, depth)
                ImportSniffer.Kind.GZIP -> if (depth < MAX_DEPTH) readGzip(stream, name, sink, depth)
                ImportSniffer.Kind.SQLITE -> readDatabase(stream, sink)
                ImportSniffer.Kind.JSON_ARRAY -> JsonImport.readArray(text(stream), name, sink)
                ImportSniffer.Kind.JSON_OBJECT -> JsonImport.readObjects(text(stream), sink)
                ImportSniffer.Kind.HTML -> TakeoutHtml.read(text(stream), sink)
                ImportSniffer.Kind.OPML -> OpmlImport.read(text(stream), sink)
                ImportSniffer.Kind.CSV -> TakeoutCsv.read(text(stream), name, sink)
                // Inside an archive most files are not for us (pictures, settings); a picked file is reported.
                ImportSniffer.Kind.UNKNOWN -> if (depth == 0) sink.add(ImportItem.Skip(SkipReason.UNREADABLE))
            }
        } catch (e: java.io.InterruptedIOException) {
            throw e
        } catch (e: Exception) {
            // Damaged or not what it looked like: counted; what it gave before the damage stays.
            if (depth == 0 || kind != ImportSniffer.Kind.UNKNOWN) sink.add(ImportItem.Skip(SkipReason.UNREADABLE))
        }
    }

    private fun readZip(stream: InputStream, sink: ImportSink, depth: Int) {
        val zip = ZipInputStream(stream)
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory && wanted(entry.name)) readStream(zip, entry.name, sink, depth + 1)
            zip.closeEntry()
        }
    }

    /** Takeout as `.tgz`: a gzip-compressed tar archive (or a single gzip-compressed file). */
    private fun readGzip(stream: InputStream, name: String, sink: ImportSink, depth: Int) {
        val gz = BufferedInputStream(GZIPInputStream(stream, 64 * 1024), 64 * 1024)
        gz.mark(TAR_BLOCK)
        val block = ByteArray(TAR_BLOCK)
        val n = readFully(gz, block)
        gz.reset()
        if (n == TAR_BLOCK && String(block, 257, 5, Charsets.ISO_8859_1) == "ustar") readTar(gz, sink, depth)
        else readStream(gz, name.removeSuffix(".gz"), sink, depth + 1)
    }

    /** A tar archive: 512-byte headers (name at 0, size in octal at 124, type at 156), data padded to 512. */
    private fun readTar(stream: InputStream, sink: ImportSink, depth: Int) {
        val header = ByteArray(TAR_BLOCK)
        var longName: String? = null
        while (true) {
            if (readFully(stream, header) < TAR_BLOCK) return
            if (header.all { it.toInt() == 0 }) return
            val size = octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val prefix = cString(header, 345, 155)
            val name = longName ?: (if (prefix.isNotEmpty()) "$prefix/" else "") + cString(header, 0, 100)
            longName = null
            val data = Bounded(stream, size)
            when (type) {
                // GNU long name: the next entry's name is this entry's data.
                'L' -> longName = String(data.readBytes(), Charsets.UTF_8).trimEnd('\u0000')
                '0', '\u0000' -> if (wanted(name)) readStream(data, name, sink, depth + 1)
            }
            data.skipRest()
            val pad = (TAR_BLOCK - size % TAR_BLOCK) % TAR_BLOCK
            skipFully(stream, pad)
        }
    }

    private fun readDatabase(stream: InputStream, sink: ImportSink) {
        tempDir.mkdirs()
        val file = File.createTempFile("import", ".db", tempDir)
        try {
            file.outputStream().use { out -> stream.copyTo(out, 64 * 1024) }
            NewPipeDbImport.read(file, sink)
        } finally {
            file.delete()
            File(file.path + "-journal").delete()
            File(file.path + "-wal").delete()
            File(file.path + "-shm").delete()
        }
    }

    companion object {
        private const val MAX_DEPTH = 2
        private const val TAR_BLOCK = 512

        /** Files in an archive worth opening: not pictures, videos or sound (Takeout's own uploads). */
        fun wanted(name: String): Boolean {
            val lower = name.lowercase()
            val ext = lower.substringAfterLast('.', "")
            return ext !in MEDIA
        }

        private val MEDIA = setOf(
            "mp4", "webm", "mov", "mkv", "3gp", "avi", "m4v", "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav",
            "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "svg", "ico", "pdf"
        )

        /** UTF-8 text without a byte order mark. */
        internal fun text(stream: InputStream): Reader {
            val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 64 * 1024)
            reader.mark(1)
            if (reader.read() != 0xFEFF) reader.reset()
            return reader
        }

        private fun readFully(stream: InputStream, buf: ByteArray): Int {
            var n = 0
            while (n < buf.size) {
                val r = stream.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            return n
        }

        private fun skipFully(stream: InputStream, count: Long) {
            var left = count
            while (left > 0) {
                val s = stream.skip(left)
                if (s > 0) { left -= s; continue }
                if (stream.read() < 0) return
                left--
            }
        }

        private fun octal(b: ByteArray, off: Int, len: Int): Long {
            var v = 0L
            for (i in off until off + len) {
                val c = b[i].toInt().toChar()
                if (c in '0'..'7') v = v * 8 + (c - '0') else if (v > 0 || (c != ' ' && c != '\u0000')) break
            }
            return v
        }

        private fun cString(b: ByteArray, off: Int, len: Int): String {
            var end = off
            while (end < off + len && b[end].toInt() != 0) end++
            return String(b, off, end - off, Charsets.UTF_8)
        }
    }

    /** Keeps a reader from closing the archive (or the picked file) under the next entry. */
    private class NonClosing(input: InputStream) : FilterInputStream(input) {
        override fun close() {}
    }

    /** [size] bytes of a tar entry. */
    private class Bounded(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = super.read()
            if (b >= 0) left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val r = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (r > 0) left -= r
            return r
        }

        override fun skip(n: Long): Long {
            val s = super.skip(minOf(n, left))
            if (s > 0) left -= s
            return s
        }

        override fun available(): Int = minOf(super.available().toLong(), left).toInt()
        override fun markSupported() = false
        override fun close() {}

        fun skipRest() = skipFully(this, left)
    }
}
