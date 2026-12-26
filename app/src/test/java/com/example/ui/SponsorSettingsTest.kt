package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.ShieldPreferencesState
import com.example.engine.SponsorCategories
import com.example.engine.SponsorDiagnostics
import com.example.engine.SponsorMode
import com.example.ui.screens.DiagnosticItem
import com.example.ui.screens.PipStats
import com.example.ui.screens.SPONSOR_PRIVACY_NOTE
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.diagnosticItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings → SponsorBlock (December 2026): the row opens a sheet with the on/off switch, each
 * category's Skip / Button / Off and the privacy note; Diagnostics sums up the last video.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SponsorSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val toggles = mutableListOf<Boolean>()
    private val modes = mutableListOf<Pair<String, SponsorMode>>()

    private fun show(preferences: ShieldPreferencesState = ShieldPreferencesState()) {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.AD_SHIELD,
                    preferences = preferences,
                    blockCounts = BlockCounts(),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {},
                    onToggleAdBlock = {},
                    onToggleSponsorSkip = { toggles += it },
                    onSetSponsorMode = { key, mode -> modes += key to mode },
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
    }

    private fun openSheet() {
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_sponsor_row"))
        compose.onNodeWithTag("setting_sponsor_row").performClick()
        compose.onNodeWithTag("sponsor_sheet").assertExists()
    }

    @Test
    fun `the SponsorBlock row says On and opens the categories`() {
        show()
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_sponsor_row"))
        compose.onNodeWithTag("setting_sponsor_row").assert(hasText("SponsorBlock")).assert(hasText("On"))
        openSheet()
        compose.onNodeWithTag("setting_sponsor_skip_switch").assertIsOn()
        SponsorCategories.ALL.forEach { compose.onNodeWithTag("sponsor_category_${it.key}").assertExists() }
        // The owner's defaults are what the sheet shows.
        compose.onNodeWithTag("sponsor_mode_sponsor_skip").assertIsSelected()
        compose.onNodeWithTag("sponsor_mode_intro_button").assertIsSelected()
        compose.onNodeWithTag("sponsor_mode_music_offtopic_skip").assertIsSelected()
        compose.onNodeWithTag("sponsor_mode_filler_off").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("sponsor_mode_poi_highlight_mark").performScrollTo().assertIsSelected()
        compose.onNodeWithText(SPONSOR_PRIVACY_NOTE).performScrollTo().assertExists()
        compose.onNode(hasText("Learn more") and hasAnyAncestor(hasTestTag("sponsor_sheet"))).performScrollTo().performClick()
        compose.onNodeWithText("About SponsorBlock").assertExists()
    }

    @Test
    fun `a choice and the switch reach the app`() {
        show(ShieldPreferencesState(sponsorChoices = mapOf("intro" to SponsorMode.SKIP)))
        openSheet()
        compose.onNodeWithTag("sponsor_mode_intro_skip").assertIsSelected()
        compose.onNodeWithTag("sponsor_mode_intro_button").assertIsNotSelected()
        compose.onNodeWithTag("sponsor_mode_intro_off").performClick()
        compose.onNodeWithTag("sponsor_mode_filler_button").performScrollTo().performClick()
        // The chosen one again: nothing to change.
        compose.onNodeWithTag("sponsor_mode_sponsor_skip").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("intro" to SponsorMode.OFF, "filler" to SponsorMode.BUTTON), modes)
        compose.onNodeWithTag("setting_sponsor_skip_switch").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(false), toggles)
    }

    @Test
    fun `while SponsorBlock is off the row says Off and the categories cannot be changed`() {
        show(ShieldPreferencesState(sponsorSkipEnabled = false))
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_sponsor_row"))
        compose.onNodeWithTag("setting_sponsor_row").assert(hasText("Off"))
        openSheet()
        compose.onNodeWithTag("sponsor_mode_intro_skip").performClick()
        compose.waitForIdle()
        assertTrue(modes.isEmpty())
    }

    @Test
    fun `Diagnostics shows the last video's parts and skips`() {
        val items = diagnosticItems(
            lastStart = null,
            sponsor = SponsorDiagnostics("kJQP7kiw5Fk", found = 2, categories = "non-music part 2", skipped = 1, undone = 1)
        )
        val line = items.filterIsInstance<DiagnosticItem.Value>().single { it.label == "SponsorBlock" }
        assertEquals("2 parts (non-music part 2) · 1 skipped · 1 undone", line.value)
        assertTrue(diagnosticItems(lastStart = null).none { it is DiagnosticItem.Value && it.label == "SponsorBlock" })
    }
}
