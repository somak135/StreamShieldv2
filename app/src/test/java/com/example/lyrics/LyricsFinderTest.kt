package com.example.lyrics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Answers by address; records every request. -1: no answer (no connection). */
class FakeLyricsHttp : LyricsHttp {
    data class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String)

    val calls = mutableListOf<Call>()
    var lrclibGet: HttpAnswer = HttpAnswer(404, """{"name":"TrackNotFound"}""")
    var lrclibSearch: HttpAnswer = HttpAnswer(200, "[]")
    var ytNext: HttpAnswer = HttpAnswer(-1)
    var ytTimed: HttpAnswer = HttpAnswer(-1)
    var ytPlain: HttpAnswer = HttpAnswer(-1)

    override fun get(url: String, headers: Map<String, String>): HttpAnswer {
        calls += Call("GET", url, headers, "")
        return when {
            url.contains("/api/get") -> lrclibGet
            url.contains("/api/search") -> lrclibSearch
            else -> HttpAnswer(-1)
        }
    }

    override fun postJson(url: String, headers: Map<String, String>, body: String): HttpAnswer {
        calls += Call("POST", url, headers, body)
        return when {
            url.contains("/next") -> ytNext
            JSONObject(body).getJSONObject("context").getJSONObject("client").getString("clientName") == "ANDROID_MUSIC" -> ytTimed
            else -> ytPlain
        }
    }

    /** Short names of the requests made, in order. */
    fun names(): List<String> = calls.map {
        when {
            it.url.contains("/api/get") -> "get"
            it.url.contains("/api/search") -> "search"
            it.url.contains("/next") -> "next"
            it.body.contains("ANDROID_MUSIC") -> "timed"
            else -> "plain"
        }
    }
}

/**
 * The lookup order the owner chose (25 Dec 2026): LRCLIB /api/get, then /api/search, then
 * YouTube Music's timed lyrics, then plain lyrics (LRCLIB's before YouTube's), then none; LRCLIB's
 * rate limit and Retry-After; the User-Agent; YouTube's failures are quiet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LyricsFinderTest {
    private val http = FakeLyricsHttp()
    private var clock = 1_000_000L
    private val slept = mutableListOf<Long>()
    private val finder = LyricsFinder(
        http = http,
        userAgent = LyricsFinder.userAgent("1.2.3"),
        webVersion = { "1.20261220.01.00" },
        now = { clock },
        sleep = { slept += it; clock += it }
    )
    private val song = LyricsSong("FXovf5dsRTw", "Despacito", "Luis Fonsi - Topic", 229)

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("lyrics/$name")!!.readText()

    private fun record(synced: String?, plain: String? = "Words", duration: Double = 229.0, instrumental: Boolean = false, title: String = "Despacito") =
        JSONObject().put("trackName", title).put("artistName", "Luis Fonsi").put("duration", duration)
            .put("instrumental", instrumental).put("plainLyrics", plain ?: JSONObject.NULL).put("syncedLyrics", synced ?: JSONObject.NULL)

    private val synced = "[00:06.54] Line 1\n[00:08.74] Line 2\n[00:11.97] Line 3"

    @Test
    fun `LRCLIB's get with timed lyrics is the answer, asked once with the app's name`() {
        http.lrclibGet = HttpAnswer(200, record(synced).toString())
        val result = finder.find(song)
        val lyrics = (result as LyricsResult.Found).lyrics
        assertTrue(lyrics.synced)
        assertEquals(listOf(6_540L, 8_740L, 11_970L), lyrics.lines.map { it.startMs })
        assertEquals("Lyrics from LRCLIB", lyrics.credit)
        assertEquals(listOf("get"), http.names())
        val call = http.calls.single()
        assertEquals("StreamShield/1.2.3 (https://github.com/somak135/StreamShieldv2)", call.headers["User-Agent"])
        assertEquals(setOf("User-Agent", "Accept"), call.headers.keys)
        assertTrue(call.url, call.url.startsWith("https://lrclib.net/api/get?track_name=Despacito&artist_name=Luis%20Fonsi&duration=229"))
    }

    @Test
    fun `no record from get means a search and the best fitting record`() {
        http.lrclibSearch = HttpAnswer(200, "[" + record(synced, duration = 282.0) + "," + record(synced, duration = 230.0) + "]")
        val lyrics = (finder.find(song) as LyricsResult.Found).lyrics
        assertTrue(lyrics.synced)
        assertEquals(listOf("get", "search"), http.names())
        assertTrue(http.calls[1].url.contains("/api/search?track_name=Despacito&artist_name=Luis%20Fonsi"))
    }

    @Test
    fun `get answering another cut searches too`() {
        http.lrclibGet = HttpAnswer(200, record(synced, duration = 240.0).toString())
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        assertEquals(LyricsResult.NotFound, finder.find(song))
        assertEquals(listOf("get", "search", "next"), http.names())
    }

    @Test
    fun `without LRCLIB YouTube Music's timed lyrics come, the Lyrics tab named by the page`() {
        http.ytTimed = HttpAnswer(200, fixture("ytm_timed.json"))
        val hint = YtmLyricsHint(song.videoId, "Despacito", "Luis Fonsi & Daddy Yankee", 229, "MPLYt_78js9pEDBUZ-1", true)
        val lyrics = (finder.find(song, hint) as LyricsResult.Found).lyrics
        assertTrue(lyrics.synced)
        assertEquals("Source: LyricFind", lyrics.credit)
        assertEquals(listOf("get", "search", "timed"), http.names())
        assertEquals("MPLYt_78js9pEDBUZ-1", JSONObject(http.calls[2].body).getString("browseId"))
        // The page's own title and artist are what LRCLIB was asked for.
        assertTrue(http.calls[0].url.contains("artist_name=Luis%20Fonsi%20%26%20Daddy%20Yankee"))
    }

    @Test
    fun `without the page's details, one next request finds the Lyrics tab`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next.json"))
        http.ytTimed = HttpAnswer(200, fixture("ytm_timed.json"))
        assertTrue(finder.find(song) is LyricsResult.Found)
        assertEquals(listOf("get", "search", "next", "timed"), http.names())
        assertEquals("MPLYt_78js9pEDBUZ-1", JSONObject(http.calls[3].body).getString("browseId"))
    }

    @Test
    fun `timed beats plain, LRCLIB's plain beats YouTube's`() {
        http.lrclibGet = HttpAnswer(200, record(synced = null, plain = "Plain words").toString())
        http.ytNext = HttpAnswer(200, fixture("ytm_next.json"))
        http.ytTimed = HttpAnswer(200, fixture("ytm_timed.json"))
        assertEquals("LyricFind", (finder.find(song) as LyricsResult.Found).lyrics.source)

        http.calls.clear()
        http.ytTimed = HttpAnswer(200, fixture("ytm_video_untimed.json"))
        val plain = (finder.find(song) as LyricsResult.Found).lyrics
        assertEquals("LRCLIB", plain.source)
        assertEquals(listOf("Plain words"), plain.lines.map { it.text })
        // LRCLIB had plain lyrics: no need for YouTube's website answer.
        assertEquals(listOf("get", "next", "timed"), http.names())
    }

    @Test
    fun `YouTube's Android answer failing brings the website's plain lyrics`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next.json"))
        http.ytTimed = HttpAnswer(400)
        http.ytPlain = HttpAnswer(200, fixture("ytm_web_plain.json"))
        val lyrics = (finder.find(song) as LyricsResult.Found).lyrics
        assertEquals(false, lyrics.synced)
        assertEquals("Verse line 1", lyrics.lines.first().text)
        assertEquals(listOf("get", "search", "next", "timed", "plain"), http.names())
    }

    @Test
    fun `nobody has lyrics, or YouTube says it has none, is not found`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        assertEquals(LyricsResult.NotFound, finder.find(song))
        assertEquals(listOf("get", "search", "next"), http.names())

        http.calls.clear()
        val hint = YtmLyricsHint(song.videoId, hasLyrics = false)
        assertEquals(LyricsResult.NotFound, finder.find(song, hint))
        assertEquals(listOf("get", "search"), http.names())
    }

    @Test
    fun `YouTube answering what the app cannot read after LRCLIB answered is not found`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next.json"))
        http.ytTimed = HttpAnswer(200, "<html>changed</html>")
        http.ytPlain = HttpAnswer(403)
        assertEquals(LyricsResult.NotFound, finder.find(song))
    }

    // A needed YouTube request without an answer: "Try again", never a miss remembered for a week.

    @Test
    fun `YouTube's timed lyrics without an answer after LRCLIB's none is a failure`() {
        val hint = YtmLyricsHint(song.videoId, "Despacito", "Luis Fonsi", 229, "MPLYt_78js9pEDBUZ-1", true)
        http.ytTimed = HttpAnswer(-1)
        http.ytPlain = HttpAnswer(-1)
        assertEquals(LyricsResult.Failed(busy = false), finder.find(song, hint))
        assertEquals(listOf("get", "search", "timed", "plain"), http.names())
    }

    @Test
    fun `no answer to YouTube's next after LRCLIB's none is a failure`() {
        http.ytNext = HttpAnswer(-1)
        assertEquals(LyricsResult.Failed(busy = false), finder.find(song))
        assertEquals(listOf("get", "search", "next"), http.names())
    }

    @Test
    fun `a server error from YouTube is a failure too`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next.json"))
        http.ytTimed = HttpAnswer(503)
        http.ytPlain = HttpAnswer(200, """{"contents":{}}""")
        assertEquals(LyricsResult.Failed(busy = false), finder.find(song))
    }

    // LRCLIB takes lengths of 1 to 3600 s (found on the emulator: an 11:44:45 video got a 400).

    @Test
    fun `a video over an hour long is not asked about at LRCLIB`() {
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        val mix = song.copy(videoId = "gUbNlN_SqpE", durationSec = 42_285)
        assertEquals(LyricsResult.NotFound, finder.find(mix))
        assertEquals(listOf("next"), http.names())
        assertTrue(finder.lastSteps, finder.lastSteps.contains("LRCLIB not asked"))
    }

    @Test
    fun `a video over an hour that YouTube Music's page says has no lyrics needs no request`() {
        // Found on the emulator: nothing asked was taken for "nothing answered", "Lyrics need a connection".
        val mix = song.copy(videoId = "gUbNlN_SqpE", durationSec = 42_285)
        assertEquals(LyricsResult.NotFound, finder.find(mix, YtmLyricsHint(mix.videoId, "Seaside Coffee", "Healing Me", 42_285, hasLyrics = false)))
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun `LRCLIB refusing the question is its none, not a failure`() {
        http.lrclibGet = HttpAnswer(400)
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        assertEquals(LyricsResult.NotFound, finder.find(song))
        assertEquals(listOf("get", "next"), http.names())
    }

    // A cancelled lookup (the song changed, the sheet closed) asks nothing more.

    @Test
    fun `a cancelled lookup asks nothing`() {
        val result = finder.find(song) { true }
        assertTrue(http.calls.isEmpty())
        assertTrue("never a miss to remember", result != LyricsResult.NotFound)
    }

    @Test
    fun `a lookup cancelled after its first request makes no other`() {
        val result = finder.find(song) { http.calls.isNotEmpty() }
        assertEquals(listOf("get"), http.names())
        assertTrue("never a miss to remember", result != LyricsResult.NotFound)
    }

    @Test
    fun `a collaboration credited another way at LRCLIB is found by the search`() {
        val hint = YtmLyricsHint(song.videoId, "Despacito", "Luis Fonsi & Daddy Yankee", 229, "MPLYt_78js9pEDBUZ-1", true)
        val record = record(synced).put("artistName", "Luis Fonsi, Daddy Yankee")
        http.lrclibSearch = HttpAnswer(200, "[$record]")
        val lyrics = (finder.find(song, hint) as LyricsResult.Found).lyrics
        assertEquals("LRCLIB", lyrics.source)
        assertEquals(listOf("get", "search"), http.names())
    }

    @Test
    fun `an instrumental record says so`() {
        http.lrclibGet = HttpAnswer(200, record(synced = null, plain = null, instrumental = true).toString())
        val lyrics = (finder.find(song) as LyricsResult.Found).lyrics
        assertTrue(lyrics.instrumental)
        assertTrue(lyrics.lines.isEmpty())
    }

    @Test
    fun `no answer at all is no connection`() {
        http.lrclibGet = HttpAnswer(-1)
        http.lrclibSearch = HttpAnswer(-1)
        assertEquals(LyricsResult.NoConnection, finder.find(song))
        assertEquals(listOf("get", "next"), http.names())
    }

    @Test
    fun `LRCLIB down and YouTube without lyrics asks to try again later`() {
        http.lrclibGet = HttpAnswer(503)
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        assertEquals(LyricsResult.Failed(busy = false), finder.find(song))
    }

    @Test
    fun `429 honours Retry-After and asks LRCLIB nothing until then`() {
        http.lrclibGet = HttpAnswer(429, retryAfterSec = 120)
        http.ytNext = HttpAnswer(200, fixture("ytm_next_no_lyrics.json"))
        assertEquals(LyricsResult.Failed(busy = true), finder.find(song))
        assertEquals(listOf("get", "next"), http.names())

        http.calls.clear()
        clock += 119_000
        assertEquals(LyricsResult.Failed(busy = true), finder.find(song))
        assertEquals("LRCLIB is not asked while it said to wait", listOf("next"), http.names())

        http.calls.clear()
        clock += 2_000
        http.lrclibGet = HttpAnswer(200, record(synced).toString())
        assertTrue(finder.find(song) is LyricsResult.Found)
        assertEquals(listOf("get"), http.names())
    }

    @Test
    fun `429 without Retry-After waits a minute`() {
        http.lrclibGet = HttpAnswer(429)
        finder.find(song)
        assertEquals(clock + 60_000, finder.blockedUntil)
    }

    @Test
    fun `LRCLIB's requests are spaced`() {
        finder.find(song)
        // get, then search right after: the search waited for the spacing.
        assertEquals(listOf(LyricsFinder.LRCLIB_SPACING_MS), slept)
    }
}
