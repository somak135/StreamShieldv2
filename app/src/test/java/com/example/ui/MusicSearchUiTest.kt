package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.recommend.YtmHomeState
import com.example.ui.components.RECENT_SHOWN
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MusicScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Music tab's search screen with its own recent searches, and History's "Clear search history". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class MusicSearchUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val searched = ArrayList<String>()
    private val removed = ArrayList<String>()
    private val queries = ArrayList<String>()

    private fun showMusic(recent: List<String>, suggestions: List<String> = emptyList()) {
        var shown by mutableStateOf(recent)
        compose.setContent {
            MaterialTheme {
                MusicScreen(
                    history = emptyList(), forYou = emptyList(), forYouRefreshing = false, forYouNote = "", forYouGeneration = 1,
                    ytm = YtmHomeState(), onSearch = { searched += it }, onOpenExplore = {}, onPlaySong = { _, _ -> },
                    onPlayRadio = {}, onOpenArtist = { _, _ -> }, onOpenYtmItem = {}, onSelectChip = {}, onLoadMoreYtm = {},
                    onDownload = {}, onNotInterested = {}, onSeen = {},
                    searchSuggestions = suggestions,
                    onSearchQuery = { queries += it },
                    recentSearches = shown,
                    onRemoveSearch = { q -> removed += q; shown = shown - q }
                )
            }
        }
    }

    @Test
    fun `recent music searches`() {
        val recent = (1..12).map { "song $it" } // newest first
        showMusic(recent)
        compose.onNodeWithTag("music_search").performClick()
        // The newest eight, newest first, each with a remove button.
        val rows = compose.onAllNodesWithTag("search_recent")
        rows.assertCountEquals(RECENT_SHOWN)
        rows[0].assertTextEquals("song 1")
        rows[RECENT_SHOWN - 1].assertTextEquals("song 8")
        compose.onAllNodesWithContentDescription("Remove search").assertCountEquals(RECENT_SHOWN)

        // The ✕ removes one; the next older one moves up.
        compose.onAllNodesWithContentDescription("Remove search")[1].performClick()
        compose.waitForIdle()
        assertEquals(listOf("song 2"), removed)
        compose.onAllNodesWithTag("search_recent")[1].assertTextEquals("song 3")
        compose.onAllNodesWithTag("search_recent")[RECENT_SHOWN - 1].assertTextEquals("song 9")

        // A recent search tapped searches again and closes the search screen.
        compose.onAllNodesWithTag("search_recent")[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("song 1"), searched)
        compose.onAllNodesWithTag("search_screen_input").assertCountEquals(0)
    }

    @Test
    fun `typing matches all of them`() {
        showMusic((1..12).map { "song $it" } + "Dua Lipa radio", suggestions = listOf("dua lipa", "dua lipa levitating", "dua lipa"))
        compose.onNodeWithTag("music_search").performClick()
        compose.onNodeWithTag("search_screen_input").performTextInput("dua")
        compose.waitForIdle()
        assertEquals("dua", queries.last())
        // An old search matches too (not only the eight shown), then YouTube Music's suggestions, once each.
        compose.onAllNodesWithTag("search_recent").assertCountEquals(1)
        compose.onNodeWithText("Dua Lipa radio").assertIsDisplayed()
        compose.onAllNodesWithTag("search_suggestion").assertCountEquals(2)
        compose.onNodeWithText("dua lipa levitating").performClick()
        compose.waitForIdle()
        assertEquals(listOf("dua lipa levitating"), searched)
    }

    @Test
    fun `history clears searches`() {
        var cleared = 0
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.History, history = emptyList(), playlists = emptyList(), historyPaused = false,
                    playlistItems = { flowOf(emptyList()) }, onNavigate = {}, onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {}, onClearHistory = {}, onToggleHistoryPaused = {},
                    onClearSearches = { cleared++ }, onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> }, onDeletePlaylist = {}, onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> }, onOpenSettings = {}, downloadsSummary = "", onDownload = {}
                )
            }
        }
        compose.onNodeWithText("Search history").assertIsDisplayed()
        compose.onNodeWithTag("clear_search_history").performClick()
        compose.onNodeWithText("Clear search history?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(0, cleared)
        compose.onNodeWithTag("clear_search_history").performClick()
        compose.onNodeWithTag("clear_search_history_confirm").performClick()
        compose.waitForIdle()
        assertEquals(1, cleared)
        compose.onAllNodesWithTag("clear_search_history_confirm").assertCountEquals(0)
    }
}
