package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.scrobble.ListenBrainzStore
import com.example.scrobble.ListenBrainzUi
import com.example.ui.screens.LISTENBRAINZ_INFO_TEXT
import com.example.ui.screens.LISTENBRAINZ_NOTE
import com.example.ui.screens.ListenBrainzSettingsCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings → ListenBrainz: off by default; on, the token edited in place, checked, and what it says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class ListenBrainzSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(enabled: Boolean, state: ListenBrainzUi = ListenBrainzUi()) {
        compose.setContent {
            var on by androidx.compose.runtime.remember { mutableStateOf(enabled) }
            MaterialTheme {
                ListenBrainzSettingsCard(
                    enabled = on,
                    nowPlaying = false,
                    state = state,
                    onToggle = {
                        on = it
                        calls += "toggle $it"
                    },
                    onToggleNowPlaying = { calls += "nowPlaying $it" },
                    onCheckToken = { calls += "check $it" },
                    onRemoveToken = { calls += "remove" }
                )
            }
        }
    }

    @Test
    fun `off shows only the switch, on asks for the token`() {
        show(enabled = false)
        compose.onNodeWithTag("setting_listenbrainz_switch").assertIsOff()
        compose.onNodeWithTag("listenbrainz_token_input").assertDoesNotExist()
        compose.onNodeWithTag("setting_listenbrainz_switch").performClick()
        assertEquals(listOf("toggle true"), calls)
        compose.onNodeWithTag("listenbrainz_token_input").assertIsDisplayed()
        compose.onNodeWithText("ListenBrainz token").assertExists()
        // Nothing typed and nothing saved: nothing to check.
        compose.onNodeWithTag("listenbrainz_check").assertIsNotEnabled()
        compose.onNodeWithTag("setting_listenbrainz_now_playing").assertIsOff()
        compose.onNodeWithText(LISTENBRAINZ_NOTE).assertExists()
    }

    @Test
    fun `Check token sends what was typed and clears the field`() {
        show(enabled = true)
        compose.onNodeWithTag("listenbrainz_token_input").performTextInput("test-token")
        compose.onNodeWithTag("listenbrainz_check").performClick()
        assertEquals(listOf("check test-token"), calls)
        compose.onNodeWithTag("listenbrainz_remove").assertDoesNotExist()
    }

    @Test
    fun `a saved token shows its account, what waits, and can be removed`() {
        show(enabled = true, state = ListenBrainzUi(ListenBrainzStore.Account(true, "tester", false), waiting = 3))
        compose.onNodeWithText("ListenBrainz token (saved)").assertExists()
        compose.onNodeWithText("Signed in as tester").assertExists()
        compose.onNodeWithText("3 listens waiting to send").assertExists()
        // The saved one can be checked again without typing it.
        compose.onNodeWithTag("listenbrainz_check").performClick()
        compose.onNodeWithTag("listenbrainz_remove").performClick()
        assertEquals(listOf("check ", "remove"), calls)
    }

    @Test
    fun `a 401 says so`() {
        show(enabled = true, state = ListenBrainzUi(ListenBrainzStore.Account(true, "tester", signedOut = true), waiting = 1))
        compose.onNodeWithText(ListenBrainzUi.SIGNED_OUT).assertExists()
        compose.onNodeWithText("1 listen waiting to send").assertExists()
        assertTrue(LISTENBRAINZ_INFO_TEXT.contains("ListenBrainz shows your listens to everyone on your profile"))
        assertTrue(LISTENBRAINZ_INFO_TEXT.contains("Not the YouTube link"))
        // Downloads count only from the Music tab, smart downloads only when they are songs (the
        // owner's decisions of 25 Dec 2026).
        assertTrue(LISTENBRAINZ_INFO_TEXT.contains("songs you downloaded in the Music tab and smart downloads of songs"))
        assertTrue(LISTENBRAINZ_INFO_TEXT.contains("music videos downloaded from a video's page and smart downloads of music videos are never sent"))
    }
}
