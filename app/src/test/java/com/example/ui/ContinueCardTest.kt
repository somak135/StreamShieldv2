package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.WatchedVideo
import com.example.recommend.ForYouSource
import com.example.recommend.ForYouVideo
import com.example.recommend.HomeChip
import com.example.recommend.HomeChipKind
import com.example.sync.ContinueOffer
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Continue on another device": the card at the top of Home's For you and of the You tab, its
 * words, Continue (with the card's position) and ✕, and a card arriving above a scrolled list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ContinueCardTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()

    private val offer = ContinueOffer(
        videoId = "videoAAAAAA",
        title = "A long talk about rivers",
        channelName = "Talks",
        positionSec = 754,
        durationSec = 1800,
        deviceName = "Laptop",
        watchedAt = now - 5 * 60_000L
    )

    private fun pick(i: Int) = ForYouVideo(
        "pick${i.toString().padStart(7, '0')}", "Pick p${i.toString().padStart(2, '0')}", "UCchannel$i".padEnd(24, 'x'),
        "Channel $i", 600, 1000, now - 86_400_000L, "", false, ForYouSource.RELATED
    )

    private var homeOffer by mutableStateOf<ContinueOffer?>(null)
    private val opened = ArrayList<Pair<String, Int>>()
    private val dismissed = ArrayList<String>()

    private fun showHome(initial: ContinueOffer?, picks: Int = 3) {
        homeOffer = initial
        compose.setContent {
            MaterialTheme {
                HomeScreen(
                    forYou = (0 until picks).map(::pick), forYouRefreshing = false, forYouNote = "", forYouGeneration = 1,
                    forYouExtending = false, forYouEnd = true, feed = emptyList(), feedRefreshing = false,
                    hasSubscriptions = false, subscribedChannels = emptySet(), history = emptyList(),
                    recentSearches = emptyList(), chips = listOf(HomeChip(HomeChipKind.ALL, "All")),
                    selectedChip = HomeChip(HomeChipKind.ALL, "All").key, chipFeed = ChipFeedState(), onSelectChip = {},
                    onExplore = {}, onHomeShown = {}, onSearch = {}, onDeleteSearch = {}, onOpenVideo = { _, _ -> },
                    onOpenChannel = {}, onOpenSubscriptions = {}, onDownload = {}, onNotInterested = {},
                    onForYouOpened = { _, _ -> }, onForYouSeen = {}, onLoadMore = {},
                    continueOffer = homeOffer,
                    onOpenContinue = { o -> opened += o.videoId to o.positionSec },
                    onDismissContinue = { o -> dismissed += o.key }
                )
            }
        }
        compose.waitForIdle()
    }

    private var youOffer by mutableStateOf<ContinueOffer?>(null)

    private fun watched(i: Int) = WatchedVideo(
        "watched${i.toString().padStart(4, '0')}", "Watched $i", "UCchannel$i".padEnd(24, 'x'), "Channel $i",
        600, 300, 0.5f, now - i * 60_000L, 1, false
    )

    private fun showYou(initial: ContinueOffer?, videos: Int = 0) {
        youOffer = initial
        val history = (0 until videos).map(::watched)
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root, history = history, playlists = emptyList(), continueWatching = history,
                    historyPaused = false,
                    playlistItems = { flowOf(emptyList()) }, onNavigate = {}, onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {}, onClearHistory = {}, onToggleHistoryPaused = {}, onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> }, onDeletePlaylist = {}, onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> }, onOpenSettings = {}, downloadsSummary = "Nothing downloaded yet",
                    onDownload = {},
                    continueOffer = youOffer,
                    onOpenContinue = { o -> opened += o.videoId to o.positionSec },
                    onDismissContinue = { o -> dismissed += o.key }
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `home shows the card above for you, with its words`() {
        showHome(offer)
        compose.onNodeWithTag("continue_card").assertIsDisplayed()
        compose.onNodeWithText("Continue A long talk about rivers").assertIsDisplayed()
        compose.onNodeWithText("From 12:34 on Laptop · 5 min ago").assertIsDisplayed()
        compose.onNode(hasContentDescription("Dismiss")).assertIsDisplayed()
        val card = compose.onNodeWithTag("continue_card").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("Pick p00").getUnclippedBoundsInRoot()
        assertTrue("the card is above the first pick", card.bottom <= first.top)
    }

    @Test
    fun `home has no card without an offer`() {
        showHome(null)
        compose.onAllNodesWithTag("continue_card").assertCountEquals(0)
        compose.onNodeWithText("Pick p00").assertIsDisplayed()
    }

    @Test
    fun `continue opens the video at the card's position`() {
        showHome(offer)
        compose.onNodeWithTag("continue_card_open").performClick()
        assertEquals(listOf("videoAAAAAA" to 754), opened)
        // The thumbnail and the words open it too.
        compose.onNodeWithText("Continue A long talk about rivers").performClick()
        assertEquals(2, opened.size)
        assertEquals(emptyList<String>(), dismissed)
    }

    @Test
    fun `the cross dismisses the card`() {
        showHome(offer)
        compose.onNodeWithTag("continue_card_dismiss").performClick()
        assertEquals(listOf(offer.key), dismissed)
        assertEquals(emptyList<Pair<String, Int>>(), opened)
    }

    @Test
    fun `a card arriving at the top of home shows`() {
        showHome(null)
        homeOffer = offer
        compose.waitForIdle()
        compose.onNodeWithTag("continue_card").assertIsDisplayed()
        val card = compose.onNodeWithTag("continue_card").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("Pick p00").getUnclippedBoundsInRoot()
        assertTrue("pushed the list down", card.bottom <= first.top)
    }

    @Test
    fun `a card arriving above a scrolled list does not move it`() {
        showHome(null, picks = 20)
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText("Pick p08"))
        compose.waitForIdle()
        val before = compose.onNodeWithText("Pick p08").getUnclippedBoundsInRoot().top
        homeOffer = offer
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Pick p08").getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `the you tab shows the card on top`() {
        showYou(offer)
        compose.onNodeWithTag("continue_card").assertIsDisplayed()
        compose.onNodeWithText("From 12:34 on Laptop · 5 min ago").assertIsDisplayed()
        val card = compose.onNodeWithTag("continue_card").getUnclippedBoundsInRoot()
        val downloads = compose.onNodeWithTag("library_downloads").getUnclippedBoundsInRoot()
        assertTrue(card.bottom <= downloads.top)
        compose.onNodeWithTag("continue_card_open").performClick()
        compose.onNodeWithTag("continue_card_dismiss").performClick()
        assertEquals(listOf("videoAAAAAA" to 754), opened)
        assertEquals(listOf(offer.key), dismissed)
    }

    @Test
    fun `the you tab has no card without an offer`() {
        showYou(null)
        compose.onAllNodesWithTag("continue_card").assertCountEquals(0)
    }

    @Test
    fun `the card's age is counted to the app's last look`() {
        // Looked at again 40 minutes after it was left there (the app back in front).
        showHome(offer.copy(checkedAt = offer.watchedAt + 40 * 60_000L))
        compose.onNodeWithText("From 12:34 on Laptop · 40 min ago").assertIsDisplayed()
        // The same record looked at once more: the new time shows.
        homeOffer = offer.copy(checkedAt = offer.watchedAt + 55 * 60_000L)
        compose.waitForIdle()
        compose.onNodeWithText("From 12:34 on Laptop · 55 min ago").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h360dp")
    fun `a card arriving above a scrolled you tab does not move it`() {
        showYou(null, videos = 6)
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(hasText("Playlists"))
        compose.waitForIdle()
        compose.onAllNodesWithText("You").assertCountEquals(0)
        val before = compose.onNodeWithText("Playlists").getUnclippedBoundsInRoot().top
        youOffer = offer
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Playlists").getUnclippedBoundsInRoot().top)
        youOffer = null
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Playlists").getUnclippedBoundsInRoot().top)
    }
}
