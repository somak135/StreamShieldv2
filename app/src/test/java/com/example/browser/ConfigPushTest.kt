package com.example.browser

import com.example.testing.HangGuard
import com.example.ui.StreamShieldViewModel
import com.example.ui.settle
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The player page's config from a push that is not the collector's (document start, a page load,
 * the PiP echo) carries every field the collector's does: it once left out `endHold`, and such a
 * push then told the page that no song was armed, so YouTube Music moved on at the armed song's
 * end while the app's player also started.
 * (Short test names: Robolectric names its temp folder after them, and Windows paths stop at 260.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ScriptLogWebView::class])
class ConfigPushTest {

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

    private fun lastPushed(): String? = ScriptLogWebView.scripts.lastOrNull { "setConfig(" in it }
        ?.substringAfter("setConfig(")?.removeSuffix(");")

    @Test
    fun `default push keeps the armed song`() {
        val (vm, controller) = harness.newViewModelAndController()
        // A song is armed (BackgroundSongsRule): the collector tells the page.
        @Suppress("UNCHECKED_CAST")
        val endHold = StreamShieldViewModel::class.java.getDeclaredField("_pageEndHold")
            .apply { isAccessible = true }.get(vm) as MutableStateFlow<String>
        endHold.value = "armedSong01"
        settle({ lastPushed()?.let { JSONObject(it).optString("endHold") } == "armedSong01" }, maxMs = 2_000)
        val pushed = lastPushed()
        assertNotNull(pushed)
        assertEquals("armedSong01", JSONObject(pushed!!).optString("endHold"))

        // The config a page load or the page's own request gets: the same, field by field.
        val current = BrowserController::class.java.getDeclaredMethod("currentConfigJson")
            .apply { isAccessible = true }.invoke(controller) as String
        assertEquals("armedSong01", JSONObject(current).optString("endHold"))
        assertEquals(pushed, current)
    }
}
