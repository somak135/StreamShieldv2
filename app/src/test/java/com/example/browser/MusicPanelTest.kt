package com.example.browser

import com.example.data.WebVideoState
import com.example.testing.HangGuard
import com.example.ui.StreamShieldViewModel
import com.example.ui.settle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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

    private val harness = ControllerHarness()
    private val songPage = "https://music.youtube.com/watch?v=songAAAAAA1"

    @Before
    fun setUp() {
        harness.setUp()
        AnsweringWebView.scripts.clear()
        AnsweringWebView.answers.clear()
    }

    @After
    fun tearDown() = harness.tearDown()

    private fun newController(): Pair<StreamShieldViewModel, BrowserController> = harness.newViewModelAndController()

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
