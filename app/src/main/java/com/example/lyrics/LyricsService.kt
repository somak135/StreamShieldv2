package com.example.lyrics

import android.content.Context
import com.example.BuildConfig
import com.example.data.SubscriptionFeedClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lyrics for the app: the phone's copy first ([LyricsCache]), else a lookup ([LyricsFinder]),
 * one at a time. Lookups happen only when the Lyrics sheet is open, and once when a song
 * finishes downloading ([forDownload]); never in the background otherwise.
 */
class LyricsService(
    private val cache: LyricsCache,
    private val finder: LyricsFinder,
    /** Android reports a working connection (NetworkMonitor). */
    private val online: () -> Boolean
) {
    private val mutex = Mutex()

    /** Diagnostics: how the last lookup went (the requests' answers, never the song). */
    @Volatile var lastLookup: String = ""
        private set

    /** The phone's copy only (no request); null when it has none or only an old miss. */
    suspend fun saved(videoId: String): LyricsCache.Entry? = withContext(Dispatchers.IO) { cache.read(videoId) }

    /**
     * [song]'s lyrics: saved ones, else looked up (when [online]). A miss is saved for a week;
     * failures are not saved. [force]: look up again even after a recent miss ("Try again").
     */
    suspend fun load(song: LyricsSong, hint: YtmLyricsHint? = null, force: Boolean = false): LyricsResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            when (val entry = cache.read(song.videoId)) {
                is LyricsCache.Entry.Hit -> return@withLock LyricsResult.Found(entry.lyrics)
                is LyricsCache.Entry.Miss -> if (!force) return@withLock LyricsResult.NotFound
                null -> Unit
            }
            if (!online()) return@withLock LyricsResult.NoConnection
            val started = System.currentTimeMillis()
            val result = finder.find(song, hint)
            lastLookup = "${outcome(result)} in ${System.currentTimeMillis() - started} ms (${finder.lastSteps})"
            // One line per lookup: the id and how it went, never the title or the words.
            try { android.util.Log.i("StreamShield", "Lyrics ${song.videoId}: $lastLookup") } catch (_: Throwable) {}
            when (result) {
                is LyricsResult.Found -> cache.write(song.videoId, result.lyrics)
                LyricsResult.NotFound -> cache.writeMiss(song.videoId)
                else -> Unit
            }
            result
        }
    }

    /**
     * A song finished downloading: its lyrics are kept with the download (from the phone's copy
     * when there is one, else one lookup), so it shows them without a connection. Best effort.
     */
    suspend fun forDownload(song: LyricsSong) {
        try {
            if (cache.isKept(song.videoId)) return
            val result = load(song)
            if (result is LyricsResult.Found) withContext(Dispatchers.IO) { cache.keep(song.videoId, result.lyrics) }
        } catch (_: Exception) {
            // The download itself is done; lyrics can still be looked up when the sheet opens.
        }
    }

    /** The download of [videoId] was deleted (and no other download has it). */
    suspend fun dropDownload(videoId: String) = withContext(Dispatchers.IO) { cache.dropKept(videoId) }

    private fun outcome(result: LyricsResult): String = when (result) {
        is LyricsResult.Found -> buildString {
            append(if (result.lyrics.instrumental) "instrumental" else if (result.lyrics.synced) "synced" else "plain")
            append(" from ").append(result.lyrics.source)
        }
        LyricsResult.NotFound -> "none"
        LyricsResult.NoConnection -> "no connection"
        is LyricsResult.Failed -> if (result.busy) "LRCLIB busy" else "failed"
    }

    companion object {
        @Volatile private var instance: LyricsService? = null

        /** Diagnostics: the last lookup of this process, or null (no lookup yet; nothing is created for it). */
        fun lastLookupLine(): String? = instance?.lastLookup?.takeIf { it.isNotBlank() }

        /** One per process (the view model and the download workers share the cache and LRCLIB's wait). */
        fun get(context: Context): LyricsService =
            instance ?: synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    LyricsService(
                        cache = LyricsCache(LyricsCache.dirOf(app.noBackupFilesDir)),
                        finder = LyricsFinder(
                            http = OkLyricsHttp(SubscriptionFeedClient.sharedClient),
                            userAgent = LyricsFinder.userAgent(BuildConfig.VERSION_NAME),
                            webVersion = { com.example.recommend.YouTubeMusicHome.webClientVersion() }
                        ),
                        online = { onlineCheck(app) }
                    ).also { instance = it }
                }
            }

        /** Android's view of the connection, read when needed (the workers have no NetworkMonitor). */
        private fun onlineCheck(context: Context): Boolean = try {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (_: Exception) {
            true
        }
    }
}
