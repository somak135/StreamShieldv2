package com.example.lyrics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Synced lyrics (25 Dec 2026): reading LRC and YouTube Music's answers, and which LRCLIB record
 * is the song. The YouTube fixtures are answers saved from the live site with their words
 * replaced (times and structure are YouTube's).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsParseTest {

    private fun fixture(name: String): JSONObject =
        JSONObject(javaClass.classLoader!!.getResource("lyrics/$name")!!.readText())

    // ---- LRC ----

    @Test
    fun `LRC lines with 2 or 3 digits or none after the point`() {
        val lines = LrcParser.parse("[00:06.92] One\n[00:10.5] Two\n[01:02.345] Three\n[02:00] Four")
        assertEquals(listOf(6_920L, 10_500L, 62_345L, 120_000L), lines.map { it.startMs })
        assertEquals(listOf("One", "Two", "Three", "Four"), lines.map { it.text })
    }

    @Test
    fun `LRC times with a comma or more digits are read, not dropped`() {
        val lines = LrcParser.parse("[00:10,50]comma\n[00:12.345678]long\n[00:13:07] colon\n[00:14.5] <00:14,50>word <00:15.0001>times")
        assertEquals(listOf(10_500L, 12_345L, 13_070L, 14_500L), lines.map { it.startMs })
        assertEquals(listOf("comma", "long", "colon", "word times"), lines.map { it.text })
    }

    @Test
    fun `a line with several times is sung at each, in time order`() {
        val lines = LrcParser.parse("[00:10.00][00:50.00] Chorus\n[00:20.00] Verse")
        assertEquals(listOf(10_000L to "Chorus", 20_000L to "Verse", 50_000L to "Chorus"), lines.map { it.startMs to it.text })
    }

    @Test
    fun `offset moves every line, positive earlier`() {
        val earlier = LrcParser.parse("[offset:+500]\n[00:10.00] A\n[00:00.20] B")
        assertEquals(listOf(0L, 9_500L), earlier.map { it.startMs })
        val later = LrcParser.parse("[offset:-250]\n[00:10.00] A")
        assertEquals(10_250L, later.single().startMs)
    }

    @Test
    fun `metadata tags and word times are left out, CRLF read`() {
        val lines = LrcParser.parse("[ar:Someone]\r\n[ti:Song]\r\n[length: 03:20]\r\n[00:01.00] <00:01.00>Hello <00:01.50>world\r\n")
        assertEquals(listOf(LyricLine(1_000L, "Hello world")), lines)
    }

    @Test
    fun `blank lines are gaps, once, and not where a line is sung`() {
        val lines = LrcParser.parse("[00:01.00] A\n[00:05.00]\n[00:06.00]\n[00:09.00] B\n[00:09.00]\n[00:12.00] ♪\n[00:15.00]")
        assertEquals(listOf(1_000L to "A", 5_000L to "", 9_000L to "B", 12_000L to ""), lines.map { it.startMs to it.text })
        assertTrue(lines[1].isGap)
    }

    @Test
    fun `nothing timed or empty gives no lines`() {
        assertTrue(LrcParser.parse("Just text\nNo times").isEmpty())
        assertTrue(LrcParser.parse("").isEmpty())
        assertTrue(LrcParser.parse(null).isEmpty())
    }

    @Test
    fun `plain lyrics keep one gap between verses and none at the ends`() {
        val lines = LrcParser.plain("\nA\r\nB\n\n\nC\n\n")
        assertEquals(listOf("A", "B", "", "C"), lines.map { it.text })
        assertTrue(lines.all { it.startMs == -1L })
    }

    @Test
    fun `the line playing is the last one started`() {
        val times = longArrayOf(1_000, 5_000, 9_000, 9_000, 20_000)
        assertEquals(-1, LyricsLines.indexAt(times, 999))
        assertEquals(0, LyricsLines.indexAt(times, 1_000))
        assertEquals(1, LyricsLines.indexAt(times, 8_999))
        assertEquals(3, LyricsLines.indexAt(times, 9_000))
        assertEquals(4, LyricsLines.indexAt(times, 1_000_000))
        assertEquals(-1, LyricsLines.indexAt(LongArray(0), 5_000))
    }

    // ---- Matching ----

    private fun q(title: String, artist: String, seconds: Int = 229) = LyricsMatch.query(LyricsSong("kJQP7kiw5Fk", title, artist, seconds))

    @Test
    fun `titles and artists are cleaned as LRCLIB knows them`() {
        val cases = listOf(
            // title, channel -> title, artist, version words
            Triple("Despacito (Official Video)", "Luis Fonsi", Triple("Despacito", "Luis Fonsi", emptySet<String>())),
            Triple("Luis Fonsi - Despacito ft. Daddy Yankee", "LuisFonsiVEVO", Triple("Despacito", "Luis Fonsi", emptySet())),
            Triple("Luis Fonsi - Despacito (Official Music Video)", "Luis Fonsi", Triple("Despacito", "Luis Fonsi", emptySet())),
            Triple("Despacito", "Luis Fonsi - Topic", Triple("Despacito", "Luis Fonsi", emptySet())),
            Triple("Song (feat. Someone)", "A & B", Triple("Song", "A & B", emptySet())),
            Triple("Song [ft. Someone] [Lyric Video]", "A, B", Triple("Song", "A", emptySet())),
            Triple("Song feat. Someone", "Lil Nas X feat. Billy Ray Cyrus", Triple("Song", "Lil Nas X", emptySet())),
            Triple("Song (Live at Wembley)", "Band", Triple("Song", "Band", setOf("live"))),
            Triple("Song - Live", "Band", Triple("Song", "Band", setOf("live"))),
            Triple("Song - Remastered 2011", "Band", Triple("Song", "Band", emptySet())),
            Triple("Song (Sped Up)", "Band", Triple("Song", "Band", setOf("sped up"))),
            Triple("Song (Acoustic Version)", "Band", Triple("Song", "Band", setOf("acoustic"))),
            Triple("Love (Part 2)", "Band", Triple("Love (Part 2)", "Band", emptySet())),
            Triple("Let It Go - From \"Frozen\"", "Idina Menzel", Triple("Let It Go", "Idina Menzel", emptySet())),
            Triple("Highway to Hell (Official Video)", "AC/DC", Triple("Highway to Hell", "AC/DC", emptySet())),
            // Packaging words in a song's own name stay ("Video Games" is the song).
            Triple("Lana Del Rey - Video Games", "Lana Del Rey", Triple("Video Games", "Lana Del Rey", emptySet())),
            Triple("Song (Official HD Video) [2019]", "Band", Triple("Song", "Band", emptySet())),
            Triple("Aquí Estoy Yo (Solo Version)", "Luis Fonsi", Triple("Aquí Estoy Yo (Solo Version)", "Luis Fonsi", emptySet())),
            Triple("The Sound of Silence", "Simon & Garfunkel", Triple("The Sound of Silence", "Simon & Garfunkel", emptySet())),
            // A song's name that starts with a version word is still the name after "Artist - ".
            Triple("Oasis - Live Forever (Official Video)", "Oasis", Triple("Live Forever", "Oasis", emptySet())),
            Triple("One Direction - Live While We're Young", "One Direction", Triple("Live While We're Young", "One Direction", emptySet())),
            Triple("Paul McCartney & Wings - Live And Let Die", "Paul McCartney", Triple("Live And Let Die", "Paul McCartney", emptySet())),
            Triple("Queen - Bohemian Rhapsody - Remastered 2011", "Queen Official", Triple("Bohemian Rhapsody", "Queen", emptySet())),
            Triple("Oasis - Live Forever", "", Triple("Live Forever", "Oasis", emptySet())),
            // Only version or packaging words after the dash: the part in front is the song.
            Triple("Bad Company - Live", "Bad Company", Triple("Bad Company", "Bad Company", setOf("live"))),
            Triple("Song - Remastered 2011", "", Triple("Song", "", emptySet())),
            Triple("Song - Sped Up", "SomeoneVEVO", Triple("Song", "Someone", setOf("sped up")))
        )
        for ((title, channel, expected) in cases) {
            val query = q(title, channel)
            assertEquals("$title / $channel", expected, Triple(query.title, query.artist, query.tags))
        }
    }

    @Test
    fun `first artist splits credits but keeps duo names`() {
        assertEquals("Marshmello", LyricsMatch.firstArtist("Marshmello x Bastille"))
        assertEquals("Luis Fonsi", LyricsMatch.firstArtist("Luis Fonsi, Daddy Yankee"))
        assertEquals("Simon & Garfunkel", LyricsMatch.firstArtist("Simon & Garfunkel"))
        assertEquals("AC/DC", LyricsMatch.firstArtist("AC/DC"))
        assertEquals("Lil Nas X", LyricsMatch.firstArtist("Lil Nas X"))
    }

    private fun record(title: String, artist: String, seconds: Double, synced: Boolean = true, plain: Boolean = true, instrumental: Boolean = false) =
        LrclibRecord(title, artist, seconds, instrumental, if (plain) "words" else "", if (synced) "[00:01.00] words" else "")

    @Test
    fun `a record is the song only with the same title, version, artist and length within 4 s`() {
        val query = q("Despacito", "Luis Fonsi")
        assertTrue(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi", 229.0), query))
        assertTrue(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi, Daddy Yankee", 228.0), query))
        assertTrue(LyricsMatch.sameSong(record("Despacito - Remastered 2017", "Luis Fonsi", 233.0), query))
        assertFalse(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi", 234.0), query))
        assertFalse(LyricsMatch.sameSong(record("Despacito (Live)", "Luis Fonsi", 229.0), query))
        assertFalse(LyricsMatch.sameSong(record("Despacito", "Justin Bieber", 229.0), query))
        assertTrue(LyricsMatch.sameSong(record("Despacito (Live)", "Luis Fonsi", 229.0), q("Despacito - Live", "Luis Fonsi")))
        // "Simon" covering it is another artist (LRCLIB answered /get with it for "Simon").
        assertFalse(LyricsMatch.sameSong(record("The Sound of Silence", "Simon", 185.0), q("The Sound of Silence", "Simon & Garfunkel", 185)))
    }

    @Test
    fun `a collaboration is the same song when the record names both, however it joins them`() {
        val duo = q("Despacito", "Luis Fonsi & Daddy Yankee")
        assertEquals("Luis Fonsi & Daddy Yankee", duo.artist)
        assertTrue(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi, Daddy Yankee", 229.0), duo))
        assertTrue(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi feat. Daddy Yankee", 229.0), duo))
        assertTrue(LyricsMatch.sameSong(record("Despacito", "Daddy Yankee & Luis Fonsi", 229.0), duo))
        assertTrue(LyricsMatch.sameSong(record("Shallow", "Lady Gaga, Bradley Cooper", 216.0), q("Shallow", "Lady Gaga & Bradley Cooper", 216)))
        // One of the pair alone, or another pair, is not it ("Simon" is not "Simon & Garfunkel").
        assertFalse(LyricsMatch.sameSong(record("Shallow", "Lady Gaga", 216.0), q("Shallow", "Lady Gaga & Bradley Cooper", 216)))
        assertFalse(LyricsMatch.sameSong(record("Despacito", "Luis Fonsi, Justin Bieber", 229.0), duo))
        assertTrue(LyricsMatch.sameSong(record("The Sound of Silence", "Simon & Garfunkel", 185.0), q("The Sound of Silence", "Simon & Garfunkel", 185)))
        assertEquals(
            "the search's record is picked",
            "Luis Fonsi, Daddy Yankee",
            LyricsMatch.pick(listOf(record("Despacito", "Luis Fonsi, Daddy Yankee", 229.0)), duo)?.artistName
        )
    }

    @Test
    fun `the best search result has times, then the closest length, then LRCLIB's order`() {
        val records = listOf(
            record("Despacito", "Luis Fonsi", 240.0),
            record("Despacito", "Luis Fonsi", 282.0),
            record("Despacito", "Luis Fonsi", 229.0, synced = false),
            record("Despacito", "Luis Fonsi", 228.0),
            record("Despacito", "Luis Fonsi", 229.0),
            record("Despacito (Live)", "Luis Fonsi", 229.0)
        )
        assertEquals(records[4], LyricsMatch.pick(records, q("Despacito", "Luis Fonsi")))
        // The music video's cut (282 s) has its own record.
        assertEquals(records[1], LyricsMatch.pick(records, q("Despacito", "Luis Fonsi", 282)))
        assertNull(LyricsMatch.pick(records, q("Despacito", "Luis Fonsi", 260)))
        // Plain only when nothing timed fits.
        assertEquals(records[2], LyricsMatch.pick(listOf(records[2], records[1]), q("Despacito", "Luis Fonsi")))
    }

    @Test
    fun `LRCLIB addresses ask by title, artist and length`() {
        val query = q("Despacito (Official Video)", "Luis Fonsi & Daddy Yankee")
        assertEquals(
            "https://lrclib.net/api/get?track_name=Despacito&artist_name=Luis%20Fonsi%20%26%20Daddy%20Yankee&duration=229",
            LyricsMatch.getUrl("https://lrclib.net", query)
        )
        assertEquals(
            "https://lrclib.net/api/search?track_name=Despacito&artist_name=Luis%20Fonsi%20%26%20Daddy%20Yankee",
            LyricsMatch.searchUrl("https://lrclib.net", query)
        )
        assertFalse(LyricsMatch.getUrl("https://lrclib.net", q("Song", "A", 0)).contains("duration"))
    }

    @Test
    fun `LRCLIB records are read from its JSON`() {
        val records = LyricsMatch.parseRecords(
            """[{"id":1,"name":"Despacito","trackName":"Despacito","artistName":"Luis Fonsi","albumName":"VIDA","duration":229.0,
               "instrumental":false,"plainLyrics":"A","syncedLyrics":"[00:01.00] A"},
               {"id":2,"trackName":"Interlude","artistName":"X","duration":61,"instrumental":true,"plainLyrics":null,"syncedLyrics":null}]"""
        )
        assertEquals(2, records.size)
        assertEquals(LrclibRecord("Despacito", "Luis Fonsi", 229.0, false, "A", "[00:01.00] A"), records[0])
        assertTrue(records[1].instrumental)
        assertEquals("", records[1].syncedLyrics)
        assertTrue(LyricsMatch.parseRecords("not json").isEmpty())
    }

    // ---- YouTube Music ----

    @Test
    fun `YouTube Music's timed lyrics are read with their times and provider`() {
        val lyrics = YouTubeLyrics.timed(fixture("ytm_timed.json"))
        assertNotNull(lyrics)
        lyrics!!
        assertTrue(lyrics.synced)
        assertEquals(80, lyrics.lines.size)
        // YouTube's "♪" before the first line is a gap; the first sung line starts at 6.54 s.
        assertEquals(LyricLine(0L, ""), lyrics.lines[0])
        assertEquals(LyricLine(6_540L, "Line 1"), lyrics.lines[1])
        assertEquals(225_120L, lyrics.lines.last().startMs)
        assertEquals("LyricFind", lyrics.source)
        assertEquals("Source: LyricFind", lyrics.credit)
    }

    @Test
    fun `a music video's lines come without times and are plain`() {
        val lyrics = YouTubeLyrics.timed(fixture("ytm_video_untimed.json"))!!
        assertFalse(lyrics.synced)
        assertEquals(79, lyrics.lines.count { it.text.isNotEmpty() })
        assertTrue(lyrics.lines.all { it.startMs == -1L })
        assertEquals("Source: LyricFind", lyrics.credit)
    }

    @Test
    fun `the website's lyrics are plain text with the provider in the footer`() {
        val lyrics = YouTubeLyrics.plain(fixture("ytm_web_plain.json"))!!
        assertFalse(lyrics.synced)
        assertEquals("Verse line 1", lyrics.lines.first().text)
        assertTrue(lyrics.lines.any { it.text.isEmpty() })
        assertEquals("LyricFind", lyrics.source)
    }

    @Test
    fun `the Lyrics tab is found in a watch-next answer, and whether it opens`() {
        assertEquals(YtmLyricsTab("MPLYt_78js9pEDBUZ-1", available = true), YouTubeLyrics.lyricsTab(fixture("ytm_next.json")))
        assertEquals(YtmLyricsTab("MPLYt_5aNAcGxsnUX-1", available = false), YouTubeLyrics.lyricsTab(fixture("ytm_next_no_lyrics.json")))
        assertNull(YouTubeLyrics.lyricsTab(JSONObject("""{"contents":{}}""")))
    }

    @Test
    fun `an answer without lyrics gives none`() {
        val message = JSONObject("""{"contents":{"sectionListRenderer":{"contents":[{"messageRenderer":{"text":{"runs":[{"text":"Lyrics not available"}]}}}]}}}""")
        assertNull(YouTubeLyrics.timed(message))
        assertNull(YouTubeLyrics.plain(message))
    }

    @Test
    fun `the requests name YouTube Music's clients`() {
        val android = JSONObject(YouTubeLyrics.androidBody("MPLYt_x"))
        assertEquals("ANDROID_MUSIC", android.getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertEquals("MPLYt_x", android.getString("browseId"))
        assertEquals("21", YouTubeLyrics.androidHeaders["X-YouTube-Client-Name"])
        val next = JSONObject(YouTubeLyrics.nextBody("kJQP7kiw5Fk", "1.2"))
        assertEquals("WEB_REMIX", next.getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertEquals("kJQP7kiw5Fk", next.getString("videoId"))
    }
}
