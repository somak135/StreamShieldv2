package com.example.browser

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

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
 * cookies and without following the redirect. At most [maxRequests] requests per list (one when
 * every id is known; a few more to find unknown ones).
 */
class TemporaryListClient(
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val maxRequests: Int = 12
) {
    /** A list YouTube made: its id, the songs in it in order, and those YouTube did not know (left out). */
    data class Made(val listId: String, val ids: List<String>, val dropped: List<String>)

    /**
     * A temporary list of [ids] (the first [TemporaryList.MAX] distinct ones) called [title]; ids
     * YouTube does not know are found and left out. Null when YouTube made none (no answer, a
     * consent page, no id it knows, or too many requests): the caller then opens the first song
     * itself and puts the rest in YouTube Music's queue.
     */
    suspend fun make(ids: List<String>, title: String): Made? = withContext(Dispatchers.IO) {
        val batch = ids.filter { TemporaryList.isVideoId(it) }.distinct().take(TemporaryList.MAX)
        if (batch.isEmpty()) return@withContext null
        var budget = maxRequests
        fun ask(part: List<String>, named: Boolean): TemporaryList.Answer {
            if (budget-- <= 0) return TemporaryList.Answer.Unavailable
            return request(part, if (named) title else "")
        }
        when (val first = ask(batch, named = true)) {
            is TemporaryList.Answer.Made -> return@withContext Made(first.listId, batch, emptyList())
            TemporaryList.Answer.Unavailable -> return@withContext null
            TemporaryList.Answer.NoList -> Unit
        }
        // One or more ids YouTube does not know: halve until each is found. [part] holds at least
        // one; when its first half is fine, the second holds it and need not be asked.
        val unknown = ArrayList<String>()
        fun find(part: List<String>): Boolean {
            if (part.size == 1) {
                unknown.add(part[0])
                return true
            }
            val left = part.subList(0, part.size / 2)
            val right = part.subList(part.size / 2, part.size)
            return when (ask(left, named = false)) {
                is TemporaryList.Answer.Made -> find(right)
                TemporaryList.Answer.Unavailable -> false
                TemporaryList.Answer.NoList -> find(left) && when (ask(right, named = false)) {
                    is TemporaryList.Answer.Made -> true
                    TemporaryList.Answer.NoList -> find(right)
                    TemporaryList.Answer.Unavailable -> false
                }
            }
        }
        if (!find(batch)) return@withContext null
        val known = batch.filter { it !in unknown }
        if (known.isEmpty()) return@withContext null
        val made = ask(known, named = true) as? TemporaryList.Answer.Made ?: return@withContext null
        Log.i(TAG, "Temporary list: ${known.size} songs, ${unknown.size} unknown to YouTube left out")
        Made(made.listId, known, unknown)
    }

    private fun request(ids: List<String>, title: String): TemporaryList.Answer {
        val request = Request.Builder()
            .url(TemporaryList.requestUrl(ids, title))
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en")
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                TemporaryList.read(response.code, response.header("Location"))
            }
        } catch (e: IOException) {
            Log.i(TAG, "Temporary list: no answer (${e.javaClass.simpleName})")
            TemporaryList.Answer.Unavailable
        }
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
