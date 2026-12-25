package com.example.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** What LRCLIB is asked for: the cleaned title, the first credited artist and the version words. */
data class LyricsQuery(val title: String, val artist: String, val durationSec: Int, val tags: Set<String>)

/** One LRCLIB record (`/api/get` answers one, `/api/search` a list). */
data class LrclibRecord(
    val trackName: String,
    val artistName: String,
    val durationSec: Double,
    val instrumental: Boolean,
    val plainLyrics: String,
    val syncedLyrics: String
)

/**
 * How a YouTube title and channel become an LRCLIB query, and which LRCLIB record is the same
 * recording. Written for this app (not taken from another app's code); the idea is the usual one:
 *  - Title: "(feat. X)", "[ft. X]", a trailing "feat. X", packaging in brackets or after " - "
 *    ("Official Video", "Lyric Video", "Visualizer", "HD", "MV", "Remastered 2011", "From 'Film'")
 *    and an "Artist - " in front are dropped. Version words (live, remix, acoustic, sped up,
 *    instrumental, karaoke, 8D...) are dropped from the title too but kept as [LyricsQuery.tags]:
 *    they are other recordings, whose record must carry the same words.
 *  - Artist: " - Topic" and "VEVO" go; the first credited artist is kept (split at commas, feat.,
 *    ft., featuring, x, vs. and "with"; "&" stays: "Simon & Garfunkel" is one artist, and LRCLIB
 *    answered "Simon" with another artist's record, measured 25 Dec 2026).
 *  - A record is the song when its cleaned title equals ours, its version words are ours, its
 *    first artist is ours (or its credit names ours, or every name of our "A & B") and its length
 *    is within [MAX_GAP_S] seconds.
 */
object LyricsMatch {
    /** LRCLIB's `/api/get` accepts about 2 s either way; a little more here, never 10. */
    const val MAX_GAP_S = 4

    /**
     * Words of packaging ("Official Music Video", "Lyric Video", "HD", "Audio Only"): a part made
     * only of these (and years) is not the song's name. One other word ("Video Games") and it is.
     */
    private val PACKAGING_WORDS = setOf(
        "official", "oficial", "video", "videoclip", "audio", "music", "lyric", "lyrics", "visualizer", "visualiser",
        "hd", "4k", "hq", "mv", "m", "v", "explicit", "clean", "color", "colour", "coded", "performance", "mono",
        "stereo", "single", "album", "full", "version", "only", "topic", "original", "mix", "high", "quality", "new"
    )

    /** Version words: another recording (kept as a tag, must match). Multi-word ones first. */
    private val VERSION_TAGS = linkedMapOf(
        "sped up" to "sped up", "speed up" to "sped up", "slowed" to "slowed", "reverb" to "reverb",
        "a cappella" to "acapella", "acapella" to "acapella", "radio edit" to "radio edit",
        "extended" to "extended", "live" to "live", "remix" to "remix", "acoustic" to "acoustic",
        "unplugged" to "acoustic", "instrumental" to "instrumental", "karaoke" to "karaoke", "8d" to "8d",
        "nightcore" to "nightcore", "demo" to "demo", "cover" to "cover", "orchestral" to "orchestral",
        "piano version" to "piano"
    )

    private val FEAT = Regex("""^(feat\.?|ft\.?|featuring|with)\s""", RegexOption.IGNORE_CASE)
    private val TRAILING_FEAT = Regex("""\s+(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
    private val BRACKETS = Regex("""[(\[【「]([^)\]】」]*)[)\]】」]""")
    // Not "/" (AC/DC), and "x" only in lower case ("Lil Nas X feat. ..." is Lil Nas X).
    private val ARTIST_SPLIT = Regex("""\s*,\s*|\s+(?:feat\.?|ft\.?|featuring|(?-i:x)|vs\.?|with)\s+|\s*;\s*""", RegexOption.IGNORE_CASE)
    private val DASHES = Regex("""\s+[-–—|]\s+""")

    /** The query for [song]: its title cleaned, its first artist, its length and version words. */
    fun query(song: LyricsSong): LyricsQuery {
        var title = song.title.replace(Regex("\\s+"), " ").trim()
        var artist = cleanArtist(song.artist)
        // "Artist - Title": the artist in front (a music video's title) goes; with a VEVO or
        // unknown channel, the part in front is the artist.
        val dash = DASHES.find(title)
        if (dash != null) {
            val left = title.substring(0, dash.range.first).trim()
            val right = title.substring(dash.range.last + 1).trim()
            val leftKey = key(firstArtist(left))
            val artistKey = key(artist)
            val sameArtist = leftKey.isNotEmpty() && artistKey.isNotEmpty() &&
                (leftKey == artistKey || leftKey.replace(" ", "") == artistKey.replace(" ", "") ||
                    key(left).contains(artistKey) || artistKey.contains(leftKey))
            val vevo = song.artist.trim().endsWith("VEVO", ignoreCase = true) || artist.isBlank()
            // "Song - Remastered 2011" or "Song - Live" is not "Artist - Song" (brackets aside:
            // "Artist - Song (Official Video)" is). Only a part made of nothing but such words:
            // "Oasis - Live Forever" and "Queen - Bohemian Rhapsody - Remastered 2011" are.
            val rightFirst = BRACKETS.replace(DASHES.split(right).first(), "").trim()
            if (rightFirst.isNotEmpty() && !onlyVersionOrPackaging(rightFirst) && (sameArtist || vevo)) {
                title = right
                if (vevo || artist.isBlank()) artist = cleanArtist(left)
            }
        }
        val tags = LinkedHashSet<String>()
        title = cleanTitle(title, tags)
        return LyricsQuery(title, firstArtist(artist), song.durationSec, tags)
    }

    /** A title without packaging and featured artists; version words are added to [tags]. */
    fun cleanTitle(title: String, tags: MutableSet<String> = HashSet()): String {
        var t = title.replace(Regex("\\s+"), " ").trim()
        // Bracketed parts: drop credits, packaging and version words; keep the rest ("(Part 2)").
        t = BRACKETS.replace(t) { m ->
            val inner = m.groupValues[1].trim()
            when {
                inner.isEmpty() -> ""
                FEAT.containsMatchIn("$inner ") -> ""
                versionTag(inner)?.let { tags += it; true } == true -> ""
                isPackaging(inner) -> ""
                else -> m.value
            }
        }
        t = TRAILING_FEAT.replace(t, "")
        // " - Remastered 2011", " - Live at Wembley", " - From 'Film'": the same, after a dash.
        while (true) {
            val dash = DASHES.findAll(t).lastOrNull() ?: break
            val suffix = t.substring(dash.range.last + 1).trim()
            val tag = versionTag(suffix)
            if (tag != null) tags += tag else if (!isPackaging(suffix)) break
            t = t.substring(0, dash.range.first)
        }
        return t.replace(Regex("\\s+"), " ").trim().trimEnd('-', '–', '—', ':', '|').trim().ifEmpty { title.trim() }
    }

    /** A channel or credit without " - Topic", "VEVO" and "Official". */
    fun cleanArtist(artist: String): String {
        var a = artist.replace(Regex("\\s+"), " ").trim()
        a = a.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
        a = a.replace(Regex("""\s*VEVO$""", RegexOption.IGNORE_CASE), "")
        a = a.replace(Regex("""\s+Official$""", RegexOption.IGNORE_CASE), "")
        return a.trim()
    }

    /** The first credited artist of [artist] (cleaned); "&" is part of a name. */
    fun firstArtist(artist: String): String {
        val cleaned = cleanArtist(artist)
        val first = ARTIST_SPLIT.split(cleaned).firstOrNull { it.isNotBlank() } ?: cleaned
        return TRAILING_FEAT.replace(first, "").trim()
    }

    /**
     * [part] (a bracket's content or what follows " - ") only packages the song: packaging words
     * and years, a remaster, or where it comes from ("From 'Frozen'", "... Soundtrack").
     */
    private fun isPackaging(part: String): Boolean {
        val k = key(part)
        if (k.isEmpty()) return true
        if (k.contains("remaster") || k.startsWith("from ") || k.contains("soundtrack") || k == "ost") return true
        return k.split(' ').all { it in PACKAGING_WORDS || YEAR.matches(it) }
    }

    private val YEAR = Regex("""^(19|20)\d\d$""")

    /** Words that only package a song besides [PACKAGING_WORDS] (in a part on its own after " - "). */
    private val MORE_PACKAGING = setOf("remaster", "remastered", "soundtrack", "ost", "edit", "edition", "deluxe")

    /**
     * [part] is nothing but version and packaging words and years ("Live", "Remastered 2011",
     * "Acoustic Version", "From 'Frozen'"), not a song's name that has one of them in it ("Live
     * Forever", "Live And Let Die"): whole words, unlike [isPackaging] and [versionTag].
     */
    private fun onlyVersionOrPackaging(part: String): Boolean {
        var k = " " + key(part) + " "
        if (k.isBlank() || k.startsWith(" from ")) return true
        // Version phrases first ("sped up", "radio edit"), so their words need not be packaging.
        for (word in VERSION_TAGS.keys) {
            while (k.contains(" $word ")) k = k.replace(" $word ", " ")
        }
        return k.trim().split(' ').all { it.isEmpty() || it in PACKAGING_WORDS || it in MORE_PACKAGING || YEAR.matches(it) }
    }

    /** The version word in [part] ("Live at Wembley" -> "live"), or null. */
    private fun versionTag(part: String): String? {
        val k = " " + key(part) + " "
        for ((word, tag) in VERSION_TAGS) {
            if (k.contains(" $word ")) return tag
        }
        return null
    }

    /** Lower case, no accents or punctuation, single spaces: for comparing names. */
    fun key(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace("&", " and ")
            .replace("’", "'")
            .replace("'", "")
        return decomposed.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    /** LRCLIB's `/api/get` address for [q]. */
    fun getUrl(base: String, q: LyricsQuery): String {
        val sb = StringBuilder("$base/api/get?track_name=").append(enc(q.title)).append("&artist_name=").append(enc(q.artist))
        if (q.durationSec > 0) sb.append("&duration=").append(q.durationSec)
        return sb.toString()
    }

    /** LRCLIB's `/api/search` address for [q] (title and artist fields, not the free `q`). */
    fun searchUrl(base: String, q: LyricsQuery): String =
        "$base/api/search?track_name=${enc(q.title)}&artist_name=${enc(q.artist)}"

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun parseRecord(o: JSONObject?): LrclibRecord? {
        if (o == null) return null
        return LrclibRecord(
            trackName = o.optString("trackName").ifBlank { o.optString("name") },
            artistName = o.optString("artistName"),
            durationSec = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it },
            instrumental = o.optBoolean("instrumental"),
            plainLyrics = if (o.isNull("plainLyrics")) "" else o.optString("plainLyrics"),
            syncedLyrics = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics")
        )
    }

    fun parseRecords(json: String): List<LrclibRecord> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { parseRecord(array.optJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }

    /** [record]'s length is ours (within [MAX_GAP_S]); an unknown length on either side passes. */
    fun durationFits(record: LrclibRecord, q: LyricsQuery): Boolean =
        q.durationSec <= 0 || record.durationSec <= 0.0 || abs(record.durationSec - q.durationSec) <= MAX_GAP_S

    /** [record] is the same song and recording as [q] (title, version words, artist, length). */
    fun sameSong(record: LrclibRecord, q: LyricsQuery): Boolean {
        val tags = LinkedHashSet<String>()
        val title = cleanTitle(record.trackName, tags)
        if (key(title) != key(q.title) || tags != q.tags) return false
        val ours = key(q.artist)
        val theirs = key(firstArtist(record.artistName))
        val artistOk = ours.isEmpty() || theirs == ours || key(record.artistName).let { full ->
            (" $full ").contains(" $ours ")
        } || namesAll(record.artistName, q.artist)
        return artistOk && durationFits(record, q)
    }

    /** Every credit separator, "&" included (only for comparing whole credits, see [namesAll]). */
    private val CREDIT_SPLIT = Regex("""\s*[,;&]\s*|\s+(?:feat\.?|ft\.?|featuring|(?-i:x)|vs\.?|with)\s+""", RegexOption.IGNORE_CASE)

    private fun creditParts(credit: String): Set<String> =
        CREDIT_SPLIT.split(cleanArtist(credit)).mapNotNullTo(LinkedHashSet()) { key(it).ifEmpty { null } }

    /**
     * A collaboration credited the other way: ours is "A & B" (YouTube Music's byline; "&" is kept
     * in [firstArtist]) and the record says "A, B" or "A feat. B". Every one of our names must be in
     * the record's credit: a record by "Simon" alone is not "Simon & Garfunkel".
     */
    private fun namesAll(recordCredit: String, ourCredit: String): Boolean {
        val ours = creditParts(ourCredit)
        return ours.size > 1 && creditParts(recordCredit).containsAll(ours)
    }

    /**
     * The best record of a search for [q]: the same song ([sameSong]), with times before without,
     * then the closest length, then LRCLIB's order. Records without any lyrics count only when
     * marked instrumental. Null when none fits.
     */
    fun pick(records: List<LrclibRecord>, q: LyricsQuery): LrclibRecord? =
        records.withIndex()
            .filter { (_, r) -> (r.syncedLyrics.isNotBlank() || r.plainLyrics.isNotBlank() || r.instrumental) && sameSong(r, q) }
            .sortedWith(
                compareBy<IndexedValue<LrclibRecord>>(
                    { if (it.value.syncedLyrics.isNotBlank()) 0 else 1 },
                    { if (q.durationSec > 0 && it.value.durationSec > 0) abs(it.value.durationSec - q.durationSec) else 0.0 },
                    { it.index }
                )
            )
            .firstOrNull()?.value
}
