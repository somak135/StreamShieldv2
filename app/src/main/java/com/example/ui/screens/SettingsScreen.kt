package com.example.ui.screens

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.HideSource
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.AskPrompts
import com.example.BuildConfig
import com.example.browser.BotCheckStats
import com.example.data.BackupFolder
import com.example.data.ShieldPreferencesState
import com.example.data.ThemeMode
import com.example.data.VideoQuality
import com.example.data.durationLabel
import com.example.data.formatAgo
import com.example.data.formatCount
import com.example.data.formatSpeedBadge
import com.example.diagnostics.AppInfo
import com.example.diagnostics.AppReport
import com.example.diagnostics.CrashReports
import com.example.diagnostics.CrashState
import com.example.download.SmartDownloads
import com.example.engine.SponsorDiagnostics
import com.example.engine.SponsorMode
import com.example.offline.UpNextCache
import com.example.recommend.DislikeCounts
import com.example.recommend.RecRanker
import com.example.recommend.RecStats
import com.example.sync.SyncUiState
import com.example.ui.AutoplayDiagnostics
import com.example.ui.BlockCounts
import com.example.ui.FallbackDiagnostics
import com.example.ui.StartDiagnostics
import com.example.ui.UploadAlertsUi
import com.example.ui.components.AskLanguageSheet
import com.example.ui.components.AskSparkleIcon
import com.example.ui.components.InfoDialog
import com.example.ui.components.SettingActions
import com.example.ui.components.SettingBlock
import com.example.ui.components.SettingDivider
import com.example.ui.components.SettingFullDivider
import com.example.ui.components.SettingNote
import com.example.ui.components.SettingRow
import com.example.ui.components.SettingRowSpec
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.SettingTextAction
import com.example.ui.components.SettingValueRow
import com.example.ui.components.StillWatchingSheet
import com.example.ui.components.VideoQualitySheet
import com.example.ui.components.flareBackground
import com.example.ui.components.flareTint
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings: cards of rows that all share one set of columns (`ui/components/SettingRows.kt`),
 * with short wording (a title, at most two lines under it; longer explanations behind "Learn
 * more"). Diagnostics is last, folded into one row.
 */
@Composable
fun SettingsScreen(
    preferences: ShieldPreferencesState,
    blockCounts: BlockCounts,
    lastStart: StartDiagnostics?,
    pipStats: PipStats,
    recentBlocked: List<String>,
    onClose: () -> Unit,
    /** Diagnostics: the last video's quality, asked and actual ([VideoQuality.diagnosticsLine]; null: none). */
    qualityLine: String? = null,
    /** Diagnostics: how the last lyrics lookup went (LyricsService.lastLookupLine; null: none yet). */
    lyricsLine: String? = null,
    /** "Video quality" on Wi-Fi (true) or on mobile data. */
    onSetVideoQuality: (wifi: Boolean, quality: VideoQuality) -> Unit = { _, _ -> },
    /** Play/pause taps the page missed and the app applied (this session), and what was on top. */
    tapFixes: Pair<Int, String> = 0 to "",
    /** YouTube's bot checks (this session). */
    botChecks: BotCheckStats = BotCheckStats(),
    /** Autoplay while the app was hidden (this session). */
    autoplayDiagnostics: AutoplayDiagnostics = AutoplayDiagnostics(),
    /** The up-next cache, and the last switch to downloaded songs (this session). */
    upNextStats: UpNextCache.Stats = UpNextCache.Stats(),
    fallbackDiagnostics: FallbackDiagnostics = FallbackDiagnostics(),
    onToggleAdBlock: (Boolean) -> Unit,
    onToggleSponsorSkip: (Boolean) -> Unit,
    /** SponsorBlock: what one category does (Settings → SponsorBlock's sheet). */
    onSetSponsorMode: (String, SponsorMode) -> Unit = { _, _ -> },
    /** Diagnostics: SponsorBlock on the last video. */
    sponsorDiagnostics: SponsorDiagnostics? = null,
    /** "Show dislike count" (Return YouTube Dislike), `preferences.returnDislikeEnabled`. */
    onToggleReturnDislike: (Boolean) -> Unit = {},
    onToggleBackgroundPlay: (Boolean) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onSetThemeMode: (String) -> Unit,
    onResetCounts: () -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onToggleHideShorts: (Boolean) -> Unit = {},
    onToggleOriginalAudio: (Boolean) -> Unit = {},
    /** "Synced lyrics": the Lyrics button on songs and its lookups (`preferences.syncedLyrics`). */
    onToggleSyncedLyrics: (Boolean) -> Unit = {},
    onToggleShowStartTime: (Boolean) -> Unit,
    /** Diagnostics: the last Ask answers' timings. */
    askTrace: List<String> = emptyList(),
    onSetSmartSize: (Int) -> Unit,
    onRefreshSmart: () -> Unit,
    onToggleUpNextCache: (Boolean) -> Unit = {},
    /** Sleep protection: the sleep timer ("23 min" / "end" while it runs) and "Still watching?". */
    sleepLabel: String = "",
    onOpenSleepTimer: () -> Unit = {},
    /** "Still watching?" after this many minutes without a touch; 0 = off. */
    onSetStillWatching: (Int) -> Unit = {},
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onToggleAutoBackup: (Boolean) -> Unit,
    onChooseBackupFolder: () -> Unit,
    onBackupNow: () -> Unit,
    /** Import from Google Takeout, NewPipe, Tubular, PipePipe, LibreTube or FreeTube (com.example.imports). */
    onImport: () -> Unit = {},
    /** While an import runs: its progress ("Importing… 12,000 of 40,000"), else null. */
    importStatus: String? = null,
    /** Subscriptions in NewPipe's format (NewPipe, Tubular, PipePipe, LibreTube and FreeTube import it). */
    onExportNewPipe: () -> Unit = {},
    /** Channels hidden with "Don't recommend channel". */
    hiddenChannels: Int = 0,
    onShowHiddenChannels: () -> Unit = {},
    /** Filters: blocked channels (`preferences.blockedChannels`), word filters, Shorts made with AI. */
    onUnblockChannel: (com.example.data.BlockedChannel) -> Unit = {},
    onAddWordFilter: (String) -> Unit = {},
    onRemoveWordFilter: (String) -> Unit = {},
    onToggleSkipAiShorts: (Boolean) -> Unit = {},
    /** Home's and the Music tab's last week and what their rankings learned (null: being read). */
    recStats: Pair<RecStats, RecStats>? = null,
    /** Ask about videos (Gemini): a key is saved, and the last key check's result. */
    geminiHasKey: Boolean = false,
    geminiKeyStatus: String = "",
    onToggleAsk: (Boolean) -> Unit = {},
    onSaveGeminiKey: (String) -> Unit = {},
    onCheckGeminiKey: () -> Unit = {},
    /** The language Ask writes in (an English name from AskPrompts.LANGUAGES). */
    onSetAskLanguage: (String) -> Unit = {},
    /** ListenBrainz (com.example.scrobble): the account, the listens waiting, the last token check. */
    listenBrainz: com.example.scrobble.ListenBrainzUi = com.example.scrobble.ListenBrainzUi(),
    onToggleListenBrainz: (Boolean) -> Unit = {},
    onToggleListenBrainzNowPlaying: (Boolean) -> Unit = {},
    /** "Check token": the token typed (blank: the saved one). */
    onCheckListenBrainzToken: (String) -> Unit = {},
    onRemoveListenBrainzToken: () -> Unit = {},
    /** App updates (update/AppUpdater.kt): this version, the daily check, Check now / Update. */
    updateState: com.example.update.UpdateUiState = com.example.update.UpdateUiState(),
    onToggleUpdateChecks: (Boolean) -> Unit = {},
    /** "Test builds": every push instead of numbered releases (`preferences.nightlyUpdates`). */
    onToggleNightlyUpdates: (Boolean) -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onStartUpdate: () -> Unit = {},
    /** "Dismiss" on the release notice shown in the App card ([updateState]'s notice). */
    onDismissNotice: (String) -> Unit = {},
    /** Crash reports kept on this phone and Android's records of crashes (Diagnostics). */
    crashState: CrashState = CrashState(),
    /** Library sync (sync/SyncController.kt): the Sync card and its Diagnostics lines. */
    sync: SyncUiState = SyncUiState(),
    syncActions: SyncSettingsActions = SyncSettingsActions(),
    /** Subscriptions → New upload alerts: notifications allowed, starred channels, the last check. */
    uploadAlerts: UploadAlertsUi = UploadAlertsUi(),
    /** On: the activity asks Android for notifications first; off: at once. */
    onToggleUploadAlerts: (Boolean) -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onDismissUploadAlertsDialog: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    var showStillWatching by rememberSaveable { mutableStateOf(false) }
    var showAskLanguage by rememberSaveable { mutableStateOf(false) }
    var showVideoQuality by rememberSaveable { mutableStateOf(false) }
    var showSponsorBlock by rememberSaveable { mutableStateOf(false) }
    var showLyricsInfo by rememberSaveable { mutableStateOf(false) }
    var showDislikeInfo by rememberSaveable { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text("Settings", style = MaterialTheme.typography.titleLarge)
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("settings_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    SettingsSectionCard(title = "Ad shield") {
                        // Not a row: the counters are centred under the title.
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = SettingRowSpec.Edge),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            StatBlock(value = formatCount(blockCounts.ads), label = "ads blocked")
                            StatBlock(value = formatCount(blockCounts.requests), label = "requests blocked")
                        }
                        // The label ends where the switches below end.
                        TextButton(
                            onClick = onResetCounts,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = SettingRowSpec.Edge - SettingRowSpec.ButtonInset)
                                .testTag("reset_counts_button")
                        ) { Text("Reset counters", modifier = Modifier.flareTint()) }
                        SettingFullDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.Shield,
                            title = "Block ads & trackers",
                            subtitle = "Stops video ads, ad slots and trackers",
                            checked = preferences.adBlockEnabled,
                            onCheckedChange = onToggleAdBlock,
                            testTag = "setting_adblock_switch"
                        )
                        SettingDivider()
                        // On/off and each category's Skip / Button / Off, in a sheet (SponsorBlockSheet).
                        SettingValueRow(
                            icon = Icons.Default.FastForward,
                            title = "SponsorBlock",
                            subtitle = "Skips sponsors, intros and other parts viewers marked",
                            value = if (preferences.sponsorSkipEnabled) "On" else "Off",
                            active = preferences.sponsorSkipEnabled,
                            onClick = { showSponsorBlock = true },
                            testTag = "setting_sponsor_row"
                        )
                        SettingDivider()
                        // Another outside service asked per video, like SponsorBlock (off by default).
                        SettingSwitchRow(
                            icon = Icons.Default.ThumbDown,
                            title = "Show dislike count",
                            subtitle = "Estimated by Return YouTube Dislike",
                            checked = preferences.returnDislikeEnabled,
                            onCheckedChange = onToggleReturnDislike,
                            testTag = "setting_ryd_switch",
                            learnMore = { showDislikeInfo = true }
                        )
                    }
                }

                item {
                    SettingsSectionCard(title = "Playback") {
                        SettingSwitchRow(
                            icon = Icons.Default.Headphones,
                            title = "Background play",
                            subtitle = "Keeps playing with the screen off or in other apps",
                            checked = preferences.backgroundPlayEnabled,
                            onCheckedChange = onToggleBackgroundPlay,
                            testTag = "setting_bg_play_switch"
                        )
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.PictureInPictureAlt,
                            title = "Picture-in-picture",
                            subtitle = "Small video window when you leave the app",
                            checked = preferences.autoPipOnLeave,
                            onCheckedChange = onToggleAutoPip,
                            testTag = "setting_auto_pip_switch"
                        )
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.SkipNext,
                            title = "Autoplay next video",
                            subtitle = "Playlists, mixes and music always continue",
                            checked = preferences.autoplayEnabled,
                            onCheckedChange = onToggleAutoplay,
                            testTag = "setting_autoplay_switch"
                        )
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.HideSource,
                            title = "Hide Shorts",
                            subtitle = "In search, channels, under videos. Off: a Shorts tab",
                            checked = preferences.hideShorts,
                            onCheckedChange = onToggleHideShorts,
                            testTag = "setting_hide_shorts_switch"
                        )
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.RecordVoiceOver,
                            title = "Original audio and titles",
                            subtitle = "No dubbed voices or translated titles",
                            checked = preferences.originalAudio,
                            onCheckedChange = onToggleOriginalAudio,
                            testTag = "setting_original_audio_switch"
                        )
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.Lyrics,
                            title = "Synced lyrics",
                            subtitle = "A Lyrics button on songs; lines follow the music",
                            checked = preferences.syncedLyrics,
                            onCheckedChange = onToggleSyncedLyrics,
                            testTag = "setting_synced_lyrics_switch",
                            learnMore = { showLyricsInfo = true }
                        )
                        SettingDivider()
                        // Off or a time, chosen in a sheet (StillWatchingSheet, below).
                        SettingValueRow(
                            icon = Icons.Default.Timer,
                            title = "Ask if I'm still watching",
                            subtitle = "Pauses if nobody answers within a minute",
                            value = durationLabel(preferences.stillWatchingMinutes),
                            active = preferences.stillWatchingMinutes > 0,
                            onClick = { showStillWatching = true },
                            testTag = "setting_still_watching_row"
                        )
                        SettingDivider()
                        SettingValueRow(
                            icon = Icons.Default.Bedtime,
                            title = "Sleep timer",
                            subtitle = "Pause after a set time or at the end of the video or song",
                            value = when {
                                sleepLabel.isBlank() -> "Off"
                                sleepLabel == "end" -> "End"
                                else -> sleepLabel
                            },
                            active = sleepLabel.isNotBlank(),
                            onClick = onOpenSleepTimer,
                            testTag = "setting_sleep_timer_row"
                        )
                        SettingDivider()
                        SettingValueRow(
                            icon = Icons.Default.Speed,
                            title = "Playback speed",
                            subtitle = if (preferences.rememberSpeedAcrossVideos) "Same for every video" else "Back to 1.0x for each new video",
                            value = formatSpeedBadge(preferences.playbackSpeed),
                            active = true,
                            onClick = onOpenSpeedSheet,
                            testTag = "setting_open_speed_row"
                        )
                        SettingDivider()
                        // Both choices in one sheet, as YouTube's own quality preferences; the
                        // description is the value (too long for the row's end).
                        SettingRow(
                            icon = Icons.Default.HighQuality,
                            title = "Playback quality",
                            subtitle = VideoQuality.settingText(preferences.qualityWifi, preferences.qualityMobile),
                            modifier = Modifier
                                .clickable(role = Role.Button, onClick = { showVideoQuality = true })
                                .testTag("setting_video_quality_row")
                        )
                    }
                }

                item {
                    SettingsSectionCard(title = "Appearance") {
                        // Its own icon: the sleep timer has the moon.
                        SettingRow(title = "Theme", icon = Icons.Default.Contrast)
                        SettingBlock {
                            // "Match device" gets more room (it wrapped on a 360 dp phone); all as high as the highest.
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)
                            ) {
                                listOf(
                                    ThemeMode.SYSTEM to "Match device",
                                    ThemeMode.LIGHT to "Light",
                                    ThemeMode.DARK to "Dark"
                                ).forEach { (mode, label) ->
                                    val selected = preferences.themeMode == mode
                                    ChoiceChip(
                                        label = label,
                                        selected = selected,
                                        modifier = Modifier
                                            .weight(if (mode == ThemeMode.SYSTEM) 1.5f else 1f)
                                            .fillMaxHeight()
                                            .selectable(selected = selected, role = Role.RadioButton) { onSetThemeMode(mode) }
                                            .testTag("setting_theme_$mode")
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    DownloadsCard(
                        preferences = preferences,
                        onSetSmartSize = onSetSmartSize,
                        onRefreshSmart = onRefreshSmart,
                        onToggleUpNextCache = onToggleUpNextCache
                    )
                }

                item {
                    ListenBrainzSettingsCard(
                        enabled = preferences.listenBrainzEnabled,
                        nowPlaying = preferences.listenBrainzNowPlaying,
                        state = listenBrainz,
                        onToggle = onToggleListenBrainz,
                        onToggleNowPlaying = onToggleListenBrainzNowPlaying,
                        onCheckToken = onCheckListenBrainzToken,
                        onRemoveToken = onRemoveListenBrainzToken
                    )
                }

                item {
                    AskSettingsCard(
                        enabled = preferences.askEnabled,
                        hasKey = geminiHasKey,
                        keyStatus = geminiKeyStatus,
                        language = preferences.askLanguage,
                        onToggle = onToggleAsk,
                        onSaveKey = onSaveGeminiKey,
                        onCheckKey = onCheckGeminiKey,
                        onOpenLanguage = { showAskLanguage = true }
                    )
                }

                item {
                    FiltersCard(
                        channels = preferences.blockedChannels,
                        words = preferences.wordFilters,
                        skipAiShorts = preferences.skipAiShorts,
                        onUnblock = onUnblockChannel,
                        onAddWord = onAddWordFilter,
                        onRemoveWord = onRemoveWordFilter,
                        onToggleSkipAiShorts = onToggleSkipAiShorts
                    )
                }

                item {
                    // The week's numbers are in Diagnostics (recStatsLines).
                    SettingsSectionCard(title = "Recommendations") {
                        SettingNote("Home and Music are picked on this phone from what you play, without an account")
                        if (hiddenChannels > 0) {
                            SettingDivider()
                            SettingRow(
                                icon = Icons.Default.VisibilityOff,
                                title = "Hidden channels",
                                subtitle = "$hiddenChannels hidden with \"Don't recommend channel\"",
                                trailing = {
                                    SettingTextAction(
                                        text = "Show again",
                                        onClick = onShowHiddenChannels,
                                        modifier = Modifier.testTag("show_hidden_channels")
                                    )
                                }
                            )
                        }
                    }
                }

                item {
                    SubscriptionsSettingsCard(
                        enabled = preferences.uploadAlertsEnabled,
                        ui = uploadAlerts,
                        onToggle = onToggleUploadAlerts,
                        onOpenNotificationSettings = onOpenNotificationSettings
                    )
                }

                item {
                    SettingsSectionCard(title = "Backup & restore") {
                        SettingRow(
                            icon = Icons.Default.ImportExport,
                            title = "Backup file",
                            subtitle = "Your library, history and settings in one file, for a new phone"
                        )
                        SettingBlock {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(onClick = onExportBackup, modifier = Modifier.weight(1f).testTag("backup_export")) {
                                    Text("Export", modifier = Modifier.flareTint())
                                }
                                OutlinedButton(onClick = onImportBackup, modifier = Modifier.weight(1f).testTag("backup_import")) {
                                    Text("Import", modifier = Modifier.flareTint())
                                }
                            }
                        }
                        SettingDivider()
                        SettingSwitchRow(
                            icon = Icons.Default.Backup,
                            title = "Daily backup",
                            subtitle = if (preferences.autoBackupFolder.isBlank()) "Choose a folder once"
                            else "To ${BackupFolder.displayName(preferences.autoBackupFolder).substringAfterLast('/')}" +
                                (if (preferences.lastAutoBackupAt > 0) " · ${formatAgo(preferences.lastAutoBackupAt)}" else "") +
                                " · newest ${BackupFolder.KEEP} kept",
                            checked = preferences.autoBackupEnabled && preferences.autoBackupFolder.isNotBlank(),
                            onCheckedChange = { on ->
                                if (on && preferences.autoBackupFolder.isBlank()) onChooseBackupFolder() else onToggleAutoBackup(on)
                            },
                            testTag = "backup_auto_switch"
                        )
                        if (preferences.autoBackupFolder.isNotBlank()) {
                            SettingActions {
                                TextButton(onClick = onChooseBackupFolder) { Text("Change folder", modifier = Modifier.flareTint()) }
                                TextButton(onClick = onBackupNow) { Text("Back up now", modifier = Modifier.flareTint()) }
                            }
                        }
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Default.FileUpload,
                            title = "Import",
                            subtitle = importStatus ?: "From Google Takeout, NewPipe, LibreTube, FreeTube and similar apps",
                            modifier = Modifier
                                .clickable(role = Role.Button, enabled = importStatus == null, onClick = onImport)
                                .testTag("setting_import_row")
                        )
                        SettingDivider()
                        SettingRow(
                            icon = Icons.Default.SaveAlt,
                            title = "Export subscriptions for NewPipe",
                            subtitle = "A file NewPipe, Tubular, PipePipe, LibreTube and FreeTube can import",
                            modifier = Modifier
                                .clickable(role = Role.Button, onClick = onExportNewPipe)
                                .testTag("setting_export_newpipe_row")
                        )
                    }
                }

                item {
                    AppUpdateCard(
                        state = updateState,
                        checksOn = preferences.updateChecks,
                        onToggleChecks = onToggleUpdateChecks,
                        nightlyOn = preferences.nightlyUpdates,
                        onToggleNightly = onToggleNightlyUpdates,
                        onCheckNow = onCheckForUpdates,
                        onUpdate = onStartUpdate,
                        onDismissNotice = onDismissNotice
                    )
                }

                item {
                    SyncSettingsCard(
                        state = sync,
                        customServerUrl = preferences.syncServerUrl,
                        buildServerUrl = BuildConfig.SYNC_URL,
                        actions = syncActions,
                        continueOffers = preferences.continueOffers
                    )
                }

                item {
                    DiagnosticsCard(
                        lastStart = lastStart,
                        qualityLine = qualityLine,
                        lyricsLine = lyricsLine,
                        pipStats = pipStats,
                        tapFixes = tapFixes,
                        autoplay = autoplayDiagnostics,
                        upNext = upNextStats,
                        fallback = fallbackDiagnostics,
                        recStats = recStats,
                        askTrace = askTrace,
                        recentBlocked = recentBlocked,
                        sync = sync,
                        crashes = crashState,
                        // The Copy header's settings line (never the post box or keys).
                        settingsLine = AppReport.settingsLine(preferences, sync.on),
                        updatesLine = AppReport.updatesLine(preferences),
                        showStartTime = preferences.showStartTime,
                        onToggleShowStartTime = onToggleShowStartTime,
                        botChecks = botChecks,
                        sponsor = sponsorDiagnostics,
                        subscriptions = uploadAlerts.diagnostics(preferences.uploadAlertsEnabled)
                    )
                }
            }
        }
    }

    // Upload alerts could not be turned on: only Android's settings can allow notifications now.
    if (uploadAlerts.blockedDialog) {
        AlertDialog(
            onDismissRequest = onDismissUploadAlertsDialog,
            title = { Text("Notifications are off") },
            text = { Text(UPLOAD_ALERTS_BLOCKED_TEXT) },
            confirmButton = {
                TextButton(onClick = onOpenNotificationSettings, modifier = Modifier.testTag("upload_alerts_open_settings")) {
                    Text("Open settings")
                }
            },
            dismissButton = { TextButton(onClick = onDismissUploadAlertsDialog) { Text("Not now") } }
        )
    }

    if (showStillWatching) {
        StillWatchingSheet(
            minutes = preferences.stillWatchingMinutes,
            onSelect = onSetStillWatching,
            onDismiss = { showStillWatching = false }
        )
    }
    if (showLyricsInfo) InfoDialog(title = "Synced lyrics", text = LYRICS_INFO_TEXT, onDismiss = { showLyricsInfo = false })
    if (showSponsorBlock) {
        SponsorBlockSheet(
            enabled = preferences.sponsorSkipEnabled,
            modes = preferences.sponsorModes,
            onToggle = onToggleSponsorSkip,
            onSetMode = onSetSponsorMode,
            onDismiss = { showSponsorBlock = false }
        )
    }
    if (showDislikeInfo) {
        InfoDialog(title = "Show dislike count", text = RETURN_DISLIKE_INFO_TEXT, onDismiss = { showDislikeInfo = false })
    }
    // Outside the list, as the still-watching sheet: an item scrolled away would take it along.
    if (showAskLanguage) {
        AskLanguageSheet(
            language = preferences.askLanguage,
            onSelect = onSetAskLanguage,
            onDismiss = { showAskLanguage = false }
        )
    }
    if (showVideoQuality) {
        VideoQualitySheet(
            wifi = preferences.qualityWifi,
            mobile = preferences.qualityMobile,
            onSelect = onSetVideoQuality,
            onDismiss = { showVideoQuality = false }
        )
    }
}

/** "Learn more" for "Show dislike count": who is asked, what it learns, how good the numbers are. */
internal const val RETURN_DISLIKE_INFO_TEXT =
    "YouTube hides dislike counts. When this is on, StreamShield asks Return YouTube Dislike " +
        "(returnyoutubedislikeapi.com) for an estimate each time you open a video or Short. The estimate " +
        "is made from votes by people with their extension, so it can be off, mostly for new or small videos. " +
        "Video pages also show YouTube's own like count next to Like when there is room (the dislike " +
        "count comes first).\n\n" +
        "The service learns the video's id and your phone's internet address; no account, nothing else is " +
        "sent, and your own likes and dislikes are never sent. Counts are kept on the phone for an hour. " +
        "Off by default."

/** A choice among a few (theme, smart download size, SponsorBlock's modes); the chosen one in the logo's colours. */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, modifier: Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.then(if (selected) Modifier.flareBackground(RoundedCornerShape(12.dp)) else Modifier)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)) {
            // The gradient spans the label itself.
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                modifier = if (selected) Modifier.flareTint() else Modifier
            )
        }
    }
}

/** One list's last week and what its ranking learned, in plain words (Diagnostics). */
internal fun recStatsLines(s: RecStats, music: Boolean): List<String> = buildList {
    val most = if (music) "mostly played" else "mostly watched"
    val new = if (music) "by new artists" else "from new channels"
    add(
        "Last 7 days: ${s.shown} shown · ${s.opened} opened · ${s.good} $most" +
            (if (s.goodNew > 0) " (${s.goodNew} $new)" else "") + "."
    )
    if (s.leftAtOnce > 0) add("${s.leftAtOnce} left within seconds (now suggested less).")
    dislikesLine(s.dislikes, music)?.let(::add)
    if (s.playShare >= 0) {
        add("${Math.round(s.playShare * 100)}% of your ${if (music) "listening" else "watch time"} started here.")
    }
    add(
        if (s.learning) "Learning: ${s.learnedFrom} picks, ${s.learnedGood} good" +
            (if (s.learnedAt > 0) " · updated ${formatAgo(s.learnedAt)}." else ".")
        else "Learning starts after ${RecRanker.MIN_ROWS} picks (${s.learnedFrom} so far)."
    )
}

/**
 * How dislikes acted on the list when it was last made, counts only (the measure of the softer
 * dislikes: a channel is lowered by its dislikes and left out of new suggestions only after 2;
 * for Home a disliked Short counts half, ForYouRule version 8); null before a list has counted them.
 */
internal fun dislikesLine(d: DislikeCounts?, music: Boolean): String? {
    d ?: return null
    val what = if (music) "artist" else "channel"
    val rule = if (music) "2 or more dislikes" else "2 or more dislikes, a Short counts half"
    return "Dislikes at the last update: ${d.lowered} $what${if (d.lowered == 1) "" else "s"} lowered, " +
        "${d.leftOut} left out ($rule)."
}

/**
 * Subscriptions: "New upload alerts" for starred channels (off by default). The switch is on only
 * while alerts can work; with notifications turned off in Android it says so and links there.
 */
@Composable
private fun SubscriptionsSettingsCard(
    enabled: Boolean,
    ui: UploadAlertsUi,
    onToggle: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    var info by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = "Subscriptions") {
        SettingSwitchRow(
            icon = Icons.Default.NotificationsActive,
            title = "New upload alerts",
            subtitle = ui.subtitle(enabled),
            checked = ui.checked(enabled),
            onCheckedChange = onToggle,
            testTag = "setting_upload_alerts",
            actionLink = if (ui.blocked(enabled)) "Open settings" else null,
            onActionLink = onOpenNotificationSettings,
            learnMore = { info = true }
        )
    }
    if (info) InfoDialog(title = "New upload alerts", text = UPLOAD_ALERTS_INFO_TEXT, onDismiss = { info = false })
}

/** "Learn more" for upload alerts: what is checked, how often, what it costs, Android's limits. */
internal const val UPLOAD_ALERTS_INFO_TEXT =
    "About once an hour while your phone is on Wi-Fi, StreamShield reads the public upload feed of each " +
        "channel you starred in Subscriptions and tells you about new videos. Shorts and videos you've already " +
        "opened are skipped. Nothing else leaves your phone, and alerts start from when you turn them on.\n\n" +
        "Checks use Wi-Fi only, never mobile data. Each one reads about 6 KB per starred channel: roughly " +
        "5 MB of Wi-Fi a month for each one. While YouTube's feeds are down, a check reads the starred " +
        "channels' video pages instead (about 11 KB each), at most every 3 hours.\n\n" +
        "Android decides when background work runs: checks wait while the phone sleeps or is off Wi-Fi, and " +
        "an app you rarely open is checked less often."

/** "Learn more" for synced lyrics: who is asked, what they see, when, and what stays on the phone. */
internal const val LYRICS_INFO_TEXT =
    "When you open Lyrics on a song, StreamShield asks LRCLIB (lrclib.net, a free community lyrics " +
        "service) for them, sending the song's title, artist and length and the app's name and version. " +
        "LRCLIB sees your IP address but no account, cookie or ID. If LRCLIB has no timed lyrics, YouTube " +
        "Music is asked, signed out, as for the app's other music lists (about 150 KB).\n\n" +
        "Nothing is asked for songs whose lyrics you don't open, except once when a song finishes " +
        "downloading, so its lyrics also work without a connection.\n\n" +
        "Lyrics are kept on this phone for up to 600 songs (a download's go when it is deleted). They are " +
        "not in backups or sync."

/** The dialog when alerts cannot be turned on because Android blocks the app's notifications. */
internal const val UPLOAD_ALERTS_BLOCKED_TEXT =
    "Turn on notifications for StreamShield in Android settings to get alerts for new uploads."

/** Smart download size and refresh, the up-next cache, and the remembered download qualities. */
@Composable
private fun DownloadsCard(
    preferences: ShieldPreferencesState,
    onSetSmartSize: (Int) -> Unit,
    onRefreshSmart: () -> Unit,
    onToggleUpNextCache: (Boolean) -> Unit
) {
    var upNextInfo by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = "Downloads") {
        SettingRow(
            icon = Icons.Default.AutoAwesome,
            title = "Smart downloads",
            subtitle = "A mix of your music, updated daily on Wi-Fi while charging"
        )
        SettingBlock(bottom = if (preferences.smartSizeMb > 0) 0.dp else SettingRowSpec.PadVertical) {
            SmartDownloads.SIZE_OPTIONS_MB.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { mb ->
                        ChoiceChip(
                            label = sizeLabel(mb),
                            selected = preferences.smartSizeMb == mb,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSetSmartSize(mb) }
                                .testTag("smart_size_$mb")
                        )
                    }
                }
            }
            Text(
                buildString {
                    if (preferences.smartSizeMb > 0) {
                        append("≈ ${SmartDownloads.estimatedSongs(preferences.smartSizeMb)} songs")
                    } else {
                        append("Off")
                    }
                    if (preferences.lastSmartRefreshAt > 0) append(" · updated ${formatAgo(preferences.lastSmartRefreshAt)}")
                    if (preferences.smartSummary.isNotBlank()) append(": ${preferences.smartSummary}")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (preferences.smartSizeMb > 0) {
            SettingActions {
                TextButton(onClick = onRefreshSmart, modifier = Modifier.testTag("smart_refresh_now")) {
                    Text("Update now (Wi-Fi)", modifier = Modifier.flareTint())
                }
            }
        }
        SettingDivider()
        SettingSwitchRow(
            icon = Icons.Default.CloudOff,
            title = "Keep next songs ready",
            subtitle = "Saves the next ${UpNextCache.WINDOW} songs for when the signal drops",
            checked = preferences.upNextCacheEnabled,
            onCheckedChange = onToggleUpNextCache,
            testTag = "setting_up_next_cache_switch",
            learnMore = { upNextInfo = true }
        )
    }
    if (upNextInfo) {
        InfoDialog(title = "Keep next songs ready", text = upNextInfoText(), onDismiss = { upNextInfo = false })
    }
}

/** "Learn more" for the up-next cache, from its own limits. */
internal fun upNextInfoText(): String =
    "While YouTube Music plays, its next ${UpNextCache.WINDOW} songs are saved, also on mobile data, so they " +
        "keep playing if the connection drops. They are kept in the app's cache, at most " +
        "${UpNextCache.CAP_BYTES / (1024 * 1024)} MB, and cleared when you swipe the app away. " +
        "Your downloaded songs play without a connection either way."

private fun sizeLabel(mb: Int): String = when {
    mb <= 0 -> "Off"
    mb >= 1024 -> "${mb / 1024} GB"
    else -> "$mb MB"
}

/** Playback interruptions seen in picture-in-picture (shown in Diagnostics). */
data class PipStats(val refusedPauses: Int, val systemPauses: Int, val stalls: Int)

/** One line of Diagnostics: drawn on screen, and copied as text by its Copy button. */
internal sealed interface DiagnosticItem {
    /** A small heading over the lines after it. */
    data class Heading(val text: String) : DiagnosticItem
    /** A label with its value at the end of the line. */
    data class Value(val label: String, val value: String) : DiagnosticItem
    /** A line of its own: [strong] for a video's title; [oneLine] is cut on screen, copied whole. */
    data class Line(val text: String, val strong: Boolean = false, val oneLine: Boolean = false) : DiagnosticItem
    /** A button that copies [text] (a crash report); on screen only, not in the copied text. */
    data class Copy(val label: String, val text: String, val tag: String) : DiagnosticItem
}

/**
 * Everything Diagnostics shows: how the last video started (helps tell ad-related delays from
 * other ones), picture-in-picture, missed taps, background autoplay, the up-next cache and
 * downloaded songs, the recommendation lists' week, the last Ask answers, crashes (the reports
 * kept on this phone and Android's own records) and recently blocked requests. The first item is
 * always the "Last video start" heading.
 */
internal fun diagnosticItems(
    lastStart: StartDiagnostics?,
    pipStats: PipStats = PipStats(0, 0, 0),
    tapFixes: Pair<Int, String> = 0 to "",
    autoplay: AutoplayDiagnostics = AutoplayDiagnostics(),
    upNext: UpNextCache.Stats = UpNextCache.Stats(),
    fallback: FallbackDiagnostics = FallbackDiagnostics(),
    recStats: Pair<RecStats, RecStats>? = null,
    askTrace: List<String> = emptyList(),
    recentBlocked: List<String> = emptyList(),
    sync: SyncUiState = SyncUiState(),
    crashes: CrashState = CrashState(),
    botChecks: BotCheckStats = BotCheckStats(),
    /** The last video's quality, asked and actual ([VideoQuality.diagnosticsLine]). */
    quality: String? = null,
    sponsor: SponsorDiagnostics? = null,
    /** The subscriptions' state and the last upload alert check ([UploadAlertsUi.diagnostics]). */
    subscriptions: List<Pair<String, String>> = emptyList(),
    /** The last lyrics lookup: what it found, from where, how long, each request's answer. */
    lyrics: String? = null
): List<DiagnosticItem> = buildList {
    fun seconds(ms: Int, missing: String = "?") =
        if (ms >= 0) String.format(Locale.US, "%.1f s", ms / 1000.0) else missing
    fun clock(at: Long) = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(at))

    add(DiagnosticItem.Heading("Last video start"))
    if (lastStart == null) {
        add(DiagnosticItem.Line("Play a video to see its start time."))
    } else {
        add(DiagnosticItem.Line(lastStart.title.ifBlank { "Last video" }, strong = true, oneLine = true))
        // A long gap between these two means the player waited; a slow first one means the
        // page / network was slow.
        add(DiagnosticItem.Value("Video data", seconds(lastStart.loadMs)))
        add(DiagnosticItem.Value("Playing", seconds(lastStart.startMs)))
        if (lastStart.freshLoad) {
            // A video page loaded from the app (its lists, a link): when YouTube's page was
            // ready, timed from the page's start like the two lines above. A video playing
            // long before its controls and list are drawn shows up here.
            add(DiagnosticItem.Value("Scripts ready", seconds(lastStart.domMs, "not seen")))
            add(DiagnosticItem.Value("Controls ready", seconds(lastStart.controlsMs, "not seen")))
            add(DiagnosticItem.Value("Title and list", seconds(lastStart.pageMs, "not seen")))
            if (lastStart.tapToPageMs >= 0) add(DiagnosticItem.Value("Tap to page start", seconds(lastStart.tapToPageMs)))
        }
        // Opened from the app: timed by the app from the tap, the same way for a loaded page and
        // a video opened inside the page (the lines above count from the page's start for one,
        // from the tap for the other).
        if (lastStart.tapToPlayingMs >= 0) add(DiagnosticItem.Value("Tap to playing", seconds(lastStart.tapToPlayingMs)))
        if (lastStart.tapToFrameMs >= 0) add(DiagnosticItem.Value("Tap to first frame", seconds(lastStart.tapToFrameMs)))
        if (lastStart.appOpenMs >= 0) {
            add(DiagnosticItem.Value("App open (at tap)", String.format(Locale.US, "%.0f s", lastStart.appOpenMs / 1000.0)))
        }
        add(DiagnosticItem.Value("Ad blocking", if (lastStart.adBlockEnabled) "on" else "off"))
        add(DiagnosticItem.Value("Ads removed", lastStart.adsPruned.toString()))
        add(DiagnosticItem.Value("Time in ad state", if (lastStart.adMs > 0) seconds(lastStart.adMs) else "none"))
        add(DiagnosticItem.Value("Skipped 17 s timers", lastStart.timersBoosted.toString()))
    }
    // Settings → Playback → Playback quality at work: what the app asked, what YouTube fetches and
    // the picture's size (YouTube may name a quality before its picture arrives).
    if (quality != null) add(DiagnosticItem.Value("Playback quality", quality))
    // The last video SponsorBlock was asked about (also a song): what it marked and what was skipped.
    if (sponsor != null) add(DiagnosticItem.Value("SponsorBlock", sponsor.summary()))
    if (!lyrics.isNullOrBlank()) add(DiagnosticItem.Value("Lyrics (last lookup)", lyrics))
    if (pipStats.refusedPauses > 0 || pipStats.systemPauses > 0 || pipStats.stalls > 0) {
        add(DiagnosticItem.Value("PiP: page pauses refused", pipStats.refusedPauses.toString()))
        add(DiagnosticItem.Value("PiP: system pauses", pipStats.systemPauses.toString()))
        add(DiagnosticItem.Value("PiP: stalls", pipStats.stalls.toString()))
    }
    if (tapFixes.first > 0) {
        add(DiagnosticItem.Value("Missed taps fixed", tapFixes.first.toString()))
        add(DiagnosticItem.Value("Covering the button", tapFixes.second.ifBlank { "?" }))
    }
    if (botChecks.count > 0) add(DiagnosticItem.Value("YouTube bot checks", "${botChecks.count}, last at ${clock(botChecks.lastAt)}"))
    if (autoplay.method.isNotBlank()) {
        val how = when (autoplay.method) {
            "page" -> "opened the next video"
            "queue" -> "YouTube Music's next track"
            "player" -> "the page's next track"
            "none" -> "nothing to play next"
            "app" -> "back from downloaded songs"
            "app queue" -> "the next video in the queue"
            else -> autoplay.method
        }
        add(DiagnosticItem.Value("Background autoplay (${clock(autoplay.methodAt)})", how))
    }
    if (autoplay.gapResult.isNotBlank()) add(DiagnosticItem.Value("Background next-video gap", autoplay.gapResult))
    if (upNext.songs > 0 || upNext.fetched > 0 || upNext.failed > 0) {
        add(
            DiagnosticItem.Value(
                "Next songs saved",
                String.format(Locale.US, "%d songs, %.1f MB", upNext.songs, upNext.bytes / (1024.0 * 1024.0))
            )
        )
        add(DiagnosticItem.Value("Saved / failed", "${upNext.fetched} / ${upNext.failed}"))
    }
    if (fallback.at > 0) {
        add(
            DiagnosticItem.Value(
                "Switched to downloads (${clock(fallback.at)})",
                fallback.reason + (if (fallback.songs > 0) ", ${fallback.songs} songs" else "")
            )
        )
        if (fallback.stopped.isNotBlank()) add(DiagnosticItem.Value("Downloads stopped", fallback.stopped))
        if (fallback.back.isNotBlank()) add(DiagnosticItem.Value("Back to YouTube Music", fallback.back))
    }
    recStats?.let { (home, music) ->
        add(DiagnosticItem.Heading("Recommendations: Home"))
        recStatsLines(home, music = false).forEach { add(DiagnosticItem.Line(it)) }
        add(DiagnosticItem.Heading("Recommendations: Music (Quick picks)"))
        recStatsLines(music, music = true).forEach { add(DiagnosticItem.Line(it)) }
    }
    if (askTrace.isNotEmpty()) {
        add(DiagnosticItem.Heading("Ask: last answers"))
        askTrace.forEach { add(DiagnosticItem.Line(it)) }
    }
    if (subscriptions.isNotEmpty()) {
        add(DiagnosticItem.Heading("Subscriptions"))
        subscriptions.forEach { (label, value) -> add(DiagnosticItem.Value(label, value)) }
    }
    if (sync.on) {
        add(DiagnosticItem.Heading("Library sync"))
        add(DiagnosticItem.Value("Last synced", if (sync.lastSyncedAt > 0) formatAgo(sync.lastSyncedAt) else "never"))
        add(DiagnosticItem.Value("Changes waiting to be sent", sync.pending.toString()))
        add(DiagnosticItem.Value("Other devices heard from", sync.otherDevices.size.toString()))
        // Batches that could not be opened (damaged, or another library's key): SPEC 7.
        add(DiagnosticItem.Value("Damaged batches skipped", sync.skippedBatches.toString()))
        sync.error?.let { add(DiagnosticItem.Value("Last error", it)) }
        if (sync.newerVersionSeen) add(DiagnosticItem.Line("A newer version of StreamShield is syncing; some changes wait for an update."))
        // SPEC 4: a library that needs more than 4 parts sends no snapshot (changes still sync).
        if (sync.snapshotTooLargeAt > 0) add(DiagnosticItem.Value("Library too big for a snapshot", formatAgo(sync.snapshotTooLargeAt)))
    }
    if (crashes.reports.isNotEmpty()) {
        // Kept on this phone only (diagnostics/CrashReports.kt); the newest can be copied whole.
        add(DiagnosticItem.Heading("Crash reports on this phone"))
        crashes.reports.forEach { add(DiagnosticItem.Line("${CrashReports.shortTime(it.at)} · ${it.summary}", oneLine = true)) }
        add(DiagnosticItem.Copy("Copy last report", crashes.reports.first().text, "diagnostics_copy_crash"))
    }
    if (crashes.exits.isNotEmpty()) {
        // Android 11+: how the app's process ended lately, the notable kinds only.
        add(DiagnosticItem.Heading("App stops recorded by Android"))
        crashes.exits.forEach { add(DiagnosticItem.Line(CrashReports.exitLine(it), oneLine = true)) }
    }
    if (recentBlocked.isNotEmpty()) {
        add(DiagnosticItem.Heading("Recently blocked"))
        recentBlocked.take(8).forEach { add(DiagnosticItem.Line(it, oneLine = true)) }
    }
}

/** Diagnostics as plain text, to share: [header], then one line per item, headings set apart. */
internal fun diagnosticsText(header: String, items: List<DiagnosticItem>): String = buildString {
    append(header)
    items.forEach { item ->
        when (item) {
            is DiagnosticItem.Heading -> append("\n\n").append(item.text)
            is DiagnosticItem.Value -> append('\n').append(item.label).append(": ").append(item.value)
            is DiagnosticItem.Line -> append('\n').append(item.text)
            is DiagnosticItem.Copy -> Unit
        }
    }
}

/**
 * Diagnostics, last in Settings and folded into one row: the "Show start time" switch and the
 * numbers above ([diagnosticItems]), with Copy so they can be shared from the phone.
 *
 * Being the last item, it opens below the bottom of the screen: a list keeps its place, so the
 * card grew out of sight and the tap seemed to do nothing but turn the chevron. Opening it
 * therefore scrolls the card into view (all of it, or its top when it is taller than the
 * screen). The numbers fade in at full height rather than unfolding, so the list can scroll to
 * them at once: a scroll that runs into the end of a still-growing list is cut short.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiagnosticsCard(
    lastStart: StartDiagnostics?,
    qualityLine: String?,
    lyricsLine: String?,
    pipStats: PipStats,
    tapFixes: Pair<Int, String>,
    autoplay: AutoplayDiagnostics,
    upNext: UpNextCache.Stats,
    fallback: FallbackDiagnostics,
    recStats: Pair<RecStats, RecStats>?,
    askTrace: List<String>,
    recentBlocked: List<String>,
    sync: SyncUiState,
    crashes: CrashState,
    settingsLine: String,
    /** The Copy header's "Updates:" line (AppReport.updatesLine). */
    updatesLine: String,
    showStartTime: Boolean,
    onToggleShowStartTime: (Boolean) -> Unit,
    botChecks: BotCheckStats = BotCheckStats(),
    sponsor: SponsorDiagnostics? = null,
    subscriptions: List<Pair<String, String>> = emptyList()
) {
    var open by rememberSaveable { mutableStateOf(false) }
    // Counts taps that opened the card. Not saved: a card still open when it is scrolled back
    // to (composed again) must not pull the list to itself.
    var opened by remember { mutableIntStateOf(0) }
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(opened) {
        if (opened == 0) return@LaunchedEffect
        // This starts after the composition that added the numbers; a frame later they are
        // laid out, and the card's size includes them.
        withFrameNanos {}
        if (open) requester.bringIntoView()
    }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "diagnosticsChevron")
    SettingsSectionCard(title = null, modifier = Modifier.bringIntoViewRequester(requester)) {
        SettingRow(
            icon = Icons.Default.Analytics,
            title = "Diagnostics",
            subtitle = "Start times and other numbers",
            modifier = Modifier
                .clickable(role = Role.Button, onClickLabel = if (open) "Collapse" else "Expand") {
                    open = !open
                    if (open) opened++
                }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                .testTag("settings_diagnostics_row"),
            trailing = {
                Icon(
                    Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(turn)
                )
            }
        )
        AnimatedVisibility(
            visible = open,
            // Full height at once (see above); closing still folds it away.
            enter = fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                SettingDivider()
                SettingSwitchRow(
                    icon = Icons.Default.AvTimer,
                    title = "Show start time",
                    subtitle = "A note when a video starts: how long it took, ads removed",
                    checked = showStartTime,
                    onCheckedChange = onToggleShowStartTime,
                    testTag = "setting_show_start_time_switch"
                )
                SettingFullDivider()
                DiagnosticsData(
                    diagnosticItems(
                        lastStart, pipStats, tapFixes, autoplay, upNext, fallback, recStats, askTrace, recentBlocked, sync, crashes,
                        botChecks = botChecks, quality = qualityLine, sponsor = sponsor, subscriptions = subscriptions,
                        lyrics = lyricsLine
                    ),
                    settingsLine = settingsLine,
                    updatesLine = updatesLine
                )
            }
        }
    }
}

/**
 * The numbers, across the card (they need the width): not on the rows' text column. The first
 * heading shares its line with Copy, which copies them under a header saying which build, phone,
 * Android and WebView they come from and which builds the phone takes ([AppReport.header], with
 * [settingsLine] and [updatesLine]).
 */
@Composable
private fun DiagnosticsData(items: List<DiagnosticItem>, settingsLine: String, updatesLine: String) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxWidth().padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge, bottom = 8.dp)) {
        val first = items.firstOrNull() as? DiagnosticItem.Heading
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = first?.text.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            SettingTextAction(
                text = "Copy",
                onClick = {
                    fun copy(info: AppInfo) {
                        clipboard.setText(AnnotatedString(diagnosticsText(AppReport.diagnosticsHeader(info, settingsLine, updatesLine), items)))
                        // Android 13 and later show their own note when something is copied.
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Diagnostics copied", Toast.LENGTH_SHORT).show()
                    }
                    // Usually worked out at start (the ViewModel warms it up). If not yet, the
                    // package manager calls go off the main thread and the copy follows.
                    val cached = AppReport.cachedInfo()
                    if (cached != null) {
                        copy(cached)
                    } else {
                        scope.launch { copy(withContext(Dispatchers.IO) { AppReport.info(context) }) }
                    }
                },
                modifier = Modifier.testTag("diagnostics_copy")
            )
        }
        items.drop(if (first != null) 1 else 0).forEach { item ->
            when (item) {
                is DiagnosticItem.Heading -> {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                is DiagnosticItem.Value -> DiagnosticLine(item.label, item.value)
                is DiagnosticItem.Copy -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    SettingTextAction(
                        text = item.label,
                        onClick = {
                            clipboard.setText(AnnotatedString(item.text))
                            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Report copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag(item.tag)
                    )
                }
                is DiagnosticItem.Line -> Text(
                    text = item.text,
                    style = if (item.strong) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                    maxLines = if (item.oneLine) 1 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    // A long value (the video quality line) goes under its label: in the row it took the whole
    // width, the label was left none and grew one letter per line, a tall empty gap (emulator,
    // December 2026).
    if (value.length > LONG_DIAGNOSTIC_VALUE) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(text = value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        }
        return
    }
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(text = value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
}

/** Diagnostics values longer than this (characters) go under their label ([DiagnosticLine]). */
private const val LONG_DIAGNOSTIC_VALUE = 28

/** The short line about what Ask sends; the rest is behind "Learn more" ([ASK_INFO_TEXT]). */
internal const val ASK_DATA_NOTE = "Your questions and the video's details go to Google"

/** "Learn more" under the Ask card's note: cost, what is sent, its use, limits, where the key is. */
internal const val ASK_INFO_TEXT =
    "• Free: nothing can be charged unless you set up billing in Google AI Studio. Past the free limits, Gemini asks you to wait.\n" +
        "• Sent to Google: your questions and the video's title, channel, description and captions (its link when it has none, so Gemini can watch it).\n" +
        "• On the free tier, Google may use what you send to improve its products.\n" +
        "• Daily limits: a set number of questions, and up to 8 hours of videos without captions.\n" +
        "• Your key stays on this phone and is not in backups."

/**
 * Ask about videos (optional, off by default): the switch, and while it is on the user's own
 * Gemini key (masked; kept on this phone, see GeminiKeyStore), a check, the page where a free key
 * is made, and a line on what is sent, with the rest behind "Learn more".
 */
@Composable
private fun AskSettingsCard(
    enabled: Boolean,
    hasKey: Boolean,
    keyStatus: String,
    language: String,
    onToggle: (Boolean) -> Unit,
    onSaveKey: (String) -> Unit,
    onCheckKey: () -> Unit,
    onOpenLanguage: () -> Unit
) {
    val context = LocalContext.current
    var info by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = "Ask") {
        SettingSwitchRow(
            // The ✦ of the button under videos, in the logo's gradient as every row icon.
            icon = AskSparkleIcon,
            title = "Ask about videos",
            subtitle = "Summaries, quizzes and answers by Gemini",
            checked = enabled,
            onCheckedChange = onToggle,
            testTag = "setting_ask_switch"
        )
        if (enabled) {
            var key by rememberSaveable { mutableStateOf("") }
            var show by remember { mutableStateOf(false) }
            SettingBlock(bottom = 4.dp) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    singleLine = true,
                    label = { Text(if (hasKey) "Gemini key (saved)" else "Gemini API key") },
                    placeholder = { Text(if (hasKey) "Paste a new key" else "Paste your key") },
                    visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None
                    else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password
                    ),
                    trailingIcon = {
                        IconButton(onClick = { show = !show }) {
                            Icon(
                                if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (show) "Hide key" else "Show key"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("gemini_key_input")
                )
            }
            SettingActions {
                TextButton(
                    onClick = {
                        onSaveKey(key)
                        key = ""
                        show = false
                    },
                    enabled = key.isNotBlank(),
                    modifier = Modifier.testTag("gemini_key_save")
                ) { Text("Save key", modifier = if (key.isNotBlank()) Modifier.flareTint() else Modifier) }
                if (hasKey) TextButton(onClick = onCheckKey) { Text("Check key", modifier = Modifier.flareTint()) }
                TextButton(onClick = {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey"))
                    )
                }) { Text("Get a free key", modifier = Modifier.flareTint()) }
                if (hasKey) {
                    TextButton(onClick = { onSaveKey("") }) {
                        Text("Remove key", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (keyStatus.isNotBlank()) {
                SettingBlock(bottom = 0.dp) {
                    Text(keyStatus, style = MaterialTheme.typography.bodyMedium)
                }
            }
            SettingDivider()
            SettingValueRow(
                title = "Language",
                subtitle = "For answers and suggestions; ask in the chat for another",
                icon = Icons.Default.Translate,
                // A long name ("Chinese (Traditional)") by its own shorter one, so the row's text keeps its room.
                value = AskPrompts.LANGUAGES.firstOrNull { it.name == language && it.name.length > 12 }?.native ?: language,
                active = true,
                onClick = onOpenLanguage,
                testTag = "setting_ask_language_row"
            )
            SettingNote(text = ASK_DATA_NOTE, learnMore = { info = true })
        }
    }
    if (info) InfoDialog(title = "About Ask and your key", text = ASK_INFO_TEXT, onDismiss = { info = false })
}

/**
 * The App card's status line. While Android has not said which key signed this copy
 * (`officialKey` null, just after start or after a failed answer) nothing may be offered, so it
 * must not say "Up to date" over a newer build it already knows of.
 */
internal fun appUpdateStatus(state: com.example.update.UpdateUiState, now: Long = System.currentTimeMillis()): String {
    val looks = com.example.update.UpdateRule.looksForUpdates(state.installedCode)
    return when {
        !looks -> "Built outside GitHub: no updates from here"
        state.officialKey == false -> "Signed with another key: updates come from where this copy came from"
        state.progress >= 0f -> "Downloading the update… ${(state.progress * 100).toInt()}%"
        state.installing -> "Installing the update…"
        state.checking -> "Checking…"
        state.officialKey == null && state.checkFailed -> "Couldn't tell which key signed this copy; tries again later"
        state.officialKey == null && com.example.update.UpdateRule.isNewer(state.latest, state.installedCode) -> "Checking…"
        state.available -> "Version ${state.latest?.versionCode} is available"
        state.checkFailed -> "Couldn't reach GitHub just now; tries again later"
        // A test build after switching to releases: kept until a newer release, never replaced
        // by an older one. One line beside Check now (the longer wording took two on the emulator).
        state.aheadOfRelease -> "Newer than the latest release"
        state.nothingReleased && state.channel == com.example.update.UpdateChannel.STABLE && state.lastCheckAt > 0L ->
            "No release yet · checked ${formatAgo(state.lastCheckAt, now)}"
        state.lastCheckAt > 0L -> "Up to date · checked ${formatAgo(state.lastCheckAt, now)}"
        else -> "Not checked yet"
    }
}

/**
 * Settings' "App" card: this version with its commit, "Check for updates" (once a day, from
 * GitHub), "Test builds" (every push instead of numbered releases) and Check now / Update, and a
 * note from StreamShield when there is one (also on the You tab). Builds made elsewhere than
 * GitHub (versionCode 1) do not look for updates, and a copy signed with another key is not
 * offered GitHub's (it updates from where it came from).
 */
@Composable
private fun AppUpdateCard(
    state: com.example.update.UpdateUiState,
    checksOn: Boolean,
    onToggleChecks: (Boolean) -> Unit,
    nightlyOn: Boolean,
    onToggleNightly: (Boolean) -> Unit,
    onCheckNow: () -> Unit,
    onUpdate: () -> Unit,
    onDismissNotice: (String) -> Unit
) {
    val looks = com.example.update.UpdateRule.looksForUpdates(state.installedCode)
    val otherKey = looks && state.officialKey == false
    SettingsSectionCard(title = "App") {
        val status = appUpdateStatus(state)
        SettingRow(
            icon = Icons.Default.SystemUpdate,
            title = state.versionTitle,
            subtitle = status,
            modifier = Modifier.testTag("setting_app_version"),
            trailing = if (looks && !otherKey && !state.busy) {
                {
                    SettingTextAction(
                        text = if (state.available) "Update" else "Check now",
                        onClick = if (state.available) onUpdate else onCheckNow,
                        modifier = Modifier.testTag("setting_update_action")
                    )
                }
            } else null
        )
        if (looks) {
            SettingDivider()
            SettingSwitchRow(
                icon = Icons.Default.Update,
                title = "Check for updates",
                subtitle = "Once a day, on this app's GitHub page",
                checked = checksOn,
                onCheckedChange = onToggleChecks,
                testTag = "setting_update_checks"
            )
            SettingDivider()
            // Releases by default; every push for those who want it first (the owner's choice).
            // A change looks at the chosen builds at once (StreamShieldViewModel).
            SettingSwitchRow(
                icon = Icons.Default.Science,
                title = "Test builds",
                subtitle = "Every change arrives here first; may be less stable",
                checked = nightlyOn,
                onCheckedChange = onToggleNightly,
                testTag = "setting_nightly_updates"
            )
        }
        state.notice?.let { notice ->
            SettingDivider()
            SettingRow(
                icon = Icons.Default.Campaign,
                title = "From StreamShield",
                subtitle = notice.text,
                subtitleMaxLines = 6,
                alignTop = true,
                modifier = Modifier.testTag("setting_notice"),
                trailing = {
                    SettingTextAction(
                        text = "Dismiss",
                        onClick = { onDismissNotice(notice.id) },
                        modifier = Modifier.testTag("setting_notice_dismiss")
                    )
                }
            )
        }
    }
}

@Composable
private fun StatBlock(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A Settings card: its title on the icon column, then rows that carry their own 16 dp edges (so
 * a row's ripple spans the card). Without a [title] the first row heads the card.
 */
@Composable
internal fun SettingsSectionCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            if (title != null) {
                // Padding before the gradient, so it spans the text and not the space around it.
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge, top = 8.dp, bottom = 4.dp)
                        .flareTint()
                )
            }
            content()
        }
    }
}
