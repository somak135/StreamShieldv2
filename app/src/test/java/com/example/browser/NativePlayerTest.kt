package com.example.browser

import android.view.View
import android.webkit.WebChromeClient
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

    @Test
    fun `fallback hands over`() {
        val (vm, c) = newController()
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
        assertTrue(scripts().toString(), scripts().any { "nativeFallback(\"nativeVid01\", 45)" in it })
        // The page's player has not reached 0:45 yet: its "0:00, paused" is not the app's.
        report(c, state("nativeVid01", 0, false))
        assertTrue("held: ${vm.videoState.value}", vm.videoState.value.videoId != "nativeVid01" || vm.videoState.value.positionSec != 0)
        report(c, state("nativeVid01", 40, true))
        assertEquals("nativeVid01", vm.videoState.value.videoId)
        assertEquals(40, vm.videoState.value.positionSec)
        // No native video: the test fallback does nothing.
        assertFalse(NativeTestFallback.handler!!.invoke("test: unit"))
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
