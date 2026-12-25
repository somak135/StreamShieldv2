package com.example.data

import com.example.recommend.YouTubeDestinations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * When a subscribed channel counts as gone from YouTube (deleted, terminated, or an id that no
 * longer exists). Only definite answers count, because YouTube's feed endpoint is unreliable:
 * it answers 503 in bursts, and at times 404 for channels that exist (reported for daily
 * windows in 2025-2026).
 *
 * 1. Only an HTTP 404 of the channel's own feed (both tries of a refresh) is a miss. 503, other
 *    errors, timeouts and a 404 of the Videos or Live playlist (normal for channels without such
 *    videos) are never misses. A refresh that works ends the run of misses.
 * 2. A second miss counts only from a refresh at least [MISS_GAP_MS] after the first one, which
 *    gets past a day's bad window.
 * 3. After [MISSES] misses YouTube's channel page is asked once ([ChannelPageCheck], the
 *    website's own InnerTube request): an ERROR alert ("This channel does not exist.") makes the
 *    channel gone; a page for the channel ends the misses (the feed endpoint misbehaved); no
 *    answer (an error, a timeout, a page that cannot be read) is asked again after [RETRY_MS]. A
 *    page that answered is asked at most once in [CONFIRM_GAP_MS] per channel.
 *
 * Nothing is unsubscribed automatically: a gone channel keeps its row and its videos, shows
 * "Unavailable", and the Subscriptions tab offers Unsubscribe. Its feed is not fetched again;
 * its channel page (2.3 KB for a missing channel) is asked again every [RECHECK_MS], and a
 * channel that is back is refreshed as before.
 */
object GoneRule {
    /** [SubscriptionEntity.goneState] of a gone channel. */
    const val GONE = 1
    const val MISSES = 2
    const val MISS_GAP_MS = 6 * 60 * 60_000L
    const val CONFIRM_GAP_MS = 24 * 60 * 60_000L
    const val RECHECK_MS = 7 * 24 * 60 * 60_000L
    /**
     * After no answer from the channel page (~150 KB for a channel that exists), the next try
     * waits this long: an unreadable answer (YouTube changed the page's shape, say) is asked for
     * at most four times a day, not at every refresh.
     */
    const val RETRY_MS = 6 * 60 * 60_000L

    /** A subscription's feed misses and gone state (its local columns). */
    data class Health(
        val missStreak: Int = 0,
        val firstMissAt: Long = 0L,
        val gone: Boolean = false,
        val goneText: String = "",
        val goneCheckedAt: Long = 0L,
        val goneNotifiedAt: Long = 0L,
        /** When the channel page was last asked, whatever it answered ([RETRY_MS]). */
        val pageAskedAt: Long = 0L
    )

    fun health(sub: SubscriptionEntity) = Health(
        sub.missStreak, sub.firstMissAt, sub.isGone, sub.goneText, sub.goneCheckedAt, sub.goneNotifiedAt, sub.pageAskedAt
    )

    /** How the channel's own feed answered. */
    enum class Feed { OK, NOT_FOUND, TRANSIENT }

    /** How YouTube's channel page answered. */
    sealed interface Page {
        data object Exists : Page
        data class Gone(val text: String) : Page
        data object Unknown : Page
    }

    /** The health after the channel's feed answered, and whether to ask the channel page now. */
    fun afterFeed(h: Health, feed: Feed, now: Long): Pair<Health, Boolean> = when (feed) {
        Feed.OK -> h.copy(missStreak = 0, firstMissAt = 0L, gone = false, goneText = "") to false
        Feed.TRANSIENT -> h to false
        Feed.NOT_FOUND -> {
            val next = when {
                h.missStreak <= 0 -> h.copy(missStreak = 1, firstMissAt = now)
                now - h.firstMissAt >= MISS_GAP_MS -> h.copy(missStreak = minOf(h.missStreak + 1, MISSES))
                else -> h
            }
            next to (next.missStreak >= MISSES && now - next.goneCheckedAt >= CONFIRM_GAP_MS && now - next.pageAskedAt >= RETRY_MS)
        }
    }

    /** The health after YouTube's channel page was asked (no answer only notes when). */
    fun afterPage(h: Health, page: Page, now: Long): Health = when (page) {
        // A channel newly gone shows its notice again, even if an earlier one was dismissed.
        is Page.Gone -> h.copy(
            gone = true, goneText = page.text, goneCheckedAt = now,
            goneNotifiedAt = if (h.gone) h.goneNotifiedAt else 0L, pageAskedAt = now
        )
        Page.Exists -> Health(goneCheckedAt = now, pageAskedAt = now)
        Page.Unknown -> h.copy(pageAskedAt = now)
    }

    /** A gone channel's page is asked again after a week ([RETRY_MS] apart while it does not answer). */
    fun recheckDue(h: Health, now: Long): Boolean =
        h.gone && now - h.goneCheckedAt >= RECHECK_MS && now - h.pageAskedAt >= RETRY_MS

    /**
     * The Subscriptions tab's notice for a gone channel. YouTube's own words say whether it was
     * removed (terminated, or removed for breaking its rules) or simply does not exist.
     */
    fun noticeText(name: String, goneText: String): String {
        val who = name.ifBlank { "A channel" }
        val removed = goneText.contains("terminated", ignoreCase = true) || goneText.contains("removed", ignoreCase = true)
        return if (removed) "$who was removed from YouTube" else "$who no longer exists on YouTube"
    }
}

/** Asks YouTube's channel page whether a channel exists ([GoneRule] step 3). */
fun interface ChannelPageSource {
    suspend fun check(channelId: String): GoneRule.Page
}

/**
 * The website's own request for a channel's Videos tab (InnerTube `browse`, client MWEB, signed
 * out). Measured 24 Dec 2026: a channel that does not exist answers 200 with ~2.3 KB holding an
 * ERROR alert ("This channel does not exist."); one that exists ~150 KB with its own id as
 * `externalId`. Anything else is no answer.
 */
class ChannelPageCheck(
    private val client: OkHttpClient = SubscriptionFeedClient.sharedClient,
    private val clientVersion: () -> String = { YouTubeDestinations.clientVersion() }
) : ChannelPageSource {

    override suspend fun check(channelId: String): GoneRule.Page = withContext(Dispatchers.IO) {
        try {
            val version = clientVersion()
            val body = JSONObject()
                .put(
                    "context", JSONObject().put(
                        "client", JSONObject().put("clientName", "MWEB").put("clientVersion", version).put("hl", "en").put("gl", "US")
                    )
                )
                .put("browseId", channelId)
                .put("params", VIDEOS_TAB)
            val request = Request.Builder()
                .url(BROWSE_URL)
                .header("User-Agent", MOBILE_UA)
                .header("Origin", "https://m.youtube.com")
                .header("Referer", "https://m.youtube.com/")
                .header("X-YouTube-Client-Name", "2")
                .header("X-YouTube-Client-Version", version)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                if (response.code != 200) GoneRule.Page.Unknown else parse(channelId, response.body?.string().orEmpty())
            }
        } catch (_: Exception) {
            GoneRule.Page.Unknown
        }
    }

    companion object {
        private const val BROWSE_URL = "https://m.youtube.com/youtubei/v1/browse?prettyPrint=false"
        /** The channel's Videos tab: the smallest answer for a channel that exists. */
        private const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"
        private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

        /**
         * Reads the answer: the first ERROR alert is a gone channel (as NewPipe reads it: its text
         * says "does not exist", "terminated" or "removed"); a page whose `externalId` is the
         * channel's own id is a channel that exists; anything else is no answer.
         */
        fun parse(channelId: String, json: String): GoneRule.Page {
            val root = try {
                JSONObject(json)
            } catch (_: Exception) {
                return GoneRule.Page.Unknown
            }
            val alerts = root.optJSONArray("alerts") ?: JSONArray()
            for (i in 0 until alerts.length()) {
                val alert = alerts.optJSONObject(i)?.optJSONObject("alertRenderer") ?: continue
                if (alert.optString("type") != "ERROR") continue
                return GoneRule.Page.Gone(text(alert.optJSONObject("text")).ifBlank { "This channel does not exist." })
            }
            val externalId = root.optJSONObject("metadata")?.optJSONObject("channelMetadataRenderer")?.optString("externalId")
            return if (externalId == channelId) GoneRule.Page.Exists else GoneRule.Page.Unknown
        }

        private fun text(o: JSONObject?): String {
            if (o == null) return ""
            o.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
            val runs = o.optJSONArray("runs") ?: return ""
            return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        }
    }
}
