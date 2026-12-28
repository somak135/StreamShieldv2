package com.example.browser

import com.example.testing.HangGuard
import com.example.ui.settle
import org.junit.Rule
import android.webkit.ValueCallback
import android.webkit.WebView
import com.example.data.ShieldPreferencesState
import com.example.data.WebVideoState
import com.example.engine.AdBlockShieldEngine
import com.example.engine.ReturnDislikeClient
import com.example.ui.AppTab
import com.example.ui.PlaybackSource
import com.example.ui.StreamShieldViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWebView
import java.util.Collections

/**
 * What [BrowserController] hands the player page while it is loaded: a dislike count that arrives
 * after the page finished loading (a video opened in the loaded page, or the setting turned on
 * there) still reaches the page. Its collector once sat after the lyrics' one in the same
 * coroutine, and a StateFlow's collect never returns, so it never ran (seen on the emulator: the
 * app's lookup answered, the page's list of counts stayed empty).
 * (Short test names: Robolectric names its temp folder after them, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ScriptLogWebView::class])
class PagePushTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val harness = ControllerHarness()

    @Before
    fun setUp() {
        harness.setUp()
        ScriptLogWebView.scripts.clear()
    }

    @After
    fun tearDown() = harness.tearDown()

    /** A ViewModel whose Return YouTube Dislike answers here: every video has 1,234 dislikes. */
    private fun newViewModel(): StreamShieldViewModel {
        val vm = harness.newViewModel()
        val service = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("{\"likes\":9,\"rawDislikes\":3,\"dislikes\":1234,\"deleted\":false}".toResponseBody("application/json".toMediaType()))
                .build()
        }).build()
        StreamShieldViewModel::class.java.getDeclaredField("returnDislike").apply { isAccessible = true }
            .set(vm, ReturnDislikeClient(service))
        settle({ vm.preferencesLoaded.value })
        return vm
    }

    @Test
    fun `late dislike count`() {
        val vm = newViewModel()
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        vm.toggleReturnDislike(true)
        settle({ vm.preferences.value.returnDislikeEnabled })

        harness.newController(vm)
        settle(maxMs = 300)
        val call = "window.__streamShield && window.__streamShield.setDislikes(\"videoAAAAA1\", 1234);"
        assertFalse("nothing known yet", ScriptLogWebView.scripts.contains(call))

        // The page is loaded; then a video opens in it (no page load follows) and its count comes back.
        vm.onVideoState(
            WebVideoState(videoId = "videoAAAAA1", url = "https://m.youtube.com/watch?v=videoAAAAA1", title = "T",
                channel = "C", durationSec = 300, isPlaying = true)
        )
        settle({ vm.playerDislikes.value != null })
        assertNotNull("count looked up", vm.playerDislikes.value)
        settle({ ScriptLogWebView.scripts.contains(call) }, maxMs = 2_000)
        assertTrue(ScriptLogWebView.scripts.filter { "setDislikes" in it }.toString(), ScriptLogWebView.scripts.contains(call))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> StreamShieldViewModel.flow(name: String): MutableStateFlow<T> =
        StreamShieldViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as MutableStateFlow<T>

    /** Every config pushed to the player page so far (setConfig calls), oldest first. */
    private fun pushedConfigs(): List<JSONObject> = synchronized(ScriptLogWebView.scripts) {
        ScriptLogWebView.scripts.filter { "setConfig(" in it }
            .map { JSONObject(it.substringAfter("setConfig(").removeSuffix(";").removeSuffix(")")) }
    }

    /**
     * "Play saved songs in the background": the song at whose end the app's player takes over
     * reaches the page (`endHold`), and at the switch the page is held (`hold`) with the end hold
     * let go, in one config or with the hold first, never the end let go before the hold.
     */
    @Test
    fun `end hold reaches the page`() {
        val (vm, _) = harness.newViewModelAndController()
        vm.flow<String>("_pageEndHold").value = "songAAAAAA1"
        settle({ pushedConfigs().any { it.optString("endHold") == "songAAAAAA1" } }, maxMs = 1_000)
        val armed = pushedConfigs().last()
        assertEquals(armed.toString(), "songAAAAAA1", armed.getString("endHold"))
        assertFalse(armed.getBoolean("hold"))

        // The switch: the source first, then the end hold let go (as startBackgroundSongs does).
        val before = pushedConfigs().size
        vm.flow<PlaybackSource>("_playbackSource").value = PlaybackSource.OFFLINE
        vm.flow<String>("_pageEndHold").value = ""
        settle({ pushedConfigs().lastOrNull()?.optString("endHold") == "" }, maxMs = 1_000)
        val after = pushedConfigs().drop(before)
        assertTrue(after.toString(), after.isNotEmpty())
        assertTrue(after.toString(), after.all { it.getBoolean("hold") })
        assertEquals("", after.last().getString("endHold"))
    }

    /** The page woken before the last saved song ends is kept running though it has no web media. */
    @Test
    fun `page wake keeps the page alive`() {
        val (vm, controller) = harness.newViewModelAndController()
        assertTrue(vm.preferences.value.backgroundPlayEnabled)
        settle(maxMs = 100)
        assertFalse("nothing loaded: left to Chromium", controller.webView.keepAlive)
        vm.flow<Boolean>("_playerPageWake").value = true
        settle({ controller.webView.keepAlive }, maxMs = 1_000)
        assertTrue(controller.webView.keepAlive)
        vm.flow<Boolean>("_playerPageWake").value = false
        settle({ !controller.webView.keepAlive }, maxMs = 1_000)
        assertFalse(controller.webView.keepAlive)
    }

    @Test
    fun `only the player page gets the end hold`() {
        val prefs = ShieldPreferencesState()
        assertEquals("songAAAAAA1", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, endHold = "songAAAAAA1")).getString("endHold"))
        for (role in listOf("browse", "shorts")) {
            assertEquals(role, "", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = role, endHold = "songAAAAAA1")).getString("endHold"))
        }
    }
}

/** Keeps every script a WebView evaluates (Robolectric's own shadow keeps only the last one). */
@Implements(WebView::class)
class ScriptLogWebView : ShadowWebView() {
    @Implementation
    public override fun evaluateJavascript(script: String?, callback: ValueCallback<String>?) {
        script?.let { scripts += it }
        super.evaluateJavascript(script, callback)
    }

    companion object {
        val scripts: MutableList<String> = Collections.synchronizedList(ArrayList())
    }
}
