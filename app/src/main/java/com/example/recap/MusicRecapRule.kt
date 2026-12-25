package com.example.recap

import com.example.offline.artistKeyOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * One music play from the listening log (`play_events`, this phone's own), as the Recap reads
 * it: when it started, the seconds heard (forward progress while playing, seeks excluded, at
 * most the song's length), whether it reached the end (or 80 %) and its flags (1 interrupted,
 * 2 stalled; [com.example.recommend.PlayInterruptions]).
 */
data class RecapPlay(
    val videoId: String,
    val startedAt: Long,
    val listenedSec: Int,
    val completed: Boolean = false,
    val flags: Int = 0
)

/** What the library knows of a song (its `videos` row). */
data class RecapSongInfo(
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String
)

/**
 * A calendar month ([month] 1-12) or a whole calendar year ([month] 0), in the phone's time zone
 * when the Recap is made.
 */
data class RecapPeriod(val year: Int, val month: Int = 0) {
    init {
        require(month in 0..12) { "month $month" }
    }

    val isYear: Boolean get() = month == 0

    /** "2026-11" or "2026": the card's dismissal and the picture's file name. */
    val key: String get() = if (isYear) "$year" else "$year-${month.toString().padStart(2, '0')}"

    /** "November 2026" or "2026". */
    val label: String get() = if (isYear) "$year" else "${monthName(month)} $year"

    /** "November" or "2026" (the card's title). */
    val shortLabel: String get() = if (isYear) "$year" else monthName(month)

    /** Start (inclusive) and end (exclusive) in ms since 1970, midnight to midnight in [zone]. */
    fun range(zone: ZoneId): Pair<Long, Long> {
        val start = firstDay()
        val end = if (isYear) start.plusYears(1) else start.plusMonths(1)
        return start.atStartOfDay(zone).toInstant().toEpochMilli() to end.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun previous(): RecapPeriod = if (isYear) RecapPeriod(year - 1) else firstDay().minusMonths(1).let { RecapPeriod(it.year, it.monthValue) }

    fun next(): RecapPeriod = if (isYear) RecapPeriod(year + 1) else firstDay().plusMonths(1).let { RecapPeriod(it.year, it.monthValue) }

    /** For ordering: months of a year come before the next year's January; a year sorts as its January. */
    internal val index: Int get() = year * 12 + (if (isYear) 0 else month - 1)

    private fun firstDay(): LocalDate = LocalDate.of(year, if (isYear) 1 else month, 1)

    companion object {
        fun month(year: Int, month: Int) = RecapPeriod(year, month)
        fun year(year: Int) = RecapPeriod(year, 0)

        /** The month (or the year) that holds [at] in [zone]. */
        fun containing(at: Long, zone: ZoneId, year: Boolean = false): RecapPeriod {
            val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            return if (year) RecapPeriod(date.year) else RecapPeriod(date.year, date.monthValue)
        }

        /** [key]'s period, or null. */
        fun parse(key: String): RecapPeriod? {
            val parts = key.split('-')
            val year = parts.getOrNull(0)?.toIntOrNull() ?: return null
            if (parts.size == 1) return RecapPeriod(year)
            val month = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
            return if (parts.size == 2) RecapPeriod(year, month) else null
        }

        private fun monthName(month: Int): String =
            java.time.Month.of(month).getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    }
}

/** A song in a Recap's top songs. */
data class RecapSong(
    val videoId: String,
    val title: String,
    /** The artist as shown ("Artist - Topic" as "Artist"). */
    val artist: String,
    val channelId: String,
    /** Plays that count ([MusicRecapRule.counts]). */
    val plays: Int,
    /** Every second heard, short skips included. */
    val seconds: Long,
    val lastPlayedAt: Long
)

/** An artist in a Recap's top artists. */
data class RecapArtist(
    /** [artistKeyOf]: "Artist" and "Artist - Topic" are one artist. */
    val key: String,
    val name: String,
    /** The channel of the artist's most heard song (its page opens from the Recap). */
    val channelId: String,
    /** The artist's channels, most heard first (a picture is looked up for any of them). */
    val channelIds: List<String>,
    /** The artist's most played song in the period (its cover stands in for a picture). */
    val topVideoId: String,
    val seconds: Long,
    val plays: Int,
    val lastPlayedAt: Long
) {
    val minutes: Long get() = seconds / 60
}

/** One Recap ([MusicRecapRule.build]). */
data class MusicRecap(
    val period: RecapPeriod,
    /** The period is over (else the Recap is "so far"). */
    val complete: Boolean,
    /** Every second of music heard in the period, short skips included. */
    val seconds: Long,
    /** Plays that count ([MusicRecapRule.counts]). */
    val plays: Int,
    /** Different songs with a play that counts. */
    val songs: Int,
    /** Different artists with a play that counts (songs the library has no row for are left out). */
    val artists: Int,
    /** Days (in the phone's time zone) with a play that counts. */
    val days: Int,
    val topSongs: List<RecapSong>,
    val topArtists: List<RecapArtist>,
    /** The day with the most music heard; null without any. */
    val busiestDay: LocalDate?,
    val busiestDaySeconds: Long
) {
    /** Whole minutes heard. */
    val minutes: Long get() = seconds / 60

    /** Enough listening for a Recap: [MusicRecapRule.MIN_PLAYS] plays or [MusicRecapRule.MIN_MINUTES] minutes. */
    val enough: Boolean get() = plays >= MusicRecapRule.MIN_PLAYS || minutes >= MusicRecapRule.MIN_MINUTES
}

/**
 * Music Recap, as agreed with the owner (25 December 2026; the design note "Music Recap",
 * round 7): what this phone played of music in a calendar month or year.
 *
 * - **Source**: this phone's listening log only (`play_events` with `isMusic`: YouTube Music in
 *   the app and downloaded songs). Other synced devices are not counted (their totals carry no
 *   dates), the history imported from other apps has no plays, and nothing is stored: a cleared
 *   history or a sync clear simply gives a smaller Recap.
 * - **Period**: a calendar month or year in the phone's time zone when the Recap is made (a play
 *   belongs to the period it started in; [RecapPeriod.range]). A period not over yet is "so far".
 * - **Minutes**: every second heard in the period, short skips included, in whole minutes.
 * - **A play counts** ([counts]) when the song was heard to the end (or 80 %), or for at least
 *   [PLAY_MIN_SEC] seconds; a play the phone interrupted or that stalled in its first 30 s
 *   (flags [INTERRUPTED], [FAILED]) only from [FLAGGED_PLAY_MIN_SEC] seconds. Skips under 30 s
 *   count in the minutes, not as plays.
 * - **Top songs**: the [TOP] songs with the most plays; ties by seconds heard, then by the latest
 *   play, then by id. **Top artists**: the [TOP] artists with the most seconds heard (an artist's
 *   long mixes count for what was heard, not as one play); ties by plays, then the latest play.
 *   "Artist" and "Artist - Topic" are one artist ([artistKeyOf]). Only artists and songs with a
 *   play that counts are listed; a song the library has no row for (no title) counts in minutes,
 *   plays, songs and days but is not listed and has no artist. An artist known only by its channel
 *   id (the library has no channel name for its songs) counts in the number of artists but is not
 *   listed: an id is no name to show.
 * - **Days** are days with a play that counts; the **biggest day** is the day with the most
 *   seconds heard (ties: the earlier day).
 * - **Enough** for a Recap: at least [MIN_PLAYS] plays or [MIN_MINUTES] minutes.
 * - **The card** on the Music tab ([cardPeriods], [cardPeriod]): in the first [CARD_DAYS] days of a
 *   month, the month before; in January's first days, the year before and then its December (the
 *   December card comes once the year's was dismissed or opened, the next time the Music tab is
 *   shown). Each only when its Recap has enough, until dismissed or opened. The Recap opened from
 *   the Music tab's icon shows the card's period while a card is showing, else this month so far.
 */
object MusicRecapRule {
    const val PLAY_MIN_SEC = 30
    const val FLAGGED_PLAY_MIN_SEC = 60
    /** [com.example.recommend.RecRanker.INTERRUPTED], [com.example.recommend.RecRanker.FAILED]. */
    const val INTERRUPTED = 1
    const val FAILED = 2
    const val MIN_PLAYS = 10
    const val MIN_MINUTES = 30L
    const val TOP = 5
    const val CARD_DAYS = 7

    /** Whether [play] counts as a play (see the rule above). */
    fun counts(play: RecapPlay): Boolean {
        if (play.listenedSec <= 0) return false
        if (play.completed) return true
        if (play.listenedSec < PLAY_MIN_SEC) return false
        val troubled = play.flags and (INTERRUPTED or FAILED) != 0
        return !troubled || play.listenedSec >= FLAGGED_PLAY_MIN_SEC
    }

    private class SongTotals {
        var plays = 0
        var seconds = 0L
        var last = 0L
    }

    /** [period]'s Recap from [plays] (others are ignored) and the library's rows for them ([songs]). */
    fun build(
        plays: List<RecapPlay>,
        songs: Map<String, RecapSongInfo>,
        period: RecapPeriod,
        zone: ZoneId,
        now: Long
    ): MusicRecap {
        val (from, to) = period.range(zone)
        var seconds = 0L
        var counted = 0
        val perSong = HashMap<String, SongTotals>()
        val perDay = HashMap<LocalDate, Long>()
        val playedDays = HashSet<LocalDate>()
        for (p in plays) {
            if (p.startedAt < from || p.startedAt >= to || p.listenedSec <= 0) continue
            seconds += p.listenedSec
            val day = Instant.ofEpochMilli(p.startedAt).atZone(zone).toLocalDate()
            perDay[day] = (perDay[day] ?: 0L) + p.listenedSec
            val totals = perSong.getOrPut(p.videoId) { SongTotals() }
            totals.seconds += p.listenedSec
            if (p.startedAt > totals.last) totals.last = p.startedAt
            if (counts(p)) {
                counted++
                totals.plays++
                playedDays += day
            }
        }

        // Songs the library knows, with their artist.
        val known = perSong.mapNotNull { (id, t) ->
            val info = songs[id]?.takeIf { it.title.isNotBlank() } ?: return@mapNotNull null
            RecapSong(id, info.title.trim(), displayArtist(info.channelName), info.channelId, t.plays, t.seconds, t.last) to info
        }
        val topSongs = known.map { it.first }
            .filter { it.plays > 0 }
            .sortedWith(
                compareByDescending<RecapSong> { it.plays }
                    .thenByDescending { it.seconds }
                    .thenByDescending { it.lastPlayedAt }
                    .thenBy { it.videoId }
            )
            .take(TOP)

        val artists = known
            .groupBy { (_, info) -> artistKeyOf(info.channelName, info.channelId) }
            .filterKeys { it.isNotBlank() }
            .map { (key, list) ->
                val byHeard = list.map { it.first }.sortedWith(compareByDescending<RecapSong> { it.seconds }.thenBy { it.videoId })
                val top = list.map { it.first }.sortedWith(
                    compareByDescending<RecapSong> { it.plays }.thenByDescending { it.seconds }.thenBy { it.videoId }
                ).first()
                RecapArtist(
                    key = key,
                    // Blank only when no song of the artist has a channel name (the key is then the
                    // channel id): counted, not listed (see the rule above).
                    name = byHeard.firstOrNull { it.artist.isNotBlank() }?.artist.orEmpty(),
                    channelId = byHeard.first().channelId,
                    channelIds = byHeard.map { it.channelId }.filter { it.isNotBlank() }.distinct(),
                    topVideoId = top.videoId,
                    seconds = list.sumOf { it.first.seconds },
                    plays = list.sumOf { it.first.plays },
                    lastPlayedAt = list.maxOf { it.first.lastPlayedAt }
                )
            }
            .filter { it.plays > 0 }
        val topArtists = artists.filter { it.name.isNotBlank() }.sortedWith(
            compareByDescending<RecapArtist> { it.seconds }
                .thenByDescending { it.plays }
                .thenByDescending { it.lastPlayedAt }
                .thenBy { it.key }
        ).take(TOP)

        val busiest = perDay.entries.sortedWith(compareByDescending<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key }).firstOrNull()
        return MusicRecap(
            period = period,
            complete = now >= to,
            seconds = seconds,
            plays = counted,
            songs = perSong.values.count { it.plays > 0 },
            artists = artists.size,
            days = playedDays.size,
            topSongs = topSongs,
            topArtists = topArtists,
            busiestDay = busiest?.key,
            busiestDaySeconds = busiest?.value ?: 0L
        )
    }

    /**
     * The periods the Music tab's cards offer on [now]'s day, in the order they are offered: the
     * month before in a month's first [CARD_DAYS] days; in January's, the year before, then its
     * December. Empty on other days.
     */
    fun cardPeriods(now: Long, zone: ZoneId): List<RecapPeriod> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        if (today.dayOfMonth > CARD_DAYS) return emptyList()
        val lastMonth = today.minusMonths(1).let { RecapPeriod(it.year, it.monthValue) }
        return if (today.monthValue == 1) listOf(RecapPeriod(today.year - 1), lastMonth) else listOf(lastMonth)
    }

    /**
     * The card to offer on [now]'s day, or null: the first of [cardPeriods] after [done], the key
     * of the card dismissed or opened last (one stored key is enough, as they come in order).
     */
    fun cardPeriod(now: Long, zone: ZoneId, done: String = ""): RecapPeriod? {
        val periods = cardPeriods(now, zone)
        return periods.getOrNull(periods.indexOfFirst { it.key == done } + 1)
    }

    /** What the Recap opens on from the Music tab's icon: the [card]'s period while one shows, else this month so far. */
    fun defaultPeriod(card: RecapPeriod?, now: Long, zone: ZoneId): RecapPeriod = card ?: RecapPeriod.containing(now, zone)

    /** "Artist - Topic" (YouTube's music channels) shown as "Artist". */
    fun displayArtist(channelName: String): String = channelName.trim().removeSuffix(" - Topic").trim()

    // ---- texts (the screen, the card and the picture) -------------------------------------------

    /** 1234 → "1,234". */
    fun number(n: Long): String = String.format(Locale.US, "%,d", n)

    fun count(n: Long, one: String, many: String = one + "s"): String = "${number(n)} ${if (n == 1L) one else many}"

    fun count(n: Int, one: String, many: String = one + "s"): String = count(n.toLong(), one, many)

    /** "November 2026" or "November 2026 so far". */
    fun title(recap: MusicRecap): String = if (recap.complete) recap.period.label else "${recap.period.label} so far"

    /** The card's title: "Your November Recap is here" / "Your 2026 Recap is here". */
    fun cardTitle(period: RecapPeriod): String = "Your ${period.shortLabel} Recap is here"

    /** The card's line: "1,234 minutes and 87 songs on this phone". */
    fun cardDetail(recap: MusicRecap): String =
        "${count(recap.minutes, "minute")} and ${count(recap.songs, "song")} on this phone"

    /** "Saturday 14 November". */
    fun dayLabel(day: LocalDate): String =
        "${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${day.dayOfMonth} " +
            day.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

    /** A song's line under its title: "Artist · 12 plays". */
    fun songDetail(song: RecapSong): String =
        listOf(song.artist, count(song.plays, "play")).filter { it.isNotBlank() }.joinToString(" · ")

    /** An artist's line: "123 minutes · 30 plays". */
    fun artistDetail(artist: RecapArtist): String =
        "${count(artist.minutes, "minute")} · ${count(artist.plays, "play")}"

    /** The empty state's text. */
    fun notEnough(period: RecapPeriod): String =
        "A Recap needs at least $MIN_PLAYS plays or $MIN_MINUTES minutes of music on this phone in ${period.label}."

    const val NOT_ENOUGH_TITLE = "Not enough listening yet"
    const val FOOTNOTE =
        "Counted from music played on this phone: YouTube Music in the app and downloaded songs. " +
            "Skips under 30 seconds count in the minutes, not as plays."
}
