package com.example.ui

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import com.example.data.ShieldPreferencesState
import com.example.sync.Guides
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Sync, Ask and Backup & restore each start with a "Step-by-step guide" row (the owner's request,
 * December 2026) that opens that page's guide on GitHub ([Guides]) in the phone's browser: an
 * ACTION_VIEW for the guide's address, as Sync's "Learn more" links open theirs. Other pages have
 * no such row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class GuideRowsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(page: SettingsPage, dark: Boolean) {
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                SettingsScreen(
                    preferences = ShieldPreferencesState(askEnabled = true),
                    blockCounts = BlockCounts(ads = 0, requests = 0),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {}, onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
                    onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
                    onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
                    onExportBackup = {}, onToggleAutoBackup = {}, onChooseBackupFolder = {}, onBackupNow = {},
                    // What MainActivity passes (its openWebPage).
                    onOpenGuide = { Guides.openInBrowser(compose.activity, it) },
                    startPage = page
                )
            }
        }
    }

    /** The guide row heads the page: above the page's first own row ([firstRow]), and opens [url]. */
    private fun checkPage(page: SettingsPage, tag: String, firstRow: String, url: String, dark: Boolean) {
        show(page, dark)
        val row = compose.onNodeWithTag(tag).assertIsDisplayed()
        row.assertHasClickAction()
        val guideBottom = row.getUnclippedBoundsInRoot().bottom
        val firstTop = compose.onNodeWithTag(firstRow).getUnclippedBoundsInRoot().top
        assertTrue("$tag should be above $firstRow", guideBottom <= firstTop)
        compose.onAllNodesWithText("Step-by-step guide").assertCountEquals(1)
        compose.onAllNodesWithText("Opens in your browser").assertCountEquals(1)

        row.performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(url, started.dataString)
        assertTrue(started.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull("only one activity started", shadowOf(compose.activity).nextStartedActivity)
    }

    @Test
    fun `Sync starts with its guide row, which opens docs SYNC md`() {
        checkPage(SettingsPage.SYNC, "settings_guide_sync", "setting_sync_row", Guides.SYNC, dark = true)
        assertTrue(Guides.SYNC.endsWith("/blob/main/docs/SYNC.md"))
    }

    @Test
    fun `Ask starts with its guide row, which opens docs ASK md`() {
        checkPage(SettingsPage.ASK, "settings_guide_ask", "setting_ask_switch", Guides.ASK, dark = false)
        assertTrue(Guides.ASK.endsWith("/blob/main/docs/ASK.md"))
    }

    @Test
    fun `Backup and restore starts with its guide row, which opens docs BACKUP md`() {
        checkPage(SettingsPage.BACKUP, "settings_guide_backup", "backup_export", Guides.BACKUP, dark = true)
        assertTrue(Guides.BACKUP.endsWith("/blob/main/docs/BACKUP.md"))
    }

    @Test
    fun `other pages, such as Playback, have no guide row`() {
        show(SettingsPage.PLAYBACK, dark = false)
        compose.onAllNodesWithText("Step-by-step guide").assertCountEquals(0)
    }
}
