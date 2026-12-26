package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.data.OFFLINE_URL_PREFIX
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.data.WebVideoState
import com.example.ui.components.NoConnectionMessage
import com.example.ui.components.NoConnectionText
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.LibraryScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fixes from the exploratory test of December 2026: deleting downloads, Pause history, the offline notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BugHuntUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun download(videoId: String, title: String, status: OfflineStatus = OfflineStatus.DONE) = OfflineItemEntity(
        id = OfflineItemEntity.idFor(videoId, audioOnly = true), videoId = videoId, title = title, channelId = "",
        channelName = "Channel", durationSec = 200, isMusic = true, audioOnly = true, targetHeight = 0, qualityLabel = "Audio",
        origin = OfflineOrigin.MANUAL.name, status = status.name, totalBytes = 1, downloadedBytes = 1, location = "/nowhere",
        mimeType = "audio/mp4", error = "", createdAt = 1L, completedAt = 1L, smartSection = "", smartRank = 0
    )

    private fun downloads(items: List<OfflineItemEntity>, onDelete: (OfflineItemEntity) -> Unit) {
        compose.setContent {
            MaterialTheme {
                DownloadsScreen(
                    items = items, smartSizeMb = 0, smartSummary = "", lastSmartRefreshAt = 0L, onBack = {}, onPlay = {},
                    onDelete = onDelete, onRetry = {}, onRefreshSmart = {}, onOpenSettings = {}
                )
            }
        }
    }

    @Test
    fun `Delete download asks first, naming the download`() {
        val deleted = mutableListOf<String>()
        downloads(listOf(download("song0000001", "Despacito"))) { deleted += it.id }
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onNodeWithText("Delete download").performClick()
        compose.onNodeWithText("Delete download?").assertExists()
        compose.onNodeWithTag("delete_download_text").assertExists()
        compose.onNodeWithText("\"Despacito\"", substring = true).assertExists()
        assertTrue(deleted.isEmpty())
        // Cancel keeps it.
        compose.onNodeWithTag("delete_download_cancel").performClick()
        compose.onNodeWithText("Delete download?").assertDoesNotExist()
        assertTrue(deleted.isEmpty())
        // Delete deletes it.
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onNodeWithText("Delete download").performClick()
        compose.onNodeWithTag("delete_download_confirm").performClick()
        assertEquals(listOf("song0000001:a"), deleted)
    }

    @Test
    fun `cancelling a download still coming needs no confirmation`() {
        val deleted = mutableListOf<String>()
        downloads(listOf(download("song0000002", "Coming", OfflineStatus.DOWNLOADING))) { deleted += it.id }
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onNodeWithText("Cancel download").performClick()
        compose.onNodeWithText("Delete download?").assertDoesNotExist()
        assertEquals(listOf("song0000002:a"), deleted)
    }

    @Test
    fun `the deleted download is the one playing only when the player holds it`() {
        val item = download("song0000001", "Despacito")
        val playing = WebVideoState.ofDownload(item, durationSec = 200, positionSec = 60, isPlaying = true, ended = false)
        assertEquals(OFFLINE_URL_PREFIX + item.id, playing.url)
        assertTrue(DownloadPlayback.isPlayingItem(PlaybackSource.OFFLINE, playing, item.id))
        // Paused: still in the player.
        assertTrue(DownloadPlayback.isPlayingItem(PlaybackSource.OFFLINE, playing.copy(isPlaying = false), item.id))
        assertFalse(DownloadPlayback.isPlayingItem(PlaybackSource.OFFLINE, playing, "other000001:a"))
        // The video version of the same song is another download.
        assertFalse(DownloadPlayback.isPlayingItem(PlaybackSource.OFFLINE, playing, "song0000001:v"))
        // The web player plays: nothing of the downloads is playing.
        assertFalse(DownloadPlayback.isPlayingItem(PlaybackSource.WEB, playing, item.id))
        assertFalse(DownloadPlayback.isPlayingItem(PlaybackSource.OFFLINE, playing, ""))
    }

    @Test
    fun `the whole Pause history row toggles, the words too`() {
        val toggles = mutableListOf<Boolean>()
        compose.setContent {
            var paused by remember { mutableStateOf(false) }
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.History,
                    history = emptyList(),
                    playlists = emptyList(),
                    historyPaused = paused,
                    playlistItems = { flowOf(emptyList()) },
                    onNavigate = {},
                    onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {},
                    onClearHistory = {},
                    onToggleHistoryPaused = { toggles += it; paused = it },
                    onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> },
                    onDeletePlaylist = {},
                    onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> },
                    onOpenSettings = {},
                    downloadsSummary = "",
                    onDownload = {}
                )
            }
        }
        compose.onNodeWithTag("history_pause_switch").assertIsOff()
        compose.onNodeWithText("Pause history").performClick()
        compose.onNodeWithTag("history_pause_switch").assertIsOn()
        compose.onNodeWithTag("history_pause_switch").performClick()
        compose.onNodeWithTag("history_pause_switch").assertIsOff()
        assertEquals(listOf(true, false), toggles)
    }

    @Test
    fun `the offline notice says what did not load and has Retry`() {
        assertEquals("No connection", NoConnectionText.title(online = false))
        assertEquals(
            "This video isn't downloaded. It will load when you're back online.",
            NoConnectionText.line("https://m.youtube.com/watch?v=abc", online = false)
        )
        assertEquals(
            "This song isn't downloaded. It will load when you're back online.",
            NoConnectionText.line("https://music.youtube.com/watch?v=abc", online = false)
        )
        assertEquals("It will load when you're back online.", NoConnectionText.line("https://m.youtube.com/results?search_query=x", online = false))
        assertEquals("The video didn't load. Trying again…", NoConnectionText.line("https://m.youtube.com/watch?v=abc", online = true))
        // Nothing tries again by itself any more: the line says Retry is needed.
        assertEquals(
            "The video didn't load. Tap Retry to try again.",
            NoConnectionText.line("https://m.youtube.com/watch?v=abc", online = true, timedTries = false)
        )
        assertEquals(
            "This song isn't downloaded. Tap Retry when you're back online.",
            NoConnectionText.line("https://music.youtube.com/watch?v=abc", online = false, loadsWhenOnline = false)
        )
        assertEquals("The page didn't load. Trying again…", NoConnectionText.line("https://music.youtube.com/", online = true))

        var retries = 0
        compose.setContent {
            MaterialTheme {
                NoConnectionMessage(failedUrl = "https://m.youtube.com/watch?v=abc", online = false, onRetry = { retries++ })
            }
        }
        compose.onNodeWithText("No connection").assertExists()
        compose.onNodeWithTag("no_connection_retry").performClick()
        assertEquals(1, retries)
    }
}
