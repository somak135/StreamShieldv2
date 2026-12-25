package com.example.imports

/**
 * Tells what a file is from its first bytes, never from its name or type: the system file picker
 * often reports `application/octet-stream`, and Takeout's and the apps' names differ by language
 * and version.
 */
object ImportSniffer {
    enum class Kind { ZIP, GZIP, SQLITE, JSON_ARRAY, JSON_OBJECT, HTML, OPML, CSV, UNKNOWN }

    /** Bytes [sniff] needs at most. */
    const val HEAD_BYTES = 4096

    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1)

    fun sniff(head: ByteArray, length: Int = head.size): Kind {
        val n = minOf(length, head.size)
        if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() &&
            ((head[2].toInt() == 3 && head[3].toInt() == 4) || (head[2].toInt() == 5 && head[3].toInt() == 6))
        ) return Kind.ZIP
        if (n >= 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()) return Kind.GZIP
        if (n >= SQLITE_MAGIC.size && (SQLITE_MAGIC.indices).all { head[it] == SQLITE_MAGIC[it] }) return Kind.SQLITE
        // Text: a UTF-8 byte order mark and white space first are allowed.
        var i = 0
        if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) i = 3
        while (i < n && head[i].toInt().toChar().isWhitespace()) i++
        if (i >= n) return Kind.UNKNOWN
        val text = String(head, i, n - i, Charsets.UTF_8)
        return when (text[0]) {
            '[' -> Kind.JSON_ARRAY
            '{' -> Kind.JSON_OBJECT
            '<' -> {
                val lower = text.lowercase()
                when {
                    "<opml" in lower -> Kind.OPML
                    "<html" in lower || "<!doctype html" in lower || "<div" in lower || "<body" in lower -> Kind.HTML
                    else -> Kind.UNKNOWN
                }
            }
            else -> {
                // CSV: a first line with a comma and no control characters (a binary file has them).
                val firstLine = text.substringBefore('\n')
                if (',' in firstLine && firstLine.none { it < ' ' && it != '\r' && it != '\t' }) Kind.CSV else Kind.UNKNOWN
            }
        }
    }
}
