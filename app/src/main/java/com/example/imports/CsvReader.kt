package com.example.imports

import java.io.Reader

/**
 * Reads CSV one row at a time: commas, double-quoted cells with `""` inside, line breaks inside
 * quotes, CRLF or LF, and a UTF-8 byte order mark before the first cell (Takeout and FreeTube
 * write such files). A blank line is an empty row (Takeout's old playlist files have two blocks
 * divided by one). A cell longer than [MAX_CELL] is cut there.
 */
class CsvReader(private val reader: Reader) {
    private val buf = CharArray(8192)
    private var len = 0
    private var pos = 0
    private var first = true

    private fun read(): Int {
        if (pos >= len) {
            len = reader.read(buf)
            pos = 0
            if (len <= 0) return -1
        }
        return buf[pos++].code
    }

    private fun peek(): Int {
        if (pos >= len) {
            len = reader.read(buf)
            pos = 0
            if (len <= 0) return -1
        }
        return buf[pos].code
    }

    /** The next row, or null at the end. */
    fun next(): List<String>? {
        var c = read()
        if (first) {
            first = false
            if (c == 0xFEFF) c = read()
        }
        if (c == -1) return null
        val row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var any = false
        while (true) {
            if (c == -1) break
            val ch = c.toChar()
            if (quoted) {
                if (ch == '"') {
                    if (peek() == '"'.code) {
                        read()
                        if (cell.length < MAX_CELL) cell.append('"')
                    } else {
                        quoted = false
                    }
                } else if (cell.length < MAX_CELL) {
                    cell.append(ch)
                }
            } else when (ch) {
                '"' -> { quoted = true; any = true }
                ',' -> { row += cell.toString(); cell.setLength(0); any = true }
                '\r' -> { if (peek() == '\n'.code) read(); break }
                '\n' -> break
                else -> { if (cell.length < MAX_CELL) cell.append(ch); any = true }
            }
            c = read()
        }
        if (!any && cell.isEmpty() && row.isEmpty()) return emptyList()
        row += cell.toString()
        return row
    }

    companion object {
        const val MAX_CELL = 1 shl 20
    }
}
