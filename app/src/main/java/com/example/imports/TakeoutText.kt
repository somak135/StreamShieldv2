package com.example.imports

import com.example.data.BuiltInPlaylist
import com.example.data.SubscriptionFeedClient
import java.io.Reader
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Takeout's CSV files, recognised by their rows, not their (translated) names and headers:
 *
 * - subscriptions.csv: channel id, channel address, channel title, always in that order (NewPipe
 *   and Invidious rely on it too); the header is in the account's language ("Kanal-ID,Kanal-URL,
 *   Kanaltitel"), so columns are taken by position.
 * - A playlist's videos (`<name>-videos.csv`): video id and the time it was added.
 * - Older exports: one file per playlist in two blocks, the playlist's details, a blank line,
 *   then its videos.
 * - playlists.csv: the list of playlists; tells which one is Watch later (WL) or Liked (LL).
 * - music library songs.csv: songs without video ids; only counted.
 */
internal object TakeoutCsv {
    private val PLAYLIST_ID = Regex("^(WL|LL|LM|[A-Za-z0-9_-]{12,})$")
    private val TIMESTAMP = Regex("\\d{4}-\\d{2}-\\d{2}")

    /** Takeout's names for the built-in lists (English verified; the others are a best guess and only a fallback to playlists.csv). */
    private val WATCH_LATER_NAMES = setOf("watch later", "später ansehen", "ver más tarde", "à regarder plus tard", "assistir mais tarde", "guarda più tardi")
    private val LIKED_NAMES = setOf("liked videos")

    fun read(reader: Reader, name: String, sink: ImportSink) {
        val csv = CsvReader(reader)
        val header = nextNonBlank(csv) ?: return
        val first = nextNonBlank(csv) ?: return
        val cells = first.map { it.trim() }
        when {
            YouTubeRefs.CHANNEL_ID.matches(cells[0]) && cells.getOrNull(1).orEmpty().contains(cells[0]) -> {
                sink.add(ImportItem.From(ImportSource.TAKEOUT))
                var row: List<String>? = first
                while (row != null) {
                    subscription(row)?.let(sink::add)
                    row = nextNonBlank(csv)
                }
            }
            YouTubeRefs.VIDEO_ID.matches(cells[0]) && header.size <= 3 &&
                (cells.size == 1 || cells[1].isBlank() || TIMESTAMP.containsMatchIn(cells[1])) -> {
                sink.add(ImportItem.From(ImportSource.TAKEOUT))
                val playlist = playlistName(name)
                val builtIn = builtInByName(playlist)
                val shown = builtIn?.title ?: playlist
                sink.add(ImportItem.Playlist(shown, builtIn?.name))
                var row: List<String>? = first
                while (row != null) {
                    entry(row, shown, builtIn?.name)?.let(sink::add)
                    row = nextNonBlank(csv)
                }
            }
            header.size >= 4 && PLAYLIST_ID.matches(cells[0]) -> {
                sink.add(ImportItem.From(ImportSource.TAKEOUT))
                val second = csv.next()
                if (second != null && second.isEmpty()) {
                    twoBlocks(header, cells, csv, name, sink)
                } else {
                    val titleCol = header.indexOfFirst { it.contains("title", ignoreCase = true) }.takeIf { it >= 0 } ?: 2
                    var row: List<String>? = first
                    var next: List<String>? = second
                    while (row != null) {
                        val id = row[0].trim()
                        val title = row.getOrNull(titleCol)?.trim().orEmpty()
                        if (PLAYLIST_ID.matches(id) && title.isNotBlank()) sink.add(ImportItem.PlaylistIndex(id, title))
                        row = next?.takeIf { it.isNotEmpty() } ?: nextNonBlank(csv)
                        next = null
                    }
                }
            }
            name.contains("music", ignoreCase = true) && cells.none { YouTubeRefs.VIDEO_ID.matches(it) } -> {
                var n = 1
                while (nextNonBlank(csv) != null) n++
                sink.add(ImportItem.Skip(SkipReason.SONG_WITHOUT_ID, n))
            }
            else -> {
                // Another kind of CSV (comments, the user's own channel and videos): not imported.
            }
        }
    }

    /** A subscriptions row: id at 0, title at 2 (any `UC…` cell when the first is not one). */
    private fun subscription(row: List<String>): ImportItem? {
        val cells = row.map { it.trim() }
        if (YouTubeRefs.CHANNEL_ID.matches(cells[0])) return ImportItem.Subscription(cells[0], cells.getOrNull(2).orEmpty())
        val i = cells.indexOfFirst { YouTubeRefs.CHANNEL_ID.matches(it) }
        if (i < 0) return null
        val title = cells.withIndex().firstOrNull { it.index != i && it.value.isNotBlank() && "youtube.com" !in it.value && !YouTubeRefs.CHANNEL_ID.matches(it.value) }?.value
        return ImportItem.Subscription(cells[i], title.orEmpty())
    }

    private fun entry(row: List<String>, playlist: String, builtIn: String?): ImportItem? {
        val id = row[0].trim()
        if (!YouTubeRefs.VIDEO_ID.matches(id)) return null
        return ImportItem.PlaylistEntry(playlist, builtIn, id, addedAt = time(row.getOrNull(1).orEmpty()))
    }

    /** Older exports: `Playlist Id,…,Title,Description,Visibility` + one row, a blank line, `Video Id,Time Added` + rows. */
    private fun twoBlocks(header: List<String>, details: List<String>, csv: CsvReader, name: String, sink: ImportSink) {
        val titleCol = header.indexOfFirst { it.contains("title", ignoreCase = true) }.takeIf { it in details.indices }
            ?: (details.size - 3).takeIf { it >= 0 }
        val id = details[0]
        val builtIn = when (id) {
            "WL" -> BuiltInPlaylist.WATCH_LATER
            "LL", "LM" -> BuiltInPlaylist.LIKED
            else -> null
        }
        val title = builtIn?.title ?: titleCol?.let { details.getOrNull(it)?.trim() }?.takeIf { it.isNotBlank() } ?: playlistName(name)
        sink.add(ImportItem.Playlist(title, builtIn?.name))
        var row = nextNonBlank(csv)
        while (row != null) {
            entry(row, title, builtIn?.name)?.let(sink::add)
            row = nextNonBlank(csv)
        }
    }

    private fun builtInByName(name: String): BuiltInPlaylist? {
        val lower = name.trim().lowercase(Locale.ROOT)
        return when (lower) {
            in WATCH_LATER_NAMES -> BuiltInPlaylist.WATCH_LATER
            in LIKED_NAMES -> BuiltInPlaylist.LIKED
            else -> null
        }
    }

    /** "Watch later-videos.csv" → "Watch later" (the last "-word" is Takeout's, maybe translated). */
    fun playlistName(entryName: String): String {
        var base = entryName.substringAfterLast('/').substringAfterLast('\\')
        if (base.endsWith(".csv", ignoreCase = true)) base = base.dropLast(4)
        val dash = base.lastIndexOf('-')
        if (dash > 0) {
            val tail = base.substring(dash + 1)
            if (tail.isNotEmpty() && tail.length <= 20 && tail.none { it.isWhitespace() }) base = base.substring(0, dash)
        }
        return base.trim().ifBlank { "Playlist" }
    }

    private fun time(text: String): Long {
        val t = text.trim()
        if (t.isEmpty()) return 0L
        // "2018-04-24T09:05:28+00:00" and the older "2018-04-24 09:05:28 UTC".
        return SubscriptionFeedClient.parseIso8601(t.replace(' ', 'T').removeSuffix("TUTC").let { if (it.length == 19) it + "Z" else it })
    }

    private fun nextNonBlank(csv: CsvReader): List<String>? {
        while (true) {
            val row = csv.next() ?: return null
            if (row.any { it.isNotBlank() }) return row
        }
    }
}

/**
 * Takeout's watch-history.html (the default format). Each entry is a `div.outer-cell`; its first
 * content cell is "<words> <a href=watch?v=…>Title</a><br><a href=channel/…>Channel</a><br><time>",
 * so the title is the link's text, whatever the language. The time is written out in the
 * account's language: numeric forms, English (month or day first) and months written as words in
 * the main European languages and Russian are read ([parseTime]); others leave the entry without
 * a time (it then goes to the bottom of History, in the file's order). Read cell by cell, never whole.
 */
internal object TakeoutHtml {
    private const val CELL = "<div class=\"outer-cell"
    private val ANCHOR = Regex("<a\\s[^>]*href=\"([^\"]*)\"[^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("<[^>]+>")
    private val BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    fun read(reader: Reader, sink: ImportSink) {
        val buf = CharArray(16384)
        val text = StringBuilder()
        var announced = false
        while (true) {
            val n = reader.read(buf)
            if (n > 0) text.append(buf, 0, n)
            // Every complete cell (up to the start of the next one).
            while (true) {
                val start = text.indexOf(CELL)
                if (start < 0) {
                    // No cell in sight: keep only a tail that could hold the start of the marker.
                    if (text.length > CELL.length) text.delete(0, text.length - CELL.length)
                    break
                }
                val next = text.indexOf(CELL, start + CELL.length)
                if (next < 0) {
                    if (start > 0) text.delete(0, start)
                    // A cell larger than this is not an entry; dropped.
                    if (text.length > MAX_CELL && n > 0) text.setLength(0)
                    break
                }
                if (!announced) { announced = true; sink.add(ImportItem.From(ImportSource.TAKEOUT)) }
                cell(text.substring(start, next), sink)
                text.delete(0, next)
            }
            if (n < 0) break
        }
        val last = text.indexOf(CELL)
        if (last >= 0) {
            if (!announced) sink.add(ImportItem.From(ImportSource.TAKEOUT))
            cell(text.substring(last), sink)
        }
    }

    private const val MAX_CELL = 1 shl 20

    private fun cell(html: String, sink: ImportSink) {
        val header = html.substringAfter("mdl-typography--title\">", "").substringBefore('<')
        // Another Google product's entry ("My Activity" exports): not ours, not counted.
        if (header.isNotBlank() && !header.contains("YouTube", ignoreCase = true)) return
        val contentStart = html.indexOf("content-cell")
        if (contentStart < 0) return
        val content = html.substring(html.indexOf('>', contentStart) + 1).substringBefore("</div>")
        val caption = html.substringAfter("mdl-typography--caption", "")
        if ("Google Ads" in caption) return sink.add(ImportItem.Skip(SkipReason.AD))
        val anchors = ANCHOR.findAll(content).toList()
        val segments = content.split(BR).map { decode(it.replace(TAG, "")).trim() }.filter { it.isNotEmpty() }
        val time = segments.lastOrNull()?.let { parseTime(it) } ?: 0L
        val link = anchors.firstOrNull() ?: return sink.add(ImportItem.Skip(SkipReason.REMOVED))
        when (val ref = YouTubeRefs.classify(decode(link.groupValues[1]))) {
            is YouTubeRef.Video -> {
                val channel = anchors.getOrNull(1)
                val title = decode(link.groupValues[2].replace(TAG, "")).trim()
                // A video removed or made private before the export: the link's text is its address, and no channel.
                val address = TitleCleaner.namesAddress(title, ref.id)
                if (address && channel == null) return sink.add(ImportItem.Skip(SkipReason.REMOVED))
                sink.add(
                    ImportItem.Watch(
                        videoId = ref.id,
                        title = if (address) "" else title,
                        channelId = channel?.let { YouTubeRefs.channelId(decode(it.groupValues[1])) }.orEmpty(),
                        channelName = channel?.let { decode(it.groupValues[2].replace(TAG, "")).trim() }.orEmpty(),
                        time = time,
                        music = ref.music || header.contains("Music", ignoreCase = true),
                        short = ref.short
                    )
                )
            }
            // YouTube Music's searches stay out of Home's (YouTube's) search history.
            is YouTubeRef.Search -> sink.add(
                if (ref.music || header.contains("Music", ignoreCase = true)) ImportItem.Skip(SkipReason.MUSIC_SEARCH)
                else ImportItem.Search(ref.query, time)
            )
            else -> sink.add(ImportItem.Skip(SkipReason.NOT_A_VIDEO))
        }
    }

    private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    fun decode(text: String): String = ENTITY.replace(text) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> when (e) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                "nbsp", "emsp", "ensp", "thinsp" -> " "
                else -> m.value
            }
        }
    }

    /** "PM", "pm", "p. m." (optional: most languages write 24-hour times). */
    private const val AM_PM = "(?:([AaPp])\\.?\\s?[Mm]\\.?(?=\\s|$)\\s*)?"
    /** en-US: "Mar 8, 2018, 5:14:40 PM CET". */
    private val MONTH_DAY_YEAR = Regex("^(\\p{L}+)\\.? (\\d{1,2}), (\\d{4}),? (\\d{1,2}):(\\d{2}):(\\d{2})\\s*$AM_PM(.*)$")
    /**
     * Day first with the month as a word: en-GB "8 Mar 2018, 17:14:40 GMT", en-IN "8 Mar 2018,
     * 5:14:40 pm IST", fr "8 mars 2018, 17:14:40", es "8 mar 2018", pt "8 de mar. de 2018",
     * ru "8 мар. 2018 г., 17:14:40" (the month is read by [monthOf]).
     */
    private val DAY_MONTH_WORD_YEAR =
        Regex("^(\\d{1,2})\\.?\\s+(?:de\\s+)?(\\p{L}+)\\.?\\s+(?:de\\s+)?(\\d{4})(?:\\s*г\\.)?,?\\s+(\\d{1,2}):(\\d{2}):(\\d{2})\\s*$AM_PM(.*)$")
    private val DAY_MONTH_YEAR = Regex("^(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4}),?\\s+(\\d{1,2}):(\\d{2}):(\\d{2})\\s*(.*)$")
    private val YEAR_MONTH_DAY = Regex("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})[ ,T]+(\\d{1,2}):(\\d{2}):(\\d{2})\\s*(.*)$")

    /** Month words that their first three letters would mistake (French "juin" and "juil."). */
    private val MONTH_WORDS = mapOf(
        "juin" to 5, "juil" to 6, "juillet" to 6, "june" to 5, "july" to 6, "juni" to 5, "juli" to 6
    )

    /**
     * Months by their first three letters (lower case), in the languages whose Takeout writes
     * them as words: English, French, Spanish, Italian, Portuguese, German, Dutch, Swedish,
     * Danish, Norwegian, Polish, Turkish, Indonesian and Russian (CLDR's short month names).
     */
    private val MONTH_PREFIXES: Map<String, Int> = listOf(
        listOf("jan", "ene", "gen", "sty", "oca", "янв"),
        listOf("feb", "fév", "fev", "lut", "şub", "фев"),
        listOf("mar", "mär", "mrt", "мар"),
        listOf("apr", "avr", "abr", "kwi", "nis", "апр"),
        listOf("may", "mai", "mag", "mei", "maj", "мая", "май"),
        listOf("jun", "giu", "cze", "haz", "июн"),
        listOf("jul", "lug", "lip", "tem", "июл"),
        listOf("aug", "aoû", "ago", "sie", "ağu", "agu", "agt", "авг"),
        listOf("sep", "set", "wrz", "eyl", "сен"),
        listOf("oct", "okt", "ott", "out", "paź", "eki", "окт"),
        listOf("nov", "lis", "kas", "ноя"),
        listOf("dec", "déc", "dic", "dez", "gru", "ara", "des", "дек")
    ).flatMapIndexed { month, names -> names.map { it to month } }.toMap()

    /** The month (0-11) a word names ("Mar", "Sept", "mars", "févr", "мар"), or -1. */
    private fun monthOf(word: String): Int {
        val w = word.lowercase(Locale.ROOT).trimEnd('.')
        MONTH_WORDS[w]?.let { return it }
        if (w.length < 3) return -1
        return MONTH_PREFIXES[w.substring(0, 3)] ?: -1
    }

    /** A 12-hour clock's hour (with "AM"/"PM", [amPm] "A" or "P") on the 24-hour clock. */
    private fun hourOf(hour: Int, amPm: String): Int = when {
        amPm.isEmpty() -> hour
        amPm.equals("P", ignoreCase = true) -> hour % 12 + 12
        else -> hour % 12
    }
    /** Time zone names Takeout writes after the time (hours from UTC). */
    private val ZONES = mapOf(
        "UTC" to 0.0, "GMT" to 0.0, "WET" to 0.0, "WEST" to 1.0, "BST" to 1.0, "CET" to 1.0, "CEST" to 2.0, "MEZ" to 1.0, "MESZ" to 2.0,
        "EET" to 2.0, "EEST" to 3.0, "MSK" to 3.0, "IST" to 5.5, "JST" to 9.0, "KST" to 9.0, "AEST" to 10.0, "AEDT" to 11.0,
        "PST" to -8.0, "PDT" to -7.0, "MST" to -7.0, "MDT" to -6.0, "CST" to -6.0, "CDT" to -5.0, "EST" to -5.0, "EDT" to -4.0
    )

    /**
     * A Takeout time ("Mar 8, 2018, 5:14:40 PM CET", "8 Mar 2018, 17:14:40 GMT", "08.03.2018,
     * 17:14:40 MEZ", "2018/03/08 17:14:40 JST", "8 mars 2018, 17:14:40 UTC+1"), or 0.
     */
    fun parseTime(raw: String): Long {
        val t = raw.replace('\u202F', ' ').replace('\u00A0', ' ').trim()
        MONTH_DAY_YEAR.find(t)?.let { m ->
            val g = m.groupValues
            val month = monthOf(g[1]).takeIf { it >= 0 } ?: return 0L
            return at(g[3].toInt(), month, g[2].toInt(), hourOf(g[4].toInt(), g[7]), g[5].toInt(), g[6].toInt(), g[8])
        }
        DAY_MONTH_WORD_YEAR.find(t)?.let { m ->
            val g = m.groupValues
            val month = monthOf(g[2]).takeIf { it >= 0 } ?: return 0L
            return at(g[3].toInt(), month, g[1].toInt(), hourOf(g[4].toInt(), g[7]), g[5].toInt(), g[6].toInt(), g[8])
        }
        DAY_MONTH_YEAR.find(t)?.let { m ->
            val g = m.groupValues
            return at(g[3].toInt(), g[2].toInt() - 1, g[1].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), g[7])
        }
        YEAR_MONTH_DAY.find(t)?.let { m ->
            val g = m.groupValues
            return at(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), g[7])
        }
        return 0L
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zoneText: String): Long {
        if (month !in 0..11 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..60) return 0L
        val zone = zoneText.trim()
        val offsetHours = ZONES[zone.uppercase(Locale.ROOT)]
        val tz = when {
            offsetHours != null -> TimeZone.getTimeZone("UTC")
            zone.startsWith("GMT") || zone.startsWith("UTC") -> TimeZone.getTimeZone("GMT" + zone.drop(3).ifBlank { "" })
            // An unknown zone name: the phone's own (the export is usually made where one lives).
            else -> TimeZone.getDefault()
        }
        val cal = Calendar.getInstance(tz)
        cal.clear()
        cal.set(year, month, day, hour, minute, second)
        return cal.timeInMillis - ((offsetHours ?: 0.0) * 3_600_000).toLong()
    }
}

/** OPML subscription lists (YouTube's old export, FreeTube, Invidious): channel feed addresses. */
internal object OpmlImport {
    private val OUTLINE = Regex("<outline\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("([a-zA-Z:]+)\\s*=\\s*\"([^\"]*)\"")
    private val FEED_CHANNEL = Regex("(?:channel_id=|/feed/channel/|/channel/)(UC[A-Za-z0-9_-]{22})")
    private const val MAX_CHARS = 20 shl 20

    fun read(reader: Reader, sink: ImportSink) {
        val text = StringBuilder()
        val buf = CharArray(16384)
        while (text.length < MAX_CHARS) {
            val n = reader.read(buf)
            if (n < 0) break
            text.append(buf, 0, n)
        }
        var announced = false
        for (m in OUTLINE.findAll(text)) {
            val attrs = ATTR.findAll(m.value).associate { it.groupValues[1].lowercase(Locale.ROOT) to TakeoutHtml.decode(it.groupValues[2]) }
            val url = attrs["xmlurl"] ?: attrs["htmlurl"] ?: continue
            val id = FEED_CHANNEL.find(url)?.groupValues?.get(1) ?: continue
            if (!announced) { announced = true; sink.add(ImportItem.From(ImportSource.SUBSCRIPTION_LIST)) }
            sink.add(ImportItem.Subscription(id, attrs["title"] ?: attrs["text"].orEmpty()))
        }
    }
}
