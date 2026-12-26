package com.example.browser

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * YouTube's temporary lists ("TLGG…"), so a YouTube Music playlist of the app's plays in YouTube
 * Music's own queue (the owner's decision, 26 Dec 2026; tested on the live site the day before):
 * `GET https://www.youtube.com/watch_videos?video_ids=<up to 50 ids>&title=<name>` answers a 303
 * whose `Location` names `list=TLGG…`. Opened in YouTube Music, that list is a real playlist there:
 * Up next shows it ("Playing from <name>"), next and previous follow it, its shuffle and repeat
 * work, and after the last song YouTube Music's Autoplay continues with a radio of the list.
 *
 * Only the first [MAX] ids count. One id YouTube does not know makes the answer name no list; the
 * batch is then halved to find it ([TemporaryListClient.make]). The list's lifetime is unknown,
 * so one is made for each Play and never stored. The ids and the playlist's name go to YouTube in
 * that request (no cookies, nothing else).
 */
object TemporaryList {
    /** YouTube makes a list of at most this many songs (more ids are ignored without an error). */
    const val MAX = 50

    private const val BASE = "https://www.youtube.com/watch_videos"
    private val LIST_ID = Regex("^TLGG[A-Za-z0-9_-]{10,}$")
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** The request for [ids] (the first [MAX]); [title] (blank: none) is what Up next calls the list. */
    fun requestUrl(ids: List<String>, title: String): String {
        val b = BASE.toHttpUrl().newBuilder()
            .addQueryParameter("video_ids", ids.take(MAX).joinToString(","))
        if (title.isNotBlank()) b.addQueryParameter("title", title.trim().take(100))
        return b.build().toString()
    }

    /** What an answer said. */
    sealed class Answer {
        /** The list YouTube made. */
        data class Made(val listId: String) : Answer()
        /** A watch page without a list: one of the ids is one YouTube does not know. */
        object NoList : Answer()
        /** No list for another reason (no answer, a consent or sign-in page): give up. */
        object Unavailable : Answer()
    }

    /** Reads an answer: its HTTP [code] and `Location` header ([location], absolute or relative). */
    fun read(code: Int, location: String?): Answer {
        if (code !in 300..399 || location.isNullOrBlank()) return Answer.Unavailable
        val url = BASE.toHttpUrl().resolve(location) ?: return Answer.Unavailable
        val host = url.host
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return Answer.Unavailable
        if (host.startsWith("consent.") || host.startsWith("accounts.")) return Answer.Unavailable
        listIdFrom(location)?.let { return Answer.Made(it) }
        return if (url.encodedPath == "/watch") Answer.NoList else Answer.Unavailable
    }

    /** The temporary list named in [location] (`…&list=TLGG…`), or null. */
    fun listIdFrom(location: String?): String? {
        if (location.isNullOrBlank()) return null
        val url = BASE.toHttpUrl().resolve(location) ?: location.toHttpUrlOrNull() ?: return null
        return url.queryParameter("list")?.takeIf { LIST_ID.matches(it) }
    }

    fun isVideoId(id: String): Boolean = VIDEO_ID.matches(id)
}

/**
 * Makes [TemporaryList]s natively (the page cannot read this cross-origin redirect): OkHttp without
 * cookies and without following the redirect. One request when every id is known; ids YouTube does
 * not know are found by halving, both halves asked at once (at most [concurrency] requests in
 * flight, at most [maxRequests] per batch of 50). One unknown id costs about 2 x log2(50) = 12
 * requests in 6 rounds; the ids found known or unknown are remembered for this client's life (the
 * ViewModel's), so a list played again is not searched again.
 *
 * The same check guards YouTube Music's queue ([knownAmong]): get_queue answers 404 and adds
 * nothing when one of its ids is unknown (research 2026-12-25), so only ids YouTube accepted go
 * there.
 */
class TemporaryListClient(
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val maxRequests: Int = 40,
    concurrency: Int = 6
) {
    /** A list YouTube made: its id, the songs in it in order, and those left out (unknown to YouTube, or not confirmed). */
    data class Made(val listId: String, val ids: List<String>, val dropped: List<String>)

    private val gate = Semaphore(concurrency)
    private val known = Remembered(4000)
    private val unknown = Remembered(1000)

    /** True if YouTube said this session that it does not know [id]. */
    fun isUnknown(id: String): Boolean = unknown.has(id)

    /**
     * A temporary list of [ids] (the first [TemporaryList.MAX] distinct ones not known to be
     * unknown) called [title]; ids YouTube does not know are found and left out, and so are ids the
     * search could not settle (its request budget ran out, a request failed midway). Null when
     * YouTube made none (no answer, a consent page, no id it knows).
     */
    suspend fun make(ids: List<String>, title: String): Made? = withContext(Dispatchers.IO) {
        val valid = ids.filter { TemporaryList.isVideoId(it) }.distinct()
        val batch = valid.filter { !unknown.has(it) }.take(TemporaryList.MAX)
        if (batch.isEmpty()) return@withContext null
        val skipped = valid.filter { unknown.has(it) }
        when (val first = request(batch, title)) {
            is TemporaryList.Answer.Made -> {
                known.addAll(batch)
                return@withContext Made(first.listId, batch, skipped)
            }
            TemporaryList.Answer.Unavailable -> return@withContext null
            TemporaryList.Answer.NoList -> Unit
        }
        sortOut(batch, AtomicInteger(maxRequests))
        val good = batch.filter { known.has(it) }
        if (good.isEmpty()) return@withContext null
        val made = request(good, title) as? TemporaryList.Answer.Made ?: return@withContext null
        val left = batch.filter { it !in good.toSet() }
        Log.i(TAG, "Temporary list: ${good.size} songs, ${left.size} left out (${left.count { unknown.has(it) }} unknown to YouTube)")
        Made(made.listId, good, skipped + left)
    }

    /**
     * The ids among [ids] YouTube knows, in order, unknown ones left out (each distinct id once),
     * checked 50 at a time (the batches at once) unless found before. A batch YouTube gave no
     * answer for keeps only ids found known before. Null when YouTube answered for no batch (no
     * connection, a consent page): the caller decides whether to use the ids unchecked.
     */
    suspend fun knownAmong(ids: List<String>): List<String>? = withContext(Dispatchers.IO) {
        val candidates = ids.filter { TemporaryList.isVideoId(it) }.distinct().filter { !unknown.has(it) }
        val toCheck = candidates.filter { !known.has(it) }
        if (toCheck.isEmpty()) return@withContext candidates
        val answered = coroutineScope {
            toCheck.chunked(TemporaryList.MAX).map { chunk ->
                async {
                    when (request(chunk, "")) {
                        is TemporaryList.Answer.Made -> { known.addAll(chunk); true }
                        TemporaryList.Answer.NoList -> { sortOut(chunk, AtomicInteger(maxRequests)); true }
                        TemporaryList.Answer.Unavailable -> false
                    }
                }
            }.awaitAll()
        }
        if (answered.none { it }) return@withContext null
        candidates.filter { known.has(it) }
    }

    /** [ids] without those YouTube said it does not know (for ids that could not be checked). */
    fun withoutUnknown(ids: List<String>): List<String> =
        ids.filter { TemporaryList.isVideoId(it) }.distinct().filter { !unknown.has(it) }

    /**
     * [part] holds at least one id YouTube does not know: asks both halves at once and goes on in
     * those that hold one, until each is found ([unknown]); halves YouTube made a list of are
     * [known]. Stops where the [budget] runs out or a request gets no answer (those ids stay
     * unsettled).
     */
    private suspend fun sortOut(part: List<String>, budget: AtomicInteger) {
        if (part.size == 1) {
            unknown.add(part[0])
            return
        }
        val halves = listOf(part.subList(0, part.size / 2), part.subList(part.size / 2, part.size))
        coroutineScope {
            halves.map { half ->
                async {
                    val answer = when {
                        half.all { known.has(it) } -> TemporaryList.Answer.Made("")
                        budget.getAndDecrement() <= 0 -> TemporaryList.Answer.Unavailable
                        else -> request(half, "")
                    }
                    when (answer) {
                        is TemporaryList.Answer.Made -> known.addAll(half)
                        TemporaryList.Answer.NoList -> sortOut(half, budget)
                        TemporaryList.Answer.Unavailable -> Unit
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun request(ids: List<String>, title: String): TemporaryList.Answer = gate.withPermit {
        val request = Request.Builder()
            .url(TemporaryList.requestUrl(ids, title))
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en")
            .build()
        try {
            http.newCall(request).execute().use { response ->
                TemporaryList.read(response.code, response.header("Location"))
            }
        } catch (e: IOException) {
            Log.i(TAG, "Temporary list: no answer (${e.javaClass.simpleName})")
            TemporaryList.Answer.Unavailable
        }
    }

    /** Ids remembered (thread-safe), the oldest forgotten past [max]. */
    private class Remembered(private val max: Int) {
        private val set = LinkedHashSet<String>()

        @Synchronized fun has(id: String): Boolean = id in set

        @Synchronized fun add(id: String) {
            set.remove(id)
            set.add(id)
            while (set.size > max) set.remove(set.first())
        }

        fun addAll(ids: Collection<String>) = ids.forEach { add(it) }
    }

    companion object {
        private const val TAG = "StreamShield"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        /** No cookies (OkHttp's default jar keeps none) and no redirects: the 303's Location is the answer. */
        val DEFAULT_HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
