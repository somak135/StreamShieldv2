package com.example.lyrics

/**
 * One line of a song's lyrics: when it starts ([startMs], media time; -1 for plain lyrics, which
 * have no times) and its [text]. A blank [text] in synced lyrics is a gap (an intro or an
 * instrumental break), shown as "♪".
 */
data class LyricLine(val startMs: Long, val text: String) {
    val isGap: Boolean get() = text.isBlank()
}

/**
 * A song's lyrics as the sheet shows them: [synced] lines carry start times (the current one is
 * highlighted and a tap seeks there), plain ones do not. [source] names where they came from
 * ("LRCLIB", or YouTube's provider such as "LyricFind"); [credit] is the line under them.
 * [instrumental]: LRCLIB marks the track as having no words.
 */
data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val source: String,
    val credit: String,
    val instrumental: Boolean = false
) {
    /** Start times of the lines (synced lyrics), for the page's line reporting and [LyricsLines.indexAt]. */
    val times: LongArray by lazy { LongArray(lines.size) { lines[it].startMs } }

    companion object {
        const val LRCLIB = "LRCLIB"
        const val LRCLIB_CREDIT = "Lyrics from LRCLIB"
        /** YouTube Music's answer without a provider named. */
        const val YOUTUBE_MUSIC = "YouTube Music"
        const val YOUTUBE_CREDIT = "Lyrics from YouTube Music"

        fun instrumental(source: String, credit: String) = Lyrics(emptyList(), synced = false, source = source, credit = credit, instrumental = true)
    }
}

/**
 * The song lyrics are looked up for: its YouTube id, title, artist (as the player or the
 * download knows them; [LyricsMatch] cleans them) and length in seconds (0: not known).
 */
data class LyricsSong(val videoId: String, val title: String, val artist: String, val durationSec: Int)

/**
 * What YouTube Music's page already knows about a song from its watch-next answer (shield.js
 * `onLyricsInfo`, no request of the app's own): its own title and artist (cleaner than a music
 * video's), its length (0: not known), the browse id of its Lyrics tab (`MPLYt_...`, "" if none)
 * and whether that tab can be opened ([hasLyrics] false: YouTube has no lyrics for it).
 */
data class YtmLyricsHint(
    val videoId: String,
    val title: String = "",
    val artist: String = "",
    val durationSec: Int = 0,
    val lyricsId: String = "",
    val hasLyrics: Boolean = true
)

/** How a lookup ended. */
sealed interface LyricsResult {
    data class Found(val lyrics: Lyrics) : LyricsResult
    /** Nobody has lyrics for this song (remembered for a week). */
    data object NotFound : LyricsResult
    /** No connection, and nothing saved for this song. */
    data object NoConnection : LyricsResult
    /** No answer this time ([busy]: LRCLIB asked the app to wait); not remembered, the user can try again. */
    data class Failed(val busy: Boolean = false) : LyricsResult
}

object LyricsLines {
    /**
     * Highlight a line this much before its time: the page reports the playing position about 4
     * times a second, so without it a line would light up up to 250 ms late.
     */
    const val LEAD_MS = 200L

    /** The line playing at [positionMs] (the last one started), or -1 before the first. */
    fun indexAt(times: LongArray, positionMs: Long): Int {
        var lo = 0
        var hi = times.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= positionMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }
}

/**
 * Reads LRC text (LRCLIB's `syncedLyrics`): `[mm:ss.xx] text` lines, with any number of digits
 * after a point, colon or comma (or none; the first three are milliseconds), several time tags
 * on one line (a chorus sung twice), `[offset:±ms]` (positive
 * shows lines earlier, as the format says), metadata tags (`[ar:...]`, `[ti:...]`) and word times
 * (`<mm:ss.xx>`, left out). Lines are sorted by time; a blank line is a gap, kept once (two gaps
 * in a row are one) and dropped when a sung line starts at the same time.
 */
object LrcParser {
    private val TIME = Regex("""^\[(\d{1,3}):(\d{1,2})(?:[.:,](\d+))?]""")
    private val OFFSET = Regex("""^\s*\[offset:\s*([+-]?\d+)\s*]\s*$""", RegexOption.IGNORE_CASE)
    private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:,]\d+)?>""")

    fun parse(text: String?): List<LyricLine> {
        if (text.isNullOrBlank()) return emptyList()
        val rawLines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var offset = 0L
        rawLines.forEach { line -> OFFSET.find(line)?.let { offset = it.groupValues[1].toLongOrNull() ?: 0L } }
        val out = ArrayList<LyricLine>()
        for (raw in rawLines) {
            var rest = raw.trim()
            val times = ArrayList<Long>(2)
            while (true) {
                val m = TIME.find(rest) ?: break
                times += toMs(m)
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            if (times.isEmpty()) continue   // metadata, offset or a line without a time
            val words = WORD_TIME.replace(rest, "").replace(Regex("\\s+"), " ").trim()
            val gapText = if (words == "♪" || words == "♫") "" else words
            times.forEach { t -> out += LyricLine((t - offset).coerceAtLeast(0L), gapText) }
        }
        return tidy(out)
    }

    /** Sorted by time; gaps at the time of a sung line, and a gap after a gap, are dropped. */
    internal fun tidy(lines: List<LyricLine>): List<LyricLine> {
        val sorted = lines.withIndex().sortedWith(compareBy({ it.value.startMs }, { it.index })).map { it.value }
        val sungAt = sorted.filter { !it.isGap }.mapTo(HashSet()) { it.startMs }
        val out = ArrayList<LyricLine>(sorted.size)
        for (line in sorted) {
            if (line.isGap) {
                if (line.startMs in sungAt) continue
                if (out.lastOrNull()?.isGap == true) continue
            }
            out += line
        }
        return out
    }

    private fun toMs(m: MatchResult): Long {
        val minutes = m.groupValues[1].toLong()
        val seconds = m.groupValues[2].toLong()
        // A fraction of a second: ".5" is 500 ms, ".05" 50, ".345678" 345 (the rest is finer than a frame).
        val fraction = m.groupValues[3]
        val ms = if (fraction.isEmpty()) 0L else fraction.take(3).padEnd(3, '0').toLong()
        return minutes * 60_000L + seconds * 1000L + ms
    }

    /** Plain lyrics: one line each, blank lines kept as the gaps between verses, no times. */
    fun plain(text: String?): List<LyricLine> {
        if (text.isNullOrBlank()) return emptyList()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { it.trim() }
        val out = ArrayList<LyricLine>(lines.size)
        for (line in lines) {
            if (line.isEmpty() && (out.isEmpty() || out.last().text.isEmpty())) continue
            out += LyricLine(-1L, line)
        }
        while (out.isNotEmpty() && out.last().text.isEmpty()) out.removeAt(out.lastIndex)
        return out
    }
}
