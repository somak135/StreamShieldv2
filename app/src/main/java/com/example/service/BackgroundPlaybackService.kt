package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

/**
 * Keeps the process alive while YouTube plays in the background and provides media controls
 * (notification, lock screen, headset) through a MediaSession.
 *
 * Playback itself happens in the WebView; this service only mirrors its state. Control actions are
 * forwarded to the page through [PlaybackCommands].
 */
class BackgroundPlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var mediaSession: MediaSessionCompat
    private var title = ""
    private var artist = ""
    private var durationSec = 0
    private var playing = false
    private var isForeground = false
    /**
     * startForeground() is still owed: the service was started with startForegroundService()
     * ([EXTRA_FOREGROUND], which every such start carries) while not in the foreground, and has
     * not called it yet. Android stops an app that never does (Android 9-11 crash it). A service
     * started with startService() owes nothing: called from the background, Android only refuses.
     */
    private var foregroundOwed = false
    /** [leaveForeground] is waiting: later paused updates do not put it off (the pause began then). */
    private var leavePending = false
    /** The notification last shown (the paused one is shown again when the service leaves the foreground). */
    private var lastNotification: Notification? = null
    /** The seek bar's position; Android moves it by itself from there (see [SessionPosition]). */
    private var position = SessionPosition.unknown()
    /** The last speed seen moving: the notification's Play moves the bar at it until the player confirms. */
    private var lastRate = 1f
    /**
     * The song's cover to show ([SongCover], [CoverRule]); null for a video or nothing (no picture,
     * as before). The lock screen's media player and the notification take their picture and
     * colours from it (Android 12+).
     */
    private var coverRequest: CoverRule.Request? = null
    /** What the session's metadata was last set from: unchanged metadata is not sent again. */
    private var metadataKey = ""
    /** The metadata last given to the session (tests read it: Robolectric's session keeps none). */
    internal var lastMetadata: MediaMetadataCompat? = null
        private set
    /** Shut down: a cover arriving now must not bring the notification back. */
    private var stopped = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val coverArrived: (String) -> Unit = { videoId ->
        mainHandler.post {
            if (!stopped && coverRequest?.videoId == videoId) render()
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        mediaSession = MediaSessionCompat(this, "StreamShield").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = handleControl(PlaybackCommand.PLAY)
                override fun onPause() = handleControl(PlaybackCommand.PAUSE)
                override fun onStop() = handleControl(PlaybackCommand.STOP)
                override fun onSkipToNext() = handleControl(PlaybackCommand.NEXT)
                override fun onSkipToPrevious() = handleControl(PlaybackCommand.PREVIOUS)
                override fun onSeekTo(pos: Long) = seekFromNotification(pos)
            })
            setSessionActivity(openAppIntent())
            isActive = true
        }
        SongCover.addListener(coverArrived)
        // The music widget's buttons reach the player through this service: drawn live again.
        com.example.widget.MusicWidget.refreshAsync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Already in the foreground, Android asks for nothing more (it takes the call as made).
        if (intent?.getBooleanExtra(EXTRA_FOREGROUND, false) == true && !isForeground) foregroundOwed = true
        when (intent?.action) {
            ACTION_UPDATE -> {
                stopped = false
                coverRequest = coverRequestOf(intent)
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
                durationSec = intent.getIntExtra(EXTRA_DURATION, 0)
                playing = intent.getBooleanExtra(EXTRA_PLAYING, false)
                position = SessionPosition(
                    intent.getLongExtra(EXTRA_POSITION, SessionPosition.UNKNOWN_MS),
                    intent.getFloatExtra(EXTRA_SPEED, 0f),
                    intent.getLongExtra(EXTRA_UPDATE_TIME, SystemClock.elapsedRealtime())
                )
                if (position.speed > 0f) lastRate = position.speed
                render()
            }
            ACTION_PLAY, ACTION_PAUSE, ACTION_STOP, ACTION_NEXT, ACTION_PREVIOUS -> {
                if (intent.action != ACTION_STOP) stopped = false
                // The music widget started the service again (Android had stopped it while the
                // song was paused in the background): the song's name until the app's update.
                if (title.isBlank()) {
                    title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                    artist = intent.getStringExtra(EXTRA_ARTIST).orEmpty()
                }
                handleControl(
                    when (intent.action) {
                        ACTION_PLAY -> PlaybackCommand.PLAY
                        ACTION_PAUSE -> PlaybackCommand.PAUSE
                        ACTION_STOP -> PlaybackCommand.STOP
                        ACTION_NEXT -> PlaybackCommand.NEXT
                        else -> PlaybackCommand.PREVIOUS
                    }
                )
                // Started with startForegroundService(): startForeground() must follow even when
                // the command itself drew nothing (next, previous); render() does it.
                if (intent.getBooleanExtra(EXTRA_FOREGROUND, false) && !isForeground && intent.action != ACTION_STOP) render()
            }
            ACTION_SHUTDOWN -> {
                // May arrive right after startForegroundService(): honour that contract first.
                // Not only when owed ([foregroundOwed] knows the starts delivered so far): an
                // update sent with startForegroundService() after this shutdown but before it was
                // delivered is owed too, and stopping first makes Android crash the app. Out of
                // the foreground and hidden, Android only refuses the call (caught), and the
                // notification goes with the service.
                if (!isForeground) startForegroundSafely(buildNotification())
                shutdown()
            }
            else -> {
                // Restarted by the system with no state (the WebView is gone): nothing to control.
                startForegroundSafely(buildNotification())
                shutdown()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleControl(command: PlaybackCommand) {
        PlaybackCommands.send(command)
        when (command) {
            // Reflect the change immediately; the page confirms it a moment later via ACTION_UPDATE.
            // Going foreground here also happens inside the notification/media-button allowance,
            // which is what lets playback resume from the background on Android 12+.
            // The seek bar stops or moves on from where it is now, until the player's own report.
            PlaybackCommand.PLAY -> { playing = true; moveBar(); render() }
            PlaybackCommand.PAUSE -> { playing = false; moveBar(); render() }
            PlaybackCommand.TOGGLE -> { playing = !playing; moveBar(); render() }
            PlaybackCommand.STOP -> shutdown()
            // The page reports the new track a moment later via ACTION_UPDATE.
            PlaybackCommand.NEXT, PlaybackCommand.PREVIOUS -> Unit
        }
    }

    private fun moveBar() {
        val now = SystemClock.elapsedRealtime()
        position = if (playing) position.moving(now, lastRate) else position.frozen(now)
    }

    /**
     * The notification's seek bar was dragged: the playing player seeks ([PlaybackCommands.seeks]),
     * and the bar shows the new place at once; the player's report re-anchors it a moment later.
     */
    private fun seekFromNotification(ms: Long) {
        if (!position.known || durationSec <= 0) return
        val to = ms.coerceIn(0L, durationSec * 1000L)
        PlaybackCommands.seekTo(to)
        position = position.seekedTo(to, SystemClock.elapsedRealtime())
        render()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away destroys the activity and its WebView, so playback is over; the
        // up-next cache goes with it (as agreed: it lives only while the app is open).
        shutdown()
        com.example.offline.UpNextCache.clearDir(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        stopped = true
        SongCover.removeListener(coverArrived)
        mainHandler.removeCallbacksAndMessages(null)
        releaseWakeLock()
        mediaSession.isActive = false
        mediaSession.release()
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        // The widget's buttons no longer reach a player: its Play opens the app instead. Drawn
        // at once: after a swipe from Recents the process may end soon.
        try {
            com.example.widget.MusicWidget.refreshNow(this)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun shutdown() {
        // Started with startForegroundService() a moment ago (an update, a control): the call is
        // owed even when the service stops at once (Android 9-11 crash the app otherwise).
        if (foregroundOwed) startForegroundSafely(buildNotification())
        stopped = true
        mainHandler.removeCallbacks(leaveForeground)
        leavePending = false
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        isForeground = false
        stopSelf()
    }

    /**
     * The song's cover once loaded, else null. Asked for at every render: [SongCover.load] does
     * nothing when the kept or tried cover is at least as good, and starts a better source (the
     * page's artwork arriving after the thumbnail, the widget's or a download's cover kept first);
     * its listener renders again when that cover is kept.
     */
    private fun currentCover(): Bitmap? {
        val request = coverRequest ?: return null
        SongCover.load(this, request)
        return SongCover.sessionBitmapFor(request.videoId)
    }

    private fun render() {
        val cover = currentCover()
        // Sent only when it changed: the cover goes through Binder with it (up to 512 KB), and
        // play, pause and seeks re-render.
        val key = "$title|$artist|$durationSec|${cover?.let { System.identityHashCode(it) } ?: 0}"
        if (key != metadataKey) {
            metadataKey = key
            val metadata = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title.ifBlank { "YouTube" })
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .apply {
                    if (durationSec > 0) putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationSec * 1000L)
                    if (cover != null) {
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cover)
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
                    }
                }
                .build()
            lastMetadata = metadata
            mediaSession.setMetadata(metadata)
        }
        // The real position, its moment and speed: Android moves the seek bar from there. Sent as
        // "unknown" at speed 1, Android counted from -1 at the last update and showed the time
        // since then: "unknown" (live streams, a video not loaded yet) is sent at speed 0 and
        // cannot be sought.
        val shown = position.forSession(playing, durationSec)
        val seekable = shown.known
        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        (if (seekable) PlaybackStateCompat.ACTION_SEEK_TO else 0L)
                )
                .apply {
                    if (seekable) {
                        setState(state, shown.positionMs, shown.speed, shown.updateTime)
                    } else {
                        setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
                    }
                }
                .build()
        )

        val notification = buildNotification(cover)
        lastNotification = notification
        if (playing) {
            mainHandler.removeCallbacks(leaveForeground)
            leavePending = false
            startForegroundSafely(notification)
            acquireWakeLock()
        } else {
            // A service started with startForegroundService() must call startForeground() once,
            // even if the video was paused in the meantime. Only then: called again from the
            // background after a pause, Android only refuses it (a "Disallowed" log line each time).
            if (foregroundOwed) startForegroundSafely(notification)
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
            releaseWakeLock()
            // Paused: let the system reclaim the app if it needs to, but keep the controls around.
            // Not at once: from the background Android 12+ never lets the service back into the
            // foreground, and a "paused" that lasts a moment (a seek, the switch between the page
            // and the app's player) then left the app muted (Android 17) and without network.
            // Counted from the pause's first update: later paused ones (a title, a cover, the page
            // loading the next song) must not keep a paused service in the foreground for good.
            if (isForeground && !leavePending) {
                leavePending = true
                mainHandler.postDelayed(leaveForeground, LEAVE_FOREGROUND_AFTER_MS)
            }
        }
    }

    /** Still paused [LEAVE_FOREGROUND_AFTER_MS] after the pause: out of the foreground, the controls kept. */
    private val leaveForeground = Runnable {
        leavePending = false
        if (stopped || playing || !isForeground) return@Runnable
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        isForeground = false
        // Detached, the notification stays; shown again so it is the paused one whatever the
        // system did with the foreground one.
        lastNotification?.let { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, it) }
    }

    private fun startForegroundSafely(notification: Notification) {
        foregroundOwed = false
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else {
                    0
                }
            )
            isForeground = true
        } catch (_: Exception) {
            // Not allowed from the background on Android 12+; the notification is still shown.
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        try {
            val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreamShield::BackgroundPlayback")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it }
            lock.acquire(3 * 60 * 60 * 1000L)
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_bg_playback_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_bg_playback_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this, 100, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BackgroundPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(cover: Bitmap? = null): Notification {
        val playPause = if (playing) {
            NotificationCompat.Action(android.R.drawable.ic_media_pause, "Pause", serviceIntent(ACTION_PAUSE, 102))
        } else {
            NotificationCompat.Action(android.R.drawable.ic_media_play, "Play", serviceIntent(ACTION_PLAY, 103))
        }
        val stop = NotificationCompat.Action(
            android.R.drawable.ic_menu_close_clear_cancel, "Stop", serviceIntent(ACTION_STOP, 101)
        )
        val previous = NotificationCompat.Action(
            android.R.drawable.ic_media_previous, "Previous", serviceIntent(ACTION_PREVIOUS, 105)
        )
        val next = NotificationCompat.Action(
            android.R.drawable.ic_media_next, "Next", serviceIntent(ACTION_NEXT, 106)
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.ifBlank { "YouTube" })
            .setContentText(artist)
            .apply { if (cover != null) setLargeIcon(cover) }
            .setContentIntent(openAppIntent())
            .setDeleteIntent(serviceIntent(ACTION_STOP, 104))
            .setOngoing(playing)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(previous)
            .addAction(playPause)
            .addAction(next)
            .addAction(stop)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "streamshield_bg_playback_channel"
        const val NOTIFICATION_ID = 4088
        /**
         * A pause leaves the foreground only after this long ([leaveForeground]): a "paused" that
         * lasts a moment must not cost the foreground, which the app cannot get back while hidden.
         */
        internal const val LEAVE_FOREGROUND_AFTER_MS = 3_000L
        internal const val ACTION_UPDATE = "com.example.action.BG_UPDATE"
        private const val ACTION_PLAY = "com.example.action.BG_PLAY"
        private const val ACTION_PAUSE = "com.example.action.BG_PAUSE"
        private const val ACTION_STOP = "com.example.action.BG_STOP"
        private const val ACTION_NEXT = "com.example.action.BG_NEXT"
        private const val ACTION_PREVIOUS = "com.example.action.BG_PREVIOUS"
        private const val ACTION_SHUTDOWN = "com.example.action.BG_SHUTDOWN"
        internal const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_ARTIST = "extra_artist"
        private const val EXTRA_DURATION = "extra_duration"
        internal const val EXTRA_PLAYING = "extra_playing"
        /** The seek bar ([SessionPosition]): position ms, speed, and the elapsedRealtime it was at. */
        internal const val EXTRA_POSITION = "extra_position"
        internal const val EXTRA_SPEED = "extra_speed"
        internal const val EXTRA_UPDATE_TIME = "extra_update_time"
        /** Sent with startForegroundService() (a control, or the update that starts the service): startForeground() is owed. */
        internal const val EXTRA_FOREGROUND = "extra_foreground"
        /** The song whose cover is shown ("" for a video), the page's artwork and the download's picture. */
        internal const val EXTRA_COVER_ID = "extra_cover_id"
        internal const val EXTRA_COVER_ART = "extra_cover_art"
        internal const val EXTRA_COVER_FILE = "extra_cover_file"

        private fun coverRequestOf(intent: Intent): CoverRule.Request? = CoverRule.request(
            intent.getStringExtra(EXTRA_COVER_ID).orEmpty(),
            intent.getStringExtra(EXTRA_COVER_ART).orEmpty(),
            intent.getStringExtra(EXTRA_COVER_FILE)
        )

        /** The service runs in this process (the music widget's buttons reach the player only then). */
        @Volatile
        var isRunning = false
            internal set

        /**
         * A control from the music widget, handled as the notification's buttons are. When the
         * service is not running ([isRunning]: Android stops it about a minute after a paused
         * song went to the background), Play, Next and Previous start it again as a foreground
         * service, with the song's [title] and [artist] until the app updates it: a tap on a
         * widget lets an app start one from the background (Android 12+). Falls back to the
         * players directly if Android refuses.
         */
        fun control(context: Context, command: PlaybackCommand, title: String = "", artist: String = "") {
            val action = when (command) {
                PlaybackCommand.PLAY -> ACTION_PLAY
                PlaybackCommand.PAUSE -> ACTION_PAUSE
                PlaybackCommand.NEXT -> ACTION_NEXT
                PlaybackCommand.PREVIOUS -> ACTION_PREVIOUS
                PlaybackCommand.STOP -> ACTION_STOP
                PlaybackCommand.TOGGLE -> null
            }
            try {
                if (action == null) throw IllegalArgumentException()
                val intent = Intent(context, BackgroundPlaybackService::class.java).setAction(action)
                val restart = !isRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    (command == PlaybackCommand.PLAY || command == PlaybackCommand.NEXT || command == PlaybackCommand.PREVIOUS)
                if (restart) {
                    intent.putExtra(EXTRA_FOREGROUND, true).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_ARTIST, artist)
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                PlaybackCommands.send(command)
            }
        }

        /**
         * Mirrors the page's playback state, with the seek bar's [position]. [alreadyRunning]
         * (the app's session is on and the service runs: [isRunning]) selects startService over
         * startForegroundService, which Android 12+ refuses from the background.
         */
        fun update(
            context: Context,
            title: String,
            artist: String,
            durationSec: Int,
            playing: Boolean,
            position: SessionPosition,
            alreadyRunning: Boolean,
            cover: CoverRule.Spec = CoverRule.Spec.NONE
        ) {
            val intent = Intent(context, BackgroundPlaybackService::class.java)
                .setAction(ACTION_UPDATE)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_ARTIST, artist)
                .putExtra(EXTRA_DURATION, durationSec)
                .putExtra(EXTRA_PLAYING, playing)
                .putExtra(EXTRA_POSITION, position.positionMs)
                .putExtra(EXTRA_SPEED, position.speed)
                .putExtra(EXTRA_UPDATE_TIME, position.updateTime)
                .putExtra(EXTRA_COVER_ID, cover.videoId)
                .putExtra(EXTRA_COVER_ART, cover.pageArt)
                .putExtra(EXTRA_COVER_FILE, cover.savedFile)
            try {
                if (!alreadyRunning && playing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent.putExtra(EXTRA_FOREGROUND, true))
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        /**
         * Removes the controls without touching playback. Goes through onStartCommand rather than
         * stopService() so a service just started with startForegroundService() can still call
         * startForeground() first (otherwise Android 9-11 crash the app).
         */
        fun stop(context: Context) {
            val intent = Intent(context, BackgroundPlaybackService::class.java).setAction(ACTION_SHUTDOWN)
            try {
                context.startService(intent)
            } catch (_: Exception) {
                // Not allowed from the background: the service is not foreground, so stopping is safe.
                try {
                    context.stopService(Intent(context, BackgroundPlaybackService::class.java))
                } catch (_: Exception) {
                }
            }
        }
    }
}
