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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.BlockedChannel
import com.example.data.ContentFilter
import com.example.data.ShieldPreferencesState
import com.example.data.WatchedVideo
import com.example.recommend.ForYouSource
import com.example.recommend.ForYouVideo
import com.example.recommend.HomeChip
import com.example.recommend.HomeChipKind
import com.example.ui.components.ItemMenuSheet
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.MenuAction
import com.example.ui.components.VideoActionsSheet
import com.example.ui.components.VideoMenuActions
import com.example.ui.screens.BLOCKED_CHANNELS_INFO
import com.example.ui.screens.BLOCKED_SHOWN
import com.example.ui.screens.WORD_FILTERS_INFO
import com.example.ui.screens.FiltersCard
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsPage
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
        togglePlaylist = { _, _, _, _ -> },
        createPlaylist = { _, _, _ -> },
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

    /** Home as the activity gives it: the whole history, the Watched chip's cards filtered. */
    private fun showHome(chip: HomeChip, filter: ContentFilter, history: List<WatchedVideo>, forYou: List<ForYouVideo>) {
        compose.setContent {
            MaterialTheme {
                HomeScreen(
                    forYou = filter.forYou(forYou), forYouRefreshing = false, forYouNote = "", forYouGeneration = 1,
                    forYouExtending = false, forYouEnd = true, feed = emptyList(), feedRefreshing = false,
                    hasSubscriptions = false, subscribedChannels = emptySet(), history = history,
                    watched = filter.watched(history),
                    recentSearches = emptyList(), chips = listOf(HomeChip(HomeChipKind.ALL, "All"), chip),
                    selectedChip = chip.key, chipFeed = ChipFeedState(), onSelectChip = {}, onExplore = {}, onHomeShown = {},
                    onSearch = {}, onDeleteSearch = {}, onOpenVideo = { _, _ -> }, onOpenChannel = {},
                    onOpenSubscriptions = {}, onDownload = {}, onNotInterested = {},
                    onForYouOpened = { _, _ -> }, onForYouSeen = {}, onLoadMore = {}
                )
            }
        }
        compose.waitForIdle()
    }

    private val day = 24L * 60 * 60 * 1000
    private val watchedLong = System.currentTimeMillis() - 3 * day

    private fun pick(id: String, channelId: String, channel: String) = ForYouVideo(
        id, "Pick $id", channelId, channel, 600, 1000, System.currentTimeMillis() - day, "", false, ForYouSource.RELATED
    )

    private fun watchedVideo(id: String, title: String, channelId: String, channel: String) =
        WatchedVideo(id, title, channelId, channel, 600, 600, 1f, watchedLong, 2, false)

    @Test
    fun `a word filter hides a watched video from Watched but its channel is still not new`() {
        val filter = ContentFilter(emptyList(), listOf("minecraft"))
        val history = listOf(
            watchedVideo("watched0001", "Minecraft marathon", "UCwatchedchannel00000001", "Watched channel"),
            watchedVideo("watched0002", "A calm walk", "UCcalmchannel00000000001", "Calm channel")
        )
        val forYou = listOf(
            pick("pickKnown01", "UCwatchedchannel00000001", "Watched channel"),
            pick("pickFresh01", "UCfreshchannel0000000001", "Fresh channel")
        )
        showHome(HomeChip(HomeChipKind.NEW, "New to you"), filter, history, forYou)
        // The channel was watched (only under a filtered title): For you's pick from it is not "new".
        compose.onAllNodesWithText("Pick pickKnown01").assertCountEquals(0)
        compose.onNodeWithText("Pick pickFresh01").assertExists()
    }

    @Test
    fun `the Watched chip leaves out filtered titles and blocked channels`() {
        val filter = ContentFilter(listOf(BlockedChannel("UCblockedchannel00000001", "Blocked")), listOf("minecraft"))
        val history = listOf(
            watchedVideo("watched0001", "Minecraft marathon", "UCwatchedchannel00000001", "Watched channel"),
            watchedVideo("watched0002", "A calm walk", "UCcalmchannel00000000001", "Calm channel"),
            watchedVideo("watched0003", "Blocked upload", "UCblockedchannel00000001", "Blocked")
        )
        showHome(HomeChip(HomeChipKind.WATCHED, "Watched"), filter, history, emptyList())
        compose.onNodeWithText("A calm walk").assertExists()
        compose.onAllNodesWithText("Minecraft marathon").assertCountEquals(0)
        compose.onAllNodesWithText("Blocked upload").assertCountEquals(0)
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
        // Below the screen's edge now (the Shorts card comes first): brought into view.
        compose.onNodeWithTag("unblock_${channels[0].key}").performScrollTo().performClick()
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
    fun `a tap on a heading row explains what it hides`() {
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    FiltersCard(
                        channels = emptyList(), words = emptyList(), skipAiShorts = false,
                        onUnblock = {}, onAddWord = {}, onRemoveWord = {}, onToggleSkipAiShorts = {}
                    )
                }
            }
        }
        compose.onNodeWithTag("setting_blocked_channels_row").performClick()
        compose.onNodeWithText(BLOCKED_CHANNELS_INFO).assertExists()
        compose.onNodeWithText("OK").performClick()
        compose.onAllNodesWithText(BLOCKED_CHANNELS_INFO).assertCountEquals(0)
        compose.onNodeWithTag("setting_word_filters_row").performClick()
        compose.onNodeWithText(WORD_FILTERS_INFO).assertExists()
    }

    @Test
    fun `the Filters card is in Settings, with the switch shown as stored`() {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.SHORTS_FILTERS,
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
                    onToggleAutoBackup = {},
                    onChooseBackupFolder = {},
                    onBackupNow = {},
                    onImport = {}
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_blocked_channels_row"))
        compose.onNodeWithTag("blocked_channel_UCaaaaaaaaaaaaaaaaaaaaaa").assertExists()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_skip_ai_shorts_switch"))
        compose.onNodeWithTag("setting_skip_ai_shorts_switch").assertIsOn()
    }
}
