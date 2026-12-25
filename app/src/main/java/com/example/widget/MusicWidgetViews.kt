package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

/**
 * The widget's RemoteViews for a [MusicWidgetRule.Look]: a strip (4x1: picture, title and artist,
 * previous / play-pause / next in a row; [STRIP_HEIGHT_DP] high) or, from [cardMinHeightDp] high
 * ([CARD_MIN_HEIGHT_DP] at the normal font size), a card (4x2: picture and text above, the
 * buttons below; that high). Android's own figures for a phone: one row is 102 dp upright and
 * 51 dp sideways, two rows 220 and 116 dp, so the strip fits one row both ways and a two-row
 * widget is a card upright and a strip sideways. Android 12+ picks between the two as the widget
 * is resized or turned; older versions get the one that fits each way from the sizes the
 * launcher reported ([layoutsFor]).
 *
 * The buttons are broadcasts to [MusicWidgetButtons] (which checks at tap time that a player is
 * there); Play without one opens the app and plays the last song ([MusicWidget.ACTION_PLAY_LAST]),
 * a tap elsewhere opens the app at the song ([MusicWidget.ACTION_SHOW]).
 */
internal object MusicWidgetViews {
    /**
     * widget_music_card.xml around its top row: 12 padding + 8 + 52 play button + 12 padding,
     * and 2 to spare. The row is the picture ([CARD_ART_DP]) or the text beside it, whichever is
     * higher: two title lines and the artist, [CARD_TEXT_DP] at the normal font size (measured).
     */
    private const val CARD_FIXED_DP = 86
    private const val CARD_ART_DP = 64
    private const val CARD_TEXT_DP = 62
    /** The card's height at the normal font size. */
    const val CARD_MIN_HEIGHT_DP = CARD_FIXED_DP + CARD_ART_DP
    /** The strip's height (widget_music_strip.xml: 3 + 44 picture + 3); one row sideways is 51 dp. */
    const val STRIP_HEIGHT_DP = 50
    private const val MIN_WIDTH_DP = 160f
    private const val MIN_HEIGHT_DP = 40f
    /** Previous / next while nothing can be skipped: dimmed (as a disabled control). */
    const val DIMMED_ALPHA = 97

    /** The card's height with the phone's font size ([fontScale]: larger text makes its top row higher). */
    fun cardMinHeightDp(fontScale: Float): Int =
        CARD_FIXED_DP + maxOf(CARD_ART_DP, Math.ceil(CARD_TEXT_DP * fontScale.coerceAtLeast(0.5f).toDouble()).toInt())

    fun build(context: Context, look: MusicWidgetRule.Look, art: Bitmap?, options: Bundle?): RemoteViews {
        val cardHeight = cardMinHeightDp(context.resources.configuration.fontScale)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val strip = views(context, R.layout.widget_music_strip, look, art)
            val card = views(context, R.layout.widget_music_card, look, art)
            return RemoteViews(mapOf(SizeF(MIN_WIDTH_DP, MIN_HEIGHT_DP) to strip, SizeF(MIN_WIDTH_DP, cardHeight.toFloat()) to card))
        }
        val (landscape, portrait) = layoutsFor(options, cardHeight)
        if (landscape == portrait) return views(context, portrait, look, art)
        return RemoteViews(views(context, landscape, look, art), views(context, portrait, look, art))
    }

    /**
     * Android before 12: the layouts (sideways, upright) for a widget of the reported size.
     * Upright it is [AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT] high, sideways
     * [AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT] (0 when not reported: the strip).
     */
    fun layoutsFor(options: Bundle?, cardHeightDp: Int = CARD_MIN_HEIGHT_DP): Pair<Int, Int> {
        fun layout(height: Int) = if (height >= cardHeightDp) R.layout.widget_music_card else R.layout.widget_music_strip
        val upright = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
        val sideways = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        return layout(sideways) to layout(upright)
    }

    fun views(context: Context, layout: Int, look: MusicWidgetRule.Look, art: Bitmap?): RemoteViews {
        val views = RemoteViews(context.packageName, layout)
        views.setTextViewText(R.id.widget_title, look.title)
        views.setTextViewText(R.id.widget_artist, look.subtitle)
        if (art != null) views.setImageViewBitmap(R.id.widget_art, art)
        else views.setImageViewResource(R.id.widget_art, R.drawable.widget_art_placeholder)

        views.setOnClickPendingIntent(R.id.widget_root, activityIntent(context, MusicWidget.ACTION_SHOW, REQUEST_SHOW))
        views.setImageViewResource(R.id.widget_play, if (look.playing) R.drawable.widget_pause else R.drawable.widget_play)
        views.setContentDescription(R.id.widget_play, if (look.playing) "Pause" else "Play")
        val playAction = playAction(look)
        val play = when (playAction) {
            MusicWidget.ACTION_PLAY_LAST -> activityIntent(context, playAction, REQUEST_PLAY_LAST)
            MusicWidget.ACTION_SHOW -> activityIntent(context, playAction, REQUEST_SHOW)
            else -> buttonIntent(context, playAction)
        }
        views.setOnClickPendingIntent(R.id.widget_play, play)
        for ((id, action) in listOf(R.id.widget_previous to MusicWidget.ACTION_PREVIOUS, R.id.widget_next to MusicWidget.ACTION_NEXT)) {
            views.setBoolean(id, "setEnabled", look.live)
            views.setInt(id, "setImageAlpha", if (look.live) 255 else DIMMED_ALPHA)
            if (look.live) views.setOnClickPendingIntent(id, buttonIntent(context, action))
        }
        return views
    }

    /**
     * What the play button does: Pause / Play through the player while it holds the song; when
     * the app was swiped away or ended, open the app and play the last song; before any song,
     * open the app.
     */
    fun playAction(look: MusicWidgetRule.Look): String = when {
        look.live -> if (look.playing) MusicWidget.ACTION_PAUSE else MusicWidget.ACTION_PLAY
        look.hasSong -> MusicWidget.ACTION_PLAY_LAST
        else -> MusicWidget.ACTION_SHOW
    }

    fun buttonIntent(context: Context, action: String): PendingIntent {
        val intent = Intent(context, MusicWidgetButtons::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, requestCode(action), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun activityIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // Apart from the notification's (100-106).
    private const val REQUEST_SHOW = 210
    const val REQUEST_PLAY_LAST = 211

    private fun requestCode(action: String): Int = when (action) {
        MusicWidget.ACTION_PLAY -> 201
        MusicWidget.ACTION_PAUSE -> 202
        MusicWidget.ACTION_NEXT -> 203
        else -> 204
    }
}
