package com.example.nativeplayer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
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
 * controls of its own: a tap shows play/pause, a seek bar with the time and the CC button (when
 * the video has captions), hidden again after [CONTROLS_HIDE_MS] while it plays, and whenever
 * they cannot be seen ([setControlsSeen]). A double tap on the left or right third goes back or
 * forward 10 s ([NativeTapSeek]); YouTube's captions show from the video's own caption track
 * ([NativeCaptionRule], [NativeCaptionSource]) when YouTube's CC choice or Android's caption
 * setting says so, styled by Android's caption settings.
 *
 * It reports nothing to the view model itself: BrowserController lays its playback fields over
 * the page's reports ([fields]), so the notification, lock screen, mini-player, history and PiP
 * work as for the page's player, and routes the app's play / pause / seek here while it is
 * active. When it cannot play (extraction failed, a live stream, no fitting streams, a player
 * error, or waiting for data over [NativeFallbackRule.STALL_MS] with the network up), it stops
 * and tells [host], which hands the video to the page's player at the same point, playing only if
 * playing was wanted (a paused video stays paused there). A network error (or an extraction that
 * failed offline) is not such a case: the video stays and waits for the network, or tries again a
 * few times while online ([NativeNetworkRule]); a page with no network could not play it either.
 * A video paused (or closed) while it waits is neither fetched again nor handed over when the
 * network is back: the user's play tries then.
 *
 * It reports "playing" as the page does (asked to play, playing or waiting for data:
 * [NativePlaybackRule]); toggles go by the wanted state. While the app is out of sight (not PiP)
 * the video track is off ([setPictureWanted]), and SponsorBlock's Skip-mode parts are jumped over
 * ([setSponsorSkips]); a time asked for before the streams came is kept for the start.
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

        /**
         * The native player gave up on [videoId] at [positionSec]: the page's player takes over,
         * playing only if [play] (playing was wanted: a paused or closed video stays paused there).
         * [switchAtMs] >= 0: the page's player prepared the video already ([onNativePrepare]): it
         * plays on from there (to the millisecond) without loading anything again.
         */
        fun onNativeFallback(videoId: String, positionSec: Int, cause: String, play: Boolean, switchAtMs: Long = -1L)

        /**
         * Make-before-break ([NativeSwitchRule]): [videoId] breaks for [cause] with media left to
         * play, so the native player plays on while the page's player loads it paused and muted a
         * little ahead. True when the page was asked (the host then decides the switch and calls
         * [switchOut], or [abandonPrepare] / [cancelPrepare]); false: today's hand-over at once.
         */
        fun onNativePrepare(videoId: String, cause: String): Boolean = false

        /**
         * While the page prepares: the switch should happen now ([why]: the user paused, played
         * or sought; the native buffer ran out; a stall).
         */
        fun onNativeSwitchNow(videoId: String, why: String) {}

        /** The video played to its end. */
        fun onNativeEnded(videoId: String)

        /** The first frame of [videoId] was drawn. */
        fun onNativeFirstFrame(videoId: String)

        /** Read when the streams are picked. */
        fun quality(): Triple<VideoQuality, VideoQuality, NetworkKind>

        /** The phone has a working network now (the stall watchdog, the wait for the network). */
        fun online(): Boolean

        /** How long the network has been up (ms; 0 while offline): the stall watchdog counts from then. */
        fun onlineForMs(): Long

        /** The playback speed set in the app, read live. */
        fun speed(): Float

        /** Captions show when a video opens (YouTube's CC choice or Android's caption setting; read at each open). */
        fun captionsWanted(): Boolean

        /** The native CC button turned captions [on]: saved as YouTube's own choice. */
        fun onCaptionsChosen(on: Boolean)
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
    /** The open's stream addresses and their renewal (set when the streams are prepared). */
    private var addresses: NativeStreamAddresses? = null
    private var frameShown = false
    private var everPlayed = false
    private var userPaused = false
    /**
     * Playing is wanted (kept in step with ExoPlayer's playWhenReady once it has the video, and
     * before that the open's or the user's last word): toggles decide by it ([NativePlaybackRule]).
     */
    private var wantPlay = true
    /** Where to start once the streams are ready (the open's time, or a seek asked for meanwhile; ms). */
    private var pendingStartMs = 0L
    /** The picture is wanted (the app is seen, or in PiP); off, the video track is disabled. */
    private var pictureWanted = true
    /** SponsorBlock's parts to skip for [videoId] (NativeSponsorRule), and whose they are. */
    private var sponsorSkips: List<NativeSponsorRule.Skip> = emptyList()
    private var sponsorFor = ""
    /** Waiting for data since (ms since 1970; 0: not waiting). */
    private var waitingSince = 0L
    private var anchorMs = -1L
    private var anchorAt = 0L
    private var anchorRate = 0f
    private var endReported = false
    /**
     * Held after a network error or an extraction that failed offline ([NativeNetworkRule];
     * elapsed realtime; 0: not held): the video stays here, reported as waiting, instead of going
     * to a page that has no network either.
     */
    private var netHeldSince = 0L
    /** Held until the network is back ([onNetworkBack]); else a try again is due ([netRetry]). */
    private var netOffline = false
    /** Tries again while online since it last played ([NativeNetworkRule.RETRIES]). */
    private var netRetries = 0
    /** What failed was the extraction: the streams are fetched again. */
    private var netExtraction = false
    private val netRetry = Runnable { retryNow() }
    /**
     * Address renewals a player request waited for that the stall watchdog has seen: such a renewal
     * is progress, its wait starts again ([NativeStreamAddresses.renewedForPlayer]).
     */
    private var renewedSeen = 0
    /** Where playback started when the streams were prepared (ms): the check ahead renews from a few seconds past it. */
    private var preparedAtMs = 0L
    /** This open's part in Diagnostics' "N played" ([NativeOpenCount]). */
    private val openCount = NativeOpenCount()
    /** The open's caption track and its text (null: the video has none fitting, or the streams are not here yet). */
    private var captions: NativeCaptionSource? = null
    /** Captions show for this open ([Host.captionsWanted] at the start, then the CC button). */
    private var captionsShown = false
    /** Double taps on the video ([NativeTapSeek]) and where a seek of them began (ms). */
    private val tapSeek = NativeTapSeek(ViewConfiguration.getDoubleTapTimeout().toLong())
    private var seekBaseMs = 0L

    /**
     * The cause of a break the page's player is preparing for while this one plays on
     * ([NativeSwitchRule], [Host.onNativePrepare]); null: none.
     */
    var preparing: String? = null
        private set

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
    private val ripple = NativeSeekRipple(context)

    /**
     * The native picture's last frame, held over the page's video area after a fallback until the
     * page's own player draws its first frame there ([takeStill]; BrowserController's
     * [NativeStillCover] decides when it goes). Without it the page's "An error occurred" of the
     * stripped response, then black, showed for the 1.5-6 s the page's player needs (the fallback
     * audit of 28 Dec 2026). Touches pass through to the page (and take the still away).
     */
    val still: NativeStillFrame = NativeStillFrame(context).apply {
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val stillImage = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
    }

    /** The video the still shows (null: none). */
    var stillFor: String? = null
        private set

    /** A still is being copied: the fallback goes on once it is ([takeStill]). */
    private var stillPending = false

    init {
        still.addView(stillImage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.addView(ripple, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Android's caption style and size (Settings > Accessibility > Captions), also when its
        // captions are off: YouTube's own CC choice can show them.
        playerView.subtitleView?.apply {
            setUserDefaultStyle()
            setUserDefaultTextSize()
        }
        // A tap (also TalkBack's) shows or hides the controls; taps are read by [onVideoTouch],
        // which clicks for a single tap at once and seeks for a double tap on the sides.
        view.setOnClickListener { if (controls.visibility == View.VISIBLE) hideControls() else showControls() }
        view.setOnTouchListener { v, e -> onVideoTouch(v, e) }
        // The next tap of a double tap goes to the video, not to the control its first tap showed.
        view.takesTouch = { e -> controlsSeen && tapSeek.claims(e.x, view.width.toFloat(), e.eventTime) }
        // TalkBack's own double tap activates (shows or hides the controls); the side double taps
        // are touch gestures only.
        view.contentDescription = "Video. Shows or hides the controls"
        controls.playPause.setOnClickListener {
            toggle()
            showControls()
        }
        controls.cc.setOnClickListener {
            toggleCaptions()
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
            if (controls.visibility != View.VISIBLE || !controlsSeen) return
            updateControls()
            handler.postDelayed(this, 500L)
        }
    }

    /**
     * The controls can be seen: the app in front, the player full size, not PiP
     * ([setControlsSeen]). While paused they stay up (as YouTube's), and their 500 ms tick with
     * them, so out of sight they go (review of round 2, life-5: a paused video left with its
     * controls up woke the main thread twice a second, also with the app hidden).
     */
    private var controlsSeen = true

    /** The player is seen full size or not (BrowserController: app visible, page full, not PiP). */
    fun setControlsSeen(seen: Boolean) {
        controlsSeen = seen
        if (!seen) {
            hideControls()
            tapSeek.reset()
            ripple.hide()
        }
    }

    /** The controls are up now, and their tick runs (tests). */
    val controlsShown: Boolean get() = controls.visibility == View.VISIBLE

    private fun showControls() {
        if (!controlsSeen) return
        controls.visibility = View.VISIBLE
        placeCaptions()
        updateControls()
        handler.removeCallbacks(controlsTick)
        handler.postDelayed(controlsTick, 500L)
        handler.removeCallbacks(hideControlsRunnable)
        if (reportsPlaying()) handler.postDelayed(hideControlsRunnable, CONTROLS_HIDE_MS)
    }

    private fun hideControls() {
        controls.visibility = View.GONE
        placeCaptions()
        handler.removeCallbacks(controlsTick)
        handler.removeCallbacks(hideControlsRunnable)
    }

    /** Captions sit above the controls' bottom bar while it shows, else where Media3 puts them. */
    private fun placeCaptions() {
        val sub = playerView.subtitleView ?: return
        val h = view.height
        val up = controls.visibility == View.VISIBLE && h > 0
        sub.setBottomPaddingFraction(if (up) ((controls.bottomBarPx + controls.gapPx).toFloat() / h).coerceIn(CAPTIONS_LOW, 0.5f) else CAPTIONS_LOW)
    }

    // ---- taps on the video: controls at once, double taps on the sides seek (NativeTapSeek) ----

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var tapMoved = false

    @SuppressLint("ClickableViewAccessibility")
    private fun onVideoTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                downAt = e.eventTime
                tapMoved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(v.context).scaledTouchSlop
                if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) tapMoved = true
            }
            MotionEvent.ACTION_UP -> {
                if (!tapMoved) {
                    if (e.eventTime - downAt <= ViewConfiguration.getLongPressTimeout()) {
                        onTap(v, e.x, e.y, e.eventTime)
                    } else {
                        // A long touch shows or hides the controls (as before the double taps),
                        // and is never part of a double tap.
                        tapSeek.reset()
                        v.performClick()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> tapMoved = true
        }
        return true
    }

    /** A tap at [x], [y] lifted at [now] (uptime ms): the controls at once, or a seek ([NativeTapSeek]). */
    internal fun onTap(v: View, x: Float, y: Float, now: Long) {
        // Minimized, the floating card, PiP or hidden: a tap is only a tap (no seeking there).
        if (!controlsSeen) {
            v.performClick()
            return
        }
        when (val action = tapSeek.tap(x, v.width.toFloat(), now)) {
            NativeTapSeek.Action.Toggle -> v.performClick()
            NativeTapSeek.Action.Ignore -> Unit
            is NativeTapSeek.Action.Seek -> {
                if (!active) return
                if (action.started) seekBaseMs = positionMs()
                hideControls()
                val target = NativeTapSeek.targetMs(seekBaseMs, action.forward, action.steps, durationMs())
                seekTo(target)
                ripple.show(action.forward, NativeTapSeek.label(action.steps), x, y)
                handler.removeCallbacks(rippleOff)
                handler.postDelayed(rippleOff, NativeTapSeek.CONTINUE_MS)
                host.onNativeChanged()
            }
        }
    }

    private val rippleOff = Runnable { ripple.hide() }

    /** The seek ripple shows now, and its words (tests). */
    internal val rippleText: String? get() = ripple.text.takeIf { ripple.visibility == View.VISIBLE }

    /** The visible control laid out at ([x], [y]) in [view]'s coordinates: "seek", "play" or null (tests). */
    internal fun controlAt(x: Float, y: Float): String? {
        if (controls.visibility != View.VISIBLE) return null
        fun hit(v: View): Boolean {
            if (v.width <= 0 || v.height <= 0) return false
            var left = 0f
            var top = 0f
            var at: View? = v
            while (at != null && at !== view) {
                // (Not isShown: the frame is in no window in tests.)
                if (at.visibility != View.VISIBLE) return false
                left += at.left
                top += at.top
                at = at.parent as? View
            }
            return at === view && x >= left && x < left + v.width && y >= top && y < top + v.height
        }
        return when {
            hit(controls.seekBar) -> "seek"
            hit(controls.playPause) -> "play"
            else -> null
        }
    }

    // ---- captions (NativeCaptionRule / NativeCaptionSource) ----

    /** The CC button: captions on or off for this video, saved as YouTube's own choice. */
    internal fun toggleCaptions() {
        val src = captions ?: return
        captionsShown = !captionsShown
        playerOrNull?.let { applyCaptions(it) }
        controls.setCaptions(available = true, on = captionsShown)
        Log.i(TAG, "Native video: $videoId captions ${if (captionsShown) "on" else "off"} (CC button, ${src.track.language})")
        host.onCaptionsChosen(captionsShown)
        if (captionsShown) checkCaptions()
    }

    private fun applyCaptions(p: ExoPlayer) {
        val params = p.trackSelectionParameters
        val off = !(captionsShown && captions != null)
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) == off) return
        p.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, off).build()
    }

    /**
     * Captions are to show: their text is fetched now (the player's text track reads the same
     * fetch). If YouTube gives none (an empty answer, a refusal), the video goes to the page's
     * player, which shows YouTube's captions itself (cause [NativeFallbackRule.CAPTIONS]);
     * offline, nothing changes (the video waits for the network anyway). An address YouTube
     * refuses (403/404/410: a signed address that expired, CC turned on hours into a video) hands
     * over with its own cause, which is not remembered for the day ([NativeFallbackRule.CAPTIONS_EXPIRED]).
     * Text that comes after a fetch that got no answer (offline then, online now) is given to a
     * new text track at the position playing: Media3 ended the old one at its error, so it would
     * never show in this open (review of the native polish, finding 5).
     */
    private fun checkCaptions() {
        val src = captions ?: return
        val id = videoId ?: return
        val gen = generation
        // After a fetch that got no answer, asked again now (the CC button, the network back).
        val again = src.recoverable && host.online()
        scope.launch(Dispatchers.IO) {
            val ok = runCatching { src.fetch(again) }.isSuccess
            handler.post {
                if (gen != generation || videoId != id || captions !== src) return@post
                if (ok) {
                    if (again) reloadForCaptions(src)
                    return@post
                }
                if (captionsShown && host.online()) {
                    // Refused well into the open: its signed address expired (a fresh open gets a new one).
                    val expired = src.addressRefused && SystemClock.elapsedRealtime() - openedAt > CAPTION_ADDRESS_FRESH_MS
                    fallBack(id, if (expired) NativeFallbackRule.CAPTIONS_EXPIRED else NativeFallbackRule.CAPTIONS)
                }
            }
        }
    }

    /** The client the open's streams are read with ([prepare]), for [reloadForCaptions]. */
    private var preparedClient: okhttp3.OkHttpClient? = null

    /**
     * The same streams and addresses with a new caption track, at the position playing (a short
     * wait for data): the old track ended at its fetch's error.
     */
    private fun reloadForCaptions(src: NativeCaptionSource) {
        val p = playerOrNull ?: return
        val streams = plan ?: return
        val book = addresses ?: return
        val client = preparedClient ?: return
        val factory = sourceFactory(client, book)
        val source = MergingMediaSource(
            /* adjustPeriodTimeOffsets = */ true,
            /* clipDurations = */ true,
            factory.createMediaSource(MediaItem.fromUri(streams.video.url)),
            factory.createMediaSource(MediaItem.fromUri(streams.audio.url)),
            captionMediaSource(src)
        )
        Log.i(TAG, "Native video: $videoId captions came after a failed fetch: text track added at ${p.currentPosition / 1000}s")
        p.setMediaSource(source, p.currentPosition)
        p.prepare()
    }

    /**
     * Captions showed natively when the video was last handed over ([handOverNow], read by the host
     * in [Host.onNativeFallback]): the page's player shows them for that video too.
     */
    var captionsWereShown = false
        private set

    /** Captions show now (tests). */
    val captionsShownNow: Boolean get() = captionsShown && captions != null

    /** The open's caption track (tests, Diagnostics). */
    val captionTrack: NativeCaptionRule.Track? get() = captions?.track

    private fun updateControls() {
        controls.setCaptions(available = captions != null, on = captionsShown)
        val p = playerOrNull
        // The button shows what a tap does: pause while playing is wanted.
        controls.setPlaying(NativePlaybackRule.togglePauses(wantPlay, p?.playbackState == Player.STATE_ENDED))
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

    private fun player(): ExoPlayer = playerOrNull ?: ExoPlayer.Builder(context, CaptionRenderers(context))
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
            applyPicture(p)
            applyCaptions(p)
        }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*ANCHOR_EVENTS)) takeAnchor()
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED)) {
                // Held for the network (the player idle after its error): still waiting; playing
                // again ends the wait whether or not the hold is cleared yet (below).
                updateWaitingClock(player)
            }
            if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && plan != null) {
                // Kept in step: Media3 itself pauses on headphones unplugged or a lost audio focus.
                val was = wantPlay
                wantPlay = player.playWhenReady
                // Paused while the page prepares (Media3's own pause too): the switch happens now,
                // in that state (paused stays paused).
                if (was != wantPlay) notifyPrepareUserAction("pause")
            }
            if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) scheduleTick()
            if (events.containsAny(*ANCHOR_EVENTS)) scheduleSponsorCheck()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) {
                // Counted as played at its first playing, with the picture off as well (life-9).
                if (!everPlayed) videoId?.let { id ->
                    val renewed = addresses?.renewed ?: 0
                    val line = "${plan?.label ?: "?"} · streams ${seconds(extractMs)} · playing ${seconds(SystemClock.elapsedRealtime() - openedAt)}" +
                        if (renewed > 0) " · addresses renewed" else ""
                    Log.i(TAG, "Native video: $id playing, $line")
                    openCount.playing(line)
                }
                everPlayed = true
                // Playing again after a network error: the wait is over, and so are its tries.
                if (netHeldSince != 0L) Log.i(TAG, "Native video: $videoId plays again after ${seconds(SystemClock.elapsedRealtime() - netHeldSince)} without data")
                netHeldSince = 0L
                netOffline = false
                netRetries = 0
            }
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
            Log.i(TAG, "Native video: $id first frame after ${seconds(frameMs)}")
            openCount.firstFrame(frameMs)
            host.onNativeFirstFrame(id)
            host.onNativeChanged()
        }

        override fun onPlayerError(error: PlaybackException) {
            val id = videoId ?: return
            // The page prepares the video already (make-before-break): the native buffer ran out
            // (Media3 reports a refused load only then) or something else failed. The page is
            // loading or ready: switch to it now, nothing is loaded again.
            if (preparing != null) {
                val why = errorCause(error)
                Log.i(TAG, "Native video: $id $why while the page prepares")
                if (why == NETWORK_CAUSE && !host.online()) {
                    // Offline: the page could not play it either; the video waits for the network
                    // here as usual (the host sees the preparing gone and tells the page).
                    cancelPrepare("offline")
                } else {
                    host.onNativeSwitchNow(id, "the native buffer ran out ($why)")
                    return
                }
            }
            // A renewal YouTube's bot check stopped: no tries again, and the cause pauses all
            // native extractions for a while (NativeFallbackMemory), as at the open.
            if (addresses?.botCheck == true) {
                fallBack(id, NativeFallbackRule.BOT_CHECK)
                return
            }
            val cause = errorCause(error)
            when (NativeNetworkRule.afterError(cause == NETWORK_CAUSE, host.online(), netRetries)) {
                NativeNetworkRule.Action.WAIT_FOR_NETWORK -> holdForNetwork(id, cause, extraction = false)
                NativeNetworkRule.Action.RETRY -> retryLater(id, cause)
                NativeNetworkRule.Action.FALL_BACK -> fallBack(id, cause)
            }
        }
    }

    // ---- network errors (NativeNetworkRule): the video waits here instead of going to the page ----

    /** Offline: the video stays, reported as waiting, until the network is back ([onNetworkBack]). */
    private fun holdForNetwork(id: String, cause: String, extraction: Boolean) {
        handler.removeCallbacks(netRetry)
        if (netHeldSince == 0L) netHeldSince = SystemClock.elapsedRealtime()
        netOffline = true
        netExtraction = extraction
        if (waitingSince == 0L) waitingSince = System.currentTimeMillis()
        Log.i(TAG, "Native video: $id waits for the network ($cause)")
        host.onNativeChanged()
    }

    /** Online: tries again after [NativeNetworkRule.retryDelayMs]. */
    private fun retryLater(id: String, cause: String) {
        handler.removeCallbacks(netRetry)
        if (netHeldSince == 0L) netHeldSince = SystemClock.elapsedRealtime()
        netOffline = false
        val delay = NativeNetworkRule.retryDelayMs(netRetries)
        netRetries++
        if (waitingSince == 0L) waitingSince = System.currentTimeMillis()
        Log.i(TAG, "Native video: $id tries again in ${seconds(delay)} ($cause, try $netRetries of ${NativeNetworkRule.RETRIES})")
        handler.postDelayed(netRetry, delay)
        host.onNativeChanged()
    }

    /** The try again: the streams fetched again, or the player prepared again where it was. */
    private fun retryNow() {
        val id = videoId ?: return
        if (netHeldSince == 0L) return
        handler.removeCallbacks(netRetry)
        // Gone offline meanwhile: waits for the network instead.
        if (!host.online()) {
            netOffline = true
            return
        }
        netOffline = false
        // Paused or closed meanwhile (review of round 2, life-6): nothing is fetched or buffered
        // for a video nobody plays; the user's play tries then ([play]).
        if (!wantPlay) {
            Log.i(TAG, "Native video: $id waits for play to try again")
            return
        }
        // The stall watchdog counts from this try.
        waitingSince = System.currentTimeMillis()
        if (netExtraction) {
            netExtraction = false
            extract(id)
            return
        }
        val p = playerOrNull ?: return
        if (plan == null) return
        // Media3 keeps the position after an error: prepare goes on from there.
        endReported = false
        p.prepare()
        p.playWhenReady = wantPlay
        scheduleTick()
        host.onNativeChanged()
    }

    /**
     * The network is back (BrowserController, NetworkMonitor): a video held for it tries again, or
     * after a long wait ([NativeNetworkRule.WAIT_MAX_MS]) goes to the page's player, now that the
     * page can load it. A video paused or closed meanwhile stays held, neither prepared nor
     * handed over: the user's play tries again then (review of round 2, life-6 and life-1).
     */
    fun onNetworkBack() {
        val id = videoId ?: return
        if (netHeldSince == 0L || !netOffline) return
        val offlineMs = SystemClock.elapsedRealtime() - netHeldSince
        if (!wantPlay) {
            netOffline = false
            Log.i(TAG, "Native video: $id network back after ${seconds(offlineMs)}, paused: waits for play")
            host.onNativeChanged()
            return
        }
        when (NativeNetworkRule.onNetworkBack(offlineMs)) {
            NativeNetworkRule.Action.FALL_BACK -> {
                Log.i(TAG, "Native video: $id network back after ${seconds(offlineMs)}, to the page's player")
                fallBack(id, NETWORK_CAUSE)
            }
            else -> {
                Log.i(TAG, "Native video: $id network back after ${seconds(offlineMs)}, tries again")
                netRetries = 0
                retryNow()
            }
        }
    }

    /** Held for the network now (tests, Diagnostics): "offline", "retry" or null. */
    val networkWait: String? get() = when {
        netHeldSince == 0L -> null
        netOffline -> "offline"
        else -> "retry"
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

    /**
     * Position reports while it plays (the page's own come in 10 s steps; this does the same) and
     * the stall watchdog. Runs only while playback is wanted ([NativePlaybackRule.tickDue]): a
     * paused video, also with the app hidden, wakes nothing (the player's own events report a seek
     * or a resume).
     */
    private val tick = object : Runnable {
        override fun run() {
            val p = playerOrNull ?: return
            val id = videoId ?: return
            val book = addresses
            val renewed = book?.renewedForPlayer ?: 0
            if (renewed != renewedSeen) {
                // Fresh addresses for a request the player waited on (NativeStreamAddresses; not the
                // check ahead's own renewals): the wait for data counts from now.
                renewedSeen = renewed
                if (waitingSince > 0L) waitingSince = System.currentTimeMillis()
            }
            updateWaitingClock(p)
            // The check ahead renews only once the video has played a while (an open left within
            // seconds never reaches the limited minute, and a renewal is a whole extraction).
            if (book != null && !book.renewalsAheadAllowed &&
                NativePlaybackRule.renewAheadNow(everPlayed, p.currentPosition, preparedAtMs)
            ) {
                book.allowRenewalsAhead()
            }
            // (While the page prepares, a stall switches to it at once: fallBack → onNativeSwitchNow;
            // the host also switches earlier when this one waits for data and the page is ready.)
            if (NativeFallbackRule.stalled(waitingSince, System.currentTimeMillis(), host.online(), host.onlineForMs())) {
                fallBack(id, if (everPlayed) "stall" else "slow start")
                return
            }
            host.onNativeChanged()
            if (NativePlaybackRule.tickDue(p.playWhenReady, p.playbackState)) handler.postDelayed(this, 1_000L)
        }
    }

    /** The stall watchdog's clock from the player's state now ([NativeFallbackRule.waitingClock]). */
    private fun updateWaitingClock(p: Player) {
        waitingSince = NativeFallbackRule.waitingClock(
            waitingSince, System.currentTimeMillis(),
            waiting = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady,
            held = netHeldSince != 0L,
            playing = p.isPlaying
        )
    }

    private fun scheduleTick() {
        handler.removeCallbacks(tick)
        val p = playerOrNull ?: return
        if (active && plan != null && NativePlaybackRule.tickDue(p.playWhenReady, p.playbackState)) handler.postDelayed(tick, 1_000L)
    }

    // ---- SponsorBlock's automatic skips (NativeSponsorRule) ----

    private val sponsorCheck = Runnable { checkSponsor() }

    /** The app's segments for [id] (Skip-mode "skip" parts only; empty: none or SponsorBlock off). */
    fun setSponsorSkips(id: String, skips: List<NativeSponsorRule.Skip>) {
        sponsorFor = id
        sponsorSkips = skips
        scheduleSponsorCheck()
    }

    private fun scheduleSponsorCheck() {
        handler.removeCallbacks(sponsorCheck)
        val p = playerOrNull ?: return
        if (!active || plan == null || sponsorFor != videoId || sponsorSkips.isEmpty()) return
        if (!p.playWhenReady || p.playbackState != Player.STATE_READY) return
        val pos = p.currentPosition
        if (NativeSponsorRule.target(pos, sponsorSkips) != null) {
            handler.post(sponsorCheck)
            return
        }
        val next = NativeSponsorRule.nextStart(pos, sponsorSkips) ?: return
        val speed = p.playbackParameters.speed.coerceAtLeast(0.1f)
        handler.postDelayed(sponsorCheck, ((next - pos) / speed).toLong().coerceAtLeast(0L) + 20L)
    }

    private fun checkSponsor() {
        val p = playerOrNull ?: return
        val id = videoId ?: return
        if (sponsorFor != id || plan == null) return
        val skip = NativeSponsorRule.target(p.currentPosition, sponsorSkips)
        if (skip != null) {
            Log.i(TAG, "Native video: $id skipped ${skip.category} ${skip.startMs / 1000}-${skip.endMs / 1000} s")
            p.seekTo(skip.endMs)
            return   // the seek's discontinuity schedules the next check
        }
        scheduleSponsorCheck()
    }

    // ---- the picture while the app is hidden ----

    private val pictureOff = Runnable {
        pictureWanted = false
        openCount.pictureOff()
        playerOrNull?.let { applyPicture(it) }
    }

    /**
     * The picture is seen ([wanted]: the app in front, or in PiP) or not. Not seen for
     * [PICTURE_OFF_DELAY_MS] (a move into PiP passes through "hidden" for a moment), the video
     * track is turned off: only the sound is fetched and decoded, as the page drops to its lowest
     * quality while only the sound plays. Seen again, the track comes back at once (a short wait for
     * data, from the position playing).
     */
    fun setPictureWanted(wanted: Boolean) {
        handler.removeCallbacks(pictureOff)
        if (!wanted) {
            if (pictureWanted) handler.postDelayed(pictureOff, PICTURE_OFF_DELAY_MS)
            return
        }
        if (pictureWanted) return
        pictureWanted = true
        playerOrNull?.let { applyPicture(it) }
    }

    private fun applyPicture(p: ExoPlayer) {
        val params = p.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == !pictureWanted) return
        p.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !pictureWanted).build()
        videoId?.let { Log.i(TAG, "Native video: $it picture ${if (pictureWanted) "on" else "off (sound only while hidden)"}") }
    }

    /**
     * Plays [id] natively from [startMs]: the streams are extracted now (the page loads meanwhile,
     * without them; the page's player takes over if they do not come within [EXTRACT_TIMEOUT_MS]).
     */
    fun start(id: String, startMs: Long) {
        stop()
        clearStill()
        ++generation
        videoId = id
        openedAt = SystemClock.elapsedRealtime()
        wantPlay = true
        pendingStartMs = startMs.coerceAtLeast(0L)
        openCount.reset()
        // Read at each open: YouTube's CC choice (the page's, or the CC button's) or Android's.
        captionsShown = host.captionsWanted()
        tapSeek.reset()
        ripple.hide()
        // Opened while hidden (autoplay with the screen off): the picture is off from the start.
        if (!pictureWanted) openCount.pictureOff()
        view.visibility = View.VISIBLE
        hideControls()
        extract(id)
    }

    /**
     * Fetches [id]'s streams and prepares them (at the start, and again once the network is back
     * after an extraction that failed offline: [NativeNetworkRule.afterExtractionFailed]).
     */
    private fun extract(id: String) {
        val gen = generation
        job?.cancel()
        job = scope.launch {
            val t0 = SystemClock.elapsedRealtime()
            // Not waited for forever: the page shows no picture meanwhile. (Outside this scope:
            // NewPipe's blocking calls do not stop for a cancel, and the wait must.) The decoder
            // list is read here too, off the main thread (MediaCodecList can take a while).
            val extraction = CoroutineScope(Dispatchers.IO).async {
                runCatching {
                    val hw = hardwareDecoders(context)
                    // Tests: no request to YouTube; the stand-in waits as long as the test wants,
                    // then the extraction fails (null) or gives its streams (the test lets the open
                    // go meanwhile, or plays its stand-in streams).
                    extractionForTests?.let { standIn ->
                        val t = standIn(id) ?: throw java.io.IOException("test extraction")
                        return@runCatching Extraction(
                            false, Meta("T", "C", "", t.durationSec, 0L), t.videos, t.audios, HwDecoders(vp9 = true, av1 = false), t.renew, t.client,
                            short = ShortsAddressRule.isShort(t.short, t.videos, t.durationSec) { shortsAnswerForTests?.invoke(id) },
                            captions = t.captions
                        )
                    }
                    val info = NewPipeSupport.streamInfo(id)
                    val live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
                    val meta = Meta(
                        info.name.orEmpty(), info.uploaderName.orEmpty(), NewPipeSupport.channelIdFromUrl(info.uploaderUrl),
                        info.duration.toInt().coerceAtLeast(0), info.viewCount.coerceAtLeast(0L)
                    )
                    val videos = NewPipeSupport.videoCandidates(info)
                    Extraction(
                        live, meta, videos, NewPipeSupport.audioCandidates(info), hw,
                        renew = {
                            val fresh = NewPipeSupport.streamInfo(id)
                            NewPipeSupport.videoCandidates(fresh).map { it.url } + NewPipeSupport.audioCandidates(fresh).map { it.url }
                        },
                        client = streamClient,
                        // A Short opened as /watch?v= (not known as one before): the page plays it.
                        // NewPipe's isShortFormContent is false for a lookup by id, so an upright
                        // video of up to 3 minutes is asked about at its /shorts/ address
                        // (ShortsAddressCheck), before anything is prepared.
                        short = !live && ShortsAddressRule.isShort(info.isShortFormContent, videos, meta.lengthSec) {
                            ShortsAddressCheck.shared.ask(id)
                        },
                        // YouTube's caption tracks, from the same player answer (no extra request).
                        captions = captionTracksOf(info)
                    )
                }
            }
            // The first extraction of the process gets longer (NewPipe cold, YouTube's player
            // script still to fetch; reviewer finding 4 of release-final), later ones EXTRACT_TIMEOUT_MS.
            val limit = NativeFallbackRule.extractTimeoutMs(firstInProcess = !extractedOnce)
            val result = withTimeoutOrNull(limit) { extraction.await() }
            if (result?.isSuccess == true) extractedOnce = true
            if (gen != generation || videoId != id) return@launch
            extractMs = SystemClock.elapsedRealtime() - t0
            if (result == null) {
                Log.i(TAG, "Native video: $id extraction took over ${seconds(limit)}")
                extractionFailed(id, "slow extraction")
                return@launch
            }
            val x = result.getOrElse { e ->
                val cause = NativeFallbackRule.extractionCause(e.javaClass.simpleName)
                Log.i(TAG, "Native video: $id extraction failed after ${seconds(extractMs)} (${e.javaClass.simpleName})")
                extractionFailed(id, cause)
                return@launch
            }
            meta = x.meta
            if (x.live || x.short) {
                fallBack(id, if (x.live) "live" else SHORT)
                return@launch
            }
            val (wifi, mobile, kind) = host.quality()
            val target = NativeFormats.targetHeight(wifi, mobile, kind)
            when (val choice = NativeFormats.choose(x.videos, x.audios, target, x.hw)) {
                is NativeFormats.FormatChoice.None -> fallBack(id, choice.reason)
                is NativeFormats.FormatChoice.Plan -> {
                    val track = NativeCaptionRule.pick(x.captions, choice.plan.audio.language, java.util.Locale.getDefault().language)
                    // Captions wanted, the video has some, but none the native player would show
                    // (only a dub's or another language's automatic track): the page's player shows
                    // YouTube's own choice, as before the native captions (review of the native
                    // polish, finding 8). Before anything is prepared, so it starts there at once.
                    if (track == null && captionsShown && x.captions.isNotEmpty()) {
                        Log.i(TAG, "Native video: $id captions wanted, none of ${x.captions.size} tracks fits")
                        fallBack(id, NativeFallbackRule.CAPTIONS_NO_TRACK)
                        return@launch
                    }
                    plan = choice.plan
                    captions = track?.let { NativeCaptionSource(it, x.client, id) }
                    Log.i(TAG, "Native video: $id streams in ${seconds(extractMs)}, ${choice.plan.label} (asked ${target}p)" +
                        ", captions " + (track?.let { "${it.language}${if (it.auto) " auto" else ""}${if (captionsShown) " shown" else " off"}" } ?: "none (${x.captions.size} tracks)"))
                    NativeNetLog.note("$id picture ${NativeNetLog.describe(choice.plan.video.url)}")
                    NativeNetLog.note("$id sound ${NativeNetLog.describe(choice.plan.audio.url)}")
                    prepare(choice.plan, x.renew, x.client)
                }
            }
        }
    }

    /** Offline, the streams are fetched again once the network is back; online, the page's player takes over. */
    private fun extractionFailed(id: String, cause: String) {
        if (NativeNetworkRule.afterExtractionFailed(host.online()) == NativeNetworkRule.Action.WAIT_FOR_NETWORK) {
            holdForNetwork(id, cause, extraction = true)
        } else {
            fallBack(id, cause)
        }
    }

    /** What an extraction gave (off the main thread). */
    private class Extraction(
        val live: Boolean,
        val meta: Meta,
        val videos: List<com.example.download.VideoCandidate>,
        val audios: List<com.example.download.AudioCandidate>,
        val hw: HwDecoders,
        /** Blocking: a fresh extraction's addresses (NativeStreamAddresses' renewals). */
        val renew: () -> List<String>,
        /** Reads the streams (NewPipe's client in the app). */
        val client: okhttp3.OkHttpClient,
        /** NewPipe's `isShortFormContent`: a Short, whatever the address (NativeVideoRule). */
        val short: Boolean = false,
        /** YouTube's caption tracks ([NativeCaptionRule.pick] chooses). */
        val captions: List<NativeCaptionRule.Track> = emptyList()
    )

    private fun prepare(plan: NativePlan, renew: () -> List<String>, client: okhttp3.OkHttpClient) {
        val id = videoId ?: return
        val gen = generation
        // Unit tests: no ExoPlayer (nothing can play under Robolectric); the media source goes to
        // the test instead, which checks it.
        val testSink = preparedForTests
        val p = if (testSink == null) player() else null
        // The open's addresses, renewed when YouTube serves them only for the first minute
        // (NativeStreamAddresses): the data sources read them from here. The check ahead renews
        // only once the video has played a while (the tick: NativePlaybackRule.renewAheadNow).
        val book = NativeStreamAddresses(
            id, listOf(plan.video.url, plan.audio.url), extract = renew, waitToRenewAhead = true, online = { host.online() }
        )
        // A request refused for good (no renewal left): the page prepares now, while the buffer
        // plays (make-before-break); Media3 would report it only once the buffer ran out.
        book.onRefusedForGood = { code ->
            handler.post {
                if (gen == generation && videoId == id && addresses === book && preparing == null && !stillPending) {
                    val cause = if (book.botCheck) NativeFallbackRule.BOT_CHECK else NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.HTTP, code)
                    // Only a prepare; otherwise the buffer plays out and the player's error hands
                    // over as before.
                    if (NativeSwitchRule.prepares(cause)) tryPrepare(id, cause)
                }
            }
        }
        // A second prepare of one open (streams fetched again) lets the first book's renewals go.
        addresses?.close()
        renewedSeen = 0
        addresses = book
        preparedClient = client
        preparedAtMs = pendingStartMs
        if (NativePlaybackRule.renewAheadAtOnce(preparedAtMs)) book.allowRenewalsAhead()
        val factory = sourceFactory(client, book)
        val parts = arrayListOf<MediaSource>(
            factory.createMediaSource(MediaItem.fromUri(plan.video.url)),
            factory.createMediaSource(MediaItem.fromUri(plan.audio.url))
        )
        // YouTube's captions as a text track: read (one request) only while it is selected, so a
        // video whose captions are off fetches nothing; a failed read never stops the video.
        captions?.let { parts += captionMediaSource(it) }
        val source = MergingMediaSource(
            /* adjustPeriodTimeOffsets = */ true,
            /* clipDurations = */ true,
            *parts.toTypedArray()
        )
        if (p != null) {
            applyCaptions(p)
            p.setPlaybackSpeed(host.speed())
            // The open's time, or a time asked for while the streams came (a Continue card, a link
            // with a time opened again; seekTo before there was media).
            p.setMediaSource(source, pendingStartMs)
            p.prepare()
            p.playWhenReady = wantPlay
            scheduleTick()
        } else {
            testSink?.invoke(source)
        }
        host.onNativeChanged()
        if (captionsShown) checkCaptions()
        // One small request past the first minute finds limited addresses while the start plays
        // (the player's first requests stay inside that minute) and renews them once it has played
        // a while. Its answer is acted on: still limited after the renewals it may make, or
        // stopped by YouTube's bot check, the page's player takes the video now, near its start,
        // rather than at the minute (the player's own renewals would be spent by then).
        scope.launch(Dispatchers.IO) {
            val ahead = book.checkAhead(client, plan.audio.url)
            handler.post { onCheckedAhead(id, gen, book, ahead) }
        }
    }

    /** The check ahead's answer ([NativeStreamAddresses.Ahead]), on the main thread. */
    private fun onCheckedAhead(id: String, gen: Int, book: NativeStreamAddresses, ahead: NativeStreamAddresses.Ahead) {
        if (gen != generation || videoId != id || addresses !== book) return
        when (ahead) {
            NativeStreamAddresses.Ahead.LIMITED -> fallBack(id, NativeFallbackRule.LIMITED)
            NativeStreamAddresses.Ahead.BOT_CHECK -> fallBack(id, NativeFallbackRule.BOT_CHECK)
            else -> Unit
        }
    }

    /** What [extractionForTests] gives: streams (chosen as usual), the renewals' stand-in and the client reading them. */
    class TestStreams(
        val videos: List<com.example.download.VideoCandidate>,
        val audios: List<com.example.download.AudioCandidate>,
        val renew: () -> List<String>,
        val client: okhttp3.OkHttpClient,
        /** NewPipe's isShortFormContent; the /shorts/ question is asked as in the app ([shortsAnswerForTests]). */
        val short: Boolean = false,
        /** The video's length (s). */
        val durationSec: Int = 300,
        /** YouTube's caption tracks (fetched with [client]). */
        val captions: List<NativeCaptionRule.Track> = emptyList()
    )

    /** The open's addresses now (tests). */
    internal val addressesForTests: NativeStreamAddresses? get() = addresses

    private fun fallBack(id: String, cause: String, prepare: Boolean = NativeSwitchRule.prepares(cause)) {
        if (videoId != id) return
        // A still is being copied for this fallback: it goes on once that is done.
        if (stillPending) return
        // The page prepares the video already: another break of the same kind changes nothing;
        // one that ends playback here (a stall, a player error) switches now (no second load).
        if (preparing != null) {
            if (!NativeSwitchRule.prepares(cause)) host.onNativeSwitchNow(id, cause)
            return
        }
        // Media left to play (make-before-break, NativeSwitchRule): this player plays on while the
        // page's player loads the video paused and muted a little ahead; the host switches once.
        if (prepare && tryPrepare(id, cause)) return
        handOverNow(id, cause, switchAtMs = -1L)
    }

    /** What the host's switch decision reads ([NativeSwitchRule]): the position, the buffer's end, waiting for data. */
    data class PrepareInputs(val positionMs: Long, val bufferedMs: Long, val waiting: Boolean, val wantPlay: Boolean, val speed: Float)

    /** Now (null: no prepared player; tests: [prepareInputsForTests]). */
    fun prepareInputs(): PrepareInputs? {
        prepareInputsForTests?.let { return it() }
        val p = playerOrNull ?: return null
        if (plan == null) return null
        return PrepareInputs(
            p.currentPosition, p.bufferedPosition,
            waiting = p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE,
            wantPlay = wantPlay, speed = p.playbackParameters.speed
        )
    }

    /** The page may prepare [id] while this player plays on ([NativeSwitchRule.eligible] and the host agrees). */
    private fun tryPrepare(id: String, cause: String): Boolean {
        val p = playerOrNull
        val testInputs = prepareInputsForTests
        val ok = if (testInputs != null) testInputs() != null else NativeSwitchRule.eligible(
            prepared = plan != null && p != null, everPlayed = everPlayed, wantPlay = wantPlay,
            ended = p?.playbackState == Player.STATE_ENDED, held = netHeldSince != 0L
        ) && p != null && p.bufferedPosition - p.currentPosition >= NativeSwitchRule.MIN_AHEAD_MS
        if (!ok || !host.onNativePrepare(id, cause)) return false
        preparing = cause
        val line = "fell back: $cause" + (plan?.let { " (${it.label})" } ?: "") +
            " after ${seconds(SystemClock.elapsedRealtime() - openedAt)}, the page prepares while this plays on"
        Log.i(TAG, "Native video: $id $line, at ${positionMs() / 1000}s")
        if (cause != SWITCHED_OFF) NativeVideoStats.fellBack(cause, line)
        return true
    }

    /**
     * The host's switch: the page's player has the video prepared ([preparing]); this player
     * stops (the still of its last frame over the page when [pageFrame] is false and the picture
     * is seen) and the host has the page play on from the position to the millisecond. False: not
     * preparing (nothing done).
     */
    fun switchOut(pageFrame: Boolean): Boolean {
        val id = videoId ?: return false
        val cause = preparing ?: return false
        preparing = null
        handOverNow(id, cause, switchAtMs = 0L, withStill = !pageFrame, counted = true)
        return true
    }

    /**
     * The page could not prepare (it answered otherwise, too little buffered by then): today's
     * hand-over now, the page's player loading the video at the position.
     */
    fun abandonPrepare(why: String) {
        val id = videoId ?: return
        val cause = preparing ?: return
        preparing = null
        Log.i(TAG, "Native video: $id the page could not prepare ($why): handed over now")
        handOverNow(id, cause, switchAtMs = -1L, counted = true)
    }

    /** The page shows another video: nothing to switch to, this player plays on (its next break hands over again). */
    fun cancelPrepare(why: String) {
        val id = videoId ?: return
        if (preparing == null) return
        preparing = null
        Log.i(TAG, "Native video: $id preparing ends ($why), plays on")
    }

    /** The user (or Media3: a lost audio focus) paused, played or sought while the page prepares. */
    private fun notifyPrepareUserAction(what: String) {
        val id = videoId ?: return
        if (preparing == null) return
        handler.post { if (videoId == id && preparing != null) host.onNativeSwitchNow(id, "the user's $what") }
    }

    /**
     * The hand-over itself: logged and counted (unless the page prepared it, counted at its
     * start), the still copied, this player stopped, the host told. [switchAtMs] >= 0: the page
     * prepared the video, the host switches at the position read here (ms; the value passed is
     * only a marker). [counted]: logged and counted at the preparing's start already.
     */
    private fun handOverNow(id: String, cause: String, switchAtMs: Long, withStill: Boolean = true, counted: Boolean = false) {
        val prepared = switchAtMs >= 0L
        // Only the position of this video's own media: before its streams the player holds nothing
        // (or the last video's end), so the open's time (or a time asked for since) is the point.
        // (No player with streams: unit tests prepare none, preparedForTests; the asked time then.)
        fun point(): Int {
            val player = playerOrNull
            return NativePlaybackRule.handoverSec(
                prepared = plan != null && player != null, positionMs = player?.currentPosition ?: 0L, openStartSec = (pendingStartMs / 1000L).toInt()
            )
        }
        val position = if (prepared) ((prepareInputs()?.positionMs ?: positionMs()) / 1000L).toInt() else point()
        // Playing wanted, or not: a paused (or closed) video stays paused on the page's player
        // (review of round 2, life-1: loadVideoById started it there by itself).
        val play = wantPlay
        val after = " after ${seconds(SystemClock.elapsedRealtime() - openedAt)}"
        if (counted) {
            Log.i(TAG, "Native video: $id " + (if (prepared) "switches to the page's player" else "to the page's player") + "$after, at ${position}s" + if (play) "" else ", paused")
        } else if (cause == SHORT) {
            // A Short found after the start (the library, NewPipe or YouTube's /shorts/ answer):
            // it belongs on the page, nothing failed, so it is not counted as a fallback (final
            // review of 28 Dec 2026, finding 5). The hand-over itself is the same.
            val line = "stays on the page (Short)$after"
            Log.i(TAG, "Native video: $id $line, at ${position}s" + if (play) "" else ", paused")
            NativeVideoStats.shortToPage(line)
        } else if (cause == SWITCHED_OFF) {
            // The experiment was switched off while it played: the page's player goes on with it
            // at once, at this point and play state; nothing failed, nothing counted.
            Log.i(TAG, "Native video: $id to the page's player (switched off)$after, at ${position}s" + if (play) "" else ", paused")
        } else {
            val line = "fell back: $cause" + (plan?.let { " (${it.label})" } ?: "") + after
            Log.i(TAG, "Native video: $id $line, at ${position}s" + if (play) "" else ", paused")
            NativeVideoStats.fellBack(cause, line)
        }
        val gen = generation
        val handOver = {
            if (generation == gen && videoId == id) {
                // Read again: the video went on playing while the still was copied (up to
                // STILL_COPY_MAX_MS), and a pause tapped meanwhile must reach the page (review of
                // release-final, finding 2).
                // The prepared page plays on from here, to the millisecond.
                val switchMs = if (prepared) (prepareInputs()?.positionMs ?: positionMs()).coerceAtLeast(0L) else -1L
                val at = if (prepared) (switchMs / 1000L).toInt() else point()
                val playNow = wantPlay
                if (at != position || playNow != play) {
                    Log.i(TAG, "Native video: $id handed over at ${at}s" + if (playNow) "" else ", paused")
                }
                // Captions showed here: the page's player shows them too (read by the host now).
                captionsWereShown = captionsShown && captions != null
                stop()
                host.onNativeFallback(id, at, cause, playNow, switchMs)
            } else {
                // Let go meanwhile (another video): nothing to cover.
                clearStill()
            }
        }
        // The last frame stays over the page while its player takes over: copied first, while the
        // surface still holds it (the player's stop and the view going away release it).
        if (cause == SHORT || !withStill || !takeStill(id, handOver)) handOver()
    }

    /**
     * Copies the picture on screen into [still] and shows it, then runs [then] (once: when the
     * copy is done, or after [STILL_COPY_MAX_MS]). False (nothing done, [then] not run): no
     * picture is seen now (not drawn yet, off while hidden, the player not full size, PiP) or the
     * surface cannot be copied.
     */
    private fun takeStill(id: String, then: () -> Unit): Boolean {
        clearStill()
        if (!frameShown || !pictureWanted || !controlsSeen || view.fill || !view.isShown) return false
        val surface = playerView.videoSurfaceView as? SurfaceView ?: return false
        val w = surface.width
        val h = surface.height
        if (w <= 0 || h <= 0 || !surface.holder.surface.isValid) return false
        val bitmap = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (e: OutOfMemoryError) {
            return false
        }
        stillPending = true
        var done = false
        val finish = { copied: Boolean ->
            if (!done) {
                done = true
                stillPending = false
                // PiP, the app hidden or the player minimized while the copy ran: the page's video
                // area is no longer the one copied, and nothing would take the still away there
                // (review of release-final, finding 3).
                val ok = copied && pictureWanted && controlsSeen && !view.fill
                if (ok) {
                    stillFor = id
                    stillImage.setImageBitmap(bitmap)
                    still.visibility = View.VISIBLE
                } else {
                    bitmap.recycle()
                }
                Log.i(TAG, "Native video: $id last frame " + if (ok) "held over the page" else "not copied")
                then()
            }
        }
        try {
            PixelCopy.request(surface, bitmap, { result -> finish(result == PixelCopy.SUCCESS) }, handler)
        } catch (e: IllegalArgumentException) {
            stillPending = false
            bitmap.recycle()
            return false
        }
        handler.postDelayed({ finish(false) }, STILL_COPY_MAX_MS)
        return true
    }

    /** Takes the still away (the page shows its own picture, another video, PiP, a touch). */
    fun clearStill() {
        if (stillFor == null && still.visibility == View.GONE) return
        stillFor?.let { Log.i(TAG, "Native video: $it last frame removed") }
        stillFor = null
        still.visibility = View.GONE
        stillImage.setImageDrawable(null)
    }

    /**
     * Where the page should continue this video if it shows it again after the native player let
     * it go without a fallback ([NativePlaybackRule.letGoSec]: 0 for an ended video).
     */
    fun letGoSec(): Int {
        val ended = plan != null && playerOrNull?.playbackState == Player.STATE_ENDED
        return NativePlaybackRule.letGoSec(positionMs(), durationMs(), ended)
    }

    /**
     * Test builds' forced fallback (NativeTestFallback), a Short the library knows ([SHORT]) and
     * the experiment switched off ([SWITCHED_OFF]): false when no video is native now.
     */
    fun forceFallback(cause: String, prepare: Boolean = NativeSwitchRule.prepares(cause)): Boolean {
        val id = videoId ?: return false
        fallBack(id, cause, prepare)
        return true
    }

    /** Lets the video go (the page's player or another video takes over). */
    fun stop() {
        generation++
        stillPending = false
        preparing = null
        job?.cancel()
        job = null
        handler.removeCallbacks(tick)
        handler.removeCallbacks(sponsorCheck)
        handler.removeCallbacks(netRetry)
        netHeldSince = 0L
        netOffline = false
        netRetries = 0
        netExtraction = false
        hideControls()
        handler.removeCallbacks(rippleOff)
        ripple.hide()
        tapSeek.reset()
        playerOrNull?.let { p ->
            p.stop()
            p.clearMediaItems()
        }
        videoId = null
        meta = null
        plan = null
        captions = null
        preparedClient = null
        addresses?.close()
        addresses = null
        extractMs = -1L
        frameShown = false
        everPlayed = false
        userPaused = false
        waitingSince = 0L
        anchorMs = -1L
        anchorAt = 0L
        anchorRate = 0f
        endReported = false
        renewedSeen = 0
        preparedAtMs = 0L
        pendingStartMs = 0L
        view.visibility = View.GONE
    }

    /** Playing is wanted now (the app's toggles and the autoplay after the end read it). */
    val wantsPlay: Boolean get() = active && wantPlay

    /** The position now (ms; the time asked for while the streams are still coming). */
    fun positionMs(): Long = if (plan != null) playerOrNull?.currentPosition ?: 0L else pendingStartMs

    fun play() {
        if (!active) return
        userPaused = false
        if (!wantPlay) notifyPrepareUserAction("play")
        wantPlay = true
        // Waiting to try again after a network error, online: the user's play tries now.
        if (netHeldSince != 0L && !netOffline && host.online()) {
            retryNow()
            return
        }
        // Held, and offline again since the network came back while it was paused (verifier of the
        // round 2 fixes, M1): it waits for the network, so its return tries ([onNetworkBack]).
        if (netHeldSince != 0L && !host.online() && !netOffline) {
            netOffline = true
            host.onNativeChanged()
        }
        val p = playerOrNull ?: return
        if (plan == null) return   // still extracting: prepare starts it
        if (p.playbackState == Player.STATE_ENDED) {
            endReported = false
            p.seekTo(0L)
        }
        p.play()
        scheduleTick()
        if (controls.visibility == View.VISIBLE) updateControls()
        host.onNativeChanged()
    }

    /** [user]: the user's own pause (it stays paused; the page's reports say so). */
    fun pause(user: Boolean = true) {
        if (!active) return
        if (user) userPaused = true
        if (wantPlay) notifyPrepareUserAction("pause")
        wantPlay = false
        if (plan != null) playerOrNull?.pause()
        if (controls.visibility == View.VISIBLE) updateControls()
        host.onNativeChanged()
    }

    /** Play/pause by the wanted state ([NativePlaybackRule.togglePauses]), never by "is playing now". */
    fun toggle() {
        if (!active) return
        val ended = plan != null && playerOrNull?.playbackState == Player.STATE_ENDED
        if (NativePlaybackRule.togglePauses(wantPlay, ended)) pause() else play()
    }

    fun seekTo(ms: Long) {
        if (!active) return
        val target = ms.coerceAtLeast(0L)
        // Sought while the page prepares: the switch happens now, at the new place.
        notifyPrepareUserAction("seek")
        // No media yet (still extracting): kept for prepare, or the time asked for was lost.
        if (plan == null) {
            pendingStartMs = target
            return
        }
        val p = playerOrNull ?: return
        endReported = false
        p.seekTo(target)
    }

    /** "Previous": back to the start past its first seconds; false: the page's own previous. */
    fun restartIfPlayedOn(): Boolean {
        val p = playerOrNull ?: return false
        if (!active || plan == null || p.currentPosition <= 5_000L) return false
        seekTo(0L)
        return true
    }

    fun setSpeed(speed: Float) {
        playerOrNull?.setPlaybackSpeed(speed)
    }

    /** The whole page area (picture-in-picture) or the page's video area (the top 16:9). */
    fun setFill(fill: Boolean) {
        // The still matches the page's video area only: PiP shows the page's own picture.
        if (fill) clearStill()
        if (view.fill == fill) return
        view.fill = fill
        view.requestLayout()
        if (fill) hideControls()
    }

    /** "Playing" as the page reports it ([NativePlaybackRule.reportsPlaying]). */
    private fun reportsPlaying(): Boolean {
        val p = playerOrNull
        if (!active) return false
        // Still extracting, or held for the network after an error (the player idle): as the page's
        // own player waiting for data, "playing" when wanted (the notification stays in the foreground).
        if (plan == null || p == null || netHeldSince != 0L) {
            return NativePlaybackRule.reportsPlaying(true, wantPlay, false, NativePlaybackRule.STATE_IDLE, false)
        }
        return NativePlaybackRule.reportsPlaying(
            extracting = false, wantPlay = wantPlay, playWhenReady = p.playWhenReady, state = p.playbackState,
            suppressed = p.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        )
    }

    fun fields(): Fields {
        val prepared = plan != null
        val p = playerOrNull?.takeIf { prepared }
        val ready = p != null && p.playbackState != Player.STATE_IDLE
        val duration = durationMs()
        val ended = p?.playbackState == Player.STATE_ENDED
        val position = p?.currentPosition ?: pendingStartMs
        val playing = reportsPlaying()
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
        clearStill()
        playerView.player = null
        playerOrNull?.release()
        playerOrNull = null
    }

    companion object {
        private const val TAG = "StreamShield"

        /** A player error's cause when it is a network error ([NativeFallbackRule.errorCause]). */
        private val NETWORK_CAUSE = NativeFallbackRule.errorCause(NativeFallbackRule.ErrorKind.NETWORK)

        /**
         * The extraction gives up after this long (ms): the page's player takes over. Measured
         * over 528 opens (emulator, 27-28 Dec 2026): streams in after 1.5 s (median), 2.4 s (99th
         * percentile), 2.5 s at most; 12 s kept a blocked or stuck open waiting that long before
         * the page was asked (the fallback audit of 28 Dec 2026).
         */
        const val EXTRACT_TIMEOUT_MS = 6_000L

        /**
         * An extraction has succeeded in this process: later ones get [EXTRACT_TIMEOUT_MS], the
         * first the longer [NativeFallbackRule.FIRST_EXTRACT_TIMEOUT_MS] (FreshAppSingletons resets it).
         */
        @Volatile
        var extractedOnce = false

        /** A still not copied within this long is given up: the fallback goes on without it (ms). */
        const val STILL_COPY_MAX_MS = 300L

        /** The controls hide this long after the last touch while the video plays (ms). */
        const val CONTROLS_HIDE_MS = 3_000L

        /** The picture is turned off this long after the app went out of sight (not into PiP; ms). */
        const val PICTURE_OFF_DELAY_MS = 3_000L

        /**
         * Unit tests only (FreshAppSingletons resets it): stands in for NewPipe's extraction, on
         * the IO thread; when it returns null, the extraction fails, else its [TestStreams] are
         * played (no request to YouTube; the client is the test's). Null in the app.
         */
        @Volatile
        var extractionForTests: ((videoId: String) -> TestStreams?)? = null

        /** The hand-over cause of a Short found after the start: it stays on the page, not a fallback. */
        const val SHORT = "Short"

        /** A caption address refused later than this into an open counts as expired (ms; NativeFallbackRule.CAPTIONS_EXPIRED). */
        const val CAPTION_ADDRESS_FRESH_MS = 30 * 60_000L

        /** The hand-over cause when the experiment is switched off while a video plays: not a fallback. */
        const val SWITCHED_OFF = "switched off"

        /** Where Media3 puts captions with no controls up (its own default, a share of the height). */
        private const val CAPTIONS_LOW = 0.08f

        /** YouTube's caption tracks in NewPipe's answer (its default list, TTML addresses; [NativeCaptionRule.vttUrl] asks for WebVTT). */
        fun captionTracksOf(info: org.schabi.newpipe.extractor.stream.StreamInfo): List<NativeCaptionRule.Track> =
            info.subtitles.orEmpty().mapNotNull { s ->
                if (!s.isUrl || s.content.isNullOrBlank()) null
                else NativeCaptionRule.Track(s.languageTag.orEmpty(), s.isAutoGenerated, s.content)
            }

        /**
         * The caption track as a text source (WebVTT, [NativeCaptionSource]'s cleaned text). Its
         * load errors end the track instead of the video (Flow's MediaLoader does the same), at
         * once: [NativeCaptionSource.fetch] has made its own tries, and Media3's retries (at least
         * three, each calling it again) only asked YouTube more ([CAPTION_ERRORS]; review of the
         * native polish, finding 2).
         */
        // SingleSampleMediaSource is deprecated in Media3 1.6 for parsing in the extractor, which
        // would read the captions at prepare whether shown or not; this one reads them only while
        // the text track is selected (MergingMediaPeriod loads enabled periods only).
        @Suppress("DEPRECATION")
        internal fun captionMediaSource(src: NativeCaptionSource): MediaSource {
            val config = MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(NativeCaptionRule.vttUrl(src.track.url)))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(src.track.language)
                .setLabel(if (src.track.auto) "${src.track.language} (auto)" else src.track.language)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
                .build()
            return androidx.media3.exoplayer.source.SingleSampleMediaSource.Factory(src.dataSourceFactory())
                .setTreatLoadErrorsAsEndOfStream(true)
                .setLoadErrorHandlingPolicy(CAPTION_ERRORS)
                .createMediaSource(config, C.TIME_UNSET)
        }

        /** The caption track's load errors: never retried by Media3 (the track ends, the video plays on). */
        internal val CAPTION_ERRORS = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long = C.TIME_UNSET
        }

        /**
         * Unit tests only (FreshAppSingletons resets it): YouTube's answer to the `/shorts/`
         * question for an [extractionForTests] video ([ShortsAddressCheck.ask]: true, false, null).
         */
        @Volatile
        var shortsAnswerForTests: ((videoId: String) -> Boolean?)? = null

        /**
         * Unit tests only (FreshAppSingletons resets it): when set, [prepare] makes no ExoPlayer and
         * hands the media source here (the open's addresses, check ahead and renewals run as in the
         * app). Null in the app.
         */
        /**
         * Unit tests only (FreshAppSingletons resets it): stands in for the prepared player's
         * position, buffer and waiting ([prepareInputs]; null from it: not eligible), so the host's
         * make-before-break can be tested without an ExoPlayer.
         */
        @Volatile
        var prepareInputsForTests: (() -> PrepareInputs?)? = null

        @Volatile
        var preparedForTests: ((source: androidx.media3.exoplayer.source.MediaSource) -> Unit)? = null

        /**
         * The streams' media sources: read through [ChunkedStreamDataSource] from [book]'s current
         * addresses, without Media3's retries of a refused address ([NativeLoadErrorPolicy]).
         */
        internal fun sourceFactory(client: okhttp3.OkHttpClient, book: NativeStreamAddresses): ProgressiveMediaSource.Factory =
            ProgressiveMediaSource.Factory(ChunkedStreamDataSource.Factory(client, book))
                .setLoadErrorHandlingPolicy(NativeLoadErrorPolicy())

        /** Stream requests: NewPipe's client (its data counted in Diagnostics), shorter read waits. */
        val streamClient by lazy {
            NewPipeSupport.http.newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
        }

        @Volatile
        private var hw: HwDecoders? = null

        /**
         * Which of VP9 and AV1 the phone decodes in hardware, and which sizes and frame rates each
         * codec's decoders take (read once; off the main thread: MediaCodecList can be slow).
         */
        fun hardwareDecoders(context: Context): HwDecoders {
            hw?.let { return it }
            val found = try {
                val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
                // Per family: each decoder's capabilities and whether it is hardware.
                val byFamily = FAMILY_TYPES.mapValues { (_, type) ->
                    decoders.mapNotNull { info ->
                        val t = info.supportedTypes.firstOrNull { it.equals(type, ignoreCase = true) } ?: return@mapNotNull null
                        val caps = try { info.getCapabilitiesForType(t).videoCapabilities } catch (_: Exception) { null }
                        Triple(isHardware(info), caps, info.name)
                    }
                }
                fun has(family: String) = byFamily[family].orEmpty().any { it.first }
                HwDecoders(vp9 = has("vp9"), av1 = has("av1")) { family, hardware, width, height, fps ->
                    val list = byFamily[family].orEmpty().filter { !hardware || it.first }
                    // The stream's own size (NativeFormats.frameSize; upright videos are taller than
                    // wide), tried both ways round: decoders state their limits for landscape.
                    val rate = fps.coerceAtLeast(1).toDouble()
                    list.any { (_, caps, _) ->
                        caps == null || runCatching {
                            caps.areSizeAndRateSupported(width, height, rate) || caps.areSizeAndRateSupported(height, width, rate)
                        }.getOrDefault(true)
                    }
                }
            } catch (_: Exception) {
                HwDecoders(vp9 = false, av1 = false)
            }
            hw = found
            return found
        }

        private val FAMILY_TYPES = mapOf("vp9" to "video/x-vnd.on2.vp9", "avc" to "video/avc", "av1" to "video/av01")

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
open class NativeVideoFrame(context: Context) : FrameLayout(context) {
    var fill = false

    /**
     * Asked at each touch's down: true, the frame itself takes the touch instead of the control
     * under it (the next tap of a double tap, [NativeTapSeek.claims]).
     */
    var takesTouch: ((MotionEvent) -> Boolean)? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && takesTouch?.invoke(ev) == true) return true
        return super.onInterceptTouchEvent(ev)
    }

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
 * The still of the last native frame over the page's video area ([NativeVideoPlayer.still]):
 * sized as the native picture, never takes a touch (it goes to the page below), and a touch's
 * start takes it away ([onTouched]).
 */
class NativeStillFrame(context: Context) : NativeVideoFrame(context) {
    var onTouched: (() -> Unit)? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onTouched?.invoke()
        return false
    }
}

/**
 * Media3's renderers with the text renderer reading WebVTT samples as they come (its "legacy"
 * decoding; Media3 1.6 parses subtitles in the extractor otherwise, which a single-sample source
 * does not have). As Flow's CustomRenderersFactory (github.com/Flow-Tube/Flow, GPL-3.0).
 */
@OptIn(UnstableApi::class)
internal class CaptionRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        @Suppress("DEPRECATION")
        out.add(TextRenderer(output, outputLooper).apply { experimentalSetLegacyDecodingEnabled(true) })
    }
}

/**
 * The double tap's ripple on the native video ([NativeTapSeek]), as the YouTube app draws it: the
 * side tapped lit by a soft arc, three arrows and the seconds ("10 seconds", "20 seconds"...),
 * and a circle spreading from the finger. Shown while the taps go on, gone [NativeTapSeek.CONTINUE_MS]
 * after the last one. Plain drawing, no layout; takes no touches.
 */
class NativeSeekRipple(context: Context) : View(context) {
    private fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = dp(12f)
        setShadowLayer(dp(2f), 0f, 0f, Color.BLACK)
    }
    private val arrowPaint = Paint(textPaint).apply {
        textSize = dp(16f)
        isFakeBoldText = true
    }
    private val oval = RectF()
    private var forward = true
    private var tapX = 0f
    private var tapY = 0f
    private var tapAt = 0L

    /** The words shown ("10 seconds"; tests). */
    var text: String = ""
        private set

    init {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(forward: Boolean, label: String, x: Float, y: Float) {
        val sideChanged = visibility != View.VISIBLE || this.forward != forward
        this.forward = forward
        text = label
        tapX = x
        tapY = y
        tapAt = SystemClock.uptimeMillis()
        animate().cancel()
        if (sideChanged) alpha = 0f
        visibility = View.VISIBLE
        animate().alpha(1f).setDuration(if (sideChanged) 100L else 0L).start()
        // Spoken by TalkBack as the seek happens.
        @Suppress("DEPRECATION")
        announceForAccessibility(if (forward) "Forward $label" else "Back $label")
        invalidate()
    }

    fun hide() {
        if (visibility != View.VISIBLE) return
        animate().cancel()
        animate().alpha(0f).setDuration(200L).withEndAction { visibility = View.GONE }.start()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val side = w * 0.4f
        // The lit side: an ellipse reaching past the edge, so its inner edge is a soft arc.
        if (forward) oval.set(w - side, -h * 0.25f, w + side * 0.75f, h * 1.25f)
        else oval.set(-side * 0.75f, -h * 0.25f, side, h * 1.25f)
        canvas.drawOval(oval, arcPaint)
        // The circle from the finger, spreading and fading over 400 ms.
        val t = ((SystemClock.uptimeMillis() - tapAt) / 400f).coerceIn(0f, 1f)
        if (t < 1f) {
            circlePaint.alpha = ((1f - t) * 0x40).toInt()
            canvas.drawCircle(tapX, tapY, dp(24f) + dp(56f) * t, circlePaint)
            postInvalidateOnAnimation()
        }
        val cx = if (forward) w - side / 2f + side * 0.1f else side / 2f - side * 0.1f
        val cy = h / 2f
        canvas.drawText(if (forward) "\u203A\u203A\u203A" else "\u2039\u2039\u2039", cx, cy - dp(4f), arrowPaint)
        canvas.drawText(text, cx, cy + dp(14f), textPaint)
    }
}

/**
 * The native player's minimal controls (Stage 0): play/pause in the middle, the time and a seek
 * bar along the bottom (inside the strip the pull-down leaves to the seek bar,
 * PlayerDragLayout), and the CC button at the top right when the video has captions, on a light
 * shade. Plain views, white on the video.
 */
class NativeControls(context: Context) : FrameLayout(context) {
    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    /** The bottom bar's height and the gap kept above it for captions (px). */
    val bottomBarPx: Int get() = dp(24f)
    val gapPx: Int get() = dp(8f)

    /**
     * Captions on or off, as YouTube's CC button: "CC" in a white box when on, outlined when off
     * (monochrome: the state is the fill, not a colour).
     */
    val cc = TextView(context).apply {
        text = "CC"
        textSize = 12f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        visibility = View.GONE
        // A 48 dp touch target around the small box.
        val pad = dp(12f)
        setPadding(pad, pad, pad, pad)
    }
    private val ccBox = GradientDrawable().apply {
        cornerRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3f, resources.displayMetrics)
    }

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
        addView(cc, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        setPlaying(false)
        setCaptions(available = false, on = false)
    }

    /** The CC button: shown when the video has captions ([available]), filled when they show ([on]). */
    fun setCaptions(available: Boolean, on: Boolean) {
        cc.visibility = if (available) View.VISIBLE else View.GONE
        if (!available) return
        ccBox.setColor(if (on) Color.WHITE else Color.TRANSPARENT)
        ccBox.setStroke(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.5f, resources.displayMetrics).toInt(), Color.WHITE)
        cc.setTextColor(if (on) Color.BLACK else Color.WHITE)
        // The box is drawn around the text only, inside the padding of the touch target.
        val inset = dp(9f)
        cc.background = android.graphics.drawable.InsetDrawable(ccBox, inset)
        cc.contentDescription = if (on) "Captions on. Turn off" else "Captions off. Turn on"
        cc.isSelected = on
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
