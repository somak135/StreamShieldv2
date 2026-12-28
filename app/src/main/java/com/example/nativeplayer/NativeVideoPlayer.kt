package com.example.nativeplayer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.data.NetworkKind
import com.example.data.VideoQuality
import com.example.download.NewPipeSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The native video player of the experiment's Stage 0 ([NativeVideoRule]): extracts a video's
 * streams with NewPipe Extractor (the pinned commit the downloads use), picks them
 * ([NativeFormats]) and plays them in its own ExoPlayer on a SurfaceView ([view]), which the
 * player page lays over the page's video area (the top 16:9; the whole page in PiP). Minimal
 * controls of its own: a tap shows play/pause and a seek bar with the time, hidden again after
 * [CONTROLS_HIDE_MS] while it plays.
 *
 * It reports nothing to the view model itself: BrowserController lays its playback fields over
 * the page's reports ([fields]), so the notification, lock screen, mini-player, history and PiP
 * work as for the page's player, and routes the app's play / pause / seek here while it is
 * active. When it cannot play (extraction failed, a live stream, no fitting streams, a player
 * error, or waiting for data over [NativeFallbackRule.STALL_MS] with the network up), it stops
 * and tells [host], which hands the video to the page's player at the same point.
 *
 * Main thread only.
 */
@OptIn(UnstableApi::class)
class NativeVideoPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val host: Host
) {
    /** What the player page does with the native player's events. */
    interface Host {
        /** Something a state report carries changed (playing, position, first frame, size...). */
        fun onNativeChanged()

        /** The native player gave up on [videoId] at [positionSec]: the page's player takes over. */
        fun onNativeFallback(videoId: String, positionSec: Int, cause: String)

        /** The video played to its end. */
        fun onNativeEnded(videoId: String)

        /** The first frame of [videoId] was drawn. */
        fun onNativeFirstFrame(videoId: String)

        /** Read when the streams are picked. */
        fun quality(): Triple<VideoQuality, VideoQuality, NetworkKind>

        /** The phone has a working network now (the stall watchdog). */
        fun online(): Boolean

        /** The playback speed set in the app, read live. */
        fun speed(): Float
    }

    /** The details NewPipe gave (used until the page's own report arrives). */
    data class Meta(val title: String, val channel: String, val channelId: String, val lengthSec: Int, val views: Long)

    /** The native player's part of a state report (laid over the page's by BrowserController). */
    data class Fields(
        val isPlaying: Boolean,
        val positionSec: Int,
        val durationSec: Int,
        val anchorMs: Long,
        val anchorAt: Long,
        val anchorRate: Float,
        val ended: Boolean,
        val frameShown: Boolean,
        val stallAt: Long,
        val width: Int,
        val height: Int,
        val userPaused: Boolean,
        /**
         * Asked to play and ready or buffering (a seek, data coming), though [isPlaying] may be
         * false that moment: the playback service's "playing" ([WebVideoState.playRequested]), so
         * a seek's buffering does not take it out of the foreground, as for downloads.
         */
        val playRequested: Boolean
    )

    private val handler = Handler(Looper.getMainLooper())
    private var playerOrNull: ExoPlayer? = null
    private var job: Job? = null
    /** Each start counts up; a late extraction result of an earlier start is dropped. */
    private var generation = 0

    /** The video the native player has (extracting or playing); null: not active. */
    var videoId: String? = null
        private set
    var meta: Meta? = null
        private set
    private var openedAt = 0L
    private var extractMs = -1L
    private var plan: NativePlan? = null
    private var frameShown = false
    private var everPlayed = false
    private var userPaused = false
    /** Asked to play before the streams were ready (false: a pause came first). */
    private var wantPlay = true
    /** Waiting for data since (ms since 1970; 0: not waiting). */
    private var waitingSince = 0L
    private var anchorMs = -1L
    private var anchorAt = 0L
    private var anchorRate = 0f
    private var endReported = false

    val active: Boolean get() = videoId != null

    // ---- the view ----

    /** The SurfaceView player and the controls, laid over the page's video area. */
    @SuppressLint("ClickableViewAccessibility")
    val view: NativeVideoFrame = NativeVideoFrame(context).apply {
        visibility = View.GONE
        setBackgroundColor(Color.BLACK)
    }

    private val playerView: PlayerView = PlayerView(context).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK)
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        // Taps go to the frame (controls); the drag layout above still takes pulls down.
        isClickable = false
        isFocusable = false
    }

    private val controls = NativeControls(context)

    init {
        view.addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.setOnClickListener { if (controls.visibility == View.VISIBLE) hideControls() else showControls() }
        view.contentDescription = "Video. Tap for controls"
        controls.playPause.setOnClickListener {
            if (playerOrNull?.isPlaying == true || (playerOrNull == null && wantPlay)) pause(user = true) else play()
            showControls()
        }
        controls.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) controls.setTime(progress * 1000L, durationMs())
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                handler.removeCallbacks(hideControlsRunnable)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                seekTo(bar.progress * 1000L)
                showControls()
            }
        })
    }

    private val hideControlsRunnable = Runnable { hideControls() }
    private val controlsTick = object : Runnable {
        override fun run() {
            if (controls.visibility != View.VISIBLE) return
            updateControls()
            handler.postDelayed(this, 500L)
        }
    }

    private fun showControls() {
        controls.visibility = View.VISIBLE
        updateControls()
        handler.removeCallbacks(controlsTick)
        handler.postDelayed(controlsTick, 500L)
        handler.removeCallbacks(hideControlsRunnable)
        if (playerOrNull?.isPlaying == true) handler.postDelayed(hideControlsRunnable, CONTROLS_HIDE_MS)
    }

    private fun hideControls() {
        controls.visibility = View.GONE
        handler.removeCallbacks(controlsTick)
        handler.removeCallbacks(hideControlsRunnable)
    }

    private fun updateControls() {
        val p = playerOrNull
        val playing = p?.isPlaying == true || (p?.playWhenReady == true && p.playbackState == Player.STATE_BUFFERING)
        controls.setPlaying(playing)
        val duration = durationMs()
        val position = p?.currentPosition ?: 0L
        controls.seekBar.max = (duration / 1000L).toInt().coerceAtLeast(0)
        if (!controls.seekBar.isPressed) controls.seekBar.progress = (position / 1000L).toInt()
        controls.setTime(position, duration)
    }

    private fun durationMs(): Long {
        val d = playerOrNull?.duration ?: C.TIME_UNSET
        return if (d != C.TIME_UNSET && d > 0) d else (meta?.lengthSec ?: 0) * 1000L
    }

    // ---- the player ----

    private fun player(): ExoPlayer = playerOrNull ?: ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true
        )
        .setHandleAudioBecomingNoisy(true)
        // Keeps the CPU and Wi-Fi awake while it plays with the screen off.
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setLoadControl(
            DefaultLoadControl.Builder()
                // Less read ahead than Media3's 50 s: a video closed early wastes less data.
                .setBufferDurationsMs(20_000, 40_000, 1_000, 2_000)
                .build()
        )
        .build()
        .also { p ->
            playerOrNull = p
            playerView.player = p
            p.addListener(listener)
        }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*ANCHOR_EVENTS)) takeAnchor()
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) || events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
                val waiting = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
                if (waiting && waitingSince == 0L) waitingSince = System.currentTimeMillis()
                if (!waiting) waitingSince = 0L
            }
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) everPlayed = true
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED && !endReported) {
                endReported = true
                videoId?.let { id -> handler.post { if (videoId == id) host.onNativeEnded(id) } }
            }
            if (controls.visibility == View.VISIBLE) updateControls()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && controls.visibility == View.VISIBLE) showControls()
            host.onNativeChanged()
        }

        override fun onRenderedFirstFrame() {
            val id = videoId ?: return
            if (frameShown) return
            frameShown = true
            val frameMs = SystemClock.elapsedRealtime() - openedAt
            val line = "${plan?.label ?: "?"} · streams ${seconds(extractMs)} · first frame ${seconds(frameMs)}"
            Log.i(TAG, "Native video: $id first frame, $line")
            NativeVideoStats.played(line)
            host.onNativeFirstFrame(id)
            host.onNativeChanged()
        }

        override fun onPlayerError(error: PlaybackException) {
            val id = videoId ?: return
            fallBack(id, errorCause(error))
        }
    }

    private fun takeAnchor() {
        val p = playerOrNull ?: return
        val ms = p.currentPosition.coerceAtLeast(0L)
        val at = System.currentTimeMillis()
        val rate = if (p.isPlaying) p.playbackParameters.speed else 0f
        if (anchorMs >= 0 && rate == anchorRate && abs(anchorMs + ((at - anchorAt) * anchorRate).toLong() - ms) <= 50L) return
        anchorMs = ms
        anchorAt = at
        anchorRate = rate
    }

    /** Position reports while it plays (the page's own come in 10 s steps; this does the same). */
    private val tick = object : Runnable {
        override fun run() {
            val p = playerOrNull ?: return
            val id = videoId ?: return
            if (NativeFallbackRule.stalled(waitingSince, System.currentTimeMillis(), host.online())) {
                fallBack(id, if (everPlayed) "stall" else "slow start")
                return
            }
            host.onNativeChanged()
            if (p.playWhenReady || p.playbackState == Player.STATE_BUFFERING) handler.postDelayed(this, 1_000L)
            else handler.postDelayed(this, 5_000L)
        }
    }

    /**
     * Plays [id] natively from [startMs]: the streams are extracted now (the page loads meanwhile,
     * without them; the page's player takes over if they do not come within [EXTRACT_TIMEOUT_MS]).
     */
    fun start(id: String, startMs: Long) {
        stop()
        val gen = ++generation
        videoId = id
        openedAt = SystemClock.elapsedRealtime()
        wantPlay = true
        view.visibility = View.VISIBLE
        hideControls()
        job = scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            // Not waited for forever: the page shows no picture meanwhile. (Outside this scope:
            // NewPipe's blocking calls do not stop for a cancel, and the wait must.)
            val extraction = CoroutineScope(Dispatchers.IO).async {
                runCatching {
                    val info = NewPipeSupport.streamInfo(id)
                    val live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
                    val meta = Meta(
                        info.name.orEmpty(), info.uploaderName.orEmpty(), NewPipeSupport.channelIdFromUrl(info.uploaderUrl),
                        info.duration.toInt().coerceAtLeast(0), info.viewCount.coerceAtLeast(0L)
                    )
                    Triple(live, meta, NewPipeSupport.videoCandidates(info) to NewPipeSupport.audioCandidates(info))
                }
            }
            val result = withTimeoutOrNull(EXTRACT_TIMEOUT_MS) { extraction.await() }
            if (gen != generation || videoId != id) return@launch
            extractMs = SystemClock.elapsedRealtime() - t0
            if (result == null) {
                Log.i(TAG, "Native video: $id extraction took over ${seconds(EXTRACT_TIMEOUT_MS)}")
                fallBack(id, "slow extraction")
                return@launch
            }
            val (live, m, streams) = result.getOrElse { e ->
                val cause = NativeFallbackRule.extractionCause(e.javaClass.simpleName)
                Log.i(TAG, "Native video: $id extraction failed after ${seconds(extractMs)} (${e.javaClass.simpleName})")
                fallBack(id, cause)
                return@launch
            }
            meta = m
            if (live) {
                fallBack(id, "live")
                return@launch
            }
            val (wifi, mobile, kind) = host.quality()
            val target = NativeFormats.targetHeight(wifi, mobile, kind)
            when (val choice = NativeFormats.choose(streams.first, streams.second, target, hardwareDecoders(context))) {
                is NativeFormats.FormatChoice.None -> fallBack(id, choice.reason)
                is NativeFormats.FormatChoice.Plan -> {
                    plan = choice.plan
                    Log.i(TAG, "Native video: $id streams in ${seconds(extractMs)}, ${choice.plan.label} (asked ${target}p)")
                    prepare(choice.plan, startMs)
                }
            }
        }
    }

    private fun prepare(plan: NativePlan, startMs: Long) {
        val p = player()
        val factory = ProgressiveMediaSource.Factory(ChunkedStreamDataSource.Factory(streamClient))
        val source = MergingMediaSource(
            /* adjustPeriodTimeOffsets = */ true,
            /* clipDurations = */ true,
            factory.createMediaSource(MediaItem.fromUri(plan.video.url)),
            factory.createMediaSource(MediaItem.fromUri(plan.audio.url))
        )
        p.setPlaybackSpeed(host.speed())
        p.setMediaSource(source, startMs.coerceAtLeast(0L))
        p.prepare()
        p.playWhenReady = wantPlay
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1_000L)
        host.onNativeChanged()
    }

    private fun fallBack(id: String, cause: String) {
        if (videoId != id) return
        val position = ((playerOrNull?.currentPosition ?: 0L) / 1000L).toInt()
        val line = "fell back: $cause" + (plan?.let { " (${it.label})" } ?: "") + " after ${seconds(SystemClock.elapsedRealtime() - openedAt)}"
        Log.i(TAG, "Native video: $id $line, at ${position}s")
        NativeVideoStats.fellBack(cause, line)
        stop()
        host.onNativeFallback(id, position, cause)
    }

    /** Lets the video go (the page's player or another video takes over). */
    fun stop() {
        generation++
        job?.cancel()
        job = null
        handler.removeCallbacks(tick)
        hideControls()
        playerOrNull?.let { p ->
            p.stop()
            p.clearMediaItems()
        }
        videoId = null
        meta = null
        plan = null
        extractMs = -1L
        frameShown = false
        everPlayed = false
        userPaused = false
        waitingSince = 0L
        anchorMs = -1L
        anchorAt = 0L
        anchorRate = 0f
        endReported = false
        view.visibility = View.GONE
    }

    fun play() {
        if (!active) return
        userPaused = false
        wantPlay = true
        val p = playerOrNull ?: return
        if (p.playbackState == Player.STATE_ENDED) {
            endReported = false
            p.seekTo(0L)
        }
        p.play()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1_000L)
    }

    /** [user]: the user's own pause (it stays paused; the page's reports say so). */
    fun pause(user: Boolean = true) {
        if (!active) return
        if (user) userPaused = true
        wantPlay = false
        playerOrNull?.pause()
    }

    fun toggle() {
        val p = playerOrNull
        if (p?.isPlaying == true || (p == null && wantPlay)) pause() else play()
    }

    fun seekTo(ms: Long) {
        val p = playerOrNull ?: return
        if (!active) return
        endReported = false
        p.seekTo(ms.coerceAtLeast(0L))
    }

    /** "Previous": back to the start past its first seconds; false: the page's own previous. */
    fun restartIfPlayedOn(): Boolean {
        val p = playerOrNull ?: return false
        if (!active || p.currentPosition <= 5_000L) return false
        seekTo(0L)
        return true
    }

    fun setSpeed(speed: Float) {
        playerOrNull?.setPlaybackSpeed(speed)
    }

    /** The whole page area (picture-in-picture) or the page's video area (the top 16:9). */
    fun setFill(fill: Boolean) {
        if (view.fill == fill) return
        view.fill = fill
        view.requestLayout()
        if (fill) hideControls()
    }

    fun fields(): Fields {
        val p = playerOrNull
        val ready = p != null && p.playbackState != Player.STATE_IDLE
        val duration = durationMs()
        val ended = p?.playbackState == Player.STATE_ENDED
        val position = p?.currentPosition ?: 0L
        val playing = p?.isPlaying == true
        val size = p?.videoSize
        return Fields(
            isPlaying = playing,
            // As the page reports: exact while paused, in 10 s steps while playing.
            positionSec = if (playing) (position / 10_000L * 10L).toInt() else (position / 1000L).toInt(),
            durationSec = (duration / 1000L).toInt(),
            anchorMs = if (ready) anchorMs else -1L,
            anchorAt = anchorAt,
            anchorRate = anchorRate,
            ended = ended,
            frameShown = frameShown,
            stallAt = waitingSince,
            width = size?.width ?: 0,
            height = size?.height ?: 0,
            userPaused = userPaused,
            playRequested = p != null && com.example.offline.meansToPlay(p.playWhenReady, p.playbackState)
        )
    }

    fun release() {
        stop()
        playerView.player = null
        playerOrNull?.release()
        playerOrNull = null
    }

    companion object {
        private const val TAG = "StreamShield"

        /** The extraction gives up after this long (ms): the page's player takes over. */
        const val EXTRACT_TIMEOUT_MS = 12_000L

        /** The controls hide this long after the last touch while the video plays (ms). */
        const val CONTROLS_HIDE_MS = 3_000L

        /** Stream requests: NewPipe's client (its data counted in Diagnostics), shorter read waits. */
        val streamClient by lazy {
            NewPipeSupport.http.newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
        }

        @Volatile
        private var hw: HwDecoders? = null

        /** Which of VP9 and AV1 the phone decodes in hardware (read once). */
        fun hardwareDecoders(context: Context): HwDecoders {
            hw?.let { return it }
            val found = try {
                val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder && isHardware(it) }
                fun has(type: String) = infos.any { info -> info.supportedTypes.any { it.equals(type, ignoreCase = true) } }
                HwDecoders(vp9 = has("video/x-vnd.on2.vp9"), av1 = has("video/av01"))
            } catch (_: Exception) {
                HwDecoders(vp9 = false, av1 = false)
            }
            hw = found
            return found
        }

        private fun isHardware(info: android.media.MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated && !info.isSoftwareOnly
            val name = info.name.lowercase()
            return !name.startsWith("omx.google.") && !name.startsWith("c2.android.") && !name.contains(".sw.")
        }

        private fun errorCause(error: PlaybackException): String {
            var cause: Throwable? = error.cause
            while (cause != null) {
                if (cause is HttpDataSource.InvalidResponseCodeException) {
                    return NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.HTTP, cause.responseCode)
                }
                cause = cause.cause
            }
            val kind = when (error.errorCode) {
                in 4000..4999 -> NativeFallbackRule.ErrorKind.DECODER
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> NativeFallbackRule.ErrorKind.HTTP
                in 2000..2999 -> NativeFallbackRule.ErrorKind.NETWORK
                in 3000..3999 -> NativeFallbackRule.ErrorKind.SOURCE
                else -> NativeFallbackRule.ErrorKind.OTHER
            }
            return NativeFallbackRule.errorCause(kind)
        }

        private fun seconds(ms: Long): String =
            if (ms < 0) "?" else String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

        private val ANCHOR_EVENTS = intArrayOf(
            Player.EVENT_POSITION_DISCONTINUITY,
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            Player.EVENT_TIMELINE_CHANGED
        )
    }
}

/**
 * The native player's place on the player page: the top 16:9 of the page area (where the page's
 * own video sits, shield.js WATCH_TOP_CSS), at most the page's height (sideways), or the whole
 * page area in picture-in-picture ([fill]).
 */
class NativeVideoFrame(context: Context) : FrameLayout(context) {
    var fill = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        val h = if (fill || maxH == 0) maxH else minOf(maxH, w * 9 / 16)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        )
    }
}

/**
 * The native player's minimal controls (Stage 0): play/pause in the middle, the time and a seek
 * bar along the bottom (inside the strip the pull-down leaves to the seek bar,
 * PlayerDragLayout), on a light shade. Plain views, white on the video.
 */
class NativeControls(context: Context) : FrameLayout(context) {
    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    val playPause = ImageButton(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x66000000)
        }
        setColorFilter(Color.WHITE)
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        val pad = dp(12f)
        setPadding(pad, pad, pad, pad)
    }

    private val time = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
        setShadowLayer(2f, 0f, 0f, Color.BLACK)
    }

    val seekBar = SeekBar(context).apply {
        contentDescription = "Seek"
        progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
    }

    init {
        visibility = View.GONE
        setBackgroundColor(0x40000000)
        addView(playPause, LayoutParams(dp(64f), dp(64f), Gravity.CENTER))
        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), 0, dp(4f), 0)
            addView(time, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(seekBar, LinearLayout.LayoutParams(0, dp(24f), 1f))
        }
        addView(bottom, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24f), Gravity.BOTTOM))
        setPlaying(false)
    }

    fun setPlaying(playing: Boolean) {
        playPause.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        playPause.contentDescription = if (playing) "Pause" else "Play"
    }

    fun setTime(positionMs: Long, durationMs: Long) {
        time.text = "${clock(positionMs)} / ${clock(durationMs)}"
    }

    private fun clock(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
        else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }
}
