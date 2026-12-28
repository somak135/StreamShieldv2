package com.example.browser

import android.os.Looper
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.WebVideoState
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.testing.HangGuard
import com.example.ui.StreamShieldViewModel
import com.example.ui.settle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowWebView
import java.time.Duration
import java.util.Collections

/**
 * The player page resting after a long pause in the background (idea 4, PageRestRule) is woken
 * before every play path reaches it: [BrowserController] keeps it alive again first, and the
 * page's command follows once Chromium was told (each script is logged with the keep-alive state
 * it found).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [WakeLogWebView::class])
class PageWakeTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val harness = ControllerHarness()

    @Before
    fun setUp() {
        harness.setUp()
        WakeLogWebView.scripts.clear()
    }

    @After
    fun tearDown() = harness.tearDown()

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            left -= 500
        }
    }

    private fun video(playing: Boolean, userPaused: Boolean = false) = WebVideoState(
        videoId = "wakeVideo01", url = "https://m.youtube.com/watch?v=wakeVideo01", title = "A video",
        channel = "A channel", durationSec = 300, lengthSec = 300, positionSec = 100,
        isPlaying = playing, pageUserPaused = userPaused
    )

    /** The app hidden, the video paused by the user for over 2 minutes: the page rests. */
    private fun resting(vm: StreamShieldViewModel, controller: BrowserController) {
        vm.onVideoState(video(playing = true))
        settle(maxMs = 50)
        vm.onVideoState(video(playing = false, userPaused = true))
        settle(maxMs = 50)
        assertTrue("kept alive while paused", controller.webView.keepAlive)
        pass(121_000)
        settle(maxMs = 50)
        assertTrue(vm.playerPageResting.value)
        assertFalse("rests", controller.webView.keepAlive)
        WakeLogWebView.scripts.clear()
    }

    private fun hiddenPair(): Pair<StreamShieldViewModel, BrowserController> {
        val (vm, controller) = harness.newViewModelAndController()
        vm.setAppVisible(false)
        settle(maxMs = 50)
        return vm to controller
    }

    /** [call] reached the page, and only after the page was kept alive again. */
    private fun assertWokenThen(call: String) {
        val sent = WakeLogWebView.scripts.filter { it.first.contains(call) }
        assertTrue("$call sent: ${WakeLogWebView.scripts.map { it.first.take(80) }}", sent.isNotEmpty())
        assertTrue("$call found the page kept alive", sent.all { it.second })
    }

    @Test
    fun `playback commands wake the page first`() {
        val (vm, controller) = hiddenPair()
        val commands = listOf(
            PlaybackCommand.PLAY to "play()",
            PlaybackCommand.TOGGLE to "togglePlay()",
            PlaybackCommand.NEXT to "next()",
            PlaybackCommand.PREVIOUS to "previous()"
        )
        for ((command, call) in commands) {
            resting(vm, controller)
            PlaybackCommands.send(command)
            settle(maxMs = 50)
            assertTrue("$command keeps the page alive at once", controller.webView.keepAlive)
            assertFalse("$command woke it", vm.playerPageResting.value)
            // The command waits a moment for Chromium to show the page.
            assertTrue("$command waits", WakeLogWebView.scripts.none { it.first.contains(call) })
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
            assertWokenThen(call)
        }
    }

    @Test
    fun `opening and loading wake the page`() {
        val (vm, controller) = hiddenPair()
        resting(vm, controller)
        controller.open("https://m.youtube.com/watch?v=wakeVideo02")
        assertTrue("open", controller.webView.keepAlive)
        assertFalse(vm.playerPageResting.value)

        resting(vm, controller)
        controller.loadAndStart("https://music.youtube.com/watch?v=wakeSong001")
        assertTrue("the way back from downloaded songs", controller.webView.keepAlive)

        resting(vm, controller)
        controller.loadKeepingMusic("https://music.youtube.com/search?q=abba")
        assertTrue("a YouTube Music page", controller.webView.keepAlive)

        resting(vm, controller)
        controller.refreshPage()
        assertTrue("pull to refresh", controller.webView.keepAlive)
    }

    @Test
    fun `a pause after a wake keeps its order`() {
        val (vm, controller) = hiddenPair()
        resting(vm, controller)
        PlaybackCommands.send(PlaybackCommand.PLAY)
        PlaybackCommands.send(PlaybackCommand.PAUSE)
        settle(maxMs = 50)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        val calls = WakeLogWebView.scripts.map { it.first }.filter { it.contains(".play()") || it.contains(".pause()") }
        assertEquals(2, calls.size)
        assertTrue(calls[0].contains(".play()"))
        assertTrue(calls[1].contains(".pause()"))
    }

    /** The network's state as NetworkMonitor reports it (its private setter). */
    private fun setOnline(vm: StreamShieldViewModel, online: Boolean) {
        val monitor = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }.get(vm)
        monitor.javaClass.getDeclaredMethod("set", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(monitor, online)
        settle(maxMs = 50)
    }

    private fun index(prefix: String, from: Int = 0): Int =
        WakeLogWebView.scripts.withIndex().indexOfFirst { it.index >= from && it.value.first.contains(prefix) }

    /**
     * Review of idea 4, weak test: Chromium itself is told. With the window hidden, a rest tells
     * it the real visibility, and a wake tells it "visible" before the play reaches the page.
     */
    @Test
    fun `Chromium is told visible before the play`() {
        val (vm, controller) = hiddenPair()
        controller.webView.dispatchWindowVisibilityChanged(View.GONE)
        resting(vm, controller)
        // resting() cleared the log after the rest: the rest itself told GONE.
        assertEquals(View.GONE, WakeLogWebView.lastVisibility)
        PlaybackCommands.send(PlaybackCommand.PLAY)
        settle(maxMs = 50)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        val visible = index("vis:${View.VISIBLE}")
        val play = index(".play()")
        assertTrue("told visible: ${WakeLogWebView.scripts}", visible >= 0)
        assertTrue("then the play: ${WakeLogWebView.scripts}", play > visible)
    }

    /**
     * Review of idea 4, finding 1: a failed load tried again when the network is back (or on a
     * timer) goes into a page that may rest; it is woken before the load.
     */
    @Test
    fun `a failed load retried wakes the page`() {
        val (vm, controller) = hiddenPair()
        setOnline(vm, false)
        resting(vm, controller)
        val lazyRetry = BrowserController::class.java.getDeclaredField("loadRetry\$delegate").apply { isAccessible = true }.get(controller) as Lazy<*>
        val retry = lazyRetry.value as PageLoadRetry
        retry.onMainFrameError("https://m.youtube.com/watch?v=wakeVideo01", WebViewClient.ERROR_HOST_LOOKUP)
        assertFalse(controller.webView.keepAlive)
        setOnline(vm, true)
        assertEquals("https://m.youtube.com/watch?v=wakeVideo01", shadowOf(controller.webView).lastLoadedUrl)
        assertTrue("woken for the reload", controller.webView.keepAlive)
        assertFalse(vm.playerPageResting.value)
    }

    /**
     * Review of idea 4, finding 2: what goes to the page outside page commands (here the config)
     * waits behind a command sent before it after a wake, so it arrives in the order sent.
     */
    @Test
    fun `the config waits behind a play after a wake`() {
        val (vm, controller) = hiddenPair()
        resting(vm, controller)
        controller.play()
        BrowserController::class.java.getDeclaredMethod("pushConfig", String::class.java).apply { isAccessible = true }
            .invoke(controller, "{}")
        assertTrue("both wait: ${WakeLogWebView.scripts}", WakeLogWebView.scripts.none { it.first.contains("setConfig({})") })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        val play = index(".play()")
        val config = index("setConfig({})")
        assertTrue("play then config: ${WakeLogWebView.scripts}", play >= 0 && config > play)
    }

    /**
     * The merge with the native player: its hand-over to the page (also after waiting for the
     * network) and its next video (at its end with Autoplay) wake a resting page before the page
     * is asked anything.
     */
    @Test
    fun `native hand-over and next wake the page`() {
        val (vm, controller) = hiddenPair()
        setOnline(vm, true)
        val fellBack = BrowserController::class.java.getDeclaredMethod(
            "nativeFellBack", String::class.java, Int::class.javaPrimitiveType, String::class.java, Boolean::class.javaPrimitiveType,
            Long::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val advance = BrowserController::class.java.getDeclaredMethod(
            "advanceFromNative", String::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }

        resting(vm, controller)
        // (-1: today's hand-over, not a make-before-break switch.)
        fellBack.invoke(controller, "wakeVideo01", 40, "test", false, -1L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertWokenThen("nativeFallback(")

        // Offline: the hand-over waits for the network, which comes back after the page rested again.
        setOnline(vm, false)
        fellBack.invoke(controller, "wakeVideo01", 40, "test", false, -1L)
        resting(vm, controller)
        setOnline(vm, true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertWokenThen("nativeFallback(")

        resting(vm, controller)
        advance.invoke(controller, "wakeVideo01", true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertWokenThen("nextAfter(")
    }

    @Test
    fun `an awake page sends at once`() {
        val (vm, controller) = hiddenPair()
        vm.onVideoState(video(playing = false, userPaused = true))
        settle(maxMs = 50)
        WakeLogWebView.scripts.clear()
        PlaybackCommands.send(PlaybackCommand.PLAY)
        settle(maxMs = 50)
        // Not resting: no wait.
        assertWokenThen("play()")
        assertTrue(controller.webView.keepAlive)
    }
}

/** Records every script with the page's keep-alive state when it was sent. */
@Implements(WebView::class)
class WakeLogWebView : ShadowWebView() {
    @RealObject
    private lateinit var view: WebView

    @Implementation
    public override fun evaluateJavascript(script: String?, callback: ValueCallback<String>?) {
        script?.let { scripts += it to ((view as? KeepAliveWebView)?.keepAlive ?: false) }
        super.evaluateJavascript(script, callback)
    }

    /** What Chromium is told about the window's visibility (KeepAliveWebView's super call). */
    @Implementation
    protected fun onWindowVisibilityChanged(visibility: Int) {
        lastVisibility = visibility
        scripts += "vis:$visibility" to ((view as? KeepAliveWebView)?.keepAlive ?: false)
    }

    companion object {
        val scripts: MutableList<Pair<String, Boolean>> = Collections.synchronizedList(ArrayList())
        @Volatile var lastVisibility = View.VISIBLE
    }
}
