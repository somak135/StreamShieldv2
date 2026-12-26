package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.example.data.FeedItemEntity
import com.example.data.FeedKind
import com.example.data.GoneRule
import com.example.data.SubscriptionEntity
import com.example.data.WatchEntryEntity
import com.example.ui.screens.SubscriptionsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Subscriptions tab's chips ([SubscriptionChips]) and its gone-channel notice. */
@RunWith(RobolectricTestRunner::class)
// Tall enough for every card to be on screen.
@Config(sdk = [35], qualifiers = "w360dp-h4000dp")
class SubscriptionsChipsTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val hour = 60 * 60_000L
    private val chan = "UCaaaaaaaaaaaaaaaaaaaaaa"

    private fun item(id: String, ageHours: Long, kind: Int = FeedKind.VIDEO) =
        FeedItemEntity(id, chan, "Chan", "Title $id", now - ageHours * hour, 0, isShort = kind == FeedKind.SHORT, kind = kind)

    private fun watched(id: String, fraction: Float, lastAt: Long, duration: Int = 600) =
        WatchEntryEntity(id, (fraction * duration).toInt(), duration, fraction, lastAt, lastAt, 1, false)

    private val today = item("todayVideo1", 2)
    private val old = item("oldVideo001", 50)
    private val short = item("shortVideo1", 3, FeedKind.SHORT)
    private val stream = item("liveStream1", 30, FeedKind.LIVE)
    private val started = item("startedVid1", 60)
    private val later = item("laterStart1", 70)
    private val feed = listOf(today, short, stream, old, started, later)
    private val watch = mapOf(
        started.videoId to watched(started.videoId, 0.4f, now - 5 * hour),
        later.videoId to watched(later.videoId, 0.2f, now - 1 * hour),
        old.videoId to watched(old.videoId, 0.95f, now - 9 * hour),
        // Opened and left at once: still unwatched.
        today.videoId to watched(today.videoId, 0.01f, now - 1 * hour)
    )

    private fun ids(list: List<FeedItemEntity>) = list.map { it.videoId }

    @Test
    fun `each chip's videos`() {
        fun f(chip: SubChip) = ids(SubscriptionChips.filter(chip, feed, watch, now))
        assertEquals(ids(feed), f(SubChip.ALL))
        assertEquals(listOf(today.videoId, short.videoId), f(SubChip.TODAY))
        assertEquals(listOf(today.videoId, old.videoId, started.videoId, later.videoId), f(SubChip.VIDEOS))
        assertEquals(listOf(short.videoId), f(SubChip.SHORTS))
        assertEquals(listOf(stream.videoId), f(SubChip.LIVE))
        assertEquals(listOf(today.videoId, short.videoId, stream.videoId), f(SubChip.UNWATCHED))
        // Last watched first.
        assertEquals(listOf(later.videoId, started.videoId), f(SubChip.CONTINUE))
    }

    @Test
    fun `today is the last 24 hours`() {
        val edge = listOf(item("in000000000", 23), item("out00000000", 25))
        assertEquals(listOf("in000000000"), ids(SubscriptionChips.filter(SubChip.TODAY, edge, emptyMap(), now)))
    }

    @Test
    fun `the Shorts chip is there only while Hide Shorts is off`() {
        assertEquals(
            listOf("All", "Today", "Videos", "Live", "Unwatched", "Continue watching"),
            SubscriptionChips.chips(hideShorts = true).map { it.title }
        )
        assertTrue(SubChip.SHORTS in SubscriptionChips.chips(hideShorts = false))
        // Shorts was chosen, then Hide Shorts went on: All.
        assertEquals(SubChip.ALL, SubscriptionChips.shown(SubChip.SHORTS.name, hideShorts = true))
        assertEquals(SubChip.SHORTS, SubscriptionChips.shown(SubChip.SHORTS.name, hideShorts = false))
        assertEquals(SubChip.ALL, SubscriptionChips.shown("NO_SUCH_CHIP", hideShorts = false))
    }

    @Test
    fun `started, finished and unknown lengths`() {
        assertTrue(SubscriptionChips.isUnwatched(null))
        assertFalse(SubscriptionChips.isUnwatched(watched("x", 0.5f, now)))
        // A length not known: 40 s played counts as started.
        assertFalse(SubscriptionChips.isUnwatched(WatchEntryEntity("x", 40, 0, 0f, now, now, 1, false)))
        assertFalse(SubscriptionChips.isInProgress(WatchEntryEntity("x", 40, 0, 0f, now, now, 1, false)))
        // Left within its first seconds: still unwatched. Played without a length (a stream watched
        // live, stored with position 0; imported history): watched.
        assertTrue(SubscriptionChips.isUnwatched(watched("x", 0.01f, now)))
        assertFalse(SubscriptionChips.isUnwatched(WatchEntryEntity("x", 0, 0, 0f, now, now, 1, false)))
        assertTrue(SubscriptionChips.isUnwatched(WatchEntryEntity("x", 0, 0, 0f, now, now, 0, false)))
        assertFalse(SubscriptionChips.isInProgress(watched("x", 0.9f, now)))
        assertEquals(0f, SubscriptionChips.progress(watched("x", 0.01f, now)))
        assertEquals(0.4f, SubscriptionChips.progress(watched("x", 0.4f, now)), 0.001f)
    }

    @Test
    fun `a live entry's line has the plain time, never Streamed (it may be live now or upcoming)`() {
        val views = { n: Long -> n.toString() }
        assertEquals("Chan · 1 hour ago", SubscriptionChips.meta(stream, "1 hour ago", views))
        assertEquals("Chan · 12 views · 1 hour ago", SubscriptionChips.meta(stream.copy(viewCount = 12), "1 hour ago", views))
        assertEquals(SubscriptionChips.meta(today, "1 hour ago", views), SubscriptionChips.meta(stream.copy(kind = FeedKind.VIDEO), "1 hour ago", views))
        show(hideShorts = true)
        compose.onAllNodesWithText("Streamed", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the subscriptions' uploads count as seen only while their list is on screen`() {
        val subs = AppTab.SUBSCRIPTIONS
        assertTrue(SubscriptionFeedSeen.shown(subs, playerExpanded = false, browseTab = null, homeChip = "all", appShown = true))
        assertTrue(SubscriptionFeedSeen.shown(AppTab.HOME, false, null, SubscriptionFeedSeen.HOME_SUBS_CHIP, true))
        // Home's other chips, another tab (the app opened to play music), a video or a browse
        // page over the list, the app in the background, PiP or Settings: not seen.
        assertFalse(SubscriptionFeedSeen.shown(AppTab.HOME, false, null, "all", true))
        assertFalse(SubscriptionFeedSeen.shown(AppTab.MUSIC, false, null, SubscriptionFeedSeen.HOME_SUBS_CHIP, true))
        assertFalse(SubscriptionFeedSeen.shown(subs, playerExpanded = true, browseTab = null, homeChip = "all", appShown = true))
        assertFalse(SubscriptionFeedSeen.shown(subs, false, browseTab = AppTab.SUBSCRIPTIONS, homeChip = "all", appShown = true))
        assertTrue(SubscriptionFeedSeen.shown(subs, false, browseTab = AppTab.HOME, homeChip = "all", appShown = true))
        assertFalse(SubscriptionFeedSeen.shown(subs, false, null, "all", appShown = false))
        // Home's chip keys come from HomeChip.
        assertEquals(
            SubscriptionFeedSeen.HOME_SUBS_CHIP,
            com.example.recommend.HomeChip(com.example.recommend.HomeChipKind.SUBS, "Subs").key
        )
    }

    private val sub = SubscriptionEntity(chan, "Chan", 0, 0, stale = false)

    private fun show(
        hideShorts: Boolean,
        subs: List<SubscriptionEntity> = listOf(sub),
        dismissed: MutableList<String> = ArrayList(),
        unsubscribed: MutableList<String> = ArrayList()
    ) {
        compose.setContent {
            MaterialTheme {
                SubscriptionsScreen(
                    subscriptions = subs, starred = emptySet(),
                    feed = if (hideShorts) feed.filter { !it.isShort } else feed,
                    refreshState = FeedRefreshState(), onRefresh = {}, onImport = {}, onOpenChannel = {},
                    onUnsubscribe = { unsubscribed += it }, onToggleStar = {}, onOpenVideo = {}, onDownload = {},
                    hideShorts = hideShorts, watch = watch, onDismissGone = { dismissed += it }
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `tapping a chip shows its videos, an empty one says so`() {
        show(hideShorts = true)
        compose.onAllNodesWithText("Shorts").assertCountEquals(0)
        compose.onNodeWithText("Title ${stream.videoId}").assertExists()
        compose.onNodeWithText("Live").performClick()
        compose.onNodeWithText("Title ${stream.videoId}").assertExists()
        compose.onNodeWithText("Title ${today.videoId}").assertDoesNotExist()
        compose.onNodeWithText("Continue watching").performClick()
        compose.onNodeWithText("Title ${later.videoId}").assertExists()
        compose.onNodeWithText("Title ${today.videoId}").assertDoesNotExist()
        compose.onNodeWithText("Today").performClick()
        compose.onNodeWithText("Title ${today.videoId}").assertExists()
        compose.onNodeWithText("Title ${old.videoId}").assertDoesNotExist()
    }

    @Test
    fun `with Hide Shorts off the Shorts chip lists the Shorts`() {
        show(hideShorts = false)
        compose.onNodeWithText("Shorts").performClick()
        compose.onNodeWithText("Title ${short.videoId}").assertExists()
        compose.onNodeWithText("Title ${today.videoId}").assertDoesNotExist()
    }

    @Test
    fun `a chip with nothing says so`() {
        val noLive = feed.filter { it.kind != FeedKind.LIVE }
        compose.setContent {
            MaterialTheme {
                SubscriptionsScreen(
                    subscriptions = listOf(sub), starred = emptySet(), feed = noLive, refreshState = FeedRefreshState(),
                    onRefresh = {}, onImport = {}, onOpenChannel = {}, onUnsubscribe = {}, onToggleStar = {},
                    onOpenVideo = {}, onDownload = {}
                )
            }
        }
        compose.onNodeWithText("Live").performClick()
        compose.onNodeWithText(SubscriptionChips.emptyText(SubChip.LIVE)).assertExists()
    }

    @Test
    fun `a gone channel shows Unavailable and a notice with Unsubscribe until dismissed`() {
        val gone = sub.copy(goneState = GoneRule.GONE, goneText = "This channel does not exist.")
        val dismissed = ArrayList<String>()
        val unsubscribed = ArrayList<String>()
        show(hideShorts = true, subs = listOf(gone), dismissed = dismissed, unsubscribed = unsubscribed)
        compose.onNodeWithText("Unavailable").assertExists()
        compose.onNodeWithText("Chan no longer exists on YouTube").assertExists()
        compose.onNodeWithTag("gone_notice_unsubscribe").performClick()
        compose.onNodeWithText("Unsubscribe?").assertExists()
        compose.onNodeWithTag("unsubscribe_confirm").performClick()
        assertEquals(listOf(chan), unsubscribed)
        compose.onNodeWithTag("gone_notice_dismiss").performClick()
        assertEquals(listOf(chan), dismissed)
    }

    @Test
    fun `a dismissed notice stays away, the channel keeps its mark and offers Unsubscribe first`() {
        val gone = sub.copy(goneState = GoneRule.GONE, goneNotifiedAt = now)
        show(hideShorts = true, subs = listOf(gone))
        compose.onNodeWithText("Chan no longer exists on YouTube").assertDoesNotExist()
        compose.onNodeWithText("Unavailable").assertExists()
        compose.onNodeWithTag("subscription_channel_$chan").performTouchInput { longClick() }
        compose.onNodeWithText("Unsubscribe").assertExists()
    }

    @Test
    fun `the chosen chip stays when Hide Shorts changes, unless it was Shorts`() {
        var hide by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                SubscriptionsScreen(
                    subscriptions = listOf(sub), starred = emptySet(), feed = if (hide) feed.filter { !it.isShort } else feed,
                    refreshState = FeedRefreshState(), onRefresh = {}, onImport = {}, onOpenChannel = {}, onUnsubscribe = {},
                    onToggleStar = {}, onOpenVideo = {}, onDownload = {}, hideShorts = hide, watch = watch
                )
            }
        }
        compose.onNodeWithText("Shorts").performClick()
        compose.onNodeWithText("Title ${stream.videoId}").assertDoesNotExist()
        hide = true
        compose.waitForIdle()
        // Back on All.
        compose.onNodeWithText("Title ${stream.videoId}").assertExists()
    }
}
