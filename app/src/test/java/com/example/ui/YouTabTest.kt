package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.components.AppNavigationBar
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.PlayerControlBar
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Where Settings lives: behind the gear at the top right of the You tab (YouTube's name for its
 * library), as in the YouTube app, and no longer in the bar under videos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTabTest {

    // Draws in the empty activity of the debug-only ui-test-manifest (unit tests run for debug only).
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the last tab is called You and opens the library`() {
        var selected: AppTab? = null
        compose.setContent {
            MaterialTheme { AppNavigationBar(currentTab = AppTab.HOME, onSelectTab = { selected = it }) }
        }
        compose.onNodeWithTag("tab_library").assert(hasText("You"))
        compose.onAllNodesWithText("Library").assertCountEquals(0)
        compose.onNodeWithTag("tab_library").performClick()
        assertEquals(AppTab.LIBRARY, selected)
    }

    @Test
    fun `the You tab shows as selected`() {
        compose.setContent {
            MaterialTheme { AppNavigationBar(currentTab = AppTab.LIBRARY, onSelectTab = {}) }
        }
        compose.onNodeWithTag("tab_library").assertIsSelected()
    }

    @Test
    fun `the You page is titled You and its gear opens Settings`() {
        var opened = 0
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
                    onOpenSettings = { opened++ },
                    downloadsSummary = "Nothing downloaded yet",
                    onDownload = {}
                )
            }
        }
        compose.onNodeWithText("You").assertIsDisplayed()
        compose.onAllNodesWithText("Library").assertCountEquals(0)
        compose.onNodeWithTag("library_settings").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the bar under videos has Minimize, Save, Download and speed but no Settings`() {
        compose.setContent {
            MaterialTheme {
                PlayerControlBar(
                    playbackSpeed = 1f,
                    actionsEnabled = true,
                    onMinimize = {},
                    onOpenActions = {},
                    onOpenSpeedSheet = {},
                    onDownload = {}
                )
            }
        }
        listOf("browser_minimize_button", "browser_actions_button", "browser_download_button", "browser_speed_button")
            .forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
        compose.onNodeWithTag("browser_settings_button").assertDoesNotExist()
        compose.onAllNodesWithText("Settings").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Settings").assertCountEquals(0)
    }
}
