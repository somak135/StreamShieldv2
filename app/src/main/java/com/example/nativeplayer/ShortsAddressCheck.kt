package com.example.nativeplayer

import com.example.download.VideoCandidate
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Whether YouTube itself calls a video a Short, for a Short opened as `/watch?v=` that the app
 * has never seen (final check of 28 Dec 2026: NewPipe's `isShortFormContent` is false for a lookup
 * by video id, so such a Short played natively, and the native player has no Shorts end).
 *
 * Asked only for a video that could be a Short by its streams ([ShortsAddressRule.worthAsking]:
 * upright or square, and at most 3 minutes, YouTube's own Shorts rule since October 2024), so an
 * ordinary landscape video costs nothing. The question is one `HEAD
 * https://www.youtube.com/shorts/<id>` without cookies and without following redirects: a Short
 * answers 200, any other video 303 to `/watch?v=<id>`. Measured from the PC on 28 Dec 2026 (curl,
 * no cookies, with and without a user agent): Short 0SV9XFtqNAo 200 after 1.0-1.4 s; video
 * IHZwWFHWa-w 303 to /watch after 0.13-0.17 s; from www.youtube.com with a phone's user agent
 * YouTube first redirects to m.youtube.com, so the request carries OkHttp's own agent. Only the
 * video id goes to YouTube, which the extraction has just asked about anyway; nothing about the
 * person. Answers are kept in memory for the process ([MAX] videos).
 */
class ShortsAddressCheck(
    private val client: OkHttpClient = defaultClient,
    private val base: String = "https://www.youtube.com"
) {
    private val known = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > MAX
    }

    /** The answer kept for [videoId] (true: a Short), or null when not asked yet (any thread). */
    fun cached(videoId: String): Boolean? = synchronized(known) { known[videoId] }

    /**
     * Blocking (off the main thread): true for a Short, false for another video, null when YouTube
     * gave no clear answer (no connection, a timeout, a consent page). Only clear answers are kept.
     */
    fun ask(videoId: String): Boolean? {
        cached(videoId)?.let { return it }
        val answer = try {
            val request = Request.Builder().url("$base/shorts/$videoId").head().build()
            client.newCall(request).execute().use { r -> ShortsAddressRule.answer(r.code, r.header("Location"), videoId) }
        } catch (_: Exception) {
            null
        }
        if (answer != null) synchronized(known) { known[videoId] = answer }
        return answer
    }

    /** Unit tests only (FreshAppSingletons): no answer carries from one test to the next. */
    fun clearForTests() = synchronized(known) { known.clear() }

    companion object {
        /** Answers kept. */
        const val MAX = 300

        /** A Short's 200 took up to 1.4 s from the PC; the extraction already took its time. */
        const val TIMEOUT_MS = 4_000L

        /**
         * No cookies, redirects not followed (the 303 is the answer), a short limit. (A HEAD has no
         * body, so Diagnostics' "app downloads" counter, DataUsage, has nothing to count here.)
         */
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
        }

        /** The app's one check (its answers kept for the process). */
        val shared: ShortsAddressCheck by lazy { ShortsAddressCheck() }
    }
}

/** [ShortsAddressCheck]'s pure parts (JVM tests). */
object ShortsAddressRule {
    /** YouTube's longest Short (s; 3 minutes since October 2024), and a second for rounding. */
    const val MAX_SHORT_SEC = 181

    /**
     * Whether a video could be a Short by its streams: at most [MAX_SHORT_SEC] long (0: not known)
     * and upright or square ([VideoCandidate.height] is the format's height, [VideoCandidate.width]
     * its width; a stream whose width is not known does not rule it out).
     */
    fun worthAsking(videos: List<VideoCandidate>, durationSec: Int): Boolean {
        if (durationSec > MAX_SHORT_SEC) return false
        val sized = videos.filter { it.width > 0 && it.height > 0 }
        if (sized.isEmpty()) return true
        return sized.any { it.height >= it.width }
    }

    /**
     * YouTube's answer to `HEAD /shorts/<id>`: 200 is a Short; a redirect to that video's watch
     * page is not; anything else (a consent page, an error) is no answer (null).
     */
    fun answer(code: Int, location: String?, videoId: String): Boolean? = when {
        code == 200 -> true
        code in 300..399 && location != null && location.substringAfter("://", location).let { rest ->
            val path = rest.substring(rest.indexOf('/').coerceAtLeast(0))
            path.startsWith("/watch") && "v=$videoId" in path
        } -> false
        else -> null
    }

    /**
     * Whether the extraction's video is left to the page as a Short: NewPipe says so, or it could
     * be one by its streams and YouTube's `/shorts/` address [ask]s say so, or gives no clear
     * answer (upright and that short is YouTube's own Shorts rule, and the page plays any video).
     */
    fun isShort(shortFormContent: Boolean, videos: List<VideoCandidate>, durationSec: Int, ask: () -> Boolean?): Boolean {
        if (shortFormContent) return true
        if (!worthAsking(videos, durationSec)) return false
        return ask() ?: true
    }
}
