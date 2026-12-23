package com.example.sync

/**
 * A small strict JSON reader and writer for sync records, in plain Kotlin (so records and their
 * merge do not depend on Android's org.json). Values are `Map<String, Any?>` (insertion-ordered),
 * `List<Any?>`, `String`, `Long` (integers without fraction or exponent that fit), `Double`,
 * `Boolean` and `null`.
 *
 * [write] with `canonical = true` sorts object keys and writes integral doubles as integers, so
 * two equal values always give the same text ([canonical]); records are compared that way.
 */
object SyncJson {

    class ParseException(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val reader = Reader(text)
        reader.skipSpace()
        val value = reader.value(0)
        reader.skipSpace()
        if (!reader.atEnd()) throw ParseException("trailing characters")
        return value
    }

    /** Parses a JSON object; throws [ParseException] for anything else. */
    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw ParseException("object expected")

    fun write(value: Any?, canonical: Boolean = false): String = StringBuilder().also { append(it, value, canonical) }.toString()

    fun canonical(value: Any?): String = write(value, canonical = true)

    private fun append(out: StringBuilder, value: Any?, canonical: Boolean) {
        when (value) {
            null -> out.append("null")
            is String -> appendString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> out.append(value.toString())
            is Float -> appendDouble(out, value.toString().toDouble())
            is Double -> appendDouble(out, value)
            is Number -> appendDouble(out, value.toDouble())
            is Map<*, *> -> {
                out.append('{')
                val keys = value.keys.map { it.toString() }.let { if (canonical) it.sorted() else it }
                keys.forEachIndexed { i, key ->
                    if (i > 0) out.append(',')
                    appendString(out, key)
                    out.append(':')
                    append(out, value[key], canonical)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) out.append(',')
                    append(out, item, canonical)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("not a JSON value: ${value::class.java.simpleName}")
        }
    }

    private fun appendDouble(out: StringBuilder, d: Double) {
        require(!d.isNaN() && !d.isInfinite()) { "JSON has no NaN or infinity" }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) out.append(d.toLong()) else out.append(d.toString())
    }

    private fun appendString(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000c' -> out.append("\\f")
                else -> if (c < ' ' || c == '\u2028' || c == '\u2029') out.append("\\u%04x".format(c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    private class Reader(val s: String) {
        var i = 0

        fun atEnd() = i >= s.length

        fun skipSpace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun fail(what: String): Nothing = throw ParseException("$what at $i")

        fun value(depth: Int): Any? {
            if (depth > 64) fail("too deep")
            if (atEnd()) fail("value expected")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else fail("unexpected character")
            }
        }

        fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) fail("bad literal")
            i += word.length
            return value
        }

        fun obj(depth: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++
            skipSpace()
            if (i < s.length && s[i] == '}') { i++; return map }
            while (true) {
                skipSpace()
                if (atEnd() || s[i] != '"') fail("key expected")
                val key = string()
                skipSpace()
                if (atEnd() || s[i] != ':') fail("colon expected")
                i++
                skipSpace()
                map[key] = value(depth + 1)
                skipSpace()
                if (atEnd()) fail("unclosed object")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> fail("comma expected")
                }
            }
        }

        fun array(depth: Int): List<Any?> {
            val list = ArrayList<Any?>()
            i++
            skipSpace()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (true) {
                skipSpace()
                list.add(value(depth + 1))
                skipSpace()
                if (atEnd()) fail("unclosed array")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> fail("comma expected")
                }
            }
        }

        fun string(): String {
            i++ // opening quote
            val out = StringBuilder()
            while (true) {
                if (atEnd()) fail("unclosed string")
                val c = s[i++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (atEnd()) fail("bad escape")
                        when (val e = s[i++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000c')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("bad unicode escape")
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: fail("bad unicode escape")
                                out.append(code.toChar())
                                i += 4
                            }
                            else -> fail("bad escape '$e'")
                        }
                    }
                    c < ' ' -> fail("control character in string")
                    else -> out.append(c)
                }
            }
        }

        fun number(): Any {
            val start = i
            if (s[i] == '-') i++
            if (atEnd()) fail("bad number")
            if (s[i] == '0') i++ else if (s[i] in '1'..'9') { while (i < s.length && s[i].isDigit()) i++ } else fail("bad number")
            var integral = true
            if (i < s.length && s[i] == '.') {
                integral = false
                i++
                if (atEnd() || !s[i].isDigit()) fail("bad number")
                while (i < s.length && s[i].isDigit()) i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                integral = false
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (atEnd() || !s[i].isDigit()) fail("bad number")
                while (i < s.length && s[i].isDigit()) i++
            }
            val text = s.substring(start, i)
            if (integral) text.toLongOrNull()?.let { return it }
            return text.toDouble()
        }
    }

    // ---- reading helpers (lenient about number types) -------------------------------------------

    fun long(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> if (value == Math.rint(value) && Math.abs(value) < 9.0e18) value.toLong() else null
        is Number -> value.toLong()
        else -> null
    }

    fun double(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { !it.isNaN() && !it.isInfinite() }
}
