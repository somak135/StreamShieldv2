package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UploadAlertStatus
import com.example.data.UserPreferencesRepository
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.UPLOAD_ALERTS_BLOCKED_TEXT
import com.example.ui.screens.UPLOAD_ALERTS_INFO_TEXT
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Settings → Subscriptions → New upload alerts: off by default, a switch row that toggles from
 * the whole row, honest about blocked notifications, and the permission flow's decisions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class UploadAlertsSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val toggles = ArrayList<Boolean>()
    private var openedSettings = 0
    private var dismissed = 0

    private fun show(preferences: ShieldPreferencesState = ShieldPreferencesState(), ui: UploadAlertsUi = UploadAlertsUi()) {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.GENERAL,
                    preferences = preferences,
                    blockCounts = BlockCounts(ads = 0, requests = 0),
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
                    onImport = {},
                    uploadAlerts = ui,
                    onToggleUploadAlerts = { toggles += it },
                    onOpenNotificationSettings = { openedSettings++ },
                    onDismissUploadAlertsDialog = { dismissed++ }
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_upload_alerts"))
    }

    @Test
    fun `off by default, and the whole row toggles it`() {
        assertFalse(ShieldPreferencesState().uploadAlertsEnabled)
        show(ui = UploadAlertsUi(hasStarred = true))
        compose.onNodeWithTag("setting_upload_alerts")
            .assertIsOff()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        compose.onNodeWithText("New upload alerts", useUnmergedTree = true).performClick()
        // Off, the row says what alerts do, not that checks run (the tester's note, 25 Dec 2026).
        compose.onNodeWithText(UploadAlertsUi.NORMAL, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(UploadAlertsUi.OFF, useUnmergedTree = true).performClick()
        assertEquals(listOf(true, true), toggles)
    }

    @Test
    fun `on while notifications are allowed, off from the row`() {
        show(ShieldPreferencesState(uploadAlertsEnabled = true), UploadAlertsUi(hasStarred = true))
        compose.onNodeWithText(UploadAlertsUi.NORMAL).assertExists()
        compose.onNodeWithTag("setting_upload_alerts").assertIsOn().performClick()
        assertEquals(listOf(false), toggles)
    }

    @Test
    fun `without starred channels the row says where to star them`() {
        show(ui = UploadAlertsUi(hasStarred = false))
        compose.onNodeWithText(UploadAlertsUi.NO_STARS).assertExists()
    }

    @Test
    fun `blocked in Android settings, the switch shows off and links to Android's settings without toggling`() {
        show(ShieldPreferencesState(uploadAlertsEnabled = true), UploadAlertsUi(notificationsAllowed = false, hasStarred = true))
        compose.onNodeWithTag("setting_upload_alerts").assertIsOff()
        compose.onNodeWithText(UploadAlertsUi.BLOCKED).assertExists()
        compose.onNodeWithTag("setting_upload_alerts_link").performClick()
        assertEquals(1, openedSettings)
        assertTrue(toggles.isEmpty())
        // Tapping the row turns them on again (the activity then asks or sends to the settings).
        compose.onNodeWithTag("setting_upload_alerts").performClick()
        assertEquals(listOf(true), toggles)
    }

    @Test
    fun `alerts off with notifications blocked show no blocked note, the usual description`() {
        show(ui = UploadAlertsUi(notificationsAllowed = false, hasStarred = true))
        compose.onNodeWithText(UploadAlertsUi.OFF).assertExists()
        compose.onNodeWithTag("setting_upload_alerts_link").assertDoesNotExist()
    }

    @Test
    fun `the dialog sends to Android's settings when alerts cannot be turned on`() {
        show(ui = UploadAlertsUi(notificationsAllowed = false, hasStarred = true, blockedDialog = true))
        compose.onNodeWithText(UPLOAD_ALERTS_BLOCKED_TEXT).assertExists()
        compose.onNodeWithTag("upload_alerts_open_settings").performClick()
        assertEquals(1, openedSettings)
        compose.onNodeWithText("Not now").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `Learn more explains the alerts without toggling them`() {
        show(ui = UploadAlertsUi(hasStarred = true))
        compose.onNodeWithTag("setting_upload_alerts_learn_more").performClick()
        compose.onNodeWithText(UPLOAD_ALERTS_INFO_TEXT).assertExists()
        assertTrue(toggles.isEmpty())
        assertTrue(UPLOAD_ALERTS_INFO_TEXT.contains("about 6 KB per starred channel"))
        // Checks run on Wi-Fi only (owner, 25 Dec 2026), and so do their data numbers.
        assertTrue(UPLOAD_ALERTS_INFO_TEXT.contains("Checks use Wi-Fi only, never mobile data"))
        assertTrue(UPLOAD_ALERTS_INFO_TEXT.contains("5 MB of Wi-Fi a month"))
        assertEquals("Starred channels, checked about every hour on Wi-Fi", UploadAlertsUi.NORMAL)
    }

    @Test
    fun `Diagnostics lines for subscriptions and the last check`() {
        val now = System.currentTimeMillis()
        val ui = UploadAlertsUi(hasStarred = true, channels = 12, stale = 2, gone = 1, status = UploadAlertStatus(now - 5 * 60_000L, 3, 1, 0))
        assertEquals(
            listOf("Channels" to "12 · 2 not refreshed · 1 gone", "Upload alerts" to "last check 5 minutes ago: 3 channels, 1 sent, 0 failed"),
            ui.diagnostics(enabled = true, now = now)
        )
        assertEquals("off", ui.diagnostics(enabled = false, now = now).last().second)
        assertEquals("on, blocked in Android settings", ui.copy(notificationsAllowed = false).diagnostics(true, now).last().second)
        assertEquals("on, not checked yet", ui.copy(status = UploadAlertStatus()).diagnostics(true, now).last().second)
        // No subscriptions and alerts off: no lines.
        assertEquals(emptyList<Pair<String, String>>(), UploadAlertsUi().diagnostics(false, now))
        assertEquals(listOf("Upload alerts" to "on, no starred channels"), UploadAlertsUi().diagnostics(true, now))
    }

    @Test
    fun `a backup never turns alerts on`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext())
        repo.restoreFromBackup(org.json.JSONObject().put("uploadAlertsEnabled", true).put("starredChannels", org.json.JSONArray(listOf("UCaaaaaaaaaaaaaaaaaaaaaa"))))
        val prefs = repo.preferencesFlow.first()
        assertFalse(prefs.uploadAlertsEnabled)
        assertEquals(setOf("UCaaaaaaaaaaaaaaaaaaaaaa"), prefs.starredChannels)
        repo.setUploadAlerts(true)
        assertFalse(repo.toBackupJson(repo.preferencesFlow.first()).has("uploadAlertsEnabled"))
        repo.setUploadAlerts(false)
    }

    /**
     * Android's own Auto Backup and device transfer copy the settings file (DataStore) but never
     * noBackupFilesDir. Alerts on store this installation's id, so the copied value on a new
     * phone (or after a reinstall) reads as off until the switch is turned on there.
     */
    @Test
    fun `settings Android restores from a backup or another phone leave alerts off`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = UserPreferencesRepository(context)
        repo.setUploadAlerts(true)
        assertTrue(repo.preferencesFlow.first().uploadAlertsEnabled)
        val idFile = java.io.File(context.noBackupFilesDir, com.example.data.InstallId.FILE)
        assertTrue(idFile.exists())

        // The new phone: the same settings file, an empty noBackupFilesDir.
        assertTrue(idFile.delete())
        val restored = UserPreferencesRepository(context)
        assertFalse(restored.preferencesFlow.first().uploadAlertsEnabled)
        // ... until the switch is turned on there; off removes the value.
        restored.setUploadAlerts(true)
        assertTrue(restored.preferencesFlow.first().uploadAlertsEnabled)
        assertTrue(UserPreferencesRepository(context).preferencesFlow.first().uploadAlertsEnabled)
        restored.setUploadAlerts(false)
        assertFalse(restored.preferencesFlow.first().uploadAlertsEnabled)
        restored.setUploadAlerts(true)
        assertTrue(restored.preferencesFlow.first().uploadAlertsEnabled)
        restored.setUploadAlerts(false)
    }

    @Test
    fun `turning alerts on asks Android only when the permission is missing`() {
        assertEquals(UploadAlertPermission.Start.ENABLE, UploadAlertPermission.start(34, allowed = true, permissionGranted = true))
        assertEquals(UploadAlertPermission.Start.ASK, UploadAlertPermission.start(33, allowed = false, permissionGranted = false))
        // Permission given but notifications turned off in Android, or Android 12 and older.
        assertEquals(UploadAlertPermission.Start.OPEN_SETTINGS, UploadAlertPermission.start(34, allowed = false, permissionGranted = true))
        assertEquals(UploadAlertPermission.Start.OPEN_SETTINGS, UploadAlertPermission.start(31, allowed = false, permissionGranted = true))
        assertEquals(UploadAlertPermission.Start.ENABLE, UploadAlertPermission.start(31, allowed = true, permissionGranted = true))
    }

    @Test
    fun `after Android's question alerts stay off unless allowed, and a refusal for good leads to the settings`() {
        assertEquals(UploadAlertPermission.After.ENABLE, UploadAlertPermission.afterAsk(granted = true, allowedNow = true, canAskAgain = false))
        assertEquals(UploadAlertPermission.After.REFUSED, UploadAlertPermission.afterAsk(granted = false, allowedNow = false, canAskAgain = true))
        assertEquals(UploadAlertPermission.After.OPEN_SETTINGS, UploadAlertPermission.afterAsk(granted = false, allowedNow = false, canAskAgain = false))
        assertEquals(UploadAlertPermission.After.OPEN_SETTINGS, UploadAlertPermission.afterAsk(granted = true, allowedNow = false, canAskAgain = false))
    }
}
