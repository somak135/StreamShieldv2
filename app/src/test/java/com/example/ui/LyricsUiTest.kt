package com.example.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import com.example.data.WebVideoState
import com.example.engine.AdBlockShieldEngine
import com.example.lyrics.LyricLine
import com.example.lyrics.Lyrics
import com.example.lyrics.LyricsPlayer
import com.example.lyrics.LyricsSong
import com.example.lyrics.LyricsStatus
import com.example.lyrics.LyricsUiState
import com.example.ui.components.LyricsSheet
import com.example.ui.components.LyricsTexts
import com.example.ui.components.NowPlayingDownloadStrip
import com.example.ui.screens.LYRICS_INFO_TEXT
import com.example.ui.screens.PipStats
import com.example.ui.screens.SettingsPage
import com.example.ui.screens.SettingsScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Lyrics sheet and its button (25 Dec 2026, the owner's decisions): the app's own sheet for
 * songs in YouTube Music and downloaded songs, the line playing bright, a tap on a line plays from
 * there; "Synced lyrics" in Settings → Playback, on by default and in backups; off, no button.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class LyricsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val synced = Lyrics(
        lines = listOf(LyricLine(0L, ""), LyricLine(6_540L, "First line"), LyricLine(8_740L, "Second line"), LyricLine(11_970L, "Third line")),
        synced = true,
        source = "LRCLIB",
        credit = "Lyrics from LRCLIB"
    )
    private val found = LyricsUiState(open = true, videoId = "FXovf5dsRTw", title = "Despacito", artist = "Luis Fonsi", status = LyricsStatus.FOUND, lyrics = synced)

    private val seeks = mutableListOf<Long>()
    private var closed = 0
    private var retried = 0
    private var toggled = 0

    private fun show(state: LyricsUiState, line: Int = -1, playing: Boolean = true) {
        compose.setContent {
            MaterialTheme {
                LyricsSheet(
                    state = state,
                    line = line,
                    isPlaying = playing,
                    onClose = { closed++ },
                    onSeek = { seeks += it },
                    onTogglePlay = { toggled++ },
                    onRetry = { retried++ }
                )
            }
        }
    }

    @Test
    fun `synced lines show with the song and the source, a tap plays from that line`() {
        show(found, line = 1)
        compose.onNodeWithText("Despacito").assertIsDisplayed()
        compose.onNodeWithText("Luis Fonsi").assertIsDisplayed()
        compose.onNodeWithText("First line").assertIsDisplayed()
        compose.onNodeWithText("♪").assertIsDisplayed()
        compose.onNodeWithTag("lyrics_lines").performScrollToNode(hasTestTag("lyrics_credit"))
        compose.onNodeWithText("Lyrics from LRCLIB").assertIsDisplayed()
        compose.onNodeWithTag("lyrics_lines").performScrollToNode(hasTestTag("lyrics_line_2"))
        compose.onNodeWithText("Second line").performClick()
        assertEquals(listOf(8_740L), seeks)
    }

    @Test
    fun `plain lyrics are only text`() {
        val plain = Lyrics(listOf(LyricLine(-1, "Verse one"), LyricLine(-1, ""), LyricLine(-1, "Verse two")), false, "LyricFind", "Source: LyricFind")
        show(found.copy(lyrics = plain))
        compose.onNodeWithText("Verse one").performClick()
        assertTrue(seeks.isEmpty())
        compose.onNodeWithText("Source: LyricFind").assertIsDisplayed()
    }

    @Test
    fun `each state says what happened`() {
        var state by androidx.compose.runtime.mutableStateOf(found.copy(status = LyricsStatus.LOADING, lyrics = null))
        compose.setContent {
            MaterialTheme {
                LyricsSheet(state, -1, false, { closed++ }, { seeks += it }, { toggled++ }, { retried++ })
            }
        }
        compose.onNodeWithText(LyricsTexts.LOADING).assertIsDisplayed()
        state = state.copy(status = LyricsStatus.NONE)
        compose.onNodeWithText("No lyrics for this song").assertIsDisplayed()
        compose.onNodeWithTag("lyrics_retry").assertDoesNotExist()
        state = state.copy(status = LyricsStatus.NO_CONNECTION)
        compose.onNodeWithText("Lyrics need a connection").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        state = state.copy(status = LyricsStatus.BUSY)
        compose.onNodeWithText("LRCLIB is busy. Try again in a minute.").assertIsDisplayed()
        state = state.copy(status = LyricsStatus.FAILED)
        compose.onNodeWithText("Couldn't load lyrics").assertIsDisplayed()
        compose.onNodeWithTag("lyrics_retry").performClick()
        assertEquals(2, retried)
        state = state.copy(status = LyricsStatus.FOUND, lyrics = Lyrics.instrumental("LRCLIB", "Lyrics from LRCLIB"))
        compose.onNodeWithText("Instrumental").assertIsDisplayed()
        compose.onNodeWithText("Lyrics from LRCLIB").assertIsDisplayed()
    }

    @Test
    fun `the header plays, pauses and closes`() {
        show(found, playing = true)
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription(LyricsTexts.CLOSE).performClick()
        assertEquals(1, toggled)
        assertEquals(1, closed)
    }

    @Test
    fun `the song strip has a Lyrics button only when lyrics can open`() {
        var lyricsTaps = 0
        var withButton by androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                NowPlayingDownloadStrip(title = "Despacito", onDownload = {}, onSleep = {}, onLyrics = if (withButton) ({ lyricsTaps++ }) else null)
            }
        }
        compose.onNodeWithTag("music_lyrics").performClick()
        assertEquals(1, lyricsTaps)
        withButton = false
        compose.onNodeWithTag("music_lyrics").assertDoesNotExist()
    }

    @Test
    fun `songs have the button, videos and the setting off do not`() {
        val prefs = ShieldPreferencesState()
        val song = WebVideoState(videoId = "FXovf5dsRTw", url = "https://music.youtube.com/watch?v=FXovf5dsRTw", title = "Despacito", channel = "Luis Fonsi", lengthSec = 229)
        val video = song.copy(url = "https://m.youtube.com/watch?v=FXovf5dsRTw")
        val download = WebVideoState(videoId = "FXovf5dsRTw", url = "offline:FXovf5dsRTw:a", title = "Despacito", channel = "Luis Fonsi", durationSec = 229, category = "Music")
        assertTrue(LyricsAvailability.canOpen(song, PlaybackSource.WEB, prefs))
        assertFalse(LyricsAvailability.canOpen(video, PlaybackSource.WEB, prefs))
        assertTrue(LyricsAvailability.canOpen(download, PlaybackSource.OFFLINE, prefs))
        assertFalse(LyricsAvailability.canOpen(download.copy(category = ""), PlaybackSource.OFFLINE, prefs))
        assertFalse(LyricsAvailability.canOpen(song, PlaybackSource.WEB, prefs.copy(syncedLyrics = false)))
        assertFalse(LyricsAvailability.canOpen(download, PlaybackSource.OFFLINE, prefs.copy(syncedLyrics = false)))

        assertEquals(LyricsSong("FXovf5dsRTw", "Despacito", "Luis Fonsi", 229) to LyricsPlayer.WEB, LyricsAvailability.songOf(song, PlaybackSource.WEB))
        assertEquals(LyricsSong("FXovf5dsRTw", "Despacito", "Luis Fonsi", 229) to LyricsPlayer.OFFLINE, LyricsAvailability.songOf(download, PlaybackSource.OFFLINE))
        // YouTube Music's new song before its details came: not looked up under the old title.
        assertNull(LyricsAvailability.songOf(song.copy(lengthSec = 0), PlaybackSource.WEB).first)
    }

    @Test
    fun `Synced lyrics is on by default, in backups, and tells the page`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        repo.setSyncedLyrics(true)
        assertTrue(ShieldPreferencesState().syncedLyrics)
        assertTrue(repo.preferencesFlow.first().syncedLyrics)
        repo.setSyncedLyrics(false)
        val p = repo.preferencesFlow.first()
        assertFalse(p.syncedLyrics)
        assertFalse(repo.toBackupJson(p).getBoolean("syncedLyrics"))
        repo.restoreFromBackup(JSONObject().put("syncedLyrics", true))
        assertTrue(repo.preferencesFlow.first().syncedLyrics)

        assertTrue(JSONObject(AdBlockShieldEngine.configJson(ShieldPreferencesState(), false)).getBoolean("lyrics"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(ShieldPreferencesState(syncedLyrics = false), false)).getBoolean("lyrics"))
        assertFalse(JSONObject(AdBlockShieldEngine.configJson(ShieldPreferencesState(), false, role = "browse")).getBoolean("lyrics"))
    }

    @Test
    fun `the Settings row switches it, Learn more says who is asked`() {
        val calls = mutableListOf<Boolean>()
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.MUSIC_DOWNLOADS,
                    preferences = ShieldPreferencesState(),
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
                    onToggleSyncedLyrics = { calls += it },
                    onToggleShowStartTime = {},
                    onSetSmartSize = {},
                    onRefreshSmart = {},
                    onToggleUpNextCache = {},
                    onExportBackup = {},
                    onToggleAutoBackup = {},
                    onChooseBackupFolder = {},
                    onBackupNow = {}
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_synced_lyrics_switch"))
        compose.onNodeWithText("Synced lyrics").assertIsDisplayed()
        compose.onNodeWithText("A Lyrics button on songs; lines follow the music").assertIsDisplayed()
        compose.onNodeWithTag("setting_synced_lyrics_switch").assertIsOn()
        compose.onNodeWithTag("setting_synced_lyrics_switch").performClick()
        assertEquals(listOf(false), calls)
        // The page grew (Volume levelling, 28 Dec 2026): the row sits at the bottom edge with its
        // link below it, so the link itself is scrolled into view.
        compose.onNodeWithTag("setting_synced_lyrics_switch_learn_more").performScrollTo()
        compose.onNodeWithTag("setting_synced_lyrics_switch_learn_more").performClick()
        compose.onNodeWithText(LYRICS_INFO_TEXT).assertIsDisplayed()
        assertTrue(LYRICS_INFO_TEXT.contains("LRCLIB") && LYRICS_INFO_TEXT.contains("not in backups or sync"))
    }

    @Test
    fun `off, the switch shows off`() {
        compose.setContent {
            MaterialTheme {
                SettingsScreen(
                    startPage = SettingsPage.MUSIC_DOWNLOADS,
                    preferences = ShieldPreferencesState(syncedLyrics = false),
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
                    onToggleUpNextCache = {},
                    onExportBackup = {},
                    onToggleAutoBackup = {},
                    onChooseBackupFolder = {},
                    onBackupNow = {}
                )
            }
        }
        compose.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("setting_synced_lyrics_switch"))
        compose.onNodeWithTag("setting_synced_lyrics_switch").assertIsOff()
    }
}
