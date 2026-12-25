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
 * previous / play-pause / next in a row) or, from [CARD_MIN_HEIGHT_DP] high, a card (4x2: picture
 * and text above, the buttons below). Android 12+ picks between the two as the widget is
 * resized; older versions get the one that fits the size the launcher reported.
 *
 * The buttons are broadcasts to [MusicWidgetButtons] (which checks at tap time that a player is
 * there); Play without one opens the app and plays the last song ([MusicWidget.ACTION_PLAY_LAST]),
 * a tap elsewhere opens the app at the song ([MusicWidget.ACTION_SHOW]).
 */
internal object MusicWidgetViews {
    const val CARD_MIN_HEIGHT_DP = 110
    private const val MIN_WIDTH_DP = 160f
    private const val MIN_HEIGHT_DP = 40f
    /** Previous / next while nothing can be skipped: dimmed (as a disabled control). */
    const val DIMMED_ALPHA = 97

    fun build(context: Context, look: MusicWidgetRule.Look, art: Bitmap?, options: Bundle?): RemoteViews {
        val strip = views(context, R.layout.widget_music_strip, look, art)
        val card = views(context, R.layout.widget_music_card, look, art)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return RemoteViews(mapOf(SizeF(MIN_WIDTH_DP, MIN_HEIGHT_DP) to strip, SizeF(MIN_WIDTH_DP, CARD_MIN_HEIGHT_DP.toFloat()) to card))
        }
        // Held upright, the widget is as high as the largest height the launcher reported.
        val height = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
        return if (height >= CARD_MIN_HEIGHT_DP) card else strip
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
