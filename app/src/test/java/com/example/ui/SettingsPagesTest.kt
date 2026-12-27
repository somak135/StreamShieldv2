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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.data.BlockedChannel
import com.example.data.ShieldPreferencesState
import com.example.ui.components.FlareSwitch
import com.example.ui.components.RowLink
import com.example.ui.components.SettingRow
import com.example.ui.components.SettingValueRow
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
 * activity being recreated. And the colours (monochrome): no accent colour, plain icons, neutral
 * switches, grey values and underlined links.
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
    fun `colour roles - monochrome, the text colour where the accent was, every colour neutral`() {
        lateinit var dark: ColorScheme
        lateinit var light: ColorScheme
        compose.setContent {
            MyApplicationTheme(darkTheme = true) { dark = MaterialTheme.colorScheme }
            MyApplicationTheme(darkTheme = false) { light = MaterialTheme.colorScheme }
        }
        compose.waitForIdle()
        // The owner's choice of 26 Dec 2026: no accent colour. Primary is the text colour with the
        // background colour on it.
        assertEquals(Color(0xFFF1F1F1), dark.primary)
        assertEquals(Color(0xFF0F0F0F), dark.onPrimary)
        assertEquals(Color(0xFF0F0F0F), light.primary)
        assertEquals(Color(0xFFFCFAF4), light.onPrimary)
        listOf(dark, light).forEach { s ->
            // Text on a primary fill (the speed sheet's selected preset, filled buttons, Recap's Share).
            assertTrue(contrast(s.onPrimary, s.primary) >= 15.0)
            assertEquals(s.primary, s.tertiary)
            assertEquals(s.onPrimary, s.onTertiary)
            // No colour anywhere in the scheme but the error colour: every role a grey (the cream
            // and its greys are a little warm, under 4 % apart).
            val roles = listOf(
                s.primary, s.onPrimary, s.primaryContainer, s.onPrimaryContainer, s.inversePrimary,
                s.secondary, s.onSecondary, s.secondaryContainer, s.onSecondaryContainer,
                s.tertiary, s.onTertiary, s.tertiaryContainer, s.onTertiaryContainer,
                s.background, s.onBackground, s.surface, s.onSurface, s.surfaceVariant, s.onSurfaceVariant,
                s.surfaceTint, s.inverseSurface, s.inverseOnSurface, s.outline, s.outlineVariant,
                s.surfaceBright, s.surfaceDim, s.surfaceContainerLowest, s.surfaceContainerLow,
                s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest
            )
            roles.forEach { c ->
                val spread = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
                assertTrue("not neutral: $c", spread < 0.04f)
            }
            // Material picks text colours by exact colour (AGENTS.md "Theme colours must not
            // collide"): surfaceVariant differs from every container, and primary from every
            // colour something is drawn on.
            listOf(s.surfaceContainerLowest, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest)
                .forEach { assertNotEquals(s.surfaceVariant, it) }
            listOf(
                s.background, s.surface, s.surfaceVariant, s.surfaceBright, s.surfaceDim, s.surfaceContainerLowest,
                s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest,
                s.primaryContainer, s.secondaryContainer, s.tertiaryContainer, s.inverseSurface, s.secondary
            ).forEach { assertNotEquals(s.primary, it) }
            // Text on the inverted banner reads.
            assertTrue(contrast(s.inverseOnSurface, s.inverseSurface) >= 7.0)
        }
        assertNotEquals(dark.surfaceVariant, SettingsCardDark)
        assertNotEquals(dark.primary, SettingsCardDark)
        // Pure black and the cream stay; error keeps its red.
        assertEquals(Color.Black, dark.background)
        assertEquals(Color(0xFFFCFAF4), light.background)
        assertEquals(Color(0xFFEF4444), dark.error)
    }

    /** WCAG contrast ratio of two opaque colours. */
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return maxOf(la, lb) / minOf(la, lb)
    }

    /** The window drawn into a bitmap (captureToImage waits for a hardware frame Robolectric does not draw). */
    private fun drawWindow(): android.graphics.Bitmap {
        val root = compose.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(bitmap)) }
        return bitmap
    }

    private fun near(a: Color, b: Color, tolerance: Float = 0.03f) =
        abs(a.red - b.red) < tolerance && abs(a.green - b.green) < tolerance && abs(a.blue - b.blue) < tolerance

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `row icons are drawn in the text colour, no coral anywhere`() {
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                Column(modifier = Modifier.background(Color.Black)) {
                    Box(modifier = Modifier.width(80.dp).testTag("icon_row")) { SettingRow(title = "", icon = Icons.Default.Shield) }
                    Box(modifier = Modifier.testTag("on_switch")) { FlareSwitch(checked = true, onCheckedChange = null) }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = drawWindow()
        fun count(tag: String, target: Color): Int {
            val r = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            var n = 0
            for (x in r.left.toInt() until r.right.toInt()) for (y in r.top.toInt() until r.bottom.toInt()) {
                if (near(Color(bitmap.getPixel(x, y)), target, 0.06f)) n++
            }
            return n
        }
        // Neither the old coral nor any other saturated colour.
        fun coloured(tag: String): Int {
            val r = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            var n = 0
            for (x in r.left.toInt() until r.right.toInt()) for (y in r.top.toInt() until r.bottom.toInt()) {
                val c = Color(bitmap.getPixel(x, y))
                if (maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) > 0.1f) n++
            }
            return n
        }
        assertEquals(0, count("icon_row", Color(0xFFFF7458)))
        assertTrue(count("icon_row", Color(0xFFF1F1F1)) > 20)
        assertEquals(0, coloured("icon_row"))
        assertEquals(0, coloured("on_switch"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a switch that is on is the neutral track with the contrasting knob in both themes`() {
        compose.setContent {
            Column {
                MyApplicationTheme(darkTheme = true) {
                    Column(modifier = Modifier.background(Color.Black)) {
                        Box(modifier = Modifier.testTag("dark_on")) { FlareSwitch(checked = true, onCheckedChange = null) }
                        Box(modifier = Modifier.testTag("dark_off")) { FlareSwitch(checked = false, onCheckedChange = null) }
                    }
                }
                MyApplicationTheme(darkTheme = false) {
                    Column(modifier = Modifier.background(Color(0xFFFCFAF4))) {
                        Box(modifier = Modifier.testTag("light_on")) { FlareSwitch(checked = true, onCheckedChange = null) }
                        Box(modifier = Modifier.testTag("light_off")) { FlareSwitch(checked = false, onCheckedChange = null) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = drawWindow()
        val density = compose.activity.resources.displayMetrics.density
        // The 52 x 32 dp track is centred in the switch's box; the knob of a switch that is on sits
        // 36 dp from the track's left (12 dp radius), so 8 dp from its left is track only.
        fun sample(tag: String, dpFromTrackLeft: Float): Color {
            val r = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            val trackLeft = r.left + (r.width - 52 * density) / 2f
            return Color(bitmap.getPixel((trackLeft + dpFromTrackLeft * density).toInt(), r.center.y.toInt()))
        }
        // Dark: a near-white track (#F1F1F1) with a black knob.
        assertTrue(sample("dark_on", 8f).toString(), near(sample("dark_on", 8f), Color(0xFFF1F1F1)))
        assertTrue(sample("dark_on", 36f).toString(), near(sample("dark_on", 36f), Color(0xFF0F0F0F)))
        // Light: a near-black track (#0F0F0F) with a cream knob.
        assertTrue(sample("light_on", 8f).toString(), near(sample("light_on", 8f), Color(0xFF0F0F0F)))
        assertTrue(sample("light_on", 36f).toString(), near(sample("light_on", 36f), Color(0xFFFCFAF4)))
        // Off as before: the off track, and a small knob in the outline colour at 16 dp.
        assertTrue(near(sample("dark_off", 36f), Color(0xFF1F1F1F)))
        assertTrue(near(sample("dark_off", 16f), Color(0xFF757575)))
        assertTrue(near(sample("light_off", 36f), Color(0xFFEFEEE8)))
        assertTrue(near(sample("light_off", 16f), Color(0xFF7A7873)))
    }

    /** The style a text node was laid out with (its colour, weight and decoration). */
    private fun textStyleOf(node: androidx.compose.ui.test.SemanticsNodeInteraction): androidx.compose.ui.text.TextStyle {
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.first().layoutInput.style
    }

    @Test
    fun `values at a row's end are the secondary grey, links the text colour underlined`() {
        lateinit var dark: ColorScheme
        lateinit var light: ColorScheme
        compose.setContent {
            Column {
                MyApplicationTheme(darkTheme = true) {
                    dark = MaterialTheme.colorScheme
                    SettingValueRow(title = "Sleep timer", subtitle = null, icon = null, value = "45 min", onClick = {}, testTag = "dark_row")
                    RowLink(text = "Learn more", onClick = {}, modifier = Modifier.testTag("dark_link"))
                }
                MyApplicationTheme(darkTheme = false) {
                    light = MaterialTheme.colorScheme
                    SettingValueRow(title = "Speed", subtitle = null, icon = null, value = "1.5x", onClick = {}, testTag = "light_row")
                    RowLink(text = "Paste a code", onClick = {}, modifier = Modifier.testTag("light_link"))
                }
            }
        }
        compose.waitForIdle()
        listOf("dark" to dark, "light" to light).forEach { (name, scheme) ->
            val value = textStyleOf(compose.onNodeWithTag("${name}_row_value", useUnmergedTree = true))
            assertEquals(scheme.onSurfaceVariant, value.color)
            assertEquals(FontWeight.Normal, value.fontWeight)
            val link = textStyleOf(compose.onNodeWithTag("${name}_link"))
            assertEquals(scheme.onSurface, link.color)
            assertEquals(FontWeight.Medium, link.fontWeight)
            assertEquals(TextDecoration.Underline, link.textDecoration)
        }
        assertEquals(Color(0xFFAAAAAA), dark.onSurfaceVariant)
        assertEquals(Color(0xFF606060), light.onSurfaceVariant)
    }

    /** No coral (or its tints) left in the app's code, resources or page script. */
    @Test
    fun `no coral left in the sources`() {
        val main = listOf(java.io.File("src/main"), java.io.File("app/src/main")).firstOrNull { it.isDirectory }
            ?: error("the sources are not where the test runs")
        val coral = Regex("(?i)ff7458|c63e2f|2b0e08|3d1a14|ffdad2|3e0a02|Coral(Dark|Light)")
        val hits = main.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "xml", "js") && "postbox" !in it.path }
            .filter { coral.containsMatchIn(it.readText()) }
            .map { it.path }
            .toList()
        assertEquals(emptyList<String>(), hits)
    }
}
