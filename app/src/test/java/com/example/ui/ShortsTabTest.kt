package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.FeedItemEntity
import com.example.data.ShieldPreferencesState
import com.example.engine.AdBlockShieldEngine
import com.example.ui.components.AppNavigationBar
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Shorts tab (December 2026, the owner's request): there only while "Hide Shorts" is off, in
 * the middle of the five tabs; its feed starts with the subscriptions' Shorts not seen yet; one
 * thing plays at a time between it and the app's player.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShortsTabTest {

    @get:Rule
    val compose = createComposeRule()

    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    private fun item(id: String, ageDays: Int, short: Boolean = true) =
        FeedItemEntity(id, "UCchannel000000000000000", "Channel", "Title $id", now - ageDays * day, 0L, isShort = short)

    @Test
    fun `the tab is there only with Hide Shorts off, third of five`() {
        assertEquals(listOf(AppTab.HOME, AppTab.MUSIC, AppTab.SUBSCRIPTIONS, AppTab.LIBRARY), ShortsTab.tabs(hideShorts = true))
        assertEquals(
            listOf(AppTab.HOME, AppTab.MUSIC, AppTab.SHORTS, AppTab.SUBSCRIPTIONS, AppTab.LIBRARY),
            ShortsTab.tabs(hideShorts = false)
        )
        // On by default: people who do not want Shorts never see the tab.
        assertTrue(ShieldPreferencesState().hideShorts)
    }

    @Test
    fun `the bar shows Shorts in the middle and only when asked`() {
        var selected: AppTab? = null
        var showShorts by mutableStateOf(false)
        compose.setContent {
            MaterialTheme { AppNavigationBar(currentTab = AppTab.HOME, onSelectTab = { selected = it }, showShorts = showShorts) }
        }
        compose.onNodeWithTag("tab_shorts").assertDoesNotExist()
        showShorts = true
        compose.waitForIdle()
        val lefts = listOf("tab_home", "tab_music", "tab_shorts", "tab_subscriptions", "tab_library")
            .map { compose.onNodeWithTag(it).getBoundsInRoot().left.value }
        assertEquals(lefts.sorted(), lefts)
        compose.onNodeWithTag("tab_shorts").performClick()
        assertEquals(AppTab.SHORTS, selected)
        showShorts = false
        compose.waitForIdle()
        compose.onNodeWithTag("tab_shorts").assertDoesNotExist()
        compose.onNodeWithTag("tab_library").assertExists()
    }

    @Test
    fun `the tabs wait for the stored settings, so they are not laid out twice`() {
        var ready by mutableStateOf(false)
        compose.setContent {
            MaterialTheme { AppNavigationBar(currentTab = AppTab.HOME, onSelectTab = {}, showShorts = true, tabsReady = ready) }
        }
        compose.onNodeWithTag("tab_home").assertDoesNotExist()
        ready = true
        compose.waitForIdle()
        compose.onNodeWithTag("tab_home").assertExists()
        compose.onNodeWithTag("tab_shorts").assertExists()
    }

    @Test
    fun `the Shorts tab shows as selected`() {
        compose.setContent {
            MaterialTheme { AppNavigationBar(currentTab = AppTab.SHORTS, onSelectTab = {}, showShorts = true, dark = true) }
        }
        compose.onNodeWithTag("tab_shorts").assertIsSelected()
    }

    @Test
    fun `the feed starts with new subscription Shorts, newest first`() {
        val feed = listOf(
            item("aaaaaaaaaa1", 3),
            item("aaaaaaaaaa2", 1),
            item("aaaaaaaaaa3", 2, short = false),     // a regular upload
            item("aaaaaaaaaa4", 5),                    // seen in the tab
            item("aaaaaaaaaa5", 4),                    // disliked
            item("aaaaaaaaaa6", 45),                   // too old
            item("aaaaaaaaaa7", 0)
        )
        val queue = ShortsTab.startQueue(feed, seen = setOf("aaaaaaaaaa4"), disliked = setOf("aaaaaaaaaa5"), now = now)
        assertEquals(listOf("aaaaaaaaaa7", "aaaaaaaaaa2", "aaaaaaaaaa1"), queue)
        assertEquals("https://m.youtube.com/shorts/aaaaaaaaaa7", ShortsTab.startUrl(queue))
        // Coming back after the page was let go: the Short it was on.
        assertEquals("https://m.youtube.com/shorts/bbbbbbbbbb1", ShortsTab.startUrl(queue, resumeId = "bbbbbbbbbb1"))
        // Nothing of the app's own: YouTube's feed.
        assertEquals("https://m.youtube.com/shorts", ShortsTab.startUrl(emptyList()))
        val many = (10..60).map { item("cccccccc0$it".takeLast(11), it % 20) }
        assertEquals(ShortsTab.QUEUE_MAX, ShortsTab.startQueue(many, emptySet(), emptySet(), now).size)
    }

    @Test
    fun `Shorts addresses are told apart`() {
        assertTrue(ShortsTab.isShortsUrl("https://m.youtube.com/shorts/abcdefghijk"))
        assertTrue(ShortsTab.isShortsUrl("https://m.youtube.com/shorts"))
        assertTrue(ShortsTab.isShortsUrl("https://www.youtube.com/shorts/abcdefghijk?feature=share"))
        assertFalse(ShortsTab.isShortsUrl("https://m.youtube.com/watch?v=abcdefghijk"))
        assertFalse(ShortsTab.isShortsUrl("https://m.youtube.com/@channel/shorts"))
        assertFalse(ShortsTab.isShortsUrl("https://m.youtube.com/results?search_query=shorts"))
        assertEquals("abcdefghijk", ShortsTab.shortId("https://youtube.com/shorts/abcdefghijk?si=x"))
        assertNull(ShortsTab.shortId("https://m.youtube.com/shorts"))
        assertNull(ShortsTab.shortId("https://m.youtube.com/watch?v=abcdefghijk"))
    }

    private val idle = ShortsPlayerNow(playing = false, goesOn = false)
    private val playing = ShortsPlayerNow(playing = true)

    @Test
    fun `entering the tab pauses the player, leaving it pauses the Short`() {
        val p = ShortsPlayback()
        // First time in, a video playing: it pauses; the new page starts by itself.
        assertEquals(listOf(ShortsCommand.PAUSE_PLAYER), p.update(shown = true, visible = true, player = playing, shortsPlaying = false))
        // The same state again does nothing.
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = idle, shortsPlaying = true))
        // Leaving for another tab: the Short pauses...
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.update(shown = false, visible = true, player = idle, shortsPlaying = true))
        // ...and plays again on coming back; nothing of the player's plays, so it is left alone.
        assertEquals(listOf(ShortsCommand.PLAY_SHORTS), p.update(shown = true, visible = true, player = idle, shortsPlaying = false))
    }

    @Test
    fun `the app going away pauses the Short and coming back plays it again`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = true)
        // The background, the screen off, PiP or Settings over it.
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.update(shown = true, visible = false, player = idle, shortsPlaying = true))
        assertEquals(listOf(ShortsCommand.PLAY_SHORTS), p.update(shown = true, visible = true, player = idle, shortsPlaying = false))
    }

    @Test
    fun `a song started from the lock screen while on the Shorts tab keeps playing when the app returns`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = true)
        // The screen locks: the Short pauses.
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.update(shown = true, visible = false, player = idle, shortsPlaying = true))
        // Play on the lock screen (or a headset, a car): the app is away, nothing to pause.
        assertEquals(emptyList<ShortsCommand>(), p.onPlayerStarted())
        // Unlocked with the Shorts tab in front: the song goes on, the Short stays paused.
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = playing, shortsPlaying = false))
        // Leaving and coming back to the tab later is a new visit: the song pauses then.
        p.update(shown = false, visible = true, player = playing, shortsPlaying = false)
        assertEquals(listOf(ShortsCommand.PAUSE_PLAYER), p.update(shown = true, visible = true, player = playing, shortsPlaying = false))
    }

    @Test
    fun `expanding picture-in-picture on the Shorts tab does not pause the video`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = false)
        // A video started from the notification while on the tab, then the app went to PiP.
        p.onPlayerStarted()
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.update(shown = true, visible = false, player = playing, shortsPlaying = false))
        // The PiP window expanded again: nothing is paused.
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = playing, shortsPlaying = false))
    }

    @Test
    fun `entering the tab stops a video that would autoplay the next one, not one paused by hand`() {
        // A video that just ended (autoplay of the next one pending) or a song between songs.
        val ended = ShortsPlayerNow.of("abcdefghijk", playing = false, userPaused = false)
        assertTrue(ended.goesOn)
        assertEquals(listOf(ShortsCommand.PAUSE_PLAYER), ShortsPlayback().update(shown = true, visible = true, player = ended, shortsPlaying = false))
        // Paused by the person: left alone.
        val paused = ShortsPlayerNow.of("abcdefghijk", playing = false, userPaused = true)
        assertFalse(paused.goesOn)
        assertEquals(emptyList<ShortsCommand>(), ShortsPlayback().update(shown = true, visible = true, player = paused, shortsPlaying = false))
        // Nothing loaded.
        assertFalse(ShortsPlayerNow.of("", playing = false, userPaused = false).goesOn)
        assertTrue(ShortsPlayerNow.of("abcdefghijk", playing = true, userPaused = true).goesOn)
    }

    @Test
    fun `the tab shown while the app is away pauses the player and plays once seen`() {
        val p = ShortsPlayback()
        // A shared Shorts link opened while the app was in the background.
        assertEquals(listOf(ShortsCommand.PAUSE_PLAYER), p.update(shown = true, visible = false, player = playing, shortsPlaying = false))
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = idle, shortsPlaying = false))
    }

    @Test
    fun `a Short paused by hand stays paused when the tab comes back`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = false)
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.update(shown = false, visible = true, player = idle, shortsPlaying = false))
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = idle, shortsPlaying = false))
    }

    @Test
    fun `whichever starts last wins`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = false)
        // Play from the notification or a headset while a Short plays: the Short pauses.
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.onPlayerStarted())
        // A Short started (a tap, a swipe) while the player plays: the player pauses.
        assertEquals(listOf(ShortsCommand.PAUSE_PLAYER), p.onShortsStarted(playerPlaying = true))
        assertEquals(emptyList<ShortsCommand>(), p.onShortsStarted(playerPlaying = false))
        // Off the tab, the player starting changes nothing, and a Short must not play.
        p.update(shown = false, visible = true, player = playing, shortsPlaying = false)
        assertEquals(emptyList<ShortsCommand>(), p.onPlayerStarted())
        assertEquals(listOf(ShortsCommand.PAUSE_SHORTS), p.onShortsStarted(playerPlaying = false))
    }

    @Test
    fun `a page let go starts afresh`() {
        val p = ShortsPlayback()
        p.update(shown = true, visible = true, player = idle, shortsPlaying = true)
        p.update(shown = false, visible = true, player = idle, shortsPlaying = true)
        p.onReleased()
        // The new page plays its first Short by itself: no extra play command.
        assertEquals(emptyList<ShortsCommand>(), p.update(shown = true, visible = true, player = idle, shortsPlaying = false))
    }

    @Test
    fun `the Shorts page plays only in view, at YouTube's speed, and gets its queue`() {
        val prefs = ShieldPreferencesState().copy(hideShorts = false, playbackSpeed = 1.5f)
        val json = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = true, role = "shorts", shortsQueue = listOf("aaaaaaaaaa1", "aaaaaaaaaa2")))
        assertEquals("shorts", json.getString("role"))
        assertFalse(json.getBoolean("bgPlay"))
        assertFalse(json.getBoolean("pip"))
        assertFalse(json.getBoolean("nativePull"))
        assertEquals("off", json.getString("pull"))
        assertFalse(json.getBoolean("hideShorts"))
        assertFalse(json.getBoolean("autoplay"))
        assertFalse(json.getBoolean("ask"))
        assertEquals(1.0, json.getDouble("speed"), 0.0)
        assertEquals(2, json.getJSONArray("shortsQueue").length())
        // The other pages are as before and get no queue.
        val player = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "player", shortsQueue = listOf("aaaaaaaaaa1")))
        assertTrue(player.getBoolean("bgPlay"))
        assertTrue(player.getBoolean("nativePull"))
        assertEquals(1.5, player.getDouble("speed"), 0.001)
        assertEquals(0, player.getJSONArray("shortsQueue").length())
        val browse = JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "browse"))
        assertFalse(browse.getBoolean("bgPlay"))
        assertFalse(browse.getBoolean("nativePull"))
    }
}
