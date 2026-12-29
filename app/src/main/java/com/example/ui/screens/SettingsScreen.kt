package com.example.ui.screens

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.NotificationsActive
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import com.example.offline.UpNextRule
import com.example.recommend.DislikeCounts
import com.example.recommend.RecRanker
import com.example.recommend.RecStats
import com.example.sync.SyncUiState
import com.example.ui.AutoplayDiagnostics
import com.example.ui.BlockCounts
import com.example.ui.FallbackDiagnostics
import com.example.ui.Guides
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
import com.example.ui.components.RowLink
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.SettingTextAction
import com.example.ui.components.SettingValueRow
import com.example.ui.components.StillWatchingSheet
import com.example.ui.components.VideoQualitySheet
import com.example.ui.components.flareTint
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.ui.graphics.luminance
import com.example.ui.components.Motion
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SettingsCardDark
import com.example.ui.theme.SettingsChipDark
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings' pages (proposal 1 "YouTube-style", the owner's choice of 26 Dec 2026): a top list of
 * these, in three groups, each opening its own page. The name is the page's title and the top
 * list's row; [tag] names the row's test tag (`settings_page_<tag>`). Diagnostics stays last.
 */
enum class SettingsPage(val title: String, val tag: String) {
    AD_SHIELD("Ad shield", "ad_shield"),
    PLAYBACK("Playback", "playback"),
    SHORTS_FILTERS("Shorts & filters", "shorts_filters"),
    MUSIC_DOWNLOADS("Music & downloads", "music_downloads"),
    SYNC("Sync", "sync"),
    BACKUP("Backup & restore", "backup"),
    ASK("Ask", "ask"),
    GENERAL("General", "general"),
    ABOUT("About & updates", "about"),
    DIAGNOSTICS("Diagnostics", "diagnostics");

    /** The top list's row for this page. Diagnostics keeps the tag its folded row had. */
    val rowTag: String get() = if (this == DIAGNOSTICS) "settings_diagnostics_row" else "settings_page_$tag"
}

/** The top list's three groups, in order. */
internal val SETTINGS_GROUPS: List<List<SettingsPage>> = listOf(
    listOf(SettingsPage.AD_SHIELD, SettingsPage.PLAYBACK, SettingsPage.SHORTS_FILTERS, SettingsPage.MUSIC_DOWNLOADS),
    listOf(SettingsPage.SYNC, SettingsPage.BACKUP, SettingsPage.ASK, SettingsPage.GENERAL),
    listOf(SettingsPage.ABOUT, SettingsPage.DIAGNOSTICS)
)

/** Space between Settings cards. */
internal val SETTINGS_CARD_GAP = 16.dp

/**
 * Settings as the YouTube app has them (December 2026): a top list of categories that fits on one
 * screen, each row an icon, a name and a one-line live status ([settingsStatus]), and a page per
 * category with cards of rows that all share one set of columns (`ui/components/SettingRows.kt`),
 * with short wording (a title, at most two lines under it; longer explanations behind "Learn
 * more"). A slim "Version N is available · Update" line heads the list while an update is offered.
 *
 * [startPage] opens a page directly (the Ask sheet's key link → Ask, the Downloads gear → Music &
 * downloads; null: the top list). The page shown is saved state, so it survives the activity being
 * recreated (the code scanner, the notification permission question); Settings itself leaves the
 * composition when it closes, so it opens at [startPage] again next time. Back goes sheet → page
 * → list → close (the sheets are dialog windows that take Back first).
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
    /** Diagnostics: YouTube Music's audio format (MusicAudio.line; null: no song in its player). */
    musicAudioLine: String? = null,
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
    /** "Background saved songs: N played, last switch ..." (BackgroundSongsDiagnostics.line; null: never on). */
    backgroundSongsLine: String? = null,
    /** "Idle": the player page resting, the one-second loop (IdleDiagnostics.line; null: not shown). */
    idleLine: String? = null,
    /**
     * The native video player experiment (Diagnostics' last row): on or off, its switch, and its
     * lines (NativeVideoStats: "N played, M fell back (causes)" and the last open; null: none yet).
     */
    nativeVideoOn: Boolean = false,
    onToggleNativeVideo: (Boolean) -> Unit = {},
    nativeVideoLine: String? = null,
    nativeVideoLast: String = "",
    onToggleAdBlock: (Boolean) -> Unit,
    onToggleSponsorSkip: (Boolean) -> Unit,
    /** SponsorBlock: what one category does (Settings → Ad shield → SponsorBlock's sheet). */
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
    onToggleBackgroundSavedSongs: (Boolean) -> Unit = {},
    /** "Volume levelling" of saved and downloaded songs (`preferences.volumeLevelling`). */
    onToggleVolumeLevelling: (Boolean) -> Unit = {},
    /** Sleep protection: the sleep timer ("23 min" / "end" while it runs) and "Still watching?". */
    sleepLabel: String = "",
    onOpenSleepTimer: () -> Unit = {},
    /** "Still watching?" after this many minutes without a touch; 0 = off. */
    onSetStillWatching: (Int) -> Unit = {},
    onExportBackup: () -> Unit,
    onToggleAutoBackup: (Boolean) -> Unit,
    onChooseBackupFolder: () -> Unit,
    onBackupNow: () -> Unit,
    /**
     * Import: a StreamShield backup (handed on to Merge / Replace) or a file from Google Takeout,
     * NewPipe, Tubular, PipePipe, LibreTube or FreeTube (com.example.imports).
     */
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
    /** App updates (update/AppUpdater.kt): this version, the daily check, Check now / Update. */
    updateState: com.example.update.UpdateUiState = com.example.update.UpdateUiState(),
    onToggleUpdateChecks: (Boolean) -> Unit = {},
    /** "Test builds": every push instead of numbered releases (`preferences.nightlyUpdates`). */
    onToggleNightlyUpdates: (Boolean) -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onStartUpdate: () -> Unit = {},
    /** "Download in browser instead" when the in-app update could not finish. */
    onUpdateInBrowser: () -> Unit = {},
    /** "Dismiss" on the release notice shown in About & updates ([updateState]'s notice). */
    onDismissNotice: (String) -> Unit = {},
    /** Crash reports kept on this phone and Android's records of crashes (Diagnostics). */
    crashState: CrashState = CrashState(),
    /** Library sync (sync/SyncController.kt): the Sync page and its Diagnostics lines. */
    sync: SyncUiState = SyncUiState(),
    syncActions: SyncSettingsActions = SyncSettingsActions(),
    /** General → New upload alerts: notifications allowed, starred channels, the last check. */
    uploadAlerts: UploadAlertsUi = UploadAlertsUi(),
    /** On: the activity asks Android for notifications first; off: at once. */
    onToggleUploadAlerts: (Boolean) -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onDismissUploadAlertsDialog: () -> Unit = {},
    /** A page's step-by-step guide ([Guides]: Sync, Ask, Backup & restore), in the phone's browser. */
    onOpenGuide: (String) -> Unit = {},
    /** The page to open on (null: the top list). */
    startPage: SettingsPage? = null,
    modifier: Modifier = Modifier
) {
    // Saved by name: the page survives the activity being recreated.
    var pageName by rememberSaveable { mutableStateOf(startPage?.name) }
    val page = SettingsPage.entries.firstOrNull { it.name == pageName }
    val back = { if (pageName != null) pageName = null else onClose() }
    BackHandler(onBack = back)
    var showStillWatching by rememberSaveable { mutableStateOf(false) }
    var showAskLanguage by rememberSaveable { mutableStateOf(false) }
    var showVideoQuality by rememberSaveable { mutableStateOf(false) }
    var showSponsorBlock by rememberSaveable { mutableStateOf(false) }
    var showLyricsInfo by rememberSaveable { mutableStateOf(false) }
    var showDislikeInfo by rememberSaveable { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Plain, as the screen below it (a tonal band showed as a seam on black).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = back, modifier = Modifier.testTag("settings_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(
                    page?.title ?: "Settings",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("settings_title")
                )
            }

            AnimatedContent(
                targetState = page,
                // As the app's other pages are pushed and popped (Motion.PAGE_*): a short fade
                // with a slight zoom.
                transitionSpec = {
                    (fadeIn(tween(Motion.PAGE_MS)) + scaleIn(tween(Motion.PAGE_MS), initialScale = 1f - Motion.PAGE_ZOOM))
                        .togetherWith(fadeOut(tween(Motion.PAGE_MS)))
                },
                label = "settingsPage",
                modifier = Modifier.fillMaxSize()
            ) { shown ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("settings_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = if (shown == null) 8.dp else 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (shown == null) 12.dp else SETTINGS_CARD_GAP)
                ) {
                    when (shown) {
                        null -> {
                            if (updateState.available || updateState.busy) {
                                item(key = "update_line") { UpdateLine(updateState, onStartUpdate) }
                            }
                            SETTINGS_GROUPS.forEachIndexed { i, group ->
                                item(key = "group_$i") {
                                    SettingsSectionCard(title = null) {
                                        group.forEachIndexed { j, entry ->
                                            if (j > 0) SettingDivider()
                                            SettingsPageRow(
                                                page = entry,
                                                status = settingsStatus(
                                                    entry, preferences, blockCounts, sleepLabel, sync, importStatus,
                                                    geminiHasKey, uploadAlerts, updateState
                                                ),
                                                onClick = { pageName = entry.name }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        SettingsPage.AD_SHIELD -> item {
                            AdShieldCard(
                                preferences = preferences,
                                blockCounts = blockCounts,
                                onResetCounts = onResetCounts,
                                onToggleAdBlock = onToggleAdBlock,
                                onOpenSponsorBlock = { showSponsorBlock = true }
                            )
                        }

                        SettingsPage.PLAYBACK -> {
                            item {
                                SettingsSectionCard(title = "Playing") {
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
                                }
                            }
                            item {
                                SettingsSectionCard(title = "Quality and speed") {
                                    // Both choices in one sheet, as YouTube's own quality preferences;
                                    // the description is the value (too long for the row's end).
                                    SettingRow(
                                        icon = Icons.Default.HighQuality,
                                        title = "Playback quality",
                                        subtitle = VideoQuality.settingText(preferences.qualityWifi, preferences.qualityMobile),
                                        modifier = Modifier
                                            .clickable(role = Role.Button, onClick = { showVideoQuality = true })
                                            .testTag("setting_video_quality_row")
                                    )
                                    SettingDivider()
                                    SettingValueRow(
                                        icon = Icons.Default.Speed,
                                        title = "Playback speed",
                                        subtitle = if (preferences.rememberSpeedAcrossVideos) "Same for every video" else "Back to 1.0x for each new video",
                                        value = formatSpeedBadge(preferences.playbackSpeed),
                                        onClick = onOpenSpeedSheet,
                                        testTag = "setting_open_speed_row"
                                    )
                                }
                            }
                            item {
                                SettingsSectionCard(title = "On the video page") {
                                    SettingSwitchRow(
                                        icon = Icons.Default.RecordVoiceOver,
                                        title = "Original audio and titles",
                                        subtitle = "No dubbed voices or translated titles",
                                        checked = preferences.originalAudio,
                                        onCheckedChange = onToggleOriginalAudio,
                                        testTag = "setting_original_audio_switch"
                                    )
                                    SettingDivider()
                                    // An outside service asked per video, like SponsorBlock (off by default).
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
                                SettingsSectionCard(title = "Sleep") {
                                    SettingValueRow(
                                        icon = Icons.Default.Bedtime,
                                        title = "Sleep timer",
                                        subtitle = "Pause after a set time or at the end of the video or song",
                                        value = when {
                                            sleepLabel.isBlank() -> "Off"
                                            sleepLabel == "end" -> "End"
                                            else -> sleepLabel
                                        },
                                        onClick = onOpenSleepTimer,
                                        testTag = "setting_sleep_timer_row"
                                    )
                                    SettingDivider()
                                    // Off or a time, chosen in a sheet (StillWatchingSheet, below).
                                    SettingValueRow(
                                        icon = Icons.Default.Timer,
                                        title = "Ask if I'm still watching",
                                        subtitle = "Pauses if nobody answers within a minute",
                                        value = durationLabel(preferences.stillWatchingMinutes),
                                        onClick = { showStillWatching = true },
                                        testTag = "setting_still_watching_row"
                                    )
                                }
                            }
                        }

                        SettingsPage.SHORTS_FILTERS -> item {
                            FiltersCard(
                                channels = preferences.blockedChannels,
                                words = preferences.wordFilters,
                                skipAiShorts = preferences.skipAiShorts,
                                onUnblock = onUnblockChannel,
                                onAddWord = onAddWordFilter,
                                onRemoveWord = onRemoveWordFilter,
                                onToggleSkipAiShorts = onToggleSkipAiShorts,
                                // The Recommendations card (one note and this row) is gone (the owner, 26 Dec
                                // 2026: a section with nothing to set); the recommendation numbers are in
                                // Diagnostics (recStatsLines).
                                hiddenChannels = hiddenChannels,
                                onShowHiddenChannels = onShowHiddenChannels,
                                hideShorts = preferences.hideShorts,
                                onToggleHideShorts = onToggleHideShorts
                            )
                        }

                        SettingsPage.MUSIC_DOWNLOADS -> item {
                            DownloadsCard(
                                preferences = preferences,
                                onSetSmartSize = onSetSmartSize,
                                onRefreshSmart = onRefreshSmart,
                                onToggleUpNextCache = onToggleUpNextCache,
                                onToggleBackgroundSavedSongs = onToggleBackgroundSavedSongs,
                                onToggleVolumeLevelling = onToggleVolumeLevelling,
                                onToggleSyncedLyrics = onToggleSyncedLyrics,
                                onLyricsInfo = { showLyricsInfo = true }
                            )
                        }

                        SettingsPage.SYNC -> {
                            item(key = "guide") { GuideCard(Guides.SYNC, "settings_guide_sync", onOpenGuide) }
                            item {
                                SyncSettingsCard(
                                    state = sync,
                                    customServerUrl = preferences.syncServerUrl,
                                    buildServerUrl = BuildConfig.SYNC_URL,
                                    actions = syncActions,
                                    continueOffers = preferences.continueOffers,
                                    // The page's title says it.
                                    title = null
                                )
                            }
                        }

                        SettingsPage.BACKUP -> {
                            item(key = "guide") { GuideCard(Guides.BACKUP, "settings_guide_backup", onOpenGuide) }
                            item {
                                BackupCard(
                                    preferences = preferences,
                                    onExportBackup = onExportBackup,
                                    onToggleAutoBackup = onToggleAutoBackup,
                                    onChooseBackupFolder = onChooseBackupFolder,
                                    onBackupNow = onBackupNow,
                                    onImport = onImport,
                                    importStatus = importStatus,
                                    onExportNewPipe = onExportNewPipe
                                )
                            }
                        }

                        SettingsPage.ASK -> {
                            item(key = "guide") { GuideCard(Guides.ASK, "settings_guide_ask", onOpenGuide) }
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
                        }

                        SettingsPage.GENERAL -> item {
                            GeneralCard(
                                themeMode = preferences.themeMode,
                                onSetThemeMode = onSetThemeMode,
                                uploadAlertsEnabled = preferences.uploadAlertsEnabled,
                                uploadAlerts = uploadAlerts,
                                onToggleUploadAlerts = onToggleUploadAlerts,
                                onOpenNotificationSettings = onOpenNotificationSettings
                            )
                        }

                        SettingsPage.ABOUT -> item {
                            AppUpdateCard(
                                state = updateState,
                                checksOn = preferences.updateChecks,
                                onToggleChecks = onToggleUpdateChecks,
                                nightlyOn = preferences.nightlyUpdates,
                                onToggleNightly = onToggleNightlyUpdates,
                                onCheckNow = onCheckForUpdates,
                                onUpdate = onStartUpdate,
                                onBrowser = onUpdateInBrowser,
                                onDismissNotice = onDismissNotice
                            )
                        }

                        SettingsPage.DIAGNOSTICS -> item {
                            DiagnosticsCard(
                                lastStart = lastStart,
                                qualityLine = qualityLine,
                                lyricsLine = lyricsLine,
                                musicAudioLine = musicAudioLine,
                                pipStats = pipStats,
                                tapFixes = tapFixes,
                                autoplay = autoplayDiagnostics,
                                upNext = upNextStats,
                                fallback = fallbackDiagnostics,
                                backgroundSongsLine = backgroundSongsLine,
                                idleLine = idleLine,
                                nativeVideoOn = nativeVideoOn,
                                onToggleNativeVideo = onToggleNativeVideo,
                                nativeVideoLine = nativeVideoLine,
                                nativeVideoLast = nativeVideoLast,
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
        }
    }

    // Sheets and dialogs stay at screen level, outside the lists: an item scrolled away (or a page
    // left) would take them along.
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

/**
 * The page's step-by-step guide on GitHub ([Guides]), in a card of its own at the top of Sync, Ask
 * and Backup & restore (the owner's request, December 2026: these features need steps a first-time
 * user can follow, and writing them on the page would crowd it). A tap opens the browser; the ↗ at
 * the end says it leaves the app.
 */
@Composable
private fun GuideCard(url: String, testTag: String, onOpenGuide: (String) -> Unit) {
    SettingsSectionCard(title = null) {
        SettingRow(
            icon = Icons.AutoMirrored.Filled.MenuBook,
            title = "Step-by-step guide",
            subtitle = "Opens in your browser",
            modifier = Modifier
                .clickable(role = Role.Button, onClick = { onOpenGuide(url) })
                .testTag(testTag),
            trailing = {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(SettingRowSpec.IconSlot)
                )
            }
        )
    }
}

/** A top-list row: the page's icon, its name, its one-line status and a chevron; a tap opens it. */
@Composable
private fun SettingsPageRow(page: SettingsPage, status: String, onClick: () -> Unit) {
    SettingRow(
        icon = page.icon(),
        title = page.title,
        subtitle = status,
        subtitleMaxLines = 1,
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(page.rowTag),
        trailing = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

/** Each page's icon in the top list. */
private fun SettingsPage.icon(): androidx.compose.ui.graphics.vector.ImageVector = when (this) {
    SettingsPage.AD_SHIELD -> Icons.Default.Shield
    SettingsPage.PLAYBACK -> Icons.Default.PlayCircle
    SettingsPage.SHORTS_FILTERS -> Icons.Default.FilterAlt
    SettingsPage.MUSIC_DOWNLOADS -> Icons.Default.LibraryMusic
    SettingsPage.SYNC -> Icons.Default.Sync
    SettingsPage.BACKUP -> Icons.Default.CloudUpload
    SettingsPage.ASK -> AskSparkleIcon
    SettingsPage.GENERAL -> Icons.Default.Tune
    SettingsPage.ABOUT -> Icons.Default.SystemUpdate
    SettingsPage.DIAGNOSTICS -> Icons.Default.Analytics
}

/**
 * Each top-list row's one-line status, live (the counts, what is on, when it last ran). Pure, so
 * tests read it without drawing.
 */
internal fun settingsStatus(
    page: SettingsPage,
    preferences: ShieldPreferencesState,
    blockCounts: BlockCounts,
    sleepLabel: String = "",
    sync: SyncUiState = SyncUiState(),
    importStatus: String? = null,
    geminiHasKey: Boolean = false,
    uploadAlerts: UploadAlertsUi = UploadAlertsUi(),
    updateState: com.example.update.UpdateUiState = com.example.update.UpdateUiState(),
    now: Long = System.currentTimeMillis()
): String {
    fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
    return when (page) {
        SettingsPage.AD_SHIELD ->
            if (!preferences.adBlockEnabled) "Off"
            else "${formatCount(blockCounts.ads.toLong())} ads · ${formatCount(blockCounts.requests.toLong())} requests blocked"
        SettingsPage.PLAYBACK -> buildList {
            add(formatSpeedBadge(preferences.playbackSpeed))
            add(
                if (preferences.qualityWifi == preferences.qualityMobile) "${preferences.qualityWifi.label} quality"
                else "${preferences.qualityWifi.label} on Wi-Fi, ${preferences.qualityMobile.label} on mobile"
            )
            if (sleepLabel == "end") add("sleep at the end") else if (sleepLabel.isNotBlank()) add("sleep in $sleepLabel")
            if (!preferences.autoplayEnabled) add("autoplay off")
        }.joinToString(" · ")
        SettingsPage.SHORTS_FILTERS -> {
            val shorts = if (preferences.hideShorts) "Shorts hidden" else "Shorts tab on"
            val channels = preferences.blockedChannels.size
            val words = preferences.wordFilters.size
            val filters = when {
                channels == 0 && words == 0 -> "no filters"
                words == 0 -> "${plural(channels, "channel")} blocked"
                channels == 0 -> plural(words, "word")
                else -> "${plural(channels, "channel")}, ${plural(words, "word")}"
            }
            "$shorts · $filters"
        }
        SettingsPage.MUSIC_DOWNLOADS ->
            (if (preferences.smartSizeMb > 0) "Smart downloads ${sizeLabel(preferences.smartSizeMb)}" else "Smart downloads off") +
                " · lyrics " + (if (preferences.syncedLyrics) "on" else "off")
        SettingsPage.SYNC -> when {
            !sync.on -> "Off · your library on all devices"
            sync.error != null -> "On · couldn't sync"
            sync.lastSyncedAt > 0 -> "On · synced ${formatAgo(sync.lastSyncedAt, now)}"
            else -> "On"
        }
        SettingsPage.BACKUP -> when {
            importStatus != null -> importStatus
            preferences.autoBackupEnabled && preferences.autoBackupFolder.isNotBlank() ->
                "Daily backup on" + (if (preferences.lastAutoBackupAt > 0) " · ${formatAgo(preferences.lastAutoBackupAt, now)}" else "")
            else -> "Backup file, daily backup, import"
        }
        SettingsPage.ASK -> when {
            !preferences.askEnabled -> "Off · questions about a video"
            !geminiHasKey -> "On · add your Gemini key"
            else -> "On · answers in ${preferences.askLanguage}"
        }
        SettingsPage.GENERAL -> {
            val theme = when (preferences.themeMode) {
                ThemeMode.LIGHT -> "Light"
                ThemeMode.DARK -> "Dark"
                else -> "Match device"
            }
            "Theme: $theme · upload alerts " + (if (uploadAlerts.checked(preferences.uploadAlertsEnabled)) "on" else "off")
        }
        SettingsPage.ABOUT -> "Version ${updateState.installedCode} · " + aboutStatus(updateState)
        SettingsPage.DIAGNOSTICS -> "Start times and numbers to copy"
    }
}

/** About & updates' status in a few words (the page itself says more, [appUpdateStatus]). */
private fun aboutStatus(state: com.example.update.UpdateUiState): String {
    val looks = com.example.update.UpdateRule.looksForUpdates(state.installedCode)
    return when {
        !looks -> "built outside GitHub"
        state.officialKey == false -> "signed with another key"
        state.progress >= 0f -> "downloading the update"
        state.ready -> "version ${state.readyCode} is downloaded, ready to install"
        state.available -> "version ${state.latest?.versionCode} is available"
        state.checkFailed -> "couldn't check just now"
        state.aheadOfRelease -> "newer than the latest release"
        state.nothingReleased && state.channel == com.example.update.UpdateChannel.STABLE && state.lastCheckAt > 0L -> "no release yet"
        state.lastCheckAt > 0L -> "up to date"
        else -> "not checked yet"
    }
}

/**
 * The slim line above the top list while an update is offered: "Version N is available" and
 * Update (as the You tab's card); while it downloads, how far it got; once ready, what to tap;
 * when it stopped, why (About & updates and the You tab's card offer the browser then).
 */
@Composable
private fun UpdateLine(state: com.example.update.UpdateUiState, onUpdate: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge)
            .testTag("settings_update_line")
    ) {
        Icon(
            Icons.Default.SystemUpdate,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        val failed = state.error.isNotEmpty() && !state.busy
        Text(
            when {
                state.busy -> appUpdateStatus(state)
                failed -> state.error
                state.ready -> state.readyNote
                state.sentLatest -> com.example.update.AppUpdater.BROWSER_HINT
                else -> "Version ${state.latest?.versionCode} is available"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!state.busy || state.canCancel) {
            SettingTextAction(
                text = state.actionLabel,
                onClick = onUpdate,
                modifier = Modifier.testTag("settings_update_line_action")
            )
        }
    }
}

/** Ad shield: the counters with Reset counters, Block ads & trackers and SponsorBlock (a sheet). */
@Composable
private fun AdShieldCard(
    preferences: ShieldPreferencesState,
    blockCounts: BlockCounts,
    onResetCounts: () -> Unit,
    onToggleAdBlock: (Boolean) -> Unit,
    onOpenSponsorBlock: () -> Unit
) {
    SettingsSectionCard(title = null) {
        // Not a row: the counters are centred.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge, top = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            StatBlock(value = formatCount(blockCounts.ads.toLong()), label = "ads blocked")
            StatBlock(value = formatCount(blockCounts.requests.toLong()), label = "requests blocked")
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
            onClick = onOpenSponsorBlock,
            testTag = "setting_sponsor_row"
        )
    }
}

/**
 * Backup & restore: Export backup, one Import that takes a StreamShield backup (handed on to Merge
 * / Replace) or another app's file, Daily backup and the NewPipe export. (Until December 2026 the
 * backup file had an Import button of its own beside this Import row.)
 */
@Composable
private fun BackupCard(
    preferences: ShieldPreferencesState,
    onExportBackup: () -> Unit,
    onToggleAutoBackup: (Boolean) -> Unit,
    onChooseBackupFolder: () -> Unit,
    onBackupNow: () -> Unit,
    onImport: () -> Unit,
    importStatus: String?,
    onExportNewPipe: () -> Unit
) {
    SettingsSectionCard(title = null) {
        SettingRow(
            icon = Icons.Default.ImportExport,
            title = "Export backup",
            subtitle = "Your library, history and settings in one file, for a new phone",
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onExportBackup)
                .testTag("backup_export")
        )
        SettingDivider()
        SettingRow(
            icon = Icons.Default.FileUpload,
            title = "Import",
            subtitle = importStatus ?: IMPORT_ROW_TEXT,
            modifier = Modifier
                .clickable(role = Role.Button, enabled = importStatus == null, onClick = onImport)
                .testTag("setting_import_row")
        )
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
            icon = Icons.Default.SaveAlt,
            title = "Export subscriptions for NewPipe",
            subtitle = "A file NewPipe, Tubular, PipePipe, LibreTube and FreeTube can import",
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onExportNewPipe)
                .testTag("setting_export_newpipe_row")
        )
    }
}

/** What the Import row takes (it also takes the app's own backups). */
internal const val IMPORT_ROW_TEXT = "An FTATube backup, or Google Takeout, NewPipe, LibreTube, FreeTube and others"

/** General: the theme (chips) and New upload alerts. */
@Composable
private fun GeneralCard(
    themeMode: String,
    onSetThemeMode: (String) -> Unit,
    uploadAlertsEnabled: Boolean,
    uploadAlerts: UploadAlertsUi,
    onToggleUploadAlerts: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    var alertsInfo by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = null) {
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
                    val selected = themeMode == mode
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
        SettingDivider()
        // "New upload alerts" for starred channels (off by default). The switch is on only while
        // alerts can work; with notifications turned off in Android it says so and links there.
        SettingSwitchRow(
            icon = Icons.Default.NotificationsActive,
            title = "New upload alerts",
            subtitle = uploadAlerts.subtitle(uploadAlertsEnabled),
            checked = uploadAlerts.checked(uploadAlertsEnabled),
            onCheckedChange = onToggleUploadAlerts,
            testTag = "setting_upload_alerts",
            actionLink = if (uploadAlerts.blocked(uploadAlertsEnabled)) "Open settings" else null,
            onActionLink = onOpenNotificationSettings,
            learnMore = { alertsInfo = true }
        )
    }
    if (alertsInfo) InfoDialog(title = "New upload alerts", text = UPLOAD_ALERTS_INFO_TEXT, onDismiss = { alertsInfo = false })
}

/** "Learn more" for "Show dislike count": who is asked, what it learns, how good the numbers are. */
internal const val RETURN_DISLIKE_INFO_TEXT =
    "YouTube hides dislike counts. When this is on, FTATube asks Return YouTube Dislike " +
        "(returnyoutubedislikeapi.com) for an estimate each time you open a video or Short. The estimate " +
        "is made from votes by people with their extension, so it can be off, mostly for new or small videos. " +
        "Video pages also show YouTube's own like count next to Like when there is room (the dislike " +
        "count comes first).\n\n" +
        "The service learns the video's id and your phone's internet address; no account, nothing else is " +
        "sent, and your own likes and dislikes are never sent. Counts are kept on the phone for an hour. " +
        "Off by default."

/**
 * A choice among a few (theme, smart download size, SponsorBlock's modes). The chosen one is
 * YouTube's inverted chip, as Home's chips: white with near-black text on dark, near-black with
 * cream text on light (until December 2026 a wash of the logo's gradient).
 */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, modifier: Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val container = when {
        selected -> MaterialTheme.colorScheme.onSurface
        dark -> SettingsChipDark
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val content = when {
        !selected -> MaterialTheme.colorScheme.onSurface
        dark -> ObsidianBg
        else -> MaterialTheme.colorScheme.surface
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content,
        modifier = modifier
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center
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

/** "Learn more" for upload alerts: what is checked, how often, what it costs, Android's limits. */
internal const val UPLOAD_ALERTS_INFO_TEXT =
    "About once an hour while your phone is on Wi-Fi, FTATube reads the public upload feed of each " +
        "channel you starred in Subscriptions and tells you about new videos. Shorts and videos you've already " +
        "opened are skipped. Nothing else leaves your phone, and alerts start from when you turn them on.\n\n" +
        "Checks use Wi-Fi only, never mobile data. Each one reads about 6 KB per starred channel: roughly " +
        "5 MB of Wi-Fi a month for each one. While YouTube's feeds are down, a check reads the starred " +
        "channels' video pages instead (about 11 KB each), at most every 3 hours.\n\n" +
        "Android decides when background work runs: checks wait while the phone sleeps or is off Wi-Fi, and " +
        "an app you rarely open is checked less often."

/** "Learn more" for synced lyrics: who is asked, what they see, when, and what stays on the phone. */
internal const val LYRICS_INFO_TEXT =
    "When you open Lyrics on a song, FTATube asks LRCLIB (lrclib.net, a free community lyrics " +
        "service) for them, sending the song's title, artist and length and the app's name and version. " +
        "LRCLIB sees your IP address but no account, cookie or ID. If LRCLIB has no timed lyrics, YouTube " +
        "Music is asked, signed out, as for the app's other music lists (about 150 KB).\n\n" +
        "Nothing is asked for songs whose lyrics you don't open, except once when a song finishes " +
        "downloading, so its lyrics also work without a connection.\n\n" +
        "Lyrics are kept on this phone for up to 600 songs (a download's go when it is deleted). They are " +
        "not in backups or sync."

/** The dialog when alerts cannot be turned on because Android blocks the app's notifications. */
internal const val UPLOAD_ALERTS_BLOCKED_TEXT =
    "Turn on notifications for FTATube in Android settings to get alerts for new uploads."

/**
 * Music & downloads: smart download size and refresh, the up-next cache, volume levelling and
 * synced lyrics (the music features, in three places until December 2026). The Downloads screen's gear opens
 * this page.
 */
@Composable
private fun DownloadsCard(
    preferences: ShieldPreferencesState,
    onSetSmartSize: (Int) -> Unit,
    onRefreshSmart: () -> Unit,
    onToggleUpNextCache: (Boolean) -> Unit,
    onToggleBackgroundSavedSongs: (Boolean) -> Unit,
    onToggleVolumeLevelling: (Boolean) -> Unit,
    onToggleSyncedLyrics: (Boolean) -> Unit,
    onLyricsInfo: () -> Unit
) {
    var upNextInfo by rememberSaveable { mutableStateOf(false) }
    var backgroundSongsInfo by rememberSaveable { mutableStateOf(false) }
    var levellingInfo by rememberSaveable { mutableStateOf(false) }
    SettingsSectionCard(title = null) {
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
            subtitle = "Saves the next ${UpNextCache.WINDOW} songs (${UpNextRule.MOBILE_AHEAD} on mobile data)",
            checked = preferences.upNextCacheEnabled,
            onCheckedChange = onToggleUpNextCache,
            testTag = "setting_up_next_cache_switch",
            learnMore = { upNextInfo = true }
        )
        SettingDivider()
        // Plays only songs the up-next cache saved, so it is off (greyed) while that is off.
        SettingSwitchRow(
            icon = Icons.Default.BatterySaver,
            title = "Play saved songs in the background",
            subtitle = "Uses less battery and data while the app is hidden",
            checked = preferences.backgroundSavedSongs && preferences.upNextCacheEnabled,
            onCheckedChange = onToggleBackgroundSavedSongs,
            testTag = "setting_background_saved_songs_switch",
            learnMore = { backgroundSongsInfo = true },
            enabled = preferences.upNextCacheEnabled
        )
        SettingDivider()
        SettingSwitchRow(
            icon = Icons.Default.GraphicEq,
            title = "Volume levelling",
            subtitle = "Saved and downloaded songs play as loud as on YouTube Music",
            checked = preferences.volumeLevelling,
            onCheckedChange = onToggleVolumeLevelling,
            testTag = "setting_volume_levelling_switch",
            learnMore = { levellingInfo = true }
        )
        SettingDivider()
        SettingSwitchRow(
            icon = Icons.Default.Lyrics,
            title = "Synced lyrics",
            subtitle = "A Lyrics button on songs; lines follow the music",
            checked = preferences.syncedLyrics,
            onCheckedChange = onToggleSyncedLyrics,
            testTag = "setting_synced_lyrics_switch",
            learnMore = onLyricsInfo
        )
    }
    if (upNextInfo) {
        InfoDialog(title = "Keep next songs ready", text = upNextInfoText(), onDismiss = { upNextInfo = false })
    }
    if (backgroundSongsInfo) {
        InfoDialog(
            title = "Play saved songs in the background",
            text = backgroundSongsInfoText(),
            onDismiss = { backgroundSongsInfo = false }
        )
    }
    if (levellingInfo) {
        InfoDialog(title = "Volume levelling", text = volumeLevellingInfoText(), onDismiss = { levellingInfo = false })
    }
}

/** "Learn more" for playing saved songs in the background. */
internal fun backgroundSongsInfoText(): String =
    "When the app has been in the background for a little while, the next songs of YouTube Music's queue " +
        "that are already saved play in the app's own player, in the same order, instead of YouTube Music's " +
        "web page. The page rests meanwhile, which uses less battery and data. When a song is not saved yet, " +
        "or when you open the app, YouTube Music takes over again after the song that plays."

/** "Learn more" for volume levelling (offline/SongLoudness, offline/DownloadLoudness). */
internal fun volumeLevellingInfoText(): String =
    "Songs that play in the app's own player, your downloaded songs and the songs kept ready, play as loud as " +
        "YouTube Music's page would play them: a song mastered louder than YouTube Music's level is made quieter, " +
        "and none is made louder. So the volume does not jump from song to song, or when the app switches between " +
        "its own player and YouTube Music. Videos are not changed. Off, every file plays at its own volume."

/** "Learn more" for the up-next cache, from its own limits. */
internal fun upNextInfoText(): String =
    "While YouTube Music plays, its next ${UpNextCache.WINDOW} songs are saved (${UpNextRule.MOBILE_AHEAD} on mobile data), " +
        "so they keep playing if the connection drops. Saving starts once a song has played " +
        "${UpNextRule.LISTEN_FIRST_MS / 1000} seconds, so skipping through songs uses no data. They are kept in the app's cache, at most " +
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
    lyrics: String? = null,
    /** Saved songs played in the background (BackgroundSongsDiagnostics.line; null: none). */
    backgroundSongs: String? = null,
    /** The player page resting and the one-second loop (IdleDiagnostics.line; null: not shown). */
    idle: String? = null,
    /** YouTube Music's audio format (MusicAudio.line; null: no song in its player). */
    musicAudio: String? = null,
    /** Data received this session (DataUsage.line; null: not shown). */
    dataUsage: String? = null,
    /** The native video experiment: "N played, M fell back (causes)" (NativeVideoStats.line; null: none). */
    nativeVideo: String? = null,
    /** ... and its last open (formats and times, or why it fell back). */
    nativeVideoLast: String = ""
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
    // The sound YouTube Music's player plays (Opus 251 is YouTube's best without an account).
    if (musicAudio != null) add(DiagnosticItem.Value("Music audio", musicAudio))
    // What this session received: the app's own downloads, and the pages with everything else.
    if (dataUsage != null) add(DiagnosticItem.Value("Data this session", dataUsage))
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
    if (upNext.songs > 0 || upNext.fetched > 0 || upNext.failed > 0 || upNext.lowSpace || upNext.queueMissSince > 0) {
        add(
            DiagnosticItem.Value(
                "Next songs saved",
                String.format(Locale.US, "%d songs, %.1f MB", upNext.songs, upNext.bytes / (1024.0 * 1024.0))
            )
        )
        add(
            DiagnosticItem.Value(
                "Saved / failed",
                "${upNext.fetched} / ${upNext.failed}" + (if (upNext.lowSpace) ", stopped: under 1 GB free on the phone" else "") +
                    // The ViewModel's early return (final review of 28 Dec 2026, finding 3).
                    if (upNext.queueMissSince > 0) {
                        ", waiting: the song playing is not in YouTube Music's upcoming list (since ${clock(upNext.queueMissSince)})"
                    } else ""
            )
        )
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
    backgroundSongs?.let { add(DiagnosticItem.Value("Background saved songs", it)) }
    idle?.let { add(DiagnosticItem.Value("Idle", it)) }
    nativeVideo?.let {
        add(DiagnosticItem.Value("Native video", it))
        if (nativeVideoLast.isNotBlank()) add(DiagnosticItem.Value("Native video (last)", nativeVideoLast))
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
        if (sync.newerVersionSeen) add(DiagnosticItem.Line("A newer version of FTATube is syncing; some changes wait for an update."))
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
 * The Diagnostics page: Copy first (the numbers under a header saying which build, phone, Android
 * and WebView they come from and which builds the phone takes: [AppReport.diagnosticsHeader] with
 * [settingsLine] and [updatesLine]), then the "Show start time" switch, then the numbers
 * ([diagnosticItems]). Until December 2026 this was a folded row at the very end of Settings.
 */
@Composable
private fun DiagnosticsCard(
    lastStart: StartDiagnostics?,
    qualityLine: String?,
    lyricsLine: String?,
    musicAudioLine: String?,
    pipStats: PipStats,
    tapFixes: Pair<Int, String>,
    autoplay: AutoplayDiagnostics,
    upNext: UpNextCache.Stats,
    fallback: FallbackDiagnostics,
    backgroundSongsLine: String?,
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
    subscriptions: List<Pair<String, String>> = emptyList(),
    nativeVideoOn: Boolean = false,
    onToggleNativeVideo: (Boolean) -> Unit = {},
    nativeVideoLine: String? = null,
    nativeVideoLast: String = "",
    idleLine: String? = null
) {
    // Read once each time the page shows, off the main thread: TrafficStats asks Android's network
    // stats service (a binder call on Android 12 and later), and this card recomposes at every
    // change of its numbers (the saved songs' while they are fetched, the video's state).
    val dataUsage by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { com.example.diagnostics.DataUsage.line() }
    }
    val items = diagnosticItems(
        lastStart, pipStats, tapFixes, autoplay, upNext, fallback, recStats, askTrace, recentBlocked, sync, crashes,
        botChecks = botChecks, quality = qualityLine, sponsor = sponsor, subscriptions = subscriptions,
        lyrics = lyricsLine, backgroundSongs = backgroundSongsLine, musicAudio = musicAudioLine,
        dataUsage = dataUsage, idle = idleLine,
        nativeVideo = nativeVideoLine, nativeVideoLast = nativeVideoLast
    )
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SettingsSectionCard(title = null) {
        SettingRow(
            icon = Icons.Default.ContentCopy,
            title = "Copy diagnostics",
            subtitle = "With the version, phone and Android, to share",
            modifier = Modifier
                .clickable(role = Role.Button) {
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
                }
                .testTag("diagnostics_copy")
        )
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
        DiagnosticsData(items)
        // An experiment, off by default (Stage 0 of the native video player, nativeplayer/): last.
        SettingFullDivider()
        SettingSwitchRow(
            icon = Icons.Default.Science,
            title = "Native video player (experiment)",
            subtitle = "Plays ordinary videos in the app's own player. May not work.",
            checked = nativeVideoOn,
            onCheckedChange = onToggleNativeVideo,
            testTag = "setting_native_video_switch"
        )
    }
}

/** The numbers, across the card (they need the width): not on the rows' text column. */
@Composable
private fun DiagnosticsData(items: List<DiagnosticItem>) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth().padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge, top = 8.dp, bottom = 8.dp)) {
        items.forEachIndexed { i, item ->
            when (item) {
                is DiagnosticItem.Heading -> {
                    if (i > 0) Spacer(modifier = Modifier.height(10.dp))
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
    // No title: the page's (Ask) says it.
    SettingsSectionCard(title = null) {
        SettingSwitchRow(
            // The ✦ of the button under videos, plain as every row icon.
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
        state.busy && state.waiting -> com.example.update.AppUpdater.WAITING_NOTE
        state.progress >= 0f -> "Downloading the update… ${(state.progress * 100).toInt()}%"
        state.checking -> "Checking…"
        state.officialKey == null && state.checkFailed -> "Couldn't tell which key signed this copy; tries again later"
        state.officialKey == null && com.example.update.UpdateRule.isNewer(state.latest, state.installedCode) -> "Checking…"
        // The in-app update stopped (why; the card offers Try again and the browser), or the
        // browser got the download: what to do next.
        state.available && state.error.isNotEmpty() -> state.error
        state.ready -> state.readyNote
        state.available && state.sentLatest -> com.example.update.AppUpdater.BROWSER_HINT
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
 * About & updates: this version with its commit, "Check for updates" (once a day, from
 * GitHub), "Test builds" (every push instead of numbered releases) and Check now / Update, and a
 * note from StreamShield when there is one (also on the You tab). Update downloads the build with
 * Android's DownloadManager; once checked, the row says what to tap and Open Files opens the Files app
 * at the download (Install opens the file on Android 7), whose installer asks (update/UpdateInstallRule.kt).
 * When that cannot finish, the row says why and offers "Download in browser instead"
 * (update/UpdateFallbackRule.kt). Builds made elsewhere than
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
    onBrowser: () -> Unit = {},
    onDismissNotice: (String) -> Unit
) {
    val looks = com.example.update.UpdateRule.looksForUpdates(state.installedCode)
    val otherKey = looks && state.officialKey == false
    SettingsSectionCard(title = null) {
        val status = appUpdateStatus(state)
        SettingRow(
            icon = Icons.Default.SystemUpdate,
            title = state.versionTitle,
            subtitle = status,
            modifier = Modifier.testTag("setting_app_version"),
            below = {
                // Ready: where not to open it, and what Android should ask (UpdateInstallRule.readyHint).
                if (state.ready && !state.busy && state.error.isEmpty()) {
                    Text(
                        state.readyHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("setting_update_ready_hint")
                    )
                }
                if (state.offerBrowser || (state.available && state.sentLatest && !state.busy)) {
                    RowLink(
                        text = com.example.update.AppUpdater.BROWSER_ACTION,
                        onClick = onBrowser,
                        modifier = Modifier.testTag("setting_update_browser")
                    )
                }
            },
            trailing = if (looks && !otherKey && (!state.busy || state.canCancel)) {
                {
                    SettingTextAction(
                        text = if (state.available) state.actionLabel else "Check now",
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
                title = "From FTATube",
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
        Text(text = value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A Settings card: its title on the icon column, then rows that carry their own 16 dp edges (so
 * a row's ripple spans the card). Without a [title] the first row heads the card. On dark, a fill a
 * little above black ([SettingsCardDark]) and no shadow (a shadow cannot show on black); on the
 * light cream, the cream with a soft shadow.
 */
@Composable
internal fun SettingsSectionCard(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (dark) SettingsCardDark else MaterialTheme.colorScheme.surface,
            // Given, not matched: Material picks text colours by exact container colour.
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (dark) 0.dp else 3.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = SettingRowSpec.Edge, end = SettingRowSpec.Edge, top = 8.dp, bottom = 4.dp)
                )
            }
            content()
        }
    }
}
