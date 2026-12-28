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
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The native video experiment in [BrowserController] (review of Stage 0): while the native player
 * has a video (here still "extracting": a stand-in holds NewPipe's extraction, no request leaves),
 * toggles go by the wanted state, the page's full screen is refused, Next opens the video the
 * page's watch-next response named, a forced fallback hands over at the time asked for, and the
 * page's reports of that video are held until its player has caught up. Captions chosen on
 * m.youtube keep videos on the page, also after YouTube Music's reports. The page's answers come
 * from [AnsweringWebView].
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
        NativeVideoPlayer.extractionForTests = { release.await(60, TimeUnit.SECONDS) }
    }

    @After
    fun tearDown() {
        release.countDown()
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

    /** Review of round 2, tests-2: the page's old video's late reports, before it shows the native one, are dropped. */
    @Test
    fun `old video's reports dropped`() {
        val (vm, c) = newController()
        c.open(url)
        settle(maxMs = 100)
        report(c, state("otherVid001", 10, true))
        assertEquals("nativeVid01", c.nativeVideo.value)
        assertFalse(scripts().any { "nativeLetGo(" in it })
        assertTrue(vm.videoState.value.videoId != "otherVid001")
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
        NativeVideoPlayer.extractionForTests = { extractions.incrementAndGet() }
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

    @Test
    fun `captions kept after songs`() {
        val (_, c) = newController()
        report(c, state("otherVid001", 10, true).put("cc", true))
        assertTrue(PageCaptions(harness.app).pageOn)
        // A YouTube Music report carries no cc: the choice stays.
        report(c, state("songAAAAAA1", 10, true).put("url", "https://music.youtube.com/watch?v=songAAAAAA1"))
        assertTrue(PageCaptions(harness.app).pageOn)
        c.open(url)
        settle(maxMs = 100)
        assertNull("captions on: the page's player", c.nativeVideo.value)
        report(c, state("otherVid001", 10, true).put("cc", false))
        c.open("https://m.youtube.com/watch?v=nativeVid02")
        settle(maxMs = 100)
        assertEquals("nativeVid02", c.nativeVideo.value)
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
}
