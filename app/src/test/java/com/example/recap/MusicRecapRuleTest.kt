package com.example.recap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Music Recap's rule ([MusicRecapRule]): what counts, the top lists, periods and time zones, the card. */
class MusicRecapRuleTest {

    private val la = ZoneId.of("America/Los_Angeles")
    private val auckland = ZoneId.of("Pacific/Auckland")
    private val november = RecapPeriod.month(2026, 11)

    private fun at(zone: ZoneId, time: String): Long = LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli()

    private fun song(id: String, title: String, channel: String, channelId: String = "UC$channel") =
        id to RecapSongInfo(id, title, channelId, channel)

    private val later = at(la, "2027-03-01T00:00")

    private fun build(plays: List<RecapPlay>, songs: Map<String, RecapSongInfo>, period: RecapPeriod = november, zone: ZoneId = la, now: Long = later) =
        MusicRecapRule.build(plays, songs, period, zone, now)

    @Test
    fun `a play counts from 30 seconds, an interrupted one from 60, a finished short song always`() {
        assertFalse(MusicRecapRule.counts(RecapPlay("a", 0, 29)))
        assertTrue(MusicRecapRule.counts(RecapPlay("a", 0, 30)))
        assertFalse(MusicRecapRule.counts(RecapPlay("a", 0, 45, flags = MusicRecapRule.INTERRUPTED)))
        assertFalse(MusicRecapRule.counts(RecapPlay("a", 0, 59, flags = MusicRecapRule.FAILED)))
        assertTrue(MusicRecapRule.counts(RecapPlay("a", 0, 60, flags = MusicRecapRule.INTERRUPTED or MusicRecapRule.FAILED)))
        // A 20-second song heard to the end is a play; nothing heard is not.
        assertTrue(MusicRecapRule.counts(RecapPlay("a", 0, 20, completed = true)))
        assertFalse(MusicRecapRule.counts(RecapPlay("a", 0, 0, completed = true)))
        // Flags this rule does not know do not matter.
        assertTrue(MusicRecapRule.counts(RecapPlay("a", 0, 40, flags = 8)))
    }

    @Test
    fun `skips count in the minutes but not as plays, songs or days`() {
        val day1 = at(la, "2026-11-02T10:00")
        val day2 = at(la, "2026-11-03T10:00")
        val recap = build(
            listOf(
                RecapPlay("a", day1, 200),
                RecapPlay("a", day1 + 1000, 10),
                RecapPlay("b", day2, 20),
                RecapPlay("c", day2 + 1000, 50, flags = MusicRecapRule.INTERRUPTED)
            ),
            mapOf(song("a", "A", "Art"), song("b", "B", "Art"), song("c", "C", "Other"))
        )
        assertEquals(280L, recap.seconds)
        assertEquals(4L, recap.minutes)
        assertEquals(1, recap.plays)
        assertEquals(1, recap.songs)
        assertEquals(1, recap.artists)
        assertEquals(1, recap.days)
        assertEquals(listOf("a"), recap.topSongs.map { it.videoId })
        // The song's own seconds include its skip.
        assertEquals(210L, recap.topSongs.single().seconds)
        // The busiest day counts every second heard.
        assertEquals(LocalDate.of(2026, 11, 2), recap.busiestDay)
        assertEquals(210L, recap.busiestDaySeconds)
    }

    @Test
    fun `top songs by plays, then seconds, then the latest play, then id`() {
        val t = at(la, "2026-11-10T12:00")
        val plays = buildList {
            repeat(3) { add(RecapPlay("many", t + it, 100)) }
            // Two plays each: "long" heard longer than "late"/"early"; "late" played after "early".
            add(RecapPlay("long", t, 300)); add(RecapPlay("long", t + 1, 300))
            add(RecapPlay("early", t, 100)); add(RecapPlay("early", t + 1, 100))
            add(RecapPlay("late", t + 10, 100)); add(RecapPlay("late", t + 20, 100))
            // Same plays, seconds and time: by id.
            add(RecapPlay("zzz", t + 5, 60)); add(RecapPlay("yyy", t + 5, 60))
        }
        val songs = listOf("many", "long", "early", "late", "zzz", "yyy").associate { song(it, it.uppercase(), "Art") }
        val recap = build(plays, songs)
        assertEquals(listOf("many", "long", "late", "early", "yyy"), recap.topSongs.map { it.videoId })
        assertEquals(3, recap.topSongs[0].plays)
        assertEquals(6, recap.songs)
    }

    @Test
    fun `top artists by minutes heard, ties by plays, and an artist's Topic channel is the same artist`() {
        val t = at(la, "2026-11-10T12:00")
        val plays = listOf(
            // "Mix DJ": one long play beats many short ones.
            RecapPlay("mix", t, 3600),
            RecapPlay("s1", t, 200), RecapPlay("s1", t + 1, 200), RecapPlay("s2", t + 2, 200),
            // Same minutes, more plays wins.
            RecapPlay("p1", t, 120), RecapPlay("p1", t + 1, 120),
            RecapPlay("q1", t, 240)
        )
        val songs = mapOf(
            song("mix", "Mix", "Mix DJ"),
            song("s1", "S1", "Singer"),
            song("s2", "S2", "Singer - Topic", channelId = "UCtopic"),
            song("p1", "P1", "Pair"),
            song("q1", "Q1", "Quad")
        )
        val recap = build(plays, songs)
        assertEquals(listOf("Mix DJ", "Singer", "Pair", "Quad"), recap.topArtists.map { it.name })
        val singer = recap.topArtists[1]
        assertEquals(600L, singer.seconds)
        assertEquals(3, singer.plays)
        assertEquals(10L, singer.minutes)
        assertEquals("UCSinger", singer.channelId)
        assertEquals(listOf("UCSinger", "UCtopic"), singer.channelIds)
        assertEquals("s1", singer.topVideoId)
        assertEquals(4, recap.artists)
        // Shown without " - Topic".
        assertEquals("Singer", recap.topSongs.first { it.videoId == "s2" }.artist)
    }

    @Test
    fun `songs the library has no row for count but are not listed`() {
        val t = at(la, "2026-11-10T12:00")
        val recap = build(
            listOf(RecapPlay("gone", t, 600), RecapPlay("gone", t + 1, 600), RecapPlay("known", t, 100), RecapPlay("blank", t, 100)),
            mapOf(song("known", "Known", "Art"), "blank" to RecapSongInfo("blank", " ", "UCx", "X"))
        )
        assertEquals(1400L, recap.seconds)
        assertEquals(4, recap.plays)
        assertEquals(3, recap.songs)
        assertEquals(listOf("known"), recap.topSongs.map { it.videoId })
        assertEquals(listOf("Art"), recap.topArtists.map { it.name })
        assertEquals(1, recap.artists)
    }

    @Test
    fun `enough with 10 plays or 30 minutes`() {
        val t = at(la, "2026-11-10T12:00")
        val songs = mapOf(song("a", "A", "Art"))
        // 9 plays and skips: 29 minutes 50 seconds, not enough.
        val nine = List(9) { RecapPlay("a", t + it, 30) } + List(76) { RecapPlay("a", t + 100 + it, 20) }
        assertEquals(9, build(nine, songs).plays)
        assertEquals(1790L, build(nine, songs).seconds)
        assertEquals(29L, build(nine, songs).minutes)
        assertFalse(build(nine, songs).enough)
        assertTrue(build(List(10) { RecapPlay("a", t + it, 30) }, songs).enough)
        // 30 minutes of skips alone are enough.
        val skips = List(90) { RecapPlay("a", t + it, 20) }
        assertEquals(0, build(skips, songs).plays)
        assertTrue(build(skips, songs).enough)
        // Nothing at all.
        val empty = build(emptyList(), emptyMap())
        assertFalse(empty.enough)
        assertNull(empty.busiestDay)
        assertTrue(empty.topSongs.isEmpty())
    }

    @Test
    fun `a month runs from local midnight to local midnight, in Auckland and Los Angeles`() {
        for (zone in listOf(auckland, la)) {
            val (from, to) = november.range(zone)
            assertEquals(at(zone, "2026-11-01T00:00"), from)
            assertEquals(at(zone, "2026-12-01T00:00"), to)
            val songs = mapOf(song("a", "A", "Art"))
            val plays = listOf(
                RecapPlay("a", from - 1, 100),
                RecapPlay("a", from, 100),
                RecapPlay("a", to - 1, 100),
                RecapPlay("a", to, 100)
            )
            val recap = MusicRecapRule.build(plays, songs, november, zone, later)
            assertEquals("$zone", 2, recap.plays)
            assertEquals(setOf(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)).size, recap.days)
        }
        // The same moment is in different months in the two zones: 1 December 10:00 in Auckland
        // is still 30 November in Los Angeles.
        val moment = at(auckland, "2026-12-01T10:00")
        assertEquals(RecapPeriod.month(2026, 12), RecapPeriod.containing(moment, auckland))
        assertEquals(RecapPeriod.month(2026, 11), RecapPeriod.containing(moment, la))
    }

    @Test
    fun `a year runs from 1 January to 1 January and covers its months`() {
        val year = RecapPeriod.year(2026)
        val (from, to) = year.range(auckland)
        assertEquals(at(auckland, "2026-01-01T00:00"), from)
        assertEquals(at(auckland, "2027-01-01T00:00"), to)
        val songs = mapOf(song("a", "A", "Art"))
        val plays = listOf(
            RecapPlay("a", at(auckland, "2025-12-31T23:59:59"), 100),
            RecapPlay("a", at(auckland, "2026-01-01T00:00"), 100),
            RecapPlay("a", at(auckland, "2026-07-15T12:00"), 100),
            RecapPlay("a", at(auckland, "2026-12-31T23:59:59"), 100),
            RecapPlay("a", at(auckland, "2027-01-01T00:00"), 100)
        )
        assertEquals(3, MusicRecapRule.build(plays, songs, year, auckland, later).plays)
        // Not over yet: "so far".
        val soFar = MusicRecapRule.build(plays, songs, year, auckland, at(auckland, "2026-12-25T12:00"))
        assertFalse(soFar.complete)
        assertEquals("2026 so far", MusicRecapRule.title(soFar))
        assertTrue(MusicRecapRule.build(plays, songs, year, auckland, to).complete)
    }

    @Test
    fun `daylight saving changes keep days and month lengths right`() {
        // Los Angeles: clocks go back on 1 November 2026 (2:00 → 1:00), so November has an hour more.
        val (from, to) = november.range(la)
        assertEquals(30L * 24 * 3_600_000 + 3_600_000, to - from)
        // 01:30 happens twice that night; both are 1 November.
        val first = at(la, "2026-11-01T01:30")
        val second = first + 3_600_000
        val songs = mapOf(song("a", "A", "Art"))
        val recap = build(listOf(RecapPlay("a", first, 100), RecapPlay("a", second, 100)), songs)
        assertEquals(1, recap.days)
        assertEquals(LocalDate.of(2026, 11, 1), recap.busiestDay)
        // Auckland: clocks go forward on 27 September 2026, so September has an hour less.
        val (sFrom, sTo) = RecapPeriod.month(2026, 9).range(auckland)
        assertEquals(30L * 24 * 3_600_000 - 3_600_000, sTo - sFrom)
    }

    @Test
    fun `the card offers last month in a month's first week, last year then December in January's`() {
        fun card(time: String, done: String = "") = MusicRecapRule.cardPeriod(at(la, time), la, done)
        assertEquals(RecapPeriod.month(2026, 11), card("2026-12-01T00:00"))
        assertEquals(RecapPeriod.month(2026, 11), card("2026-12-07T23:59"))
        assertNull(card("2026-12-08T00:00"))
        assertNull(card("2026-12-25T12:00"))
        assertEquals(RecapPeriod.month(2027, 1), card("2027-02-01T09:00"))
        // Dismissed or opened: no card; an older month's key does not hide this one.
        assertNull(card("2026-12-03T09:00", done = "2026-11"))
        assertEquals(RecapPeriod.month(2026, 11), card("2026-12-03T09:00", done = "2026-10"))
        // January: the year first, then its December, then nothing.
        assertEquals(RecapPeriod.year(2026), card("2027-01-03T09:00"))
        assertEquals(RecapPeriod.year(2026), card("2027-01-03T09:00", done = "2026-11"))
        assertEquals(RecapPeriod.month(2026, 12), card("2027-01-03T09:00", done = "2026"))
        assertNull(card("2027-01-03T09:00", done = "2026-12"))
        assertNull(card("2027-01-08T00:00"))
        assertEquals(listOf(RecapPeriod.year(2026), RecapPeriod.month(2026, 12)), MusicRecapRule.cardPeriods(at(la, "2027-01-07T23:59"), la))
        // In Auckland it is already 1 January when Los Angeles still has 31 December.
        val newYear = at(la, "2026-12-31T12:00")
        assertNull(MusicRecapRule.cardPeriod(newYear, la))
        assertEquals(RecapPeriod.year(2026), MusicRecapRule.cardPeriod(newYear, auckland))
        // The icon opens on the card's period while a card shows, else on this month so far.
        assertEquals(RecapPeriod.month(2026, 12), MusicRecapRule.defaultPeriod(null, at(la, "2026-12-03T12:00"), la))
        assertEquals(RecapPeriod.year(2026), MusicRecapRule.defaultPeriod(RecapPeriod.year(2026), at(la, "2027-01-02T12:00"), la))
    }

    @Test
    fun `an artist with no name is counted, not listed`() {
        val t = at(la, "2026-11-10T12:00")
        val songs = mapOf(
            song("a", "A", "Named"),
            // The library has the channel's id but not its name.
            song("b", "B", "", channelId = "UCnoNameXXXXXXXXXXXXXXXX"),
            song("c", "C", "", channelId = "UCnoNameXXXXXXXXXXXXXXXX")
        )
        val plays = List(3) { RecapPlay("a", t + it, 100) } + List(5) { RecapPlay(if (it % 2 == 0) "b" else "c", t + 10 + it, 300) }
        val recap = build(plays, songs)
        assertEquals(2, recap.artists)
        assertEquals(listOf("Named"), recap.topArtists.map { it.name })
        assertTrue(recap.topArtists.none { it.name.startsWith("UC") })
        // Its songs are listed, without an artist.
        assertEquals("3 plays", MusicRecapRule.songDetail(recap.topSongs.first { it.videoId == "b" }))
    }

    @Test
    fun `periods have keys, labels and neighbours`() {
        assertEquals("2026-11", november.key)
        assertEquals("2026", RecapPeriod.year(2026).key)
        assertEquals(november, RecapPeriod.parse("2026-11"))
        assertEquals(RecapPeriod.year(2026), RecapPeriod.parse("2026"))
        assertNull(RecapPeriod.parse("2026-13"))
        assertNull(RecapPeriod.parse("x"))
        assertNull(RecapPeriod.parse("2026-11-01"))
        assertEquals("November 2026", november.label)
        assertEquals("November", november.shortLabel)
        assertEquals("2026", RecapPeriod.year(2026).label)
        assertEquals(RecapPeriod.month(2027, 1), RecapPeriod.month(2026, 12).next())
        assertEquals(RecapPeriod.month(2025, 12), RecapPeriod.month(2026, 1).previous())
        assertEquals(RecapPeriod.year(2025), RecapPeriod.year(2026).previous())
        assertTrue(RecapPeriod.month(2026, 12).index < RecapPeriod.month(2027, 1).index)
    }

    @Test
    fun `texts use whole numbers with commas and singular words`() {
        assertEquals("1,234", MusicRecapRule.number(1234))
        assertEquals("1 minute", MusicRecapRule.count(1L, "minute"))
        assertEquals("2 plays", MusicRecapRule.count(2, "play"))
        assertEquals("Your November Recap is here", MusicRecapRule.cardTitle(november))
        assertEquals("Your 2026 Recap is here", MusicRecapRule.cardTitle(RecapPeriod.year(2026)))
        assertEquals("Saturday 14 November", MusicRecapRule.dayLabel(LocalDate.of(2026, 11, 14)))
        val t = at(la, "2026-11-10T12:00")
        val recap = build(List(12) { RecapPlay("a", t + it, 300) }, mapOf(song("a", "A", "Art - Topic")))
        assertEquals("60 minutes and 1 song on this phone", MusicRecapRule.cardDetail(recap))
        assertEquals("Art · 12 plays", MusicRecapRule.songDetail(recap.topSongs.single()))
        assertEquals("60 minutes · 12 plays", MusicRecapRule.artistDetail(recap.topArtists.single()))
        assertEquals(
            "A Recap needs at least 10 plays or 30 minutes of music on this phone in November 2026.",
            MusicRecapRule.notEnough(november)
        )
    }
}
