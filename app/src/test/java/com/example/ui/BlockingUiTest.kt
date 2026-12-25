package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.BlockedChannel
import com.example.data.ShieldPreferencesState
import com.example.ui.components.ItemMenuSheet
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.MenuAction
import com.example.ui.components.VideoActionsSheet
import com.example.ui.components.VideoMenuActions
import com.example.ui.screens.BLOCKED_SHOWN
import com.example.ui.screens.FiltersCard
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Block channel" in the menus and Settings → Filters (December 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class BlockingUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val video = DownloadTarget("vid00000001", "A video", "A channel", "UCaaaaaaaaaaaaaaaaaaaaaa")

    private fun menuActions(block: ((DownloadTarget) -> Unit)?) = VideoMenuActions(
        playlists = MutableStateFlow(emptyList()),
        playlistsContaining = { flowOf(emptyList()) },
        toggleWatchLater = { _, _ -> },
        togglePlaylist = { _, _, _ -> },
        createPlaylist = { _, _ -> },
        download = {},
        share = {},
        blockChannel = block
    )

    @Test
    fun `a video's menu sheet offers Block channel, after the item's own actions`() {
        val blocked = mutableListOf<DownloadTarget>()
        var open by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalVideoMenuActions provides menuActions { blocked += it }) {
                    if (open) ItemMenuSheet(actions = listOf(MenuAction("Not interested") {}), onDismiss = { open = false }, video = video)
                }
            }
        }
        compose.onNodeWithTag("menu_not_interested").assertExists()
        compose.onNodeWithTag("menu_block_channel").assertExists()
        compose.onNodeWithText("Block channel").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { blocked.isNotEmpty() }
        assertEquals(video, blocked.single())
        compose.waitUntil(timeoutMillis = 5_000) { !open }
    }

    @Test
    fun `no Block channel for a video without a channel, or where it is not offered`() {
        compose.setContent {
            MaterialTheme {
                Column {
                    CompositionLocalProvider(LocalVideoMenuActions provides menuActions { }) {
                        ItemMenuSheet(actions = emptyList(), onDismiss = {}, video = video.copy(channelId = "", channelName = ""))
                    }
                }
            }
        }
        compose.onNodeWithTag("menu_share").assertExists()
        compose.onAllNodesWithTag("menu_block_channel").assertCountEquals(0)
    }

    @Test
    fun `without the action the sheet has no Block channel`() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalVideoMenuActions provides menuActions(null)) {
                    ItemMenuSheet(actions = emptyList(), onDismiss = {}, video = video)
                }
            }
        }
        compose.onNodeWithTag("menu_share").assertExists()
        compose.onAllNodesWithTag("menu_block_channel").assertCountEquals(0)
    }

    @Test
    fun `the sheet under a video blocks its channel and offers the undo`() {
        var toggles = 0
        var blocked by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                VideoActionsSheet(
                    actions = CurrentVideoActions(videoId = "vid00000001", title = "A video", channelId = "UCaaaaaaaaaaaaaaaaaaaaaa", channelName = "A channel"),
                    playlists = emptyList(),
                    onDismiss = {},
                    onToggleSubscribe = {},
                    onToggleLike = {},
                    onToggleWatchLater = {},
                    onTogglePlaylist = {},
                    onCreatePlaylist = {},
                    onToggleNotInterested = {},
                    onShare = {},
                    onDownload = {},
                    channelBlocked = blocked,
                    onToggleBlockChannel = {
                        toggles++
                        blocked = !blocked
                    }
                )
            }
        }
        compose.onNodeWithText("Block channel").assertExists()
        compose.onNodeWithTag("action_block_channel").performClick()
        compose.waitForIdle()
        assertEquals(1, toggles)
        compose.onNodeWithText("Channel blocked (undo)").assertExists()
    }

    @Test
    fun `Filters lists blocked channels with Unblock, newest first, five until Show all`() {
        val channels = (1..7).map { BlockedChannel("UCchannel${it.toString().padStart(15, '0')}", "Channel $it", at = it.toLong()) }
        val unblocked = mutableListOf<BlockedChannel>()
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    FiltersCard(
                        channels = channels,
                        words = emptyList(),
                        skipAiShorts = false,
                        onUnblock = { unblocked += it },
                        onAddWord = {},
                        onRemoveWord = {},
                        onToggleSkipAiShorts = {}
                    )
                }
            }
        }
        compose.onAllNodesWithText("Unblock").assertCountEquals(BLOCKED_SHOWN)
        compose.onNodeWithText("Channel 7").assertExists()
        compose.onAllNodesWithText("Channel 1").assertCountEquals(0)
        compose.onNodeWithTag("blocked_channels_show_all").performClick()
        compose.onAllNodesWithText("Unblock").assertCountEquals(7)
        compose.onNodeWithTag("unblock_${channels[0].key}").performClick()
        assertEquals(listOf(channels[0]), unblocked)
    }

    @Test
    fun `word filters are added and removed in place and the AI switch is off until turned on`() {
        val added = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val ai = mutableListOf<Boolean>()
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    FiltersCard(
                        channels = emptyList(),
                        words = listOf("minecraft", "spoiler alert"),
                        skipAiShorts = false,
                        onUnblock = {},
                        onAddWord = { added += it },
                        onRemoveWord = { removed += it },
                        onToggleSkipAiShorts = { ai += it }
                    )
                }
            }
        }
        compose.onNodeWithText("None yet. Block one from a video's ⋮ menu").assertExists()
        compose.onAllNodesWithTag("word_filter_chip").assertCountEquals(2)
        compose.onNodeWithTag("word_filter_add").assertIsNotEnabled()
        // Already there (as matched): not added again.
        compose.onNodeWithTag("word_filter_input").performTextInput("MINECRAFT")
        compose.onNodeWithText("Already in the list").assertExists()
        compose.onNodeWithTag("word_filter_add").assertIsNotEnabled()
        compose.onNodeWithTag("remove_word_minecraft").performClick()
        assertEquals(listOf("minecraft"), removed)

        compose.onNodeWithTag("word_filter_input").performTextInput(" cats  ")
        compose.onNodeWithTag("word_filter_add").assertIsEnabled().performClick()
        assertEquals(listOf("MINECRAFT cats"), added)

        compose.onNodeWithTag("setting_skip_ai_shorts_switch").assertIsOff().performClick()
        assertEquals(listOf(true), ai)
    }

    @Test
    fun `the Filters card is in Settings, with the switch shown as stored`() {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    preferences = ShieldPreferencesState(
                        blockedChannels = listOf(BlockedChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel A")),
                        skipAiShorts = true
                    ),
                    blockCounts = BlockCounts(),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {},
                    onToggleAdBlock = {},
                    onToggleSponsorSkip = {},
                    onToggleBackgroundPlay = {},
                    onToggleAutoPip = {},
                    onOpenSpeedSheet = {},
                    onSetThemeMode = {},
                    onResetCounts = {},
                    onToggleAutoplay = {},
                    onToggleShowStartTime = {},
                    onSetSmartSize = {},
                    onRefreshSmart = {},
                    onExportBackup = {},
                    onImportBackup = {},
                    onToggleAutoBackup = {},
                    onChooseBackupFolder = {},
                    onBackupNow = {},
                    onImportTakeoutHistory = {}
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_blocked_channels_row"))
        compose.onNodeWithTag("blocked_channel_UCaaaaaaaaaaaaaaaaaaaaaa").assertExists()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_skip_ai_shorts_switch"))
        compose.onNodeWithTag("setting_skip_ai_shorts_switch").assertIsOn()
    }
}
