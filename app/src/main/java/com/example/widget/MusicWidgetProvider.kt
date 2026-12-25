package com.example.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * The music widget's provider: Android asks it to draw (a widget placed, the phone restarted,
 * the app updated) and tells it when a widget is resized. Drawing reads the stored state
 * ([MusicWidget.refreshNow]); there are no periodic updates.
 */
class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // The picture may come from Coil's disk cache a moment later: keep the process for it.
        // (No pending result when called directly rather than for a broadcast.)
        val pending: PendingResult? = goAsync()
        MusicWidget.refreshAsync(context) { pending?.finish() }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        // Resized (Android before 12 picks the layout from each widget's size): all are drawn,
        // with the picture loaded if this process has not got it yet (a process started for this).
        val pending: PendingResult? = goAsync()
        MusicWidget.refreshAsync(context) { pending?.finish() }
    }
}

/**
 * The widget's buttons (previous, play, pause, next). Not exported: only the widget's own
 * PendingIntents (sent as this app) reach it, so no other app can control playback through it.
 */
class MusicWidgetButtons : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // A redraw may follow (a widget drawn before the app was swiped away): keep the process for it.
        val pending: PendingResult? = goAsync()
        MusicWidget.onButton(context, action) { pending?.finish() }
    }
}
