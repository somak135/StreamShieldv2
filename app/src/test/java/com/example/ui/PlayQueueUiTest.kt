package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.WebVideoState
import com.example.ui.components.ItemMenuSheet
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.PlayQueueContent
import com.example.ui.components.VideoMenuActions
import com.example.ui.components.queueMenuActions
import com.example.ui.screens.PlayerControlBar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The play queue on screen: the ⋮ menu's rows, "Queue · N" under the video and the queue sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayQueueUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun actions() = VideoMenuActions(
        playlists = MutableStateFlow(emptyList()),
        playlistsContaining = { flowOf(emptyList()) },
        toggleWatchLater = { _, _ -> },
        togglePlaylist = { _, _, _, _ -> },
        createPlaylist = { _, _, _ -> },
        download = {},
        share = {},
        playNext = { calls += "next:" + it.videoId },
        addToQueue = { calls += "add:" + it.videoId }
    )

    private fun showMenu(target: DownloadTarget) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalVideoMenuActions provides actions()) {
                    ItemMenuSheet(actions = emptyList(), onDismiss = {}, video = target)
                }
            }
        }
    }

    @Test
    fun `a video's menu has Play next and Add to queue`() {
        showMenu(DownloadTarget("abcdefghijk", "A video", "A channel"))
        compose.onNodeWithTag("menu_play_next").assert(hasText("Play next"))
        compose.onNodeWithTag("menu_add_to_queue").assert(hasText("Add to queue"))
        compose.onNodeWithTag("menu_add_to_queue").performClick()
        compose.waitForIdle()
        assertEquals(listOf("add:abcdefghijk"), calls)
    }

    @Test
    fun `a song's menu has no queue rows`() {
        showMenu(DownloadTarget("abcdefghijk", "A song", "An artist", isMusic = true))
        compose.onNodeWithTag("menu_share").assertExists()
        compose.onAllNodesWithTag("menu_play_next").assertCountEquals(0)
        compose.onAllNodesWithTag("menu_add_to_queue").assertCountEquals(0)
    }

    @Test
    fun `a Short's menu has no queue rows`() {
        showMenu(DownloadTarget("abcdefghijk", "A Short", "A channel", isShort = true))
        compose.onNodeWithTag("menu_share").assertExists()
        compose.onAllNodesWithTag("menu_play_next").assertCountEquals(0)
        compose.onAllNodesWithTag("menu_add_to_queue").assertCountEquals(0)
    }

    @Test
    fun `History and playlists get the queue rows for videos only`() {
        compose.setContent {
            CompositionLocalProvider(LocalVideoMenuActions provides actions()) {
                val video = queueMenuActions(DownloadTarget("abcdefghijk", "A video", "A channel"))
                val song = queueMenuActions(DownloadTarget("abcdefghijk", "A song", "An artist", isMusic = true))
                Text("video: " + video.joinToString { it.label } + "; song: " + song.joinToString { it.label })
            }
        }
        compose.onNodeWithText("video: Play next, Add to queue; song: ").assertExists()
    }

    @Test
    fun `Queue · N under the video only while videos are queued`() {
        var count by mutableIntStateOf(0)
        var opened = 0
        compose.setContent {
            MaterialTheme {
                PlayerControlBar(
                    playbackSpeed = 1f,
                    actionsEnabled = true,
                    onMinimize = {},
                    onOpenActions = {},
                    onOpenSpeedSheet = {},
                    onDownload = {},
                    queueCount = count,
                    onOpenQueue = { opened++ }
                )
            }
        }
        compose.onAllNodesWithTag("browser_queue_button").assertCountEquals(0)
        count = 3
        compose.onNodeWithTag("browser_queue_button").assert(hasText("Queue · 3"))
        compose.onNodeWithTag("browser_queue_button").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `the queue sheet removes, moves, plays and clears`() {
        val a = QueuedVideo("videoAAAAAA", "Video A", "Channel A", durationSec = 61)
        val b = QueuedVideo("videoBBBBBB", "Video B", "Channel B")
        val c = QueuedVideo("videoCCCCCC", "Video C", "Channel C")
        var queue by mutableStateOf(listOf(a, b, c))
        var played = ""
        compose.setContent {
            MaterialTheme {
                PlayQueueContent(
                    queue = queue,
                    current = WebVideoState(videoId = "nowPlaying1", url = "https://m.youtube.com/watch?v=nowPlaying1", title = "Now", channel = "Ch"),
                    onPlay = { played = it },
                    onRemove = { id -> queue = PlayQueueRule.remove(queue, id) },
                    onMove = { from, to -> queue = PlayQueueRule.move(queue, from, to) },
                    onClear = { queue = emptyList() }
                )
            }
        }
        compose.onNodeWithText("3 videos, after this one").assertExists()
        compose.onNodeWithTag("queue_now_playing").assert(hasAnyDescendant(hasText("Now")))
        compose.onNodeWithText("Channel A · 1:01").assertExists()
        compose.onNodeWithTag("queue_remove_videoBBBBBB").performClick()
        assertEquals(listOf(a, c), queue)
        compose.onNodeWithTag("queue_menu_videoCCCCCC").performClick()
        compose.onNodeWithTag("queue_move_top").performClick()
        assertEquals(listOf(c, a), queue)
        compose.onNodeWithTag("queue_item_videoAAAAAA").performClick()
        assertEquals("videoAAAAAA", played)
        compose.onNodeWithTag("queue_clear").performClick()
        compose.onNodeWithText("Nothing queued", substring = true).assertExists()
        compose.onAllNodesWithTag("queue_clear").assertCountEquals(0)
    }
}
