package com.example.browser

import android.os.Looper
import android.view.View
import android.webkit.WebChromeClient
import com.example.nativeplayer.NativeHandover
import com.example.nativeplayer.NativeHandoverWatch
import com.example.nativeplayer.NativeSponsorRule
import com.example.nativeplayer.NativeTestFallback
import com.example.nativeplayer.NativeVideoPlayer
import com.example.nativeplayer.PageCaptions
import com.example.testing.HangGuard
import com.example.ui.StreamShieldViewModel
import com.example.ui.settle
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlinx.coroutines.launch
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The native video experiment in [BrowserController] (review of Stage 0): while the native player
 * has a video (here still "extracting": a stand-in holds NewPipe's extraction, no request leaves),
 * toggles go by the wanted state, the page's full screen is refused, Next opens the video the
 * page's watch-next response named, a forced fallback hands over at the time asked for, and the
 * page's reports of that video are held until its player has caught up. Captions show natively
 * (YouTube's choice, also after YouTube Music's reports; the CC button), double taps seek, the
 * page's own video is taken over by an app open and handed back when the experiment is switched
 * off. The page's answers come from [AnsweringWebView].
 * (Short test names: Robolectric names its temp folder after them, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [AnsweringWebView::class])
class NativePlayerTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val harness = ControllerHarness()
    private val release = CountDownLatch(1)
    private val url = "https://m.youtube.com/watch?v=nativeVid01&t=30s"

    @Before
    fun setUp() {
        harness.setUp()
        AnsweringWebView.scripts.clear()
        AnsweringWebView.answers.clear()
        // Extraction never finishes on its own: the video stays native ("extracting").
        NativeVideoPlayer.extractionForTests = { release.await(60, TimeUnit.SECONDS); null }
        // Prepared streams go to the test, not to an ExoPlayer (none is made in unit tests).
        NativeVideoPlayer.preparedForTests = { preparedSources += it }
    }

    @After
    fun tearDown() {
        release.countDown()
        served.countDown()
        harness.tearDown()
    }

    private fun newController(): Pair<StreamShieldViewModel, BrowserController> {
        val (vm, controller) = harness.newViewModelAndController()
        vm.toggleNativeVideoExperiment(true)
        settle({ vm.preferences.value.nativeVideoExperiment })
        return vm to controller
    }

    private fun player(c: BrowserController): NativeVideoPlayer =
        BrowserController::class.java.getDeclaredField("native").apply { isAccessible = true }.get(c) as NativeVideoPlayer

    /** A state report from the player page (the bridge's onState, as the page sends it). */
    private fun report(c: BrowserController, state: JSONObject) {
        val bridge = shadowOf(c.webView).getJavascriptInterface("StreamShieldBridge")
        bridge.javaClass.getDeclaredMethod("onState", String::class.java).apply { isAccessible = true }.invoke(bridge, state.toString())
        settle(maxMs = 50)
    }

    private fun state(id: String, pos: Int, playing: Boolean) = JSONObject()
        .put("videoId", id).put("url", "https://m.youtube.com/watch?v=$id").put("title", "T").put("channel", "C")
        .put("duration", 300).put("pos", pos).put("playing", playing)

    private fun scripts(): List<String> = synchronized(AnsweringWebView.scripts) { AnsweringWebView.scripts.toList() }

    /** What NetworkMonitor says (its private setter, as its network callback calls it). */
    private fun setOnline(vm: StreamShieldViewModel, online: Boolean) {
        val monitor = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }.get(vm)
        monitor.javaClass.getDeclaredMethod("set", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(monitor, online)
        settle(maxMs = 50)
    }

    /** Runs the main looper's clock on by [ms] (the handover watch's checks), in steps. */
    private fun advance(ms: Long) {
        var left = ms
        while (left > 0) {
            val step = minOf(left, 1_000L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
            settle(maxMs = 20)
            left -= step
        }
    }

    /** The page's answer to nativeHandoverState (a JSON string, as evaluateJavascript gives it). */
    private fun pageSays(s: String, t: Int = 0, us: Boolean = false) {
        val json = JSONObject().put("s", s).put("t", t).put("us", us).toString()
        AnsweringWebView.answers["nativeHandoverState("] = { JSONObject.quote(json) }
    }

    @Test
    fun `fallback hands over`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertTrue("the page is told to strip it", scripts().any { "setConfig(" in it && "\"nativeVideo\":\"nativeVid01\"" in it })
        // A time asked for while the streams are still coming is kept (a Continue card).
        c.seekTo(45)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 45, true)" in it })
        // The page's player has not reached 0:45 yet: its "0:00, paused" is not the app's.
        report(c, state("nativeVid01", 0, false))
        assertTrue("held: ${vm.videoState.value}", vm.videoState.value.videoId != "nativeVid01" || vm.videoState.value.positionSec != 0)
        report(c, state("nativeVid01", 40, true))
        assertEquals("nativeVid01", vm.videoState.value.videoId)
        assertEquals(40, vm.videoState.value.positionSec)
        // No native video: the test fallback does nothing.
        assertFalse(NativeTestFallback.handler!!.invoke("test: unit"))
    }

    /**
     * 4702 test, (b): a fallback while offline went to the page at once; once the network came
     * back the page played from 0:02 and History took 0:50 for 3:07. Now the handover waits for
     * the network, and the page's lower reports never reach the app, however late.
     */
    @Test
    fun `offline handover waits`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        setOnline(vm, false)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertFalse("not to the page while offline", scripts().any { "nativeFallback(\"nativeVid01\"" in it })
        setOnline(vm, true)
        settle({ scripts().any { "nativeFallback(\"nativeVid01\", 45, true)" in it } }, maxMs = 2_000)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 45, true)" in it })
        // The page plays from the start: past the first hold its reports go through, at the point.
        pageSays("playing", t = 50, us = false)
        advance(NativeHandover.HOLD_MS + 1_000L)
        report(c, state("nativeVid01", 2, true))
        assertEquals("nativeVid01", vm.videoState.value.videoId)
        assertEquals("never rewound", 45, vm.videoState.value.positionSec)
        assertTrue(vm.videoState.value.isPlaying)
        // The user's own seek (here the app's, from the notification) is theirs.
        c.seekTo(10)
        report(c, state("nativeVid01", 10, true))
        assertEquals(10, vm.videoState.value.positionSec)
    }

    /** 4702 test, (a): after the handover the page's player stayed on YouTube's error: loaded again at the point. */
    @Test
    fun `stuck page reloaded`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        pageSays("stuck")
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        val before = shadowOf(c.webView).lastLoadedUrl
        advance(NativeHandoverWatch.STUCK_AFTER_MS - 2_000L)
        assertEquals("not yet", before, shadowOf(c.webView).lastLoadedUrl)
        advance(NativeHandoverWatch.CHECK_MS + 2_000L)
        assertEquals("https://m.youtube.com/watch?v=nativeVid01&t=45s", shadowOf(c.webView).lastLoadedUrl)
        // Once only: still stuck after the reload, nothing more is loaded.
        c.webView.loadUrl("about:blank")
        advance(3 * NativeHandoverWatch.CHECK_MS)
        assertEquals("about:blank", shadowOf(c.webView).lastLoadedUrl)
    }

    /** The page playing well before the point (YouTube's own start won): sought there, once. */
    @Test
    fun `early page sought`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        pageSays("playing", t = 2)
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        advance(NativeHandoverWatch.CHECK_MS * 3)
        val seeks = scripts().filter { "seekTo(30)" in it }
        assertEquals(scripts().toString(), 1, seeks.size)
    }

    /**
     * 4702 test, item 4: a video played natively, then one tapped in the page (the page moved on
     * by itself): the native player lets go and tells the page where (shield.js keeps it for Back).
     */
    @Test
    fun `page moves on, let go`() {
        val (_, c) = newController()
        // No t= in the address (review of round 2, life-11: the point equalled the open's t=30s,
        // so a let-go point taken from the open passed too): the native position, 0:42.
        c.open("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 100)
        c.seekTo(42)
        assertEquals(42_000L, player(c).positionMs())
        report(c, state("nativeVid01", 30, true))
        report(c, state("otherVid001", 0, true))
        assertNull(c.nativeVideo.value)
        // And the open's own t= (none: -1), so the page tells the app's resume point from a time of the user's.
        assertTrue(scripts().toString(), scripts().any { "nativeLetGo(\"nativeVid01\", 42, -1)" in it })
    }

    /** Review of round 2, life-2: the open's t= goes with the let-go point. */
    @Test
    fun `let go names the open's time`() {
        val (_, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(50)
        c.open("https://m.youtube.com/watch?v=otherVid001")
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "nativeLetGo(\"nativeVid01\", 50, 30)" in it })
    }

    /**
     * Review of round 2, life-1 / page-2: a fallback of a paused video leaves it paused on the page's
     * player (nativeFallback's third argument), and so does a page loaded again for it (the 'no'
     * answer, the watch's reload: config.nativePaused).
     */
    @Test
    fun `paused fallback stays paused`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.pause()
        AnsweringWebView.answers["nativeFallback("] = { "\"no\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, false)" in it })
        // No player on the page: loaded again, and the new page is told to keep it paused.
        assertEquals("https://m.youtube.com/watch?v=nativeVid01&t=30s", shadowOf(c.webView).lastLoadedUrl)
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "setConfig(" in it && "\"nativePaused\":\"nativeVid01\"" in it })
        // The user's play: a page loaded from now on is theirs.
        c.play()
        settle(maxMs = 100)
        val last = scripts().last { "setConfig(" in it }
        assertTrue(last, "\"nativePaused\":\"\"" in last)
    }

    /** The watch's reload of a paused handover keeps it paused too (life-1). */
    @Test
    fun `paused reload stays paused`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.pause()
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        pageSays("stuck")
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        advance(NativeHandoverWatch.STUCK_AFTER_MS + NativeHandoverWatch.CHECK_MS)
        assertEquals("https://m.youtube.com/watch?v=nativeVid01&t=30s", shadowOf(c.webView).lastLoadedUrl)
        assertTrue(scripts().toString(), scripts().any { "setConfig(" in it && "\"nativePaused\":\"nativeVid01\"" in it })
    }

    /**
     * Review of round 2, life-6 (and life-1's long wait): a video paused while it waits for the
     * network is neither fetched again nor handed over when the network is back; the user's play
     * tries then.
     */
    @Test
    fun `paused wait not revived`() {
        val (vm, c) = newController()
        setOnline(vm, false)
        val extractions = java.util.concurrent.atomic.AtomicInteger()
        NativeVideoPlayer.extractionForTests = { extractions.incrementAndGet(); null }
        c.open(url)
        val p = player(c)
        settle({ p.networkWait == "offline" }, maxMs = 3_000)
        assertEquals(1, extractions.get())
        c.pause()
        // Back after more than the long wait: neither the streams again nor the page's player.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(com.example.nativeplayer.NativeNetworkRule.WAIT_MAX_MS + 1_000L))
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        setOnline(vm, true)
        settle(maxMs = 200)
        assertEquals(1, extractions.get())
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().any { "nativeFallback(" in it })
        assertFalse("paused: not reported playing", p.fields().isPlaying)
        // The user's play tries now (the stand-in fails again, online: the page's player, playing).
        c.play()
        settle({ c.nativeVideo.value == null }, maxMs = 3_000)
        assertEquals(2, extractions.get())
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
    }

    /**
     * Review of round 2, life-4: a handover waiting for the network reads as the native video did,
     * playing and waiting at the point, also after the first hold (the page's own reports said
     * "not playing" and the notification left the foreground).
     */
    @Test
    fun `waiting handover reads playing`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        setOnline(vm, false)
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        advance(NativeHandover.HOLD_MS + 1_000L)
        report(c, state("nativeVid01", 0, false))
        assertEquals("nativeVid01", vm.videoState.value.videoId)
        assertEquals(45, vm.videoState.value.positionSec)
        assertTrue(vm.videoState.value.isPlaying)
        assertTrue("waiting for data", vm.videoState.value.stallAt > 0L)
        // Paused meanwhile: it reads paused, and is handed over paused.
        c.pause()
        report(c, state("nativeVid01", 0, false))
        assertFalse(vm.videoState.value.isPlaying)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        setOnline(vm, true)
        settle({ scripts().any { "nativeFallback(\"nativeVid01\"" in it } }, maxMs = 2_000)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 45, false)" in it })
    }

    /** Verifier of the round 2 fixes, M2: a pause while the handover waits offline shows at once (the page may not report). */
    @Test
    fun `waiting handover pause shown`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        setOnline(vm, false)
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        advance(NativeHandover.HOLD_MS + 1_000L)
        report(c, state("nativeVid01", 0, false))
        assertTrue(vm.videoState.value.isPlaying)
        c.pause()
        settle(maxMs = 50)
        assertFalse("paused without a page report", vm.videoState.value.isPlaying)
        assertEquals(45, vm.videoState.value.positionSec)
        c.play()
        settle(maxMs = 50)
        assertTrue(vm.videoState.value.isPlaying)
    }

    /**
     * Verifier of the round 2 fixes, M1: a held video paused, the network back and gone again,
     * then played: it waits for the network again, and its return fetches the streams.
     */
    @Test
    fun `held, offline again, play retries`() {
        val (vm, c) = newController()
        setOnline(vm, false)
        val extractions = java.util.concurrent.atomic.AtomicInteger()
        NativeVideoPlayer.extractionForTests = { extractions.incrementAndGet(); null }
        c.open(url)
        val p = player(c)
        settle({ p.networkWait == "offline" }, maxMs = 3_000)
        c.pause()
        setOnline(vm, true)
        settle(maxMs = 200)
        assertEquals(1, extractions.get())
        setOnline(vm, false)
        c.play()
        settle(maxMs = 100)
        assertEquals("offline", p.networkWait)
        setOnline(vm, true)
        settle({ extractions.get() >= 2 }, maxMs = 3_000)
        assertEquals(2, extractions.get())
    }

    /** Verifier of the round 2 fixes, M3: the paused handover opened again is the user's play (no paused page load). */
    @Test
    fun `reopen of paused handover plays`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.pause()
        AnsweringWebView.answers["nativeFallback("] = { "\"no\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "setConfig(" in it && "\"nativePaused\":\"nativeVid01\"" in it })
        c.open(url)
        settle(maxMs = 100)
        val last = scripts().last { "setConfig(" in it }
        assertTrue(last, "\"nativePaused\":\"\"" in last)
    }

    /** M3, offline: a paused handover waiting for the network, opened again, is handed over playing. */
    @Test
    fun `reopen while waiting hands over playing`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        c.pause()
        setOnline(vm, false)
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        c.open("https://m.youtube.com/watch?v=nativeVid01&t=45s")
        settle(maxMs = 100)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        setOnline(vm, true)
        settle({ scripts().any { "nativeFallback(\"nativeVid01\"" in it } }, maxMs = 2_000)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 45, true)" in it })
    }

    /**
     * Review of round 2, life-7: the video handed over opened again (a History row with its resume
     * point) while the page still brings it to the point: the guard goes on.
     */
    @Test
    fun `reopen keeps the handover`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        c.open("https://m.youtube.com/watch?v=nativeVid01&t=45s")
        settle(maxMs = 100)
        report(c, state("nativeVid01", 0, false))
        assertFalse("not rewound: ${vm.videoState.value}", vm.videoState.value.videoId == "nativeVid01" && vm.videoState.value.positionSec == 0)
        // A time asked for (a Continue card) is the user's: the guard ends.
        c.open("https://m.youtube.com/watch?v=nativeVid01&t=5s", seekIfShown = true)
        settle(maxMs = 100)
        report(c, state("nativeVid01", 5, true))
        assertEquals(5, vm.videoState.value.positionSec)
    }

    /** Review of round 2, life-10: a seek to 0:00 while the streams came is the handover point, not the open's t=. */
    @Test
    fun `zero point stays zero`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(0)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 0, true)" in it })
    }

    /**
     * Review of round 2, life-3: a move to a Short the page script missed (Hide Shorts off) goes to
     * the Shorts tab and the page is put back on the native video: the native player keeps it.
     */
    @Test
    fun `short put back keeps native`() {
        val (vm, c) = newController()
        vm.toggleHideShorts(false)
        settle({ !vm.preferences.value.hideShorts })
        c.open(url)
        settle(maxMs = 100)
        report(c, state("nativeVid01", 30, true))
        val client = shadowOf(c.webView).webViewClient!!
        client.doUpdateVisitedHistory(c.webView, "https://m.youtube.com/watch?v=nativeVid01", false)
        client.doUpdateVisitedHistory(c.webView, "https://m.youtube.com/shorts/shortVid001", false)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().toString(), scripts().any { "nativeLetGo(" in it })
    }

    /**
     * Review of round 2, life-5: the controls (and their 500 ms tick) go when they cannot be seen:
     * the app hidden, the player minimized; a tap then shows none.
     */
    @Test
    fun `controls only when seen`() {
        val (vm, c) = newController()
        vm.expandPlayer()
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        p.view.performClick()
        assertTrue(p.controlsShown)
        c.pause()
        vm.setAppVisible(false)
        settle(maxMs = 100)
        assertFalse("hidden with the app", p.controlsShown)
        vm.setAppVisible(true)
        settle(maxMs = 100)
        p.view.performClick()
        assertTrue(p.controlsShown)
        vm.collapsePlayer()
        settle(maxMs = 100)
        assertFalse("minimized", p.controlsShown)
        p.view.performClick()
        assertFalse("a tap while minimized shows none", p.controlsShown)
    }

    /**
     * Review of round 2, life-8: a video link opened at a cold start, before the stored settings
     * are read, goes native by the stored switch (it read as the default, off).
     */
    @Test
    fun `cold start reads stored switch`() {
        kotlinx.coroutines.runBlocking { com.example.data.UserPreferencesRepository(harness.app).setNativeVideoExperiment(true) }
        // The activity first, then the ViewModel and the controller with no turn of the main
        // looper between: the stored settings are not read yet, as at a cold start's intent.
        val activity = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        try {
            val vm = harness.newViewModel()
            val c = BrowserController(activity.get(), vm)
            assertFalse("still the defaults", vm.preferencesLoaded.value)
            assertFalse(vm.preferences.value.nativeVideoExperiment)
            c.open(url)
            settle({ c.nativeVideo.value != null }, maxMs = 3_000)
            assertEquals("nativeVid01", c.nativeVideo.value)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    /** An extraction that fails offline waits for the network, then tries again (no fallback meanwhile). */
    @Test
    fun `offline extraction waits`() {
        val (vm, c) = newController()
        setOnline(vm, false)
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        // The extraction fails (no network).
        release.countDown()
        settle({ p.networkWait != null }, maxMs = 3_000)
        assertEquals("offline", p.networkWait)
        assertEquals("still the native video", "nativeVid01", c.nativeVideo.value)
        assertTrue("reported as waiting, playing wanted", p.fields().isPlaying)
        assertFalse(scripts().any { "nativeFallback(" in it })
        // Back online: fetched again; it fails again (online now), so the page's player takes it.
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        setOnline(vm, true)
        settle({ c.nativeVideo.value == null }, maxMs = 3_000)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
    }

    @Test
    fun `toggle while extracting`() {
        val (_, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        assertTrue(p.wantsPlay)
        assertTrue("reported playing while it fetches the streams", p.fields().isPlaying)
        c.togglePlay()
        assertFalse("a pause while extracting is a pause", p.wantsPlay)
        assertFalse(p.fields().isPlaying)
        c.togglePlay()
        assertTrue(p.wantsPlay)
        c.pause()
        assertTrue(p.fields().userPaused)
        c.play()
        assertTrue(p.wantsPlay)
    }

    @Test
    fun `page full screen refused`() {
        val (_, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        var hidden = false
        val client = shadowOf(c.webView).webChromeClient
        assertNotNull(client)
        client!!.onShowCustomView(View(harness.app), object : WebChromeClient.CustomViewCallback {
            override fun onCustomViewHidden() { hidden = true }
        })
        assertTrue("the page is told to leave full screen", hidden)
        val fullscreen = BrowserController::class.java.getDeclaredField("fullscreenView").apply { isAccessible = true }.get(c)
        assertNull(fullscreen)
    }

    @Test
    fun `next opens the named video`() {
        val (vm, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        // The page answers as JSON ("&" as \u0026).
        AnsweringWebView.answers["nextAfter("] = { "\"https://m.youtube.com/watch?v=nextVid0001\\u0026list=RDx\\u0026index=6\"" }
        c.next()
        settle(maxMs = 100)
        assertTrue(scripts().any { "nextAfter(\"nativeVid01\", false)" in it })
        assertEquals("https://m.youtube.com/watch?v=nextVid0001&list=RDx&index=6", vm.webPageUrl.value)
    }

    /**
     * YouTube's CC choice is kept (also after YouTube Music's reports, which carry none) and no
     * longer keeps a video on the page's player (28 Dec 2026): the native player shows the
     * captions itself.
     */
    @Test
    fun `captions chosen, still native`() {
        val (_, c) = newController()
        report(c, state("otherVid001", 10, true).put("cc", true))
        assertTrue(PageCaptions(harness.app).pageOn)
        // A YouTube Music report carries no cc: the choice stays.
        report(c, state("songAAAAAA1", 10, true).put("url", "https://music.youtube.com/watch?v=songAAAAAA1"))
        assertTrue(PageCaptions(harness.app).pageOn)
        c.open(url)
        settle(maxMs = 100)
        assertEquals("captions on: the native player has it", "nativeVid01", c.nativeVideo.value)
    }

    @Test
    fun `sponsor segments parsed`() {
        val parsed = BrowserController.parseSponsorJson(
            "[{\"s\":1.5,\"e\":20,\"c\":\"sponsor\",\"a\":\"skip\",\"id\":\"ab\"},{\"s\":30,\"e\":31,\"c\":\"intro\",\"a\":\"mute\"}]"
        )
        assertEquals(
            listOf(NativeSponsorRule.Segment(1.5, 20.0, "sponsor", "skip"), NativeSponsorRule.Segment(30.0, 31.0, "intro", "mute")),
            parsed
        )
        assertTrue(BrowserController.parseSponsorJson("not json").isEmpty())
    }

    // ---- the guards with the experiment off and the two-sounds refusals (review tests-1) ----

    private fun nativeConfigs(): List<String> = scripts().filter { "setConfig(" in it && Regex("\"nativeVideo\":\"[^\"]").containsMatchIn(it) }

    private fun exoPlayerOf(c: BrowserController): Any? =
        NativeVideoPlayer::class.java.getDeclaredField("playerOrNull").apply { isAccessible = true }.get(player(c))

    @Test
    fun `switch off, nothing native`() {
        val (vm, c) = harness.newViewModelAndController()
        assertFalse(vm.preferences.value.nativeVideoExperiment)
        c.open(url)
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertFalse(player(c).active)
        assertEquals(View.GONE, player(c).view.visibility)
        assertNull("no ExoPlayer made", exoPlayerOf(c))
        assertTrue(nativeConfigs().toString(), nativeConfigs().isEmpty())
    }

    /**
     * The page holds the video with its streams and does not hand it over (another video shown,
     * live, no player; here no answer): it plays on there, as a second player would be a second sound.
     */
    @Test
    fun `already on the page`() {
        val (_, c) = newController()
        c.load("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 50)
        c.open(url)
        settle(maxMs = 100)
        assertTrue("asked to hand it over", scripts().any { "nativeTakeOver(\"nativeVid01\")" in it })
        assertNull(c.nativeVideo.value)
        assertFalse(player(c).active)
        assertTrue(nativeConfigs().toString(), nativeConfigs().isEmpty())
        assertTrue("it plays on the page", scripts().any { it.endsWith("window.__streamShield.play();") })
    }

    /**
     * The owner (28 Dec 2026): "hopefully i would not have to do this home -> new vid -> history
     * -> old vid". The video the page's own player has, opened again from the app, moves to the
     * native player where the page had it.
     */
    @Test
    fun `page video taken over`() {
        val (_, c) = newController()
        c.load("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 50)
        AnsweringWebView.answers["nativeTakeOver("] = { JSONObject.quote("{\"s\":\"ok\",\"t\":42.6,\"d\":300,\"e\":false}") }
        // A History row: the app's own resume point (t=30s) does not move it; the page's time does.
        c.open(url)
        settle({ c.nativeVideo.value != null }, maxMs = 2_000)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertTrue(player(c).active)
        assertEquals(42_600L, player(c).positionMs())
        assertTrue(nativeConfigs().toString(), nativeConfigs().isNotEmpty())
        // A Continue card (a time asked for): there instead.
        c.load("https://m.youtube.com/watch?v=nativeVid02")
        settle(maxMs = 50)
        c.open("https://m.youtube.com/watch?v=nativeVid02&t=90s", seekIfShown = true)
        settle({ c.nativeVideo.value == "nativeVid02" }, maxMs = 2_000)
        assertEquals(90_000L, player(c).positionMs())
        // A video at its end starts again from 0:00.
        AnsweringWebView.answers["nativeTakeOver("] = { JSONObject.quote("{\"s\":\"ok\",\"t\":299,\"d\":300,\"e\":true}") }
        c.load("https://m.youtube.com/watch?v=nativeVid03")
        settle(maxMs = 50)
        c.open("https://m.youtube.com/watch?v=nativeVid03")
        settle({ c.nativeVideo.value == "nativeVid03" }, maxMs = 2_000)
        assertEquals(0L, player(c).positionMs())
    }

    /** A live stream the page plays (its report says so) is never taken over (the native player falls back on live). */
    @Test
    fun `live page video kept`() {
        val (_, c) = newController()
        c.load("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 50)
        report(c, state("nativeVid01", 100, true).put("live", true).put("isLive", true))
        AnsweringWebView.answers["nativeTakeOver("] = { JSONObject.quote("{\"s\":\"ok\",\"t\":42,\"d\":0,\"e\":false}") }
        c.open(url)
        settle(maxMs = 200)
        assertNull(c.nativeVideo.value)
    }

    /**
     * The owner (28 Dec 2026): switching the experiment off while a native video plays hands it to
     * the page's player at once, at the same point and play state; not a fallback, so switched on
     * again the video goes native again.
     */
    @Test
    fun `switched off, to the page`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(75)
        assertEquals("nativeVid01", c.nativeVideo.value)
        vm.toggleNativeVideoExperiment(false)
        settle({ c.nativeVideo.value == null }, maxMs = 2_000)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 75, true)" in it })
        assertTrue("not a fallback", com.example.nativeplayer.NativeVideoStats.stats.value.fellBack.isEmpty())
        // Paused stays paused: a paused native video goes over paused.
        vm.toggleNativeVideoExperiment(true)
        settle({ vm.preferences.value.nativeVideoExperiment })
        c.open("https://m.youtube.com/watch?v=nativeVid02")
        settle(maxMs = 100)
        assertEquals("native again", "nativeVid02", c.nativeVideo.value)
        c.pause()
        vm.toggleNativeVideoExperiment(false)
        settle({ c.nativeVideo.value == null }, maxMs = 2_000)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid02\", 0, false)" in it })
        // Not remembered as fallen back: switched on, nativeVid01 goes native again.
        vm.toggleNativeVideoExperiment(true)
        settle({ vm.preferences.value.nativeVideoExperiment })
        c.webView.loadUrl("about:blank")
        c.open(url)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
    }

    // ---- double taps on the video (NativeTapSeek) ----

    @Test
    fun `double tap seeks ten seconds`() {
        val (vm, c) = newController()
        vm.expandPlayer()
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        p.view.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(506, View.MeasureSpec.EXACTLY))
        p.view.layout(0, 0, 900, 506)
        val t0 = android.os.SystemClock.uptimeMillis()
        // A single tap: the controls at once.
        p.onTap(p.view, 450f, 250f, t0)
        assertTrue(p.controlsShown)
        // A double tap on the right: forward 10 s from 0:30, the controls the first tap showed go.
        p.onTap(p.view, 800f, 250f, t0 + 2_000L)
        assertFalse(p.controlsShown)
        p.onTap(p.view, 805f, 250f, t0 + 2_200L)
        assertFalse(p.controlsShown)
        assertEquals(40_000L, p.positionMs())
        assertEquals("10 seconds", p.rippleText)
        // More taps on that side add up.
        p.onTap(p.view, 805f, 250f, t0 + 2_700L)
        assertEquals(50_000L, p.positionMs())
        assertEquals("20 seconds", p.rippleText)
        // Back on the left, after the ripple is gone.
        p.onTap(p.view, 50f, 250f, t0 + 5_000L)
        p.onTap(p.view, 60f, 250f, t0 + 5_200L)
        assertEquals(40_000L, p.positionMs())
        // A centre double tap is one tap: the controls stay as its first tap set them.
        p.onTap(p.view, 450f, 250f, t0 + 9_000L)
        assertTrue(p.controlsShown)
        p.onTap(p.view, 450f, 250f, t0 + 9_200L)
        assertTrue(p.controlsShown)
        assertEquals(40_000L, p.positionMs())
        // Minimized: taps never seek.
        vm.collapsePlayer()
        settle(maxMs = 100)
        p.onTap(p.view, 800f, 250f, t0 + 12_000L)
        p.onTap(p.view, 800f, 250f, t0 + 12_200L)
        assertEquals(40_000L, p.positionMs())
    }

    /** A tap as the finger makes it: down and up [ms] apart, through the view tree from the frame. */
    private fun touch(p: NativeVideoPlayer, x: Float, y: Float, at: Long, ms: Long = 60L) {
        val down = android.view.MotionEvent.obtain(at, at, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
        val up = android.view.MotionEvent.obtain(at, at + ms, android.view.MotionEvent.ACTION_UP, x, y, 0)
        p.view.dispatchTouchEvent(down)
        p.view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        settle(maxMs = 20)
    }

    /**
     * Review of the native polish, finding 1: the second tap of a double tap lands where the first
     * one just showed a control (play/pause in the middle, the seek bar along the bottom). It is the
     * video's: a centre double tap is one tap, a right double tap at the bottom seeks 10 s.
     */
    @Test
    fun `double tap over the controls`() {
        val (vm, c) = newController()
        vm.expandPlayer()
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        // The frame is in no window here, so no layout pass follows showControls(): it is laid
        // out by hand after each first tap, or the controls stay 0x0 and the second tap never
        // reaches them (review of release-final, finding 1).
        fun layOut() {
            p.view.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(506, View.MeasureSpec.EXACTLY))
            p.view.layout(0, 0, 900, 506)
        }
        layOut()
        val t0 = android.os.SystemClock.uptimeMillis()
        // Right, at the bottom: the first tap shows the controls (the seek bar under the finger),
        // the second is the video's and seeks 10 s from 0:30; the seek bar would have jumped to 0:00.
        touch(p, 820f, 497f, t0)
        assertTrue(p.controlsShown)
        layOut()
        assertEquals("the seek bar under the finger", "seek", p.controlAt(822f, 498f))
        touch(p, 822f, 498f, t0 + 200L)
        assertEquals(40_000L, p.positionMs())
        assertEquals("10 seconds", p.rippleText)
        assertFalse(p.controlsShown)
        // Centre: the first tap shows the controls, the second (over play/pause) is one tap.
        touch(p, 450f, 253f, t0 + 3_000L)
        assertTrue(p.controlsShown)
        layOut()
        assertEquals("play/pause under the finger", "play", p.controlAt(452f, 255f))
        touch(p, 452f, 255f, t0 + 3_200L)
        assertTrue(p.controlsShown)
        assertTrue("not paused", p.wantsPlay)
        assertEquals(40_000L, p.positionMs())
        // A long touch shows or hides the controls (and is no first tap).
        val shown = p.controlsShown
        touch(p, 600f, 100f, t0 + 6_000L, ms = android.view.ViewConfiguration.getLongPressTimeout() + 100L)
        assertEquals(!shown, p.controlsShown)
    }

    /** Review of the native polish, finding 3: a take-over's answer after a newer open is dropped. */
    @Test
    fun `late take-over answer dropped`() {
        val (_, c) = newController()
        c.load("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 50)
        AnsweringWebView.answers["nativeTakeOver("] = { JSONObject.quote("{\"s\":\"ok\",\"t\":42.6,\"d\":300,\"e\":false}") }
        // Two taps on the same History row before the page answers: one take-over, at the page's time.
        c.open(url)
        c.open(url)
        settle({ c.nativeVideo.value != null }, maxMs = 2_000)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertEquals(42_600L, player(c).positionMs())
        // A take-over, then another video before its answer: the other video only.
        c.load("https://m.youtube.com/watch?v=nativeVid02")
        settle(maxMs = 50)
        c.open("https://m.youtube.com/watch?v=nativeVid02")
        c.open("https://m.youtube.com/watch?v=nativeVid03")
        settle({ c.nativeVideo.value == "nativeVid03" }, maxMs = 2_000)
        settle(maxMs = 200)
        assertEquals("nativeVid03", c.nativeVideo.value)
        assertEquals("nativeVid03", player(c).videoId)
    }

    /** The page's report sent while it is asked to hand its video over (the bridge's onState, not yet run). */
    private fun sendState(c: BrowserController, state: JSONObject) {
        val bridge = shadowOf(c.webView).getJavascriptInterface("StreamShieldBridge")
        bridge.javaClass.getDeclaredMethod("onState", String::class.java).apply { isAccessible = true }.invoke(bridge, state.toString())
    }

    /**
     * Review of the native polish, finding 4: the page's report of the video being taken over (its
     * player reloading it without streams, at 0:00) is not the video's; and a video still being
     * brought to a hand-over's point is not taken over (its page time is not the video's yet).
     */
    @Test
    fun `take-over writes no rewind`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.load("https://m.youtube.com/watch?v=nativeVid01")
        settle(maxMs = 50)
        report(c, state("nativeVid01", 120, true))
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>())
        val watch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
            vm.videoState.collect { if (it.videoId == "nativeVid01") seen += it.positionSec }
        }
        AnsweringWebView.answers["nativeTakeOver("] = {
            sendState(c, state("nativeVid01", 0, false))
            JSONObject.quote("{\"s\":\"ok\",\"t\":120,\"d\":300,\"e\":false}")
        }
        c.open(url)
        settle({ c.nativeVideo.value != null }, maxMs = 2_000)
        settle(maxMs = 100)
        watch.cancel()
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse("no rewind to 0:00: $seen", seen.contains(0))
        // Switched off at 2:00 (handed to the page), on again and opened at once: it stays on the
        // page's player, which is still being brought there.
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        vm.toggleNativeVideoExperiment(false)
        settle({ c.nativeVideo.value == null }, maxMs = 2_000)
        vm.toggleNativeVideoExperiment(true)
        settle({ vm.preferences.value.nativeVideoExperiment })
        val before = scripts().count { "nativeTakeOver(" in it }
        c.open(url)
        settle(maxMs = 200)
        assertEquals("not taken over", before, scripts().count { "nativeTakeOver(" in it })
        assertNull(c.nativeVideo.value)
    }

    // ---- captions (NativeCaptionRule / NativeCaptionSource) ----

    private val captionRequests = java.util.concurrent.atomic.AtomicInteger()

    /** The stream stand-in, and YouTube's caption address answering [vtt] (an empty answer: none) with [code]. */
    private fun captionClient(vtt: String, code: Int = 200) = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        if (request.url.encodedPath == "/api/timedtext") {
            captionRequests.incrementAndGet()
            return@addInterceptor okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body(vtt.toResponseBody(null)).build()
        }
        streamClient.newCall(request).execute()
    }.build()

    private fun captionStreams(vtt: String, code: Int = 200): NativeVideoPlayer.TestStreams {
        val base = streams { emptyList() }
        return NativeVideoPlayer.TestStreams(
            base.videos, base.audios, base.renew, captionClient(vtt, code),
            captions = listOf(
                com.example.nativeplayer.NativeCaptionRule.Track("de", false, "https://www.youtube.com/api/timedtext?v=nativeVid01&lang=de&fmt=ttml"),
                com.example.nativeplayer.NativeCaptionRule.Track("en", true, "https://www.youtube.com/api/timedtext?v=nativeVid01&lang=en&kind=asr&fmt=ttml")
            )
        )
    }

    private val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHello\n"

    @Test
    fun `captions shown natively`() {
        NativeVideoPlayer.extractionForTests = { captionStreams(vtt) }
        val (vm, c) = newController()
        setOnline(vm, true)
        report(c, state("otherVid001", 10, true).put("cc", true))
        try {
            c.open(url)
            prepared(c)
            val p = player(c)
            assertEquals("the original sound's track (automatic English)", "en", p.captionTrack?.language)
            assertTrue(p.captionsShownNow)
            settle({ captionRequests.get() >= 1 }, maxMs = 5_000)
            settle(maxMs = 300)
            assertEquals("one request, still native", "nativeVid01", c.nativeVideo.value)
            assertTrue(com.example.nativeplayer.NativeVideoStats.stats.value.fellBack.isEmpty())
            // The CC button: off, saved as YouTube's choice (here and in the page's key).
            p.toggleCaptions()
            assertFalse(p.captionsShownNow)
            assertFalse(PageCaptions(harness.app).pageOn)
            assertTrue(scripts().any { "setCaptionsChosen(false)" in it })
            // The page's report saying otherwise just after is its old value, not a new choice.
            report(c, state("nativeVid01", 10, true).put("cc", true))
            assertFalse(PageCaptions(harness.app).pageOn)
            p.toggleCaptions()
            assertTrue(p.captionsShownNow)
            assertTrue(PageCaptions(harness.app).pageOn)
            assertTrue(scripts().any { "setCaptionsChosen(true)" in it })
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    @Test
    fun `captions off, nothing fetched`() {
        NativeVideoPlayer.extractionForTests = { captionStreams(vtt) }
        val (vm, c) = newController()
        setOnline(vm, true)
        try {
            c.open(url)
            prepared(c)
            val p = player(c)
            assertNotNull("the CC button has a track", p.captionTrack)
            assertFalse(p.captionsShownNow)
            Thread.sleep(300)
            assertEquals(0, captionRequests.get())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /** No text from YouTube's caption address while captions are wanted: the page's player shows its own. */
    @Test
    fun `captions empty, to the page`() {
        NativeVideoPlayer.extractionForTests = { captionStreams("") }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        report(c, state("otherVid001", 10, true).put("cc", true))
        try {
            c.open(url)
            settle({ c.nativeVideo.value == null }, maxMs = 8_000)
            assertNull(c.nativeVideo.value)
            assertEquals(mapOf(com.example.nativeplayer.NativeFallbackRule.CAPTIONS to 1), com.example.nativeplayer.NativeVideoStats.stats.value.fellBack)
            assertEquals("two tries", 2, captionRequests.get())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /**
     * Seen on the emulator (28 Dec 2026): YouTube's caption address answered 429 with Google's
     * "Sorry..." page. Asked once, handed to the page; for a while after, videos wanting captions
     * start on the page's player, and videos without captions still go native.
     */
    @Test
    fun `captions refused, page for a while`() {
        NativeVideoPlayer.extractionForTests = { captionStreams("<html>Sorry...</html>", code = 429) }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        report(c, state("otherVid001", 10, true).put("cc", true))
        try {
            c.open(url)
            settle({ c.nativeVideo.value == null }, maxMs = 8_000)
            assertEquals(mapOf(com.example.nativeplayer.NativeFallbackRule.CAPTIONS to 1), com.example.nativeplayer.NativeVideoStats.stats.value.fellBack)
            assertEquals("asked once", 1, captionRequests.get())
            assertTrue(com.example.nativeplayer.NativeCaptionLimit.active(System.currentTimeMillis()))
            c.webView.loadUrl("about:blank")
            c.open("https://m.youtube.com/watch?v=nativeVid02")
            settle(maxMs = 200)
            assertNull("captions wanted: the page's player from the start", c.nativeVideo.value)
            // Captions not wanted: native as usual.
            report(c, state("otherVid001", 10, true).put("cc", false))
            c.webView.loadUrl("about:blank")
            c.open("https://m.youtube.com/watch?v=nativeVid03")
            settle(maxMs = 200)
            assertEquals("nativeVid03", c.nativeVideo.value)
            assertEquals("nothing more asked", 1, captionRequests.get())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /**
     * Review of the native polish, finding 2: a failed caption fetch is remembered for the open, so
     * the CC check and Media3's text track (and its retries) do not ask YouTube again; an address
     * refused outright (403) gets no second try, and only a late one counts as expired.
     */
    @Test
    fun `caption failure asked once`() {
        val track = com.example.nativeplayer.NativeCaptionRule.Track("en", true, "https://www.youtube.com/api/timedtext?v=nativeVid01&lang=en&kind=asr&fmt=ttml")
        val empty = com.example.nativeplayer.NativeCaptionSource(track, captionClient(""), "nativeVid01")
        assertTrue(runCatching { empty.fetch() }.isFailure)
        assertEquals("two tries", 2, captionRequests.get())
        assertTrue(runCatching { empty.fetch() }.isFailure)
        assertTrue(runCatching { empty.fetch(again = true) }.isFailure)
        assertEquals("an answer without captions: nothing asked again", 2, captionRequests.get())
        assertFalse(empty.recoverable)
        captionRequests.set(0)
        val refused = com.example.nativeplayer.NativeCaptionSource(track, captionClient("", code = 403), "nativeVid01")
        assertTrue(runCatching { refused.fetch() }.isFailure)
        assertEquals("a refused address: one try", 1, captionRequests.get())
        assertTrue(refused.addressRefused)
        assertFalse(com.example.nativeplayer.NativeFallbackRule.remembered(com.example.nativeplayer.NativeFallbackRule.CAPTIONS_EXPIRED))
        assertTrue(com.example.nativeplayer.NativeFallbackRule.remembered(com.example.nativeplayer.NativeFallbackRule.CAPTIONS))
        // No answer at all (offline): asked again only after a while, or when the CC check asks.
        captionRequests.set(0)
        val offline = com.example.nativeplayer.NativeCaptionSource(
            track, okhttp3.OkHttpClient.Builder().addInterceptor { captionRequests.incrementAndGet(); throw java.io.IOException("offline") }.build(), "nativeVid01"
        )
        assertTrue(runCatching { offline.fetch() }.isFailure)
        assertEquals(2, captionRequests.get())
        assertTrue(offline.recoverable)
        assertTrue(runCatching { offline.fetch() }.isFailure)
        assertEquals("held", 2, captionRequests.get())
        assertTrue(runCatching { offline.fetch(again = true) }.isFailure)
        assertEquals("asked again", 4, captionRequests.get())
    }

    /**
     * Review of the native polish, finding 8: captions wanted and the video has some, but none the
     * native player would show (here only a dub's transcript): the page's player takes it at once.
     */
    @Test
    fun `no fitting caption track, to the page`() {
        NativeVideoPlayer.extractionForTests = {
            val base = streams { emptyList() }
            NativeVideoPlayer.TestStreams(
                base.videos, base.audios, base.renew, captionClient(vtt),
                captions = listOf(
                    com.example.nativeplayer.NativeCaptionRule.Track("ar", true, "https://www.youtube.com/api/timedtext?v=nativeVid01&lang=ar&kind=asr&variant=timing-optimized&fmt=ttml")
                )
            )
        }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        report(c, state("otherVid001", 10, true).put("cc", true))
        try {
            c.open(url)
            settle({ c.nativeVideo.value == null }, maxMs = 8_000)
            assertNull(c.nativeVideo.value)
            assertEquals(
                mapOf(com.example.nativeplayer.NativeFallbackRule.CAPTIONS_NO_TRACK to 1),
                com.example.nativeplayer.NativeVideoStats.stats.value.fellBack
            )
            assertEquals("nothing fetched", 0, captionRequests.get())
            assertTrue(preparedSources.isEmpty())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    @Test
    fun `downloads playing`() {
        val (vm, c) = newController()
        @Suppress("UNCHECKED_CAST")
        val source = StreamShieldViewModel::class.java.getDeclaredField("_playbackSource").apply { isAccessible = true }.get(vm)
            as kotlinx.coroutines.flow.MutableStateFlow<com.example.ui.PlaybackSource>
        source.value = com.example.ui.PlaybackSource.OFFLINE
        c.open(url)
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertFalse(player(c).active)
    }

    @Test
    fun `opened again, seeks when asked`() {
        val (_, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        val p = player(c)
        assertEquals(30_000L, p.positionMs())
        // Opened again without an asked time (the app's own resume): it stays where it is.
        c.open("https://m.youtube.com/watch?v=nativeVid01&t=200s")
        settle(maxMs = 100)
        assertEquals(30_000L, p.positionMs())
        // A Continue card or a link naming a time: there, still the same native open.
        c.open("https://m.youtube.com/watch?v=nativeVid01&t=90s", seekIfShown = true)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertTrue(p.active)
        assertEquals(90_000L, p.positionMs())
        assertFalse("not let go", scripts().any { "nativeLetGo(" in it })
    }

    /** Review tests-2: the page's old video still reports for a moment after the tap; that is not "the page moved on". */
    @Test
    fun `old video's report dropped`() {
        val (vm, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        report(c, state("otherVid001", 10, true))
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertTrue(player(c).active)
        assertFalse(scripts().any { "nativeLetGo(" in it })
        assertTrue(vm.videoState.value.videoId != "otherVid001")
    }

    /** Review tests-5: the user's own seek on the page's player (seen by the handover watch) ends the guard. */
    @Test
    fun `page seek ends guard`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        c.seekTo(45)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        pageSays("playing", t = 10, us = true)
        advance(NativeHandover.HOLD_MS + 1_000L)
        report(c, state("nativeVid01", 10, true))
        assertEquals("the user's seek, not the handover point", 10, vm.videoState.value.positionSec)
    }

    // ---- prepared streams: the 403 fix's wiring into the player (review tests-3, data-3/4/5) ----

    /** The media sources prepare() made (NativeVideoPlayer.preparedForTests). */
    private val preparedSources = java.util.Collections.synchronizedList(ArrayList<androidx.media3.exoplayer.source.MediaSource>())

    /** The player's own requests wait here (nothing is served, nothing plays). */
    private val served = CountDownLatch(1)
    private val checks = java.util.concurrent.atomic.AtomicInteger()

    private fun streamAddress(itag: Int, src: String, clen: Long = 4_000_000L) =
        "https://rr1---sn-test.googlevideo.com/videoplayback?itag=$itag&c=WEB&clen=$clen&dur=250.0&src=$src"

    /** A media server stand-in: the check past the first minute is refused (a limited extraction). */
    private val streamClient = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        if (request.header("Range").orEmpty().startsWith("bytes=0-")) {
            try { served.await(20, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            throw java.io.IOException("not served in tests")
        }
        checks.incrementAndGet()
        okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(403).message("Forbidden")
            .body(ByteArray(0).toResponseBody(null)).build()
    }.build()

    private fun streams(renew: () -> List<String>) = NativeVideoPlayer.TestStreams(
        videos = listOf(com.example.download.VideoCandidate(streamAddress(247, "v"), 720, 30, "vp9", 1_000_000, com.example.download.Container.WEBM, true)),
        audios = listOf(com.example.download.AudioCandidate(streamAddress(251, "a", 4_100_000L), 135_000, "opus", com.example.download.Container.WEBM, true)),
        renew = renew,
        client = streamClient
    )

    private fun prepared(c: BrowserController): com.example.nativeplayer.NativeStreamAddresses {
        settle({ player(c).addressesForTests != null }, maxMs = 5_000)
        return player(c).addressesForTests!!
    }

    @Test
    fun `prepared renews late, stop closes`() {
        val renewals = java.util.concurrent.atomic.AtomicInteger()
        NativeVideoPlayer.extractionForTests = { streams { renewals.incrementAndGet(); emptyList() } }
        val (vm, c) = newController()
        setOnline(vm, true)
        try {
            c.open(url)
            val book = prepared(c)
            assertEquals("the picture and the sound, merged", 1, preparedSources.size)
            assertTrue(preparedSources[0] is androidx.media3.exoplayer.source.MergingMediaSource)
            settle({ checks.get() >= 1 }, maxMs = 5_000)
            assertEquals("the check ahead ran", 1, checks.get())
            Thread.sleep(300)
            assertEquals("nothing renewed before the video has played", 0, renewals.get())
            assertFalse(book.renewalsAheadAllowed)
            // Another page: the native player lets go, and the open's book with it.
            c.load("https://m.youtube.com/watch?v=otherVid002")
            settle(maxMs = 100)
            assertNull(c.nativeVideo.value)
            assertNull("closed: no renewal after the open ended", book.renewAfterRefusal(streamAddress(251, "a", 4_100_000L)))
            Thread.sleep(200)
            assertEquals(0, renewals.get())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    private class ReCaptchaException : Exception("confirm you're not a bot")

    /** Review data-3: a renewal stopped by the bot check hands the video over as "bot check", which pauses native opens. */
    @Test
    fun `bot check while renewing`() {
        NativeVideoPlayer.extractionForTests = { id ->
            if (id == "nativeVid01") streams { throw ReCaptchaException() } else { release.await(60, TimeUnit.SECONDS); null }
        }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        try {
            c.open(url)
            prepared(c).allowRenewalsAhead()   // as after a few seconds of play
            settle({ c.nativeVideo.value == null }, maxMs = 5_000)
            assertNull(c.nativeVideo.value)
            assertEquals(mapOf("bot check" to 1), com.example.nativeplayer.NativeVideoStats.stats.value.fellBack)
            assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
            // The pause after a bot check: the next video stays on the page.
            c.open("https://m.youtube.com/watch?v=otherVid002")
            settle(maxMs = 100)
            assertNull(c.nativeVideo.value)
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /** Review data-4: the check ahead's "still limited" hands the video over near its start, not at the minute. */
    @Test
    fun `still limited, handed over`() {
        NativeVideoPlayer.extractionForTests = { streams { listOf(streamAddress(251, "other", 3_999_999L)) } }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        try {
            c.open(url)
            prepared(c).allowRenewalsAhead()
            settle({ c.nativeVideo.value == null }, maxMs = 5_000)
            assertNull(c.nativeVideo.value)
            assertEquals(mapOf(com.example.nativeplayer.NativeFallbackRule.LIMITED to 1), com.example.nativeplayer.NativeVideoStats.stats.value.fellBack)
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /**
     * Final check of 28 Dec 2026 (defect A): a Short opened as /watch?v= played natively; at its
     * end the page's next() went to its /shorts/ page, which failed. A Short the extraction names
     * (isShortFormContent) goes to the page's player.
     */
    @Test
    fun `extracted Short to the page`() {
        NativeVideoPlayer.extractionForTests = { id ->
            if (id == "nativeVid01") NativeVideoPlayer.TestStreams(
                videos = streams { emptyList() }.videos, audios = streams { emptyList() }.audios,
                renew = { emptyList() }, client = streamClient, short = true
            ) else null
        }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        try {
            c.open(url)
            settle({ c.nativeVideo.value == null }, maxMs = 5_000)
            assertNull(c.nativeVideo.value)
            assertShortToPage()
            assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
            assertTrue("nothing prepared", preparedSources.isEmpty())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /** Final review finding 5: a Short handed to the page stays on the page; it is not a fallback. */
    private fun assertShortToPage() {
        val stats = com.example.nativeplayer.NativeVideoStats.stats.value
        assertEquals("not a fallback", emptyMap<String, Int>(), stats.fellBack)
        assertEquals(1, stats.shortsToPage)
        assertEquals("0 played, 0 fell back, 1 Short left to the page", com.example.nativeplayer.NativeVideoStats.line(stats))
    }

    /** An upright video of up to 3 minutes (the picture's width below its height). */
    private fun uprightStreams(durationSec: Int) = NativeVideoPlayer.TestStreams(
        videos = listOf(
            com.example.download.VideoCandidate(streamAddress(247, "v"), 1280, 30, "vp9", 1_000_000, com.example.download.Container.WEBM, true, width = 720)
        ),
        audios = streams { emptyList() }.audios, renew = { emptyList() }, client = streamClient, durationSec = durationSec
    )

    /**
     * Smoke test of 28 Dec 2026 (item 2): a Short opened as /watch?v= with an empty library played
     * natively, because NewPipe's isShortFormContent is false for a lookup by id. An upright video
     * of up to 3 minutes is asked about at YouTube's /shorts/ address; a Short (200) goes to the
     * page's player before anything is prepared, and the answer is kept, so the next open of it
     * stays on the page at once.
     */
    @Test
    fun `unknown upright Short asked at its shorts address`() {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        NativeVideoPlayer.extractionForTests = { id -> if (id == "nativeVid01") uprightStreams(40) else null }
        NativeVideoPlayer.shortsAnswerForTests = { asked.incrementAndGet(); true }
        val (vm, c) = newController()
        setOnline(vm, true)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        try {
            c.open(url)
            settle({ c.nativeVideo.value == null }, maxMs = 5_000)
            assertNull(c.nativeVideo.value)
            assertEquals(1, asked.get())
            assertShortToPage()
            assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
            assertTrue("nothing prepared", preparedSources.isEmpty())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /** An upright video YouTube does not call a Short (303 to /watch) plays natively; a landscape one is not asked about. */
    @Test
    fun `upright non-Short and landscape videos play natively`() {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        NativeVideoPlayer.extractionForTests = { id -> if (id == "nativeVid01") uprightStreams(40) else null }
        NativeVideoPlayer.shortsAnswerForTests = { asked.incrementAndGet(); false }
        val (vm, c) = newController()
        setOnline(vm, true)
        try {
            c.open(url)
            prepared(c)
            assertEquals("the native player has it", "nativeVid01", c.nativeVideo.value)
            assertEquals(1, asked.get())
            assertTrue(com.example.nativeplayer.NativeVideoStats.stats.value.fellBack.isEmpty())
            // A short landscape video (the usual streams): nothing asked.
            NativeVideoPlayer.extractionForTests = { streams { emptyList() } }
            c.open("https://m.youtube.com/watch?v=otherVid002")
            settle({ preparedSources.size >= 2 }, maxMs = 5_000)
            assertEquals("prepared after its extraction", 2, preparedSources.size)
            assertEquals("otherVid002", c.nativeVideo.value)
            assertEquals("a landscape video is not asked about", 1, asked.get())
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    // ---- Make-before-break (NativeSwitchRule; the fallback audit of 28 Dec 2026, A) ----

    /** The native player's position and buffer as the switch reads them (no ExoPlayer in unit tests). */
    private var nativePos = 40_000L
    private var nativeBuffered = 70_000L
    private var nativeWaiting = false

    /** The page's answer to nativePrepareState. */
    private fun prepSays(s: String, t: Double = 0.0, f: Boolean = false, be: Double = -1.0, bs: Double = -1.0) {
        val json = JSONObject().put("s", s).put("t", t).put("rs", if (s == "ready") 4 else 0).put("f", f).put("be", be).put("bs", bs).toString()
        AnsweringWebView.answers["nativePrepareState("] = { JSONObject.quote(json) }
    }

    /** A native video playing at [nativePos] with media buffered, the page answering as it would. */
    private fun preparing(wait: String = "0", prepare: String = "\"ok\""): Pair<StreamShieldViewModel, BrowserController> {
        NativeVideoPlayer.prepareInputsForTests = {
            NativeVideoPlayer.PrepareInputs(nativePos, nativeBuffered, waiting = nativeWaiting, wantPlay = true, speed = 1f)
        }
        AnsweringWebView.answers["nativePrerollWait("] = { wait }
        AnsweringWebView.answers["nativePrepare("] = { prepare }
        AnsweringWebView.answers["nativeSwitch("] = { "\"ok\"" }
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        prepSays("loading")
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        assertEquals("nativeVid01", c.nativeVideo.value)
        return vm to c
    }

    /**
     * A refused address with media buffered: the native player plays on while the page's player
     * loads the video paused a little ahead (its streams kept), and the switch comes once the page
     * is ready and the native position has reached that point: one nativeSwitch to the
     * millisecond, no second load (nativeFallback), the notification held "playing" through it.
     */
    @Test
    fun `prepared switch`() {
        val (vm, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        assertEquals("still native while the page prepares", "nativeVid01", c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "setConfig(" in it && "\"nativePrepare\":\"nativeVid01\"" in it })
        assertTrue(scripts().toString(), scripts().any { "nativePrepare(\"nativeVid01\", 43.000)" in it })
        // Loading: nothing switches, whatever the time.
        advance(3_000)
        assertEquals("nativeVid01", c.nativeVideo.value)
        // Ready, the native position not at the point yet: still native.
        prepSays("ready", 43.0)
        nativePos = 42_500L
        advance(500)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().toString(), scripts().any { "nativeSwitch(" in it })
        // At the point: the switch, once.
        nativePos = 43_010L
        advance(600)
        assertNull(c.nativeVideo.value)
        val switches = scripts().filter { "nativeSwitch(" in it }
        assertEquals(switches.toString(), 1, switches.size)
        assertTrue(switches.first(), "nativeSwitch(\"nativeVid01\", 43.010, true, true)" in switches.first())
        assertFalse("ready in time: never moved", scripts().any { "nativeRetarget(" in it })
        assertFalse("no second load", scripts().any { "nativeFallback(" in it })
        val last = scripts().last { "setConfig(" in it }
        assertTrue(last, "\"nativePrepare\":\"\"" in last && "\"nativeVideo\":\"\"" in last)
        // The page's reports from the point pass; one from before it (YouTube's own start) does not.
        report(c, state("nativeVid01", 0, false))
        assertTrue("held: ${vm.videoState.value}", vm.videoState.value.videoId != "nativeVid01" || vm.videoState.value.positionSec != 0)
        assertTrue(com.example.nativeplayer.NativeVideoStats.stats.value.fellBack.toString(),
            com.example.nativeplayer.NativeVideoStats.stats.value.fellBack.isNotEmpty())
    }

    /** The lead follows the page's predicted pre-roll wait, and stays inside the native buffer. */
    @Test
    fun `prepared lead`() {
        nativeBuffered = 44_000L
        val (_, c) = preparing(wait = "4000")
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        // 40 s + 7 s (the wait + 3 s) would pass the buffer's end (44 s): 43.5 s.
        assertTrue(scripts().toString(), scripts().any { "nativePrepare(\"nativeVid01\", 43.500)" in it })
        assertEquals("nativeVid01", c.nativeVideo.value)
    }

    /**
     * The page ready only after the native position passed its point (the final check's pre-roll
     * runs: a seek at the switch cost 1-3 s of silence): it moves ahead, still paused, while the
     * native player plays on, and the switch comes at the new point with no seek. Moves are spent
     * after MAX_RETARGETS: then the switch seeks it, as before.
     */
    @Test
    fun `prepared page ready late moves ahead`() {
        nativeBuffered = 80_000L
        AnsweringWebView.answers["nativeRetarget("] = { "\"ok\"" }
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "nativePrepare(\"nativeVid01\", 43.000)" in it })
        // Ready, but the native position is 1.3 s past the point.
        nativePos = 44_300L
        prepSays("ready", 43.0, be = 60.0)
        advance(600)
        assertEquals("still native", "nativeVid01", c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeRetarget(\"nativeVid01\", 48.300)" in it })
        assertFalse(scripts().any { "nativeSwitch(" in it })
        // Seeking there: loading.
        prepSays("loading")
        nativePos = 45_000L
        advance(600)
        assertEquals("nativeVid01", c.nativeVideo.value)
        // Ready at the new point before the native position: the switch once it gets there.
        prepSays("ready", 48.3, be = 70.0)
        nativePos = 48_000L
        advance(600)
        assertEquals("nativeVid01", c.nativeVideo.value)
        nativePos = 48_310L
        advance(600)
        assertNull(c.nativeVideo.value)
        val switches = scripts().filter { "nativeSwitch(" in it }
        assertEquals(switches.toString(), 1, switches.size)
        assertTrue(switches.first(), "nativeSwitch(\"nativeVid01\", 48.310, true, true)" in switches.first())
        assertEquals(1, scripts().count { "nativeRetarget(" in it })
        assertFalse("no second load", scripts().any { "nativeFallback(" in it })
    }

    /** A page that stays late after MAX_RETARGETS moves, or cannot move: the switch, with its seek. */
    @Test
    fun `prepared page late twice then switches`() {
        nativeBuffered = 80_000L
        AnsweringWebView.answers["nativeRetarget("] = { "\"ok\"" }
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        nativePos = 44_300L
        prepSays("ready", 43.0)
        advance(600)
        // Ready again, late again (the page still answers its old time).
        nativePos = 49_000L
        prepSays("ready", 48.3)
        advance(600)
        assertEquals(2, scripts().count { "nativeRetarget(" in it })
        assertEquals("nativeVid01", c.nativeVideo.value)
        nativePos = 53_500L
        prepSays("ready", 53.0)
        advance(600)
        assertNull("moves spent: switched", c.nativeVideo.value)
        assertEquals(2, scripts().count { "nativeRetarget(" in it })
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\", 53.500, true, true)" in it })
    }

    /** A page that cannot move (no media of it yet: 'no'): the next look switches, with its seek. */
    @Test
    fun `prepared page refusing to move switches`() {
        nativeBuffered = 80_000L
        AnsweringWebView.answers["nativeRetarget("] = { "\"no\"" }
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        nativePos = 44_300L
        prepSays("ready", 43.0)
        advance(600)
        assertEquals(1, scripts().count { "nativeRetarget(" in it })
        nativePos = 44_800L
        advance(600)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\", 44.800, true, true)" in it })
    }

    /** The user's pause while the page prepares: the switch now, paused (paused stays paused). */
    @Test
    fun `prepared pause`() {
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("limited addresses"))
        settle(maxMs = 100)
        c.pause()
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\", 40.000, false, true)" in it })
        assertFalse(scripts().any { "nativeFallback(" in it })
    }

    /** The native buffer runs out (a stall, the player's error) before the page is ready: the switch at once, no second load. */
    @Test
    fun `prepared drained`() {
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        nativePos = 44_000L
        nativeWaiting = true
        // What a stall or the player's error does while preparing.
        assertTrue(NativeTestFallback.handler!!.invoke("test: stall"))
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\", 44.000, true, true)" in it })
        assertFalse(scripts().any { "nativeFallback(" in it })
    }

    /**
     * A page still loading is waited for (the cap itself: NativeSwitchRuleTest); a failure of the
     * native player meanwhile (here its stand-in extraction running out of time, as a stall or
     * the player's error would) switches at once to the page already loading, no second load.
     */
    @Test
    fun `prepared waits for the page`() {
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        advance(com.example.nativeplayer.NativeFallbackRule.FIRST_EXTRACT_TIMEOUT_MS - 2_000)
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().any { "nativeSwitch(" in it })
        advance(3_000)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\"" in it })
        assertFalse(scripts().any { "nativeFallback(" in it })
    }

    /** The page cannot prepare (no player), or too little is buffered: today's hand-over at once. */
    @Test
    fun `prepare refused`() {
        val (_, c) = preparing(prepare = "\"no\"")
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
        assertFalse(scripts().any { "nativeSwitch(" in it })
    }

    @Test
    fun `prepare too little buffered`() {
        nativeBuffered = 41_000L
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        assertNull(c.nativeVideo.value)
        assertFalse(scripts().toString(), scripts().any { "nativePrepare(\"nativeVid01\"" in it })
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\"" in it })
    }

    /**
     * The production trigger: a player request refused for good (ChunkedStreamDataSource ->
     * NativeStreamAddresses.refusedForGood -> onRefusedForGood) starts the page's preparing while
     * the native player plays on (review of release-final, finding 5).
     */
    @Test
    fun `prepared from a refused request`() {
        NativeVideoPlayer.extractionForTests = { streams { emptyList() } }
        val (_, c) = preparing()
        try {
            val book = prepared(c)
            assertFalse(scripts().any { "nativePrepare(\"nativeVid01\"" in it })
            book.refusedForGood(403)
            settle({ scripts().any { "nativePrepare(\"nativeVid01\"" in it } }, maxMs = 2_000)
            assertTrue(scripts().toString(), scripts().any { "nativePrepare(\"nativeVid01\", 43.000)" in it })
            assertEquals("still native while the page prepares", "nativeVid01", c.nativeVideo.value)
            assertFalse(scripts().any { "nativeFallback(" in it })
        } finally {
            served.countDown()
            c.destroy()
        }
    }

    /**
     * Offline while the page prepares and is not ready (review of release-final, finding 2): the
     * native player plays on (nothing switches to a page that cannot load, not even at the cap),
     * and once its buffer ran out the video is handed over the old way, which waits for the
     * network before the page is asked.
     */
    @Test
    fun `prepared offline plays on, then waits for the network`() {
        val (vm, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        setOnline(vm, false)
        advance(com.example.nativeplayer.NativeSwitchRule.CAP_MS + 1_000)
        assertEquals("plays on natively", "nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().toString(), scripts().any { "nativeSwitch(" in it })
        assertTrue("the page drops the preparing", scripts().any { "nativePrepareCancel(\"nativeVid01\", true)" in it })
        assertNull("no longer preparing", player(c).preparing)
    }

    /**
     * Review of 5308de4..cb33eb7, finding 1: offline, a page ready at the point whose buffered
     * range ends before the native buffer does is not switched to (it would stall where the
     * native player still had media): the native player plays on and the page keeps its copy
     * silent. One that outlasts it is switched to, at the point.
     */
    @Test
    fun `prepared offline page shorter than native`() {
        nativeBuffered = 90_000L
        val (vm, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        setOnline(vm, false)
        nativePos = 43_000L
        prepSays("ready", 43.0, be = 53.0, bs = 42.5)
        advance(600)
        assertEquals("plays on natively", "nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().toString(), scripts().any { "nativeSwitch(" in it })
        assertTrue(scripts().toString(), scripts().any { "nativePrepareCancel(\"nativeVid01\", true)" in it })
    }

    @Test
    fun `prepared offline page outlasting native switches`() {
        nativeBuffered = 50_000L
        val (vm, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        setOnline(vm, false)
        nativePos = 43_000L
        prepSays("ready", 43.0, be = 60.0, bs = 42.5)
        advance(600)
        assertNull(c.nativeVideo.value)
        assertTrue(scripts().toString(), scripts().any { "nativeSwitch(\"nativeVid01\", 43.000, true, false)" in it })
    }

    @Test
    fun `prepared offline drained hands over when back online`() {
        val (vm, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        setOnline(vm, false)
        nativePos = 44_000L
        nativeWaiting = true
        assertTrue(NativeTestFallback.handler!!.invoke("test: stall"))
        settle(maxMs = 100)
        assertFalse(scripts().toString(), scripts().any { "nativeSwitch(" in it })
        assertFalse("not asked while offline", scripts().any { "nativeFallback(" in it })
        setOnline(vm, true)
        settle({ scripts().any { "nativeFallback(\"nativeVid01\"" in it } }, maxMs = 2_000)
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\"" in it })
        assertFalse(scripts().any { "nativeSwitch(" in it })
    }

    /** Another video opened while the page prepares: the page is told, nothing switches. */
    @Test
    fun `prepare cancelled`() {
        val (_, c) = preparing()
        assertTrue(NativeTestFallback.prepareHandler!!.invoke("HTTP 403"))
        settle(maxMs = 100)
        c.open("https://m.youtube.com/watch?v=otherVid001")
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "nativePrepareCancel(\"nativeVid01\", false)" in it })
        prepSays("ready", 42.0)
        nativePos = 43_000L
        advance(1_000)
        assertFalse(scripts().any { "nativeSwitch(" in it })
    }

    /** A hand-over for captions shows them on the page's player for that video. */
    @Test
    fun `captions on the page`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("captions"))
        settle(maxMs = 100)
        assertTrue(scripts().toString(), scripts().any { "showCaptionsFor(\"nativeVid01\")" in it })
    }

    @Test
    fun `no captions for other causes`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        c.open(url)
        settle(maxMs = 100)
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        assertTrue(NativeTestFallback.handler!!.invoke("test: unit"))
        settle(maxMs = 100)
        assertFalse(scripts().toString(), scripts().any { "showCaptionsFor(" in it })
    }

    /** Defect A: a Short the library knows (videos.isShort), opened as /watch?v=, goes to the page's player. */
    @Test
    fun `library Short to the page`() {
        val (vm, c) = newController()
        setOnline(vm, true)
        kotlinx.coroutines.runBlocking {
            com.example.data.StreamShieldDatabase.getInstance(harness.app).libraryDao().upsertVideo(
                com.example.data.VideoEntity("nativeVid01", "A Short", "UC1", "C", 30, 0L, false, 1L, isShort = true)
            )
        }
        AnsweringWebView.answers["nativeFallback("] = { "\"ok\"" }
        c.open(url)
        settle({ c.nativeVideo.value == null }, maxMs = 5_000)
        assertNull(c.nativeVideo.value)
        assertShortToPage()
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 30, true)" in it })
    }
}
