package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Backup
import com.example.data.BackupFolder
import com.example.data.formatAgo
import com.example.recommend.DislikeCounts
import com.example.recommend.RecRanker
import com.example.recommend.RecStats
import com.example.data.ShieldPreferencesState
import com.example.data.ThemeMode
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.example.data.formatCount
import com.example.data.formatSpeedBadge
import com.example.ui.BlockCounts
import com.example.ui.AutoplayDiagnostics
import com.example.ui.FallbackDiagnostics
import com.example.offline.UpNextCache
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Timer
import com.example.ui.StartDiagnostics
import com.example.download.SmartDownloads
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import java.util.Locale
import com.example.ui.components.AskSparkleIcon
import com.example.ui.components.FlareSwitch
import com.example.ui.components.StillWatchingSheet
import com.example.ui.components.flareBackground
import com.example.ui.components.flareTint
import com.example.data.durationLabel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.saveable.rememberSaveable

@Composable
fun SettingsScreen(
    preferences: ShieldPreferencesState,
    blockCounts: BlockCounts,
    lastStart: StartDiagnostics?,
    pipStats: PipStats,
    recentBlocked: List<String>,
    onClose: () -> Unit,
    /** Play/pause taps the page missed and the app applied (this session), and what was on top. */
    tapFixes: Pair<Int, String> = 0 to "",
    /** Autoplay while the app was hidden (this session). */
    autoplayDiagnostics: AutoplayDiagnostics = AutoplayDiagnostics(),
    /** The up-next cache, and the last switch to downloaded songs (this session). */
    upNextStats: UpNextCache.Stats = UpNextCache.Stats(),
    fallbackDiagnostics: FallbackDiagnostics = FallbackDiagnostics(),
    onToggleAdBlock: (Boolean) -> Unit,
    onToggleSponsorSkip: (Boolean) -> Unit,
    onToggleBackgroundPlay: (Boolean) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onSetThemeMode: (String) -> Unit,
    onResetCounts: () -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onToggleShowStartTime: (Boolean) -> Unit,
    /** Diagnostics: the last Ask answers' timings. */
    askTrace: List<String> = emptyList(),
    onSetSmartSize: (Int) -> Unit,
    onRefreshSmart: () -> Unit,
    onResetDownloadQuality: (Boolean) -> Unit,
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
    onImportTakeoutHistory: () -> Unit,
    /** Channels hidden with "Don't recommend channel". */
    hiddenChannels: Int = 0,
    onShowHiddenChannels: () -> Unit = {},
    /** Home's and the Music tab's last week and what their rankings learned (null: being read). */
    recStats: Pair<RecStats, RecStats>? = null,
    /** Ask about videos (Gemini): a key is saved, and the last key check's result. */
    geminiHasKey: Boolean = false,
    geminiKeyStatus: String = "",
    onToggleAsk: (Boolean) -> Unit = {},
    onSaveGeminiKey: (String) -> Unit = {},
    onCheckGeminiKey: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    var showStillWatching by rememberSaveable { mutableStateOf(false) }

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
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to browser")
                    }
                    Text("Settings", style = MaterialTheme.typography.titleLarge)
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    SettingsSectionCard(title = "Ad shield") {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            StatBlock(value = formatCount(blockCounts.ads), label = "ads blocked")
                            StatBlock(value = formatCount(blockCounts.requests), label = "ad & tracker requests")
                        }
                        TextButton(
                            onClick = onResetCounts,
                            modifier = Modifier.align(Alignment.End).testTag("reset_counts_button")
                        ) { Text("Reset counters", modifier = Modifier.flareTint()) }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        SettingToggleRow(
                            icon = Icons.Default.Shield,
                            title = "Block ads & trackers",
                            subtitle = "Removes video ads before they load, hides ad slots and blocks tracking requests",
                            checked = preferences.adBlockEnabled,
                            onCheckedChange = onToggleAdBlock,
                            testTag = "setting_adblock_switch"
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        SettingToggleRow(
                            icon = Icons.Default.FastForward,
                            title = "Skip sponsor segments",
                            subtitle = "Skips sponsor reads, self-promotion and subscribe reminders (SponsorBlock)",
                            checked = preferences.sponsorSkipEnabled,
                            onCheckedChange = onToggleSponsorSkip,
                            testTag = "setting_sponsor_skip_switch"
                        )
                    }
                }

                item {
                    DiagnosticsCard(
                        lastStart = lastStart,
                        pipStats = pipStats,
                        tapFixes = tapFixes,
                        autoplay = autoplayDiagnostics,
                        upNext = upNextStats,
                        fallback = fallbackDiagnostics,
                        recentBlocked = recentBlocked,
                        showStartTime = preferences.showStartTime,
                        onToggleShowStartTime = onToggleShowStartTime,
                        askTrace = askTrace
                    )
                }

                item {
                    SettingsSectionCard(title = "Playback") {
                        SettingToggleRow(
                            icon = Icons.Default.Headphones,
                            title = "Background play",
                            subtitle = "Keep playing with the screen off or in another app, with lock-screen controls",
                            checked = preferences.backgroundPlayEnabled,
                            onCheckedChange = onToggleBackgroundPlay,
                            testTag = "setting_bg_play_switch"
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        SettingToggleRow(
                            icon = Icons.Default.PictureInPictureAlt,
                            title = "Picture-in-picture on Home",
                            subtitle = "Pop the playing video into a floating window when you leave the app",
                            checked = preferences.autoPipOnLeave,
                            onCheckedChange = onToggleAutoPip,
                            testTag = "setting_auto_pip_switch"
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        SettingToggleRow(
                            icon = Icons.Default.SkipNext,
                            title = "Autoplay",
                            subtitle = "Play the next video or song when one ends, also with the screen off and in picture-in-picture. When off, only playlists, mixes and YouTube Music's queue continue in the background",
                            checked = preferences.autoplayEnabled,
                            onCheckedChange = onToggleAutoplay,
                            testTag = "setting_autoplay_switch"
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        // Off or a time, chosen in a sheet (StillWatchingSheet, below).
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showStillWatching = true }
                                .padding(vertical = 6.dp)
                                .testTag("setting_still_watching_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp).flareTint())
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Ask if I'm still watching", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Pauses if nobody answers within a minute",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SettingValue(
                                text = durationLabel(preferences.stillWatchingMinutes),
                                active = preferences.stillWatchingMinutes > 0
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenSleepTimer() }
                                .padding(vertical = 6.dp)
                                .testTag("setting_sleep_timer_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp).flareTint())
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sleep timer", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Pause after 15 min to 1 hour, or at the end of the video or song (also in the player)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SettingValue(
                                text = when {
                                    sleepLabel.isBlank() -> "Off"
                                    sleepLabel == "end" -> "End"
                                    else -> sleepLabel
                                },
                                active = sleepLabel.isNotBlank()
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenSpeedSheet() }
                                .padding(vertical = 6.dp)
                                .testTag("setting_open_speed_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp).flareTint())
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Playback speed", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = if (preferences.rememberSpeedAcrossVideos) "Kept for every video" else "Resets to 1.0x on each new video",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatSpeedBadge(preferences.playbackSpeed),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.flareTint()
                            )
                        }
                    }
                }

                item {
                    SettingsSectionCard(title = "Appearance") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp).flareTint())
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("Theme", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "The app and YouTube's pages in it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                ThemeMode.SYSTEM to "Match device",
                                ThemeMode.LIGHT to "Light",
                                ThemeMode.DARK to "Dark"
                            ).forEach { (mode, label) ->
                                val selected = preferences.themeMode == mode
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(if (selected) Modifier.flareBackground(RoundedCornerShape(12.dp)) else Modifier)
                                        .selectable(selected = selected, role = Role.RadioButton) { onSetThemeMode(mode) }
                                        .testTag("setting_theme_$mode")
                                ) {
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).then(if (selected) Modifier.flareTint() else Modifier),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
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
                        onResetDownloadQuality = onResetDownloadQuality,
                        onToggleUpNextCache = onToggleUpNextCache
                    )
                }

                item {
                    AskSettingsCard(
                        enabled = preferences.askEnabled,
                        hasKey = geminiHasKey,
                        keyStatus = geminiKeyStatus,
                        onToggle = onToggleAsk,
                        onSaveKey = onSaveGeminiKey,
                        onCheckKey = onCheckGeminiKey
                    )
                }

                item {
                    SettingsSectionCard(title = "Recommendations") {
                        Text(
                            text = "Home and the Music tab pick videos and songs on this phone, from what you watch and " +
                                "listen to here. Nothing is sent to an account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        recStats?.let { (home, music) ->
                            RecStatsBlock("Home", home, music = false)
                            RecStatsBlock("Music (Quick picks)", music, music = true)
                        }
                        if (hiddenChannels > 0) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    if (hiddenChannels == 1) "1 channel hidden (\"Don't recommend channel\")"
                                    else "$hiddenChannels channels hidden (\"Don't recommend channel\")",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onShowHiddenChannels, modifier = Modifier.testTag("show_hidden_channels")) {
                                    Text("Show again", modifier = Modifier.flareTint())
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsSectionCard(title = "Backup & restore") {
                        Text(
                            text = "No account needed: subscriptions, playlists, likes, history, searches and settings " +
                                "are saved in one file. Import it on a new phone to continue where you left off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = onExportBackup, modifier = Modifier.weight(1f).testTag("backup_export")) {
                                Text("Export", modifier = Modifier.flareTint())
                            }
                            OutlinedButton(onClick = onImportBackup, modifier = Modifier.weight(1f).testTag("backup_import")) {
                                Text("Import", modifier = Modifier.flareTint())
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        SettingToggleRow(
                            icon = Icons.Default.Backup,
                            title = "Automatic daily backup",
                            subtitle = if (preferences.autoBackupFolder.isBlank()) "Pick a folder once (for example a Google Drive folder)"
                            else "To ${BackupFolder.displayName(preferences.autoBackupFolder)}" +
                                (if (preferences.lastAutoBackupAt > 0) " \u2022 last ${formatAgo(preferences.lastAutoBackupAt)}" else "") +
                                " \u2022 keeps the newest 7",
                            checked = preferences.autoBackupEnabled && preferences.autoBackupFolder.isNotBlank(),
                            onCheckedChange = { on ->
                                if (on && preferences.autoBackupFolder.isBlank()) onChooseBackupFolder() else onToggleAutoBackup(on)
                            },
                            testTag = "backup_auto_switch"
                        )
                        if (preferences.autoBackupFolder.isNotBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = onChooseBackupFolder) { Text("Change folder", modifier = Modifier.flareTint()) }
                                TextButton(onClick = onBackupNow) { Text("Back up now", modifier = Modifier.flareTint()) }
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ListEntryRow(
                            icon = Icons.Default.History,
                            title = "Import YouTube history",
                            subtitle = "watch-history.json from Google Takeout (JSON format) seeds history and recommendations",
                            onClick = onImportTakeoutHistory,
                            trailing = null
                        )
                    }
                }
            }
        }
    }

    if (showStillWatching) {
        StillWatchingSheet(
            minutes = preferences.stillWatchingMinutes,
            onSelect = onSetStillWatching,
            onDismiss = { showStillWatching = false }
        )
    }
}

/**
 * A row's current value at its end ("45 min", "Off"): bold, in the logo's colours when [active].
 * 12 dp from the row's text (they ran together: "videoOff") and at least a switch wide, so the
 * text beside it wraps where a switch row's does.
 */
@Composable
private fun SettingValue(text: String, active: Boolean) {
    Box(contentAlignment = Alignment.CenterEnd, modifier = Modifier.padding(start = 12.dp).widthIn(min = 52.dp)) {
        // The gradient spans the text itself, not the box around it.
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold,
            modifier = if (active) Modifier.flareTint() else Modifier
        )
    }
}

/** One list's last week and what its ranking learned, in plain words. */
@Composable
private fun RecStatsBlock(title: String, s: RecStats, music: Boolean) {
    val watched = if (music) "listened to most of the way" else "watched most of the way"
    val new = if (music) "by artists new to you" else "from channels new to you"
    val lines = buildList {
        add(
            "Last 7 days: ${s.shown} shown, ${s.opened} opened, ${s.good} $watched" +
                (if (s.goodNew > 0) " (${s.goodNew} $new)" else "") + "."
        )
        if (s.leftAtOnce > 0) add("${s.leftAtOnce} left within seconds (suggested less from then on).")
        dislikesLine(s.dislikes, music)?.let(::add)
        if (s.playShare >= 0) add("${Math.round(s.playShare * 100)} % of the time you ${if (music) "listened" else "watched"} started here.")
        add(
            if (s.learning) "Learning from your choices: ${s.learnedFrom} picks, ${s.learnedGood} good ones" +
                (if (s.learnedAt > 0) " (updated ${formatAgo(s.learnedAt)})." else ".")
            else "Starts learning from your choices after ${RecRanker.MIN_ROWS} picks (now ${s.learnedFrom})."
        )
    }
    Spacer(modifier = Modifier.height(10.dp))
    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    lines.forEach {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * How dislikes acted on the list when it was last made, counts only (the measure of the softer
 * dislikes: a channel is lowered by its dislikes and left out of new suggestions only after 2);
 * null before a list has counted them.
 */
internal fun dislikesLine(d: DislikeCounts?, music: Boolean): String? {
    d ?: return null
    val what = if (music) "artist" else "channel"
    return "Dislikes at the last update: ${d.lowered} $what${if (d.lowered == 1) "" else "s"} lowered, " +
        "${d.leftOut} left out (2 or more dislikes)."
}

/** Smart download size, refresh, and the remembered download qualities. */
@Composable
private fun DownloadsCard(
    preferences: ShieldPreferencesState,
    onSetSmartSize: (Int) -> Unit,
    onRefreshSmart: () -> Unit,
    onResetDownloadQuality: (Boolean) -> Unit,
    onToggleUpNextCache: (Boolean) -> Unit
) {
    SettingsSectionCard(title = "Downloads") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp).flareTint())
            Spacer(modifier = Modifier.width(10.dp))
            Text("Smart downloads (music)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Text(
            "Songs picked from what you listen to (plus some new ones), kept inside the app for offline listening. " +
                "Updates once a day on Wi-Fi while charging.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))
        SmartDownloads.SIZE_OPTIONS_MB.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                row.forEach { mb ->
                    val selected = preferences.smartSizeMb == mb
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .then(if (selected) Modifier.flareBackground(RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { onSetSmartSize(mb) }
                            .testTag("smart_size_$mb")
                    ) {
                        Text(
                            sizeLabel(mb),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).then(if (selected) Modifier.flareTint() else Modifier),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            buildString {
                if (preferences.smartSizeMb > 0) {
                    append("≈ ${SmartDownloads.estimatedSongs(preferences.smartSizeMb)} songs (M4A, about 1 MB per minute)")
                } else {
                    append("Off")
                }
                if (preferences.lastSmartRefreshAt > 0) append(" · last update ${formatAgo(preferences.lastSmartRefreshAt)}")
                if (preferences.smartSummary.isNotBlank()) append(": ${preferences.smartSummary}")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (preferences.smartSizeMb > 0) {
            TextButton(onClick = onRefreshSmart, modifier = Modifier.testTag("smart_refresh_now")) {
                Text("Refresh now (on Wi-Fi)", modifier = Modifier.flareTint())
            }
        }
        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        SettingToggleRow(
            icon = Icons.Default.CloudOff,
            title = "Keep next songs ready",
            subtitle = "While YouTube Music plays, its next ${UpNextCache.WINDOW} songs are downloaded (also on mobile data), " +
                "so they play if the connection drops. Kept in the app's cache, at most " +
                "${UpNextCache.CAP_BYTES / (1024 * 1024)} MB, emptied when the app is swiped away. " +
                "Without a connection, downloaded songs play in any case.",
            checked = preferences.upNextCacheEnabled,
            onCheckedChange = onToggleUpNextCache,
            testTag = "setting_up_next_cache_switch"
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        QualityLine("Video download quality", preferences.downloadVideoQuality) { onResetDownloadQuality(false) }
        QualityLine("Song download quality", preferences.downloadMusicQuality) { onResetDownloadQuality(true) }
        Text(
            "Downloads are saved to Movies/StreamShield and Music/StreamShield.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun QualityLine(title: String, remembered: Int, onReset: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                when {
                    remembered < 0 -> "Ask each time"
                    remembered == 0 -> "Audio only (remembered)"
                    else -> "${remembered}p (remembered)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (remembered >= 0) TextButton(onClick = onReset) { Text("Ask again", modifier = Modifier.flareTint()) }
    }
}

private fun sizeLabel(mb: Int): String = when {
    mb <= 0 -> "Off"
    mb >= 1024 -> "${mb / 1024} GB"
    else -> "$mb MB"
}

/** Playback interruptions seen in picture-in-picture (shown in Diagnostics). */
data class PipStats(val refusedPauses: Int, val systemPauses: Int, val stalls: Int)

/** What happened while the last video started: helps tell ad-related delays from other ones. */
@Composable
private fun DiagnosticsCard(
    lastStart: StartDiagnostics?,
    pipStats: PipStats,
    tapFixes: Pair<Int, String>,
    autoplay: AutoplayDiagnostics,
    upNext: UpNextCache.Stats,
    fallback: FallbackDiagnostics,
    recentBlocked: List<String>,
    showStartTime: Boolean,
    onToggleShowStartTime: (Boolean) -> Unit,
    askTrace: List<String>
) {
    SettingsSectionCard(title = "Diagnostics") {
        SettingToggleRow(
            icon = Icons.Default.Speed,
            title = "Show start time",
            subtitle = "A short note each time a video starts: how long it took and how many ads were removed",
            checked = showStartTime,
            onCheckedChange = onToggleShowStartTime,
            testTag = "setting_show_start_time_switch"
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        if (lastStart == null) {
            Text(
                text = "Play a video to see how long it took to start.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = lastStart.title.ifBlank { "Last video" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            // A long gap between these two means the player waited; a slow first one means the
            // page / network was slow.
            DiagnosticLine(
                "Video data loaded",
                if (lastStart.loadMs >= 0) String.format(Locale.US, "%.1f s", lastStart.loadMs / 1000.0) else "?"
            )
            DiagnosticLine(
                "Playback started",
                if (lastStart.startMs >= 0) String.format(Locale.US, "%.1f s", lastStart.startMs / 1000.0) else "?"
            )
            if (lastStart.freshLoad) {
                // A video page loaded from the app (its lists, a link): when YouTube's page was
                // ready, timed from the page's start like the two lines above. A video playing
                // long before its controls and list are drawn shows up here.
                val ms = { v: Int -> if (v >= 0) String.format(Locale.US, "%.1f s", v / 1000.0) else "not seen" }
                DiagnosticLine("YouTube's scripts ready", ms(lastStart.domMs))
                DiagnosticLine("Player controls built", ms(lastStart.controlsMs))
                DiagnosticLine("Title / list under the video", ms(lastStart.pageMs))
                if (lastStart.tapToPageMs >= 0) {
                    DiagnosticLine("From the tap to the page's start", ms(lastStart.tapToPageMs))
                }
                if (lastStart.appOpenMs >= 0) {
                    DiagnosticLine(
                        "App open for (at the tap)",
                        String.format(Locale.US, "%.0f s", lastStart.appOpenMs / 1000.0)
                    )
                }
            }
            DiagnosticLine("Ad shield", if (lastStart.adBlockEnabled) "on" else "off")
            DiagnosticLine("Ads removed before playback", lastStart.adsPruned.toString())
            DiagnosticLine(
                "Time in ad state",
                if (lastStart.adMs > 0) String.format(Locale.US, "%.1f s", lastStart.adMs / 1000.0) else "none"
            )
            DiagnosticLine("17 s player timers skipped", lastStart.timersBoosted.toString())
        }
        if (pipStats.refusedPauses > 0 || pipStats.systemPauses > 0 || pipStats.stalls > 0) {
            DiagnosticLine("PiP: page pauses refused", pipStats.refusedPauses.toString())
            DiagnosticLine("PiP: system pauses", pipStats.systemPauses.toString())
            DiagnosticLine("PiP: stalls (waiting for data)", pipStats.stalls.toString())
        }
        if (tapFixes.first > 0) {
            DiagnosticLine("Play/pause taps the page missed (fixed)", tapFixes.first.toString())
            DiagnosticLine("On top of the button", tapFixes.second.ifBlank { "?" })
        }
        if (autoplay.method.isNotBlank()) {
            val how = when (autoplay.method) {
                "page" -> "opened the next video"
                "queue" -> "YouTube Music's next track"
                "player" -> "the page's next track"
                "none" -> "nothing to play next"
                "app" -> "back from downloaded songs"
                else -> autoplay.method
            }
            val at = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(autoplay.methodAt))
            DiagnosticLine("Autoplay in the background ($at)", how)
        }
        if (autoplay.gapResult.isNotBlank()) {
            DiagnosticLine("Next video after one ended in the background", autoplay.gapResult)
        }
        if (upNext.songs > 0 || upNext.fetched > 0 || upNext.failed > 0) {
            DiagnosticLine(
                "Next songs ready (cache)",
                String.format(Locale.US, "%d songs, %.1f MB", upNext.songs, upNext.bytes / (1024.0 * 1024.0))
            )
            DiagnosticLine("Next songs downloaded / failed", "${upNext.fetched} / ${upNext.failed}")
        }
        if (fallback.at > 0) {
            val at = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(fallback.at))
            DiagnosticLine(
                "Downloaded songs instead of YouTube Music ($at)",
                fallback.reason + (if (fallback.songs > 0) ", ${fallback.songs} songs" else "")
            )
            if (fallback.stopped.isNotBlank()) DiagnosticLine("Downloaded songs stopped", fallback.stopped)
            if (fallback.back.isNotBlank()) DiagnosticLine("Back to YouTube Music", fallback.back)
        }
        if (askTrace.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Ask: last answers",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            askTrace.forEach { entry ->
                Text(
                    text = entry,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 3.dp)
                )
            }
        }
        if (recentBlocked.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Recently blocked requests",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            recentBlocked.take(8).forEach { entry ->
                Text(
                    text = entry,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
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

/**
 * Ask about videos (optional, off by default): the switch, and while it is on the user's own
 * Gemini key (masked; kept on this phone, see GeminiKeyStore), a check, the page where a free key
 * is made, and what the free tier means for privacy and limits.
 */
@Composable
private fun AskSettingsCard(
    enabled: Boolean,
    hasKey: Boolean,
    keyStatus: String,
    onToggle: (Boolean) -> Unit,
    onSaveKey: (String) -> Unit,
    onCheckKey: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    SettingsSectionCard(title = "Ask (AI)") {
        SettingToggleRow(
            // The ✦ of the button under videos (SettingToggleRow paints it in the logo's gradient).
            icon = AskSparkleIcon,
            title = "Ask about videos",
            subtitle = "A ✦ button under videos answers questions about them (summaries, quizzes, anything you ask) " +
                "with Google's Gemini, using your own free key",
            checked = enabled,
            onCheckedChange = onToggle,
            testTag = "setting_ask_switch"
        )
        if (!enabled) return@SettingsSectionCard
        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        var key by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var show by remember { mutableStateOf(false) }
        androidx.compose.material3.OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            singleLine = true,
            label = { Text(if (hasKey) "Gemini key (saved)" else "Gemini API key") },
            placeholder = { Text(if (hasKey) "Paste a new key to replace it" else "Paste your key") },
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
        Row(verticalAlignment = Alignment.CenterVertically) {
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
        }
        if (keyStatus.isNotBlank()) {
            Text(keyStatus, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
        }
        Text(
            "The key is free as long as you don't set up billing in Google AI Studio: without billing nothing can be " +
                "charged, and past the free limits Gemini only asks you to wait. " +
                "Your key stays on this phone (not in backups). On Gemini's free tier, Google may use what you send " +
                "(your questions, the video's captions and link) to improve its products. The free tier allows a limited " +
                "number of questions a day, and Gemini can watch up to 8 hours of video a day for videos without captions.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (hasKey) {
            TextButton(onClick = { onSaveKey("") }, contentPadding = PaddingValues(0.dp)) {
                Text("Remove key", color = MaterialTheme.colorScheme.error)
            }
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

@Composable
private fun ListEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.flareTint()
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp).flareTint()
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        FlareSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
