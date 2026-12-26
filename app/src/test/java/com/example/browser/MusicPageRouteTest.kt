package com.example.browser

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.recommend.ChannelAvatars
import com.example.ui.AppTab
import com.example.ui.StreamShieldViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWebView
import java.time.Duration
import java.util.Collections

/**
 * How [BrowserController] opens a YouTube Music search or artist page ([MusicPageOpen]): inside a
 * loaded YouTube Music page (shield.js `openMusicPage`), so a song playing goes on; loaded when a
 * YouTube video is there, when the page refuses, or when YouTube Music's request then fails or
 * stalls. The page's answers come from [AnsweringWebView].
 * (Short test names: Robolectric names its temp folder after them, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [AnsweringWebView::class])
class MusicPageRouteTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private var activity: ActivityController<ComponentActivity>? = null
    private val songPage = "https://music.youtube.com/watch?v=songAAAAAA1"
    private val search = "https://music.youtube.com/search?q=rick%20ross"

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        AnsweringWebView.scripts.clear()
        AnsweringWebView.answers.clear()
    }

    @After
    fun tearDown() {
        activity?.pause()?.stop()?.destroy()
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    private fun newController(): Pair<StreamShieldViewModel, BrowserController> {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
        settle({ vm.preferencesLoaded.value })
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val controller = BrowserController(activity!!.get(), vm)
        settle(maxMs = 200)
        return vm to controller
    }

    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** Moves the main looper's clock on (the controller's checks are delayed posts). */
    private fun later(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** What NetworkMonitor says (its private setter, as its network callback calls it). */
    private fun setOnline(vm: StreamShieldViewModel, online: Boolean) {
        val monitor = StreamShieldViewModel::class.java.getDeclaredField("network").apply { isAccessible = true }.get(vm)
        monitor.javaClass.getDeclaredMethod("set", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(monitor, online)
        settle(maxMs = 50)
    }

    private fun loaded(controller: BrowserController): String? = shadowOf(controller.webView).lastLoadedUrl

    private fun asked(what: String): Int = AnsweringWebView.scripts.count { "$what(" in it && "? window.__streamShield.$what(" in it }

    @Test
    fun `in the YouTube Music page`() {
        val (_, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"yes\"" }
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        assertTrue(AnsweringWebView.scripts.any { "openMusicPage(${org.json.JSONObject.quote(search)})" in it })
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals("looked at once after the open", 1, asked("musicPageGoing"))
        assertEquals("not loaded: the song plays on", songPage, loaded(controller))
        later(30_000)
        assertEquals("no more looks once YouTube Music has it", 1, asked("musicPageGoing"))
        assertEquals(songPage, loaded(controller))
    }

    @Test
    fun `a YouTube video is loaded over`() {
        val (_, controller) = newController()
        controller.load("https://m.youtube.com/watch?v=videoAAAAA1")
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        assertEquals(0, asked("openMusicPage"))
        assertEquals(search, loaded(controller))
    }

    @Test
    fun `refused or not taken is loaded`() {
        val (_, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openMusicPage("] = { "\"no\"" }
        controller.loadKeepingMusic(search)
        settle({ loaded(controller) == search }, maxMs = 1_000)
        assertEquals("the page said no", search, loaded(controller))

        controller.load(songPage)
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"no\"" }
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        assertEquals(songPage, loaded(controller))
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals("YouTube Music never asked for it", search, loaded(controller))
    }

    /**
     * YouTube Music's request on the way, then failed: looked at again, asked once more inside the
     * page (the song plays on), and loaded when that fails too (review fix).
     */
    @Test
    fun `failed request is loaded`() {
        val (_, controller) = newController()
        controller.load(songPage)
        val going = ArrayDeque(listOf("\"waiting\"", "\"waiting\"", "\"failed\""))
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { going.removeFirstOrNull() ?: "\"failed\"" }
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals(songPage, loaded(controller))
        later(MusicPageOpen.RECHECK_MS + 100)
        assertEquals(2, asked("musicPageGoing"))
        assertEquals("still on the way: the song plays on", songPage, loaded(controller))
        later(MusicPageOpen.RECHECK_MS + 100)
        assertEquals(3, asked("musicPageGoing"))
        val again = "openMusicPage(${org.json.JSONObject.quote(search)}, true)"
        assertEquals("the request failed: asked once more in the page", 1, AnsweringWebView.scripts.count { again in it })
        assertEquals(songPage, loaded(controller))
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals(4, asked("musicPageGoing"))
        assertEquals("failed again: loaded", search, loaded(controller))
        assertEquals(1, AnsweringWebView.scripts.count { again in it })
    }

    /** No connection: nothing until the network is back; then asked once more in the page, which works. */
    @Test
    fun `offline then back`() {
        val (vm, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"network\"" }
        setOnline(vm, false)
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        later(MusicPageOpen.CHECK_MS + 100)
        later(60_000)
        assertEquals("one look, then waiting for the network", 1, asked("musicPageGoing"))
        assertEquals(songPage, loaded(controller))
        val going = ArrayDeque(listOf("\"network\""))
        AnsweringWebView.answers["musicPageGoing()"] = { going.removeFirstOrNull() ?: "\"yes\"" }
        setOnline(vm, true)
        settle(maxMs = 200)
        assertEquals(2, asked("musicPageGoing"))
        assertEquals("the look after the network came back still saw the failure", 1,
            AnsweringWebView.scripts.count { "openMusicPage(${org.json.JSONObject.quote(search)}, true)" in it })
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals("the second ask worked: never loaded", songPage, loaded(controller))
    }

    /** A request that never ends is taken as stalled after a minute of looks. */
    @Test
    fun `stalled request is loaded`() {
        val (_, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"waiting\"" }
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        later(MusicPageOpen.CHECK_MS + 100)
        later(MusicPageOpen.STALL_MS - 10_000)
        assertEquals(songPage, loaded(controller))
        later(15_000)
        assertEquals(search, loaded(controller))
    }

    /**
     * A song opened in the page just before the search: its 1.5 s check would find another address
     * and load the song over the search the user asked for. The search's open drops it (review fix).
     */
    @Test
    fun `song open dropped`() {
        val (_, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openInPage("] = { "\"ok\"" }
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"yes\"" }
        controller.open("https://music.youtube.com/watch?v=songBBBBBB2")
        settle(maxMs = 100)
        assertEquals(1, AnsweringWebView.scripts.count { "openInPage(" in it && "songBBBBBB2" in it })
        controller.loadKeepingMusic(search)
        settle(maxMs = 100)
        later(3_000)
        assertEquals("neither the song nor the search loaded over the page", songPage, loaded(controller))
    }

    /**
     * An artist link with a closed mini-player: opened in the page, the closed song stays closed;
     * loaded (no YouTube Music page there), the page's video is gone and the mark with it.
     */
    @Test
    fun `closed mark on load`() {
        val (vm, controller) = newController()
        controller.load("https://m.youtube.com/watch?v=videoAAAAA1")
        vm.onVideoState(
            com.example.data.WebVideoState(videoId = "videoAAAAA1", url = "https://m.youtube.com/watch?v=videoAAAAA1",
                title = "T", channel = "C", durationSec = 300, isPlaying = false)
        )
        settle({ vm.videoState.value.videoId == "videoAAAAA1" }, maxMs = 1_000)
        vm.dismissMiniPlayer()
        assertEquals("videoAAAAA1", vm.miniPlayerDismissedFor.value)
        val artist = "https://music.youtube.com/channel/UCayETQO60tEaJ0ihqZYstRQ"
        controller.open(artist)
        settle(maxMs = 100)
        assertEquals(artist, loaded(controller))
        assertEquals("", vm.miniPlayerDismissedFor.value)

        // In the YouTube Music page: the closed song stays closed.
        controller.load(songPage)
        vm.onVideoState(
            com.example.data.WebVideoState(videoId = "songAAAAAA1", url = songPage, title = "S", channel = "A",
                durationSec = 200, isPlaying = false)
        )
        settle({ vm.videoState.value.videoId == "songAAAAAA1" }, maxMs = 1_000)
        vm.dismissMiniPlayer()
        AnsweringWebView.answers["openMusicPage("] = { "\"ok\"" }
        AnsweringWebView.answers["musicPageGoing()"] = { "\"yes\"" }
        controller.open(artist)
        settle(maxMs = 100)
        later(MusicPageOpen.CHECK_MS + 100)
        assertEquals(songPage, loaded(controller))
        assertEquals("songAAAAAA1", vm.miniPlayerDismissedFor.value)
        assertTrue(AnsweringWebView.scripts.any { "openMusicPage(${org.json.JSONObject.quote(artist)})" in it })
    }
}

/**
 * Answers the page calls the test names ([answers]: a part of the script to its JSON answer),
 * asynchronously as a WebView does; keeps every script, and reports a finished page (progress 100).
 */
@Implements(WebView::class)
class AnsweringWebView : ShadowWebView() {
    @Implementation
    public override fun evaluateJavascript(script: String?, callback: ValueCallback<String>?) {
        script?.let { scripts += it }
        val answer = script?.let { s -> synchronized(answers) { answers.entries.firstOrNull { s.contains(it.key) }?.value } }?.invoke()
        if (callback != null) Handler(Looper.getMainLooper()).post { callback.onReceiveValue(answer ?: "null") }
    }

    @Implementation
    protected fun getProgress(): Int = 100

    companion object {
        val scripts: MutableList<String> = Collections.synchronizedList(ArrayList())
        val answers: MutableMap<String, () -> String> = LinkedHashMap()
    }
}
