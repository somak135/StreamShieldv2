package com.example.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.example.download.OfflineStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The widget's square song picture, loaded once per song (and process) and kept as one small
 * bitmap ([SIZE_PX] square, ~160 KB): a downloaded song's saved picture, else YouTube's
 * thumbnail through Coil (its disk cache often has it from the Music tab already). Only loaded
 * while a widget is on a home screen.
 */
internal object MusicWidgetArt {
    const val SIZE_PX = 200

    @Volatile
    private var current: Pair<String, Bitmap>? = null
    @Volatile
    private var attempted = ""

    /** [videoId]'s picture when loaded, else null (the widget shows a note meanwhile). */
    fun bitmapFor(videoId: String): Bitmap? = current?.takeIf { it.first == videoId }?.second

    /** How a picture is fetched (tests put a stand-in here). */
    @Volatile
    internal var fetcher: suspend (Context, String) -> Bitmap? = ::fetch

    /**
     * Loads [videoId]'s picture unless tried already; [done] runs once it is there. The load, or
     * null. A load that ends after another song's load started is dropped: a slow picture of the
     * song before must not replace the current song's.
     */
    fun load(context: Context, videoId: String, scope: CoroutineScope, done: () -> Unit): Job? {
        if (videoId.isBlank() || attempted == videoId) return null
        attempted = videoId
        val app = context.applicationContext
        val fetchNow = fetcher
        return scope.launch {
            val bitmap = try {
                fetchNow(app, videoId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return@launch
            synchronized(this@MusicWidgetArt) {
                if (attempted != videoId) return@launch
                current = videoId to bitmap
            }
            done()
        }
    }

    private suspend fun fetch(context: Context, videoId: String): Bitmap? {
        val saved = OfflineStorage.thumbnailFile(context, videoId).takeIf { it.exists() && it.length() > 0 }
        val request = ImageRequest.Builder(context)
            .data(saved ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
            .size(Size.ORIGINAL)
            // A software bitmap: it is cut and sent to the home screen.
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
        return squareCover(bitmap, SIZE_PX)
    }

    /**
     * Where a song's cover is in YouTube's picture: songs are 16:9 videos with the square cover
     * in the middle, and hqdefault adds black bars above and below (4:3). The middle square of
     * the 16:9 part.
     */
    fun coverRect(width: Int, height: Int): Rect {
        val content = minOf(height, width * 9 / 16)
        val side = minOf(content, width).coerceAtLeast(1)
        val left = (width - side) / 2
        val top = (height - side) / 2
        return Rect(left, top, left + side, top + side)
    }

    fun squareCover(source: Bitmap, size: Int): Bitmap {
        val r = coverRect(source.width, source.height)
        val square = Bitmap.createBitmap(source, r.left, r.top, r.width(), r.height())
        return Bitmap.createScaledBitmap(square, size, size, true)
    }

    /** Tests: forget the picture and what was tried. */
    internal fun resetForTest() {
        current = null
        attempted = ""
        fetcher = ::fetch
    }

    /** Tests: [videoId]'s picture is there already (nothing is loaded). */
    internal fun putForTest(videoId: String, bitmap: Bitmap) {
        current = videoId to bitmap
        attempted = videoId
    }
}
