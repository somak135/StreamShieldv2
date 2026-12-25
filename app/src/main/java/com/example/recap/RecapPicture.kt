package com.example.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import com.example.download.OfflineStorage

/**
 * The Recap's story picture (the owner's choice: a story only, 25 December 2026): 1080 x 1920,
 * drawn with android.graphics.Canvas (no library, no screen capture), so its size does not depend
 * on the screen and it can be made off the main thread. Always dark, in the logo's colours:
 * "MUSIC RECAP" and the period, the top song's cover, the top artists and songs side by side,
 * the minutes and different songs, and "StreamShield · on this phone" at the bottom. No name or
 * account is on it.
 *
 * The cover is used only if the phone already has it ([coverFor]: a download's thumbnail, else
 * the image cache, never a download); otherwise a tile in the logo's gradient with the song's
 * first letter stands in.
 */
object RecapPicture {
    const val WIDTH = 1080
    const val HEIGHT = 1920

    /** The logo's colours, gold to orchid (ui/theme/Color.kt's Flare* for the dark theme). */
    internal val FLARE = intArrayOf(
        0xFFFFDA8C.toInt(), 0xFFFFB276.toInt(), 0xFFFF886F.toInt(), 0xFFF16C9E.toInt(), 0xFFD77BE6.toInt()
    )
    internal const val BACKGROUND = 0xFF0A0A0A.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val GREY = 0xFFB3B3B3.toInt()
    private const val DIM = 0xFF9A9A9A.toInt()

    private const val MARGIN = 96f
    private const val COLUMN_WIDTH = 420f
    private const val RIGHT_COLUMN = 564f
    private const val COVER_SIZE = 460f
    private const val COVER_TOP = 350f
    private const val ROWS_TOP = 970f
    private const val ROW_HEIGHT = 104f
    private const val RANK_WIDTH = 54f

    /** YouTube's 4:3 thumbnails letterbox a song's square cover: zoomed as the Music tab does. */
    private const val LETTERBOX_ZOOM = 1.34f

    /** The picture of [recap], with [cover] (the top song's, if the phone has it) and the app's [logo]. */
    fun draw(recap: MusicRecap, cover: Bitmap?, logo: Drawable?): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawBackground(canvas)

        // "MUSIC RECAP" and the period.
        val label = text(36f, WHITE, bold = true).apply { letterSpacing = 0.25f }
        drawCentered(canvas, "MUSIC RECAP", label, 200f, gradient = true)
        val title = text(76f, WHITE, bold = true)
        drawCentered(canvas, fit(MusicRecapRule.title(recap), title, WIDTH - 2 * MARGIN), title, 290f)

        drawCover(canvas, recap.topSongs.firstOrNull(), cover)

        // Top artists and top songs, side by side.
        val header = text(38f, GREY, bold = true)
        canvas.drawText("Top artists", MARGIN, 900f, header)
        canvas.drawText("Top songs", RIGHT_COLUMN, 900f, header)
        recap.topArtists.forEachIndexed { i, a -> drawRow(canvas, i, MARGIN, a.name, "${MusicRecapRule.number(a.minutes)} min") }
        recap.topSongs.forEachIndexed { i, s -> drawRow(canvas, i, RIGHT_COLUMN, s.title, s.artist) }

        // The two numbers.
        val small = text(34f, GREY)
        canvas.drawText("Minutes listened", MARGIN, 1500f, small)
        canvas.drawText("Different songs", RIGHT_COLUMN, 1500f, small)
        drawNumber(canvas, MusicRecapRule.number(recap.minutes), MARGIN, gradient = true)
        drawNumber(canvas, MusicRecapRule.number(recap.songs.toLong()), RIGHT_COLUMN, gradient = false)

        drawFooter(canvas, logo)
        return bitmap
    }

    private fun drawBackground(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        glow(canvas, 160f, 240f, 900f, FLARE[0], 0x50)
        glow(canvas, 1000f, 560f, 720f, FLARE[2], 0x30)
        glow(canvas, 880f, 1720f, 1000f, FLARE[4], 0x48)
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(x, y, radius, intArrayOf(withAlpha(color, alpha), withAlpha(color, 0)), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
    }

    private fun drawCover(canvas: Canvas, song: RecapSong?, cover: Bitmap?) {
        val left = (WIDTH - COVER_SIZE) / 2
        val box = RectF(left, COVER_TOP, left + COVER_SIZE, COVER_TOP + COVER_SIZE)
        val clip = Path().apply { addRoundRect(box, 28f, 28f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        if (cover != null && !cover.isRecycled) {
            canvas.drawBitmap(cover, squareOf(cover), box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            fill.shader = LinearGradient(box.left, box.top, box.right, box.bottom, FLARE, null, Shader.TileMode.CLAMP)
            canvas.drawRect(box, fill)
            val letter = song?.title?.trim()?.let { firstLetter(it) }.orEmpty()
            if (letter.isNotEmpty()) {
                val big = text(240f, withAlpha(WHITE, 0xE6), bold = true)
                val bounds = Rect()
                big.getTextBounds(letter, 0, letter.length, bounds)
                canvas.drawText(letter, box.centerX() - big.measureText(letter) / 2, box.centerY() + bounds.height() / 2f, big)
            }
        }
        canvas.restore()
    }

    /** The middle square of [image]; of a 4:3 thumbnail, the letterboxed cover inside it. */
    internal fun squareOf(image: Bitmap): Rect {
        val w = image.width
        val h = image.height
        var side = minOf(w, h)
        if (h > 0 && w.toFloat() / h < 1.5f) side = (side / LETTERBOX_ZOOM).toInt().coerceAtLeast(1)
        val x = (w - side) / 2
        val y = (h - side) / 2
        return Rect(x, y, x + side, y + side)
    }

    private fun drawRow(canvas: Canvas, i: Int, x: Float, line1: String, line2: String) {
        val top = ROWS_TOP + i * ROW_HEIGHT
        val rank = text(40f, FLARE[i % FLARE.size], bold = true)
        canvas.drawText("${i + 1}", x, top, rank)
        val main = text(40f, WHITE, bold = true)
        canvas.drawText(fit(line1, main, COLUMN_WIDTH - RANK_WIDTH), x + RANK_WIDTH, top, main)
        if (line2.isNotBlank()) {
            val sub = text(30f, DIM)
            canvas.drawText(fit(line2, sub, COLUMN_WIDTH - RANK_WIDTH), x + RANK_WIDTH, top + 42f, sub)
        }
    }

    private fun drawNumber(canvas: Canvas, value: String, x: Float, gradient: Boolean) {
        val paint = text(110f, WHITE, bold = true)
        // A long number gets smaller rather than running into the other column.
        while (paint.measureText(value) > COLUMN_WIDTH && paint.textSize > 40f) paint.textSize -= 4f
        if (gradient) paint.shader = LinearGradient(x, 0f, x + paint.measureText(value), 0f, FLARE, null, Shader.TileMode.CLAMP)
        canvas.drawText(value, x, 1620f, paint)
    }

    private fun drawFooter(canvas: Canvas, logo: Drawable?) {
        val name = text(36f, WHITE, bold = true)
        val where = text(32f, GREY)
        val nameText = "StreamShield"
        val whereText = "  ·  on this phone"
        val logoHeight = 44
        val logoWidth = if (logo != null && logo.intrinsicHeight > 0) logo.intrinsicWidth * logoHeight / logo.intrinsicHeight else 0
        val gap = if (logoWidth > 0) 16f else 0f
        val total = logoWidth + gap + name.measureText(nameText) + where.measureText(whereText)
        var x = (WIDTH - total) / 2
        val baseline = 1760f
        if (logo != null && logoWidth > 0) {
            val top = (baseline - 14f - logoHeight / 2f).toInt()
            logo.setBounds(x.toInt(), top, x.toInt() + logoWidth, top + logoHeight)
            runCatching { logo.draw(canvas) }
            x += logoWidth + gap
        }
        canvas.drawText(nameText, x, baseline, name)
        canvas.drawText(whereText, x + name.measureText(nameText), baseline, where)
    }

    private fun drawCentered(canvas: Canvas, value: String, paint: TextPaint, baseline: Float, gradient: Boolean = false) {
        val width = paint.measureText(value)
        val x = (WIDTH - width) / 2
        if (gradient) paint.shader = LinearGradient(x, 0f, x + width, 0f, FLARE, null, Shader.TileMode.CLAMP)
        canvas.drawText(value, x, baseline, paint)
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** [value] on one line of [width] px, ending in "…" when it is longer. */
    internal fun fit(value: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END).toString()

    /** The first letter (a whole code point), upper case. */
    internal fun firstLetter(value: String): String {
        if (value.isEmpty()) return ""
        val end = value.offsetByCodePoints(0, 1)
        return value.substring(0, end).uppercase()
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    // ---- what the picture uses from the phone ---------------------------------------------------

    /**
     * [videoId]'s cover if the phone already has it: a download's thumbnail, else the image cache
     * (YouTube's thumbnails the Music tab and the Recap screen showed). Never downloaded for the
     * picture: the cache-only request fails at once when the image is not there.
     */
    suspend fun coverFor(context: Context, videoId: String): Bitmap? {
        if (videoId.isBlank()) return null
        runCatching {
            val file = OfflineStorage.thumbnailFile(context, videoId)
            if (file.exists()) BitmapFactory.decodeFile(file.path)?.let { return it }
        }
        for (name in listOf("hqdefault", "mqdefault", "hq720")) {
            val request = ImageRequest.Builder(context)
                .data("https://i.ytimg.com/vi/$videoId/$name.jpg")
                .networkCachePolicy(CachePolicy.DISABLED)
                .memoryCachePolicy(CachePolicy.DISABLED)
                // A software bitmap: hardware ones cannot be drawn on the picture's canvas.
                .allowHardware(false)
                .build()
            val result = runCatching { context.imageLoader.execute(request) }.getOrNull()
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bitmap != null) return bitmap
        }
        return null
    }

    /** The app's mark (its play symbol and bars), for the footer. */
    fun logo(context: Context): Drawable? = runCatching { ContextCompat.getDrawable(context, R.drawable.header_logo) }.getOrNull()
}
