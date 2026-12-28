package com.example.browser

import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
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

    companion object {
        val scripts: MutableList<Pair<String, Boolean>> = Collections.synchronizedList(ArrayList())
    }
}
