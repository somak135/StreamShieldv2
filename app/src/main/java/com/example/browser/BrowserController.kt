package com.example.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.BuildConfig
import com.example.data.ResumeRule
import com.example.data.ShareLinkRule
import com.example.data.ShieldPreferencesState
import com.example.data.WebVideoState
import com.example.data.extractYouTubeVideoId
import com.example.data.isYouTubeBrowsePage
import com.example.data.isYouTubeVideoPage
import com.example.ui.PageRestRule
import com.example.ui.PlaybackSource
import com.example.ui.PageChannel
import com.example.ui.PullSource
import com.example.ui.MUSIC_HOME_URL
import com.example.ui.ShortsTab
import com.example.engine.AdBlockShieldEngine
import com.example.engine.RequestFilter
import com.example.engine.SponsorEvent
import com.example.nativeplayer.NativeFallbackMemory
import com.example.nativeplayer.NativeHandoverWatch
import com.example.nativeplayer.NativePlaybackRule
import com.example.nativeplayer.NativeVideoPlayer
import com.example.nativeplayer.NativeVideoRule
import com.example.nativeplayer.ShortsAddressCheck
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.ui.StreamShieldViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * WebView that keeps media running while the activity is hidden (background play) or shown in a
 * picture-in-picture window. The page side of this lives in assets/shield.js.
 */
class KeepAliveWebView(context: Context) : WebView(context) {
    /** The window's real visibility (Chromium is told VISIBLE instead while kept alive). */
    private var windowVisibility = View.VISIBLE

    @Volatile
    var keepAlive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            // Changed while the app is hidden (e.g. a closed video): tell Chromium the real state
            // now, or the page would keep running as if on screen until the app is next shown.
            if (windowVisibility != View.VISIBLE) super.onWindowVisibilityChanged(if (value) View.VISIBLE else windowVisibility)
        }

    override fun onWindowVisibilityChanged(visibility: Int) {
        windowVisibility = visibility
        if (keepAlive && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }

    // Chromium treats a WebView whose view (or an ancestor) is not VISIBLE as hidden and pauses
    // its video; keep reporting VISIBLE while playback should continue.
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        if (keepAlive && visibility != View.VISIBLE) {
            super.onVisibilityChanged(changedView, View.VISIBLE)
        } else {
            super.onVisibilityChanged(changedView, visibility)
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(if (keepAlive) true else hasWindowFocus)
    }

    override fun onPause() {
        if (!keepAlive) super.onPause()
    }
}

/**
 * Owns the player WebView (videos and YouTube Music) for the lifetime of the activity; browsing
 * pages live in [BrowsePageController]. Handles navigation, the ad-block
 * network filter, the page script, fullscreen video, and media commands. Settings are read from
 * the ViewModel at the time they are needed, never captured, so toggles apply immediately.
 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserController(
    private val activity: ComponentActivity,
    private val viewModel: StreamShieldViewModel
) {
    val webView = KeepAliveWebView(activity)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val usesDocumentStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private var fullscreenView: View? = null
    /** Holds [fullscreenView] and takes a downward swipe on it (leaves full screen). */
    private var fullscreenHolder: FullscreenDragLayout? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    /** When the page asked for upright full screen (a pull below the video; uptime ms). */
    @Volatile
    private var uprightFullscreenAt = 0L
    /** When the page last said a touch below the video may open upright full screen (uptime ms). */
    @Volatile
    private var uprightCandidateAt = 0L
    /** When the page last agreed to a swipe down on YouTube Music's song screen (uptime ms) ... */
    @Volatile
    private var musicSwipeCandidateAt = 0L
    /** ... and the top of the song's progress bar it named (CSS px = dp from the page's top). */
    @Volatile
    private var musicSwipeBarTopDp = 0f
    private val _musicSwipe = MutableStateFlow<MusicSwipe?>(null)
    /** A swipe down on YouTube Music's song screen while it lasts; MainActivity moves the screen with it. */
    val musicSwipe: StateFlow<MusicSwipe?> = _musicSwipe.asStateFlow()
    /** The move into and out of upright full screen. */
    private val upright by lazy { UprightTransition(activity, webView) }
    /** The full screen shown is upright (from a swipe below the video): leaving it moves back. */
    private var uprightShown = false
    /** A still of the upright full-screen video while leaving it (see [exitFullscreen]). */
    private var exitStill: Bitmap? = null
    /** A still of the settled video, laid over full screen until the page is laid out for it. */
    private var enterStill: Bitmap? = null
    private var stillCover: View? = null
    /** The page did not say it was laid out for full screen: show it anyway. */
    private val revealTimeout = Runnable { revealFullscreen() }
    private var exitingFullscreen = false
    /** Full screen did not come after the move: slide back. */
    private val uprightTimeout = Runnable { if (fullscreenView == null) upright.cancel() }
    private val fullscreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = exitFullscreen()
    }
    private var destroyed = false
    /**
     * Until when (uptime ms) page commands wait after the page was woken from rest (PageRestRule:
     * Chromium is told the page shows, then the play arrives), and how many wait. Declared before
     * `init`: commands may come from the collectors it starts.
     */
    private var wakeSettleUntil = 0L
    private var settlingCommands = 0
    /**
     * The last in-page open, loaded instead if its page does not arrive ([InPageOpenFallback]).
     * Declared before `init`: the network collector it starts ([observeViewModel]) reads it at once.
     */
    private val openFallback = InPageOpenFallback()

    /**
     * A YouTube Music page opened inside the loaded page ([openMusicPage]) whose request found no
     * connection: looked at again when the network is back. Declared before `init`, like
     * [openFallback]: the network collector reads it.
     */
    private var musicPageWaitingNetwork: MusicPageCheck? = null

    /**
     * What the player screen shows: [webView] inside a layout that takes a downward drag on the
     * video natively (pull down to minimize, [PlayerDragLayout]).
     */
    val playerHost = PlayerDragLayout(activity)

    // ---- The native video player experiment (Stage 0, com.example.nativeplayer) ----
    // Declared before `init`: init adds its view, and the collectors started there read these.
    private val _nativeVideo = MutableStateFlow<String?>(null)

    /**
     * The video the app's own player has now (Settings → Diagnostics → "Native video player
     * (experiment)"), null when the page's player plays. The page strips this video's streams
     * (config.nativeVideo), and the native player's playing, position and first frame replace the
     * page's in its reports ([routeReport]).
     */
    val nativeVideo: StateFlow<String?> = _nativeVideo.asStateFlow()
    private val nativeMemory = NativeFallbackMemory()
    /** The address the native video was opened with (its start time, the log). */
    private var nativeUrl = ""
    /** The page has shown the native video's address (only then does another one mean it moved on). */
    private var nativePageSeen = false
    /** The page's last report about the native video (title, channel, the page's own numbers). */
    private var nativePageState: WebVideoState? = null
    private var lastNativeReport: WebVideoState? = null
    /**
     * Captions wanted (YouTube's choice from m.youtube's last report, kept across starts, or
     * Android's caption setting): videos stay on the page's player, which has them.
     */
    private val pageCaptions = com.example.nativeplayer.PageCaptions(activity.applicationContext)
    /** The page's reports of a video just handed over, held until its player has caught up. */
    private val nativeHandover = com.example.nativeplayer.NativeHandover()

    /** When the native picture's last frame, held over the page after a fallback, goes ([NativeStillCover]). */
    private val nativeStill = com.example.nativeplayer.NativeStillCover()
    private val stillCheck = object : Runnable {
        override fun run() {
            if (nativeStill.videoId == null) return
            if (nativeStill.due(SystemClock.elapsedRealtime(), waiting = nativeHandoverWaiting?.videoId == nativeStill.videoId)) {
                dropStill("time is up")
                return
            }
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    /** The still goes (the page drew its own picture, another video, a touch, PiP, its time is up). */
    private fun dropStill(why: String) {
        mainHandler.removeCallbacks(stillCheck)
        if (nativeStill.videoId == null && native.stillFor == null) return
        android.util.Log.i("StreamShield", "Native video: last frame goes ($why)")
        nativeStill.clear()
        native.clearStill()
    }

    /** [url] names another video than the still's: the still goes. */
    private fun dropStillUnlessFor(url: String) {
        val id = nativeStill.videoId ?: native.stillFor ?: return
        if (extractYouTubeVideoId(url) != id) dropStill("another page")
    }
    /**
     * A handover to the page's player waiting for the network (a fallback while offline: the page
     * could not load the video either): video id, point (s), cause. Handed over when it is back.
     * (Declared before init: the network collector started there reads it.)
     */
    private var nativeHandoverWaiting: HandoverWaiting? = null
    /**
     * A handover waiting for the network: [play] whether playing was wanted (a paused or closed
     * video stays paused on the page), [since] when it began to wait (ms since 1970: reported as
     * the video's wait for data, [routeReport]); [shown] the last state the app was given for it
     * (a pause or play while it waits is shown at once from it: the stripped offline page may send
     * no report of its own, [handoverWanted]).
     */
    private class HandoverWaiting(val videoId: String, val atSec: Int, val cause: String, var play: Boolean, val since: Long, val captions: Boolean = false) {
        var shown: WebVideoState? = null
    }
    /**
     * A video the native player gave up while paused that the app loads in the page again
     * (config.nativePaused; the 'no' answer and the watch's reload): the new page keeps it paused
     * (review of round 2, life-1). "" when none. Declared before init: the config collector reads it.
     */
    private val _nativePaused = MutableStateFlow("")
    /**
     * Make-before-break ([com.example.nativeplayer.NativeSwitchRule]): the video the page's player
     * prepares (loaded paused and muted a little ahead) while the native player plays on; the page
     * keeps its streams (config.nativePrepare). "" when none. Declared before init: the config
     * collector reads it.
     */
    private val _nativePrepare = MutableStateFlow("")
    /**
     * The preparing under way: [atMs] where the page waits (-1: not asked yet), what it said last
     * ([pageMs] its time, [pageBufferedMs] the end of its buffer there, -1 unknown), and how often
     * it was moved because it got ready late ([retargets]; [moving]: a move is being asked).
     */
    private class NativePrep(val videoId: String, val cause: String, val startedAt: Long) {
        var atMs = -1L
        var asked = false
        var page = com.example.nativeplayer.NativeSwitchRule.Page.LOADING
        var pageFrame = false
        var readyAt = 0L
        var pageMs = -1L
        var pageBufferedMs = -1L
        /** Where the page's buffered range holding its time starts (shield.js `bs`; offline the switch needs the native position inside it). */
        var pageStartMs = -1L
        var retargets = 0
        var moving = false
        /** The switch is under way (the native player copies its still, then stops): nothing more to decide. */
        var switching = false
    }
    private var nativePrep: NativePrep? = null
    private val prepCheck = Runnable { checkPrep() }
    /** The page's player after a handover, looked at until it plays at the point ([watchHandover]). */
    private class HandoverWatch(val videoId: String, val atSec: Int, val startedAt: Long, var play: Boolean) {
        var sought = false
        var reloaded = false
    }
    private var handoverWatch: HandoverWatch? = null
    private val handoverCheck = Runnable { checkHandover() }
    /** Test builds' forced fallback (NativeTestFallback, over adb): the native video gives up now. */
    private val nativeTestFallback: (String) -> Boolean = { cause -> !destroyed && native.forceFallback(cause, prepare = false) }
    /** The same as a make-before-break hand-over (`--ez prepare true`). */
    private val nativeTestPrepare: (String) -> Boolean = { cause -> !destroyed && native.forceFallback(cause, prepare = true) }
    private val native: NativeVideoPlayer = NativeVideoPlayer(activity, activity.lifecycleScope, object : NativeVideoPlayer.Host {
        override fun onNativeChanged() = publishNative()
        override fun onNativeFallback(videoId: String, positionSec: Int, cause: String, play: Boolean, switchAtMs: Long) =
            nativeFellBack(videoId, positionSec, cause, play, switchAtMs)
        override fun onNativePrepare(videoId: String, cause: String) = beginPrepare(videoId, cause)
        override fun onNativeSwitchNow(videoId: String, why: String) = prepSwitchNow(videoId, why)
        override fun onNativeEnded(videoId: String) = nativeEnded(videoId)
        override fun onNativeFirstFrame(videoId: String) = runPageCommand("nativeFrame(${JSONObject.quote(videoId)})")
        override fun quality() = viewModel.preferences.value.let { Triple(it.qualityWifi, it.qualityMobile, viewModel.networkKind.value) }
        override fun online() = viewModel.networkOnline.value
        override fun onlineForMs() =
            if (viewModel.networkOnline.value) SystemClock.elapsedRealtime() - viewModel.networkChangedAt else 0L
        override fun speed() = viewModel.preferences.value.playbackSpeed
        override fun captionsWanted() = com.example.nativeplayer.NativeCaptionRule.shownAtOpen(pageCaptions.pageOn, pageCaptions.systemOn())
        override fun onCaptionsChosen(on: Boolean) {
            // Saved as YouTube's own choice: in the app (the next open) and in the page's key, so
            // the page's player (a fallback, the experiment off) and its next report agree.
            pageCaptions.choose(on)
            runPageCommand("setCaptionsChosen($on)")
        }
    })

    init {
        configureWebView()
        playerHost.addView(
            webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        // The native player's picture, over the page's video area (shown only while it plays).
        playerHost.addView(
            native.view,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        // Its last frame after a fallback, over the page until the page's own picture is there.
        playerHost.addView(
            native.still,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        native.still.onTouched = { dropStill("touch") }
        // Test builds only (the receiver is registered there): a forced fallback over adb.
        com.example.nativeplayer.NativeTestFallback.handler = nativeTestFallback
        com.example.nativeplayer.NativeTestFallback.prepareHandler = nativeTestPrepare
        playerHost.dragEnabled = {
            !destroyed && fullscreenView == null && !viewModel.isInPipMode.value &&
                viewModel.playerPullMode.value == "minimize"
        }
        playerHost.onDrag = { distance -> viewModel.onWebPull(PullSource.PLAYER, "minimize", distance) }
        playerHost.onRelease = { distance, velocity, cancelled ->
            viewModel.onWebPullEnd(PullSource.PLAYER, "minimize", distance, velocity, cancelled)
        }
        // A swipe below the video: upright full screen (the page agrees per touch).
        // Not over the native player (the page's own full screen has no picture then).
        playerHost.uprightAllowed = { downTime -> uprightCandidateAt >= downTime && !upright.active && !native.active }
        playerHost.onUprightStart = { upright.begin() }
        playerHost.onUprightDrag = { dy -> upright.drag(dy) }
        playerHost.onUprightRelease = { velocity, cancelled ->
            if (!cancelled && upright.shouldCommit(velocity)) {
                // Settled in the middle: a still of the video (laid over full screen while the page
                // lays itself out), then full screen.
                upright.commit(velocity) { captureStill(upright.holeRect()) { still -> enterStill = still; requestUprightFullscreen() } }
            } else {
                upright.cancel()
            }
        }
        // YouTube Music's song screen: a swipe down above the progress bar does what its ⌄ does
        // (the page agrees per touch; MainActivity moves the screen, then calls minimizeMusic).
        playerHost.musicDragEnabled = {
            !destroyed && fullscreenView == null && !viewModel.isInPipMode.value && _musicSwipe.value == null &&
                viewModel.playerPageFull.value && webView.url?.startsWith(MUSIC_HOME_URL) == true
        }
        playerHost.musicAllowed = { downTime, downYPx ->
            musicSwipeCandidateAt >= downTime && downYPx < musicSwipeBarTopDp * activity.resources.displayMetrics.density
        }
        playerHost.onMusicStart = { _musicSwipe.value = MusicSwipe(toPage = musicMinimizeGoesBack()) }
        playerHost.onMusicDrag = { distance -> _musicSwipe.value = _musicSwipe.value?.copy(distanceDp = distance) }
        playerHost.onMusicRelease = { distance, velocity, cancelled ->
            _musicSwipe.value = _musicSwipe.value?.copy(
                released = true,
                commit = !cancelled && PullDownRule.minimizes(distance, velocity),
                velocityDpPerMs = velocity
            )
        }
        observeViewModel()
        // Nothing is loaded until the first video or YouTube Music. (It used to open YouTube's
        // home page here, which nobody sees: YouTube played a feed preview on it in the
        // background, using data and battery; refusing that preview in shield.js was the likely
        // cause of a ~30 s black start screen on a phone.)
    }

    // -------------------------------------------------------------------------------------------
    // Public API used by the UI
    // -------------------------------------------------------------------------------------------

    /**
     * History index of the first page opened by the app's last [load]. Pages before it belong to
     * an earlier visit (e.g. a video watched before going back to the tabs), so Back from the web
     * page stops there and returns to the app's tabs instead.
     */
    private var sessionStartIndex = 0

    /**
     * Counts page opens and loads: [openMusicPage]'s answer and check act only while its open is
     * still the newest (a newer open, song or load has moved the page on itself).
     */
    private var musicPageOpenNumber = 0

    /** Loads [url] as a new visit from the app (a search, a video, a channel, a shared link). */
    fun load(url: String) {
        wakePage()
        endTakeOver()
        dropStillUnlessFor(url)
        // Another page than the native player's video: it lets its video go.
        if (native.active && extractYouTubeVideoId(url) != native.videoId) stopNative()
        // Another video than one just handed to the page's player: its guard and watch end.
        if (!handedOver(extractYouTubeVideoId(url))) endHandover()
        musicPageOpenNumber++
        sessionStartIndex = webView.copyBackForwardList().currentIndex + 1
        pageThemeStale = false
        openFallback.cancel()
        webView.loadUrl(url)
    }

    /**
     * The loaded page was drawn in the other theme ([YouTubePageTheme]). It is not reloaded (it may
     * be playing); the next video opened loads a fresh page instead of opening inside this one.
     */
    private var pageThemeStale = false

    fun onPageThemeChanged() {
        val url = webView.url.orEmpty()
        if (url.isNotBlank() && url != "about:blank") pageThemeStale = true
    }

    /**
     * Opens [url] for the app (a video or song tapped in its lists, a shared link): a YouTube
     * video while a YouTube page is already loaded, or a YouTube Music song while YouTube Music is
     * loaded, opens inside that page, as the site's own links do (shield.js `openInPage`), which
     * skips reloading the whole site (a song: sound after 1.3 s instead of ~3 s, and far less to
     * fetch on a slow connection); anything else, or if that does not get going within
     * [IN_PAGE_FALLBACK_MS], loads as before, and so does an in-page open whose page did not
     * arrive (the page reports it, [InPageOpenFallback]). A song the app opens is started once it
     * can play if YouTube Music leaves it unstarted (shield.js `startWhenReady`). [autoStart]: a
     * queued video the app opens by itself (the play queue); if its page is loaded while the app
     * is hidden, it is started although nobody tapped it (shield.js `autoStart`). [seekIfShown]:
     * [url]'s `&t=` was asked for (a "Continue" card, a link that names a time): if the page
     * already shows that video, it jumps there (once the video can seek, should it still be
     * starting) instead of playing on from where it is; if the page is still bringing the video
     * from an earlier open at another time, the page is loaded at the time asked for; a YouTube
     * Music song opened again with another list is sought there ([InPageAnswer]). The app's own
     * resume point ([seekIfShown] false) never moves a video that is showing. [then]: songs for
     * YouTube Music's queue once the song plays (the rest of one of the app's playlists, see
     * MusicListPlayer): sent to the page with an in-page open, or once a loaded page has finished.
     */
    fun open(url: String, autoStart: Boolean = false, seekIfShown: Boolean = false, then: com.example.ui.MusicQueueAdd? = null) {
        if (destroyed) return
        // A video link opened at a cold start (a VIEW intent, a share, the widget) comes before the
        // stored settings are read, and the native video switch would read as its default, off
        // (review of round 2, life-8): it waits for the stored settings (a few ms; the opening
        // placeholder already shows) and decides by the stored switch.
        if (!viewModel.preferencesLoaded.value && NativeVideoRule.videoIdOf(url) != null) {
            activity.lifecycleScope.launch {
                val stored = viewModel.storedPreferences()
                if (!destroyed) openNow(url, autoStart, seekIfShown, then, nativeOn = stored.nativeVideoExperiment)
            }
            return
        }
        openNow(url, autoStart, seekIfShown, then, nativeOn = viewModel.preferences.value.nativeVideoExperiment)
    }

    /** [open], with the native video switch as stored ([nativeOn]). */
    private fun openNow(url: String, autoStart: Boolean, seekIfShown: Boolean, then: com.example.ui.MusicQueueAdd?, nativeOn: Boolean) {
        // Whatever it opens plays: a page resting after a long pause is woken first (PageRestRule).
        wakePage()
        // A take-over still waiting for the page's answer is dropped: this open is newer.
        endTakeOver()
        dropStillUnlessFor(url)
        // The native player's video opened again (a Continue card, a link with a time, a tap on
        // its card): it shows and plays, from the time asked for if any.
        if (native.active && !MusicPageOpen.isPage(url) && RequestFilter.hostOf(url) != "music.youtube.com" &&
            extractYouTubeVideoId(url) == native.videoId
        ) {
            openFallback.cancel()
            viewModel.onOpenedInPage(native.videoId!!, navigated = false)
            if (seekIfShown) ResumeRule.startSec(url)?.let { native.seekTo(it * 1000L) }
            native.play()
            return
        }
        // Anything else: the native player lets its video go, and this one may be its next. A
        // video handed to the page's player before is the user's again (guard and watch end),
        // unless it is that video opened again (a History row, a card) while the page still brings
        // it to the point: its guard and watch go on (review of round 2, life-7), as in [load]. A
        // time asked for (a Continue card, a timed link) is the user's, and ends them.
        // Kept, the open is the user's play (verifier of the round 2 fixes, M3): a paused handover
        // is not loaded paused for it, nor handed over paused once the network is back.
        val openedId = extractYouTubeVideoId(url)
        if (!handedOver(openedId) || (seekIfShown && ResumeRule.hasStartTime(url))) endHandover() else handoverWanted(true)
        stopNative()
        // The very video the page's own player has, opened again from the app (History, Home, a
        // Continue card, a link) with the experiment on: the native player takes it over where
        // the page has it (the owner, 28 Dec 2026: no detour through another video). In-page taps
        // never come here.
        // Not while the page's player is still being brought to a hand-over's point (handedOver):
        // its time there is not the video's yet (review of the native polish, finding 4); it plays
        // on there, and the hand-over goes on.
        if (nativeOn && openedId != null && !handedOver(openedId) && pageCanHandOver(url, openedId)) {
            takeOverFromPage(url, openedId, seekIfShown, then)
            return
        }
        decideNative(url, nativeOn)
        openFallback.cancel()
        queueAfterLoad = null
        autoStartVideo = if (autoStart) extractYouTubeVideoId(url) else null
        musicPageOpenNumber++
        // A YouTube Music search, artist, album or playlist page (an artist tapped in the app, a
        // link): inside the loaded YouTube Music page, so a song playing goes on.
        if (MusicPageOpen.isPage(url)) {
            openMusicPage(url, replacesClosed = true)
            return
        }
        val current = webView.url.orEmpty()
        val targetId = extractYouTubeVideoId(url)
        val currentHost = RequestFilter.hostOf(current)
        val musicSong = targetId != null && RequestFilter.hostOf(url) == "music.youtube.com" &&
            android.net.Uri.parse(url).path == "/watch"
        val inPageCandidate = targetId != null && !pageThemeStale && webView.progress >= 100 &&
            ((isYouTubeVideoPage(url) && currentHost == "m.youtube.com") || (musicSong && currentHost == "music.youtube.com"))
        if (!inPageCandidate) {
            loadInstead(url, targetId, musicSong, then)
            return
        }
        val indexBefore = webView.copyBackForwardList().currentIndex
        // Looked after from before the call: with the network down the page reports the failed
        // open (onOpenFailed) ~50 ms later, before this call's answer arrives.
        val openNumber = openFallback.started(InPageOpenFallback.Open(targetId!!, url, musicSong))
        // A queued video the app opens by itself: the page starts it although nobody tapped it
        // there, also after the user paused the last one (shield.js openInPage's second argument).
        val how = if (autoStart) ", 'app queue'" else ""
        // A song the app opens comes with the player view, also when the song screen is showing
        // already (a shared link, the widget's Play last): YouTube Music keeps a pulled-up Up next
        // panel across in-page opens. Before the open, in the same order on the page.
        if (musicSong) collapseMusicPanel("open")
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.openInPage ? window.__streamShield.openInPage(${JSONObject.quote(url)}$how) : 'no'"
        ) { result ->
            // Its failure came first and it is being loaded already: this answer changes nothing.
            if (destroyed || openFallback.loadedAlready(openNumber)) return@evaluateAfterWake
            val step = InPageAnswer.decide(
                result?.trim('"'), url, seekIfShown, targetId,
                shownId = extractYouTubeVideoId(current), coming = comingOpen, musicSong = musicSong
            )
            when (step) {
                is InPageAnswer.Step.Navigating -> {
                    // Back from the web page stops here, as after a load.
                    sessionStartIndex = indexBefore + 1
                    comingOpen = InPageAnswer.Coming(targetId, ResumeRule.startSec(url))
                    viewModel.onOpenedInPage(targetId, navigated = true)
                    if (musicSong) runPageCommand("startWhenReady(${JSONObject.quote(targetId)})")
                    step.seekSec?.let { sec -> runPageCommand("seekWhenReady(${JSONObject.quote(targetId)}, $sec)") }
                    then?.let { sendMusicQueueAdd(it) }
                    mainHandler.postDelayed({
                        // Only while this open is still the last one: a newer open or load (a
                        // second tap within the 1.5 s) changed the address itself, and loading
                        // this one would replace it. (A loaded open is no longer current either.)
                        if (!destroyed && openFallback.isCurrent(openNumber) &&
                            extractYouTubeVideoId(webView.url.orEmpty()) != targetId
                        ) {
                            loadInstead(url, targetId, musicSong, then)
                        }
                    }, IN_PAGE_FALLBACK_MS)
                }
                is InPageAnswer.Step.Shown -> {
                    // The page has this video already: show it and let it play, from the time
                    // asked for if there is one (seekWhenReady seeks at once, or once a video
                    // still starting can; sent before play so the page plays from there).
                    openFallback.cancel()
                    viewModel.onOpenedInPage(targetId, navigated = false)
                    step.seekSec?.let { sec -> runPageCommand("seekWhenReady(${JSONObject.quote(targetId)}, $sec)") }
                    runPageCommand("play()")
                    then?.let { sendMusicQueueAdd(it) }
                }
                InPageAnswer.Step.StillComing -> {
                    // Tapped again while the page still brings it from the last open: that open
                    // goes on and stays looked after (openFallback keeps it); the placeholder
                    // stays until its first frame.
                    viewModel.onOpenedInPage(targetId, navigated = true, stillComing = true)
                    if (musicSong) runPageCommand("startWhenReady(${JSONObject.quote(targetId)})")
                    then?.let { sendMusicQueueAdd(it) }
                }
                is InPageAnswer.Step.Load -> {
                    // Not possible in the page, or (still coming from an earlier open at another
                    // time, and this time was asked for) loaded at the time asked for.
                    seekAfterLoad = step.musicSeekSec?.let { targetId to it }
                    loadInstead(url, targetId, musicSong, then)
                }
            }
        }
    }

    // -------------------------------------------------------------------------------------------
    // The native video player experiment (Stage 0)
    // -------------------------------------------------------------------------------------------

    /**
     * [url] is being opened: if the experiment is on and the video qualifies ([NativeVideoRule]),
     * the native player takes it. Decided before the page is asked, so the page's config already
     * names it when its player response arrives (in-page open: the config call goes first; a load
     * reads it at document start).
     */
    private fun decideNative(url: String, on: Boolean) {
        if (!on) return
        val id = NativeVideoRule.videoIdOf(url)
        // The page has it already (with its streams) and could not hand it over ([pageCanHandOver]):
        // it goes on there, or two would play.
        val reason = nativeReason(url, id)
            ?: if (id != null && extractYouTubeVideoId(webView.url.orEmpty()) == id) "already on the page" else null
        if (reason != null || id == null) {
            if (reason != "not a video page" && reason != "YouTube Music") {
                android.util.Log.i("StreamShield", "Native video: ${id ?: "-"} stays on the page ($reason)")
            }
            return
        }
        startNative(url, id, (ResumeRule.startSec(url) ?: 0) * 1000L)
    }

    /** Why [url] (video [id]) stays on the page's player ([NativeVideoRule.webReason], downloads playing); null: it may go native. */
    private fun nativeReason(url: String, id: String?): String? = when {
        viewModel.playbackSource.value != PlaybackSource.WEB -> "downloads playing"
        else -> NativeVideoRule.webReason(
            on = true, url = url, queued = viewModel.playQueue.value.isNotEmpty(),
            lastFallbackAt = id?.let { nativeMemory.lastFallbackAt(it) }, wallUntil = nativeMemory.wallUntil, now = System.currentTimeMillis(),
            // YouTube refused this phone's native streams twice within 30 min: the page plays
            // from the start for a while, instead of a break a few seconds into each video.
            gateUntil = nativeMemory.gateUntil,
            // In memory: the Shorts tab, the feeds, and YouTube's /shorts/ answers this process
            // (ShortsAddressCheck), so a Short found once is never started natively again.
            knownShort = id != null && (viewModel.knownShortNow(id) || ShortsAddressCheck.shared.cached(id) == true),
            // YouTube refuses caption requests from here now: a video wanting captions starts on
            // the page, which shows them, rather than natively and handed over seconds later.
            captionsRefused = com.example.nativeplayer.NativeCaptionLimit.active(System.currentTimeMillis()) &&
                com.example.nativeplayer.NativeCaptionRule.shownAtOpen(pageCaptions.pageOn, pageCaptions.systemOn())
        )
    }

    /**
     * The page's own player has [id] now (a loaded m.youtube page showing it, not live as far as
     * the app knows) and the native player may take it ([nativeReason]).
     */
    private fun pageCanHandOver(url: String, id: String): Boolean {
        val current = webView.url.orEmpty()
        if (extractYouTubeVideoId(current) != id || RequestFilter.hostOf(current) != "m.youtube.com") return false
        if (pageThemeStale || webView.progress < 100 || !isYouTubeVideoPage(url)) return false
        val shown = viewModel.videoState.value
        if (shown.videoId == id && shown.isLive) return false
        return nativeReason(url, id) == null
    }

    /**
     * Counts take-overs: an answer for an older one is dropped. Every open, load and let-go of the
     * native video ends the one waiting ([endTakeOver]; review of the native polish, finding 3: a
     * late answer started the native player beside a newer video).
     */
    private var takeOverNumber = 0

    /**
     * The video a take-over is moving, until the page's answer: the page reloads it without
     * streams, and its reports of it (at 0:00, paused) must not reach History or the play log
     * before the native player has it (review of the native polish, finding 4).
     */
    private var takeOverId: String? = null
    private var takeOverUntil = 0L

    /** A take-over waiting for the page's answer is dropped (a newer open, load or let-go). */
    private fun endTakeOver() {
        takeOverNumber++
        if (takeOverId != null) {
            takeOverId = null
            // The page named it as native (nativeTakeOver): it is told the app's own config again,
            // after that call (the page's commands keep their order).
            pushConfig()
        }
    }

    /**
     * Moves [id] from the page's own player to the native one: the page pauses it, reports its
     * time and has its player load it again without streams (shield.js `nativeTakeOver`; the
     * response is stripped as for any native video), and the native player starts there (at the
     * time asked for instead when [seekIfShown]; from 0:00 for a video at its end). Should the
     * page not hand it over (another video, live, no player), it plays on the page as before.
     */
    private fun takeOverFromPage(url: String, id: String, seekIfShown: Boolean, then: com.example.ui.MusicQueueAdd?) {
        openFallback.cancel()
        queueAfterLoad = null
        autoStartVideo = null
        musicPageOpenNumber++
        endHandover()
        val number = ++takeOverNumber
        takeOverId = id
        takeOverUntil = SystemClock.elapsedRealtime() + TAKE_OVER_REPORTS_MS
        val asked = if (seekIfShown) ResumeRule.startSec(url) else null
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativeTakeOver ? window.__streamShield.nativeTakeOver(${JSONObject.quote(id)}) : ''"
        ) { result ->
            if (destroyed || number != takeOverNumber) return@evaluateAfterWake
            takeOverId = null
            val answer = try { JSONObject(jsString(result)) } catch (_: Exception) { null }
            val word = answer?.optString("s").orEmpty()
            if (word != "ok") {
                android.util.Log.i("StreamShield", "Native video: $id stays on the page's player (take-over: ${word.ifEmpty { "no answer" }})")
                viewModel.onOpenedInPage(id, navigated = false)
                asked?.let { sec -> runPageCommand("seekWhenReady(${JSONObject.quote(id)}, $sec)") }
                runPageCommand("play()")
                then?.let { sendMusicQueueAdd(it) }
                return@evaluateAfterWake
            }
            val pageMs = (answer!!.optDouble("t", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
            val lengthMs = (answer.optDouble("d", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
            val startMs = asked?.let { it * 1000L }
                ?: NativePlaybackRule.letGoSec(pageMs, lengthMs, answer.optBoolean("e")).let { if (it == 0) 0L else pageMs }
            android.util.Log.i("StreamShield", "Native video: $id taken over from the page's player at ${startMs / 1000}s")
            // A new start (timed in Diagnostics): the opening placeholder stays until the native
            // player's first frame, as for any native open.
            viewModel.onOpenedInPage(id, navigated = true)
            startNative(url, id, startMs)
        }
    }

    /** The native player takes [id] ([url]) from [startMs]; the page is told to strip it first. */
    private fun startNative(url: String, id: String, startMs: Long) {
        nativeUrl = url
        nativePageSeen = false
        nativeHandover.clear()
        nativePageState = null
        lastNativeReport = null
        _nativeVideo.value = id
        pushConfig()
        native.start(id, startMs)
        // A Short the library knows (opened as /watch?v=): the page's player takes it, as for
        // Shorts known in memory (NativeVideoRule). Asked after the start, not before: the page
        // must be told at once whether it strips the video. (The extraction's own answer,
        // isShortFormContent or YouTube's /shorts/ address, does the same for a Short the app never
        // saw: ShortsAddressCheck.) Counted as staying on the page, not as a fallback.
        activity.lifecycleScope.launch {
            if (viewModel.libraryKnowsShort(id) && !destroyed && native.videoId == id) {
                native.forceFallback(NativeVideoPlayer.SHORT)
            }
        }
    }

    /** The native player lets its video go (another video, a song, a page that moved on). */
    private fun stopNative() {
        endTakeOver()
        // A preparing page is told the app's player no longer hands it over (paused, as it was).
        endPrep("the native video was let go", tellPage = true)
        if (!native.active && _nativeVideo.value == null) return
        val id = native.videoId
        // 0 for a video that ended (or was at its end): the page must not jump it to its end
        // should it come back (review of round 2, page-4).
        val atSec = native.letGoSec()
        native.stop()
        _nativeVideo.value = null
        nativePageState = null
        lastNativeReport = null
        pushConfig()
        // The page keeps that video's stripped response: should it show the video again (Back, its
        // history), its own player reloads it there, at this point (shield.js reviveStripped, only
        // once the page has left it and come back). With the open's own `t=` (-1: none): an
        // address still naming that time is the app's resume point, not a time of the user's
        // (shield.js noteNativeKept; review of round 2, life-2).
        val openT = ResumeRule.startSec(nativeUrl) ?: -1
        if (id != null) runPageCommand("nativeLetGo(${JSONObject.quote(id)}, $atSec, $openT)")
    }

    /** A Short in the player page that goes to the Shorts tab, the page then put back ([reportPage]). */
    private fun shortPutBack(url: String): Boolean =
        ShortsTab.shortId(url) != null && !viewModel.preferences.value.hideShorts

    /** [id] was handed to the page's player and is still looked after (guard, watch or waiting for the network). */
    private fun handedOver(id: String?): Boolean =
        id != null && (id == nativeHandover.holding || id == handoverWatch?.videoId || id == nativeHandoverWaiting?.videoId)

    /**
     * The native player gave up: the page's own player plays the video from [positionSec] (the
     * open's start time when nothing played). The strip goes first, so the response the page then
     * fetches keeps its streams; the notification stays "playing" through the switch, and the
     * page's reports of the video are held back until its player has reached that point
     * ([NativeHandover]: else history and the play log could take a rewind to 0). Offline, the
     * page could not load the video either: it is handed over once the network is back
     * ([nativeHandoverWaiting]; the native player itself waits for the network on network errors,
     * NativeNetworkRule). Then the page's player is looked at until it plays there ([watchHandover]).
     * [play] false (the native video was paused, or its mini-player closed): the page's player
     * takes it paused, and the notification is not held "playing" (review of round 2, life-1).
     * The point is the native player's own ([NativePlaybackRule.handoverSec]; 0 is a point too).
     */
    private fun nativeFellBack(videoId: String, positionSec: Int, cause: String, play: Boolean, switchAtMs: Long = -1L) {
        // Captions on the page for this video: the hand-over came for captions, or they showed natively.
        val captions = com.example.nativeplayer.NativeFallbackRule.isCaptions(cause) || native.captionsWereShown
        // The page's player prepared it (make-before-break): no wait for the network, no load.
        val prepared = switchAtMs >= 0L && nativePrep?.videoId == videoId
        if (!prepared) endPrep("handed over", tellPage = false)
        // Switched off is not a failure: the video may go native again once switched back on; nor
        // is an expired caption address (NativeFallbackRule.remembered). Every other cause, a 429
        // from the caption address included, keeps the video on the page for the day.
        if (com.example.nativeplayer.NativeFallbackRule.remembered(cause)) {
            val gateBefore = nativeMemory.gateUntil
            nativeMemory.noteFallback(videoId, cause, System.currentTimeMillis())
            if (nativeMemory.gateUntil != gateBefore) {
                android.util.Log.i("StreamShield", "Native video: streams refused again, videos start on the page's player for 30 min")
                com.example.nativeplayer.NativeVideoStats.note("streams refused twice: the page's player for 30 min")
            }
        }
        val at = positionSec.coerceAtLeast(0)
        _nativeVideo.value = null
        nativePageState = null
        lastNativeReport = null
        if (destroyed) return
        // The native picture's last frame stays over the page until its player draws its own.
        if (native.stillFor == videoId) {
            nativeStill.show(videoId, SystemClock.elapsedRealtime())
            mainHandler.removeCallbacks(stillCheck)
            mainHandler.postDelayed(stillCheck, 1_000L)
        }
        nativeHandover.begin(videoId, at, SystemClock.elapsedRealtime())
        if (play) viewModel.holdForPlayerSwitch()
        // The page's player takes the video now (to play, or paused for a later Play): awake
        // first (PageRestRule); a paused one may rest again once its inputs settle.
        wakePage()
        if (prepared) {
            switchPrepared(videoId, at, switchAtMs, cause, play, captions)
            return
        }
        pushConfig()
        if (!viewModel.networkOnline.value) {
            android.util.Log.i("StreamShield", "Native video: $videoId to the page's player ($cause) once the network is back")
            nativeHandoverWaiting = HandoverWaiting(videoId, at, cause, play, System.currentTimeMillis(), captions)
            return
        }
        handToPage(videoId, at, cause, play, captions)
    }

    /**
     * The page's player takes [videoId] at [at] (shield.js `nativeFallback`; [play] false: it stays
     * paused there), then is looked at.
     */
    private fun handToPage(videoId: String, at: Int, cause: String, play: Boolean, captions: Boolean = false) {
        nativeHandoverWaiting = null
        if (destroyed) return
        // Also after a wait for the network, which may have outlasted the page's 2 minutes.
        wakePage()
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativeFallback ? " +
                "window.__streamShield.nativeFallback(${JSONObject.quote(videoId)}, $at, $play) : 'no'"
        ) { result ->
            val answer = result?.trim('"')
            android.util.Log.i("StreamShield", "Native video: $videoId to the page's player ($cause${if (play) "" else ", paused"}): $answer")
            if (destroyed) return@evaluateAfterWake
            if (nativeStill.videoId == videoId && nativeStill.answer(answer)) dropStill("the page answered $answer")
            when (answer) {
                "ok", "later" -> {
                    watchHandover(videoId, at, play)
                    if (captions) showCaptionsOnPage(videoId)
                }
                // No player to ask on a page that still shows this video: load it there, at that point.
                // (Watched first: the load keeps the guard and the paused start of a video watched.)
                "no" -> if (extractYouTubeVideoId(webView.url.orEmpty()) == videoId) {
                    watchHandover(videoId, at, play)
                    loadHandedOver(videoId, at, play)
                }
            }
        }
    }

    /** Loads the page of a video handed over at [at]; [play] false: the new page keeps it paused (config.nativePaused). */
    private fun loadHandedOver(videoId: String, at: Int, play: Boolean) {
        _nativePaused.value = if (play) "" else videoId
        load(NativeVideoRule.watchUrl(videoId, at))
    }

    // ---- Make-before-break (NativeSwitchRule): the page's player prepares while the native one plays on ----

    /**
     * The native player breaks on [videoId] for [cause] with media left to play: the page's player
     * loads the video paused and muted a little ahead (shield.js `nativePrepare`: its response is
     * no longer stripped, config.nativePrepare), while the native player plays on; [checkPrep]
     * then decides the switch. False (today's hand-over at once): offline (the page could not load
     * it; the native player's own network wait applies), a preparing already under way, or the
     * page does not show that video as a loaded m.youtube page.
     */
    private fun beginPrepare(videoId: String, cause: String): Boolean {
        if (destroyed || nativePrep != null || !viewModel.networkOnline.value) return false
        val current = webView.url.orEmpty()
        if (extractYouTubeVideoId(current) != videoId || RequestFilter.hostOf(current) != "m.youtube.com" || webView.progress < 100) return false
        val prep = NativePrep(videoId, cause, SystemClock.elapsedRealtime())
        nativePrep = prep
        _nativePrepare.value = videoId
        // Awake first (PageRestRule): the page loads now. The config goes before the calls below
        // (the page's commands keep their order), so the fresh response keeps its streams.
        wakePage()
        pushConfig()
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativePrerollWait ? window.__streamShield.nativePrerollWait(${JSONObject.quote(videoId)}) : 0"
        ) { result ->
            if (destroyed || nativePrep !== prep) return@evaluateAfterWake
            val wait = result?.trim('"')?.toDoubleOrNull()?.toLong() ?: 0L
            val now = native.prepareInputs()
            val at = now?.let { com.example.nativeplayer.NativeSwitchRule.targetMs(it.positionMs, it.bufferedMs, wait) }
            if (now == null || at == null) {
                giveUpPrep(prep, "too little buffered by now")
                return@evaluateAfterWake
            }
            prep.atMs = at
            val atSec = String.format(java.util.Locale.ROOT, "%.3f", at / 1000.0)
            android.util.Log.i(
                "StreamShield", "Native video: $videoId the page's player prepares at ${atSec}s (native at ${now.positionMs / 1000}s, " +
                    "buffered to ${now.bufferedMs / 1000}s, pre-roll wait $wait ms)"
            )
            evaluateAfterWake(
                "window.__streamShield && window.__streamShield.nativePrepare ? window.__streamShield.nativePrepare(${JSONObject.quote(videoId)}, $atSec) : 'no'"
            ) { answer ->
                if (destroyed || nativePrep !== prep) return@evaluateAfterWake
                val word = answer?.trim('"').orEmpty()
                if (word != "ok") {
                    giveUpPrep(prep, "the page answered ${word.ifEmpty { "nothing" }}")
                    return@evaluateAfterWake
                }
                prep.asked = true
                mainHandler.removeCallbacks(prepCheck)
                mainHandler.postDelayed(prepCheck, com.example.nativeplayer.NativeSwitchRule.CHECK_MS)
            }
        }
        return true
    }

    /** Looks at the preparing page and decides ([com.example.nativeplayer.NativeSwitchRule.decide]). */
    private fun checkPrep() {
        val prep = nativePrep ?: return
        if (destroyed || prep.switching || prep.moving) return
        if (native.videoId != prep.videoId || native.preparing == null) {
            endPrep("the native player let it go", tellPage = true)
            return
        }
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativePrepareState ? " +
                "window.__streamShield.nativePrepareState(${JSONObject.quote(prep.videoId)}) : ''"
        ) { result ->
            if (destroyed || nativePrep !== prep || prep.switching || prep.moving) return@evaluateAfterWake
            val o = try { JSONObject(jsString(result)) } catch (_: Exception) { null }
            prep.page = com.example.nativeplayer.NativeSwitchRule.pageOf(o?.optString("s").orEmpty())
            prep.pageFrame = o?.optBoolean("f") == true
            prep.pageMs = if ((o?.optInt("rs") ?: 0) >= 1) o?.optDouble("t", -1.0)?.takeIf { it >= 0.0 && !it.isNaN() }?.let { (it * 1000).toLong() } ?: -1L else -1L
            prep.pageBufferedMs = o?.optDouble("be", -1.0)?.takeIf { it >= 0.0 && !it.isNaN() }?.let { (it * 1000).toLong() } ?: -1L
            prep.pageStartMs = o?.optDouble("bs", -1.0)?.takeIf { it >= 0.0 && !it.isNaN() }?.let { (it * 1000).toLong() } ?: -1L
            if (prep.page == com.example.nativeplayer.NativeSwitchRule.Page.READY && prep.readyAt == 0L) {
                prep.readyAt = SystemClock.elapsedRealtime()
            }
            decidePrep(prep, now = null)
        }
    }

    /** The switch decision for [prep] ([now]: the native player's reason to switch at once, if any). */
    private fun decidePrep(prep: NativePrep, now: String?) {
        val inputs = native.prepareInputs()
        val since = SystemClock.elapsedRealtime() - prep.startedAt
        val user = now?.startsWith("the user's") == true
        val d = com.example.nativeplayer.NativeSwitchRule.decide(
            page = prep.page, nativeMs = inputs?.positionMs ?: 0L, atMs = prep.atMs, sinceMs = since,
            nativeWaiting = inputs?.waiting ?: true, drained = (now != null && !user) || inputs == null,
            userActed = user, speed = inputs?.speed ?: 1f, online = viewModel.networkOnline.value,
            pageMs = prep.pageMs, pageBufferedMs = prep.pageBufferedMs, nativeBufferedMs = inputs?.bufferedMs ?: -1L,
            retargets = prep.retargets, pageStartMs = prep.pageStartMs
        )
        when (d.action) {
            com.example.nativeplayer.NativeSwitchRule.Action.HAND_OVER -> giveUpPrep(prep, d.why)
            com.example.nativeplayer.NativeSwitchRule.Action.RETARGET -> retargetPrep(prep, d.targetMs, inputs?.positionMs ?: 0L, d.why)
            com.example.nativeplayer.NativeSwitchRule.Action.WAIT -> {
                mainHandler.removeCallbacks(prepCheck)
                mainHandler.postDelayed(prepCheck, d.nextCheckMs)
            }
            com.example.nativeplayer.NativeSwitchRule.Action.ABANDON -> {
                // The native player can no longer play (its buffer ran out): handed over as
                // before (the page, on another video, answers 'gone'). Else it plays on; a page
                // still on this video (offline) drops the preparing and keeps its copy silent.
                if (now != null && !user) giveUpPrep(prep, d.why) else {
                    endPrep(d.why, tellPage = prep.page != com.example.nativeplayer.NativeSwitchRule.Page.GONE, appPlaysOn = true)
                    native.cancelPrepare(d.why)
                }
            }
            else -> {
                mainHandler.removeCallbacks(prepCheck)
                prep.switching = true
                val secs = since / 100 / 10.0
                val ready = if (prep.readyAt > 0L) "the page ready after ${(prep.readyAt - prep.startedAt) / 100 / 10.0} s" else "the page not ready yet"
                val moved = if (prep.retargets > 0) ", moved ${prep.retargets}x" else ""
                val why = now ?: d.why
                android.util.Log.i("StreamShield", "Native video: ${prep.videoId} switches ($why), $ready$moved, after $secs s")
                com.example.nativeplayer.NativeVideoStats.note("switched to the page's player after $secs s ($why; $ready$moved)")
                // The still is needed only while the page's player has drawn nothing of it yet.
                if (!native.switchOut(pageFrame = prep.pageFrame && prep.page == com.example.nativeplayer.NativeSwitchRule.Page.READY)) {
                    prep.switching = false
                    endPrep("nothing to switch", tellPage = true)
                }
            }
        }
    }

    /**
     * The page got ready after the native position passed its point
     * ([com.example.nativeplayer.NativeSwitchRule.Action.RETARGET]): it moves, still paused and
     * muted, to [targetMs] (shield.js `nativeRetarget`), so its seek happens while the native
     * player plays on and the switch needs none; then it is looked at again as before. Any answer
     * but 'ok' counts the moves as spent: the next look switches (with the page's seek).
     */
    private fun retargetPrep(prep: NativePrep, targetMs: Long, nativeMs: Long, why: String) {
        mainHandler.removeCallbacks(prepCheck)
        prep.moving = true
        prep.retargets++
        val atSec = String.format(java.util.Locale.ROOT, "%.3f", targetMs / 1000.0)
        val buffered = if (prep.pageBufferedMs >= 0L) "${prep.pageBufferedMs / 100 / 10.0}s" else "?"
        android.util.Log.i(
            "StreamShield", "Native video: ${prep.videoId} the page's player moves to ${atSec}s ($why: native at ${nativeMs / 100 / 10.0}s, " +
                "the page at ${prep.pageMs / 100 / 10.0}s, its buffer to $buffered; move ${prep.retargets})"
        )
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativeRetarget ? window.__streamShield.nativeRetarget(${JSONObject.quote(prep.videoId)}, $atSec) : 'no'"
        ) { answer ->
            if (destroyed || nativePrep !== prep || prep.switching) return@evaluateAfterWake
            prep.moving = false
            if (answer?.trim('"') == "ok") {
                prep.atMs = targetMs
                prep.page = com.example.nativeplayer.NativeSwitchRule.Page.LOADING
                prep.pageMs = -1L
            } else {
                prep.retargets = com.example.nativeplayer.NativeSwitchRule.MAX_RETARGETS
            }
            mainHandler.removeCallbacks(prepCheck)
            mainHandler.postDelayed(prepCheck, com.example.nativeplayer.NativeSwitchRule.CHECK_MS)
        }
    }

    /**
     * The native player says the switch should happen now ([why]: the user's pause, play or seek;
     * its buffer ran out; a stall). Before the page was asked, today's hand-over instead.
     */
    private fun prepSwitchNow(videoId: String, why: String) {
        val prep = nativePrep?.takeIf { it.videoId == videoId } ?: run {
            // Not preparing here (ended meanwhile): the native player hands over as before.
            if (native.videoId == videoId && native.preparing != null) native.abandonPrepare(why)
            return
        }
        if (prep.switching) return
        if (!prep.asked) {
            giveUpPrep(prep, why)
            return
        }
        decidePrep(prep, now = why)
    }

    /** The page could not prepare: today's hand-over now. */
    private fun giveUpPrep(prep: NativePrep, why: String) {
        if (nativePrep !== prep) return
        endPrep(why, tellPage = false)
        if (native.videoId == prep.videoId) native.abandonPrepare(why)
    }

    /**
     * The preparing ends ([tellPage]: the page drops it, the video stays paused there).
     * [appPlaysOn]: the native player goes on playing that video (offline, ABANDON): the page's
     * copy stays paused and silent for as long; else (the native video let go, another one
     * opened) its sound goes back as it was. Said explicitly, not read from the page's config:
     * [stopNative] tells the page before its config drops the native video (review of
     * 5308de4..cb33eb7, finding 3: the let-go video was left muted).
     */
    private fun endPrep(why: String, tellPage: Boolean, appPlaysOn: Boolean = false) {
        val prep = nativePrep ?: return
        nativePrep = null
        mainHandler.removeCallbacks(prepCheck)
        _nativePrepare.value = ""
        android.util.Log.i("StreamShield", "Native video: ${prep.videoId} preparing ends ($why)")
        if (tellPage && !destroyed) runPageCommand("nativePrepareCancel(${JSONObject.quote(prep.videoId)}, $appPlaysOn)")
    }

    /**
     * The switch itself, after the native player stopped (silent first: never two sounds): the
     * page's player, prepared at the point, seeks to the native position [atMs] if it is further
     * than NativeSwitchRule.SYNC_MS from it and plays (or stays paused: [play] false), with sound.
     * Then it is looked at as after any hand-over ([watchHandover]). Should it not answer 'ok'
     * (another video, no player), today's hand-over loads it.
     */
    private fun switchPrepared(videoId: String, atSec: Int, atMs: Long, cause: String, play: Boolean, captions: Boolean) {
        nativePrep = null
        mainHandler.removeCallbacks(prepCheck)
        _nativePrepare.value = ""
        pushConfig()
        val at = String.format(java.util.Locale.ROOT, "%.3f", atMs / 1000.0)
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nativeSwitch ? " +
                "window.__streamShield.nativeSwitch(${JSONObject.quote(videoId)}, $at, $play, ${viewModel.networkOnline.value}) : 'no'"
        ) { result ->
            val answer = result?.trim('"')
            android.util.Log.i("StreamShield", "Native video: $videoId switched to the page's player at ${at}s ($cause${if (play) "" else ", paused"}): $answer")
            if (destroyed) return@evaluateAfterWake
            if (nativeStill.videoId == videoId && nativeStill.answer(answer)) dropStill("the page answered $answer")
            if (answer == "ok") {
                watchHandover(videoId, atSec, play)
                if (captions) showCaptionsOnPage(videoId)
            } else {
                handToPage(videoId, atSec, cause, play, captions)
            }
        }
    }

    /**
     * The page's player shows captions for [videoId] (the hand-over came for captions, or they
     * showed natively): selected in its player for this video only, YouTube's saved choice for
     * later videos put back as it was (shield.js `showCaptionsFor`).
     */
    private fun showCaptionsOnPage(videoId: String) {
        android.util.Log.i("StreamShield", "Native video: $videoId captions on the page's player")
        runPageCommand("showCaptionsFor(${JSONObject.quote(videoId)})")
    }

    /** The network is back: a handover that waited for it goes to the page now. */
    private fun onNetworkBackForNative() {
        native.onNetworkBack()
        val w = nativeHandoverWaiting ?: return
        // The guard's first hold starts again with the page's load, and so do the notification's
        // and the still's.
        nativeHandover.begin(w.videoId, w.atSec, SystemClock.elapsedRealtime())
        if (nativeStill.videoId == w.videoId) nativeStill.restart(SystemClock.elapsedRealtime())
        if (w.play) viewModel.holdForPlayerSwitch()
        handToPage(w.videoId, w.atSec, w.cause, w.play, w.captions)
    }

    /**
     * Looks at the page's player after a handover until it plays [videoId] at [atSec]
     * ([NativeHandoverWatch]): one that went to YouTube's error, or never got its media, is loaded
     * again at that point (`&t=`); one playing well before it is sought there.
     */
    private fun watchHandover(videoId: String, atSec: Int, play: Boolean) {
        mainHandler.removeCallbacks(handoverCheck)
        handoverWatch = HandoverWatch(videoId, atSec, SystemClock.elapsedRealtime(), play)
        mainHandler.postDelayed(handoverCheck, NativeHandoverWatch.CHECK_MS)
    }

    /** [state] of a handover waiting for the network as the app shows it: playing (if wanted) and waiting at the point. */
    private fun waitingState(w: HandoverWaiting, state: WebVideoState): WebVideoState = state.copy(
        positionSec = w.atSec, isPlaying = w.play, ended = false, stallAt = if (w.play) w.since else 0L,
        anchorMs = -1L, anchorRate = 0f,
        // The service's "playing" follows the wanted state too, not the stripped page's player.
        playRequested = w.play
    )

    /** A handover is over for the app (another video opened, the user sought): guard and watch end. */
    private fun endHandover() {
        nativeHandover.clear()
        nativeHandoverWaiting = null
        handoverWatch = null
        _nativePaused.value = ""
        mainHandler.removeCallbacks(handoverCheck)
    }

    /** The handover watch is over: a page loaded from now on is the user's again (no paused start). */
    private fun handoverWatchEnded() {
        handoverWatch = null
        _nativePaused.value = ""
    }

    private fun checkHandover() {
        val w = handoverWatch ?: return
        if (destroyed) return
        webView.evaluateJavascript(
            "window.__streamShield && window.__streamShield.nativeHandoverState ? " +
                "window.__streamShield.nativeHandoverState(${JSONObject.quote(w.videoId)}) : ''"
        ) { result ->
            if (destroyed || handoverWatch !== w) return@evaluateJavascript
            val o = try { JSONObject(jsString(result)) } catch (_: Exception) { null }
            val page = NativeHandoverWatch.pageOf(o?.optString("s").orEmpty())
            val atNow = o?.optDouble("t", 0.0)?.toInt() ?: 0
            val since = SystemClock.elapsedRealtime() - w.startedAt
            val action = NativeHandoverWatch.decide(
                page, atNow, w.atSec, userSought = o?.optBoolean("us") == true, sinceMs = since,
                online = viewModel.networkOnline.value, sought = w.sought, reloaded = w.reloaded
            )
            when (action) {
                NativeHandoverWatch.Action.DONE -> handoverWatchEnded()
                NativeHandoverWatch.Action.USER -> {
                    android.util.Log.i("StreamShield", "Native video: ${w.videoId} sought by the user on the page's player")
                    if (nativeHandover.holding == w.videoId) nativeHandover.clear()
                    handoverWatchEnded()
                }
                NativeHandoverWatch.Action.STOP -> {
                    handoverWatchEnded()
                    if (page == NativeHandoverWatch.Page.GONE && nativeHandover.holding == w.videoId) nativeHandover.clear()
                }
                NativeHandoverWatch.Action.SEEK -> {
                    w.sought = true
                    android.util.Log.i("StreamShield", "Native video: ${w.videoId} the page's player is at ${atNow}s, sought to ${w.atSec}s")
                    runPageCommand("seekTo(${w.atSec})")
                }
                NativeHandoverWatch.Action.RELOAD -> {
                    w.reloaded = true
                    android.util.Log.i("StreamShield", "Native video: ${w.videoId} the page's player has no video ($page after ${since / 1000} s), loaded again at ${w.atSec}s")
                    nativeHandover.begin(w.videoId, w.atSec, SystemClock.elapsedRealtime())
                    // Paused when handed over: the new page keeps it paused, and the notification
                    // is not held "playing" (review of round 2, life-1).
                    if (w.play) viewModel.holdForPlayerSwitch()
                    viewModel.onReopening(w.videoId)
                    loadHandedOver(w.videoId, w.atSec, w.play)
                }
                NativeHandoverWatch.Action.WAIT -> Unit
            }
            if (handoverWatch === w) mainHandler.postDelayed(handoverCheck, NativeHandoverWatch.CHECK_MS)
        }
    }

    /**
     * The native video ended. The page's player has no streams, so neither its autoplay nor its
     * own end-of-video advance (shield.js scheduleAutoAdvance) runs. With nothing queued (the
     * app's queue opens its next video itself), if the page has not moved on within
     * [NATIVE_AUTOPLAY_DELAY_MS], the app opens the next video the watch-next response named
     * ([advanceFromNative]), also with the screen off.
     */
    private fun nativeEnded(videoId: String) {
        publishNative()
        if (viewModel.playQueue.value.isNotEmpty()) return
        mainHandler.postDelayed({
            // Not if paused meanwhile (the sleep timer's end of video), replayed or let go.
            if (destroyed || native.videoId != videoId) return@postDelayed
            val f = native.fields()
            if (!f.ended || f.userPaused || viewModel.playQueue.value.isNotEmpty()) return@postDelayed
            advanceFromNative(videoId, auto = true)
        }, NATIVE_AUTOPLAY_DELAY_MS)
    }

    /**
     * The next video after the native one ([auto]: its end with Autoplay; else the user's Next):
     * the one the watch-next response named (shield.js `nextAfter`, the same choice as its
     * end-of-video advance: a mix's or playlist's next item keeps the list and its position, a
     * suggestion only with Autoplay on), opened as the app opens a queued video (inside the
     * loaded page, the player where it is, from its start; it may go native again). Without one,
     * the page's own next().
     */
    private fun advanceFromNative(videoId: String, auto: Boolean) {
        if (destroyed) return
        // Its next video plays on the page (or natively again): awake first (PageRestRule).
        wakePage()
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.nextAfter ? " +
                "window.__streamShield.nextAfter(${JSONObject.quote(videoId)}, $auto) : ''"
        ) { result ->
            if (destroyed) return@evaluateAfterWake
            // Moved on, paused or replayed while the page answered.
            if (auto && (native.videoId != videoId || !native.fields().ended || native.fields().userPaused)) return@evaluateAfterWake
            val url = jsString(result)
            android.util.Log.i("StreamShield", "Native video: $videoId ${if (auto) "ended" else "next"}: " +
                if (url.isNotBlank()) "opens ${extractYouTubeVideoId(url) ?: "?"}" else "no next video named, the page's next()")
            when {
                url.isNotBlank() -> viewModel.openNextAfterNative(url)
                !auto || viewModel.preferences.value.autoplayEnabled -> runPageCommand("next()")
            }
        }
    }

    /**
     * SponsorBlock's parts of the video playing to the native player: the automatic skips of the
     * app's own lookup (the page's chips, Button mode, mutes, marks and Undo are not done there).
     */
    private fun pushNativeSponsor(segments: com.example.ui.SponsorSegments?, enabled: Boolean, modes: Map<String, com.example.engine.SponsorMode>) {
        if (segments == null) return
        val skips = com.example.nativeplayer.NativeSponsorRule.skips(
            parseSponsorJson(segments.json), enabled, modes.mapValues { it.value.key }
        )
        native.setSponsorSkips(segments.videoId, skips)
    }

    /** A string evaluateJavascript answered (JSON-encoded: "\u0026" for &), or "". */
    private fun jsString(result: String?): String {
        if (result.isNullOrBlank() || result == "null") return ""
        return try { org.json.JSONArray("[$result]").optString(0, "") } catch (_: Exception) { "" }
    }

    /** The native player's playing, position and picture over the page's report of its video. */
    private fun mergeNative(s: WebVideoState): WebVideoState {
        val f = native.fields()
        return s.copy(
            isPlaying = f.isPlaying,
            positionSec = f.positionSec,
            durationSec = if (f.durationSec > 0) f.durationSec else s.durationSec,
            anchorMs = f.anchorMs,
            anchorAt = f.anchorAt,
            anchorRate = f.anchorRate,
            ended = f.ended,
            frameShown = f.frameShown,
            stallAt = f.stallAt,
            videoWidth = f.width,
            videoHeight = f.height,
            pageUserPaused = f.userPaused,
            // A seek's buffering keeps the playback service "playing" (in the foreground).
            playRequested = f.playRequested,
            isLive = false,
            // The page's quality numbers are about its own (empty) player.
            qualityAsked = "",
            qualityNow = "",
            qualityLow = false
        )
    }

    /** A state report for the native video (on its own events), from the page's last or NewPipe's details. */
    private fun publishNative() {
        val id = native.videoId ?: return
        val base = nativePageState?.takeIf { it.videoId == id } ?: native.meta?.let { m ->
            WebVideoState(
                videoId = id, url = nativeUrl, title = m.title, channel = m.channel, channelId = m.channelId,
                lengthSec = m.lengthSec, viewCount = m.views
            )
        } ?: return
        val report = mergeNative(base)
        if (report == lastNativeReport) return
        lastNativeReport = report
        viewModel.onVideoState(report)
    }

    /**
     * The page's state report, while the native player is active: its own video's report gets the
     * native playing and position; a report about another video is the page's old video before
     * it moved to the native one (dropped), unless the page plays another one after having shown
     * the native video (the user moved on inside the page: the native player stops). Null: drop.
     * After a fallback, the page's reports of that video are held until its player reached the
     * handover point, then passed with the position raised to it ([NativeHandover]).
     */
    private fun routeReport(state: WebVideoState): WebVideoState? {
        // The page's player drew its own first frame of the video handed over: the still goes.
        if (nativeStill.report(state.videoId, state.frameShown)) dropStill("the page's first frame")
        val id = native.videoId ?: run {
            // A take-over waiting for the page's answer: the page's reports of that video (its
            // player reloading it without streams, at 0:00) are not the video's (finding 4).
            val moving = takeOverId
            if (moving != null && state.videoId == moving && SystemClock.elapsedRealtime() < takeOverUntil) return null
            val point = nativeHandover.pointSec
            val verdict = nativeHandover.judge(state.videoId, state.positionSec, SystemClock.elapsedRealtime())
            // A handover waiting for the network: the page (stripped, offline) has nothing to play,
            // so its reports say "not playing" and the notification would leave the foreground
            // after the first hold. Until it is handed over, the video reads as the native one
            // did, playing (if wanted) and waiting for data at the point (review of round 2, life-4).
            nativeHandoverWaiting?.takeIf { it.videoId == state.videoId }?.let { w ->
                if (verdict == com.example.nativeplayer.NativeHandover.Verdict.DROP) return null
                return waitingState(w, state).also { w.shown = it }
            }
            return when (verdict) {
                com.example.nativeplayer.NativeHandover.Verdict.PASS -> state
                com.example.nativeplayer.NativeHandover.Verdict.DROP -> null
                com.example.nativeplayer.NativeHandover.Verdict.RAISE -> state.copy(positionSec = point)
            }
        }
        if (state.videoId == id) {
            nativePageSeen = true
            nativePageState = state
            val report = mergeNative(state)
            lastNativeReport = report
            return report
        }
        // (Not a Short the app hands to the Shorts tab, after which the page is put back on the
        // native video: reportPage; review of round 2, life-3.)
        if (nativePageSeen && state.isPlaying && !shortPutBack(state.url)) {
            stopNative()
            return state
        }
        return null
    }

    /**
     * [open] loads [url] after all: a YouTube Music song is started once the page can play it and
     * gets [then] for its queue once the page has finished.
     */
    private fun loadInstead(url: String, targetId: String?, musicSong: Boolean, then: com.example.ui.MusicQueueAdd?) {
        startSongAfterLoad = if (musicSong) targetId else null
        queueAfterLoad = then?.takeIf { musicSong }
        load(url)
    }

    /** Songs for YouTube Music's queue once the loaded page has finished ([open]'s then). */
    private var queueAfterLoad: com.example.ui.MusicQueueAdd? = null

    private fun sendMusicQueueAdd(
        request: com.example.ui.MusicQueueAdd,
        onAccepted: (() -> Unit)? = null,
        onRefused: (() -> Unit)? = null
    ) {
        if (destroyed) return
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.musicQueueAdd ? window.__streamShield.musicQueueAdd(${JSONObject.quote(request.json())}) : 'no'"
        ) { result -> if (result?.trim('"') == "ok") onAccepted?.invoke() else onRefused?.invoke() }
    }

    /** What [musicQueueAdd] does with songs for YouTube Music's queue ([musicQueueStep]). */
    enum class MusicQueueStep { SEND, HOLD, REFUSE }

    /** Play next / Add to queue asked while the YouTube Music page was loading: sent once it has finished. */
    private class HeldQueueAdd(val request: com.example.ui.MusicQueueAdd, val onAccepted: () -> Unit, val onRefused: () -> Unit, val at: Long)
    private val heldQueueAdds = ArrayList<HeldQueueAdd>()

    /**
     * Songs into the queue of what YouTube Music plays here (the app's Play next / Add to queue,
     * MusicListPlayer). [onAccepted]: the page took them; [onRefused]: no YouTube Music page here
     * to take them. While the page loads (a song page after autoplay, a retry after a network
     * error) they wait for it ([musicQueueStep]): sent then, the songs would land in the old page
     * or be refused by the new one before its app is there, and the refusal plays them instead
     * of the song playing.
     */
    fun musicQueueAdd(request: com.example.ui.MusicQueueAdd, onAccepted: () -> Unit, onRefused: () -> Unit) {
        if (destroyed) return
        // With no YouTube Music page to take them, the songs play.
        wakePage()
        when (musicQueueStep(webView.url, webView.progress, loadRetry.pending)) {
            MusicQueueStep.REFUSE -> onRefused()
            MusicQueueStep.HOLD -> heldQueueAdds.add(HeldQueueAdd(request, onAccepted, onRefused, SystemClock.elapsedRealtime()))
            MusicQueueStep.SEND -> sendMusicQueueAdd(request, onAccepted, onRefused)
        }
    }

    /** At a finished page load: the held queue adds go to a YouTube Music page; elsewhere they are dropped (the app opened something else). */
    private fun releaseHeldQueueAdds(url: String?) {
        if (heldQueueAdds.isEmpty() || loadRetry.pending) return
        val now = SystemClock.elapsedRealtime()
        val held = heldQueueAdds.filter { now - it.at <= HELD_QUEUE_ADD_MS }
        heldQueueAdds.clear()
        if (RequestFilter.hostOf(url.orEmpty()) != "music.youtube.com") return
        held.forEach { sendMusicQueueAdd(it.request, it.onAccepted, it.onRefused) }
    }

    /** A YouTube Music song the app loaded: started once it can play (shield.js `startWhenReady`). */
    private var startSongAfterLoad: String? = null

    /** The last in-page open the page took ('ok'), for a second open of it while it is still coming ('watching'). */
    private var comingOpen: InPageAnswer.Coming? = null

    /** A queued video the app opened ([open] with autoStart): started if its page loads while the app is hidden. */
    private var autoStartVideo: String? = null

    /** The video or song still wants to play ([InPageOpenFallback.stillWanted]). */
    private fun stillWanted(videoId: String): Boolean =
        InPageOpenFallback.stillWanted(
            videoId,
            webPlayback = viewModel.playbackSource.value == PlaybackSource.WEB,
            closedFor = viewModel.miniPlayerDismissedFor.value,
            shortsShown = viewModel.shortsShown.value
        )

    /** The page reports that the in-page open of [videoId] did not arrive ([why]: network, stalled, timeout, no answer, no data, blank). */
    private fun onInPageOpenFailed(videoId: String, why: String, ms: Long) {
        if (destroyed) return
        val decision = openFallback.failed(videoId, why, stillWanted(videoId), viewModel.networkOnline.value, SystemClock.elapsedRealtime())
        android.util.Log.i("StreamShield", "In-page open of $videoId did not arrive ($why after $ms ms): ${decision.javaClass.simpleName}")
        if (decision is InPageOpenFallback.Decision.Load) loadFailedOpen(decision.open)
        if (decision is InPageOpenFallback.Decision.WaitForNetwork) {
            // The notice then says that only Retry loads it.
            mainHandler.postDelayed({ if (!destroyed) openFallback.expire(SystemClock.elapsedRealtime()) }, InPageOpenFallback.WAIT_MAX_MS + 100)
        }
    }

    /**
     * An in-page open that failed while offline and waits for the network: the app's notice
     * (NoConnectionMessage) is shown over the empty page while the address names its video.
     */
    val openNotice: StateFlow<InPageOpenFallback.Waiting?> get() = openFallback.notice

    /** That notice's Retry: loads the video's page now. */
    fun retryOpenNotice() {
        if (destroyed) return
        openFallback.retryNotice()?.let(::loadFailedOpen)
    }

    /**
     * The page reports that [videoId]'s page came after all, after it was reported failed
     * (YouTube Music's later retry, a stalled request that finished): an open of it waiting for
     * the network is not loaded over it (that would start it again).
     */
    private fun onInPageOpenArrived(videoId: String) {
        if (destroyed) return
        if (openFallback.arrived(videoId)) {
            android.util.Log.i("StreamShield", "In-page open of $videoId arrived after all: not loaded again")
        }
    }

    /** The network is back: an in-page open that failed while it was down is loaded now. */
    private fun onNetworkBack() {
        if (destroyed || !openFallback.isWaiting) return
        val shown = extractYouTubeVideoId(webView.url.orEmpty())
        openFallback.networkBack(shown, SystemClock.elapsedRealtime(), ::stillWanted)?.let(::loadFailedOpen)
    }

    private fun loadFailedOpen(open: InPageOpenFallback.Open) {
        startSongAfterLoad = if (open.musicSong) open.videoId else null
        if (!open.musicSong) viewModel.onReopening(open.videoId)
        load(open.url)
    }

    /** True if Back can stay inside the current visit (see [sessionStartIndex]). */
    fun canGoBackInSession(): Boolean =
        webView.canGoBack() && webView.copyBackForwardList().currentIndex > sessionStartIndex

    /** URL of the previous page of the current visit, or null. */
    fun previousUrlInSession(): String? = if (canGoBackInSession()) previousUrl() else null

    /** YouTube Music song to start again after a pull-to-refresh reload (id, position). */
    private var resumeAfterReload: Pair<String, Int>? = null
    /** After the fallback (opening the song's page): seek there once it loads. */
    private var seekAfterLoad: Pair<String, Int>? = null

    /**
     * Pull-to-refresh: reloads the page. YouTube Music stops playing on a reload, so a song that
     * was playing is started again from the same point afterwards.
     */
    fun refreshPage() {
        if (destroyed) return
        wakePage()
        resumeAfterReload = playingSong()
        openFallback.cancel()
        musicPageOpenNumber++
        webView.reload()
    }

    /** The YouTube Music song playing now (id, position), to start again after a reload; else null. */
    private fun playingSong(): Pair<String, Int>? {
        val video = viewModel.videoState.value
        return if (video.isMusicPage && video.isPlaying && video.videoId.isNotBlank()) video.videoId to video.positionSec else null
    }

    /**
     * Opens a YouTube Music page from the app (a search): inside the loaded YouTube Music page
     * when it can ([openMusicPage]), else loaded ([loadKeepingMusicNow]).
     */
    fun loadKeepingMusic(url: String) {
        if (destroyed) return
        wakePage()
        if (MusicPageOpen.isPage(url)) openMusicPage(url, replacesClosed = false) else loadKeepingMusicNow(url)
    }

    /**
     * One page open of [openMusicPage] being looked after: [number] its [musicPageOpenNumber],
     * [openedAt] / [waitingSince] elapsed realtime (the open; the first of the looks in a row that
     * found YouTube Music's request still on the way, 0 when the last look did not); [again]: the
     * open made once more after a failed request.
     */
    private class MusicPageCheck(
        val number: Int,
        val url: String,
        val replacesClosed: Boolean,
        val again: Boolean,
        val openedAt: Long,
        var waitingSince: Long = 0L
    )

    /**
     * A YouTube Music search, artist, album or playlist page ([MusicPageOpen]): with YouTube Music
     * loaded, it navigates there itself (shield.js `openMusicPage`, the navigation of its own
     * links and search box), so the song playing goes on and YouTube Music's player bar stays at
     * the bottom of the page. Loaded instead ([loadKeepingMusicNow]) when that is not possible
     * (no YouTube Music page here, still loading, the page says 'no') or when YouTube Music has
     * neither sent its request for the page nor changed the address after
     * [MusicPageOpen.CHECK_MS] (it changes the address only once the page's data is there, ~1 s
     * on Wi-Fi, so the address alone cannot tell on a slow connection), or when its request then
     * fails or stalls ([MusicPageOpen.afterCheck]: at once, when the network is back, or after a
     * minute on the way; a failed request is first asked for once more inside the page, [again],
     * because YouTube Music does not ask again by itself and leaves the old page under the new
     * address). Back from the page goes where it went after a load: the app's music
     * home (the visit starts at the new page). [replacesClosed]: an artist, album or playlist the
     * app opened as a link ([open]); when it is loaded after all, a closed mini-player's video is
     * gone from the page and the closed mark is cleared, as a load from a link always did.
     */
    private fun openMusicPage(url: String, replacesClosed: Boolean, again: Boolean = false) {
        if (destroyed) return
        // An earlier song open still looked after must not load its song page over this page
        // later (its 1.5 s check, or the network coming back), as load() and open() make sure.
        openFallback.cancel()
        musicPageWaitingNetwork = null
        if (!MusicPageOpen.inPage(url, webView.url, webView.progress, loadRetry.pending)) {
            loadMusicPageNow(url, replacesClosed)
            return
        }
        val number = ++musicPageOpenNumber
        val indexBefore = webView.copyBackForwardList().currentIndex
        evaluateAfterWake(
            "window.__streamShield && window.__streamShield.openMusicPage ? window.__streamShield.openMusicPage(${JSONObject.quote(url)}${if (again) ", true" else ""}) : 'no'"
        ) { result ->
            if (destroyed || number != musicPageOpenNumber) return@evaluateAfterWake
            when (MusicPageOpen.step(result)) {
                MusicPageOpen.Step.NOTHING -> Unit
                MusicPageOpen.Step.LOAD -> loadMusicPageNow(url, replacesClosed)
                MusicPageOpen.Step.WATCH -> {
                    sessionStartIndex = indexBefore + 1
                    val check = MusicPageCheck(number, url, replacesClosed, again, SystemClock.elapsedRealtime())
                    mainHandler.postDelayed({ checkMusicPageOpen(check, first = true) }, MusicPageOpen.CHECK_MS)
                }
            }
        }
    }

    /**
     * [openMusicPage]'s look at how the navigation goes: loads the address if YouTube Music did not
     * take it or its request failed or stalled; looks again while the request is on the way, or
     * when the network is back ([MusicPageOpen.afterCheck]). Only while the open is the newest.
     */
    private fun checkMusicPageOpen(check: MusicPageCheck, first: Boolean) {
        if (destroyed || check.number != musicPageOpenNumber) return
        webView.evaluateJavascript(
            "window.__streamShield && window.__streamShield.musicPageGoing ? window.__streamShield.musicPageGoing() : 'no'"
        ) { going ->
            if (destroyed || check.number != musicPageOpenNumber) return@evaluateJavascript
            val now = SystemClock.elapsedRealtime()
            val answer = going?.trim('"')
            if (answer == "waiting") {
                if (check.waitingSince == 0L) check.waitingSince = now
            } else {
                check.waitingSince = 0L
            }
            val waitingMs = if (check.waitingSince == 0L) 0L else now - check.waitingSince
            when (MusicPageOpen.afterCheck(going, first, now - check.openedAt, waitingMs, viewModel.networkOnline.value)) {
                MusicPageOpen.Check.DONE -> Unit
                MusicPageOpen.Check.AGAIN ->
                    mainHandler.postDelayed({ checkMusicPageOpen(check, first = false) }, MusicPageOpen.RECHECK_MS)
                MusicPageOpen.Check.WAIT_FOR_NETWORK -> musicPageWaitingNetwork = check
                MusicPageOpen.Check.LOAD -> if (MusicPageOpen.askAgainFirst(answer, check.again)) {
                    android.util.Log.i("StreamShield", "YouTube Music's request for the page failed ($answer): asking once more")
                    openMusicPage(check.url, check.replacesClosed, again = true)
                } else {
                    android.util.Log.i("StreamShield", "YouTube Music did not open the page itself ($answer): loading it")
                    loadMusicPageNow(check.url, check.replacesClosed)
                }
            }
        }
    }

    /** The network is back: a page whose request found no connection is looked at again (and loaded if still not there). */
    private fun onNetworkBackForMusicPage() {
        val check = musicPageWaitingNetwork ?: return
        musicPageWaitingNetwork = null
        if (!destroyed && check.number == musicPageOpenNumber) checkMusicPageOpen(check, first = false)
    }

    /** [openMusicPage] loads the address after all ([replacesClosed]: see there). */
    private fun loadMusicPageNow(url: String, replacesClosed: Boolean) {
        if (destroyed) return
        if (replacesClosed) viewModel.onPlayerPageReplaced()
        loadKeepingMusicNow(url)
    }

    /**
     * Loads a YouTube Music page. YouTube Music stops playing when its page is replaced, so a
     * song that was playing is started again from the same point, as after a pull-to-refresh.
     */
    private fun loadKeepingMusicNow(url: String) {
        if (destroyed) return
        resumeAfterReload = playingSong()
        load(url)
    }

    /**
     * Fast start: loads a YouTube page without a video ([url]) if the player page has loaded
     * nothing yet, so the first video or song opened later finds the connection and the site's
     * scripts ready.
     */
    fun warmUp(url: String) {
        if (destroyed) return
        val current = webView.url
        if (!current.isNullOrBlank() && current != "about:blank") return
        load(url)
    }

    /**
     * Fast start: opens the connections to m.youtube.com and music.youtube.com while the player
     * page is still empty, with a tiny request from that empty page. The first page loaded later
     * reuses them. Without this, a video opened in the first seconds after start spent 0.55-1.0 s
     * setting up the connection (TLS handshake and certificate check) before YouTube answered in
     * ~0.1 s (emulator, 2026-12-21); with it, the connection time is 0. Does nothing once the
     * page holds a YouTube page (its connections are open anyway). Costs two small requests.
     */
    fun preconnect() {
        if (destroyed) return
        val current = webView.url
        if (!current.isNullOrBlank() && current != "about:blank") return
        webView.evaluateJavascript(PRECONNECT_JS, null)
    }

    /** After [loadAndStart]: start the song once its page is there, although nobody tapped it. */
    private var autoStartAfterLoad = false

    /**
     * Opens a YouTube Music song's page and starts it (back from downloaded songs when the
     * connection returned; the app may be in the background, where the page does not start it).
     */
    fun loadAndStart(url: String) {
        if (destroyed) return
        wakePage()
        autoStartAfterLoad = true
        load(url)
    }

    private fun handleResumeResult(ok: Boolean, videoId: String, position: Int) {
        if (ok || destroyed) return
        // The player API did not take it: open the song's page and seek there.
        seekAfterLoad = videoId to position
        load("$MUSIC_HOME_URL/watch?v=$videoId")
    }

    @Volatile private var lastResume: Pair<String, Int>? = null

    /** URL of the previous history entry, or null (used to keep Back inside YouTube Music). */
    private fun previousUrl(): String? {
        val list = webView.copyBackForwardList()
        val index = list.currentIndex - 1
        return if (index >= 0) list.getItemAtIndex(index)?.url else null
    }

    fun goBack() {
        musicPageOpenNumber++
        if (webView.canGoBack()) webView.goBack()
    }

    /**
     * YouTube Music's ⌄ on the song's page ([MusicMinimize]): as the app's Back there, back to
     * the YouTube Music page the song was opened from, or the music home with the song in the
     * app's mini-player. With the player open full size (not the Music tab), it minimizes the
     * player, as Back does. The swipe down on the song screen ends here too ([MusicSwipe]); it has
     * moved the song screen out of sight already, so going back the page goes back itself with its
     * own collapse animation cut short ([swiped], shield.js `quickMusicBack`; WebView's goBack
     * only if the page did not).
     */
    fun minimizeMusic(swiped: Boolean = false) {
        if (destroyed) return
        when {
            viewModel.playerExpanded.value -> viewModel.collapsePlayer()
            MusicMinimize.backToPage(previousUrlInSession()) -> if (swiped) {
                webView.evaluateJavascript("!!(window.__streamShield && window.__streamShield.quickMusicBack())") { done ->
                    if (done != "true" && !destroyed) goBack()
                }
            } else {
                goBack()
            }
            else -> viewModel.showMusicHome()
        }
    }

    /**
     * Back on YouTube Music's page: an Up next / Lyrics / Related panel pulled up over the song
     * screen goes down first (shield.js `closeMusicPanel`, as YouTube Music's own tap on the bar
     * above it), and only a Back without one does [orElse] (what Back did before: the page the song
     * came from, else the music home). Asks the page only on YouTube Music; the answer comes in a
     * few ms.
     */
    fun backOnMusicPage(orElse: () -> Unit) {
        if (destroyed) return
        if (webView.url?.startsWith(MUSIC_HOME_URL) != true) {
            orElse()
            return
        }
        webView.evaluateJavascript("!!(window.__streamShield && window.__streamShield.closeMusicPanel('back'))") { closed ->
            if (destroyed) return@evaluateJavascript
            if (closed == "true") android.util.Log.i("StreamShield", "Music Back: let YouTube Music's Up next panel down")
            else orElse()
        }
    }

    /**
     * A song the app opens or shows again comes with YouTube Music's player view: an Up next /
     * Lyrics / Related panel left pulled up goes down when the page goes under the tabs (unseen)
     * and, should it still be up, when it shows ([why]: "hidden" / "shown"), and before the app opens
     * a song inside the loaded page ("open", [open]: the song screen may be showing already). A
     * panel pulled up while the song screen shows is left alone (nothing else asks; MusicPanelTest).
     */
    private fun collapseMusicPanel(why: String) {
        if (destroyed || webView.url?.startsWith(MUSIC_HOME_URL) != true) return
        runPageCommand("closeMusicPanel(${JSONObject.quote(why)})")
    }

    /** [minimizeMusic] would go back to a YouTube Music page (not down to the mini-player bar). */
    private fun musicMinimizeGoesBack(): Boolean =
        !viewModel.playerExpanded.value && MusicMinimize.backToPage(previousUrlInSession())

    /**
     * The screen has gone down for [swipe]: minimize as the ⌄ does, unless something else moved
     * meanwhile or the ⌄ would now go elsewhere than the motion showed ([MusicSwipe.stillWanted]).
     * True when it minimized.
     */
    fun finishMusicSwipe(swipe: MusicSwipe, songScreenShown: Boolean): Boolean {
        if (destroyed || _musicSwipe.value !== swipe) return false
        if (!MusicSwipe.stillWanted(swipe, songScreenShown, webView.url, musicMinimizeGoesBack())) {
            android.util.Log.i("StreamShield", "Music swipe: let go, something else moved meanwhile (song screen shown: $songScreenShown)")
            return false
        }
        android.util.Log.i("StreamShield", "Music swipe: minimized ${if (swipe.toPage) "back to a page" else "to the mini-player bar"}")
        minimizeMusic(swiped = true)
        return true
    }

    /** A swipe was let go far or fast enough and the screen is going down: it minimizes itself. */
    private fun musicSwipeCommitted(): Boolean = _musicSwipe.value?.let { it.released && it.commit } == true

    /** The screen has finished moving for [swipe] (minimized or back in place). */
    fun musicSwipeDone(swipe: MusicSwipe) {
        if (_musicSwipe.value === swipe) _musicSwipe.value = null
    }

    // While the native player has the video, the app's play / pause / seek go to it (the page's
    // player has no streams then); next goes to the page, whose next video replaces it.
    fun play() {
        wakePage()
        if (native.active) native.play() else {
            handoverWanted(true)
            runPageCommand("play()")
        }
    }

    fun pause() = if (native.active) native.pause() else {
        handoverWanted(false)
        runPageCommand("pause()")
    }

    /**
     * The user's play or pause of a video handed over from the native player (null: a toggle): a
     * handover still waiting for the network, and the watch's reload, follow it; a play also ends
     * the paused start of a page loaded from now on (config.nativePaused).
     */
    private fun handoverWanted(play: Boolean?) {
        nativeHandoverWaiting?.let { w ->
            w.play = play ?: !w.play
            // Shown at once (verifier of the round 2 fixes, M2): the page may not report again.
            w.shown?.let { viewModel.onVideoState(waitingState(w, it).also { s -> w.shown = s }) }
        }
        handoverWatch?.let { w -> w.play = play ?: !w.play }
        if (play != false) _nativePaused.value = ""
    }

    /** Ask: the page loads the video's captions and reports them (onAskTranscript). */
    fun askTranscript(videoId: String) = runPageCommand("askTranscript(${JSONObject.quote(videoId)})")

    /** Ask: a time in an answer was tapped. The user's seek ends a handover's guard ([endHandover]). */
    fun seekTo(seconds: Int) = if (native.active) native.seekTo(seconds * 1000L) else {
        endHandover()
        runPageCommand("seekTo($seconds)")
    }

    /** Lyrics: a line was tapped; to the millisecond, or a line at 12.4 s would replay the last one's end. */
    fun seekToMs(ms: Long) = if (native.active) native.seekTo(ms) else {
        endHandover()
        runPageCommand("seekTo(${String.format(java.util.Locale.ROOT, "%.3f", ms.coerceAtLeast(0L) / 1000.0)})")
    }

    fun togglePlay() {
        // A toggle may play: awake first (one that pauses leaves the page to rest again later).
        wakePage()
        if (native.active) native.toggle() else {
            handoverWanted(null)
            runPageCommand("togglePlay()")
        }
    }

    /**
     * Next / previous track, through the page's own queue, autoplay or playlist. While the native
     * player has the video, the next one the watch-next response named (the page's own player,
     * without streams, may not move on: [advanceFromNative]).
     */
    fun next() {
        wakePage()
        val id = native.videoId
        if (id != null) advanceFromNative(id, auto = false) else runPageCommand("next()")
    }

    fun previous() {
        wakePage()
        // Past its first seconds the native video restarts, as the page's previous does.
        if (native.restartIfPlayedOn()) return
        endHandover()
        runPageCommand("previous()")
    }

    fun exitFullscreen() {
        val view = fullscreenView ?: return
        // Leaving upright full screen: a still of the video first, shown while the page puts the
        // video back (it is black for a moment), so the move back has no blink.
        val decor = activity.window.decorView
        if (uprightShown && decor.height > decor.width && !exitingFullscreen) {
            exitingFullscreen = true
            captureStill(upright.centredVideoRect(view.translationY)) { still ->
                exitingFullscreen = false
                exitStill = still
                leaveFullscreen()
            }
            return
        }
        leaveFullscreen()
    }

    /** A still of [rect] of the window (the video, which a SurfaceView may draw); null if none. */
    private fun captureStill(rect: android.graphics.Rect, done: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || rect.width() <= 0 || rect.height() <= 0) {
            done(null)
            return
        }
        val still = try {
            Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            null
        }
        if (still == null) {
            done(null)
            return
        }
        try {
            PixelCopy.request(activity.window, rect, still, { result ->
                done(if (result == PixelCopy.SUCCESS) still else null)
            }, mainHandler)
        } catch (_: Exception) {
            done(null)
        }
    }

    /** The page is laid out for full screen (or it did not say in time): the still fades away. */
    private fun revealFullscreen() {
        mainHandler.removeCallbacks(revealTimeout)
        val cover = stillCover ?: return
        stillCover = null
        upright.finish()
        cover.animate().alpha(0f).setDuration(COVER_FADE_MS).withEndAction {
            (cover.parent as? ViewGroup)?.removeView(cover)
        }.start()
    }

    private fun leaveFullscreen() {
        if (fullscreenView == null) return
        runPageCommand("exitFullscreen()")
        fullscreenCallback?.onCustomViewHidden()
        hideFullscreenView()
    }

    /**
     * The video has settled in the middle after a swipe below it: the page may only go full
     * screen right after a tap, so it is armed for one (which it keeps to itself), the tap is
     * sent, and on that tap it presses YouTube's own full-screen button.
     */
    private fun requestUprightFullscreen() {
        uprightFullscreenAt = SystemClock.uptimeMillis()
        mainHandler.removeCallbacks(uprightTimeout)
        mainHandler.postDelayed(uprightTimeout, UPRIGHT_TIMEOUT_MS)
        webView.evaluateJavascript(
            "(window.__streamShield && window.__streamShield.armUprightFullscreen) ? window.__streamShield.armUprightFullscreen() : false"
        ) { result ->
            if (result == "true") sendTap() else upright.cancel()
        }
    }

    /** One quick tap near the video's top-left corner (no control there), for the page. */
    private fun sendTap() {
        val x = webView.width * 0.06f
        val y = webView.width * 9f / 16f * 0.3f
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, time: Long): MotionEvent {
            val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val coords = MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }
            return MotionEvent.obtain(down, time, action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        val d = event(MotionEvent.ACTION_DOWN, down)
        webView.dispatchTouchEvent(d)
        d.recycle()
        mainHandler.postDelayed({
            if (destroyed) return@postDelayed
            val u = event(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
            webView.dispatchTouchEvent(u)
            u.recycle()
        }, TAP_MS)
    }

    /** Called when the activity stops (screen off, home, PiP window closed). */
    fun onActivityStopped() {
        if (!viewModel.preferences.value.backgroundPlayEnabled) pause()
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        mainHandler.removeCallbacks(stillCheck)
        nativeStill.clear()
        native.release()
        endHandover()
        if (com.example.nativeplayer.NativeTestFallback.handler === nativeTestFallback) com.example.nativeplayer.NativeTestFallback.handler = null
        if (com.example.nativeplayer.NativeTestFallback.prepareHandler === nativeTestPrepare) com.example.nativeplayer.NativeTestFallback.prepareHandler = null
        mainHandler.removeCallbacks(prepCheck)
        nativePrep = null
        hideFullscreenView()
        webView.keepAlive = false
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeJavascriptInterface(BRIDGE_NAME)
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.destroy()
    }

    // -------------------------------------------------------------------------------------------
    // Setup
    // -------------------------------------------------------------------------------------------

    private fun configureWebView() {
        // Debug builds (and fast builds made with -PwebviewDebug=true): let chrome://inspect /
        // adb + CDP attach to the YouTube pages (testing). Applies to all the app's WebViews.
        if (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        webView.setBackgroundColor(Color.BLACK)
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        webView.keepAlive = viewModel.preferences.value.backgroundPlayEnabled
        // Like an app rather than a browser: no Android scrollbars, no overscroll glow or stretch
        // (the pull-down gestures are the page script's own). The page's CSS side is in shield.js.
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = chromeUserAgent(WebSettings.getDefaultUserAgent(activity))
        }

        webView.addJavascriptInterface(PageBridge(), BRIDGE_NAME)

        if (usesDocumentStartScript) {
            // Runs before any of YouTube's scripts, in every YouTube frame, on every navigation.
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                AdBlockShieldEngine.shieldScript(activity),
                setOf("https://*.youtube.com", "https://youtube.com")
            )
        }

        webView.webViewClient = ShieldWebViewClient()
        webView.webChromeClient = ShieldChromeClient()
    }

    private fun observeViewModel() {
        // Keep the page "visible" in the background only while it has a video or song loaded (so
        // it can play or be resumed from the notification). An idle page (YouTube's start page, or
        // while a download plays) is left to Chromium's normal background throttling.
        // A video whose mini-player was closed does not count (unless it plays again).
        val hasWebMedia = combine(viewModel.videoState, viewModel.playbackSource, viewModel.miniPlayerDismissedFor) { video, source, closed ->
            hasWebMedia(video, source, closed)
        }.distinctUntilChanged()
        activity.lifecycleScope.launch {
            // Saved songs playing in the background rest the held page (no web media), but wake it
            // a few seconds before the last of them ends, so the way back starts on a running page.
            // A video or song paused for 2 minutes in the background rests it too (PageRestRule);
            // every play wakes it first (wakePage).
            combine(
                viewModel.preferences, viewModel.isInPipMode, hasWebMedia, viewModel.playerPageWake, viewModel.playerPageResting
            ) { prefs, pip, media, wake, resting ->
                webView.keepAlive = PageRestRule.keepAlive(pip, prefs.backgroundPlayEnabled, media, resting, wake)
                if (pip) {
                    // As the original app did: make sure Chromium's media pipeline and timers run
                    // in the PiP window.
                    webView.onResume()
                    webView.resumeTimers()
                }
            }.collect { }
        }
        activity.lifecycleScope.launch {
            combine(
                combine(
                    viewModel.pagePreferences, viewModel.isInPipMode, viewModel.appVisible, viewModel.playerPullMode, viewModel.playerPageCovered
                ) { prefs, pip, visible, pull, covered ->
                    { source: PlaybackSource, endHold: String, queued: Boolean, quality: String, full: Boolean, nativeIds: Triple<String, String, String> ->
                        playerConfigJson(prefs, pip, visible, pull, covered, source, endHold, queued, quality, full, nativeIds.first, nativeIds.second, nativeIds.third)
                    }
                },
                // Downloaded songs playing in the page's place: the page stays silent (see shield.js).
                // And the song at whose end the app's player takes over (BackgroundSongsRule): the
                // page stays on it when it ends. The source changes first at the switch, so the page
                // is held before it lets go of the end.
                // And the video the native player has (the experiment): the page strips its streams;
                // and one it gave up while paused that is loaded again: the page keeps it paused.
                combine(viewModel.playbackSource, viewModel.pageEndHold, combine(_nativeVideo, _nativePaused, _nativePrepare) { v, p, r -> Triple(v.orEmpty(), p, r) }) { source, endHold, nativeIds ->
                    Triple(source, endHold, nativeIds)
                },
                // Videos queued in the app: the page leaves the next video to the app.
                viewModel.playQueue.map { it.isNotEmpty() }.distinctUntilChanged(),
                // The quality chosen for the network in use (Wi-Fi / mobile data): re-sent when either changes.
                viewModel.pageQuality,
                // Shown full size (not the floating card or under the mini-player): chips on the video.
                viewModel.playerPageFull
            ) { json, (source, endHold, nativeIds), queued, quality, full ->
                json(source, endHold, queued, quality, full, nativeIds)
            }
                .distinctUntilChanged().collect { pushConfig(it) }
        }
        activity.lifecycleScope.launch {
            viewModel.subscriptionsChanged.collect { runPageCommand("refreshSubscribeButtons()") }
        }
        // The native video player: the app's speed, the whole page in PiP, and paused when a
        // download takes over (each collector in its own coroutine).
        activity.lifecycleScope.launch {
            viewModel.preferences.map { it.playbackSpeed }.distinctUntilChanged().collect { native.setSpeed(it) }
        }
        activity.lifecycleScope.launch {
            viewModel.isInPipMode.collect {
                if (it) dropStill("PiP")
                native.setFill(it)
            }
        }
        // The experiment switched off while a video plays natively: the page's own player takes it
        // at once, at the same point and play state (not a fallback: nothing remembered or counted).
        // Only a change from on to off acts (a cold start's defaults read "off" first).
        activity.lifecycleScope.launch {
            var wasOn: Boolean? = null
            viewModel.preferences.map { it.nativeVideoExperiment }.distinctUntilChanged().collect { on ->
                if (wasOn == true && !on && native.active) native.forceFallback(NativeVideoPlayer.SWITCHED_OFF)
                wasOn = on
            }
        }
        // Out of sight (not PiP): the native player turns its picture off (sound only), as the page
        // drops to its lowest quality.
        activity.lifecycleScope.launch {
            combine(viewModel.appVisible, viewModel.isInPipMode) { visible, pip -> visible || pip }
                .distinctUntilChanged().collect { native.setPictureWanted(it) }
        }
        // Its controls only while they can be seen: the app in front, the player full size (not
        // minimized, the floating card or under the tabs), not PiP. Else they go, and their tick
        // with them (review of round 2, life-5).
        activity.lifecycleScope.launch {
            combine(viewModel.appVisible, viewModel.playerPageFull, viewModel.isInPipMode) { visible, full, pip -> visible && full && !pip }
                .distinctUntilChanged().collect { native.setControlsSeen(it) }
        }
        // SponsorBlock's parts for the native video (the app looks them up for every video): Skip
        // mode only, the modes read live (NativeSponsorRule).
        activity.lifecycleScope.launch {
            combine(viewModel.sponsorSegments, viewModel.preferences.map { it.sponsorSkipEnabled to it.sponsorModes }.distinctUntilChanged()) { s, p -> s to p }
                .collect { (segments, p) -> pushNativeSponsor(segments, p.first, p.second) }
        }
        activity.lifecycleScope.launch {
            viewModel.playbackSource.collect { source -> if (source != PlaybackSource.WEB) native.pause(user = false) }
        }
        activity.lifecycleScope.launch {
            // The page under the tabs (a song minimized, another tab) or shown again: YouTube
            // Music's Up next panel left pulled up goes down (collapseMusicPanel).
            viewModel.playerPageCovered.collect { covered -> collapseMusicPanel(if (covered) "hidden" else "shown") }
        }
        activity.lifecycleScope.launch {
            viewModel.networkOnline.collect { online ->
                if (online) {
                    onNetworkBack()
                    onNetworkBackForMusicPage()
                    // The native video waiting for the network tries again; a handover waiting for it goes on.
                    onNetworkBackForNative()
                }
            }
        }
        activity.lifecycleScope.launch {
            // The Shorts tab came into view: its Short plays and the player waits, paused. An
            // in-page open still looked after (waiting for the network, or not arrived yet) is
            // dropped, or its page would be loaded later and play behind the Short. (No open
            // starts while the tab is in front: opening a video leaves it. A video whose page
            // never came is loaded when it is tapped again: the page answers 'no'.)
            viewModel.shortsShown.collect { shown -> if (shown) openFallback.cancel() }
        }
        activity.lifecycleScope.launch {
            viewModel.likesChanged.collect { runPageCommand("refreshLikeButtons()") }
        }
        activity.lifecycleScope.launch {
            viewModel.sponsorSegments.collect { pushSponsorSegments() }
        }
        activity.lifecycleScope.launch {
            // The Lyrics sheet shows synced lyrics of the song here: the page gets the line times
            // once and reports the line playing when it changes; otherwise nothing is reported.
            viewModel.lyricPageTimes.collect { pushLyricTimes() }
        }
        activity.lifecycleScope.launch {
            // "Show dislike count": the video's estimate, shown by its Dislike button (shield.js).
            // A coroutine of its own: a StateFlow's collect never returns, so a collect after
            // another one in the same block never ran, and a count reached the page only with
            // onPageFinished (never for a video opened in the loaded page, or one turned on there).
            viewModel.playerDislikes.collect { pushDislikes() }
        }
        activity.lifecycleScope.launch {
            // The banner's Undo (the page could not show its own chip).
            viewModel.sponsorUndo.collect { id -> runPageCommand("sponsorUndo(${JSONObject.quote(id)})") }
        }
        activity.lifecycleScope.launch {
            PlaybackCommands.flow.collect { command ->
                // Downloads play in the offline player; it takes the media buttons while active.
                if (viewModel.playbackSource.value != PlaybackSource.WEB) return@collect
                when (command) {
                    // After a video that ended with videos queued (the sleep timer paused at its
                    // end): the next queued video, not the ended one again.
                    PlaybackCommand.PLAY -> if (!viewModel.playQueuedAfterEnd()) play()
                    PlaybackCommand.PAUSE, PlaybackCommand.STOP -> pause()
                    PlaybackCommand.TOGGLE -> if (!viewModel.playQueuedAfterEnd()) togglePlay()
                    // The play queue first; without one, the page's own next video.
                    PlaybackCommand.NEXT -> if (!viewModel.playNextFromQueue()) next()
                    PlaybackCommand.PREVIOUS -> previous()
                }
            }
        }
        activity.lifecycleScope.launch {
            // The notification's seek bar; the page's seeked event then re-anchors its position.
            PlaybackCommands.seeks.collect { ms ->
                if (viewModel.playbackSource.value == PlaybackSource.WEB) seekToMs(ms)
            }
        }
    }

    // -------------------------------------------------------------------------------------------
    // Page script plumbing
    // -------------------------------------------------------------------------------------------

    /**
     * The player page's config from every input it has. One function, every parameter required,
     * for both the collector that follows the inputs and [currentConfigJson]: the latter once left
     * out `endHold`, and each default push (document start, a page load, the PiP echo) then told
     * the page that no song was armed, so YouTube Music moved on at the armed song's end while the
     * app's player also started.
     */
    private fun playerConfigJson(
        prefs: ShieldPreferencesState, pip: Boolean, visible: Boolean, pull: String, covered: Boolean,
        source: PlaybackSource, endHold: String, queued: Boolean, quality: String, full: Boolean, nativeVideo: String,
        nativePaused: String, nativePrepare: String
    ): String = AdBlockShieldEngine.configJson(
        prefs, pip, appVisible = visible, pull = pull, pageShown = !covered,
        // Downloaded songs playing in the page's place: the page stays silent (see shield.js).
        hold = source == PlaybackSource.OFFLINE,
        appQueue = queued, quality = quality, pageFull = full, endHold = endHold, nativeVideo = nativeVideo,
        nativePaused = nativePaused, nativePrepare = nativePrepare
    )

    /** The config now, for a push that is not the collector's (the same as its last, see [playerConfigJson]). */
    private fun currentConfigJson(): String = playerConfigJson(
        viewModel.preferences.value,
        viewModel.isInPipMode.value,
        viewModel.appVisible.value,
        viewModel.playerPullMode.value,
        viewModel.playerPageCovered.value,
        viewModel.playbackSource.value,
        viewModel.pageEndHold.value,
        viewModel.playQueue.value.isNotEmpty(),
        viewModel.pageQuality.value,
        viewModel.playerPageFull.value,
        _nativeVideo.value.orEmpty(),
        _nativePaused.value,
        _nativePrepare.value
    )

    private fun pushConfig(json: String = currentConfigJson()) {
        evaluateAfterWake("window.__streamShield && window.__streamShield.setConfig($json);", null)
    }

    private fun pushSponsorSegments() {
        val segments = viewModel.sponsorSegments.value ?: return
        if (destroyed) return
        val videoId = JSONObject.quote(segments.videoId)
        webView.evaluateJavascript(
            "window.__streamShield && window.__streamShield.setSponsorSegments($videoId, ${segments.json});",
            null
        )
    }

    private fun pushLyricTimes() {
        val times = viewModel.lyricPageTimes.value
        if (times == null) runPageCommand("clearLyricTimes()")
        else runPageCommand("setLyricTimes(${JSONObject.quote(times.videoId)}, ${times.timesJson})")
    }

    /** The page keeps the last few counts by video id, so one sent again (a reload) is harmless. */
    private fun pushDislikes() {
        viewModel.playerDislikes.value?.let { runPageCommand(it.pageCall()) }
    }

    private fun runPageCommand(call: String) =
        evaluateAfterWake("window.__streamShield && window.__streamShield.$call;", null)

    /**
     * Sends [script] to the player page; within [PageRestRule.WAKE_SETTLE_MS] of a wake from rest
     * it waits until then, behind the scripts already waiting, so everything sent around a wake
     * reaches the page in the order sent (review of idea 4, 2: the in-page open, the native
     * player's hand-over, YouTube Music's queue and the config went at once, ahead of commands
     * sent before them).
     */
    private fun evaluateAfterWake(script: String, callback: android.webkit.ValueCallback<String>?) {
        if (destroyed) return
        // Just woken from rest: after Chromium was told the page shows, in the order sent.
        if (settlingCommands > 0 || SystemClock.uptimeMillis() < wakeSettleUntil) {
            settlingCommands++
            mainHandler.postAtTime({
                settlingCommands--
                if (!destroyed) webView.evaluateJavascript(script, callback)
            }, wakeSettleUntil)
            return
        }
        webView.evaluateJavascript(script, callback)
    }

    /** The player page has web media to keep alive in the background (not a closed video, unless it plays). */
    private fun hasWebMedia(video: WebVideoState, source: PlaybackSource, closed: String): Boolean =
        source == PlaybackSource.WEB && video.videoId.isNotBlank() && (video.videoId != closed || video.isPlaying)

    /**
     * Before anything that may start playback on the page: a page resting after a long pause in
     * the background (PageRestRule) is kept alive again at once, before the play is sent; the
     * commands that follow within [PageRestRule.WAKE_SETTLE_MS] wait for Chromium to show it.
     */
    fun wakePage() {
        if (destroyed) return
        val rested = viewModel.playerPageResting.value
        // Read before the wake: the keep-alive collector may run inline when the VM's flag drops
        // (Main.immediate, a call from outside a coroutine), and the page would then count as
        // alive already, so nothing sent next waited for Chromium.
        val was = webView.keepAlive
        viewModel.wakePlayerPage()
        val now = PageRestRule.keepAlive(
            viewModel.isInPipMode.value,
            viewModel.preferences.value.backgroundPlayEnabled,
            hasWebMedia(viewModel.videoState.value, viewModel.playbackSource.value, viewModel.miniPlayerDismissedFor.value),
            resting = false,
            wake = viewModel.playerPageWake.value
        )
        if (now && !was) {
            webView.keepAlive = true   // (may be so already: see above)
            if (!viewModel.appVisible.value) wakeSettleUntil = SystemClock.uptimeMillis() + PageRestRule.WAKE_SETTLE_MS
            // "Woken" only after a rest (review of idea 4, nit 4): a page not kept alive for
            // another reason (downloads or saved songs giving the music back) is only kept alive.
            android.util.Log.i("StreamShield", if (rested) "Player page: woken to play" else "Player page: kept alive to play")
        }
    }

    /** Older WebViews without document-start scripts: inject as early as the callbacks allow. */
    private fun injectFallback(view: WebView?) {
        if (usesDocumentStartScript || view == null) return
        val url = view.url ?: return
        if (!isYouTubeUrl(url)) return
        view.evaluateJavascript(AdBlockShieldEngine.shieldScript(activity), null)
    }

    private var lastPageUrl = ""

    private fun reportPage(view: WebView?, url: String?, loading: Boolean) {
        if (view == null || url == null || url == "about:blank") return
        val previous = lastPageUrl
        lastPageUrl = url
        if (url != previous && isYouTubeVideoPage(previous) && isYouTubeBrowsePage(url)) {
            // Left a video for a channel / results page by a route the page script did not catch:
            // show that page in the browse page and put the video back.
            viewModel.openBrowse(url)
            mainHandler.post { if (!destroyed && webView.canGoBack()) webView.goBack() }
            return
        }
        if (url != previous && previous.isNotBlank() && ShortsTab.shortId(url) != null && ShortsTab.shortId(previous) == null &&
            !viewModel.preferences.value.hideShorts
        ) {
            // Went from a video to a Short by a route the page script did not catch (no link):
            // with "Hide Shorts" off it plays in the Shorts tab, and this page goes back. An
            // in-page open looked after is over (its 1.5 s check would see another video and load it).
            openFallback.cancel()
            viewModel.openVideoUrl(url)
            mainHandler.post { if (!destroyed && webView.canGoBack()) webView.goBack() }
            return
        }
        // The native player's video: the page shows its address; another video's: the page moved
        // on (a video tapped in it, its next one) and the native player lets go. Not for the two
        // addresses above, which are put back (review of round 2, life-3: a Short reached by a
        // route the page script missed let the native video go, and the page, put back on it,
        // played it behind the Shorts tab).
        native.videoId?.let { id ->
            val shown = extractYouTubeVideoId(url)
            if (shown == id) nativePageSeen = true
            else if (shown != null && nativePageSeen) stopNative()
        }
        // Back in the page's history: the pages after this one are still there (a new address,
        // also one pushed by the page, drops them). A search page reached so is not recorded again.
        val revisit = url != previous && view.copyBackForwardList().let { it.currentIndex in 0 until it.size - 1 }
        viewModel.onPageChanged(url, loading, revisit)
    }

    private inner class PageBridge {
        // Called on the WebView's JavaBridge thread.
        @JavascriptInterface
        fun getConfig(): String = currentConfigJson()

        @JavascriptInterface
        fun onAdBlocked(kind: String?) {
            mainHandler.post { viewModel.onAdBlocked() }
        }

        @JavascriptInterface
        fun onState(json: String?) {
            // Read once: the state and the page's copy of the PiP flag.
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val state = parseState(o) ?: return
            val pagePip = o.optBoolean("cfgPip")
            // Captions chosen in YouTube's player: only m.youtube reports carry it (YouTube Music's leave
            // it out, and must not clear it); the last value is kept for the next start.
            if (o.has("cc")) pageCaptions.report(o.optBoolean("cc"))
            mainHandler.post {
                // The page's copy of the PiP flag must match the app's (a lost config update
                // would leave YouTube's own pause refused): send the config again if not.
                if (pagePip != viewModel.isInPipMode.value) pushConfig()
                // The native video experiment: its playing and position over the page's report.
                viewModel.onVideoState(routeReport(state) ?: return@post)
            }
        }

        @JavascriptInterface
        fun onPull(data: String?) {
            val mode = data?.substringBefore(':') ?: return
            val distance = data.substringAfter(':', "").toFloatOrNull() ?: return
            mainHandler.post { viewModel.onWebPull(PullSource.PLAYER, mode, distance) }
        }

        @JavascriptInterface
        fun onPullEnd(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            mainHandler.post {
                viewModel.onWebPullEnd(
                    PullSource.PLAYER,
                    o.optString("mode"),
                    o.optDouble("distance", 0.0).toFloat(),
                    o.optDouble("velocity", 0.0).toFloat(),
                    o.optBoolean("cancelled")
                )
            }
        }

        @JavascriptInterface
        fun onSubscribeTap(json: String?) {
            val channel = parseChannel(json) ?: return
            mainHandler.post { viewModel.onPageSubscribeTap(channel) }
        }

        @JavascriptInterface
        fun isSubscribed(json: String?): Boolean {
            val channel = parseChannel(json) ?: return false
            return viewModel.isChannelSubscribed(channel.id, channel.path)
        }

        /**
         * YouTube's Like / Dislike tapped: {videoId, kind: "like" | "dislike"}; on YouTube Music
         * also the song's title, channel, channelId and lengthSec when the page has its player response.
         */
        @JavascriptInterface
        fun onLikeTap(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val videoId = o.optString("videoId")
            val kind = o.optString("kind")
            val song = StreamShieldViewModel.TappedSong(
                title = o.optString("title"),
                channel = o.optString("channel"),
                channelId = o.optString("channelId"),
                lengthSec = o.optInt("lengthSec")
            )
            mainHandler.post { viewModel.onPageLikeTap(videoId, kind, song) }
        }

        /** "like", "dislike" or "" for the page's Like buttons. */
        @JavascriptInterface
        fun likeState(videoId: String?): String = viewModel.pageLikeState(videoId.orEmpty())

        /** Where a video tapped in the page continues (seconds, 0: the start; ResumeRule). */
        @JavascriptInterface
        fun resumeAt(videoId: String?): Int = viewModel.resumeAtFor(videoId.orEmpty())

        /**
         * A pull below the video asks for full screen upright (the page presses YouTube's own
         * full-screen button right after): kept here, read when the full-screen view arrives.
         */
        @JavascriptInterface
        fun onUprightFullscreen(data: String?) {
            uprightFullscreenAt = SystemClock.uptimeMillis()
        }

        /** A touch went down below the video on a video page at its top, with no panel open. */
        @JavascriptInterface
        fun onUprightCandidate(data: String?) {
            uprightCandidateAt = SystemClock.uptimeMillis()
        }

        /**
         * A touch went down on YouTube Music's song screen above the progress bar, with nothing
         * pulled up over the player and no menu open: a swipe down from it may minimize the song
         * ([MusicSwipe]). Parsed here (bridge thread); read on the main thread at the drag.
         */
        @JavascriptInterface
        fun onMusicSwipeCandidate(data: String?) {
            val top = MusicSwipe.barTopOf(data) ?: return
            musicSwipeBarTopDp = top
            musicSwipeCandidateAt = SystemClock.uptimeMillis()
        }

        /** The page has drawn its layout after entering ("1") or leaving ("0") full screen. */
        @JavascriptInterface
        fun onFullscreenLaidOut(data: String?) {
            val entered = data == "1"
            mainHandler.post {
                if (entered) mainHandler.postDelayed({ revealFullscreen() }, REVEAL_SETTLE_MS) else upright.pageReady()
            }
        }

        /** YouTube's related list for a video this page opened (Home's For you); parsed on this thread. */
        @JavascriptInterface
        fun onRelatedList(json: String?) {
            viewModel.onRelatedList(json ?: return)
        }

        /** The ✦ (Ask) button under a video was tapped (Ask on in Settings). */
        @JavascriptInterface
        fun onAsk(videoId: String?) {
            val id = videoId?.trim().orEmpty()
            if (id.isNotEmpty()) mainHandler.post { viewModel.openAsk(id) }
        }

        /** The video's captions for Ask ({videoId, lang, lines}); parsed on this thread. */
        @JavascriptInterface
        fun onAskTranscript(json: String?) {
            viewModel.onAskTranscript(json ?: return)
        }

        /** YouTube Music's queue for a song (for the Music tab's For you); parsed on this thread. */
        @JavascriptInterface
        fun onMusicQueue(json: String?) {
            viewModel.onMusicQueue(json ?: return)
        }

        /**
         * Songs the app put into YouTube Music's queue that it did not take (shield.js
         * musicQueueAdd: the queue did not grow; JSON {n, at, rest}).
         */
        @JavascriptInterface
        fun onMusicQueueFailed(json: String?) {
            val rest = runCatching { JSONObject(json.orEmpty()).optBoolean("rest") }.getOrDefault(false)
            mainHandler.post { viewModel.onMusicQueueFailed(rest) }
        }

        /** YouTube Music's songs from the current one on (up-next cache, offline switch). */
        @JavascriptInterface
        fun onMusicUpcoming(json: String?) {
            viewModel.onMusicUpcoming(json ?: return)
        }

        /** A YouTube Music song's own title, artist and Lyrics tab (Synced lyrics on); parsed on this thread. */
        @JavascriptInterface
        fun onLyricsInfo(json: String?) {
            viewModel.onLyricsInfo(json ?: return)
        }

        /** The line playing in the Lyrics sheet's song ({videoId, index}), sent only when it changes. */
        @JavascriptInterface
        fun onLyricLine(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val id = o.optString("videoId")
            val index = o.optInt("index", -1)
            mainHandler.post { viewModel.onLyricLine(id, index) }
        }

        /** A video's category and keywords, once it plays (topic chips on Home). */
        @JavascriptInterface
        fun onVideoTopics(json: String?) {
            viewModel.onVideoTopics(json ?: return)
        }

        /** Channel pictures from the page's lists ({channelId: url}), for the app's cards. */
        @JavascriptInterface
        fun onChannelAvatars(json: String?) {
            viewModel.onChannelAvatars(json ?: return)
        }

        @JavascriptInterface
        fun onResumeResult(result: String?) {
            val resume = lastResume ?: return
            mainHandler.post { handleResumeResult(result == "ok", resume.first, resume.second) }
        }

        @JavascriptInterface
        fun onSpeedChanged(speed: String?) {
            val value = speed?.toFloatOrNull() ?: return
            mainHandler.post { viewModel.setPlaybackSpeed(value) }
        }

        /** The YouTube logo in m.youtube's top bar was tapped: show the app's Home tab. */
        @JavascriptInterface
        fun onHomeLogo(url: String?) {
            mainHandler.post { viewModel.onHomeLogoTapped() }
        }

        /** YouTube Music's ⌄ on the song's page, stopped by the page: what Back does ([MusicMinimize]). */
        @JavascriptInterface
        fun onMusicMinimize(url: String?) {
            mainHandler.post {
                // Tapped while a swipe takes the song screen down: the swipe minimizes it itself.
                if (!musicSwipeCommitted()) this@BrowserController.minimizeMusic()
            }
        }

        /** "Share" in YouTube's top-right menu: the page's link to Android's share sheet. */
        @JavascriptInterface
        fun onShareLink(url: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post { sharePageLink(activity, url) }
        }

        /** A channel / playlist / search link on the video page: open it in the browse page. */
        @JavascriptInterface
        fun onOpenBrowse(url: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post { viewModel.openBrowse(url) }
        }

        /**
         * A Short tapped on a video page (the Shorts shelf under videos) while "Hide Shorts" is
         * off: it plays in the Shorts tab, not in this page (shield.js reports only Shorts here).
         */
        @JavascriptInterface
        fun onOpenVideo(url: String?) {
            if (url.isNullOrBlank() || ShortsTab.shortId(url) == null) return
            mainHandler.post { viewModel.openVideoUrl(url) }
        }

        /**
         * YouTube Music's "Save to playlist" (a song as JSON): the app's sheet of music playlists.
         * m.youtube's player page sends none.
         */
        @JavascriptInterface
        fun onSaveVideo(song: String?) {
            val target = parseMusicSave(song) ?: return
            mainHandler.post { viewModel.onMusicSave(target) }
        }

        /** A SponsorBlock segment was skipped, muted or undone ([SponsorEvent], JSON). */
        @JavascriptInterface
        fun onSponsorSkipped(json: String?) {
            val event = SponsorEvent.parse(json) ?: return
            mainHandler.post { viewModel.onSponsorEvent(event) }
        }

        /** YouTube refused the video on the page with its bot check ({videoId, how, reason, url}). */
        @JavascriptInterface
        fun onBotCheck(json: String?) {
            val notice = BotCheck.parse(json) ?: return
            mainHandler.post { viewModel.onBotCheck(notice) }
        }

        /** A video or song opened inside the page did not arrive ({videoId, why, ms}): it is loaded instead. */
        @JavascriptInterface
        fun onOpenFailed(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val id = o.optString("videoId")
            if (id.isBlank()) return
            val why = o.optString("why")
            val ms = o.optLong("ms")
            mainHandler.post { onInPageOpenFailed(id, why, ms) }
        }

        /** The page of an open reported failed ([onOpenFailed]) came after all ({videoId}). */
        @JavascriptInterface
        fun onOpenArrived(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val id = o.optString("videoId")
            if (id.isBlank()) return
            mainHandler.post { onInPageOpenArrived(id) }
        }
    }

    /** Loads the page again after a network error (a Wi-Fi to mobile data hop), see [PageLoadRetry]. */
    private val loadRetry by lazy {
        PageLoadRetry(webView, viewModel.networkOnline, activity.lifecycleScope, beforeLoad = ::wakePage, stillWanted = ::pageStillWanted)
    }

    /**
     * A failed page may be loaded again by itself: a video or song only while it still wants to
     * play ([stillWanted]: not closed, no download instead, the Shorts tab not in front); another
     * page (YouTube Music's home) while the Shorts tab is not in front.
     */
    private fun pageStillWanted(url: String): Boolean {
        val id = extractYouTubeVideoId(url)
        return if (id == null) !viewModel.shortsShown.value else stillWanted(id)
    }

    /**
     * A page whose load failed on the network and that waits to be loaded again (WebView's error
     * page is showing): the app covers it with its own notice (NoConnectionMessage).
     */
    val loadFailure: StateFlow<PageLoadRetry.Failure?> get() = loadRetry.failure

    /** The notice's Retry: loads the failed page again now. */
    fun retryFailedLoad() = loadRetry.retry()

    private inner class ShieldWebViewClient : WebViewClient() {
        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
            super.onReceivedError(view, request, error)
            if (request?.isForMainFrame == true && error != null) loadRetry.onMainFrameError(request.url.toString(), error.errorCode)
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
            blockedRequestResponse(request, viewModel)

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val scheme = request?.url?.scheme ?: return false
            // YouTube's "open in app" links (intent://, vnd.youtube://) would fail with an error page.
            return scheme != "http" && scheme != "https"
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            loadRetry.onPageStarted(url)
            reportPage(view, url, loading = true)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            super.onPageCommitVisible(view, url)
            injectFallback(view)
            pushConfig()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            loadRetry.onPageFinished(url)
            injectFallback(view)
            pushConfig()
            pushSponsorSegments()
            // A loaded page starts without them (YouTube Music after a reload).
            if (viewModel.lyricPageTimes.value != null) pushLyricTimes()
            pushDislikes()
            reportPage(view, url, loading = false)
            resumeAfterReload?.let { (id, pos) ->
                resumeAfterReload = null
                lastResume = id to pos
                runPageCommand("resumeMusic(${JSONObject.quote(id)}, $pos)")
            }
            seekAfterLoad?.let { (id, pos) ->
                seekAfterLoad = null
                runPageCommand("seekWhenReady(${JSONObject.quote(id)}, $pos)")
            }
            if (autoStartAfterLoad) {
                autoStartAfterLoad = false
                runPageCommand("autoStart()")
            }
            startSongAfterLoad?.let { id ->
                // Not on the error page of a failed load (PageLoadRetry loads it again).
                if (!loadRetry.pending && extractYouTubeVideoId(url.orEmpty()) == id) {
                    startSongAfterLoad = null
                    runPageCommand("startWhenReady(${JSONObject.quote(id)})")
                }
            }
            queueAfterLoad?.let { request ->
                // The page waits until the song plays with its queue, then adds the rest.
                if (!loadRetry.pending && RequestFilter.hostOf(url.orEmpty()) == "music.youtube.com") {
                    queueAfterLoad = null
                    sendMusicQueueAdd(request)
                }
            }
            releaseHeldQueueAdds(url)
            autoStartVideo?.let { id ->
                // A queued video whose page was loaded (not opened inside the page): with the
                // screen off or in PiP nobody taps it, so it is started as after autoplay. On
                // screen YouTube starts a loaded video itself.
                if (!loadRetry.pending && extractYouTubeVideoId(url.orEmpty()) == id) {
                    autoStartVideo = null
                    if (!viewModel.appVisible.value || viewModel.isInPipMode.value) runPageCommand("autoStart('app queue')")
                }
            }
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            reportPage(view, url, loading = false)
        }
    }

    private inner class ShieldChromeClient : WebChromeClient() {
        /**
         * YouTube Music sometimes asks to stay on the page ("Changes you made may not be saved")
         * when the app opens another song. WebView then shows its own dialog and the page waits
         * for an answer: in the background nobody sees it and the song never starts (found
         * 2026-12-22 on mobile data). The app always moves on, as the YouTube apps do.
         */
        override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
            result?.confirm()
            return true
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null) return
            // The native player shows the video: the page's full screen would show its own empty
            // player (no streams) over the native picture, with the sound behind it. Refused (the
            // page leaves full screen); full screen for the native player is Stage 1.
            if (native.active) {
                android.util.Log.i("StreamShield", "Native video: ${native.videoId} page full screen refused")
                callback?.onCustomViewHidden()
                return
            }
            if (fullscreenView != null) {
                callback?.onCustomViewHidden()
                return
            }
            showFullscreenView(view, callback)
        }

        override fun onHideCustomView() {
            hideFullscreenView()
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            super.onReceivedTitle(view, title)
            reportPage(view, view?.url, loading = view?.progress?.let { it < 100 } ?: false)
        }

        // Without this WebView draws a grey play-button placeholder before videos load.
        override fun getDefaultVideoPoster(): Bitmap =
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    // -------------------------------------------------------------------------------------------
    // Fullscreen video
    // -------------------------------------------------------------------------------------------

    private fun showFullscreenView(view: View, callback: WebChromeClient.CustomViewCallback?) {
        val decor = activity.window.decorView as? FrameLayout ?: run {
            callback?.onCustomViewHidden()
            return
        }
        fullscreenView = view
        fullscreenCallback = callback
        view.setBackgroundColor(Color.BLACK)
        // A downward swipe on the video leaves full screen, as in the YouTube app.
        val holder = FullscreenDragLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            onExit = { exitFullscreen() }
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        fullscreenHolder = holder
        decor.addView(
            holder,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        mainHandler.removeCallbacks(uprightTimeout)
        // Coming from the move into upright full screen: the page's first full-screen frames still
        // show it as it was, so the still of the video stays over them until it is laid out.
        if (upright.active) {
            val rect = upright.holeRect()
            val cover = StillCover(activity, enterStill, rect)
            holder.addView(cover, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            stillCover = cover
            mainHandler.postDelayed(revealTimeout, REVEAL_TIMEOUT_MS)
        }
        enterStill = null

        WindowCompat.getInsetsController(activity.window, decor).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val video = viewModel.videoState.value
        val portraitVideo = video.videoWidth in 1 until video.videoHeight
        // Upright full screen (a pull below the video): the screen stays as the phone is held.
        val upright = SystemClock.uptimeMillis() - uprightFullscreenAt < UPRIGHT_WINDOW_MS
        uprightFullscreenAt = 0L
        uprightShown = upright
        activity.requestedOrientation = if (portraitVideo || upright) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        // Re-register so this callback is the most recent one and wins over Compose BackHandlers.
        fullscreenBackCallback.remove()
        activity.onBackPressedDispatcher.addCallback(activity, fullscreenBackCallback)
        fullscreenBackCallback.isEnabled = true
    }

    private fun hideFullscreenView() {
        val view = fullscreenView ?: return
        // Upright full screen left on an upright screen: the page moves back from the middle.
        val decor = activity.window.decorView
        val moveBack = uprightShown && !viewModel.isInPipMode.value && decor.height > decor.width && !destroyed
        if (moveBack) upright.reverse(view.translationY, exitStill)
        exitStill = null
        mainHandler.removeCallbacks(revealTimeout)
        stillCover = null
        uprightShown = false
        fullscreenView = null
        fullscreenCallback = null
        (view.parent as? ViewGroup)?.removeView(view)
        fullscreenHolder?.let { (it.parent as? ViewGroup)?.removeView(it) }
        fullscreenHolder = null

        WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        fullscreenBackCallback.isEnabled = false
        runPageCommand("nudgeLayout()")
    }

    companion object {
        private const val BRIDGE_NAME = "StreamShieldBridge"

        /** [showFullscreenView]: a full-screen view this soon after the page's upright request is upright. */
        private const val UPRIGHT_WINDOW_MS = 2_000L
        /** No full screen this long after the move: the page slides back. */
        private const val UPRIGHT_TIMEOUT_MS = 1_500L
        /** After the page says it is laid out for full screen, a little more (it reaches the screen). */
        private const val REVEAL_SETTLE_MS = 60L
        private const val REVEAL_TIMEOUT_MS = 900L
        private const val COVER_FADE_MS = 150L
        private const val TAP_MS = 40L

        /** [open]: an in-page open whose address has not changed by then is loaded instead. */
        private const val IN_PAGE_FALLBACK_MS = 1_500L

        /** A take-over's page reports of its video are dropped at most this long while its answer is awaited (ms). */
        private const val TAKE_OVER_REPORTS_MS = 5_000L

        /**
         * The native video ended: if the page has not moved on by itself within this long, the app
         * opens the next video (as the page's own end-of-video advance waits a moment).
         */
        const val NATIVE_AUTOPLAY_DELAY_MS = 3_000L

        /**
         * SponsorBlock's segments as the page gets them (`[{"s":start,"e":end,"c":category,"a":action}]`,
         * SponsorBlockClient.segmentsToJson) for the native player's skips; unreadable: none.
         */
        fun parseSponsorJson(json: String): List<com.example.nativeplayer.NativeSponsorRule.Segment> = try {
            val array = org.json.JSONArray(json)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                com.example.nativeplayer.NativeSponsorRule.Segment(o.optDouble("s", 0.0), o.optDouble("e", 0.0), o.optString("c"), o.optString("a"))
            }
        } catch (_: Exception) {
            emptyList()
        }

        /** [musicQueueAdd]: a Play next held for a loading page is dropped after this long. */
        private const val HELD_QUEUE_ADD_MS = 60_000L

        /**
         * [musicQueueAdd]'s choice for the player page at [url], loaded to [progress] % with a
         * network retry [retrying] or not: no YouTube Music page refuses (the songs play instead), a
         * YouTube Music page still loading or waiting to be loaded again holds them until it has
         * finished, a loaded one takes them.
         */
        fun musicQueueStep(url: String?, progress: Int, retrying: Boolean): MusicQueueStep = when {
            RequestFilter.hostOf(url.orEmpty()) != "music.youtube.com" -> MusicQueueStep.REFUSE
            progress < 100 || retrying -> MusicQueueStep.HOLD
            else -> MusicQueueStep.SEND
        }

        /**
         * [preconnect]: no-cors requests with the site's cookies, so they use the same pool of
         * connections as the pages (a request without credentials would open separate ones).
         */
        private const val PRECONNECT_JS =
            "['https://m.youtube.com/generate_204','https://music.youtube.com/generate_204']" +
                ".forEach(function(u){try{fetch(u,{mode:'no-cors',credentials:'include',cache:'no-store'})" +
                ".catch(function(){});}catch(e){}});"

        /**
         * The song YouTube Music's "Save to playlist" was tapped for (shield.js: JSON with id,
         * title, artist, channelId, dur; a bare id also works). Null without a valid id.
         */
        fun parseMusicSave(song: String?): com.example.ui.DownloadTarget? {
            val text = song?.trim().orEmpty()
            if (text.isEmpty()) return null
            val o = if (text.startsWith("{")) runCatching { JSONObject(text) }.getOrNull() ?: return null else JSONObject().put("id", text)
            val id = o.optString("id")
            if (!Regex("^[A-Za-z0-9_-]{11}$").matches(id)) return null
            return com.example.ui.DownloadTarget(
                videoId = id,
                title = o.optString("title").trim().take(300),
                channelName = o.optString("artist").trim().take(200),
                channelId = o.optString("channelId").takeIf { it.startsWith("UC") }.orEmpty(),
                durationSec = o.optInt("dur", 0).coerceIn(0, 24 * 3600),
                isMusic = true,
                fromMusicTab = true
            )
        }

        fun isYouTubeUrl(url: String): Boolean {
            val host = RequestFilter.hostOf(url) ?: return false
            return host == "youtube.com" || host.endsWith(".youtube.com")
        }

        /**
         * WebView's default UA marks itself as a WebView ("; wv", "Version/4.0"), which makes
         * YouTube serve "open the app" prompts and older layouts. Present as the matching Chrome.
         */
        fun chromeUserAgent(defaultUa: String): String {
            return defaultUa
                .replace("; wv)", ")")
                .replace(Regex(" Build/[^;)]+"), "")
                .replace(" Version/4.0", "")
        }

        /**
         * "Share" in YouTube's top-right menu (the page script renames its "Open App" item):
         * Android's share sheet with the page's link (see [ShareLinkRule]).
         */
        fun sharePageLink(context: Context, url: String) {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, ShareLinkRule.canonical(url))
            try {
                context.startActivity(Intent.createChooser(send, null))
            } catch (_: Exception) {
            }
        }

        /** {id, path, name} from the page script's Subscribe button. */
        fun parseChannel(json: String?): PageChannel? {
            if (json.isNullOrBlank()) return null
            return try {
                val o = JSONObject(json)
                PageChannel(o.optString("id"), o.optString("path"), o.optString("name"))
            } catch (_: Exception) {
                null
            }
        }

        internal fun parseState(o: JSONObject): WebVideoState? {
            return try {
                WebVideoState(
                    videoId = o.optString("videoId"),
                    url = o.optString("url"),
                    title = o.optString("title"),
                    channel = o.optString("channel"),
                    durationSec = o.optInt("duration"),
                    isPlaying = o.optBoolean("playing"),
                    adPlaying = o.optBoolean("ad"),
                    videoWidth = o.optInt("width"),
                    videoHeight = o.optInt("height"),
                    loadMs = o.optInt("loadMs", -1),
                    startMs = o.optInt("startMs", -1),
                    adMs = o.optInt("adMs"),
                    adsPruned = o.optInt("pruned"),
                    pipBlockedPauses = o.optInt("pipBlocked"),
                    pipSystemPauses = o.optInt("pipSystem"),
                    pipStalls = o.optInt("pipStalls"),
                    channelId = o.optString("channelId"),
                    lengthSec = o.optInt("lengthSec"),
                    viewCount = o.optLong("views"),
                    category = o.optString("category"),
                    positionSec = o.optInt("pos"),
                    anchorMs = o.optLong("anchorMs", -1L),
                    anchorAt = o.optLong("anchorAt"),
                    anchorRate = o.optDouble("anchorRate", 0.0).toFloat(),
                    isLive = o.optBoolean("live"),
                    ended = o.optBoolean("ended"),
                    frameShown = o.optBoolean("frame"),
                    timersBoosted = o.optInt("boosted"),
                    tapFixes = o.optInt("tapFix"),
                    tapFixTop = o.optString("tapTop"),
                    autoAdvance = o.optString("adv"),
                    autoAdvanceAt = o.optLong("advAt"),
                    stallAt = o.optLong("stallAt"),
                    pageUserPaused = o.optBoolean("up"),
                    freshLoad = o.optBoolean("fresh"),
                    domMs = o.optInt("domMs", -1),
                    controlsMs = o.optInt("ctlMs", -1),
                    pageMs = o.optInt("listMs", -1),
                    qualityAsked = o.optString("qAsk"),
                    qualityLow = o.optBoolean("qLow"),
                    qualityNow = o.optString("qNow"),
                    qualityLowStalls = o.optInt("qStall"),
                    qualityReleased = o.optBoolean("qRel"),
                    lastLowQuality = o.optString("qLowQ"),
                    lastLowMs = o.optLong("qLowMs"),
                    musicAudio = o.optString("aud"),
                    artUrl = o.optString("art")
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
