package com.example.data

import android.content.Context
import com.example.recommend.YouTubeDestinations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/*
 * The Subscriptions tab's fallback while YouTube's feeds are down (the owner's decisions of
 * 25 Dec 2026). YouTube's feed server (www.youtube.com/feeds/videos.xml) answered 503 for every
 * channel from about 18 Dec 2026, for days. Then a channel's uploads are read the way YouTube's
 * mobile site shows its automatic playlists (InnerTube `browse`, client MWEB, signed out, no
 * cookies), only for channels whose feed answered 503, another 5xx or not at all (a 404 stays
 * GoneRule's business), within a budget ([FeedFallbackRule]).
 *
 * Measured 25 Dec 2026 on five channels (gzip as received; first page of each):
 * - Videos playlist `VLUULF…` (MWEB): 20 long videos, 10.2-11.2 KB; each with id, title, length,
 *   views and "3 days ago". The channel's Videos tab (MWEB, params `EgZ2aWRlb3PyBgQKAjoA`) has 30
 *   for 18.7-20.6 KB, the WEB client 47 KB, WEB `VLUULF` 100 for 67 KB: the playlist is the
 *   lightest per request and per video.
 * - Live playlist `VLUULV…`: 20 streams for 10.1-10.2 KB (1.5 KB "does not exist" for a channel
 *   without streams); past streams say "Streamed 14 hours ago", live ones only "81 watching",
 *   upcoming ones "Scheduled for …". The Streams tab is 9-80 KB.
 * - All uploads `VLUU…`: 20 of every kind with their times, 11-12 KB; Shorts are not marked there.
 * - Shorts playlist `VLUUSH…`: 20 Shorts for 8.1-8.6 KB, ids and titles but no times. The Shorts
 *   tab is 61-124 KB.
 * So: with "Hide Shorts" on (the default) the Videos playlist, plus the Live playlist only for a
 * channel that has live rows stored already (~11 KB, ~21 KB); with Shorts shown, all uploads (for
 * the times) and the Shorts playlist (for which are Shorts), ~20 KB, live streams told by their
 * own words. Times come from "N units ago" (YouTube's floor), set to the middle of that range;
 * a row stored before keeps its time, and a new one stays between its listed neighbours.
 */

/** One upload as a playlist page lists it ([UploadsPageClient]). */
data class PageEntry(
    val videoId: String,
    val title: String,
    val views: Long = 0L,
    /** The page's time words: "3 days ago", "Streamed 14 hours ago"; "" when it gives none (live now, a Short). */
    val age: String = "",
    /** A stream live now ("81 watching", a LIVE badge). */
    val liveNow: Boolean = false,
    /** Scheduled, not started ("Scheduled for …", an Upcoming badge): left out, it has no time yet. */
    val upcoming: Boolean = false,
    /** "Streamed …" or "Premiered …": a past live stream or premiere. */
    val streamed: Boolean = false
)

/**
 * A playlist page's answer. [entries] null: no answer (an error, a timeout, a page that could not
 * be read); empty: the playlist does not exist (a channel without long videos or streams) or is
 * empty. [channelName]: the playlist's owner. [bytes]: as received (gzip). [answered]: false when
 * no HTTP answer came at all (no connection, a failed name lookup or connection, a timeout).
 */
data class PageAnswer(
    val entries: List<PageEntry>?,
    val channelName: String = "",
    val bytes: Long = 0L,
    val answered: Boolean = true
)

/**
 * Test builds only (debug, or made with -PwebviewDebug=true): YouTube's feed server "down" on
 * request, so the fallback can be tried while the real feeds answer. Every feed request then gives
 * [FeedResult.Transient] at once, as a 503 does, without asking YouTube. Set by
 * `adb shell am broadcast -a com.example.subscriptions.TEST_FEEDS_DOWN --ez down true|false`
 * ([UploadAlertWorker.registerTestTrigger]), for as long as the process lives; never in published builds.
 */
object FeedTestSwitch {
    const val ACTION = "com.example.subscriptions.TEST_FEEDS_DOWN"

    @Volatile
    var feedsDown = false
}

/** A channel's automatic playlists as YouTube's mobile site shows them (tests use a fake). */
interface UploadsPageSource {
    /** Videos (`UULF…`): long videos, newest first. */
    suspend fun videos(channelId: String): PageAnswer

    /** Live (`UULV…`): streams and premieres. */
    suspend fun live(channelId: String): PageAnswer

    /** All uploads (`UU…`): every kind, with times. */
    suspend fun all(channelId: String): PageAnswer

    /** Shorts (`UUSH…`): which uploads are Shorts (no times). */
    suspend fun shorts(channelId: String): PageAnswer
}

/** The mobile site's own `browse` request (also [ChannelPageCheck]'s): client MWEB, signed out, no cookies. */
internal object MwebBrowse {
    const val URL = "https://m.youtube.com/youtubei/v1/browse?prettyPrint=false"
    const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/131.0.0.0 Mobile Safari/537.36"

    fun request(browseId: String, params: String?, version: String): Request.Builder {
        val body = JSONObject()
            .put(
                "context", JSONObject().put(
                    "client", JSONObject().put("clientName", "MWEB").put("clientVersion", version).put("hl", "en").put("gl", "US")
                )
            )
            .put("browseId", browseId)
        if (!params.isNullOrEmpty()) body.put("params", params)
        return Request.Builder()
            .url(URL)
            .header("User-Agent", MOBILE_UA)
            .header("Origin", "https://m.youtube.com")
            .header("Referer", "https://m.youtube.com/")
            .header("X-YouTube-Client-Name", "2")
            .header("X-YouTube-Client-Version", version)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
    }
}

/**
 * Reads a channel's automatic playlists' first pages ([MwebBrowse], English so the time words
 * can be read). The body is asked for gzipped and unpacked here, so the bytes received are
 * counted ([PageAnswer.bytes]); 15 s per request.
 */
class UploadsPageClient(
    private val client: OkHttpClient = SubscriptionFeedClient.sharedClient,
    private val clientVersion: () -> String = { YouTubeDestinations.clientVersion() }
) : UploadsPageSource {
    private val timed: OkHttpClient by lazy { client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build() }

    override suspend fun videos(channelId: String) = playlist("UULF", channelId)
    override suspend fun live(channelId: String) = playlist("UULV", channelId)
    override suspend fun all(channelId: String) = playlist("UU", channelId)
    override suspend fun shorts(channelId: String) = playlist("UUSH", channelId)

    private suspend fun playlist(prefix: String, channelId: String): PageAnswer = withContext(Dispatchers.IO) {
        if (!LibraryRepository.CHANNEL_ID.matches(channelId)) return@withContext PageAnswer(emptyList())
        var answered = false
        try {
            val request = MwebBrowse.request("VL$prefix${channelId.removePrefix("UC")}", null, clientVersion())
                .header("Accept-Encoding", "gzip")
                .build()
            timed.newCall(request).execute().use { response ->
                answered = true
                val body = response.body ?: return@use PageAnswer(null)
                val counted = CountingStream(body.byteStream())
                val gzip = response.header("Content-Encoding").equals("gzip", ignoreCase = true)
                val text = readLimited(if (gzip) GZIPInputStream(counted) else counted)
                when {
                    response.code != 200 || text == null -> PageAnswer(null, bytes = counted.count)
                    else -> UploadsPageParser.parse(channelId, text).copy(bytes = counted.count)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Thrown before an answer (no connection, a timeout) or while reading one.
            PageAnswer(null, answered = answered)
        }
    }

    /** The text, or null past [MAX_CHARS] (a first page is ~130 KB unpacked). */
    private fun readLimited(input: InputStream): String? {
        InputStreamReader(input, Charsets.UTF_8).use { reader ->
            val out = StringBuilder(160_000)
            val buffer = CharArray(16_384)
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) return out.toString()
                out.append(buffer, 0, n)
                if (out.length > MAX_CHARS) return null
            }
        }
    }

    private class CountingStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L
            private set

        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    companion object {
        private const val MAX_CHARS = 4_000_000
    }
}

/**
 * Reads a playlist page (shapes of 25 Dec 2026): `lockupViewModel`s (id, title, "views · age" in
 * the second metadata row, a length / LIVE / Upcoming badge on the picture) and, on the Shorts
 * playlist, `shortsLockupViewModel`s (id and title). An ERROR alert ("The playlist does not
 * exist.") is an empty list; a page with neither a header nor items is no answer.
 */
object UploadsPageParser {
    private const val MAX_ENTRIES = 60
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    fun parse(channelId: String, json: String): PageAnswer {
        val root = try {
            JSONObject(json)
        } catch (_: Exception) {
            return PageAnswer(null)
        }
        val alerts = root.optJSONArray("alerts")
        if (alerts != null) {
            for (i in 0 until alerts.length()) {
                if (alerts.optJSONObject(i)?.optJSONObject("alertRenderer")?.optString("type") == "ERROR") return PageAnswer(emptyList())
            }
        }
        val header = root.optJSONObject("header")?.optJSONObject("playlistHeaderRenderer")
        val ownerId = header?.optJSONObject("ownerEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
        val name = if (ownerId.isEmpty() || ownerId == channelId) {
            header?.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty().trim()
        } else {
            ""
        }
        val entries = ArrayList<PageEntry>()
        val seen = HashSet<String>()
        fun walk(node: Any?, depth: Int) {
            if (depth > 40 || entries.size >= MAX_ENTRIES) return
            when (node) {
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = node.opt(key)
                        val entry = when (key) {
                            "lockupViewModel" -> (value as? JSONObject)?.let(::fromLockup)
                            "shortsLockupViewModel" -> (value as? JSONObject)?.let(::fromShort)
                            else -> {
                                walk(value, depth + 1)
                                null
                            }
                        }
                        if (entry != null && seen.add(entry.videoId) && entries.size < MAX_ENTRIES) entries += entry
                    }
                }
            }
        }
        walk(root.opt("contents"), 0)
        if (entries.isEmpty() && header == null) return PageAnswer(null)
        return PageAnswer(entries, name)
    }

    private fun fromLockup(l: JSONObject): PageEntry? {
        if (l.optString("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = l.optString("contentId")
        if (!VIDEO_ID.matches(id)) return null
        val md = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val rows = md.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
        // The first row is the channel (or its collaborators); the rest "2.8M views", "1 day ago".
        val parts = ArrayList<String>()
        if (rows != null) {
            for (r in 1 until rows.length()) {
                val ps = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until ps.length()) ps.optJSONObject(p)?.optJSONObject("text")?.optString("content")?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let(parts::add)
            }
        }
        val badges = ArrayList<JSONObject>()
        collectBadges(l.optJSONObject("contentImage"), 0, badges)
        val liveBadge = badges.any { it.optString("badgeStyle").contains("LIVE") }
        val upcomingBadge = badges.any {
            it.optString("badgeStyle").contains("UPCOMING") || it.optString("text").equals("Upcoming", ignoreCase = true)
        }
        val age = parts.firstOrNull { RelativeTime.AGO.containsMatchIn(it) }.orEmpty()
        return PageEntry(
            videoId = id,
            title = md.optJSONObject("title")?.optString("content").orEmpty(),
            views = parts.firstNotNullOfOrNull { viewCount(it) } ?: 0L,
            age = age,
            liveNow = liveBadge || parts.any { it.endsWith(" watching") },
            upcoming = upcomingBadge || parts.any { it.startsWith("Scheduled for") || it.startsWith("Premieres") || it.endsWith(" waiting") },
            streamed = age.startsWith("Streamed") || age.startsWith("Premiered")
        )
    }

    private fun fromShort(s: JSONObject): PageEntry? {
        val id = s.optJSONObject("onTap")?.optJSONObject("innertubeCommand")?.optJSONObject("reelWatchEndpoint")?.optString("videoId")
            ?: return null
        if (!VIDEO_ID.matches(id)) return null
        val overlay = s.optJSONObject("overlayMetadata")
        val views = overlay?.optJSONObject("secondRow")?.optJSONArray("metadataParts")?.optJSONObject(0)
            ?.optJSONObject("text")?.optString("content").orEmpty()
        return PageEntry(
            videoId = id,
            title = overlay?.optJSONObject("primaryText")?.optString("content").orEmpty(),
            views = viewCount(views) ?: 0L
        )
    }

    private fun collectBadges(node: Any?, depth: Int, out: MutableList<JSONObject>) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("thumbnailBadgeViewModel")?.let { out += it }
                val keys = node.keys()
                while (keys.hasNext()) collectBadges(node.opt(keys.next()), depth + 1, out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectBadges(node.opt(i), depth + 1, out)
        }
    }

    private val VIEWS = Regex("""^([\d.,]+)\s*([KMB]?)\s+views?$""", RegexOption.IGNORE_CASE)

    /** "2.8M views" → 2,800,000; "1,234 views" → 1,234; "No views" → 0; anything else null. */
    fun viewCount(text: String): Long? {
        val t = text.trim()
        if (t.equals("No views", ignoreCase = true)) return 0L
        val m = VIEWS.find(t) ?: return null
        val number = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val scale = when (m.groupValues[2].uppercase()) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return (number * scale).toLong()
    }
}

/**
 * YouTube's "N units ago" (English: the fallback asks for `hl=en`): the upload was between N and
 * N+1 units ago (YouTube rounds down), so it is placed in the middle, seconds as they are. Months
 * count 30 days and years 365. Null for anything else (a stream live now, "Scheduled for …").
 */
object RelativeTime {
    val AGO = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""", RegexOption.IGNORE_CASE)

    fun estimate(text: String, now: Long): Long? {
        val (n, unit) = read(text) ?: return null
        return if (unit == SECOND) now - n * SECOND else now - n * unit - unit / 2
    }

    /** The earliest time the words allow (N+1 units ago): never later than the upload really was. */
    fun earliest(text: String, now: Long): Long? {
        val (n, unit) = read(text) ?: return null
        return now - (n + 1) * unit
    }

    private const val SECOND = 1000L

    private fun read(text: String): Pair<Long, Long>? {
        val m = AGO.find(text) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: return null
        val unit = when (m.groupValues[2].lowercase()) {
            "second" -> SECOND
            "minute" -> 60_000L
            "hour" -> 3_600_000L
            "day" -> 86_400_000L
            "week" -> 7 * 86_400_000L
            "month" -> 30 * 86_400_000L
            else -> 365 * 86_400_000L
        }
        return n to unit
    }
}

/**
 * The fallback's rules (the owner's decisions of 25 Dec 2026).
 * - **When**: only for channels whose own feed answered 503, another 5xx or not at all in this
 *   refresh (never after a 404), and only while Android reports a working network. A pull-down
 *   in the Subscriptions tab (or its refresh button, or subscribing) may read pages for up to
 *   [MAX_CHANNELS] channels each time; a refresh the app starts by itself (at start, after an
 *   import, Home's pull-down, which is about For you) only when the last pages were read at least
 *   [AUTO_GAP_MS] ago, also up to [MAX_CHANNELS]. The upload alert check may read its starred
 *   channels' Videos playlists at most every [AUTO_GAP_MS] ([MAX_CHANNELS] at most). A run in
 *   which no page got any answer (the connection) does not count for these limits. Once
 *   [DOWN_AFTER] channel feeds in a row answered with an error (no answer at all does not count),
 *   the other feeds are not asked, after one of them is asked again and also fails (they count
 *   as failing feeds).
 * - **Which** ([pick]): channels read (by feed or page) in the last [FRESH_MS] are not read again
 *   (their videos are that fresh) and are not counted as failed; a channel whose page failed in
 *   the last [FRESH_MS] waits too. Of the rest: up to [MAX_CHANNELS] - [ROTATION_SLOTS] by
 *   priority (starred first, then the most played in the last 90 days, then the least recently
 *   read), and the remaining places to the least recently read or tried, so every channel comes
 *   round over successive refreshes.
 * - **What** ([merge]): stored rows are kept (their times never move); listed uploads are added or
 *   updated, new ones with the time their words give, between their listed neighbours; at most
 *   [MAX_ROWS] per channel, newest first. Upcoming streams, and new entries without a time, are
 *   left out. With "Hide Shorts" on: the Videos playlist ([FeedKind.VIDEO]) and the Live playlist
 *   ([FeedKind.LIVE]) only for a channel with live rows stored. With Shorts shown: all uploads,
 *   Shorts by the Shorts playlist (an entry it does not list is left out when it did not answer),
 *   live streams by their "Streamed" / "watching" words or a stored live row.
 * At most [CONCURRENCY] requests at a time.
 */
object FeedFallbackRule {
    const val MAX_CHANNELS = 40
    const val ROTATION_SLOTS = 10
    const val AUTO_GAP_MS = 3 * 60 * 60_000L
    const val FRESH_MS = 30 * 60_000L
    const val MAX_ROWS = 60
    const val CONCURRENCY = 4
    const val PLAYED_DAYS = 90
    /**
     * A refresh with a page source stops asking channel feeds once this many in a row answered
     * with an error (the feed server is down: each feed costs two tries and 1.5 s) and one more
     * asked after them fails too.
     */
    const val DOWN_AFTER = 8
    /** A page failure older than this is forgotten ([FeedFallbackStatus.failedAt]). */
    const val FAILED_KEEP_MS = 7L * 24 * 60 * 60_000L

    /**
     * A Videos or all-uploads page whose entries carry no time words at all was not understood
     * (seen once on 25 Dec 2026 for one channel, fine on the next request): it counts as no
     * answer, so the channel is not marked as read with nothing new taken from it.
     */
    fun understood(entries: List<PageEntry>): Boolean =
        entries.isEmpty() || entries.any { RelativeTime.AGO.containsMatchIn(it.age) || it.liveNow || it.upcoming }

    /** A refresh the app started by itself may read pages now. */
    fun autoAllowed(now: Long, lastRunAt: Long): Boolean = lastRunAt <= 0L || now - lastRunAt >= AUTO_GAP_MS

    /** The channel was read (by feed or page) in the last [FRESH_MS]. */
    fun fresh(sub: SubscriptionEntity, now: Long): Boolean = sub.lastRefreshedAt > 0L && now - sub.lastRefreshedAt < FRESH_MS

    /** The channels to read, in this order ([candidates]: not fresh; [failedAt]: last page failures). */
    fun pick(
        candidates: List<SubscriptionEntity>,
        starred: Set<String>,
        played: Map<String, Long>,
        failedAt: Map<String, Long>,
        now: Long,
        max: Int = MAX_CHANNELS
    ): List<SubscriptionEntity> {
        val eligible = candidates.filter { now - (failedAt[it.channelId] ?: 0L) >= FRESH_MS }
        fun last(s: SubscriptionEntity) = maxOf(s.lastRefreshedAt, failedAt[s.channelId] ?: 0L)
        val priority = eligible
            .filter { it.channelId in starred || (played[it.channelId] ?: 0L) > 0L }
            .sortedWith(
                compareByDescending<SubscriptionEntity> { it.channelId in starred }
                    .thenByDescending { played[it.channelId] ?: 0L }
                    .thenBy { last(it) }
                    .thenBy { it.channelId }
            )
            .take((max - ROTATION_SLOTS).coerceAtLeast(0))
        val chosen = priority.mapTo(HashSet()) { it.channelId }
        val rotation = eligible
            .filter { it.channelId !in chosen }
            .sortedWith(compareBy<SubscriptionEntity> { last(it) }.thenBy { it.channelId })
            .take(max - priority.size)
        return priority + rotation
    }

    /**
     * The channel's rows after reading its pages. With "Hide Shorts" on: [videos] (the Videos
     * playlist, answered) and [live] (the Live playlist; null when not asked or no answer). With
     * Shorts shown: [all] (all uploads, answered) and [shortIds] (the Shorts playlist's ids; null:
     * no answer).
     */
    fun merge(
        channelId: String,
        name: String,
        stored: List<FeedItemEntity>,
        now: Long,
        videos: List<PageEntry>? = null,
        live: List<PageEntry>? = null,
        all: List<PageEntry>? = null,
        shortIds: Set<String>? = null
    ): List<FeedItemEntity> {
        val byId = stored.associateBy { it.videoId }
        val out = LinkedHashMap<String, FeedItemEntity>()
        for (row in stored) out[row.videoId] = row.copy(channelName = name)

        fun place(list: List<PageEntry>, kindOf: (PageEntry, FeedItemEntity?) -> Int?) {
            // For each place, the time of the nearest older entry stored before: new ones stay above it.
            val floors = LongArray(list.size)
            var floor = 0L
            for (i in list.indices.reversed()) {
                floors[i] = floor
                byId[list[i].videoId]?.let { floor = it.publishedAt }
            }
            var ceiling = now
            for ((i, e) in list.withIndex()) {
                if (e.upcoming) continue
                val old = byId[e.videoId]
                val kind = kindOf(e, old) ?: continue
                val at = if (old != null) {
                    old.publishedAt
                } else {
                    val estimate = RelativeTime.estimate(e.age, now) ?: continue
                    val high = ceiling - 1000L
                    val low = floors[i] + 1000L
                    when {
                        estimate > high -> high
                        estimate < low && low <= high -> low
                        else -> estimate
                    }
                }
                ceiling = minOf(ceiling, at)
                out[e.videoId] = FeedItemEntity(
                    videoId = e.videoId,
                    channelId = channelId,
                    channelName = name,
                    title = e.title.ifBlank { old?.title.orEmpty() },
                    publishedAt = at,
                    viewCount = maxOf(old?.viewCount ?: 0L, e.views),
                    isShort = kind == FeedKind.SHORT,
                    kind = kind
                )
            }
        }

        if (videos != null) place(videos) { _, old -> if (old?.kind == FeedKind.SHORT) FeedKind.SHORT else FeedKind.VIDEO }
        if (live != null) place(live) { _, old -> if (old?.kind == FeedKind.SHORT) FeedKind.SHORT else FeedKind.LIVE }
        if (all != null) {
            place(all) { e, old ->
                when {
                    old?.kind == FeedKind.SHORT || (shortIds != null && e.videoId in shortIds) -> FeedKind.SHORT
                    e.liveNow || e.streamed || old?.kind == FeedKind.LIVE -> FeedKind.LIVE
                    // Without the Shorts playlist a new entry could be a Short: left for next time.
                    shortIds == null && old == null -> null
                    else -> FeedKind.VIDEO
                }
            }
        }
        return out.values.sortedByDescending { it.publishedAt }.take(MAX_ROWS)
    }
}

/**
 * What the fallback did last ([FeedFallbackStore]; Settings → Diagnostics → Subscriptions).
 * [lastRunAt]: when a refresh last read pages (the automatic refreshes' limit); [failedAt]:
 * channels whose page did not answer, and when (they wait [FeedFallbackRule.FRESH_MS] and go to
 * the back of the rotation).
 */
data class FeedFallbackStatus(
    val lastRunAt: Long = 0L,
    val lastManual: Boolean = false,
    val channels: Int = 0,
    val read: Int = 0,
    val bytes: Long = 0L,
    val alertAt: Long = 0L,
    val alertChannels: Int = 0,
    val alertRead: Int = 0,
    val alertBytes: Long = 0L,
    val failedAt: Map<String, Long> = emptyMap()
)

/** Where [FeedFallbackStatus] is kept. The refresh and the alert check write only their own parts. */
interface FeedFallbackStore {
    fun read(): FeedFallbackStatus
    fun saveRun(at: Long, manual: Boolean, channels: Int, read: Int, bytes: Long, failedAt: Map<String, Long>)
    fun saveAlert(at: Long, channels: Int, read: Int, bytes: Long)

    /** In memory (tests, and a refresher made without a place to keep it). */
    class Memory(var status: FeedFallbackStatus = FeedFallbackStatus()) : FeedFallbackStore {
        @Synchronized override fun read() = status

        @Synchronized override fun saveRun(at: Long, manual: Boolean, channels: Int, read: Int, bytes: Long, failedAt: Map<String, Long>) {
            status = status.copy(lastRunAt = at, lastManual = manual, channels = channels, read = read, bytes = bytes, failedAt = failedAt)
        }

        @Synchronized override fun saveAlert(at: Long, channels: Int, read: Int, bytes: Long) {
            status = status.copy(alertAt = at, alertChannels = channels, alertRead = read, alertBytes = bytes)
        }
    }

    /** This phone's small preferences file `feed_fallback` (no ids of videos, no titles). */
    class Prefs(context: Context) : FeedFallbackStore {
        private val prefs = context.applicationContext.getSharedPreferences("feed_fallback", Context.MODE_PRIVATE)

        override fun read(): FeedFallbackStatus {
            val failed = HashMap<String, Long>()
            try {
                val o = JSONObject(prefs.getString("failedAt", "{}").orEmpty().ifBlank { "{}" })
                for (key in o.keys()) failed[key] = o.optLong(key)
            } catch (_: Exception) {
            }
            return FeedFallbackStatus(
                lastRunAt = prefs.getLong("at", 0L),
                lastManual = prefs.getBoolean("manual", false),
                channels = prefs.getInt("channels", 0),
                read = prefs.getInt("read", 0),
                bytes = prefs.getLong("bytes", 0L),
                alertAt = prefs.getLong("alertAt", 0L),
                alertChannels = prefs.getInt("alertChannels", 0),
                alertRead = prefs.getInt("alertRead", 0),
                alertBytes = prefs.getLong("alertBytes", 0L),
                failedAt = failed
            )
        }

        override fun saveRun(at: Long, manual: Boolean, channels: Int, read: Int, bytes: Long, failedAt: Map<String, Long>) {
            val o = JSONObject()
            for ((id, t) in failedAt) o.put(id, t)
            prefs.edit().putLong("at", at).putBoolean("manual", manual).putInt("channels", channels).putInt("read", read)
                .putLong("bytes", bytes).putString("failedAt", o.toString()).apply()
        }

        override fun saveAlert(at: Long, channels: Int, read: Int, bytes: Long) {
            prefs.edit().putLong("alertAt", at).putInt("alertChannels", channels).putInt("alertRead", read).putLong("alertBytes", bytes).apply()
        }
    }
}

/** The Subscriptions tab's line after a refresh (null: nothing to say). */
object FeedRefreshText {
    fun message(r: SubscriptionRefresher.Result): String? {
        if (r.failed == 0 && r.fromPages == 0) return null
        // "YouTube's feeds are down" only when most feeds answered with an error ([Result.feedsDown]),
        // never for a phone without a connection.
        val down = r.feedsDown
        return when {
            r.offline -> "No connection: showing saved videos"
            r.fromPages > 0 -> {
                val lead = if (down) "YouTube's feeds are down; " else "Some feeds did not answer; "
                val read = if (r.fromPages == 1) "1 channel read from its page" else "${r.fromPages} channels read from their pages"
                lead + read + (if (r.failed > 0) ", ${r.failed} not refreshed yet" else "")
            }
            down && r.held -> "YouTube's feeds are down; pull down to read channels from their pages"
            down && r.pageFailures > 0 -> "YouTube's feeds are down and the channels' pages did not answer; showing saved videos (will retry)"
            down -> "YouTube's feeds are down; showing saved videos (will retry)"
            r.failed == 1 -> "1 channel could not be refreshed (will retry)"
            else -> "${r.failed} channels could not be refreshed (will retry)"
        }
    }

    /** The log line's and Diagnostics' size: "452 KB". */
    fun kb(bytes: Long): String = "${(bytes + 512) / 1024} KB"
}
