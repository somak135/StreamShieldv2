package com.example.imports

import com.example.data.SubscriptionFeedClient
import com.example.recommend.YouTubeDestinations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A channel's address (`https://www.youtube.com/@NASA`) → its `UC…` id; null when YouTube does not know it or did not answer. */
fun interface ChannelResolver {
    suspend fun resolve(address: String): String?
}

/**
 * Subscriptions saved by the channel's name rather than its id (NewPipe keeps old ones as
 * `/user/<name>`, newer ones may be `/@<handle>`) are looked up on YouTube when an import runs
 * (the owner's default, 25 Dec 2026): at most [MAX] per import, [CONCURRENCY] at a time. Those
 * that resolve to a `UC…` id become subscriptions with the file's name; the rest (not found, no
 * answer, past [MAX]) are counted as channels without an id, as before.
 */
object ChannelLookup {
    const val MAX = 300
    const val CONCURRENCY = 4

    /**
     * Resolves [ImportCollector.channelAddresses] into [c]'s subscriptions and returns how many
     * were left out (also added to its skipped count). [isStopped]: the import was stopped (the
     * rest are not asked).
     */
    suspend fun resolveInto(c: ImportCollector, resolver: ChannelResolver, isStopped: () -> Boolean = { false }): Int {
        if (c.channelAddresses.isEmpty()) return 0
        val wanted = c.channelAddresses.values.toList()
        c.channelAddresses.clear()
        val asked = wanted.take(MAX)
        val permits = Semaphore(CONCURRENCY)
        val ids = coroutineScope {
            asked.map { (address, _) ->
                async {
                    permits.withPermit {
                        if (isStopped()) {
                            null
                        } else {
                            try {
                                resolver.resolve(address)?.takeIf { YouTubeRefs.CHANNEL_ID.matches(it) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        var left = wanted.size - asked.size
        asked.forEachIndexed { i, (_, name) ->
            val id = ids[i]
            if (id == null) left++ else c.add(ImportItem.Subscription(id, name))
        }
        if (left > 0) c.add(ImportItem.Skip(SkipReason.CHANNEL_WITHOUT_ID, left))
        return left
    }
}

/**
 * YouTube's own lookup of a channel address (InnerTube `navigation/resolve_url`, client WEB, signed
 * out, no cookies), as the website does for a typed address. Measured 25 Dec 2026: about 0.6 KB
 * (gzip) for a channel that exists, with its id in `endpoint.browseEndpoint.browseId`; HTTP 404 for
 * one that does not.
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
            if (response.code != 200) null else parse(response.body?.string().orEmpty())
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
