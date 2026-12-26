package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.example.MainActivity
import com.example.service.BackgroundPlaybackService
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.service.SongCover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home-screen music widget (December 2026, the owner's request): the song playing (songs
 * only: YouTube Music's page and downloaded songs) with its picture, title and artist, and
 * previous / play-pause / next. Drawn with RemoteViews ([MusicWidgetViews]); no periodic updates
 * (`updatePeriodMillis` 0): it is drawn again only when the song or its play state changes
 * ([update], from the ViewModel), when the playback service starts or ends, and when Android
 * asks (a widget placed or resized, the phone restarted). With no widget on a home screen, a
 * change costs one small preferences write and one call asking Android for the widgets.
 *
 * Buttons go to the player through the playback service, as the notification's do
 * ([onButton]). When the app was swiped away or ended there is no player: the widget shows the
 * last song, previous and next dimmed, and Play opens the app, which plays that song
 * ([ACTION_PLAY_LAST], MainActivity).
 */
object MusicWidget {
    const val ACTION_PLAY = "com.example.widget.PLAY"
    const val ACTION_PAUSE = "com.example.widget.PAUSE"
    const val ACTION_NEXT = "com.example.widget.NEXT"
    const val ACTION_PREVIOUS = "com.example.widget.PREVIOUS"
    /** For MainActivity: open the app and play the widget's last song. */
    const val ACTION_PLAY_LAST = "com.example.widget.PLAY_LAST"
    /** For MainActivity: open the app at the song. */
    const val ACTION_SHOW = "com.example.widget.SHOW"

    /** A picture being loaded for a drawing Android asked for is waited for this long at most. */
    private const val ART_WAIT_MS = 8_000L

    private val lock = Any()

    /** Widget work, one thing at a time, off the main thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** When this process started, in ms since 1970 (a state written before is a dead process's). */
    private val processStartedAt: Long by lazy {
        System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
    }

    fun lastState(context: Context): MusicWidgetState = MusicWidgetStore(context.applicationContext).read()

    /**
     * MainActivity acts on the widget's taps ([ACTION_PLAY_LAST], [ACTION_SHOW]) only when they
     * started the screen: not when Android recreates it ([restored]: from saved state) or opens it
     * again from Recents with the old intent (after the process ended), which would play a song
     * nobody asked for.
     */
    fun actsOnLaunch(restored: Boolean, intentFlags: Int): Boolean =
        !restored && (intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0

    /**
     * The app's report (main thread): the song now ([song]: title, artist, ids; null when
     * something that is not a song took the player), whether the playback service holds it
     * ([live]) and whether it plays. Written and drawn only when something changed.
     */
    fun update(context: Context, song: MusicWidgetState?, live: Boolean, playing: Boolean) {
        val store = MusicWidgetStore(context.applicationContext)
        val old = store.read()
        if (song == null && !old.live && !old.playing) return
        val next = if (song != null) {
            song.copy(live = live, playing = live && playing)
        } else {
            // Not a song: the widget keeps the last song, no longer playing.
            old.copy(live = false, playing = false)
        }
        if (next.sameAs(old) && MusicWidgetRule.aliveHere(old, Process.myPid(), processStartedAt)) return
        store.write(next.copy(updatedAt = System.currentTimeMillis(), pid = Process.myPid()))
        refreshAsync(context)
    }

    /** The app's player is gone (the ViewModel cleared, the session closed): no longer live. */
    fun sessionEnded(context: Context) {
        val store = MusicWidgetStore(context.applicationContext)
        val old = store.read()
        if (!old.live && !old.playing) return
        store.write(old.copy(live = false, playing = false, updatedAt = System.currentTimeMillis(), pid = Process.myPid()), now = true)
        refreshAsync(context)
    }

    /**
     * Draws every placed widget again, off the main thread; [done] once drawn, with the song's
     * picture if it had to be loaded (at most [ART_WAIT_MS] later: a receiver keeps its process
     * that long).
     */
    fun refreshAsync(context: Context, done: () -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            try {
                val art = refreshNow(app)
                if (art != null) withTimeoutOrNull(ART_WAIT_MS) { art.join() }
            } finally {
                done()
            }
        }
    }

    /**
     * Draws every placed widget from the stored state (blocking; any thread). Reads the state
     * itself, so the last call always draws the latest. Loads the song's picture once when a
     * widget shows it, and draws again when it is there: that load, or null.
     */
    fun refreshNow(context: Context): Job? {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app) ?: return null
        val ids = try {
            manager.getAppWidgetIds(ComponentName(app, MusicWidgetProvider::class.java))
        } catch (_: Exception) {
            return null
        }
        if (ids == null || ids.isEmpty()) return null
        synchronized(lock) {
            val look = currentLook(app)
            val art = MusicWidgetArt.bitmapFor(look.artKey)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    manager.updateAppWidget(ids, MusicWidgetViews.build(app, look, art, null))
                } else {
                    for (id in ids) manager.updateAppWidget(id, MusicWidgetViews.build(app, look, art, manager.getAppWidgetOptions(id)))
                }
            } catch (_: Exception) {
                // The launcher went away meanwhile: drawn again at the next change.
            }
            if (art == null && look.artKey.isNotEmpty()) {
                coverContext = app
                SongCover.addListener(coverKept)
                return MusicWidgetArt.load(app, look.artKey)
            }
            return null
        }
    }

    @Volatile
    private var coverContext: Context? = null

    /**
     * A song's cover was kept ([SongCover], loaded for the widget or for the lock screen): drawn
     * again when it is the widget's song.
     */
    private val coverKept: (String) -> Unit = { videoId ->
        val app = coverContext
        if (app != null) {
            scope.launch {
                if (currentLook(app).artKey == videoId) refreshNow(app)
            }
        }
    }

    internal fun currentLook(context: Context): MusicWidgetRule.Look {
        val state = MusicWidgetStore(context).read()
        val alive = MusicWidgetRule.aliveHere(state, Process.myPid(), processStartedAt)
        return MusicWidgetRule.look(state, alive, BackgroundPlaybackService.isRunning, PlaybackCommands.hasListeners)
    }

    /**
     * A widget button (main thread, from [MusicWidgetButtons]); [done] once it is handled (a
     * redraw included). With the app's players there, the command goes through the playback
     * service as the notification's buttons do; Android may have stopped a paused song's service
     * in the background meanwhile, and a widget tap may start it again in the foreground
     * ([BackgroundPlaybackService.control]). Without the players (the widget was drawn before the
     * app was swiped away or killed), the widget is drawn as it is now (the last song, Play
     * opening the app), and Play also asks Android to open the app with that song (Android may
     * refuse to open it from here; the next tap on Play does).
     */
    fun onButton(context: Context, action: String, done: () -> Unit = {}) {
        val command = when (action) {
            ACTION_PLAY -> PlaybackCommand.PLAY
            ACTION_PAUSE -> PlaybackCommand.PAUSE
            ACTION_NEXT -> PlaybackCommand.NEXT
            ACTION_PREVIOUS -> PlaybackCommand.PREVIOUS
            else -> {
                done()
                return
            }
        }
        val app = context.applicationContext
        if (currentLook(app).live && PlaybackCommands.hasListeners) {
            val state = MusicWidgetStore(app).read()
            BackgroundPlaybackService.control(app, command, state.title, state.artist)
            done()
            return
        }
        val store = MusicWidgetStore(app)
        val old = store.read()
        store.write(old.copy(live = false, playing = false), now = true)
        refreshAsync(app, done)
        if (command == PlaybackCommand.PLAY && old.hasSong) {
            try {
                app.startActivity(
                    Intent(app, MainActivity::class.java)
                        .setAction(ACTION_PLAY_LAST)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            } catch (_: Exception) {
            }
        }
    }
}
