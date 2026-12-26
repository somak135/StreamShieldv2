package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.ShieldPreferencesState
import com.example.ui.screens.PipStats
import com.example.ui.screens.RETURN_DISLIKE_INFO_TEXT
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings → Ad shield → "Show dislike count": a switch, off by default, whose "Learn more" names
 * the service and what it learns.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class DislikeSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val toggles = mutableListOf<Boolean>()

    private fun show(preferences: ShieldPreferencesState = ShieldPreferencesState()) {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.PLAYBACK,
                    preferences = preferences,
                    blockCounts = BlockCounts(),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {},
                    onToggleAdBlock = {},
                    onToggleSponsorSkip = {},
                    onToggleReturnDislike = { toggles += it },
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
                    onBackupNow = {}
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_ryd_switch"))
    }

    @Test
    fun `off by default and the whole row switches it`() {
        show()
        compose.onNodeWithTag("setting_ryd_switch")
            .assert(hasText("Show dislike count"))
            .assert(hasText("Estimated by Return YouTube Dislike"))
            .assertIsOff()
            .performClick()
        compose.waitForIdle()
        assertEquals(listOf(true), toggles)
    }

    @Test
    fun `on, it switches off`() {
        show(ShieldPreferencesState(returnDislikeEnabled = true))
        compose.onNodeWithTag("setting_ryd_switch").assertIsOn().performClick()
        compose.waitForIdle()
        assertEquals(listOf(false), toggles)
    }

    @Test
    fun `learn more says who is asked and what it learns`() {
        assertTrue(RETURN_DISLIKE_INFO_TEXT.contains("returnyoutubedislikeapi.com"))
        assertTrue(RETURN_DISLIKE_INFO_TEXT.contains("video's id and your phone's internet address"))
        assertTrue(RETURN_DISLIKE_INFO_TEXT.contains("never sent"))
        // The like count beside it is YouTube's own (shield.js section 9): nothing more is asked.
        assertTrue(RETURN_DISLIKE_INFO_TEXT.contains("YouTube's own like count"))
        show()
        compose.onNodeWithTag("setting_ryd_switch_learn_more").performClick()
        compose.onNodeWithText(RETURN_DISLIKE_INFO_TEXT).assertExists()
        // Reading it does not switch it on.
        assertTrue(toggles.isEmpty())
    }
}
