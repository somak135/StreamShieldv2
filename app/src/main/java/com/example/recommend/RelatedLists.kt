package com.example.recommend

import android.webkit.CookieManager
import com.example.download.NewPipeSupport
import com.example.download.RelatedVideo
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import java.util.Locale

/**
 * YouTube's related videos for a video, fetched light: the one InnerTube `next` request that
 * m.youtube.com itself makes when a video opens (client MWEB, signed out, with the WebView's
 * cookies like the page). Measured 21 Dec 2026: 1 request of ~30 KB in ~0.6 s, against NewPipe's
 * full video lookup (5 requests, ~80 KB, ~1.2 s, two of them for the video's streams, which
 * recommendations do not need). The answer holds m.youtube's related list
 * (`videoWithContextRenderer`, ~12) and the end-screen suggestions (`endScreenVideoRenderer`,
 * mostly the same videos, with their upload age).
 *
 * The player page receives the same list for every video it plays; `shield.js` reports it
 * (`onRelatedList`, read with [fromPage]), so watched videos need no request at all.
 */
object RelatedLists {
    private const val NEXT_URL = "https://m.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val MAX = 30
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** Blocking network call: YouTube's related videos for [videoId], in YouTube's order. */
    fun fetch(videoId: String): List<RelatedVideo> {
        NewPipeSupport.ensureInit()
        val version = YouTubeDestinations.clientVersion()
        val client = JSONObject()
            .put("clientName", "MWEB")
            .put("clientVersion", version)
            // English, so that "1.2M views" and "3 days ago" can be read; the titles are the
            // creators' own either way.
            .put("hl", "en")
            .put("gl", Locale.getDefault().country.ifBlank { "US" })
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("videoId", videoId)
        val headers = HashMap<String, List<String>>()
        headers["User-Agent"] = listOf(MOBILE_UA)
        headers["Origin"] = listOf("https://m.youtube.com")
        headers["Referer"] = listOf("https://m.youtube.com/")
        headers["X-YouTube-Client-Name"] = listOf("2")
        headers["X-YouTube-Client-Version"] = listOf(version)
        webViewCookies()?.let { headers["Cookie"] = listOf(it) }
        val response = NewPipe.getDownloader().postWithContentTypeJson(NEXT_URL, headers, body.toString().toByteArray())
        if (response.responseCode() != 200) throw IllegalStateException("HTTP ${response.responseCode()}")
        val videos = YouTubeDestinations.parse(JSONObject(response.responseBody()), MAX, YouTubeDestinations.RELATED_RENDERERS)
        ChannelAvatars.record(videos.map { it.channelId to it.avatarUrl })
        android.util.Log.i("StreamShield", "related list (light): $videoId, ${videos.size} videos")
        return toRelated(videos, videoId, System.currentTimeMillis())
    }

    /**
     * Blocking network call: YouTube's videos of this week for [query] (the website's search,
     * client WEB, filter "upload date: this week, type: video"; ~40 KB, 20 results, checked
     * 21 Dec 2026), in YouTube's order.
     */
    fun searchThisWeek(query: String): List<RelatedVideo> {
        NewPipeSupport.ensureInit()
        val version = YouTubeDestinations.clientVersion()
        val client = JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", version)
            .put("hl", "en")
            .put("gl", Locale.getDefault().country.ifBlank { "US" })
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("query", query).put("params", THIS_WEEK)
        val headers = HashMap<String, List<String>>()
        headers["Origin"] = listOf("https://www.youtube.com")
        headers["Referer"] = listOf("https://www.youtube.com/")
        headers["X-YouTube-Client-Name"] = listOf("1")
        headers["X-YouTube-Client-Version"] = listOf(version)
        val response = NewPipe.getDownloader().postWithContentTypeJson(SEARCH_URL, headers, body.toString().toByteArray())
        if (response.responseCode() != 200) throw IllegalStateException("HTTP ${response.responseCode()}")
        val videos = YouTubeDestinations.parse(JSONObject(response.responseBody()), MAX)
        ChannelAvatars.record(videos.map { it.channelId to it.avatarUrl })
        android.util.Log.i("StreamShield", "this week's videos (light): \"$query\", ${videos.size} videos")
        return toRelated(videos, "", System.currentTimeMillis())
    }

    private const val SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    /** Search filter: upload date this week, type video. */
    private const val THIS_WEEK = "EgQIAxAB"

    /** Parsed lists as [RelatedVideo]s: no live streams, not the video itself. */
    fun toRelated(videos: List<ChipVideo>, videoId: String, now: Long): List<RelatedVideo> =
        videos.filter { !it.live && it.videoId != videoId }.map { v ->
            val parts = v.meta.split(" · ")
            val age = parts.firstOrNull { it.contains("ago") }.orEmpty()
            RelatedVideo(
                videoId = v.videoId,
                title = v.title,
                channelId = v.channelId,
                channelName = v.channelName,
                durationSec = v.durationSec,
                viewCount = parseCount(parts.firstOrNull { it.contains("view") }.orEmpty()),
                uploadedAt = parseAgo(age, now),
                uploadedText = age,
                isShort = false
            )
        }

    /**
     * The related list `shield.js` reported for a video the player page opened:
     * `{"seed": id, "items": [{"id", "title", "channel", "channelId", "dur", "views", "age"}]}`.
     */
    fun fromPage(json: String, now: Long): Pair<String, List<RelatedVideo>>? = try {
        val root = JSONObject(json)
        val seed = root.optString("seed")
        val items = root.optJSONArray("items")
        if (!VIDEO_ID.matches(seed) || items == null) {
            null
        } else {
            val out = LinkedHashMap<String, RelatedVideo>()
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (!VIDEO_ID.matches(id) || id == seed || out.containsKey(id)) continue
                val age = o.optString("age")
                out[id] = RelatedVideo(
                    videoId = id,
                    title = o.optString("title"),
                    channelId = o.optString("channelId").takeIf { it.startsWith("UC") }.orEmpty(),
                    channelName = o.optString("channel"),
                    durationSec = o.optInt("dur", 0).coerceAtLeast(0),
                    viewCount = parseCount(o.optString("views")),
                    uploadedAt = parseAgo(age, now),
                    uploadedText = age,
                    isShort = false
                )
                if (out.size >= MAX) break
            }
            if (out.isEmpty()) null else seed to out.values.toList()
        }
    } catch (_: Exception) {
        null
    }

    /** "3.2B views", "12K views", "1,234 views" (English); 0 when not readable. */
    fun parseCount(text: String): Long {
        val m = Regex("""([\d.,]+)\s*([KMB])?""", RegexOption.IGNORE_CASE).find(text.trim()) ?: return 0L
        val unit = when (m.groupValues[2].uppercase()) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        val number = if (unit == 1.0) m.groupValues[1].replace(",", "").replace(".", "") else m.groupValues[1].replace(",", "")
        return ((number.toDoubleOrNull() ?: return 0L) * unit).toLong()
    }

    /** "3 days ago", "Streamed 2 weeks ago" (English) as a time (ms) before [now]; 0 when not readable. */
    fun parseAgo(text: String, now: Long): Long {
        val m = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""", RegexOption.IGNORE_CASE).find(text) ?: return 0L
        val n = m.groupValues[1].toLongOrNull() ?: return 0L
        val unit = when (m.groupValues[2].lowercase()) {
            "second" -> 1_000L
            "minute" -> 60_000L
            "hour" -> 3_600_000L
            "day" -> DAY_MS
            "week" -> 7 * DAY_MS
            "month" -> 30 * DAY_MS
            else -> 365 * DAY_MS
        }
        return now - n * unit
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun webViewCookies(): String? = try {
        CookieManager.getInstance().getCookie("https://m.youtube.com")?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }
}
