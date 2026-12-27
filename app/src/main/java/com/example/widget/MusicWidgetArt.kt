package com.example.widget

import android.content.Context
import android.graphics.Bitmap
import com.example.download.OfflineStorage
import com.example.service.CoverRule
import com.example.service.SongCover
import kotlinx.coroutines.Job

/**
 * The widget's square song picture ([SIZE_PX] square, ~160 KB). The cover is the one the lock
 * screen and the media notification show ([SongCover], loaded once per song and process): the
 * page's artwork when the playback service asked for it, else a downloaded song's saved picture,
 * else YouTube's thumbnail through Coil (its disk cache often has it from the Music tab already).
 * Only loaded for the widget while a widget is on a home screen.
 */
internal object MusicWidgetArt {
    const val SIZE_PX = SongCover.WIDGET_PX

    /** [videoId]'s picture when loaded, else null (the widget shows a note meanwhile). */
    fun bitmapFor(videoId: String): Bitmap? = SongCover.widgetBitmapFor(videoId)

    /**
     * Loads [videoId]'s picture unless it is there or was tried already (also by the playback
     * service, with the page's artwork); the load to wait for, or null. [SongCover]'s listeners
     * hear when it is there.
     */
    fun load(context: Context, videoId: String): Job? {
        if (videoId.isBlank()) return null
        val saved = OfflineStorage.thumbnailFile(context, videoId).takeIf { it.exists() && it.length() > 0 }
        return SongCover.load(context, CoverRule.request(videoId, "", saved?.absolutePath))
    }

    /** Tests: [videoId]'s picture is there already (nothing is loaded). */
    internal fun putForTest(videoId: String, bitmap: Bitmap) = SongCover.putForTest(videoId, bitmap, bitmap)
}
