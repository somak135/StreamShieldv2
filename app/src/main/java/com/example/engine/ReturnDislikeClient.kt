package com.example.engine

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * The outcome of one lookup: [dislikes] is the estimate to show, null when the service knows
 * nothing about the video (never voted on, deleted); [failed] when there was no usable answer
 * (no connection, an error, backing off after 429).
 */
data class DislikeLookup(val dislikes: Long?, val failed: Boolean = false) {
    companion object {
        val NO_DATA = DislikeLookup(null)
        val FAILED = DislikeLookup(null, failed = true)
    }
}

/**
 * A video's estimated dislike count for a page to show by its Dislike button ([count] null: none
 * known, the page shows nothing). Handed to the page as `setDislikes(videoId, count)`. [failed]: the
 * lookup failed; the page gets it as "none known" (a video page then shows YouTube's own like count
 * alone, which needs no lookup), and the video is asked about again when the app shows next.
 */
data class DislikeCount(val videoId: String, val count: Long?, val failed: Boolean = false) {
    /** The page call (shield.js `window.__streamShield.setDislikes`). */
    fun pageCall(): String = "setDislikes(${JSONObject.quote(videoId)}, ${count ?: "null"})"
}

/**
 * "Show dislike count" (Settings → Ad shield; off by default, the owner's decision of
 * 2026-12-25): Return YouTube Dislike's estimate for one video, from
 * `GET https://returnyoutubedislikeapi.com/votes?videoId=<id>` (public, no key, about 0.2 KB,
 * 0.2-0.4 s; measured December 2026). Unlike SponsorBlock there is no hashed lookup: the service
 * learns the video id and the phone's address, which is why the switch is off by default and only
 * videos opened in front are asked about (the ViewModel decides that). Nothing is ever sent but
 * the id: no votes, no account.
 *
 * The answer: `{id, likes, dislikes, rawLikes, rawDislikes, rating, viewCount, deleted, ...}`.
 * `dislikes` is the estimate to show (`rawDislikes` counts only the service's own users' votes).
 * An id it has never seen answers 200 with `dislikes: 0` and `rawDislikes: null`: that is "no
 * data", not "0 dislikes" ([parse]). Answers are kept in memory for an hour for at most
 * [CACHE_SIZE] videos (the same video reopened, a Short swiped back to). Errors are not kept;
 * 429 (the service's limit: 100 a minute, 10,000 a day per client) stops all lookups for its
 * `Retry-After`, or [BACKOFF_MS], at most [MAX_BACKOFF_MS].
 */
class ReturnDislikeClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = BASE_URL,
    private val now: () -> Long = System::currentTimeMillis
) {
    private class Cached(val lookup: DislikeLookup, val at: Long)

    private val cache = object : LinkedHashMap<String, Cached>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?) = size > CACHE_SIZE
    }

    /** No request before this time (ms since 1970): the service answered 429. */
    @Volatile
    private var backoffUntil = 0L

    /**
     * Blocking; call from Dispatchers.IO. [videoId]'s estimate. Never throws: no usable answer is
     * [DislikeLookup.FAILED]; an id that is not a YouTube video id is never sent.
     */
    fun lookup(videoId: String): DislikeLookup {
        if (!VIDEO_ID.matches(videoId)) return DislikeLookup.NO_DATA
        synchronized(cache) {
            cache[videoId]?.let { if (now() - it.at < CACHE_MS) return it.lookup }
        }
        if (now() < backoffUntil) return DislikeLookup.FAILED
        val request = Request.Builder().url(lookupUrl(videoId, baseUrl)).header("User-Agent", "StreamShield/1.0").build()
        val started = now()
        val lookup = try {
            httpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 429 -> {
                        backoffUntil = now() + backoffMs(response.header("Retry-After"))
                        DislikeLookup.FAILED
                    }
                    !response.isSuccessful -> DislikeLookup.FAILED
                    else -> parse(response.body?.string().orEmpty(), videoId)
                }.also { log("HTTP ${response.code} in ${now() - started} ms") }
            }
        } catch (e: Exception) {
            log("failed (${e.javaClass.simpleName})")
            DislikeLookup.FAILED
        }
        if (!lookup.failed) synchronized(cache) { cache[videoId] = Cached(lookup, now()) }
        return lookup
    }

    // One line per request, never the video id (Logcat is readable over USB and in bug reports).
    private fun log(what: String) {
        try {
            Log.i(TAG, "Return YouTube Dislike: $what")
        } catch (_: RuntimeException) {
            // JVM unit tests without Android's Log.
        }
    }

    companion object {
        const val BASE_URL = "https://returnyoutubedislikeapi.com"
        private const val TAG = "StreamShield"
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
        const val CACHE_SIZE = 100
        const val CACHE_MS = 60 * 60 * 1000L
        /** After a 429 without a usable Retry-After. */
        const val BACKOFF_MS = 2 * 60 * 1000L
        const val MAX_BACKOFF_MS = 10 * 60 * 1000L

        fun lookupUrl(videoId: String, baseUrl: String = BASE_URL): String =
            "$baseUrl/votes".toHttpUrl().newBuilder().addQueryParameter("videoId", videoId).build().toString()

        /** How long to wait after a 429: its Retry-After in seconds (1 s to [MAX_BACKOFF_MS]), else [BACKOFF_MS]. */
        fun backoffMs(retryAfter: String?): Long {
            val seconds = retryAfter?.trim()?.toLongOrNull() ?: return BACKOFF_MS
            return (seconds * 1000L).coerceIn(1000L, MAX_BACKOFF_MS)
        }

        /**
         * Reads an answer for [videoId]. No data (null): deleted, or never voted on (`rawDislikes`
         * null with no estimate; an estimate without the service's own votes, from its archive of
         * YouTube's old counts, is shown). An answer that cannot be read, is for another video or
         * has no count is [DislikeLookup.FAILED].
         */
        fun parse(json: String, videoId: String): DislikeLookup {
            val o = try {
                JSONObject(json)
            } catch (_: Exception) {
                return DislikeLookup.FAILED
            }
            val id = o.optString("id")
            if (id.isNotEmpty() && id != videoId) return DislikeLookup.FAILED
            if (o.optBoolean("deleted", false)) return DislikeLookup.NO_DATA
            if (!o.has("dislikes") || o.isNull("dislikes")) return DislikeLookup.FAILED
            val dislikes = o.optDouble("dislikes", Double.NaN)
            if (dislikes.isNaN() || dislikes < 0) return DislikeLookup.FAILED
            val raw = if (o.isNull("rawDislikes")) null else o.optDouble("rawDislikes", Double.NaN).takeUnless { it.isNaN() }
            if (raw == null && dislikes <= 0.0) return DislikeLookup.NO_DATA
            return DislikeLookup(dislikes.toLong())
        }

        /**
         * The video on the player page whose count can be shown: a YouTube watch or live page.
         * Not YouTube Music (no Dislike button the app marks) and not a Short opened there
         * (m.youtube's Shorts have no Dislike; the Shorts tab asks for its own).
         */
        fun videoPageId(url: String, videoId: String): String? {
            if (!VIDEO_ID.matches(videoId)) return null
            val uri = try {
                URI(url)
            } catch (_: Exception) {
                return null
            }
            val host = uri.host?.lowercase() ?: return null
            if (host != "m.youtube.com" && host != "www.youtube.com" && host != "youtube.com") return null
            val path = uri.path.orEmpty()
            return if (path == "/watch" || path.startsWith("/live/")) videoId else null
        }
    }
}
