package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.data.BlockedChannel
import com.example.data.ShieldPreferencesState
import com.example.ui.components.FlareSwitch
import com.example.ui.components.SettingRow
import com.example.ui.screens.AI_SHORTS_NEEDS_TAB
import com.example.ui.screens.PipStats
import com.example.ui.screens.SETTINGS_GROUPS
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.settingsStatus
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.SettingsCardDark
import com.example.update.UpdateRule
import com.example.update.UpdateUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Settings as the YouTube app has them (the owner's choice of 26 Dec 2026): a top list of ten
 * pages in three groups that fits on one screen, each with a live status; Back goes page → list →
 * close; the Ask sheet's link and the Downloads gear open their own pages; the page survives the
 * activity being recreated. And the colours ("One coral"): one solid accent, plain icons.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SettingsPagesTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var closed = 0
    private var updates = 0
    private val hideShortsCalls = mutableListOf<Boolean>()

    private val newer = UpdateRule.parse(
        """{"versionCode":42,"builtAt":"2026-12-23T03:21:22Z","notes":"x","size":10,"sha256":"${"ab".repeat(32)}"}"""
    )

    @androidx.compose.runtime.Composable
    private fun Screen(
        preferences: ShieldPreferencesState,
        startPage: SettingsPage?,
        update: UpdateUiState,
        onToggleHideShorts: (Boolean) -> Unit = { hideShortsCalls += it }
    ) {
        SettingsScreen(
            preferences = preferences,
            blockCounts = BlockCounts(ads = 553, requests = 3_012),
            lastStart = null,
            pipStats = PipStats(0, 0, 0),
            recentBlocked = emptyList(),
            onClose = { closed++ },
            onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
            onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
            onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
            onExportBackup = {}, onToggleAutoBackup = {}, onChooseBackupFolder = {}, onBackupNow = {},
            onToggleHideShorts = onToggleHideShorts,
            updateState = update,
            onStartUpdate = { updates++ },
            startPage = startPage
        )
    }

    private fun show(
        preferences: ShieldPreferencesState = ShieldPreferencesState(),
        startPage: SettingsPage? = null,
        update: UpdateUiState = UpdateUiState(installedCode = 40),
        dark: Boolean = true
    ) {
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) { Screen(preferences, startPage, update) }
        }
    }

    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun title(text: String) = compose.onNodeWithTag("settings_title").assertTextEquals(text)

    // Real text sizes (legacy graphics gives every text line about 35 px), so the rows are as
    // high as on a phone.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `the top list has the ten pages in three groups, all on one screen, each with its status`() {
        show(
            ShieldPreferencesState(
                blockedChannels = listOf(BlockedChannel("UCaaaaaaaaaaaaaaaaaaaaaa", "Channel A")),
                wordFilters = listOf("spoiler", "reaction")
            )
        )
        title("Settings")
        assertEquals(SettingsPage.entries.toList(), SETTINGS_GROUPS.flatten())
        assertEquals(listOf(4, 4, 2), SETTINGS_GROUPS.map { it.size })
        val listBottom = compose.onNodeWithTag("settings_list").getUnclippedBoundsInRoot().bottom
        var above = 0.dp
        SettingsPage.entries.forEach { page ->
            val row = compose.onNodeWithTag(page.rowTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            // In order, and nothing below the screen's edge: no scrolling needed.
            assertTrue(page.title, row.top >= above)
            assertTrue(page.title, row.bottom <= listBottom)
            above = row.bottom
            compose.onNodeWithText(page.title).assertExists()
        }
        compose.onNodeWithText("553 ads · 3.0k requests blocked").assertIsDisplayed()
        compose.onNodeWithText("Shorts hidden · 1 channel, 2 words").assertIsDisplayed()
        compose.onNodeWithText("Off · your library on all devices").assertIsDisplayed()
        compose.onNodeWithText("Version 40 · not checked yet").assertIsDisplayed()
        compose.onNodeWithText("Start times and numbers to copy").assertIsDisplayed()
        // No update offered: no line above the list.
        compose.onAllNodesWithTag("settings_update_line").assertCountEquals(0)
    }

    @Test
    fun `the statuses say what is on now`() {
        val p = ShieldPreferencesState()
        val counts = BlockCounts(ads = 12, requests = 340)
        assertEquals("12 ads · 340 requests blocked", settingsStatus(SettingsPage.AD_SHIELD, p, counts))
        assertEquals("Off", settingsStatus(SettingsPage.AD_SHIELD, p.copy(adBlockEnabled = false), counts))
        assertEquals("1.0x · Auto quality", settingsStatus(SettingsPage.PLAYBACK, p, counts))
        assertEquals(
            "1.5x · Auto quality · sleep in 23 min · autoplay off",
            settingsStatus(SettingsPage.PLAYBACK, p.copy(playbackSpeed = 1.5f, autoplayEnabled = false), counts, sleepLabel = "23 min")
        )
        assertEquals("Shorts tab on · no filters", settingsStatus(SettingsPage.SHORTS_FILTERS, p.copy(hideShorts = false), counts))
        assertEquals(
            "Smart downloads 1 GB · lyrics off",
            settingsStatus(SettingsPage.MUSIC_DOWNLOADS, p.copy(smartSizeMb = 1024, syncedLyrics = false), counts)
        )
        assertEquals("Off · questions about a video", settingsStatus(SettingsPage.ASK, p, counts))
        assertEquals("On · add your Gemini key", settingsStatus(SettingsPage.ASK, p.copy(askEnabled = true), counts))
        assertEquals("Theme: Match device · upload alerts off", settingsStatus(SettingsPage.GENERAL, p, counts))
        assertEquals(
            "Importing… 1,000 of 4,000",
            settingsStatus(SettingsPage.BACKUP, p, counts, importStatus = "Importing… 1,000 of 4,000")
        )
        assertEquals(
            "Version 1 · built outside GitHub",
            settingsStatus(SettingsPage.ABOUT, p, counts, updateState = UpdateUiState(installedCode = 1))
        )
    }

    // Real text sizes (legacy graphics gives every text line about 35 px), so the rows are as
    // high as on a phone.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `an update offered shows a slim line above the list, with Update`() {
        show(update = UpdateUiState(installedCode = 40, officialKey = true, latest = newer, lastCheckAt = System.currentTimeMillis()))
        compose.onNodeWithTag("settings_update_line").assertIsDisplayed()
        compose.onNodeWithText("Version 42 is available").assertIsDisplayed()
        compose.onNodeWithText("Version 40 · version 42 is available").assertIsDisplayed()
        compose.onNodeWithTag("settings_update_line_action").performClick()
        assertEquals(1, updates)
        // Above the first group.
        val line = compose.onNodeWithTag("settings_update_line").getUnclippedBoundsInRoot()
        assertTrue(line.bottom <= compose.onNodeWithTag(SettingsPage.AD_SHIELD.rowTag).getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `a row opens its page, and Back goes from the page to the list, then closes`() {
        show()
        compose.onNodeWithTag(SettingsPage.PLAYBACK.rowTag).performClick()
        title("Playback")
        compose.onNodeWithTag("setting_autoplay_switch").assertIsDisplayed()
        compose.onAllNodesWithTag(SettingsPage.PLAYBACK.rowTag).assertCountEquals(0)
        pressBack()
        title("Settings")
        compose.onNodeWithTag(SettingsPage.PLAYBACK.rowTag).assertIsDisplayed()
        assertEquals(0, closed)
        pressBack()
        assertEquals(1, closed)
    }

    @Test
    fun `the back arrow goes to the list from a page and closes from the list`() {
        show()
        compose.onNodeWithTag(SettingsPage.GENERAL.rowTag).performClick()
        title("General")
        compose.onNodeWithTag("setting_theme_system").assertExists()
        compose.onNodeWithTag("setting_upload_alerts").assertExists()
        compose.onNodeWithTag("settings_back_button").performClick()
        title("Settings")
        assertEquals(0, closed)
        compose.onNodeWithTag("settings_back_button").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `a link opens its page, and Back from there goes to the list`() {
        // The Ask sheet's "Open Settings" (openSettings(SettingsPage.ASK)).
        show(startPage = SettingsPage.ASK)
        title("Ask")
        compose.onNodeWithTag("setting_ask_switch").assertIsDisplayed()
        pressBack()
        title("Settings")
        assertEquals(0, closed)
    }

    @Test
    fun `the Downloads gear's page has the three music settings`() {
        show(startPage = SettingsPage.MUSIC_DOWNLOADS)
        title("Music & downloads")
        compose.onNodeWithTag("smart_size_0").assertExists()
        compose.onNodeWithTag("setting_up_next_cache_switch").assertExists()
        compose.onNodeWithTag("setting_synced_lyrics_switch").assertExists()
    }

    @Test
    fun `the page survives the activity being recreated`() {
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MyApplicationTheme(darkTheme = true) { Screen(ShieldPreferencesState(), null, UpdateUiState()) }
        }
        compose.onNodeWithTag(SettingsPage.SHORTS_FILTERS.rowTag).performClick()
        title("Shorts & filters")
        restore.emulateSavedInstanceStateRestore()
        title("Shorts & filters")
        compose.onNodeWithTag("setting_hide_shorts_switch").assertExists()
    }

    @Test
    fun `the AI switch sits under Hide Shorts and is greyed while Shorts are hidden`() {
        var preferences by mutableStateOf(ShieldPreferencesState(hideShorts = true))
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Screen(preferences, SettingsPage.SHORTS_FILTERS, UpdateUiState(), onToggleHideShorts = { on ->
                    hideShortsCalls += on
                    preferences = preferences.copy(hideShorts = on)
                })
            }
        }
        val hide = compose.onNodeWithTag("setting_hide_shorts_switch").assertIsOn().getUnclippedBoundsInRoot()
        val ai = compose.onNodeWithTag("setting_skip_ai_shorts_switch").assertIsNotEnabled().getUnclippedBoundsInRoot()
        assertTrue(hide.bottom <= ai.top)
        compose.onNodeWithText(AI_SHORTS_NEEDS_TAB).assertExists()
        // Its explanation still opens.
        compose.onNodeWithTag("setting_skip_ai_shorts_switch_learn_more").assertIsEnabled()
        compose.onNodeWithTag("setting_hide_shorts_switch").performClick()
        assertEquals(listOf(false), hideShortsCalls)
        compose.onNodeWithTag("setting_skip_ai_shorts_switch").assertIsEnabled()
        compose.onNodeWithText("In the Shorts tab, as YouTube labels them").assertExists()
    }

    @Test
    fun `colour roles - one coral as the accent in both themes, everything else neutral`() {
        lateinit var dark: ColorScheme
        lateinit var light: ColorScheme
        compose.setContent {
            MyApplicationTheme(darkTheme = true) { dark = MaterialTheme.colorScheme }
            MyApplicationTheme(darkTheme = false) { light = MaterialTheme.colorScheme }
        }
        compose.waitForIdle()
        assertEquals(Color(0xFFFF7458), dark.primary)
        assertEquals(Color(0xFF2B0E08), dark.onPrimary)
        assertEquals(Color(0xFFC63E2F), light.primary)
        assertEquals(Color.White, light.onPrimary)
        listOf(dark, light).forEach { s ->
            // Text on the coral (the speed sheet's selected preset, filled buttons) uses onPrimary,
            // which reads at 4.5:1 or more on it in both themes; white on the dark coral did not.
            assertTrue(contrast(s.onPrimary, s.primary) >= 4.5)
            // One accent: tertiary is the coral again, secondary a grey.
            assertEquals(s.primary, s.tertiary)
            assertTrue(abs(s.secondary.red - s.secondary.green) < 0.01f && abs(s.secondary.green - s.secondary.blue) < 0.01f)
            // Material picks text colours by exact colour (AGENTS.md "Theme colours must not collide").
            listOf(s.surfaceContainerLowest, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest)
                .forEach { assertNotEquals(s.surfaceVariant, it) }
        }
        assertNotEquals(dark.surfaceVariant, SettingsCardDark)
        // Pure black and the cream stay.
        assertEquals(Color.Black, dark.background)
        assertEquals(Color(0xFFFCFAF4), light.background)
        assertTrue(contrast(Color.White, dark.primary) < 4.5)
    }

    /** WCAG contrast ratio of two opaque colours. */
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return maxOf(la, lb) / minOf(la, lb)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `row icons are drawn in the text colour, the switch in the coral`() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Column(modifier = Modifier.background(Color.Black)) {
                    Box(modifier = Modifier.width(80.dp).testTag("icon_row")) { SettingRow(title = "", icon = Icons.Default.Shield) }
                    Box(modifier = Modifier.testTag("on_switch")) { FlareSwitch(checked = true, onCheckedChange = null) }
                }
            }
        }
        compose.waitForIdle()
        // The window drawn into a bitmap (captureToImage waits for a hardware frame Robolectric
        // does not draw); then the pixels inside each node's bounds are counted.
        val root = compose.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(bitmap)) }
        fun count(tag: String, target: Color): Int {
            val r = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            var n = 0
            for (x in r.left.toInt() until r.right.toInt()) for (y in r.top.toInt() until r.bottom.toInt()) {
                val c = Color(bitmap.getPixel(x, y))
                if (abs(c.red - target.red) < 0.06f && abs(c.green - target.green) < 0.06f && abs(c.blue - target.blue) < 0.06f) n++
            }
            return n
        }
        val coral = Color(0xFFFF7458)
        assertEquals(0, count("icon_row", coral))
        assertTrue(count("icon_row", Color(0xFFF1F1F1)) > 20)
        assertTrue(count("on_switch", coral) > 100)
    }
}
