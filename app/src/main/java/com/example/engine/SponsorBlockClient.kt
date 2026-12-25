package com.example.engine

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * One part of a video from SponsorBlock: [start] and [end] in seconds (equal for a highlight),
 * SponsorBlock's [category] and [action] ("skip", "mute", "poi" for a highlight, "full" for a
 * label on the whole video) and the first characters of its UUID as [id] (stable across lookups:
 * the page remembers by it which parts were undone).
 */
data class SponsorSegment(
    val start: Double,
    val end: Double,
    val category: String,
    val action: String,
    val id: String
)

/** The outcome of one lookup: [found] for this video (may be empty), or [failed] (no answer). */
data class SponsorLookup(val segments: List<SponsorSegment>, val failed: Boolean = false) {
    companion object {
        val NONE = SponsorLookup(emptyList())
        val FAILED = SponsorLookup(emptyList(), failed = true)
    }
}

/**
 * Fetches crowd-sourced segments from SponsorBlock (https://sponsor.ajay.app) without telling it
 * which video is playing: the request names only the first 4 hex characters of the SHA-256 of the
 * video id (`/api/skipSegments/<prefix>`), SponsorBlock answers with the segments of every video
 * whose id hashes to that prefix (about 150 of them, ~55 KB, December 2026), and the app keeps
 * this video's. 404 means "none for any of them". Answers are kept in memory for an hour (the same
 * video reopened, the page reloaded) for at most [CACHE_SIZE] videos.
 */
class SponsorBlockClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: String = BASE_URL,
    private val now: () -> Long = System::currentTimeMillis
) {
    private class Cached(val categories: List<String>, val lookup: SponsorLookup, val at: Long)

    private val cache = object : LinkedHashMap<String, Cached>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?) = size > CACHE_SIZE
    }

    /**
     * Blocking; call from Dispatchers.IO. The segments of [videoId] in [categories] (SponsorBlock's
     * names), sorted by start. Never throws: no answer is [SponsorLookup.FAILED].
     */
    fun lookup(videoId: String, categories: List<String>): SponsorLookup {
        if (!VIDEO_ID.matches(videoId) || categories.isEmpty()) return SponsorLookup.NONE
        synchronized(cache) {
            cache[videoId]?.let { if (it.categories == categories && now() - it.at < CACHE_MS) return it.lookup }
        }
        val request = Request.Builder().url(lookupUrl(videoId, categories, baseUrl)).header("User-Agent", "StreamShield/1.0").build()
        val lookup = try {
            httpClient.newCall(request).execute().use { response ->
                when {
                    // 404: no segments for any video with this prefix.
                    response.code == 404 -> SponsorLookup.NONE
                    !response.isSuccessful -> SponsorLookup.FAILED
                    else -> parseLookup(response.body?.string().orEmpty(), videoId, categories)
                }
            }
        } catch (_: Exception) {
            SponsorLookup.FAILED
        }
        if (!lookup.failed) synchronized(cache) { cache[videoId] = Cached(categories, lookup, now()) }
        return lookup
    }

    companion object {
        const val BASE_URL = "https://sponsor.ajay.app"
        private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
        /** The action types the app handles; "full" (the whole video is one category) is counted only. */
        val ACTION_TYPES = listOf("skip", "mute", "poi", "full")
        private const val PREFIX_LENGTH = 4
        private const val CACHE_SIZE = 24
        private const val CACHE_MS = 60 * 60 * 1000L
        /** Shorter skips and mutes are left out: mostly mistakes, and a skip that short only stutters. */
        private const val MIN_LENGTH_S = 1.0
        private const val ID_LENGTH = 16

        /** The first [PREFIX_LENGTH] hex characters of the SHA-256 of [videoId]: all SponsorBlock is told. */
        fun hashPrefix(videoId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.substring(0, PREFIX_LENGTH)
        }

        fun lookupUrl(videoId: String, categories: List<String>, baseUrl: String = BASE_URL): String =
            "$baseUrl/api/skipSegments/${hashPrefix(videoId)}".toHttpUrl().newBuilder()
                .addQueryParameter("categories", JSONArray(categories).toString())
                .addQueryParameter("actionTypes", JSONArray(ACTION_TYPES).toString())
                .build()
                .toString()

        /**
         * Keeps [videoId]'s segments from a hashed answer (an array of `{videoID, segments}`), in
         * [categories] and with a known action type, sorted by start. An answer that cannot be read
         * is [SponsorLookup.FAILED]; one without this video is [SponsorLookup.NONE].
         */
        fun parseLookup(json: String, videoId: String, categories: List<String>): SponsorLookup {
            val videos = try {
                JSONArray(json)
            } catch (_: Exception) {
                return SponsorLookup.FAILED
            }
            for (i in 0 until videos.length()) {
                val video = videos.optJSONObject(i) ?: continue
                if (video.optString("videoID") != videoId) continue
                return SponsorLookup(parseSegments(video.optJSONArray("segments") ?: JSONArray(), categories))
            }
            return SponsorLookup.NONE
        }

        fun parseSegments(array: JSONArray, categories: List<String>): List<SponsorSegment> {
            val result = ArrayList<SponsorSegment>(array.length())
            val seen = HashSet<String>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val category = item.optString("category")
                if (category !in categories) continue
                val action = item.optString("actionType", "skip").ifBlank { "skip" }
                if (action !in ACTION_TYPES) continue
                val segment = item.optJSONArray("segment")
                val start = segment?.optDouble(0, Double.NaN) ?: Double.NaN
                val end = segment?.optDouble(1, Double.NaN) ?: Double.NaN
                when (action) {
                    "skip", "mute" -> if (start.isNaN() || end.isNaN() || start < 0 || end - start < MIN_LENGTH_S) continue
                    "poi" -> if (start.isNaN() || start < 0) continue
                }
                val id = item.optString("UUID").ifBlank { "$category-$i" }.take(ID_LENGTH)
                if (!seen.add(id)) continue
                result += SponsorSegment(
                    start = if (start.isNaN()) 0.0 else start,
                    end = if (action == "poi") start else if (end.isNaN()) 0.0 else end,
                    category = category,
                    action = action,
                    id = id
                )
            }
            return result.sortedBy { it.start }
        }

        /** For the page (`setSponsorSegments`): `[{"s":start,"e":end,"c":category,"a":action,"id":id}]`. */
        fun segmentsToJson(segments: List<SponsorSegment>): String {
            val array = JSONArray()
            segments.forEach {
                array.put(JSONObject().put("s", it.start).put("e", it.end).put("c", it.category).put("a", it.action).put("id", it.id))
            }
            return array.toString()
        }
    }
}
