package com.example.imports

import com.example.data.SubscriptionFeedClient
import com.example.recommend.YouTubeDestinations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * A channel's address (`https://www.youtube.com/@NASA`) → its `UC…` id; null when YouTube answered
 * that it knows no such channel. Throws when there was no answer (no connection, a timeout, HTTP
 * 429 or 5xx): the channel may exist.
 */
fun interface ChannelResolver {
    suspend fun resolve(address: String): String?
}

/**
 * Subscriptions saved by the channel's name rather than its id (NewPipe keeps old ones as
 * `/user/<name>`, newer ones may be `/@<handle>`) are looked up on YouTube when an import runs
 * (the owner's default, 25 Dec 2026): at most [MAX] per import, [CONCURRENCY] at a time, those
 * without an answer once more after [RETRY_AFTER_MS]. Those that resolve to a `UC…` id become
 * subscriptions with the file's name; the rest are counted as channels without an id, as before,
 * and the banner tells "not found on YouTube" (YouTube said so) from "could not be looked up" (no
 * answer twice, or the import stopped; another import of the file asks again) and from those past
 * [MAX].
 */
object ChannelLookup {
    const val MAX = 300
    const val CONCURRENCY = 4
    const val RETRY_AFTER_MS = 2_000L

    /**
     * What was left out: [notFound] YouTube knows no such channel; [notLookedUp] no answer (twice)
     * or the import stopped; [overLimit] past the [MAX] asked.
     */
    data class LeftOut(val notFound: Int = 0, val notLookedUp: Int = 0, val overLimit: Int = 0) {
        val total: Int get() = notFound + notLookedUp + overLimit
    }

    /** One address's lookup: an id, "no such channel" (empty), or no answer (null). */
    private suspend fun ask(resolver: ChannelResolver, address: String): String? = try {
        resolver.resolve(address)?.takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * Resolves [ImportCollector.channelAddresses] into [c]'s subscriptions and returns what was
     * left out (also added to its skipped count). [isStopped]: the import was stopped (the rest
     * are not asked).
     */
    suspend fun resolveInto(
        c: ImportCollector,
        resolver: ChannelResolver,
        retryAfterMs: Long = RETRY_AFTER_MS,
        isStopped: () -> Boolean = { false }
    ): LeftOut {
        if (c.channelAddresses.isEmpty()) return LeftOut()
        val wanted = c.channelAddresses.values.toList()
        c.channelAddresses.clear()
        val asked = wanted.take(MAX)
        val permits = Semaphore(CONCURRENCY)
        suspend fun lookUp(indices: List<Int>, into: Array<String?>) = coroutineScope {
            indices.map { i ->
                async { permits.withPermit { if (!isStopped()) into[i] = ask(resolver, asked[i].first) } }
            }.awaitAll()
        }
        val ids = arrayOfNulls<String>(asked.size)
        lookUp(asked.indices.toList(), ids)
        // No answer (a dropped connection, YouTube too busy): once more, a moment later; not when
        // nothing answered at all (no connection: another pass would only wait out its timeouts).
        val again = asked.indices.filter { ids[it] == null }
        val noneAnswered = again.size == asked.size && asked.size > CONCURRENCY
        if (again.isNotEmpty() && !noneAnswered && !isStopped()) {
            delay(retryAfterMs)
            lookUp(again, ids)
        }
        var notFound = 0
        var notLookedUp = 0
        asked.forEachIndexed { i, (_, name) ->
            val id = ids[i]
            when {
                id == null -> notLookedUp++
                id.isEmpty() -> notFound++
                else -> c.add(ImportItem.Subscription(id, name))
            }
        }
        val left = LeftOut(notFound, notLookedUp, overLimit = wanted.size - asked.size)
        if (left.total > 0) c.add(ImportItem.Skip(SkipReason.CHANNEL_WITHOUT_ID, left.total))
        return left
    }
}

/**
 * YouTube's own lookup of a channel address (InnerTube `navigation/resolve_url`, client WEB, signed
 * out, no cookies), as the website does for a typed address. Measured 25 Dec 2026: about 0.6 KB
 * (gzip) for a channel that exists, with its id in `endpoint.browseEndpoint.browseId`; HTTP 404 for
 * one that does not. Any other status, and no answer, throw ([ChannelResolver]).
 */
class InnerTubeChannelResolver(
    private val client: OkHttpClient = SubscriptionFeedClient.sharedClient,
    private val clientVersion: () -> String = { YouTubeDestinations.clientVersion() }
) : ChannelResolver {
    /** One client with a 15 s limit per lookup (it shares the feeds' connection pool). */
    private val timed: OkHttpClient by lazy { client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build() }

    override suspend fun resolve(address: String): String? = withContext(Dispatchers.IO) {
        val version = clientVersion()
        val body = JSONObject()
            .put("context", JSONObject().put("client", JSONObject().put("clientName", "WEB").put("clientVersion", version).put("hl", "en").put("gl", "US")))
            .put("url", address)
        val request = Request.Builder()
            .url(RESOLVE_URL)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", version)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        timed.newCall(request).execute().use { response ->
            when (response.code) {
                200 -> parse(response.body?.string().orEmpty())
                // YouTube knows no such address.
                400, 404 -> null
                // Too many requests, the server busy, a refusal: no answer about the channel.
                else -> throw IOException("HTTP ${response.code}")
            }
        }
    }

    companion object {
        private const val RESOLVE_URL = "https://www.youtube.com/youtubei/v1/navigation/resolve_url?prettyPrint=false"

        /** The channel id of a `resolve_url` answer, or null (another kind of page, or unreadable). */
        fun parse(json: String): String? = try {
            JSONObject(json).optJSONObject("endpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")
                ?.takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }
        } catch (_: Exception) {
            null
        }
    }
}
