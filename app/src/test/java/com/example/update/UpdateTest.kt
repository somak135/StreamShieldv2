package com.example.update

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.LibraryRoute
import com.example.ui.screens.LibraryScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The in-app update: when it looks, what it offers, and the You tab's card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateTest {

    @get:Rule
    val compose = createComposeRule()

    private val sha = "ab".repeat(32)
    private fun json(code: Int = 42, size: Long = 4_400_000, hash: String = sha) =
        """{"versionCode":$code,"commit":"170f2ff","builtAt":"2026-12-23T03:21:22Z","notes":"Upright full screen stays\nmore","size":$size,"sha256":"$hash"}"""

    @Test
    fun `the published version file is read, and anything odd is refused`() {
        val build = UpdateRule.parse(json())!!
        assertEquals(42, build.versionCode)
        assertEquals("170f2ff", build.commit)
        assertEquals("Upright full screen stays", build.notes)
        assertEquals(4_400_000L, build.size)
        assertNull(UpdateRule.parse("not json"))
        assertNull(UpdateRule.parse(json(code = 1)))
        assertNull(UpdateRule.parse(json(size = 0)))
        assertNull(UpdateRule.parse(json(size = 200L * 1024 * 1024)))
        assertNull(UpdateRule.parse(json(hash = "xyz")))
        assertEquals("ab".repeat(32), UpdateRule.parse(json(hash = "AB".repeat(32)))!!.sha256)
    }

    @Test
    fun `only GitHub builds look, at most once a day, and only when on`() {
        val day = UpdateRule.CHECK_EVERY_MS
        val now = 10 * day
        assertTrue(UpdateRule.shouldCheck(now, 0L, enabled = true, installedCode = 40))
        assertTrue(UpdateRule.shouldCheck(now, now - day, enabled = true, installedCode = 40))
        assertFalse(UpdateRule.shouldCheck(now, now - day + 1, enabled = true, installedCode = 40))
        assertFalse(UpdateRule.shouldCheck(now, 0L, enabled = false, installedCode = 40))
        // Built on a PC or in AI Studio: versionCode 1, never "older" than GitHub's.
        assertFalse(UpdateRule.shouldCheck(now, 0L, enabled = true, installedCode = 1))
        // A clock set back: looks again rather than never.
        assertTrue(UpdateRule.shouldCheck(now, now + day, enabled = true, installedCode = 40))
    }

    @Test
    fun `a newer build is offered, and Later sets it aside until a newer one`() {
        val b42 = UpdateRule.parse(json(42))
        assertTrue(UpdateRule.isNewer(b42, 40))
        assertFalse(UpdateRule.isNewer(b42, 42))
        assertFalse(UpdateRule.isNewer(b42, 50))
        assertFalse(UpdateRule.isNewer(b42, 1))
        assertTrue(UpdateRule.showCard(b42, 40, dismissedCode = 0))
        assertFalse(UpdateRule.showCard(b42, 40, dismissedCode = 42))
        assertTrue(UpdateRule.showCard(UpdateRule.parse(json(43)), 40, dismissedCode = 42))
        assertEquals("Dec 23", UpdateRule.builtDay("2026-12-23T03:21:22Z"))
        assertEquals("", UpdateRule.builtDay("soon"))
    }

    private fun showYouTab(state: UpdateUiState, onUpdate: () -> Unit = {}, onLater: () -> Unit = {}, onBrowser: () -> Unit = {}) {
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root,
                    history = emptyList(),
                    playlists = emptyList(),
                    historyPaused = false,
                    playlistItems = { flowOf(emptyList()) },
                    onNavigate = {},
                    onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {},
                    onClearHistory = {},
                    onToggleHistoryPaused = {},
                    onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> },
                    onDeletePlaylist = {},
                    onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> },
                    onOpenSettings = {},
                    downloadsSummary = "Nothing downloaded yet",
                    onDownload = {},
                    update = state,
                    onUpdate = onUpdate,
                    onUpdateLater = onLater,
                    onUpdateInBrowser = onBrowser
                )
            }
        }
    }

    @Test
    fun `the You tab shows a newer build with Update and Later`() {
        var updates = 0
        var laters = 0
        showYouTab(UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42))), { updates++ }, { laters++ })
        compose.onNodeWithTag("update_card").assertIsDisplayed()
        compose.onNodeWithText("Update available").assertIsDisplayed()
        compose.onNodeWithText("Version 42 · Dec 23").assertIsDisplayed()
        compose.onNodeWithText("Upright full screen stays").assertIsDisplayed()
        compose.onNodeWithTag("update_now").performClick()
        compose.onNodeWithTag("update_later").performClick()
        assertEquals(1, updates)
        assertEquals(1, laters)
    }

    @Test
    fun `no card when up to date, set aside, built outside GitHub or signed with another key`() {
        var state by androidx.compose.runtime.mutableStateOf(UpdateUiState(installedCode = 42, officialKey = true, latest = UpdateRule.parse(json(42))))
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root, history = emptyList(), playlists = emptyList(), historyPaused = false,
                    playlistItems = { flowOf(emptyList()) }, onNavigate = {}, onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {}, onClearHistory = {}, onToggleHistoryPaused = {}, onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> }, onDeletePlaylist = {}, onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> }, onOpenSettings = {}, downloadsSummary = "", onDownload = {},
                    update = state
                )
            }
        }
        compose.onAllNodesWithTag("update_card").assertCountEquals(0)
        state = UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), dismissedCode = 42)
        compose.waitForIdle()
        compose.onAllNodesWithTag("update_card").assertCountEquals(0)
        state = UpdateUiState(installedCode = 1, officialKey = true, latest = UpdateRule.parse(json(42)))
        compose.waitForIdle()
        compose.onAllNodesWithTag("update_card").assertCountEquals(0)
        // Signed with another key (or not known yet): updates come from where that copy came from.
        state = UpdateUiState(installedCode = 40, officialKey = false, latest = UpdateRule.parse(json(42)))
        compose.waitForIdle()
        compose.onAllNodesWithTag("update_card").assertCountEquals(0)
        state = UpdateUiState(installedCode = 40, officialKey = null, latest = UpdateRule.parse(json(42)))
        compose.waitForIdle()
        compose.onAllNodesWithTag("update_card").assertCountEquals(0)
    }

    @Test
    fun `a failed check says so and is tried again, and a check that works is remembered`() {
        var answer = 404 to "Not Found"
        val http = okhttp3.OkHttpClient.Builder().addInterceptor(okhttp3.Interceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(answer.first).message("x")
                .body(okhttp3.ResponseBody.Companion.run { answer.second.toResponseBody() }).build()
        }).build()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("app_update", android.content.Context.MODE_PRIVATE).edit().clear()
            // Test builds: the "latest" pre-release, where a 404 is a failure (releases: "none yet").
            .putString("channel", "nightly").commit()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
        val updater = AppUpdater(context, scope, http, installedCode = 40, installedName = "dev", official = true)
        updater.check()
        waitUntil { !updater.state.value.checking }
        assertTrue(updater.state.value.checkFailed)
        assertEquals(0L, updater.state.value.lastCheckAt)
        // Still due: the next hourly look tries again.
        assertTrue(UpdateRule.shouldCheck(System.currentTimeMillis(), updater.state.value.lastCheckAt, true, 40))
        answer = 200 to json(42)
        updater.check()
        waitUntil { !updater.state.value.checking }
        val s = updater.state.value
        assertFalse(s.checkFailed)
        assertEquals(42, s.latest?.versionCode)
        assertTrue(s.available && s.showCard && s.lastCheckAt > 0L)
        // Remembered: a new start shows the card without looking again.
        assertEquals(42, AppUpdater(context, scope, http, installedCode = 40, installedName = "dev", official = true).state.value.latest?.versionCode)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun `a gold dot on You while an update waits, gone after Later`() {
        var state by androidx.compose.runtime.mutableStateOf(UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42))))
        compose.setContent {
            MaterialTheme {
                com.example.ui.components.AppNavigationBar(
                    currentTab = com.example.ui.AppTab.HOME,
                    onSelectTab = {},
                    updateDot = state.showCard
                )
            }
        }
        compose.onNodeWithTag("tab_you_update_dot", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("tab_library").assert(
            androidx.compose.ui.test.SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Update available"
            )
        )
        state = state.copy(dismissedCode = 42)
        compose.waitForIdle()
        compose.onAllNodesWithTag("tab_you_update_dot", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `while downloading the card shows how far, without buttons`() {
        showYouTab(UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), progress = 0.42f))
        compose.onNodeWithText("Downloading… 42%").assertIsDisplayed()
        compose.onAllNodesWithTag("update_now").assertCountEquals(0)
    }

    @Test
    fun `before Update the card says how this phone installs it, and offers no browser`() {
        val state = UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), sdk = 35)
        showYouTab(state)
        compose.onNodeWithText(UpdateInstallRule.beforeNote(35)).assertIsDisplayed()
        compose.onNodeWithText("Update").assertIsDisplayed()
        compose.onAllNodesWithTag("update_browser").assertCountEquals(0)
    }

    @Test
    fun `a running download shows how far it got, without buttons`() {
        // (Held back by Android's download manager it offers Cancel and the browser: below.)
        showYouTab(UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), progress = 0.1f))
        compose.onNodeWithText("Downloading… 10%").assertIsDisplayed()
        compose.onAllNodesWithTag("update_now").assertCountEquals(0)
        compose.onAllNodesWithTag("update_cancel").assertCountEquals(0)
        compose.onAllNodesWithTag("update_browser").assertCountEquals(0)
    }

    @Test
    fun `once downloaded and checked, the card says what to tap, with Open Files and the browser`() {
        var updates = 0
        var browser = 0
        val ready = UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), readyCode = 42, readyFile = "FTATube-42.apk", sdk = 35)
        assertTrue(ready.ready && ready.showCard && ready.offerBrowser)
        // "Later" set it aside: the card still shows while the download waits to be installed.
        assertTrue(ready.copy(dismissedCode = 42).showCard)
        // A ready download of an older build is not this one's.
        assertFalse(ready.copy(latest = UpdateRule.parse(json(43))).ready)
        showYouTab(ready, onUpdate = { updates++ }, onBrowser = { browser++ })
        compose.onNodeWithText("Downloaded. Tap Open Files, then FTATube-42.apk in Download, then Update.").assertIsDisplayed()
        compose.onAllNodesWithTag("update_asks").assertCountEquals(0)
        compose.onNodeWithTag("update_ready_hint").assertIsDisplayed()
        compose.onNodeWithText("Open Files").performClick()
        compose.onNodeWithTag("update_browser").performClick()
        assertEquals(1, updates)
        assertEquals(1, browser)
    }

    /** Review of 18b0c68, U3: held back by Android's download manager, the card offers Cancel and the browser. */
    @Test
    fun `a download held back offers Cancel and the browser`() {
        var updates = 0
        var browser = 0
        val held = UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), progress = 0.2f, waiting = true, sdk = 35)
        assertTrue(held.canCancel && held.offerBrowser)
        showYouTab(held, onUpdate = { updates++ }, onBrowser = { browser++ })
        compose.onNodeWithText(AppUpdater.WAITING_NOTE).assertIsDisplayed()
        compose.onNodeWithTag("update_cancel").performClick()
        compose.onNodeWithTag("update_browser").performClick()
        assertEquals(1, updates)
        assertEquals(1, browser)
        // Running (not held back): neither.
        assertFalse(held.copy(waiting = false).canCancel)
        assertFalse(held.copy(waiting = false).offerBrowser)
    }

    @Test
    fun `on Android 7 the ready card offers Install`() {
        val ready = UpdateUiState(installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)), readyCode = 42, readyFile = "FTATube-42.apk", sdk = 25)
        showYouTab(ready)
        compose.onNodeWithText("Downloaded. Tap Install, then Install in Android's screen.").assertIsDisplayed()
        compose.onNodeWithText("Install").assertIsDisplayed()
    }

    @Test
    fun `when the app cannot finish, Try again and Download in browser instead`() {
        var updates = 0
        var browser = 0
        val stopped = UpdateUiState(
            installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)),
            problem = UpdateProblem.CANCELLED, error = UpdateFallbackRule.CANCELLED
        )
        assertTrue(stopped.offerBrowser)
        showYouTab(stopped, onUpdate = { updates++ }, onBrowser = { browser++ })
        compose.onNodeWithText(UpdateFallbackRule.CANCELLED).assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText(AppUpdater.BROWSER_ACTION).assertIsDisplayed().performClick()
        assertEquals(1, updates)
        assertEquals(1, browser)
    }

    @Test
    fun `a download signed with another key offers no browser`() {
        val state = UpdateUiState(
            installedCode = 40, officialKey = true, latest = UpdateRule.parse(json(42)),
            problem = UpdateProblem.NOT_OFFICIAL, error = UpdateFallbackRule.NOT_OFFICIAL
        )
        assertFalse(state.offerBrowser)
        showYouTab(state)
        compose.onNodeWithText(UpdateFallbackRule.NOT_OFFICIAL).assertIsDisplayed()
        compose.onAllNodesWithTag("update_browser").assertCountEquals(0)
    }

    @Test
    fun `after the browser got it, the card says what to do and can open it again`() {
        var browser = 0
        val newer = UpdateRule.parse(json(43))
        // A newer build came after the browser got 42: its own notes, not the hint.
        val state = UpdateUiState(installedCode = 40, officialKey = true, latest = newer, sentToBrowser = 42)
        assertFalse(state.sentLatest)
        assertTrue(state.copy(sentToBrowser = 43).sentLatest)
        showYouTab(state.copy(sentToBrowser = 43), onBrowser = { browser++ })
        compose.onNodeWithText(AppUpdater.BROWSER_HINT).assertIsDisplayed()
        compose.onNodeWithTag("update_browser").performClick()
        assertEquals(1, browser)
    }
}
