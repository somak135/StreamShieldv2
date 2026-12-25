package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.recap.MusicRecap
import com.example.recap.MusicRecapRule
import com.example.recap.RecapCardState
import com.example.recap.RecapPeriod
import com.example.recap.RecapPlay
import com.example.recap.RecapScreenState
import com.example.recap.RecapSongInfo
import com.example.recommend.YtmHomeState
import com.example.ui.screens.MusicScreen
import com.example.ui.screens.RecapActions
import com.example.ui.screens.RecapCard
import com.example.ui.screens.RecapScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Music Recap's screen, its card and their place in the Music tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class RecapScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val zone = ZoneId.of("Europe/London")
    private val november = RecapPeriod.month(2026, 11)
    private val calls = ArrayList<String>()

    private fun recap(plays: Int = 30): MusicRecap {
        val (from, _) = november.range(zone)
        val songs = (0 until 6).associate { "song$it" to RecapSongInfo("song$it", "Song number $it", "UCa$it", "Artist $it - Topic") }
        // Song 0 is played 10 times, songs 1-5 four times each (30 plays).
        val list = (0 until plays).map { i -> RecapPlay(if (i < 10) "song0" else "song${1 + (i - 10) % 5}", from + i * 3_600_000L, 200) }
        return MusicRecapRule.build(list, songs, november, zone, from + 60L * 86_400_000)
    }

    private fun state(recap: MusicRecap?, first: RecapPeriod = RecapPeriod.month(2026, 10)) =
        RecapScreenState(november, recap, first = first, latest = RecapPeriod.month(2026, 12))

    private fun show(state: RecapScreenState, save: Boolean = true) {
        compose.setContent {
            MaterialTheme {
                RecapScreen(
                    state = state,
                    onBack = { calls += "back" },
                    onShowYears = { calls += "years $it" },
                    onStep = { calls += "step $it" },
                    onShare = { calls += "share" },
                    onSave = if (save) ({ calls += "save" }) else null,
                    onPlaySong = { calls += "play $it" },
                    onOpenArtist = { id, name -> calls += "artist $id $name" }
                )
            }
        }
    }

    @Test
    fun `numbers, top lists and sharing`() {
        show(state(recap()))
        compose.onNodeWithTag("recap_period").assertTextContains("November 2026")
        compose.onNodeWithTag("recap_share_top").assertIsEnabled()
        // 30 plays x 200 s = 100 minutes.
        compose.onNodeWithTag("recap_minutes").assertTextContains("100")
        compose.onNodeWithText("minutes listened").assertIsDisplayed()
        compose.onNodeWithText("Top songs").assertIsDisplayed()
        compose.onNodeWithTag("recap_song_0").assertTextContains("Song number 0")
        compose.onNodeWithTag("recap_song_0").assertTextContains("Artist 0 · 10 plays")
        compose.onNodeWithTag("recap_song_0").performClick()
        val list = compose.onNodeWithTag("recap_list")
        list.performScrollToNode(hasTestTag("recap_artist_0"))
        compose.onNodeWithTag("recap_artist_0").assertTextContains("Artist 0")
        compose.onNodeWithTag("recap_artist_0").assertTextContains("33 minutes · 10 plays")
        compose.onNodeWithTag("recap_artist_0").performClick()
        list.performScrollToNode(hasTestTag("recap_share"))
        compose.onNodeWithTag("recap_share").performClick()
        compose.onNodeWithTag("recap_save").performClick()
        compose.onNodeWithText("The picture shows your top songs and artists and your minutes.").assertIsDisplayed()
        assertEquals(listOf("play song0", "artist UCa0 Artist 0", "share", "save"), calls)
    }

    @Test
    fun `too little listening`() {
        show(state(recap(plays = 5)), save = false)
        compose.onNodeWithText(MusicRecapRule.NOT_ENOUGH_TITLE).assertIsDisplayed()
        compose.onNodeWithText(MusicRecapRule.notEnough(november)).assertIsDisplayed()
        compose.onNodeWithTag("recap_share_top").assertIsNotEnabled()
        compose.onNodeWithTag("recap_list").performScrollToNode(hasTestTag("recap_footnote"))
    }

    @Test
    fun `picker`() {
        show(state(null, first = november))
        compose.onNodeWithTag("recap_prev").assertIsNotEnabled()
        compose.onNodeWithTag("recap_next").assertIsEnabled().performClick()
        compose.onNodeWithText("Year").performClick()
        compose.onNodeWithTag("recap_back").performClick()
        assertEquals(listOf("step 1", "years true", "back"), calls)
    }

    @Test
    fun `card`() {
        compose.setContent {
            MaterialTheme {
                RecapCard(
                    RecapCardState(november, "Your November Recap is here", "100 minutes and 6 songs on this phone"),
                    onOpen = { calls += "open" },
                    onDismiss = { calls += "dismiss" }
                )
            }
        }
        compose.onNodeWithText("Your November Recap is here").assertIsDisplayed()
        compose.onNodeWithText("100 minutes and 6 songs on this phone").assertIsDisplayed()
        compose.onNodeWithTag("recap_card_open").performClick()
        compose.onNodeWithTag("recap_card_dismiss").performClick()
        assertEquals(listOf("open", "dismiss"), calls)
    }

    @Test
    fun `music tab`() {
        val actions = RecapActions(
            open = { calls += "open ${it?.key}" }, close = { calls += "close" }, dismissCard = { calls += "dismiss" },
            showYears = {}, step = {}, share = {}, save = null, playSong = {}, checkCard = { calls += "check" }
        )
        compose.setContent {
            MaterialTheme {
                MusicScreen(
                    history = emptyList(), forYou = emptyList(), forYouRefreshing = false, forYouNote = "", forYouGeneration = 1,
                    ytm = YtmHomeState(), onSearch = {}, onOpenExplore = {}, onPlaySong = { _, _ -> }, onPlayRadio = {},
                    onOpenArtist = { _, _ -> }, onOpenYtmItem = {}, onSelectChip = {}, onLoadMoreYtm = {}, onDownload = {},
                    onNotInterested = {}, onSeen = {},
                    recapCard = RecapCardState(november, "Your November Recap is here", "100 minutes and 6 songs on this phone"),
                    recapActions = actions
                )
            }
        }
        compose.onNodeWithTag("recap_card").assertIsDisplayed()
        compose.onNodeWithTag("recap_card_open").performClick()
        compose.onNodeWithTag("music_recap").performClick()
        assertEquals(listOf("check", "open 2026-11", "open null"), calls)
    }

    @Test
    fun `music tab shows the recap over it`() {
        val actions = RecapActions(
            open = {}, close = { calls += "close" }, dismissCard = {}, showYears = {}, step = {}, share = {}, save = null,
            playSong = {}, checkCard = {}
        )
        compose.setContent {
            MaterialTheme {
                MusicScreen(
                    history = emptyList(), forYou = emptyList(), forYouRefreshing = false, forYouNote = "", forYouGeneration = 1,
                    ytm = YtmHomeState(), onSearch = {}, onOpenExplore = {}, onPlaySong = { _, _ -> }, onPlayRadio = {},
                    onOpenArtist = { _, _ -> }, onOpenYtmItem = {}, onSelectChip = {}, onLoadMoreYtm = {}, onDownload = {},
                    onNotInterested = {}, onSeen = {},
                    recapScreen = state(recap()),
                    recapActions = actions
                )
            }
        }
        compose.onNodeWithTag("recap_screen").assertIsDisplayed()
        compose.onNodeWithTag("recap_back").performClick()
        assertEquals(listOf("close"), calls)
    }
}
