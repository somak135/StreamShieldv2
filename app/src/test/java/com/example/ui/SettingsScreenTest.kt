package com.example.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AskUiState
import com.example.ai.GeminiClient
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import com.example.data.VideoQuality
import com.example.diagnostics.AppExit
import com.example.diagnostics.CrashReport
import com.example.diagnostics.CrashReports
import com.example.diagnostics.CrashState
import com.example.offline.UpNextCache
import com.example.recommend.DislikeCounts
import com.example.recommend.RecStats
import com.example.ui.components.AskSheet
import com.example.ui.screens.IMPORT_ROW_TEXT
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.recStatsLines
import com.example.ui.screens.upNextInfoText
import com.example.ui.screens.backgroundSongsInfoText
import com.example.ui.screens.volumeLevellingInfoText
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
import org.robolectric.annotation.GraphicsMode

/**
 * Settings after the owner's alignment and wording pass (December 2026): rows that toggle from
 * their text, "Learn more" behind long explanations, Diagnostics last in the top list and on its
 * own page (with Copy), the start-time note off by default, and the Ask page called "Ask" wherever
 * the app points to it. Each test opens the page it needs ([SettingsPage]); the top list, Back and
 * the links are in SettingsPagesTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SettingsScreenTest {

    // Draws in the empty activity of the debug-only ui-test-manifest (unit tests run for debug only).
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<Pair<String, Boolean>>()
    private var askLanguage: String? = null
    private val qualityCalls = mutableListOf<Pair<Boolean, VideoQuality>>()
    private var context: Context? = null
    /** The Diagnostics quality line shown ([show]); a test changes it to recompose the page. */
    private var quality: androidx.compose.runtime.MutableState<String?>? = null

    private fun show(
        preferences: ShieldPreferencesState = ShieldPreferencesState(),
        crashState: CrashState = CrashState(),
        qualityLine: String? = null,
        importStatus: String? = null,
        page: SettingsPage? = null
    ) {
        compose.setContent {
            context = LocalContext.current
            val shownQuality = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(qualityLine) }
            quality = shownQuality
            MaterialTheme {
                SettingsScreen(
                    preferences = preferences,
                    blockCounts = BlockCounts(ads = 12, requests = 340),
                    lastStart = StartDiagnostics(
                        title = "A video",
                        loadMs = 900,
                        startMs = 1300,
                        adMs = 0,
                        adsPruned = 2,
                        adBlockEnabled = true
                    ),
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = listOf("https://ads.example.com/pagead"),
                    onClose = {},
                    onToggleAdBlock = { calls += "adblock" to it },
                    onToggleSponsorSkip = {},
                    onToggleBackgroundPlay = {},
                    onToggleAutoPip = {},
                    onOpenSpeedSheet = {},
                    onSetThemeMode = {},
                    onResetCounts = {},
                    onToggleAutoplay = {},
                    onToggleShowStartTime = { calls += "startTime" to it },
                    askTrace = listOf("12:00 Summarize · captions · 3.4 s"),
                    onSetSmartSize = {},
                    onRefreshSmart = {},
                    onToggleUpNextCache = { calls += "upNext" to it },
                    onToggleBackgroundSavedSongs = { calls += "bgSongs" to it },
                    onToggleVolumeLevelling = { calls += "levelling" to it },
                    onExportBackup = {},
                    onToggleAutoBackup = {},
                    onChooseBackupFolder = {},
                    onBackupNow = {},
                    onImport = { calls += "import" to true },
                    importStatus = importStatus,
                    onExportNewPipe = { calls += "exportNewPipe" to true },
                    onSetAskLanguage = { askLanguage = it },
                    qualityLine = shownQuality.value,
                    onSetVideoQuality = { wifi, q -> qualityCalls += wifi to q },
                    hiddenChannels = 2,
                    recStats = RecStats(shown = 116, opened = 1, dislikes = DislikeCounts(3, 1)) to RecStats(shown = 40, opened = 2),
                    crashState = crashState,
                    startPage = page
                )
            }
        }
    }

    private fun scrollTo(tag: String) {
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag(tag))
    }

    /**
     * What Diagnostics' Copy put on the clipboard. The header's package manager calls go off the
     * main thread when they were not made at start yet, so the text can arrive a moment later.
     */
    private fun copiedDiagnostics(): String {
        val clipboard = context!!.getSystemService(ClipboardManager::class.java)
        fun current() = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        compose.waitUntil(timeoutMillis = 5_000) { current()?.startsWith("FTATube ") == true }
        return current()!!
    }

    @Test
    fun `Import and the NewPipe export sit in Backup and restore`() {
        show(page = SettingsPage.BACKUP)
        scrollTo("setting_import_row")
        // One Import, for the app's own backups and other apps' files alike.
        compose.onNodeWithText(IMPORT_ROW_TEXT).assertIsDisplayed()
        compose.onAllNodesWithTag("backup_import").assertCountEquals(0)
        compose.onNodeWithTag("backup_export").assertExists()
        compose.onNodeWithTag("setting_import_row").performClick()
        scrollTo("setting_export_newpipe_row")
        compose.onNodeWithText("Export subscriptions for NewPipe").assertIsDisplayed()
        compose.onNodeWithTag("setting_export_newpipe_row").performClick()
        assertEquals(listOf("import" to true, "exportNewPipe" to true), calls)
        compose.onNodeWithText("Import YouTube history").assertDoesNotExist()
    }

    @Test
    fun `a running import shows its progress and cannot be started twice`() {
        show(importStatus = "Importing… 1,000 of 4,000", page = SettingsPage.BACKUP)
        scrollTo("setting_import_row")
        compose.onNodeWithText("Importing… 1,000 of 4,000").assertIsDisplayed()
        compose.onNodeWithTag("setting_import_row").assertIsNotEnabled()
        assertTrue(calls.isEmpty())
    }

    // Real text sizes (legacy graphics gives every text line about 35 px), so the rows are as
    // high as on a phone.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `Diagnostics is the top list's last row and opens its own page, Copy first`() {
        show()
        // Last of the top list, and on screen without scrolling (the list fits one screen).
        compose.onNodeWithTag("settings_diagnostics_row").assertIsDisplayed()
        val rows = SettingsPage.entries.map { compose.onNodeWithTag(it.rowTag).getUnclippedBoundsInRoot() }
        assertTrue(rows.dropLast(1).all { it.bottom <= rows.last().top })
        compose.onNodeWithTag("setting_show_start_time_switch").assertDoesNotExist()
        compose.onNodeWithTag("diagnostics_copy").assertDoesNotExist()
        compose.onAllNodesWithText("Last video start").assertCountEquals(0)

        compose.onNodeWithTag("settings_diagnostics_row").performClick()
        compose.onNodeWithTag("settings_title").assertTextEquals("Diagnostics")
        // Copy at the top, then the switch, then the numbers.
        val copy = compose.onNodeWithTag("diagnostics_copy").assertIsDisplayed().getUnclippedBoundsInRoot()
        val sw = compose.onNodeWithTag("setting_show_start_time_switch").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(copy.bottom <= sw.top)
        compose.onNodeWithText("Last video start").assertExists()
        compose.onNodeWithText("Ask: last answers").assertExists()
        compose.onNodeWithText("Recently blocked").assertExists()
        compose.onNodeWithText("Dislikes at the last update: 3 channels lowered", substring = true).assertExists()

        compose.onNodeWithTag("settings_back_button").performClick()
        compose.onNodeWithTag("setting_show_start_time_switch").assertDoesNotExist()
        compose.onNodeWithTag("settings_diagnostics_row").assertIsDisplayed()
    }

    // Real text sizes (legacy graphics gives every text line about 35 px), so the rows are as
    // high as on a phone.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `recommendation numbers in Diagnostics, hidden channels in Shorts and filters`() {
        show()
        // No Recommendations card (nothing to set there); its hidden-channels row is in Shorts & filters.
        compose.onNodeWithTag("settings_page_shorts_filters").performClick()
        scrollTo("show_hidden_channels")
        compose.onNodeWithText("Hidden from recommendations").assertExists()
        compose.onAllNodesWithText("picked on this phone", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Recommendations").assertCountEquals(0)
        compose.onAllNodesWithText("Last 7 days", substring = true).assertCountEquals(0)
        compose.onNodeWithTag("settings_back_button").performClick()
        compose.onNodeWithTag("settings_diagnostics_row").performClick()
        compose.onNodeWithText("Recommendations: Home").assertExists()
        compose.onNodeWithText("Last 7 days: 116 shown · 1 opened · 0 mostly watched.").assertExists()
    }

    @Test
    fun `a switch row toggles from its title and its description`() {
        show(page = SettingsPage.AD_SHIELD)
        compose.onNodeWithTag("setting_adblock_switch")
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        compose.onNodeWithText("Block ads & trackers", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Stops video ads, ad slots and trackers", useUnmergedTree = true).performClick()
        assertEquals(listOf("adblock" to false, "adblock" to false), calls)
    }

    @Test
    fun `Learn more explains the up-next cache from its own limits, without toggling it`() {
        show(page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_up_next_cache_switch")
        compose.onNodeWithText("Saves the next ${UpNextCache.WINDOW} songs", substring = true).assertExists()
        // The music data saver (27 Dec 2026): 3 ahead on mobile data, said in the row (before the
        // dialog repeats it).
        compose.onNodeWithText("(${com.example.offline.UpNextRule.MOBILE_AHEAD} on mobile data)", substring = true).assertExists()
        // By its tag: other rows' "Learn more" can be on screen too.
        compose.onNodeWithTag("setting_up_next_cache_switch_learn_more").performClick()
        assertTrue(calls.none { it.first == "upNext" })
        val text = upNextInfoText()
        assertTrue(text.contains("next ${UpNextCache.WINDOW} songs"))
        // ... and saving starts only after 30 s of a song.
        assertTrue(text.contains("${com.example.offline.UpNextRule.MOBILE_AHEAD} on mobile data"))
        assertTrue(text.contains("30 seconds"))
        assertFalse(text.contains("also on mobile data"))
        assertTrue(text.contains("${UpNextCache.CAP_BYTES / (1024 * 1024)} MB"))
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText(text).assertDoesNotExist()
    }

    @Test
    fun `background saved songs sit under Keep next songs ready, off by default, greyed while the cache is off`() {
        assertFalse(ShieldPreferencesState().backgroundSavedSongs)
        show(page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_background_saved_songs_switch")
        compose.onNodeWithTag("setting_background_saved_songs_switch").assertIsOff().performClick()
        assertEquals(listOf("bgSongs" to true), calls)
        val upNextTop = compose.onNodeWithTag("setting_up_next_cache_switch").getUnclippedBoundsInRoot().top
        val rowTop = compose.onNodeWithTag("setting_background_saved_songs_switch").getUnclippedBoundsInRoot().top
        assertTrue(rowTop > upNextTop)
        compose.onNodeWithTag("setting_background_saved_songs_switch_learn_more").performClick()
        compose.onNodeWithText(backgroundSongsInfoText()).assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()
    }

    @Test
    fun `volume levelling is on by default, under background songs, with Learn more`() {
        assertTrue(ShieldPreferencesState().volumeLevelling)
        show(page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_volume_levelling_switch")
        compose.onNodeWithTag("setting_volume_levelling_switch").assertIsOn().performClick()
        assertEquals(listOf("levelling" to false), calls)
        val above = compose.onNodeWithTag("setting_background_saved_songs_switch").getUnclippedBoundsInRoot().top
        val rowTop = compose.onNodeWithTag("setting_volume_levelling_switch").getUnclippedBoundsInRoot().top
        assertTrue(rowTop > above)
        compose.onNodeWithTag("setting_volume_levelling_switch_learn_more").performClick()
        assertTrue(calls.size == 1)
        val text = volumeLevellingInfoText()
        assertTrue(text.contains("downloaded songs"))
        assertTrue(text.contains("Videos are not changed"))
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText(text).assertDoesNotExist()
    }

    @Test
    fun `volume levelling shows off when turned off`() {
        show(preferences = ShieldPreferencesState(volumeLevelling = false), page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_volume_levelling_switch")
        compose.onNodeWithTag("setting_volume_levelling_switch").assertIsOff().performClick()
        assertEquals(listOf("levelling" to true), calls)
    }

    @Test
    fun `background saved songs cannot be turned on while Keep next songs ready is off`() {
        show(preferences = ShieldPreferencesState(upNextCacheEnabled = false, backgroundSavedSongs = true), page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_background_saved_songs_switch")
        compose.onNodeWithTag("setting_background_saved_songs_switch").assertIsOff().assertIsNotEnabled()
    }

    @Test
    fun `downloads always ask, with no quality or folder rows, and remembered qualities in an older backup are ignored`() = runBlocking {
        show(page = SettingsPage.MUSIC_DOWNLOADS)
        scrollTo("setting_up_next_cache_switch")
        // The only "Playback quality" row is Playback's (what videos play in, not downloads).
        val qualityRows = compose.onAllNodesWithText("Playback quality").fetchSemanticsNodes()
        assertTrue(qualityRows.all { it.config.getOrNull(SemanticsProperties.TestTag) == "setting_video_quality_row" })
        compose.onNodeWithText("Song quality").assertDoesNotExist()
        compose.onNodeWithText("Download folders").assertDoesNotExist()
        // A backup made before 24 Dec 2026 can carry remembered qualities: restoring it neither
        // fails nor brings them back (every download asks).
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext())
        repo.restoreFromBackup(org.json.JSONObject().put("downloadVideoQuality", 720).put("downloadMusicQuality", 0))
        repo.dropRemovedSettings()
        val exported = repo.toBackupJson(repo.preferencesFlow.first())
        assertFalse(exported.has("downloadVideoQuality"))
        assertFalse(exported.has("downloadMusicQuality"))
    }

    @Test
    fun `Show start time is off by default, for new and existing users`() = runBlocking {
        assertFalse(ShieldPreferencesState().showStartTime)
        // Never touched (nothing stored): the new default.
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext())
        assertFalse(repo.preferencesFlow.first().showStartTime)

        show(page = SettingsPage.DIAGNOSTICS)
        compose.onNodeWithTag("setting_show_start_time_switch").assertIsDisplayed().assertIsOff().performClick()
        assertEquals(listOf("startTime" to true), calls)
    }

    @Test
    fun `Copy puts every Diagnostics line on the clipboard as plain text`() {
        show(page = SettingsPage.DIAGNOSTICS)
        compose.onNodeWithTag("diagnostics_copy").assertIsDisplayed().performClick()
        val text = copiedDiagnostics()
        listOf(
            "Last video start",
            "A video",
            "Video data: 0.9 s",
            "Playing: 1.3 s",
            "Ads removed: 2",
            "Recommendations: Home",
            "Last 7 days: 116 shown",
            "Recommendations: Music (Quick picks)",
            "Ask: last answers\n12:00 Summarize · captions · 3.4 s",
            "Recently blocked\nhttps://ads.example.com/pagead"
        ).forEach { assertTrue("missing: $it", text.contains(it)) }
    }

    @Test
    fun `Copy heads the numbers with the build, phone, WebView, installer, key and settings, never the post box`() {
        show(ShieldPreferencesState(syncServerUrl = "https://ss-1a2b3c4d.workers.dev", sponsorSkipEnabled = false), page = SettingsPage.DIAGNOSTICS)
        compose.onNodeWithTag("diagnostics_copy").performClick()
        val text = copiedDiagnostics()
        val header = text.substringBefore("\nLast video start")
        listOf(
            "FTATube ${com.example.BuildConfig.VERSION_NAME} (${com.example.BuildConfig.VERSION_CODE}), commit ${com.example.BuildConfig.GIT_COMMIT}",
            "\nPhone: ",
            "(API 35)",
            "\nWebView: ",
            "\nInstalled by: ",
            "\nSigned with FTATube's key: ",
            "\nUpdates: releases",
            "\nSettings: ad blocking on · SponsorBlock off · dislike counts off · background play on · auto PiP on · autoplay on · speed 1.0x kept · quality Wi-Fi auto, mobile data auto · theme match device · sync off",
            "\nCopied: "
        ).forEach { assertTrue("missing: $it\n$header", header.contains(it)) }
        assertFalse(text.contains("workers.dev"))
    }

    @Test
    fun `crash reports and Android's records are in Diagnostics, and the last report can be copied whole`() {
        val at = 1_766_570_000_000L
        show(
            crashState = CrashState(
                reports = listOf(CrashReport(at, "IllegalStateException at MainActivity.kt:123", "THE WHOLE REPORT")),
                exits = listOf(AppExit(at, android.app.ApplicationExitInfo.REASON_ANR, 100, ""))
            ),
            page = SettingsPage.DIAGNOSTICS
        )
        scrollTo("diagnostics_copy_crash")
        compose.onNodeWithText("Crash reports on this phone").assertExists()
        compose.onNodeWithText("${CrashReports.shortTime(at)} · IllegalStateException at MainActivity.kt:123").assertExists()
        compose.onNodeWithText("App stops recorded by Android").assertExists()
        compose.onNodeWithText("${CrashReports.shortTime(at)} · not responding (ANR), on screen").assertExists()
        val clipboard = context!!.getSystemService(ClipboardManager::class.java)
        // The card is taller than the screen: bring the button itself into view.
        compose.onNodeWithTag("diagnostics_copy_crash").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("THE WHOLE REPORT", clipboard.primaryClip!!.getItemAt(0).text.toString())
        // The numbers' Copy lists the crashes but leaves the whole report to its own button. Copy
        // heads the page, now far above: brought into view itself.
        compose.onNodeWithTag("diagnostics_copy").performScrollTo().performClick()
        val text = copiedDiagnostics()
        assertTrue(text, text.contains("Crash reports on this phone\n${CrashReports.shortTime(at)} · IllegalStateException"))
        assertTrue(text, text.contains("App stops recorded by Android\n"))
        assertFalse(text.contains("THE WHOLE REPORT"))
    }

    @Test
    fun `the still-watching row shows its time and opens its choices`() {
        show(ShieldPreferencesState(stillWatchingMinutes = 45), page = SettingsPage.PLAYBACK)
        scrollTo("setting_still_watching_row")
        compose.onNodeWithText("45 min").assertExists()
        compose.onNodeWithTag("setting_still_watching_row").performClick()
        compose.onNodeWithTag("still_watching_choice_30").assertExists()
    }

    @Test
    fun `the video quality row says both choices and its sheet sets each`() {
        show(ShieldPreferencesState(qualityMobile = VideoQuality.P480), page = SettingsPage.PLAYBACK)
        scrollTo("setting_video_quality_row")
        // The row below in view too: the row is then whole on screen, and the tap lands on it.
        scrollTo("setting_open_speed_row")
        compose.onNodeWithText("Auto on Wi-Fi · 480p on mobile data").assertExists()
        compose.onNodeWithTag("setting_video_quality_row").performClick()
        compose.onNodeWithTag("video_quality_wifi_auto").assertIsSelected()
        compose.onNodeWithTag("video_quality_mobile_480p").assertIsSelected()
        compose.onNodeWithTag("video_quality_mobile_auto").assertIsNotSelected()
        // 144p is offered for mobile data only.
        compose.onAllNodesWithTag("video_quality_wifi_144p").assertCountEquals(0)
        // Each choice applies at once; the sheet stays for the other list.
        compose.onNodeWithTag("video_quality_wifi_720p").performClick()
        compose.onNodeWithTag("video_quality_mobile_144p").performClick()
        assertEquals(listOf(true to VideoQuality.P720, false to VideoQuality.P144), qualityCalls)
        compose.onNodeWithTag("video_quality_sheet").assertExists()
    }

    /**
     * "Data this session" asks Android (TrafficStats, a binder call) off the main thread and once
     * per showing, not at every recomposition of the Diagnostics card.
     */
    @Test
    fun `Data this session is read once, off the main thread`() {
        val reads = java.util.Collections.synchronizedList(ArrayList<Boolean>())
        val reader = com.example.diagnostics.DataUsage.uidRxReader
        com.example.diagnostics.DataUsage.uidRxReader = {
            reads += android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
            50L * 1024 * 1024
        }
        try {
            show(qualityLine = "asked 480p", page = SettingsPage.DIAGNOSTICS)
            compose.waitUntil(timeoutMillis = 5_000) { reads.isNotEmpty() }
            // The card recomposes as its numbers change.
            listOf("asked 360p", "asked 240p", "asked 144p").forEach { line -> compose.runOnIdle { quality!!.value = line } }
            compose.waitForIdle()
            compose.onNodeWithTag("diagnostics_copy").performClick()
            val text = copiedDiagnostics()
            assertTrue(text, text.contains("\nPlayback quality: asked 144p"))
            assertTrue(text, text.contains("\nData this session: app downloads "))
            assertEquals("one read, not on the main thread", listOf(false), reads.toList())
        } finally {
            com.example.diagnostics.DataUsage.uidRxReader = reader
        }
    }

    @Test
    fun `Diagnostics shows the last video's quality`() {
        show(qualityLine = "asked 480p on mobile data · YouTube 480p · picture 360p", page = SettingsPage.DIAGNOSTICS)
        compose.onNodeWithTag("diagnostics_copy").performClick()
        val text = copiedDiagnostics()
        assertTrue(text, text.contains("\nPlayback quality: asked 480p on mobile data · YouTube 480p · picture 360p\n"))
        assertTrue(text, text.contains("quality Wi-Fi auto, mobile data auto"))
    }

    @Test
    fun `the Ask card is called Ask, and the app's pointers to it say Settings → Ask`() {
        listOf(GeminiClient.NO_KEY_TEXT, GeminiClient.BAD_KEY_TEXT, GeminiClient.NEW_KEY_TEXT).forEach {
            assertTrue(it, it.contains("Settings → Ask."))
            assertFalse(it, it.contains("Ask (AI)"))
        }
        compose.setContent {
            MaterialTheme {
                AskSheet(
                    state = AskUiState(open = true, needsKey = true),
                    onClose = {},
                    onFixed = {},
                    onQuestion = { _, _ -> },
                    onSeek = {},
                    onOpenSettings = {}
                )
            }
        }
        compose.onNodeWithText("Add it in Settings → Ask.", substring = true).assertExists()
        compose.onAllNodesWithText("Ask (AI)", substring = true).assertCountEquals(0)
    }

    @Test
    fun `Ask's language row shows English and opens the choices, only while Ask is on`() {
        show(ShieldPreferencesState(askEnabled = true), page = SettingsPage.ASK)
        scrollTo("setting_ask_language_row")
        compose.onNodeWithTag("setting_ask_language_row").assertExists()
        compose.onNodeWithText("English").assertExists()
        compose.onNodeWithTag("setting_ask_language_row").performClick()
        compose.onNodeWithTag("ask_language_list").performScrollToNode(hasTestTag("ask_language_Bengali"))
        compose.onNodeWithText("বাংলা").assertExists()
        compose.onNodeWithTag("ask_language_Bengali").performClick()
        compose.waitForIdle()
        assertEquals("Bengali", askLanguage)
    }

    @Test
    fun `no language row while Ask is off`() {
        show(page = SettingsPage.ASK)
        scrollTo("setting_ask_switch")
        compose.onAllNodesWithTag("setting_ask_language_row").assertCountEquals(0)
    }

    @Test
    fun `the App card shows the version, Check now, and Update when there is one`() {
        var checks = 0
        var updates = 0
        var browser = 0
        val newer = com.example.update.UpdateRule.parse(
            """{"versionCode":42,"builtAt":"2026-12-23T03:21:22Z","notes":"x","size":10,"sha256":"${"ab".repeat(32)}"}"""
        )
        var state by androidx.compose.runtime.mutableStateOf(com.example.update.UpdateUiState(installedCode = 40))
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    preferences = ShieldPreferencesState(),
                    blockCounts = BlockCounts(ads = 0, requests = 0),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {}, onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
                    onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
                    onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
                    onExportBackup = {}, onToggleAutoBackup = {},
                    onChooseBackupFolder = {}, onBackupNow = {},
                    updateState = state,
                    startPage = SettingsPage.ABOUT,
                    onCheckForUpdates = { checks++ },
                    onStartUpdate = { updates++ },
                    onUpdateInBrowser = { browser++ }
                )
            }
        }
        scrollTo("setting_app_version")
        compose.onNodeWithText("Version 40").assertExists()
        compose.onNodeWithText("Not checked yet").assertExists()
        compose.onNodeWithTag("setting_update_action").performClick()
        assertEquals(1, checks)
        state = com.example.update.UpdateUiState(installedCode = 40, officialKey = true, latest = newer, lastCheckAt = System.currentTimeMillis())
        compose.waitForIdle()
        compose.onNodeWithText("Version 42 is available").assertExists()
        compose.onNodeWithTag("setting_update_action").performClick()
        assertEquals(1, updates)
        compose.onAllNodesWithTag("setting_update_browser").assertCountEquals(0)
        // Downloading: no buttons meanwhile; then ready: what to tap, Open Files and the browser.
        state = state.copy(progress = 0.5f)
        compose.waitForIdle()
        compose.onNodeWithText("Downloading the update… 50%").assertExists()
        compose.onAllNodesWithTag("setting_update_action").assertCountEquals(0)
        state = state.copy(progress = -1f, readyCode = 42, readyFile = "FTATube-42.apk", sdk = 35)
        compose.waitForIdle()
        compose.onNodeWithText("Downloaded. Tap Open Files, then FTATube-42.apk in Download, then Update.").assertExists()
        compose.onNodeWithTag("setting_update_browser").assertExists()
        compose.onNodeWithText("Open Files").performClick()
        assertEquals(2, updates)
        // The download was cancelled: why, Try again, and the browser.
        state = state.copy(
            readyCode = 0, problem = com.example.update.UpdateProblem.CANCELLED,
            error = com.example.update.UpdateFallbackRule.CANCELLED
        )
        compose.waitForIdle()
        compose.onNodeWithText(com.example.update.UpdateFallbackRule.CANCELLED).assertExists()
        compose.onNodeWithText("Try again").assertExists()
        compose.onNodeWithTag("setting_update_browser").performClick()
        assertEquals(1, browser)
        // Handed to the browser: what to do next; it can be opened again, and Update tries here.
        state = state.copy(problem = com.example.update.UpdateProblem.NONE, error = "", sentToBrowser = 42)
        compose.waitForIdle()
        compose.onNodeWithText(com.example.update.AppUpdater.BROWSER_HINT).assertExists()
        compose.onNodeWithTag("setting_update_browser").performClick()
        assertEquals(2, browser)
        compose.onNodeWithTag("setting_update_action").performClick()
        assertEquals(3, updates)
        scrollTo("setting_update_checks")
        // Built outside GitHub (a PC build): nothing to check against.
        state = com.example.update.UpdateUiState(installedCode = 1)
        compose.waitForIdle()
        compose.onNodeWithText("Built outside GitHub: no updates from here").assertExists()
        compose.onAllNodesWithTag("setting_update_checks").assertCountEquals(0)
        compose.onAllNodesWithTag("setting_nightly_updates").assertCountEquals(0)
    }

    @Test
    fun `Test builds is a switch in the App card, and a test build is not offered an older release`() {
        val toggles = mutableListOf<Boolean>()
        fun build(code: Int) = com.example.update.UpdateRule.parse(
            """{"versionCode":$code,"builtAt":"2026-12-23T03:21:22Z","notes":"x","size":10,"sha256":"${"ab".repeat(32)}"}"""
        )
        var preferences by androidx.compose.runtime.mutableStateOf(ShieldPreferencesState())
        // Test build 920 on the phone, switched to releases, whose newest is 910.
        var state by androidx.compose.runtime.mutableStateOf(
            com.example.update.UpdateUiState(
                installedCode = 920, installedName = "dev-abcdef1", installedCommit = "abcdef1234567",
                officialKey = true, channel = com.example.update.UpdateChannel.STABLE, latest = build(910),
                lastCheckAt = System.currentTimeMillis()
            )
        )
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    preferences = preferences,
                    blockCounts = BlockCounts(ads = 0, requests = 0),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {}, onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
                    onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
                    onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
                    onExportBackup = {}, onToggleAutoBackup = {},
                    onChooseBackupFolder = {}, onBackupNow = {},
                    updateState = state,
                    startPage = SettingsPage.ABOUT,
                    onToggleNightlyUpdates = { on -> toggles += on; preferences = preferences.copy(nightlyUpdates = on) }
                )
            }
        }
        scrollTo("setting_nightly_updates")
        compose.onNodeWithText("Test builds").assertExists()
        compose.onNodeWithText("Every change arrives here first; may be less stable").assertExists()
        // The whole row toggles, as every Settings switch.
        compose.onNodeWithTag("setting_nightly_updates").assertIsOff().performClick()
        compose.onNodeWithTag("setting_nightly_updates").assertIsOn().performClick()
        assertEquals(listOf(true, false), toggles)
        // Never an older build: the version row says why nothing is offered.
        scrollTo("setting_app_version")
        compose.onNodeWithText("Version 920 · dev-abcdef1").assertExists()
        compose.onNodeWithText("Newer than the latest release").assertExists()
        compose.onNodeWithText("Check now").assertExists()
        compose.onAllNodesWithText("Update").assertCountEquals(0)
        // A release named after its tag, with nothing published yet.
        state = com.example.update.UpdateUiState(
            installedCode = 910, installedName = "1.2.0", installedCommit = "abcdef1234567", officialKey = true,
            nothingReleased = true, lastCheckAt = System.currentTimeMillis()
        )
        compose.waitForIdle()
        compose.onNodeWithText("Version 910 · 1.2.0 (abcdef1)").assertExists()
        compose.onNodeWithText("No release yet · checked", substring = true).assertExists()
    }

    @Test
    fun `the App card names the commit, and a copy signed with another key is not offered GitHub's updates`() {
        val dismissed = mutableListOf<String>()
        val newer = com.example.update.UpdateRule.parse(
            """{"versionCode":48,"builtAt":"2026-12-23T03:21:22Z","notes":"x","size":10,"sha256":"${"ab".repeat(32)}"}"""
        )
        var state by androidx.compose.runtime.mutableStateOf(
            com.example.update.UpdateUiState(
                installedCode = 46, installedName = "dev-78892a3", installedCommit = "78892a3c1d2e",
                officialKey = false, latest = newer,
                notice = com.example.update.ReleaseNotice("n1", "Videos may not start; fixed in 48.")
            )
        )
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    preferences = ShieldPreferencesState(),
                    blockCounts = BlockCounts(ads = 0, requests = 0),
                    lastStart = null,
                    pipStats = PipStats(0, 0, 0),
                    recentBlocked = emptyList(),
                    onClose = {}, onToggleAdBlock = {}, onToggleSponsorSkip = {}, onToggleBackgroundPlay = {},
                    onToggleAutoPip = {}, onOpenSpeedSheet = {}, onSetThemeMode = {}, onResetCounts = {},
                    onToggleAutoplay = {}, onToggleShowStartTime = {}, onSetSmartSize = {}, onRefreshSmart = {},
                    onExportBackup = {}, onToggleAutoBackup = {},
                    onChooseBackupFolder = {}, onBackupNow = {},
                    updateState = state,
                    startPage = SettingsPage.ABOUT,
                    onDismissNotice = { id -> dismissed += id; state = state.copy(notice = null) }
                )
            }
        }
        scrollTo("setting_app_version")
        compose.onNodeWithText("Version 46 · dev-78892a3").assertExists()
        compose.onNodeWithText("Signed with another key: updates come from where this copy came from").assertExists()
        compose.onAllNodesWithTag("setting_update_action").assertCountEquals(0)
        compose.onAllNodesWithText("Version 48 is available").assertCountEquals(0)
        // The note from FTATube, as on the You tab.
        scrollTo("setting_notice")
        compose.onNodeWithText("Videos may not start; fixed in 48.").assertExists()
        compose.onNodeWithTag("setting_notice_dismiss").performClick()
        compose.waitForIdle()
        assertEquals(listOf("n1"), dismissed)
        compose.onAllNodesWithTag("setting_notice").assertCountEquals(0)
        // Signed with the key: the same newer build is offered.
        state = state.copy(officialKey = true)
        compose.waitForIdle()
        scrollTo("setting_app_version")
        compose.onNodeWithText("Version 48 is available").assertExists()
        compose.onNodeWithTag("setting_update_action").assertExists()
    }

    @Test
    fun `the Settings page for Ask is titled Ask`() {
        show(page = SettingsPage.ASK)
        scrollTo("setting_ask_switch")
        compose.onNodeWithText("Ask").assertExists()
        compose.onAllNodesWithText("Ask (AI)", substring = true).assertCountEquals(0)
    }

    @Test
    fun `recommendation numbers read in plain words`() {
        val lines = recStatsLines(RecStats(shown = 10, opened = 3, good = 2, goodNew = 1, playShare = 0.014, learnedFrom = 2), music = false)
        assertEquals(
            listOf(
                "Last 7 days: 10 shown · 3 opened · 2 mostly watched (1 from new channels).",
                "1% of your watch time started here.",
                "Learning starts after 30 picks (2 so far)."
            ),
            lines
        )
    }
}
