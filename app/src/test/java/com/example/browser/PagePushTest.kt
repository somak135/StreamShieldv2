package com.example.browser

import com.example.testing.HangGuard
import org.junit.Rule
import android.app.Application
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.engine.ReturnDislikeClient
import com.example.recommend.ChannelAvatars
import com.example.ui.AppTab
import com.example.ui.StreamShieldViewModel
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private var activity: ActivityController<ComponentActivity>? = null

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        ScriptLogWebView.scripts.clear()
    }

    @After
    fun tearDown() {
        activity?.pause()?.stop()?.destroy()
        stores.forEach { it.clear() }
        ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
    }

    /** A ViewModel whose Return YouTube Dislike answers here: every video has 1,234 dislikes. */
    private fun newViewModel(): StreamShieldViewModel {
        val store = ViewModelStore().also { stores.add(it) }
        // Not getInstance(app): that keeps the first test's Application (AGENTS.md).
        val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[StreamShieldViewModel::class.java]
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

    /** Runs the main looper (and waits for the IO threads) until [done] or [maxMs]. */
    private fun settle(done: () -> Boolean = { false }, maxMs: Long = 5_000) {
        val until = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun `late dislike count`() {
        val vm = newViewModel()
        // Not Home: coming back to it would refresh For you (requests to YouTube).
        vm.selectTab(AppTab.LIBRARY)
        vm.toggleReturnDislike(true)
        settle({ vm.preferences.value.returnDislikeEnabled })

        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        BrowserController(activity!!.get(), vm)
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
