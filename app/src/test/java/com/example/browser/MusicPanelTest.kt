package com.example.browser

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.WebVideoState
import com.example.recommend.ChannelAvatars
import com.example.testing.HangGuard
import com.example.ui.AppTab
import com.example.ui.StreamShieldViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * When [BrowserController] asks YouTube Music's page to let its Up next / Lyrics / Related panel
 * down (shield.js `closeMusicPanel`): Back, the page going under the tabs or showing again, and
 * an open of the app's own inside the loaded page. Nothing else asks, so a panel the user pulls up
 * while the song screen shows stays up (state reports, the page staying shown). The page's answers
 * come from [AnsweringWebView].
 * (Short test names: Robolectric names its temp folder after them, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [AnsweringWebView::class])
class MusicPanelTest {

    /** Fails a hung test with a thread dump instead of blocking the run (FreshAppSingletons). */
    @get:Rule val hangGuard = HangGuard()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val stores = ArrayList<ViewModelStore>()
    private var activity: ActivityController<ComponentActivity>? = null
    private val songPage = "https://music.youtube.com/watch?v=songAAAAAA1"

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

    /** The closeMusicPanel calls sent so far, by their reason. */
    private fun closes(): List<String> = AnsweringWebView.scripts.mapNotNull {
        Regex("closeMusicPanel\\(['\"](\\w+)['\"]\\)").find(it)?.groupValues?.get(1)
    }

    @Test
    fun `only when covered or shown`() {
        val (vm, controller) = newController()
        controller.load(songPage)
        settle(maxMs = 50)
        assertEquals(emptyList<String>(), closes())
        vm.setPlayerPageCovered(true)
        settle(maxMs = 100)
        vm.setPlayerPageCovered(true)
        settle(maxMs = 100)
        assertEquals("once when it goes under the tabs", listOf("hidden"), closes())
        vm.setPlayerPageCovered(false)
        settle(maxMs = 100)
        assertEquals(listOf("hidden", "shown"), closes())
        // The song screen stays shown and plays: the user's panel is left alone.
        repeat(5) { i ->
            vm.onVideoState(WebVideoState(videoId = "songAAAAAA1", url = songPage, title = "S", channel = "A",
                durationSec = 200, positionSec = i * 10, isPlaying = i % 2 == 0))
            settle(maxMs = 50)
        }
        vm.setPlayerPageCovered(false)
        settle(maxMs = 100)
        assertEquals(listOf("hidden", "shown"), closes())
    }

    @Test
    fun `nothing on m youtube`() {
        val (vm, controller) = newController()
        controller.load("https://m.youtube.com/watch?v=videoAAAAA1")
        vm.setPlayerPageCovered(true)
        settle(maxMs = 100)
        vm.setPlayerPageCovered(false)
        AnsweringWebView.answers["openInPage("] = { "\"ok\"" }
        controller.open("https://m.youtube.com/watch?v=videoBBBBB2")
        var other = false
        controller.backOnMusicPage { other = true }
        settle(maxMs = 100)
        assertEquals(emptyList<String>(), closes())
        assertTrue("Back without asking the page", other)
    }

    @Test
    fun `app open collapses first`() {
        val (_, controller) = newController()
        controller.load(songPage)
        AnsweringWebView.answers["openInPage("] = { "\"ok\"" }
        controller.open("https://music.youtube.com/watch?v=songBBBBBB2")
        settle(maxMs = 100)
        val close = AnsweringWebView.scripts.indexOfFirst { "closeMusicPanel(\"open\")" in it }
        val open = AnsweringWebView.scripts.indexOfFirst { "openInPage(" in it && "songBBBBBB2" in it }
        assertTrue(AnsweringWebView.scripts.toString(), close >= 0 && open > close)
    }

    @Test
    fun `back lets the panel down first`() {
        val (_, controller) = newController()
        controller.load(songPage)
        var other = 0
        AnsweringWebView.answers["closeMusicPanel('back')"] = { "true" }
        controller.backOnMusicPage { other++ }
        settle(maxMs = 100)
        assertEquals("the panel went down: nothing else", 0, other)
        AnsweringWebView.answers["closeMusicPanel('back')"] = { "false" }
        controller.backOnMusicPage { other++ }
        settle(maxMs = 100)
        assertEquals("no panel: Back as before", 1, other)
    }
}
