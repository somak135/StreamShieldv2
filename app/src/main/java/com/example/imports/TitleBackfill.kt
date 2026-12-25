package com.example.imports

import androidx.room.withTransaction
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Titles for imported videos the files did not name: Takeout's playlist files hold only video ids,
 * and a Takeout title whose words could not be removed is stored blank ([TitleCleaner]). They are
 * asked from YouTube's oEmbed (anonymous, about half a kilobyte each; the page script uses it for
 * original titles too), at most [MAX] per import and [PARALLEL] at a time, after the import, and
 * only on Wi-Fi: on mobile data the titles fill in when a video is opened. Only blanks are filled
 * ([com.example.imports.ImportMerge.video]); three rounds without an answer stop it (no network,
 * or YouTube refusing).
 */
class TitleBackfill(private val fetch: (String) -> Pair<String, String>? = ::oEmbed) {

    /** Fills blank titles of [videoIds]; returns how many were found. */
    suspend fun fill(db: StreamShieldDatabase, library: LibraryRepository, videoIds: Collection<String>, isStopped: () -> Boolean = { false }): Int {
        val dao = db.libraryDao()
        val wanted = ArrayList<String>()
        for (chunk in videoIds.distinct().chunked(ImportWriter.BATCH)) {
            val known = dao.videosFor(chunk).associateBy { it.videoId }
            chunk.filterTo(wanted) { known[it]?.title.isNullOrBlank() }
            if (wanted.size >= MAX) break
        }
        var found = 0
        var misses = 0
        for (round in wanted.take(MAX).chunked(PARALLEL)) {
            if (isStopped() || misses >= 3) break
            val answers = coroutineScope { round.map { id -> async(Dispatchers.IO) { id to fetch(id) } }.awaitAll() }
            val videos = answers.mapNotNull { (id, a) -> a?.let { ImportedVideo(id, it.first, "", it.second, 0, false, false) } }
            misses = if (videos.isEmpty()) misses + 1 else 0
            if (videos.isNotEmpty()) db.withTransaction { library.importVideos(videos) }
            found += videos.size
        }
        return found
    }

    companion object {
        const val MAX = 500
        const val PARALLEL = 4

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
        }

        /** (title, channel name) from YouTube's oEmbed, or null (unknown, private, no network). */
        fun oEmbed(videoId: String): Pair<String, String>? = try {
            val watch = URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
            val request = Request.Builder().url("https://www.youtube.com/oembed?url=$watch&format=json").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val json = JSONObject(response.body?.string().orEmpty())
                val title = json.optString("title").trim()
                if (title.isEmpty()) null else title to json.optString("author_name").trim()
            }
        } catch (_: Exception) {
            null
        }
    }
}
