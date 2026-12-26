package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.FeedItemEntity
import com.example.recommend.ChipVideo
import com.example.recommend.ForYouSource
import com.example.recommend.ForYouVideo
import com.example.recommend.HomeChip
import com.example.recommend.HomeChipKind
import com.example.recommend.RecLog
import com.example.ui.screens.HomeScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Only For you itself reports the picks it shows as seen: a pick passed over in Home's other chips
 * (Recent, New to you, Watched, a topic) is not "shown" (the owner's choice, 24 December 2026).
 * Opening a For you pick from those chips still counts as a For you opening (surface "hc").
 */
@RunWith(RobolectricTestRunner::class)
// Tall enough for every card to be on screen.
@Config(sdk = [35], qualifiers = "w360dp-h2400dp")
class HomeChipsSeenTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val day = 24L * 60 * 60 * 1000

    private fun pick(id: String, channel: String, ageDays: Int) = ForYouVideo(
        id, "Pick $id", "UC$channel".padEnd(24, 'x'), "Channel $channel", 600, 1000, now - ageDays * day, "", false, ForYouSource.RELATED
    )

    private val forYou = listOf(pick("forYouAAAAA", "a", 1), pick("forYouBBBBB", "b", 2), pick("forYouOLDDD", "c", 30))

    private val upload = FeedItemEntity("uploadCCCCC", "UCsubscribedchannel00000", "Subscribed", "An upload", now - day, 10)

    private fun show(chip: HomeChip, chipFeed: ChipFeedState = ChipFeedState(), seen: MutableList<String>, opened: MutableList<Pair<String, String>>) {
        compose.setContent {
            MaterialTheme {
                HomeScreen(
                    forYou = forYou, forYouRefreshing = false, forYouNote = "", forYouGeneration = 4,
                    forYouExtending = false, forYouEnd = true, feed = listOf(upload), feedRefreshing = false,
                    hasSubscriptions = true, subscribedChannels = setOf(upload.channelId), history = emptyList(),
                    recentSearches = emptyList(), chips = listOf(HomeChip(HomeChipKind.ALL, "All"), chip),
                    selectedChip = chip.key, chipFeed = chipFeed, onSelectChip = {}, onExplore = {}, onHomeShown = {},
                    onSearch = {}, onDeleteSearch = {}, onOpenVideo = { _, _ -> }, onOpenChannel = {},
                    onOpenSubscriptions = {}, onDownload = {}, onNotInterested = {},
                    onForYouOpened = { id, surface -> opened += id to surface },
                    onForYouSeen = { ids -> seen += ids }, onLoadMore = {}
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `for you itself reports the picks on screen`() {
        val seen = ArrayList<String>()
        show(HomeChip(HomeChipKind.ALL, "All"), seen = seen, opened = ArrayList())
        assertEquals(listOf("forYouAAAAA", "forYouBBBBB", "forYouOLDDD"), seen.sorted())
    }

    @Test
    fun `the top bar names the app FTATube`() {
        // The owner's choice (26 Dec 2026): the app's own name beside the logo, not "YouTube".
        show(HomeChip(HomeChipKind.ALL, "All"), seen = ArrayList(), opened = ArrayList())
        compose.onNodeWithText("FTATube").assertIsDisplayed()
        compose.onAllNodesWithText("YouTube").assertCountEquals(0)
    }

    @Test
    fun `recently uploaded reports nothing as seen and opens its for you picks as for you's`() {
        val seen = ArrayList<String>()
        val opened = ArrayList<Pair<String, String>>()
        show(HomeChip(HomeChipKind.RECENT, "Recently uploaded"), seen = seen, opened = opened)
        assertEquals(emptyList<String>(), seen)
        compose.onNodeWithText("Pick forYouAAAAA").performClick()
        compose.onNodeWithText("An upload").performClick()
        assertEquals(listOf("forYouAAAAA" to RecLog.SURFACE_HOME_CHIP), opened)
    }

    @Test
    fun `new to you reports nothing as seen`() {
        val seen = ArrayList<String>()
        show(HomeChip(HomeChipKind.NEW, "New to you"), seen = seen, opened = ArrayList())
        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `a topic reports nothing as seen and opens its for you picks as for you's, not youtube's results`() {
        val seen = ArrayList<String>()
        val opened = ArrayList<Pair<String, String>>()
        val topic = HomeChip(HomeChipKind.TOPIC, "Cooking")
        val feed = ChipFeedState(
            topic.key, false,
            listOf(
                ChipVideo("forYouBBBBB", "Pick forYouBBBBB", "UCb", "Channel b", 600, ""),
                ChipVideo("searchDDDDD", "A search result", "UCd", "Channel d", 600, "")
            ),
            "", now
        )
        show(topic, feed, seen, opened)
        assertEquals(emptyList<String>(), seen)
        compose.onNodeWithText("A search result").performClick()
        compose.onNodeWithText("Pick forYouBBBBB").performClick()
        assertEquals(listOf("forYouBBBBB" to RecLog.SURFACE_HOME_CHIP), opened)
    }

    @Test
    fun `a topic page of youtube's reports nothing as for you's`() {
        val seen = ArrayList<String>()
        val opened = ArrayList<Pair<String, String>>()
        val page = HomeChip(HomeChipKind.PAGE, "Gaming", com.example.recommend.YtPage.GAMING)
        val feed = ChipFeedState(page.key, false, listOf(ChipVideo("forYouBBBBB", "Pick forYouBBBBB", "UCb", "Channel b", 600, "")), "", now)
        show(page, feed, seen, opened)
        compose.onNodeWithText("Pick forYouBBBBB").performClick()
        assertEquals(emptyList<String>(), seen)
        assertEquals(emptyList<Pair<String, String>>(), opened)
    }
}
