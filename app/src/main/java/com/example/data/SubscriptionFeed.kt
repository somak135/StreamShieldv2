package com.example.data

import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** One channel's RSS feed: its name and latest uploads (YouTube returns about 15). */
data class ChannelFeed(val channelId: String, val channelName: String, val items: List<FeedItemEntity>)

/**
 * How a feed request went. Only [NotFound] (HTTP 404 on every try) is definite; [Transient]
 * covers 503 (common in bursts), other errors, timeouts and unreadable answers.
 */
sealed interface FeedResult {
    data class Ok(val feed: ChannelFeed) : FeedResult
    data object NotFound : FeedResult
    data object Transient : FeedResult
}

/** The channel feeds a refresh reads ([SubscriptionFeedClient]; tests use a fake). */
interface FeedSource {
    /** The channel's own feed: everything, newest first, Shorts linked as /shorts/. */
    suspend fun channel(channelId: String): FeedResult

    /** The channel's Videos playlist (UULF…): long videos only, reaching back months. */
    suspend fun uploads(channelId: String): FeedResult

    /** The channel's Live playlist (UULV…): its live streams and premieres. */
    suspend fun live(channelId: String): FeedResult
}

/**
 * Reads YouTube's public Atom feeds: the channel's own
 * (https://www.youtube.com/feeds/videos.xml?channel_id=UC…) and its automatic playlists
 * (`playlist_id=UULF…` for Videos, `UULV…` for Live, the channel id without "UC"). No API key or
 * login is needed. Measured 24 Dec 2026: every feed has 15 entries, newest first; the Videos
 * playlist has no Shorts and no live streams, and the two playlists never share a video; feeds
 * are cached 15 minutes at YouTube's edge; 503 comes in bursts and also for playlists a channel
 * does not have, 404 for channels that do not exist (and at times for ones that do), so a failure
 * only marks the channel stale and keeps its items ([GoneRule] decides about 404s).
 */
class SubscriptionFeedClient(
    private val client: OkHttpClient = sharedClient,
    /** Tries per request (the second after 1.5 s); the alert check asks once. */
    private val tries: Int = 2
) : FeedSource {

    override suspend fun channel(channelId: String): FeedResult =
        get(channelId, "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId", retryOn404 = true, tries = tries)

    /** A 404 here is normal (a channel without long videos), so it is not tried again. */
    override suspend fun uploads(channelId: String): FeedResult =
        playlistUrl("UULF", channelId)?.let { get(channelId, it, retryOn404 = false, tries = tries) } ?: FeedResult.NotFound

    /** Asked once: most channels have no Live playlist and it answers 404 or 503 for them. */
    override suspend fun live(channelId: String): FeedResult =
        playlistUrl("UULV", channelId)?.let { get(channelId, it, retryOn404 = false, tries = 1) } ?: FeedResult.NotFound

    /** Compatibility: the channel's own feed, or null on any failure. */
    suspend fun fetch(channelId: String): ChannelFeed? = (channel(channelId) as? FeedResult.Ok)?.feed

    private suspend fun get(channelId: String, url: String, retryOn404: Boolean, tries: Int): FeedResult = withContext(Dispatchers.IO) {
        var allNotFound = true
        for (attempt in 0 until tries.coerceAtLeast(1)) {
            val result = try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.5")
                    .build()
                client.newCall(request).execute().use { response ->
                    when {
                        response.isSuccessful ->
                            parse(channelId, response.body?.string().orEmpty())?.let { FeedResult.Ok(it) } ?: FeedResult.Transient
                        response.code == 404 -> FeedResult.NotFound
                        else -> FeedResult.Transient
                    }
                }
            } catch (_: Exception) {
                FeedResult.Transient
            }
            if (result is FeedResult.Ok) return@withContext result
            if (result != FeedResult.NotFound) allNotFound = false
            if (result == FeedResult.NotFound && !retryOn404) return@withContext result
            if (attempt < tries - 1) delay(1_500L)
        }
        if (allNotFound) FeedResult.NotFound else FeedResult.Transient
    }

    companion object {
        /** One connection pool for the feeds (refreshes, the alert check, the channel page). */
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        /** A channel's automatic playlist feed ([prefix] + the id without "UC"); null for an id that is not a channel's. */
        fun playlistUrl(prefix: String, channelId: String): String? =
            if (LibraryRepository.CHANNEL_ID.matches(channelId)) {
                "https://www.youtube.com/feeds/videos.xml?playlist_id=$prefix${channelId.removePrefix("UC")}"
            } else {
                null
            }

        /**
         * Parses the Atom XML. Unknown elements are ignored. The channel's name is the feed's
         * author (a playlist feed's title is the playlist's, "Videos"), else its title.
         */
        fun parse(channelId: String, xml: String): ChannelFeed? {
            if (xml.isBlank()) return null
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var feedTitle = ""
            var authorName = ""
            val items = ArrayList<FeedItemEntity>()
            var inEntry = false
            var inAuthor = false
            var videoId = ""
            var title = ""
            var published = 0L
            var views = 0L
            var isShort = false

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "entry" -> {
                            inEntry = true
                            videoId = ""; title = ""; published = 0L; views = 0L; isShort = false
                        }
                        "author" -> inAuthor = true
                        "yt:videoId" -> if (inEntry) videoId = parser.nextText().trim()
                        "title" -> {
                            val text = parser.nextText().trim()
                            if (inEntry) title = text else if (feedTitle.isEmpty()) feedTitle = text
                        }
                        "name" -> if (inAuthor && !inEntry && authorName.isEmpty()) authorName = parser.nextText().trim()
                        "published" -> if (inEntry) published = parseIso8601(parser.nextText().trim())
                        "media:statistics" -> if (inEntry) views = parser.getAttributeValue(null, "views")?.toLongOrNull() ?: 0L
                        "link" -> if (inEntry && parser.getAttributeValue(null, "rel") == "alternate") {
                            isShort = parser.getAttributeValue(null, "href").orEmpty().contains("/shorts/")
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name) {
                        "author" -> inAuthor = false
                        "entry" -> {
                            inEntry = false
                            if (videoId.isNotEmpty()) {
                                items += FeedItemEntity(
                                    videoId = videoId,
                                    channelId = channelId,
                                    channelName = "",
                                    title = title,
                                    publishedAt = published,
                                    viewCount = views,
                                    isShort = isShort
                                )
                            }
                        }
                    }
                }
                event = parser.next()
            }
            // The name is known only after the feed header; fill it into all items.
            val channelName = authorName.ifBlank { feedTitle }
            return ChannelFeed(channelId, channelName, items.map { it.copy(channelName = channelName) })
        }

        private val ISO = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.\d+)?(Z|[+-]\d{2}:\d{2})?""")

        /** "2026-10-20T15:00:12+00:00" -> epoch ms (UTC). 0 if it cannot be parsed. */
        fun parseIso8601(text: String): Long {
            val m = ISO.find(text) ?: return 0L
            val g = m.groupValues
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            cal.clear()
            cal.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            var millis = cal.timeInMillis
            val zone = g[7]
            if (zone.isNotEmpty() && zone != "Z") {
                val sign = if (zone[0] == '-') -1 else 1
                val offsetMin = zone.substring(1, 3).toInt() * 60 + zone.substring(4, 6).toInt()
                millis -= sign * offsetMin * 60_000L
            }
            return millis
        }
    }
}

/**
 * Which of a channel's uploads are videos, Shorts and live streams, from its feeds (measured
 * 24 Dec 2026 on seven channels): the channel's own feed links Shorts as /shorts/; its Videos
 * playlist (UULF) holds every other upload except live streams, and reaches back months where
 * the channel feed's 15 entries are mostly Shorts; its Live playlist (UULV) holds the streams.
 * So, for each entry of the channel feed:
 * - linked as /shorts/: [FeedKind.SHORT];
 * - in the Videos playlist: [FeedKind.VIDEO];
 * - otherwise (a stream, a premiere, or a video the playlist has not listed yet): in the Live
 *   playlist [FeedKind.LIVE], not in it [FeedKind.VIDEO]; when the Live playlist was not asked
 *   or did not answer, the kind stored before, else [FeedKind.VIDEO] (an entry is never lost).
 * Videos only in the Videos playlist (older than the channel feed reaches) are added as videos.
 * When the Videos playlist gave no answer (503, a timeout), the newest [KEEP_WITHOUT_ANSWER] older
 * videos stored before are kept; after a 404 (a channel without long videos, which answers so
 * every time) nothing older is kept, so rows the channel feed no longer lists leave the list.
 */
object ChannelClassifier {
    /** Older videos kept while the Videos playlist does not answer: as many as its feed lists. */
    const val KEEP_WITHOUT_ANSWER = 15

    /**
     * True when the Live playlist is worth asking: the Videos playlist answered ([uploads] not
     * null; 404 counts as empty) and some entry that is not a Short is neither in it nor known
     * as a live stream already.
     */
    fun needsLiveCheck(channel: List<FeedItemEntity>, uploads: Set<String>?, stored: List<FeedItemEntity>): Boolean {
        if (uploads == null) return false
        val storedLive = stored.filter { it.kind == FeedKind.LIVE }.mapTo(HashSet()) { it.videoId }
        return channel.any { !it.isShort && it.videoId !in uploads && it.videoId !in storedLive }
    }

    /**
     * The channel's rows to store.
     * [uploads]: the Videos playlist's entries; empty after a 404 (no such playlist), null when
     * it gave no answer (503, other errors, a timeout).
     * [uploadIds]: the ids classified as videos (the playlist's; empty after a 404).
     * [live]: the Live playlist's ids; null when not asked or no answer.
     */
    fun classify(
        channelName: String,
        channel: List<FeedItemEntity>,
        uploads: List<FeedItemEntity>?,
        uploadIds: Set<String>,
        live: Set<String>?,
        stored: List<FeedItemEntity>
    ): List<FeedItemEntity> {
        val storedById = stored.associateBy { it.videoId }
        val out = LinkedHashMap<String, FeedItemEntity>()
        for (item in channel) {
            val kind = when {
                item.isShort -> FeedKind.SHORT
                item.videoId in uploadIds -> FeedKind.VIDEO
                live != null -> if (item.videoId in live) FeedKind.LIVE else FeedKind.VIDEO
                else -> storedById[item.videoId]?.kind?.takeIf { it != FeedKind.SHORT } ?: FeedKind.VIDEO
            }
            out[item.videoId] = item.copy(channelName = channelName, isShort = kind == FeedKind.SHORT, kind = kind)
        }
        if (uploads != null) {
            for (item in uploads) {
                if (item.videoId !in out) {
                    out[item.videoId] = item.copy(channelName = channelName, isShort = false, kind = FeedKind.VIDEO)
                }
            }
        } else {
            // No answer from the Videos playlist this time: the older videos it brought before
            // stay, as many as it lists (a playlist that never answers must not keep every
            // video the channel feed ever listed).
            stored.asSequence()
                .filter { it.videoId !in out && it.kind == FeedKind.VIDEO }
                .sortedByDescending { it.publishedAt }
                .take(KEEP_WITHOUT_ANSWER)
                .forEach { out[it.videoId] = it.copy(channelName = channelName) }
        }
        return out.values.toList()
    }
}

/**
 * Refreshes all subscribed channels, at most four requests at a time: per channel its own feed,
 * then its Videos playlist, and its Live playlist only when an entry is neither ([ChannelClassifier]).
 * A channel feed's 404 goes to [GoneRule]; gone channels are not fetched (their channel page is
 * asked again weekly). With [uploadsPages], channels whose feed did not answer (503, other
 * errors, a timeout) are read from their playlist pages instead, within [FeedFallbackRule]'s
 * budget ([store] keeps when that last happened); without it they only keep their videos.
 */
class SubscriptionRefresher(
    private val library: LibraryRepository,
    private val client: FeedSource = SubscriptionFeedClient(),
    private val pages: ChannelPageSource = ChannelPageCheck(),
    private val uploadsPages: UploadsPageSource? = null,
    private val store: FeedFallbackStore = FeedFallbackStore.Memory(),
    private val now: () -> Long = System::currentTimeMillis
) {
    /**
     * [refreshed]: channels whose feeds answered; [failed]: channels not refreshed this time (their
     * stored videos stay; gone channels and ones read in the last [FeedFallbackRule.FRESH_MS] are
     * not counted); [gone]: channels newly found gone. [asked]: channel feeds asked, [feedsFailed]
     * of them without an answer (503, other errors, timeouts); [fromPages] channels read from their
     * pages instead ([pageFailures] pages did not answer); [held]: pages were due but this refresh
     * came by itself within [FeedFallbackRule.AUTO_GAP_MS] of the last; [bytes] the pages' size;
     * [notAsked]: of [feedsFailed], feeds not asked once the feed server was seen to be down.
     */
    data class Result(
        val refreshed: Int,
        val failed: Int,
        val gone: List<String> = emptyList(),
        val asked: Int = 0,
        val feedsFailed: Int = 0,
        val fromPages: Int = 0,
        val pageFailures: Int = 0,
        val held: Boolean = false,
        val bytes: Long = 0L,
        val notAsked: Int = 0
    )

    private enum class Outcome { REFRESHED, FAILED, TRANSIENT, GONE, NEWLY_GONE }

    /**
     * [manual]: a pull-down or the refresh button (pages may be read every time); otherwise the
     * app's own refresh (at most every [FeedFallbackRule.AUTO_GAP_MS]). [hideShorts] and [starred]
     * are the settings at the time of the call.
     */
    suspend fun refreshAll(manual: Boolean = false, hideShorts: Boolean = true, starred: Set<String> = emptySet()): Result = coroutineScope {
        val semaphore = Semaphore(4)
        val subs = library.allSubscriptions()
        val defer = uploadsPages != null
        // With the fallback, a feed server that is down is noticed early (DownProbe).
        val probe = if (defer) DownProbe() else null
        val outcomes = subs.map { sub -> async { refreshChannel(sub, semaphore, deferTransient = defer, probe = probe) } }.awaitAll()
        val transient = subs.zip(outcomes).filter { it.second == Outcome.TRANSIENT }.map { it.first }
        val base = Result(
            refreshed = outcomes.count { it == Outcome.REFRESHED },
            failed = outcomes.count { it == Outcome.FAILED || it == Outcome.TRANSIENT },
            gone = subs.zip(outcomes).filter { it.second == Outcome.NEWLY_GONE }.map { it.first.channelId },
            asked = outcomes.count { it != Outcome.GONE },
            feedsFailed = transient.size,
            notAsked = probe?.skipped ?: 0
        )
        val result = if (transient.isEmpty() || uploadsPages == null) base else readPages(base, transient, manual, hideShorts, starred)
        logRefresh(subs.size, result, manual)
        result
    }

    /** Refreshes one channel right after subscribing so its videos show up immediately (from its page while feeds fail). */
    suspend fun refreshOne(channelId: String, fallbackName: String, hideShorts: Boolean = true): Boolean {
        val sub = library.subscription(channelId) ?: SubscriptionEntity(channelId, fallbackName, now(), 0L, stale = false)
        val named = sub.copy(name = sub.name.ifBlank { fallbackName })
        val permits = Semaphore(FeedFallbackRule.CONCURRENCY)
        return when (refreshChannel(named, permits, deferTransient = uploadsPages != null)) {
            Outcome.REFRESHED -> true
            Outcome.TRANSIENT -> readPage(named, hideShorts, permits).first.also { ok -> if (!ok) library.markChannelStale(channelId) }
            else -> false
        }
    }

    /**
     * The fallback for channels whose feed did not answer ([FeedFallbackRule]): the chosen ones
     * are read from their pages; the rest that were not read lately keep their videos, marked stale.
     */
    private suspend fun readPages(
        base: Result,
        transient: List<SubscriptionEntity>,
        manual: Boolean,
        hideShorts: Boolean,
        starred: Set<String>
    ): Result = coroutineScope {
        val time = now()
        val status = store.read()
        val fresh = transient.filter { FeedFallbackRule.fresh(it, time) }
        val candidates = transient.filter { !FeedFallbackRule.fresh(it, time) }
        val allowed = manual || FeedFallbackRule.autoAllowed(time, status.lastRunAt)
        val picked = if (allowed && candidates.isNotEmpty()) {
            val played = library.channelPlaySecondsSince(time - FeedFallbackRule.PLAYED_DAYS * 24L * 60 * 60_000L)
            FeedFallbackRule.pick(candidates, starred, played, status.failedAt, time)
        } else {
            emptyList()
        }
        val permits = Semaphore(FeedFallbackRule.CONCURRENCY)
        val reads = picked.map { sub -> async { sub to readPage(sub, hideShorts, permits) } }.awaitAll()
        val readIds = reads.filter { it.second.first }.mapTo(HashSet()) { it.first.channelId }
        for (sub in candidates) if (sub.channelId !in readIds) library.markChannelStale(sub.channelId)
        val bytes = reads.sumOf { it.second.second }
        if (picked.isNotEmpty()) {
            val stillFailing = transient.mapTo(HashSet()) { it.channelId }
            val failedAt = HashMap(status.failedAt.filter { (id, at) -> time - at < FeedFallbackRule.FAILED_KEEP_MS && id !in readIds })
            for ((sub, r) in reads) if (!r.first) failedAt[sub.channelId] = time
            // Only channels still failing are worth keeping (a feed that answers again ends it).
            failedAt.keys.retainAll(stillFailing)
            store.saveRun(time, manual, picked.size, readIds.size, bytes, failedAt)
        }
        base.copy(
            failed = (base.failed - fresh.size - readIds.size).coerceAtLeast(0),
            fromPages = readIds.size,
            pageFailures = picked.size - readIds.size,
            held = !allowed && candidates.isNotEmpty(),
            bytes = bytes
        )
    }

    /** Reads one channel's pages and stores what they list; (read, bytes). */
    private suspend fun readPage(sub: SubscriptionEntity, hideShorts: Boolean, permits: Semaphore): Pair<Boolean, Long> {
        val source = uploadsPages ?: return false to 0L
        val id = sub.channelId
        val stored = library.channelFeed(id)
        var bytes = 0L
        val rows: List<FeedItemEntity>
        val name: String
        if (hideShorts) {
            val videos = permits.withPermit { source.videos(id) }.also { bytes += it.bytes }
            val listed = videos.entries?.takeIf(FeedFallbackRule::understood) ?: return false to bytes
            // Streams only for a channel known to stream (one more request of about the same size).
            val live = if (stored.any { it.kind == FeedKind.LIVE }) {
                permits.withPermit { source.live(id) }.also { bytes += it.bytes }.entries
            } else {
                null
            }
            name = videos.channelName.ifBlank { sub.name }
            rows = FeedFallbackRule.merge(id, name, stored, now(), videos = listed, live = live)
        } else {
            val all = permits.withPermit { source.all(id) }.also { bytes += it.bytes }
            val listed = all.entries?.takeIf(FeedFallbackRule::understood) ?: return false to bytes
            val shorts = permits.withPermit { source.shorts(id) }.also { bytes += it.bytes }.entries
            name = all.channelName.ifBlank { sub.name }
            rows = FeedFallbackRule.merge(id, name, stored, now(), all = listed, shortIds = shorts?.mapTo(HashSet()) { it.videoId })
        }
        library.saveChannelFeed(id, name, rows)
        return true to bytes
    }

    /** One line per refresh: counts and size, never titles or channel names. */
    private fun logRefresh(channels: Int, r: Result, manual: Boolean) {
        try {
            Log.i(
                "StreamShield",
                "Subscriptions refresh (${if (manual) "pull-down" else "automatic"}): $channels channels, " +
                    "feeds ${r.refreshed} ok / ${r.feedsFailed} no answer (${r.notAsked} not asked) / " +
                    "${r.asked - r.refreshed - r.feedsFailed} not found, " +
                    "pages ${r.fromPages} read / ${r.pageFailures} failed${if (r.held) " / held (3-hour limit)" else ""}, " +
                    "${r.failed} not refreshed, ${r.gone.size} newly gone, pages ${FeedRefreshText.kb(r.bytes)}"
            )
        } catch (_: RuntimeException) {
            // android.util.Log in plain JVM tests.
        }
    }

    /**
     * Whether YouTube's feed server is down in this refresh: the first [FeedFallbackRule.DOWN_AFTER]
     * channel feeds to answer all gave no answer (503, other errors, timeouts). Then the remaining
     * channels' feeds are not asked (each costs two tries and 1.5 s); their pages may be read.
     */
    private class DownProbe {
        private var answered = 0
        private var noAnswer = 0
        var skipped = 0
            private set

        @Synchronized fun note(result: FeedResult) {
            answered++
            if (result == FeedResult.Transient) noAnswer++
        }

        @Synchronized fun skip(): Boolean {
            val down = answered >= FeedFallbackRule.DOWN_AFTER && noAnswer == answered
            if (down) skipped++
            return down
        }
    }

    private suspend fun refreshChannel(
        sub: SubscriptionEntity,
        permits: Semaphore,
        deferTransient: Boolean = false,
        probe: DownProbe? = null
    ): Outcome {
        val id = sub.channelId
        var health = GoneRule.health(sub)
        if (health.gone) {
            if (!GoneRule.recheckDue(health, now())) return Outcome.GONE
            // No answer stays gone and notes the try (asked again after GoneRule.RETRY_MS).
            health = GoneRule.afterPage(health, permits.withPermit { pages.check(id) }, now())
            library.setChannelHealth(id, health)
            if (health.gone) return Outcome.GONE
            // Back on YouTube: refreshed as before.
        }
        val answer = permits.withPermit {
            if (probe?.skip() == true) FeedResult.Transient else client.channel(id).also { probe?.note(it) }
        }
        return when (val result = answer) {
            is FeedResult.Ok -> {
                save(sub, result.feed, permits)
                // The refresh ended a run of misses (markRefreshed clears those); a channel that
                // came back also loses its gone mark.
                val ok = GoneRule.afterFeed(health, GoneRule.Feed.OK, now()).first
                if (ok.gone != health.gone || ok.goneText != health.goneText) library.setChannelHealth(id, ok)
                Outcome.REFRESHED
            }
            FeedResult.Transient -> {
                // With the fallback, the channel is marked stale only if its page is not read either.
                if (!deferTransient) library.markChannelStale(id)
                Outcome.TRANSIENT
            }
            FeedResult.NotFound -> {
                library.markChannelStale(id)
                val (missed, confirm) = GoneRule.afterFeed(health, GoneRule.Feed.NOT_FOUND, now())
                health = missed
                if (confirm) health = GoneRule.afterPage(health, permits.withPermit { pages.check(id) }, now())
                library.setChannelHealth(id, health)
                if (health.gone) Outcome.NEWLY_GONE else Outcome.FAILED
            }
        }
    }

    private suspend fun save(sub: SubscriptionEntity, feed: ChannelFeed, permits: Semaphore) {
        val id = sub.channelId
        val name = feed.channelName.ifBlank { sub.name }
        val stored = library.channelFeed(id)
        // A 404 means no Videos playlist (a channel without long videos): every other entry is
        // then a stream or a new video, which the Live playlist tells apart. No answer: null.
        val uploads: List<FeedItemEntity>? = when (val result = permits.withPermit { client.uploads(id) }) {
            is FeedResult.Ok -> result.feed.items
            FeedResult.NotFound -> emptyList()
            FeedResult.Transient -> null
        }
        val uploadIds: Set<String>? = uploads?.mapTo(HashSet()) { it.videoId }
        val live = if (ChannelClassifier.needsLiveCheck(feed.items, uploadIds, stored)) {
            (permits.withPermit { client.live(id) } as? FeedResult.Ok)?.feed?.items?.mapTo(HashSet()) { it.videoId }
        } else {
            null
        }
        val rows = ChannelClassifier.classify(name, feed.items, uploads, uploadIds.orEmpty(), live, stored)
        library.saveChannelFeed(id, name, rows)
    }
}
