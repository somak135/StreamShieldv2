package com.example.browser

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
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
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.data.isYouTubeBrowsePage
import com.example.data.isYouTubeVideoPage
import com.example.engine.AdBlockShieldEngine
import com.example.engine.RequestFilter
import com.example.ui.ShortsCommand
import com.example.ui.ShortsTab
import com.example.ui.StreamShieldViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The third WebView: the Shorts tab ([ShortsTab]), YouTube's own Shorts player
 * (m.youtube.com/shorts) with the page script in its 'shorts' role. Made the first time the tab
 * is shown and let go when it is not used ([RELEASE_AFTER_MS] off the tab or in the background
 * with the tab in front, at once when the app is put away on another tab, "Hide Shorts" turned
 * on), so people who never open the tab pay nothing for it; a page let go starts again at the
 * Short it was on. A plain WebView: Android pauses it with the app, and the tab pauses it
 * whenever it is out of view, so Shorts never play in the background, in picture-in-picture or
 * the notification. Videos, channels and searches opened from a Short go to the player page and
 * the browse page; the YouTube app keeps Shorts apart from its main player the same way.
 * Playing a Short records nothing (no history, play log or For you seed); Like, Dislike, Save
 * and Subscribe go to the app's library as on video pages, so a liked Short counts like any
 * liked video there.
 */
@SuppressLint("SetJavaScriptEnabled")
class ShortsPageController(
    private val activity: ComponentActivity,
    private val viewModel: StreamShieldViewModel
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val usesDocumentStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private var destroyed = false

    private val _webView = MutableStateFlow<WebView?>(null)
    /** The page's WebView while there is one (the Shorts screen shows it); null until first used. */
    val webView: StateFlow<WebView?> = _webView.asStateFlow()

    /** The app's own Shorts the page puts first (read by the page at its start: getConfig). */
    @Volatile
    private var queue: List<String> = emptyList()
    /** The Short on screen (the page reports it); the page starts there again after a release. */
    @Volatile
    private var currentShortId: String? = null
    /** A Short asked for while the page was being made or loaded: opened once it can be. */
    private var pendingOpen: String? = null
    private var startJob: Job? = null
    /** The page's own coroutines (its load retries), ended with it. */
    private var pageScope: CoroutineScope? = null
    /** Off the tab, or in the background with the tab in front, the page goes after a while. */
    private val releaseLater = Runnable { if (!viewModel.shortsShown.value || !viewModel.appVisible.value) release() }

    init {
        activity.lifecycleScope.launch {
            viewModel.shortsShown.collect { shown ->
                mainHandler.removeCallbacks(releaseLater)
                if (shown) {
                    ensurePage()
                    _webView.value?.onResume()
                } else {
                    // Nothing runs while it is out of view (its page script sees it hidden).
                    _webView.value?.onPause()
                    if (_webView.value != null) mainHandler.postDelayed(releaseLater, RELEASE_AFTER_MS)
                }
            }
        }
        activity.lifecycleScope.launch {
            viewModel.shortsCommands.collect { command ->
                when (command) {
                    ShortsCommand.PLAY_SHORTS -> runPageCommand("play()")
                    ShortsCommand.PAUSE_SHORTS -> runPageCommand("pause()")
                    ShortsCommand.PAUSE_PLAYER -> Unit
                }
            }
        }
        activity.lifecycleScope.launch { viewModel.shortsOpenRequests.collect { url -> open(url) } }
        activity.lifecycleScope.launch { viewModel.shortsReleaseRequests.collect { release() } }
        activity.lifecycleScope.launch {
            combine(viewModel.pagePreferences, viewModel.appVisible, viewModel.shortsActive) { _, _, _ -> currentConfigJson() }
                .distinctUntilChanged().collect { pushConfig(it) }
        }
        activity.lifecycleScope.launch { viewModel.subscriptionsChanged.collect { runPageCommand("refreshSubscribeButtons()") } }
        activity.lifecycleScope.launch { viewModel.likesChanged.collect { runPageCommand("refreshLikeButtons()") } }
        // "Show dislike count": the Short's estimate, under the app's Dislike (shield.js, by video id).
        activity.lifecycleScope.launch { viewModel.shortsDislikes.collect { pushDislikes() } }
    }

    private fun pushDislikes() {
        viewModel.shortsDislikes.value?.let { runPageCommand(it.pageCall()) }
    }

    /** Makes the page and loads the feed, unless it is there already. */
    private fun ensurePage() {
        if (destroyed || _webView.value != null || startJob?.isActive == true) return
        startJob = activity.lifecycleScope.launch {
            val (url, start) = viewModel.shortsStart(currentShortId)
            if (destroyed || !viewModel.shortsShown.value && pendingOpen == null) return@launch
            queue = start
            val view = createWebView()
            _webView.value = view
            view.loadUrl(pendingOpen?.let(::shortUrl) ?: url)
            pendingOpen = null
        }
    }

    /** Shows the Short [url] (another Short opened from a list, a page or a link). */
    fun open(url: String) {
        if (destroyed) return
        val target = shortUrl(url)
        val view = _webView.value
        if (view == null) {
            pendingOpen = target
            ensurePage()
            return
        }
        // Inside the loaded page when it can (no reload), as the player page opens videos.
        view.evaluateJavascript(
            "window.__streamShield && window.__streamShield.openInPage ? window.__streamShield.openInPage(${JSONObject.quote(target)}) : 'no'"
        ) { result ->
            if (destroyed || _webView.value !== view) return@evaluateJavascript
            when (result?.trim('"')) {
                "ok", "same" -> runPageCommand("play()")
                else -> view.loadUrl(target)
            }
        }
    }

    /** Back on the Shorts tab: a panel open over the Short closes ([done] true), else [done] false. */
    fun back(done: (Boolean) -> Unit) {
        val view = _webView.value
        if (destroyed || view == null) {
            done(false)
            return
        }
        view.evaluateJavascript("window.__streamShield && window.__streamShield.shortsBack ? window.__streamShield.shortsBack() : false") { result ->
            done(result == "true")
        }
    }

    /** Lets the page go (it is made again, at the Short it was on, when the tab shows next). */
    fun release() {
        mainHandler.removeCallbacks(releaseLater)
        startJob?.cancel()
        startJob = null
        val view = _webView.value ?: return
        _webView.value = null
        destroyView(view)
        viewModel.onShortsReleased()
    }

    /**
     * The app went to the background: with another tab shown, the page is let go at once; with
     * the Shorts tab in front, after [RELEASE_AFTER_MS] (a quick look at another app keeps the
     * Short where it was; a page left for longer does not keep its memory for the app's life).
     */
    fun onAppHidden() {
        _webView.value?.onPause()
        if (!viewModel.shortsShown.value) {
            release()
        } else if (_webView.value != null) {
            mainHandler.removeCallbacks(releaseLater)
            mainHandler.postDelayed(releaseLater, RELEASE_AFTER_MS)
        }
    }

    fun onAppShown() {
        if (!viewModel.shortsShown.value) return
        mainHandler.removeCallbacks(releaseLater)
        // Let go in the background: made again at the Short it was on.
        if (_webView.value == null) ensurePage() else _webView.value?.onResume()
    }

    /**
     * Android asks for memory back. On Android 14 and later only UI_HIDDEN and BACKGROUND
     * arrive (the app put away), so this mostly repeats [onAppHidden]: the page goes unless the
     * tab is in front (that one goes after [RELEASE_AFTER_MS] in the background).
     */
    fun onTrimMemory() {
        if (!viewModel.shortsShown.value) release()
    }

    /**
     * The app's theme changed ([YouTubePageTheme]): YouTube's sheets and panels on the page are
     * drawn in the theme of its load, so a loaded page loads again at the Short it is on.
     */
    fun onPageThemeChanged() {
        val view = _webView.value ?: return
        if (destroyed) return
        val url = view.url.orEmpty()
        if (url.isBlank() || url == "about:blank") return
        view.loadUrl(currentShortId?.let { "${ShortsTab.FEED_URL}/$it" } ?: url)
    }

    fun destroy() {
        if (destroyed) return
        release()
        destroyed = true
    }

    private fun destroyView(view: WebView) {
        pageScope?.cancel()
        pageScope = null
        lastGuardedUrl = ""
        (view.parent as? ViewGroup)?.removeView(view)
        view.removeJavascriptInterface(BRIDGE_NAME)
        view.stopLoading()
        view.loadUrl("about:blank")
        view.destroy()
    }

    private fun shortUrl(url: String): String =
        ShortsTab.shortId(url)?.let { "${ShortsTab.FEED_URL}/$it" } ?: ShortsTab.FEED_URL

    private fun createWebView(): WebView {
        val view = WebView(activity)
        view.setBackgroundColor(Color.BLACK)
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // As in the other pages: no Android scrollbars, no overscroll glow or stretch.
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Shorts start as they come into view, as in the YouTube app.
            mediaPlaybackRequiresUserGesture = false
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = BrowserController.chromeUserAgent(WebSettings.getDefaultUserAgent(activity))
        }
        view.addJavascriptInterface(Bridge(), BRIDGE_NAME)
        if (usesDocumentStartScript) {
            WebViewCompat.addDocumentStartJavaScript(
                view,
                AdBlockShieldEngine.shieldScript(activity),
                setOf("https://*.youtube.com", "https://youtube.com")
            )
        }
        val scope = CoroutineScope(activity.lifecycleScope.coroutineContext + SupervisorJob(activity.lifecycleScope.coroutineContext[Job]))
        pageScope = scope
        view.webViewClient = Client(view, scope)
        view.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

            // Never a "leave this page?" dialog that holds the page (see BrowserController).
            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                result?.confirm()
                return true
            }
        }
        return view
    }

    private fun currentConfigJson(): String =
        AdBlockShieldEngine.configJson(
            viewModel.preferences.value,
            inPip = false,
            role = ROLE,
            appVisible = viewModel.appVisible.value,
            pageShown = viewModel.shortsActive.value,
            shortsQueue = queue
        )

    private fun pushConfig(json: String = currentConfigJson()) {
        val view = _webView.value ?: return
        if (destroyed) return
        view.evaluateJavascript("window.__streamShield && window.__streamShield.setConfig($json);", null)
    }

    private fun runPageCommand(call: String) {
        val view = _webView.value ?: return
        if (destroyed) return
        view.evaluateJavascript("window.__streamShield && window.__streamShield.$call;", null)
    }

    private fun injectFallback(view: WebView?) {
        if (usesDocumentStartScript || view == null) return
        val url = view.url ?: return
        if (!BrowserController.isYouTubeUrl(url)) return
        view.evaluateJavascript(AdBlockShieldEngine.shieldScript(activity), null)
    }

    private var lastGuardedUrl = ""

    /**
     * The page left the Shorts by a route the page script did not catch (YouTube's search pill
     * under a Short is a button): a video goes to the player page, a channel or a search to the
     * browse page, and this page goes back to its Short.
     */
    private fun guardUrl(view: WebView, url: String?) {
        if (url == null || url == "about:blank" || !BrowserController.isYouTubeUrl(url)) return
        if (ShortsTab.isShortsUrl(url)) {
            lastGuardedUrl = ""
            return
        }
        if (url == lastGuardedUrl) return
        lastGuardedUrl = url
        when {
            isYouTubeVideoPage(url) -> viewModel.openVideoUrl(url)
            isYouTubeBrowsePage(url) -> viewModel.openBrowse(url)
            else -> return
        }
        mainHandler.post { if (!destroyed && _webView.value === view && view.canGoBack()) view.goBack() }
    }

    private inner class Bridge {
        // Called on the WebView's JavaBridge thread.
        @JavascriptInterface
        fun getConfig(): String = currentConfigJson()

        /** Ad entries taken out of the Shorts feed count as blocked ads, as elsewhere. */
        @JavascriptInterface
        fun onAdBlocked(kind: String?) {
            mainHandler.post { viewModel.onAdBlocked() }
        }

        /** The Short on screen and whether it plays (no history, notification or PiP for Shorts). */
        @JavascriptInterface
        fun onState(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val state = BrowserController.parseState(o) ?: return
            if (state.videoId.isNotBlank()) currentShortId = state.videoId
            mainHandler.post { viewModel.onShortsState(state) }
        }

        @JavascriptInterface
        fun onSubscribeTap(json: String?) {
            val channel = BrowserController.parseChannel(json) ?: return
            mainHandler.post { viewModel.onPageSubscribeTap(channel) }
        }

        @JavascriptInterface
        fun isSubscribed(json: String?): Boolean {
            val channel = BrowserController.parseChannel(json) ?: return false
            return viewModel.isChannelSubscribed(channel.id, channel.path)
        }

        /** Like / Dislike under a Short: kept in the app's library, as on video pages. */
        @JavascriptInterface
        fun onLikeTap(json: String?) {
            val o = try { JSONObject(json ?: return) } catch (_: Exception) { return }
            val videoId = o.optString("videoId")
            val kind = o.optString("kind")
            mainHandler.post { viewModel.onPageLikeTap(videoId, kind) }
        }

        @JavascriptInterface
        fun likeState(videoId: String?): String = viewModel.pageLikeState(videoId.orEmpty())

        /** A Short's Share: Android's share sheet with the Short's link. */
        @JavascriptInterface
        fun onShareLink(url: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post { BrowserController.sharePageLink(activity, url) }
        }

        /** "Save to playlist" in the Short's menu: the app's playlist sheet (no sign-in prompt). */
        @JavascriptInterface
        fun onSaveVideo(videoId: String?) {
            if (videoId.isNullOrBlank()) return
            mainHandler.post { viewModel.onShortsSave(videoId) }
        }

        /** A regular video linked from a Short: it plays in the player page (this page pauses). */
        @JavascriptInterface
        fun onOpenVideo(url: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post { viewModel.openVideoUrl(url) }
        }

        /** A channel, sound or search from a Short: the browse page, over this tab. */
        @JavascriptInterface
        fun onOpenBrowse(url: String?) {
            if (url.isNullOrBlank()) return
            mainHandler.post { viewModel.openBrowse(url) }
        }

        @JavascriptInterface
        fun onHomeLogo(url: String?) {
            mainHandler.post { viewModel.onHomeLogoTapped() }
        }

        /** YouTube Music's ⌄ on a song's page: only the player page shows YouTube Music. */
        @JavascriptInterface
        fun onMusicMinimize(url: String?) = Unit

        // Playing Shorts stays out of the app's history, related lists and player: these keep
        // the bridge surface identical to the other pages'.

        /**
         * Not kept: every Short brings a new channel's picture, and each batch redrew the app
         * (the cards' pictures) while people swiped; the app's lists get theirs from the other pages.
         */
        @JavascriptInterface
        fun onChannelAvatars(json: String?) = Unit

        @JavascriptInterface
        fun resumeAt(videoId: String?): Int = 0

        @JavascriptInterface
        fun onPull(data: String?) = Unit

        @JavascriptInterface
        fun onPullEnd(json: String?) = Unit

        @JavascriptInterface
        fun onRelatedList(json: String?) = Unit

        @JavascriptInterface
        fun onVideoTopics(json: String?) = Unit

        @JavascriptInterface
        fun onMusicQueue(json: String?) = Unit

        @JavascriptInterface
        fun onMusicQueueFailed(json: String?) = Unit

        @JavascriptInterface
        fun onMusicUpcoming(json: String?) = Unit

        @JavascriptInterface
        fun onAsk(videoId: String?) = Unit

        @JavascriptInterface
        fun onAskTranscript(json: String?) = Unit

        @JavascriptInterface
        fun onUprightFullscreen(data: String?) = Unit

        @JavascriptInterface
        fun onUprightCandidate(data: String?) = Unit

        /** YouTube Music's song screen is in the player page only (the swipe down to minimize). */
        @JavascriptInterface
        fun onMusicSwipeCandidate(data: String?) = Unit

        @JavascriptInterface
        fun onFullscreenLaidOut(data: String?) = Unit

        @JavascriptInterface
        fun onResumeResult(result: String?) = Unit

        @JavascriptInterface
        fun onSpeedChanged(speed: String?) = Unit

        @JavascriptInterface
        fun onSponsorSkipped(json: String?) = Unit

        /** YouTube's own message shows on the page; the app's is for the player page's videos. */
        @JavascriptInterface
        fun onBotCheck(json: String?) = Unit

        /** Only the player page watches its in-page opens (a Short's open is not watched). */
        @JavascriptInterface
        fun onOpenFailed(json: String?) = Unit

        /** As [onOpenFailed]: only the player page's opens are watched. */
        @JavascriptInterface
        fun onOpenArrived(json: String?) = Unit

        /** Shorts have no Lyrics sheet: only the player page names songs' lyrics. */
        @JavascriptInterface
        fun onLyricsInfo(json: String?) = Unit

        /** Only the player page gets the Lyrics sheet's line times. */
        @JavascriptInterface
        fun onLyricLine(json: String?) = Unit
    }

    private inner class Client(owner: WebView, scope: CoroutineScope) : WebViewClient() {
        /** Loads the page again after a network error (see [PageLoadRetry]). */
        private val loadRetry = PageLoadRetry(owner, viewModel.networkOnline, scope)

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
            super.onReceivedError(view, request, error)
            if (request?.isForMainFrame == true && error != null) loadRetry.onMainFrameError(request.url.toString(), error.errorCode)
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            if (request == null || request.isForMainFrame) return null
            val adBlock = viewModel.preferences.value.adBlockEnabled
            val url = request.url.toString()
            RequestFilter.surrogateFor(url, adBlock)?.let { script ->
                viewModel.onRequestBlocked(url)
                return AdBlockShieldEngine.createScriptResponse(script)
            }
            RequestFilter.evaluate(url, adBlock) ?: return null
            viewModel.onRequestBlocked(url)
            return AdBlockShieldEngine.createEmptyResponse()
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            if (request == null) return false
            val uri = request.url ?: return false
            val scheme = uri.scheme ?: return false
            // YouTube's "open in app" links (intent://, vnd.youtube://) would fail with an error page.
            if (scheme != "http" && scheme != "https") return true
            val url = uri.toString()
            if (request.isForMainFrame && !ShortsTab.isShortsUrl(url)) {
                when {
                    isYouTubeVideoPage(url) -> { viewModel.openVideoUrl(url); return true }
                    isYouTubeBrowsePage(url) -> { viewModel.openBrowse(url); return true }
                }
            }
            return false
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            loadRetry.onPageStarted(url)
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
            pushDislikes()
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            if (view != null) guardUrl(view, url)
        }
    }

    companion object {
        private const val BRIDGE_NAME = "StreamShieldBridge"
        const val ROLE = "shorts"

        /** Off the tab this long, the page is let go (made again when the tab shows next). */
        const val RELEASE_AFTER_MS = 5 * 60_000L
    }
}
