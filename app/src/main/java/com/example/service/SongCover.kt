package com.example.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The playing song's cover, shared by the lock screen / media notification
 * ([BackgroundPlaybackService]: the session's album art and the notification's large icon) and
 * the home-screen music widget ([com.example.widget.MusicWidgetArt]), so each cover is loaded once
 * per song and process. Which picture and which part of it: [CoverRule].
 *
 * One cover is kept, for one song: [SESSION_PX] square at most in RGB_565 (512 KB; Android scales
 * it for the lock screen, and a much bigger bitmap risks TransactionTooLarge in the session or
 * the notification) and [WIDGET_PX] square for the widget. Loaded off the main thread through
 * Coil (its disk cache when offline) or the download's file; a finished load is kept only if its
 * song is still the one wanted ([CoverRule.keeps]). [addListener] hears of each cover kept.
 */
internal object SongCover {
    const val SESSION_PX = 512
    const val WIDGET_PX = 200

    private class Cover(val videoId: String, val rank: Int, val session: Bitmap, val widget: Bitmap)

    @Volatile
    private var current: Cover? = null
    // The song wanted last and the best rank tried for it, and its load (written under this).
    @Volatile
    private var triedId: String? = null
    private var triedRank = -1
    private var running: Job? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArraySet<(String) -> Unit>()

    /** How one source is read into a bitmap (tests put a stand-in here). Null: not there. */
    @Volatile
    internal var fetcher: suspend (Context, String) -> Bitmap? = ::fetch

    /** [videoId]'s cover for the media session, when loaded. */
    fun sessionBitmapFor(videoId: String): Bitmap? = current?.takeIf { it.videoId == videoId && videoId.isNotEmpty() }?.session

    /** [videoId]'s cover for the widget, when loaded. */
    fun widgetBitmapFor(videoId: String): Bitmap? = current?.takeIf { it.videoId == videoId && videoId.isNotEmpty() }?.widget

    /** Runs (on a background thread) with the song's id each time a cover is kept. */
    fun addListener(listener: (String) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (String) -> Unit) {
        listeners -= listener
    }

    /**
     * Loads [request]'s cover unless it is kept or was tried already at least as good
     * ([CoverRule.starts]). The load for this song still running (to wait for), or null.
     */
    fun load(context: Context, request: CoverRule.Request?): Job? {
        if (request == null) return null
        val app = context.applicationContext
        val fetchNow = fetcher
        synchronized(this) {
            val kept = current
            if (!CoverRule.starts(request, kept?.videoId, kept?.rank ?: -1, triedId, triedRank)) {
                return running?.takeIf { triedId == request.videoId && it.isActive }
            }
            triedId = request.videoId
            triedRank = request.rank
            val job = scope.launch {
                val cover = build(app, request, fetchNow) ?: return@launch
                synchronized(this@SongCover) {
                    val now = current
                    if (!CoverRule.keeps(request.videoId, request.rank, triedId.orEmpty(), now?.videoId, now?.rank ?: -1)) return@launch
                    current = cover
                }
                for (listener in listeners) {
                    try {
                        listener(request.videoId)
                    } catch (_: Exception) {
                    }
                }
            }
            running = job
            return job
        }
    }

    /**
     * The song's cover from the first source that loads; null when none does. A wanted song
     * changing meanwhile stops the remaining sources.
     */
    private suspend fun build(context: Context, request: CoverRule.Request, fetchNow: suspend (Context, String) -> Bitmap?): Cover? {
        for (source in request.sources) {
            if (triedId != request.videoId) return null
            val bitmap = try {
                fetchNow(context, source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            return try {
                Cover(
                    request.videoId,
                    request.rank,
                    square(bitmap, SESSION_PX, Bitmap.Config.RGB_565),
                    square(bitmap, WIDGET_PX, Bitmap.Config.ARGB_8888, exact = true)
                )
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private suspend fun fetch(context: Context, source: String): Bitmap? {
        val data: Any = if (source.startsWith("/")) {
            File(source).takeIf { it.exists() && it.length() > 0 } ?: return null
        } else {
            source
        }
        val request = ImageRequest.Builder(context)
            .data(data)
            // YouTube's pictures are at most 853x480 now; a larger one is read smaller, and a
            // smaller one is never enlarged (INEXACT: Coil only shrinks to fit).
            .size(1024)
            .precision(Precision.INEXACT)
            // A software bitmap: it is cut, and sent to the session, notification and home screen.
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
        return (result.drawable as? BitmapDrawable)?.bitmap
    }

    /**
     * The cover's square ([CoverRule.cropRect]) of [source], at most [maxPx] (exactly [maxPx]
     * with [exact], as the widget always drew).
     */
    fun square(source: Bitmap, maxPx: Int, config: Bitmap.Config, exact: Boolean = false): Bitmap {
        val r = CoverRule.cropRect(source.width, source.height)
        val side = if (exact) maxPx else CoverRule.outputSide(r.side, maxPx)
        val out = Bitmap.createBitmap(side, side, config)
        Canvas(out).drawBitmap(
            source,
            Rect(r.left, r.top, r.left + r.side, r.top + r.side),
            Rect(0, 0, side, side),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    /** Tests: forget the cover and what was tried, and stop loads. */
    internal fun resetForTest() {
        scope.coroutineContext.cancelChildren()
        synchronized(this) {
            current = null
            triedId = null
            triedRank = -1
            running = null
        }
        listeners.clear()
        fetcher = ::fetch
    }

    /** Tests: [videoId]'s cover is there already (nothing is loaded). */
    internal fun putForTest(videoId: String, session: Bitmap, widget: Bitmap = session, rank: Int = CoverRule.RANK_PAGE) {
        synchronized(this) {
            current = Cover(videoId, rank, session, widget)
            triedId = videoId
            triedRank = rank
        }
    }
}
