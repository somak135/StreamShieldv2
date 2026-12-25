package com.example.lyrics

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** An HTTP answer: [code] -1 when there was none (no connection, a timeout). */
data class HttpAnswer(val code: Int, val body: String = "", val retryAfterSec: Long? = null)

/** The requests lyrics need; blocking (call from an IO thread). Tests use a fake. */
interface LyricsHttp {
    fun get(url: String, headers: Map<String, String>): HttpAnswer
    fun postJson(url: String, headers: Map<String, String>, body: String): HttpAnswer

    /** Stops the requests in flight (they answer -1): the lookup was cancelled. */
    fun cancelAll() {}
}

/** [LyricsHttp] over OkHttp: no cookies, nothing but the headers given. */
class OkLyricsHttp(base: OkHttpClient) : LyricsHttp {
    private val lrclib = base.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
    private val youtube = base.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    private val inFlight: MutableSet<Call> = Collections.newSetFromMap(ConcurrentHashMap())

    override fun get(url: String, headers: Map<String, String>): HttpAnswer =
        call(lrclib, Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.get().build())

    override fun postJson(url: String, headers: Map<String, String>, body: String): HttpAnswer =
        call(
            youtube,
            Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
                .post(body.toRequestBody("application/json".toMediaType())).build()
        )

    override fun cancelAll() {
        inFlight.forEach { it.cancel() }
    }

    private fun call(client: OkHttpClient, request: Request): HttpAnswer {
        val call = client.newCall(request)
        inFlight += call
        return try {
            call.execute().use { response ->
                HttpAnswer(
                    code = response.code,
                    body = if (response.code == 200 || response.code == 404) response.body?.string().orEmpty() else "",
                    retryAfterSec = response.header("Retry-After")?.trim()?.toLongOrNull()
                )
            }
        } catch (_: Exception) {
            HttpAnswer(-1)
        } finally {
            inFlight -= call
        }
    }
}

/**
 * Finds a song's lyrics, in the owner's order (25 Dec 2026):
 *  1. LRCLIB `/api/get` (cleaned title, first artist, length; the record must be within 4 s);
 *  2. LRCLIB `/api/search` (title and artist fields), only when `/get` found no record;
 *  3. YouTube Music's timed lyrics (its Android client browsing the song's Lyrics tab; the tab's
 *     id comes from the page, else from one `next` request);
 *  4. plain lyrics: LRCLIB's first (synced beats plain, LRCLIB beats YouTube at equal quality),
 *     else YouTube's (from the Android answer, else the website's browse);
 *  5. none.
 * LRCLIB asks clients to keep to about 90 requests a minute per address and to honour
 * `Retry-After` on 429: after one, LRCLIB is not asked again until that time has passed (in
 * memory), and requests to it are at least [LRCLIB_SPACING_MS] apart. Its User-Agent names the
 * app, its version and its page ([userAgent]); nothing else is sent (no cookies, no id). LRCLIB
 * takes lengths of 1 to 3600 s only (400 otherwise), so a longer video is not asked about there.
 * YouTube's answers are best effort: an answer the app cannot read (its private client changed)
 * just means no lyrics from YouTube. But a needed YouTube request that got no answer (no
 * connection, a timeout, a 5xx) turns a lookup that found nothing into a failure ("Try again"),
 * not "no lyrics", which would be remembered for a week.
 * Blocking; one lookup at a time ([LyricsService] serialises them). [find]'s `cancelled` is read
 * before every request: a cancelled lookup asks nothing more.
 */
class LyricsFinder(
    private val http: LyricsHttp,
    private val userAgent: String,
    /** The website's client version (WEB_REMIX), as the app's YouTube Music requests use. */
    private val webVersion: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val lrclibBase: String = LRCLIB_BASE
) {
    @Volatile private var lrclibBlockedUntil = 0L
    @Volatile private var lastLrclibAt = 0L

    /** What happened on the way (Diagnostics: one line per lookup, no titles). */
    @Volatile var lastSteps: String = ""
        private set

    fun find(song: LyricsSong, hint: YtmLyricsHint? = null, cancelled: () -> Boolean = { false }): LyricsResult {
        val trace = Trace(cancelled)
        try {
            return findInner(song, hint, trace)
        } finally {
            lastSteps = trace.steps.joinToString(" · ")
        }
    }

    /**
     * One lookup's requests: what they answered (Diagnostics), whether any was made ([asked]; a
     * video over an hour that YouTube Music's page says has no lyrics needs none) and answered,
     * and whether a needed YouTube request got no answer ([youtubeUnanswered]).
     */
    private class Trace(private val cancelled: () -> Boolean) {
        val steps = ArrayList<String>()
        var asked = false
        var answered = false
        var youtubeUnanswered = false

        /** [request], unless the lookup was cancelled (then -1 without asking). */
        fun ask(name: String, request: () -> HttpAnswer): HttpAnswer {
            if (cancelled()) {
                steps += "$name cancelled"
                return HttpAnswer(-1)
            }
            asked = true
            val answer = request()
            steps += "$name ${if (answer.code == -1) "no answer" else answer.code.toString()}"
            if (answer.code != -1) answered = true
            return answer
        }

        /** A YouTube request: no answer or a server error means "not known", not "none". */
        fun askYouTube(name: String, request: () -> HttpAnswer): HttpAnswer =
            ask(name, request).also { if (it.code == -1 || it.code >= 500) youtubeUnanswered = true }
    }

    private fun findInner(song: LyricsSong, hint: YtmLyricsHint?, trace: Trace): LyricsResult {
        // YouTube Music's own title and artist are cleaner than a music video's title.
        val asked = if (hint != null && hint.videoId == song.videoId && hint.title.isNotBlank()) {
            song.copy(title = hint.title, artist = hint.artist.ifBlank { song.artist }, durationSec = song.durationSec.takeIf { it > 0 } ?: hint.durationSec)
        } else song
        val q = LyricsMatch.query(asked)
        var plainCandidate: Lyrics? = null
        // LRCLIB answered: no record, or one that is not this recording. Its miss is certain.
        var lrclibSure = false
        var lrclibBusy = false

        // 1-2. LRCLIB, which has nothing longer than an hour (a 12-hour mix is not a song).
        if (q.durationSec > LRCLIB_MAX_DURATION_S) {
            trace.steps += "LRCLIB not asked (over an hour)"
            lrclibSure = true
        } else {
            val get = trace.ask("get") { lrclib(LyricsMatch.getUrl(lrclibBase, q)) }
            var searchNeeded = false
            when (get.code) {
                200 -> {
                    val record = try { LyricsMatch.parseRecord(JSONObject(get.body)) } catch (_: Exception) { null }
                    if (record != null && LyricsMatch.durationFits(record, q)) {
                        lrclibSure = true
                        fromRecord(record)?.let { if (it.synced || it.instrumental) return LyricsResult.Found(it) else plainCandidate = it }
                    } else {
                        searchNeeded = true
                    }
                }
                404 -> searchNeeded = true
                // LRCLIB refused the question (its checks on title, artist or length): it has none.
                400 -> lrclibSure = true
                429 -> lrclibBusy = true
            }
            if (searchNeeded) {
                val search = trace.ask("search") { lrclib(LyricsMatch.searchUrl(lrclibBase, q)) }
                when (search.code) {
                    200 -> {
                        lrclibSure = true
                        LyricsMatch.pick(LyricsMatch.parseRecords(search.body), q)?.let { record ->
                            fromRecord(record)?.let { if (it.synced || it.instrumental) return LyricsResult.Found(it) else plainCandidate = it }
                        }
                    }
                    400, 404 -> lrclibSure = true
                    429 -> lrclibBusy = true
                }
            }
        }

        // 3. YouTube Music's timed lyrics; its plain text when LRCLIB has none either.
        var youtubePlain: Lyrics? = null
        try {
            val tab = lyricsTab(song.videoId, hint, trace)
            if (tab != null && tab.available) {
                val timed = trace.askYouTube("yt timed") {
                    http.postJson(YouTubeLyrics.BROWSE_URL, YouTubeLyrics.androidHeaders, YouTubeLyrics.androidBody(tab.browseId))
                }
                val fromAndroid = if (timed.code == 200) parse(timed.body)?.let(YouTubeLyrics::timed) else null
                if (fromAndroid != null && fromAndroid.synced) return LyricsResult.Found(fromAndroid)
                youtubePlain = fromAndroid
                if (youtubePlain == null && plainCandidate == null) {
                    val version = webVersion()
                    val web = trace.askYouTube("yt plain") {
                        http.postJson(YouTubeLyrics.BROWSE_URL, YouTubeLyrics.webHeaders(version), YouTubeLyrics.webBrowseBody(tab.browseId, version))
                    }
                    if (web.code == 200) youtubePlain = parse(web.body)?.let(YouTubeLyrics::plain)
                }
            }
        } catch (_: Exception) {
            // YouTube's private client changed: go on without it.
        }

        // 4. Plain lyrics: LRCLIB's, else YouTube's. 5. None.
        plainCandidate?.let { return LyricsResult.Found(it) }
        youtubePlain?.let { return LyricsResult.Found(it) }
        return when {
            trace.asked && !trace.answered -> LyricsResult.NoConnection
            // A needed YouTube request got no answer (weak signal, a timeout, a server error): not
            // known, so not remembered as "no lyrics" (for a week, and a download's only lookup).
            trace.youtubeUnanswered -> LyricsResult.Failed(busy = lrclibBusy)
            // LRCLIB has none for sure and YouTube answered: none, or nothing the app can read (its
            // private client is best effort: a broken one must not make every song "try again").
            lrclibSure -> LyricsResult.NotFound
            else -> LyricsResult.Failed(busy = lrclibBusy)
        }
    }

    /** The Lyrics tab: from the page when it named one, else one `next` request. */
    private fun lyricsTab(videoId: String, hint: YtmLyricsHint?, trace: Trace): YtmLyricsTab? {
        if (hint != null && hint.videoId == videoId) {
            if (!hint.hasLyrics) return YtmLyricsTab(hint.lyricsId, available = false)
            if (hint.lyricsId.isNotBlank()) return YtmLyricsTab(hint.lyricsId, available = true)
        }
        val version = webVersion()
        val next = trace.askYouTube("yt next") {
            http.postJson(YouTubeLyrics.NEXT_URL, YouTubeLyrics.webHeaders(version), YouTubeLyrics.nextBody(videoId, version))
        }
        if (next.code != 200) return null
        return parse(next.body)?.let(YouTubeLyrics::lyricsTab) ?: YtmLyricsTab("", available = false)
    }

    private fun fromRecord(record: LrclibRecord): Lyrics? {
        if (record.instrumental) return Lyrics.instrumental(Lyrics.LRCLIB, Lyrics.LRCLIB_CREDIT)
        val synced = LrcParser.parse(record.syncedLyrics)
        if (synced.any { !it.isGap }) return Lyrics(synced, synced = true, source = Lyrics.LRCLIB, credit = Lyrics.LRCLIB_CREDIT)
        val plain = LrcParser.plain(record.plainLyrics)
        if (plain.isNotEmpty()) return Lyrics(plain, synced = false, source = Lyrics.LRCLIB, credit = Lyrics.LRCLIB_CREDIT)
        return null
    }

    /** One LRCLIB request, unless LRCLIB asked the app to wait (then 429 without asking). */
    private fun lrclib(url: String): HttpAnswer {
        val t = now()
        if (t < lrclibBlockedUntil) return HttpAnswer(429)
        val wait = lastLrclibAt + LRCLIB_SPACING_MS - t
        if (wait > 0) sleep(wait)
        lastLrclibAt = now()
        val answer = http.get(url, mapOf("User-Agent" to userAgent, "Accept" to "application/json"))
        if (answer.code == 429) {
            val seconds = (answer.retryAfterSec ?: DEFAULT_RETRY_AFTER_S).coerceIn(1L, MAX_RETRY_AFTER_S)
            lrclibBlockedUntil = now() + seconds * 1000L
        }
        return answer
    }

    private fun parse(body: String): JSONObject? = try { JSONObject(body) } catch (_: Exception) { null }

    /** Until when LRCLIB is not asked (ms since 1970; 0: free). */
    val blockedUntil: Long get() = lrclibBlockedUntil

    /** Stops the requests in flight (the lookup was cancelled; [find]'s `cancelled` stops the rest). */
    fun cancelRequests() = http.cancelAll()

    companion object {
        const val LRCLIB_BASE = "https://lrclib.net"
        const val LRCLIB_SPACING_MS = 300L
        /** A 429 without Retry-After: wait a minute (LRCLIB counts per minute). */
        const val DEFAULT_RETRY_AFTER_S = 60L
        const val MAX_RETRY_AFTER_S = 3600L
        /** LRCLIB's longest length: longer, it answers 400 "duration: must be between 1 and 3600". */
        const val LRCLIB_MAX_DURATION_S = 3600

        fun userAgent(versionName: String) = "StreamShield/$versionName (https://github.com/somak135/StreamShieldv2)"
    }
}
