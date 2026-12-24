package com.example.recommend

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * What a recommendation list showed and what was opened from it, kept on the phone for the
 * learned ranking ([RecRanker]) and the numbers in Settings. One line per event (JSON) in a file
 * of its own per list (Home, Music); events are kept in memory and appended in batches
 * ([flush], from the repositories' saves), never one write per event. When the file passes
 * [PRUNE_AT_BYTES] it is rewritten with the newest lines that are at most [KEEP_DAYS] days old,
 * at most [MAX_LINES] and at most [KEEP_BYTES] (so it is well below the trigger afterwards and
 * the next prune is weeks away). Cleared with the history.
 *
 * - shown (`s`): a video or song was on screen for the first time in a list (generation `g`), on
 *   the list's page `pg` (0 = made by a refresh, 1, 2 ... = each "load more"), at its place `p0`
 *   when the page was made (later removals do not move it), with a 64-bit hash of its channel or
 *   artist key `ch` ([channelHash] in 16 hex digits, [hashText]; for "Don't recommend channel")
 *   and the numbers the ranking used for it (`f`, [features]). A pick first on screen somewhere
 *   other than the list's own place (Home's chips, [SURFACE_HOME_CHIP]) has that surface in `sf`
 *   (from 24 December 2026); its `p0` is still its place in the list, not where it was on screen.
 *   Lines written before December 2026 have the place in `p` (the index in the list as it then
 *   was) and no `pg` or `ch`.
 * - opened (`o`): it was opened, with the list (`g`), page (`pg`) and place (`p0`) it was opened
 *   from and where on screen (`sf`, [SURFACE_HOME] ...). Older lines have none of these.
 *
 * How long it was then watched comes from the play log (play_events). The titles and channel
 * names of what was shown go to a file of their own that stays out of Android's backups
 * ([titles], [RecTitleLog]); it is written and cleared with this one.
 */
class RecLog(private val context: Context, private val name: String) {

    data class Shown(
        val id: String,
        val at: Long,
        val generation: Int,
        /** The place when the page was made (older lines: the index in the list then). */
        val position: Int,
        val features: Map<String, Double>,
        /** The page of the list (0 = the refresh, 1.. = each "load more"); -1 = not logged. */
        val page: Int = -1,
        /** [channelHash] of the channel or artist key; 0 = not logged. */
        val channel: Long = 0L,
        /** Where it was first on screen when not the list's own place (`sf`, [SURFACE_HOME_CHIP]); "" = there. */
        val surface: String = ""
    )

    data class Opened(
        val id: String,
        val at: Long,
        /** The list it was opened from; -1 = not logged (older lines). */
        val generation: Int = -1,
        val page: Int = -1,
        val place: Int = -1,
        /** Where it was tapped ([SURFACE_HOME], [SURFACE_QUICK_PICKS] ...); "" = not logged. */
        val surface: String = ""
    )

    /**
     * What was shown, read straight into arrays (no map per line): [size] lines, each with its
     * vector in the model's order ([RecRanker.vector]: intercept first), [width] numbers per line
     * in [x]. Read by [readCompact] for learning and Settings' numbers.
     */
    class ShownRows(
        val size: Int,
        val width: Int,
        val ids: Array<String>,
        val at: LongArray,
        val generation: IntArray,
        val page: IntArray,
        val position: IntArray,
        val channel: LongArray,
        val x: DoubleArray
    ) {
        /** The last [count] lines (all if fewer), as the learner uses them. */
        fun takeLast(count: Int): ShownRows {
            if (size <= count) return this
            val from = size - count
            return ShownRows(
                count, width, ids.copyOfRange(from, size), at.copyOfRange(from, size), generation.copyOfRange(from, size),
                page.copyOfRange(from, size), position.copyOfRange(from, size), channel.copyOfRange(from, size),
                x.copyOfRange(from * width, size * width)
            )
        }
    }

    private val file: File get() = File(context.filesDir, name)
    private val pending = ArrayList<String>()

    /** The titles and channel names of what was shown (no-backup storage). */
    val titles = RecTitleLog(context, RecTitleLog.fileFor(name))

    /**
     * A pick on screen for the first time in a list: [position] is its place when its [page] was
     * made; [channelKey] the channel (or artist) key, logged as a hash; [surface] where it was on
     * screen when not the list's own place ("" there). Its [title] and [channel] (or artist) name
     * go to [titles] only.
     */
    @Synchronized
    fun shown(
        id: String,
        at: Long,
        generation: Int,
        position: Int,
        features: Map<String, Double>,
        title: String = "",
        channel: String = "",
        page: Int = 0,
        channelKey: String = "",
        surface: String = ""
    ) {
        val f = JSONObject()
        features.forEach { (k, v) -> if (v.isFinite()) f.put(k, Math.round(v * 1000) / 1000.0) }
        val o = JSONObject().put("t", "s").put("id", id).put("at", at).put("g", generation).put("pg", page).put("p0", position)
        val ch = channelHash(channelKey)
        if (ch != 0L) o.put("ch", hashText(ch))
        if (surface.isNotBlank()) o.put("sf", surface)
        pending.add(o.put("f", f).toString())
        titles.shown(id, at, title, channel)
    }

    /**
     * An opening (from the list [generation], its [page] and [place], tapped on [surface]) is
     * rare and worth keeping: written at once (on a background thread).
     */
    fun opened(id: String, at: Long, generation: Int = -1, page: Int = -1, place: Int = -1, surface: String = "") {
        val o = JSONObject().put("t", "o").put("id", id).put("at", at)
        if (generation >= 0) o.put("g", generation).put("pg", page).put("p0", place)
        if (surface.isNotBlank()) o.put("sf", surface)
        synchronized(this) { pending.add(o.toString()) }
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
                if (file.length() > PRUNE_AT_BYTES) prune(System.currentTimeMillis())
            } catch (_: Exception) {
                // Best effort: losing a few events only means a little less to learn from.
            }
        }
    }

    /** Events since [since] (ms), oldest first, each feature in a map (IO thread). */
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
                            val position = if (o.has("p0")) o.optInt("p0") else o.optInt("p")
                            val ch = o.optString("ch").takeIf { it.isNotEmpty() }?.let(::parseHash) ?: 0L
                            shown.add(Shown(o.optString("id"), at, o.optInt("g"), position, features, o.optInt("pg", -1), ch, o.optString("sf")))
                        }
                        "o" -> opened.add(openedFrom(o, at))
                    }
                }
            } catch (_: Exception) {
            }
        }
        return shown to opened
    }

    /**
     * Events since [since] (ms), oldest first, what was shown straight into numbers in [ranker]'s
     * order ([ShownRows]): the same numbers [read] and [RecRanker.vector] give, without a map per
     * line (IO thread).
     */
    fun readCompact(since: Long, ranker: RecRanker): Pair<ShownRows, List<Opened>> {
        flush()
        val rows = CompactBuilder(ranker)
        val opened = ArrayList<Opened>()
        synchronized(LOCK) {
            if (file.exists()) {
                try {
                    file.forEachLine { line -> rows.parse(line, since, opened) }
                } catch (_: Exception) {
                }
            }
        }
        return rows.build() to opened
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

    /**
     * Rewrites the file with the events at or after [cutoff], the newest [MAX_LINES] at most and
     * at most [KEEP_BYTES]; under [LOCK]. Only each line's "at" is read ([atOf]), not the JSON.
     */
    private fun keepSince(cutoff: Long) {
        val kept = keptLines(file.readLines(), cutoff)
        val tmp = File(context.filesDir, "$name.tmp")
        tmp.writeText(if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /** Builds [ShownRows] line by line (see [readCompact]). */
    private class CompactBuilder(private val ranker: RecRanker) {
        private val width = ranker.width
        private var n = 0
        private var ids = arrayOfNulls<String>(INITIAL)
        private var at = LongArray(INITIAL)
        private var g = IntArray(INITIAL)
        private var pg = IntArray(INITIAL)
        private var pos = IntArray(INITIAL)
        private var ch = LongArray(INITIAL)
        private var x = DoubleArray(INITIAL * width)
        private val row = DoubleArray(width)
        private val scan = LineScanner(ranker, row)

        fun parse(line: String, since: Long, opened: MutableList<Opened>) {
            if (line.isBlank()) return
            if (!scan.read(line)) return   // a damaged line, as [read] skips it
            if (scan.at < since) return
            when (scan.type) {
                's' -> {
                    val position = if (scan.hasP0) scan.p0 else scan.p
                    ranker.finish(row, position)
                    add(scan.id, scan.at, scan.g, scan.pg, position, scan.ch)
                }
                'o' -> opened.add(
                    if (scan.hasG) Opened(scan.id, scan.at, scan.g, scan.pg, if (scan.hasP0) scan.p0 else -1, scan.sf)
                    else Opened(scan.id, scan.at, surface = scan.sf)
                )
            }
        }

        private fun add(id: String, time: Long, gen: Int, page: Int, position: Int, channel: Long) {
            if (n == at.size) grow()
            ids[n] = id
            at[n] = time
            g[n] = gen
            pg[n] = page
            pos[n] = position
            ch[n] = channel
            System.arraycopy(row, 0, x, n * width, width)
            n++
        }

        private fun grow() {
            val size = at.size * 2
            ids = ids.copyOf(size)
            at = at.copyOf(size)
            g = g.copyOf(size)
            pg = pg.copyOf(size)
            pos = pos.copyOf(size)
            ch = ch.copyOf(size)
            x = x.copyOf(size * width)
        }

        @Suppress("UNCHECKED_CAST")
        fun build(): ShownRows = ShownRows(
            n, width, (ids.copyOf(n) as Array<String>), at.copyOf(n), g.copyOf(n), pg.copyOf(n), pos.copyOf(n), ch.copyOf(n),
            x.copyOf(n * width)
        )

        companion object {
            const val INITIAL = 1024
        }
    }

    /**
     * Reads one log line (a JSON object as [JSONObject] writes it) in place: the fields this log
     * has, and the features straight into [row] ([RecRanker.put]), without a map or a string per
     * number. Numbers come out exactly as [JSONObject] and [JSONObject.optDouble] read them
     * (integers as a long, decimals as [java.lang.Double.parseDouble]). A line that is not such an
     * object (cut short, glued to the next) is refused, as [read] skips it.
     */
    private class LineScanner(private val ranker: RecRanker, private val row: DoubleArray) {
        private var s = ""
        private var i = 0
        private var n = 0

        var type = ' '
        var id = ""
        var at = 0L
        var g = 0
        var hasG = false
        var pg = -1
        var p0 = 0
        var hasP0 = false
        var p = 0
        var ch = 0L
        var sf = ""

        /** Reads [line]; false if it is damaged. */
        fun read(line: String): Boolean {
            s = line
            i = 0
            n = line.length
            type = ' '
            id = ""
            at = 0L
            g = 0
            hasG = false
            pg = -1
            p0 = 0
            hasP0 = false
            p = 0
            ch = 0L
            sf = ""
            clearRow()
            return try {
                objectFields()
                true
            } catch (_: RuntimeException) {
                false   // [Damaged], or a number that does not parse
            }
        }

        private fun clearRow() {
            row.fill(0.0)
            row[0] = 1.0
        }

        /** The key just read ([readKey]): its text if it had escapes, else it is s[[keyStart], [keyEnd]). */
        private var key: String? = null
        private var keyStart = 0
        private var keyEnd = 0

        private fun readKey() {
            peek()
            keyStart = i + 1
            key = string()
            keyEnd = stringEnd
            expect(':')
        }

        private fun keyIs(k: String): Boolean {
            val decoded = key
            return if (decoded != null) decoded == k else k.length == keyEnd - keyStart && s.regionMatches(keyStart, k, 0, k.length)
        }

        private fun objectFields() {
            expect('{')
            if (peek() == '}') { i++; return }
            while (true) {
                readKey()
                when {
                    keyIs("t") -> type = typeValue()
                    keyIs("id") -> id = stringValue()
                    keyIs("at") -> at = longValue()
                    keyIs("g") -> { g = longValue().toInt(); hasG = true }
                    keyIs("pg") -> pg = longValue().toInt()
                    keyIs("p0") -> { p0 = longValue().toInt(); hasP0 = true }
                    keyIs("p") -> p = longValue().toInt()
                    keyIs("ch") -> ch = hashValue()
                    keyIs("sf") -> sf = stringValue()
                    keyIs("f") -> features()
                    else -> skipValue()
                }
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return }
                    else -> throw Damaged
                }
            }
        }

        /** The line's type, a one-letter string ("s", "o"); '?' for anything else. */
        private fun typeValue(): Char {
            if (peek() != '"') { skipValue(); return '?' }
            val start = i + 1
            val text = string()
            return when {
                text != null -> if (text.length == 1) text[0] else '?'
                stringEnd - start == 1 -> s[start]
                else -> '?'
            }
        }

        /** The features object: each known key into [row] (a later "f" replaces an earlier one, as in a map). */
        private fun features() {
            clearRow()
            expect('{')
            if (peek() == '}') { i++; return }
            while (true) {
                peek()
                val keyStart = i + 1
                val key = string()
                val slot = if (key != null) ranker.logKey(key) else ranker.logKey(s, keyStart, stringEnd)
                expect(':')
                val v = doubleValue()
                if (slot >= 0) ranker.put(row, slot, v)
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return }
                    else -> throw Damaged
                }
            }
        }

        private fun peek(): Char {
            while (i < n && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
            if (i >= n) throw Damaged
            return s[i]
        }

        private fun expect(c: Char) {
            if (peek() != c) throw Damaged
            i++
        }

        /** Where the last [string] ended (its closing quote). */
        private var stringEnd = 0

        /**
         * A quoted string, the position after it in [i]: null when it has no escapes (it is
         * s[start, [stringEnd]) then), else its text.
         */
        private fun string(): String? {
            expect('"')
            val start = i
            while (i < n) {
                val c = s[i]
                if (c == '"') {
                    stringEnd = i
                    i++
                    return null
                }
                if (c == '\\') return escaped(start)
                i++
            }
            throw Damaged
        }

        private fun escaped(start: Int): String {
            val out = StringBuilder().append(s, start, i)
            while (i < n) {
                val c = s[i++]
                when (c) {
                    '"' -> { stringEnd = i - 1; return out.toString() }
                    '\\' -> {
                        if (i >= n) throw Damaged
                        when (val e = s[i++]) {
                            'u' -> {
                                if (i + 4 > n) throw Damaged
                                out.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            'f' -> out.append('\u000c')
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
            throw Damaged
        }

        private fun stringValue(): String {
            if (peek() != '"') { skipValue(); return "" }
            val start = i + 1
            return string() ?: s.substring(start, stringEnd)
        }

        /** A hex hash ([parseHash]); 0 when missing or not one. */
        private fun hashValue(): Long {
            if (peek() != '"') { skipValue(); return 0L }
            val start = i + 1
            val text = string()
            if (text != null) return parseHash(text) ?: 0L
            val len = stringEnd - start
            if (len == 0 || len > 16) return 0L
            var h = 0L
            for (k in start until stringEnd) {
                val d = Character.digit(s[k], 16)
                if (d < 0) return 0L
                h = (h shl 4) or d.toLong()
            }
            return h
        }

        /** A number as [JSONObject.optLong] reads it (a decimal is cut to a whole number). */
        private fun longValue(): Long {
            val c = peek()
            if (c != '-' && c !in '0'..'9') { skipValue(); return 0L }
            val start = i
            var neg = false
            if (s[i] == '-') { neg = true; i++ }
            var v = 0L
            var digits = 0
            while (i < n && s[i] in '0'..'9') {
                v = v * 10 + (s[i] - '0')
                digits++
                i++
            }
            if (i < n && (s[i] == '.' || s[i] == 'e' || s[i] == 'E') || digits == 0 || digits > 18) {
                i = start
                return number().toLong()
            }
            return if (neg) -v else v
        }

        /** A feature's value as [JSONObject.optDouble] reads it: NaN when it is not a number. */
        private fun doubleValue(): Double {
            val c = peek()
            if (c == '"') {
                val start = i + 1
                val text = string() ?: s.substring(start, stringEnd)
                return try {
                    java.lang.Double.valueOf(text)
                } catch (_: NumberFormatException) {
                    Double.NaN
                }
            }
            if (c != '-' && c !in '0'..'9') {
                skipValue()
                return Double.NaN
            }
            return number()
        }

        /**
         * A number literal: a whole number as a long (as [JSONObject] keeps it), a short decimal
         * as its digits / 10^places (exact, as both are; the one division rounds as parsing does),
         * else [java.lang.Double.parseDouble].
         */
        private fun number(): Double {
            val start = i
            var neg = false
            if (s[i] == '-') { neg = true; i++ }
            var mantissa = 0L
            var digits = 0
            var places = 0
            var dot = false
            var simple = true
            while (i < n) {
                val c = s[i]
                when {
                    c in '0'..'9' -> {
                        if (digits < 18) mantissa = mantissa * 10 + (c - '0') else simple = false
                        digits++
                        if (dot) places++
                    }
                    c == '.' -> if (dot) throw Damaged else dot = true
                    c == 'e' || c == 'E' || c == '+' || (c == '-' && i > start) -> simple = false
                    else -> break
                }
                i++
            }
            if (digits == 0) throw Damaged
            if (simple) {
                if (!dot) return (if (neg) -mantissa else mantissa).toDouble()
                if (digits <= 15 && places <= 22) {
                    val v = mantissa.toDouble() / POW10[places]
                    return if (neg) -v else v
                }
            }
            return java.lang.Double.parseDouble(s.substring(start, i))
        }

        private fun skipValue() {
            when (peek()) {
                '"' -> string()
                '{' -> {
                    i++
                    if (peek() == '}') { i++; return }
                    while (true) {
                        peek()
                        string()
                        expect(':')
                        skipValue()
                        when (peek()) {
                            ',' -> i++
                            '}' -> { i++; return }
                            else -> throw Damaged
                        }
                    }
                }
                '[' -> {
                    i++
                    if (peek() == ']') { i++; return }
                    while (true) {
                        skipValue()
                        when (peek()) {
                            ',' -> i++
                            ']' -> { i++; return }
                            else -> throw Damaged
                        }
                    }
                }
                else -> {
                    // A number or true / false / null.
                    val start = i
                    while (i < n && s[i] != ',' && s[i] != '}' && s[i] != ']' && !s[i].isWhitespace()) i++
                    if (i == start) throw Damaged
                }
            }
        }

        private object Damaged : RuntimeException() {
            private fun readResolve(): Any = Damaged
            override fun fillInStackTrace(): Throwable = this
        }

        companion object {
            private val POW10 = DoubleArray(23).also { p ->
                p[0] = 1.0
                for (k in 1 until p.size) p[k] = p[k - 1] * 10
            }
        }
    }

    companion object {
        const val HOME_FILE = "rec_home.jsonl"
        const val MUSIC_FILE = "rec_music.jsonl"
        const val KEEP_DAYS = 90L
        /** A file past this is pruned ... */
        const val PRUNE_AT_BYTES = 4_000_000L
        /** ... down to this at most (the newest lines), so it is well below the trigger after. */
        const val KEEP_BYTES = 3_000_000L
        const val MAX_LINES = 20_000
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val LOCK = Any()
        private val WRITER = java.util.concurrent.Executors.newSingleThreadExecutor()

        /** Where a pick was opened (`sf`): Home's For you list; the other Home chips' lists. */
        const val SURFACE_HOME = "h"
        const val SURFACE_HOME_CHIP = "hc"
        /** The Music tab: Quick picks, New releases, Forgotten favorites, Speed dial. */
        const val SURFACE_QUICK_PICKS = "q"
        const val SURFACE_NEW_RELEASES = "nr"
        const val SURFACE_FORGOTTEN = "ff"
        const val SURFACE_SPEED_DIAL = "sd"

        /**
         * A 64-bit hash (FNV-1a over UTF-8) of a channel or artist key, so shown lines can be
         * matched to "Don't recommend channel" without keeping the key; 0 for a blank key.
         */
        fun channelHash(key: String): Long {
            if (key.isBlank()) return 0L
            var h = -0x340d631b7bdddcdbL   // 14695981039346656037
            for (b in key.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xff)
                h *= 0x100000001b3L
            }
            return if (h == 0L) 1L else h
        }

        /**
         * [channelHash] as written in the log: 16 hex digits, leading zeros kept, so every line
         * has the same width. (Lines before December 2026 dropped leading zeros; [parseHash]
         * reads both.)
         */
        fun hashText(hash: Long): String = java.lang.Long.toHexString(hash).padStart(16, '0')

        fun parseHash(hex: String): Long? = try {
            java.lang.Long.parseUnsignedLong(hex, 16)
        } catch (_: NumberFormatException) {
            null
        }

        private fun openedFrom(o: JSONObject, at: Long): Opened =
            if (o.has("g")) Opened(o.optString("id"), at, o.optInt("g"), o.optInt("pg", -1), o.optInt("p0", -1), o.optString("sf"))
            else Opened(o.optString("id"), at, surface = o.optString("sf"))

        /**
         * The value of a line's top-level "at" without parsing the JSON (the lines are written by
         * this class: "at" comes before the nested features, whose keys are never "at"); null if
         * there is none.
         */
        internal fun atOf(line: String): Long? {
            val i = line.indexOf("\"at\":")
            if (i < 0) return null
            var j = i + 5
            while (j < line.length && line[j] == ' ') j++
            val start = j
            if (j < line.length && line[j] == '-') j++
            while (j < line.length && line[j].isDigit()) j++
            return if (j > start) line.substring(start, j).toLongOrNull() else null
        }

        /**
         * The lines to keep (oldest first): at or after [cutoff], the newest [MAX_LINES] at most,
         * and the newest that fit in [KEEP_BYTES] (each line and its newline counted).
         */
        internal fun keptLines(lines: List<String>, cutoff: Long, maxLines: Int = MAX_LINES, maxBytes: Long = KEEP_BYTES): List<String> {
            val recent = lines.filter { line -> (atOf(line) ?: return@filter false) >= cutoff }
            var bytes = 0L
            var from = recent.size
            while (from > 0 && recent.size - from < maxLines) {
                val size = utf8Length(recent[from - 1]) + 1
                if (bytes + size > maxBytes) break
                bytes += size
                from--
            }
            return recent.subList(from, recent.size)
        }

        private fun utf8Length(s: String): Int {
            var n = 0
            var i = 0
            while (i < s.length) {
                val c = s[i]
                n += when {
                    c.code < 0x80 -> 1
                    c.code < 0x800 -> 2
                    Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> { i++; 4 }
                    else -> 3
                }
                i++
            }
            return n
        }
    }
}
