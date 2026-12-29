package com.example

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Icon as GraphicsIcon
import android.os.Build
import android.app.UiModeManager
import com.example.data.ThemeMode
import com.example.data.UploadNotifications
import com.example.ui.UploadAlertPermission
import com.example.ui.UploadAlertsUi
import com.example.ui.theme.isAppInDarkTheme
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import com.example.ui.components.AccelerateDecelerateEasing
import com.example.ui.components.FloatingClipShape
import com.example.ui.components.FloatingPlayer
import com.example.ui.components.FloatingPlayerControls
import com.example.ui.components.DecelerateEasing
import com.example.recap.RecapShare
import com.example.recommend.ChannelAvatars
import com.example.ui.components.LocalChannelAvatars
import com.example.ui.components.LocalTabReselects
import com.example.ui.components.LocalTabsCover
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.VideoMenuActions
import com.example.ui.components.ItemMenuSheet
import com.example.ui.components.TabsCover
import com.example.ui.components.Motion
import com.example.ui.components.remainingMs
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import com.example.ui.PullSource
import com.example.ui.components.PullToRefreshContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.browser.BrowserController
import com.example.browser.YouTubePageTheme
import com.example.browser.BrowsePageController
import com.example.browser.ShortsPageController
import com.example.browser.MusicSwipe
import com.example.browser.PullDownRule
import com.example.data.OfflineItemEntity
import com.example.data.WebVideoState
import com.example.data.OfflineStatus
import com.example.offline.OfflinePlayerController
import com.example.ui.PlaybackSource
import com.example.ui.LyricsAvailability
import com.example.ui.components.DownloadQualitySheet
import com.example.ui.components.NowPlayingDownloadStrip
import com.example.ui.screens.BrowsePageScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.OfflinePlayerScreen
import com.example.ui.screens.SettingsPage
import androidx.compose.foundation.layout.Column
import com.example.data.BackupManager
import com.example.data.ImportMode
import com.example.imports.ImportTexts
import com.example.imports.NewPipeExport
import com.example.data.formatAgo
import com.example.data.youTubeLinkOrNull
import com.example.service.BackgroundPlaybackService
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.widget.MusicWidget
import com.example.ui.AppTab
import com.example.ui.HOME_URL
import com.example.data.isYouTubeVideoPage
import com.example.ui.LibraryRoute
import com.example.ui.MUSIC_HOME_URL
import com.example.ui.StreamShieldViewModel
import com.example.ui.components.AppNavigationBar
import com.example.ui.components.MiniPlayer
import com.example.ui.components.SleepTimerSheet
import com.example.ui.components.PlayQueueSheet
import com.example.data.SleepRule
import com.example.data.VideoQuality
import com.example.ui.components.TabsScaffold
import com.example.ui.components.VideoActionsSheet
import com.example.ui.components.PlaybackSpeedBottomSheet
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MusicScreen
import com.example.ui.screens.MusicListActions
import com.example.ui.screens.MusicPlaylistScreen
import com.example.ui.screens.SongMenuActions
import com.example.ui.MusicListRoute
import com.example.data.PlaylistKind
import com.example.data.PlaylistKindRule
import com.example.ui.screens.RecapActions
import com.example.ui.screens.PipStats
import com.example.ui.screens.SubscriptionsScreen
import com.example.ui.screens.ShortsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SyncSettingsActions
import com.example.sync.CloudflareSetup
import com.example.sync.SyncClipboard
import com.example.sync.SyncController
import com.example.sync.SyncScanner
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.GraphicsLayerScope

class MainActivity : ComponentActivity() {

    private val viewModel: StreamShieldViewModel by viewModels()
    private lateinit var browser: BrowserController
    private lateinit var browsePage: BrowsePageController
    private lateinit var shortsPage: ShortsPageController
    private lateinit var offline: OfflinePlayerController
    private var pipJustClosed = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * New upload alerts turned on without the notification permission (Android 13+): asked here,
     * registered on the activity so the answer arrives even if Android recreated it meanwhile.
     */
    private val uploadAlertsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val canAskAgain = Build.VERSION.SDK_INT >= 33 &&
            ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)
        val allowed = UploadNotifications.allowed(this)
        viewModel.onNotificationsChecked(allowed)
        when (UploadAlertPermission.afterAsk(granted, allowed, canAskAgain)) {
            UploadAlertPermission.After.ENABLE -> viewModel.toggleUploadAlerts(true)
            UploadAlertPermission.After.REFUSED -> viewModel.showBanner("Upload alerts need notifications")
            UploadAlertPermission.After.OPEN_SETTINGS -> viewModel.showUploadAlertsBlocked(true)
        }
    }

    /** Settings → New upload alerts turned on: on at once when notifications can show, else Android is asked. */
    private fun turnOnUploadAlerts() {
        val allowed = UploadNotifications.allowed(this)
        viewModel.onNotificationsChecked(allowed)
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        when (UploadAlertPermission.start(Build.VERSION.SDK_INT, allowed, granted)) {
            UploadAlertPermission.Start.ENABLE -> viewModel.toggleUploadAlerts(true)
            UploadAlertPermission.Start.ASK -> {
                openingOwnScreen()
                runCatching { uploadAlertsPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    .onFailure { viewModel.showUploadAlertsBlocked(true) }
            }
            UploadAlertPermission.Start.OPEN_SETTINGS -> viewModel.showUploadAlertsBlocked(true)
        }
    }

    /**
     * Sync codes ("I already sync on another device", "Add a computer") are scanned with ZXing's
     * camera screen ([SyncScanner]). Registered here, not in Compose, so a result still arrives if
     * Android recreated the app while the camera was open.
     */
    private val syncScan = registerForActivityResult(ScanContract()) { result ->
        val missingPermission = result.originalIntent?.hasExtra(Intents.Scan.MISSING_CAMERA_PERMISSION) == true
        when (val outcome = SyncScanner.outcome(result.contents, missingPermission, canAskForCamera())) {
            is SyncScanner.Outcome.Code -> viewModel.onSyncCodeScanned(outcome.code)
            is SyncScanner.Outcome.Failed -> viewModel.onSyncScanFailed(outcome.message)
            SyncScanner.Outcome.Cancelled -> Unit
        }
    }

    /** The camera, asked for only when a scan starts. */
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openSyncScanner() else viewModel.onSyncScanFailed(SyncScanner.refusedMessage(canAskForCamera()))
    }

    private fun canAskForCamera(): Boolean =
        ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.CAMERA)

    /**
     * Until when (uptime ms) the app is opening a screen of its own over itself: Android's camera
     * question or the code scanner. Android 8-11 call [onUserLeaveHint] for that too (as for any
     * activity started without FLAG_ACTIVITY_NO_USER_ACTION), and with a video playing the
     * picture-in-picture started there closed Settings, then failed (Android allows it there only
     * when switching to another app) with a banner saying PiP was turned off.
     */
    private var ownScreenOpeningUntil = 0L

    private fun openingOwnScreen() {
        ownScreenOpeningUntil = android.os.SystemClock.uptimeMillis() + OWN_SCREEN_LEAVE_HINT_MS
    }

    /** A tap on a "scan" button in Settings → Sync: the camera permission first, then the scanner. */
    private fun startSyncScan() {
        val hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val allowed = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        when (SyncScanner.start(hasCamera, allowed)) {
            SyncScanner.Start.SCAN -> openSyncScanner()
            SyncScanner.Start.ASK_CAMERA -> {
                openingOwnScreen()
                runCatching { cameraPermission.launch(Manifest.permission.CAMERA) }
                    .onFailure { viewModel.onSyncScanFailed(SyncScanner.NOT_AVAILABLE) }
            }
            SyncScanner.Start.NO_CAMERA -> viewModel.onSyncScanFailed(SyncScanner.NO_CAMERA)
        }
    }

    private fun openSyncScanner() {
        try {
            openingOwnScreen()
            syncScan.launch(SyncScanner.options())
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "Code scanner failed to open: ${e.javaClass.name}: ${e.message?.take(200)}")
            viewModel.onSyncScanFailed(SyncScanner.NOT_AVAILABLE)
        }
    }

    /** Play/pause button inside the picture-in-picture window. */
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE -> PlaybackCommands.send(PlaybackCommand.TOGGLE)
                ACTION_PIP_NEXT -> PlaybackCommands.send(PlaybackCommand.NEXT)
                ACTION_PIP_PREVIOUS -> PlaybackCommands.send(PlaybackCommand.PREVIOUS)
            }
        }
    }

    /**
     * Test builds only (-PwebviewDebug=true; registered in onCreate, nothing in other builds):
     * emulators cannot scan, so a sync code arrives as `adb shell am broadcast -a
     * com.example.sync.TEST_SCAN --es code 'ss-sync:1:...'` and is handled as if scanned, and
     * `am broadcast -a com.example.sync.TEST_SNAPSHOT` uploads a snapshot at once (to test catching
     * up from one without 2,000 batches or 7 days). Only
     * senders holding DUMP (adb's shell has it, other apps cannot get it) reach it: a code sent
     * by another app could otherwise hand it the library's secret.
     */
    private val syncTestScanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == SyncController.TEST_SNAPSHOT_ACTION) viewModel.syncSnapshotNow()
            else intent?.getStringExtra(SyncController.TEST_SCAN_EXTRA)?.let(viewModel::onSyncCodeScanned)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Android 12+: the app's own night mode follows the theme setting, so the window behind
        // the screens and YouTube's pages (they take light or dark from the app's theme) match
        // the app's screens. The system keeps it, so the next start is right from the first frame.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uiMode = getSystemService(UiModeManager::class.java)
            lifecycleScope.launch {
                viewModel.themeModeSetting.collect { mode ->
                    uiMode?.setApplicationNightMode(
                        when (mode) {
                            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
                            else -> UiModeManager.MODE_NIGHT_AUTO
                        }
                    )
                }
            }
        }

        browser = BrowserController(this, viewModel)
        browsePage = BrowsePageController(this, viewModel)
        // The Shorts tab's page: its WebView is made only when the tab is first shown.
        shortsPage = ShortsPageController(this, viewModel)
        offline = OfflinePlayerController(this, viewModel)

        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_TOGGLE)
                addAction(ACTION_PIP_NEXT)
                addAction(ACTION_PIP_PREVIOUS)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (BuildConfig.WEBVIEW_DEBUG) {
            ContextCompat.registerReceiver(
                this,
                syncTestScanReceiver,
                IntentFilter(SyncController.TEST_SCAN_ACTION).apply { addAction(SyncController.TEST_SNAPSHOT_ACTION) },
                Manifest.permission.DUMP,
                null,
                ContextCompat.RECEIVER_EXPORTED
            )
        }
        observePlaybackForWindow()
        requestNotificationPermissionOnce()
        // Native screens ask for pages through the view model; the WebView lives here.
        // Videos open inside the loaded YouTube page when possible (no reload), else load.
        lifecycleScope.launch { viewModel.openUrlRequests.collect { open -> browser.open(open.url, seekIfShown = open.seekIfShown, then = open.then) } }
        // Songs into YouTube Music's own queue (Play next / Add to queue of the app's music lists);
        // with no YouTube Music page to take them, they play.
        lifecycleScope.launch {
            viewModel.musicQueueRequests.collect { request ->
                browser.musicQueueAdd(
                    request,
                    onAccepted = { viewModel.onMusicQueueAccepted(request) },
                    onRefused = { viewModel.onMusicQueueRefused(request) }
                )
            }
        }
        // Queued videos (the play queue) open the same way, also with the app hidden.
        lifecycleScope.launch { viewModel.queueOpenRequests.collect { url -> browser.open(url, autoStart = true) } }
        // Ask: the page loads a video's captions; a time in an answer jumps the video.
        lifecycleScope.launch { viewModel.askTranscriptRequests.collect { id -> browser.askTranscript(id) } }
        // Music Recap's picture: Android's share sheet (a screen of the app's own: no PiP on Android 8-11's leave hint).
        lifecycleScope.launch {
            viewModel.recap.shareRequests.collect { intent ->
                openingOwnScreen()
                runCatching { startActivity(intent) }.onFailure { viewModel.showBanner("No app to share the picture with") }
            }
        }
        lifecycleScope.launch { viewModel.seekRequests.collect { seconds -> browser.seekTo(seconds) } }
        lifecycleScope.launch { viewModel.musicPageRequests.collect { url -> browser.loadKeepingMusic(url) } }
        lifecycleScope.launch { viewModel.browseRequests.collect { url -> browsePage.load(url) } }
        // Pull-to-refresh on a web page.
        lifecycleScope.launch {
            viewModel.reloadRequests.collect { source ->
                if (source == PullSource.PLAYER) browser.refreshPage() else browsePage.reload()
            }
        }
        // A download starts playing: the web player stops.
        lifecycleScope.launch {
            viewModel.playbackSource.collect { source -> if (source == PlaybackSource.OFFLINE) browser.pause() }
        }
        // Downloaded songs while the connection was gone: YouTube Music stays paused, and
        // continues with its next song once the connection is back.
        lifecycleScope.launch { viewModel.webPauseRequests.collect { browser.pause() } }
        lifecycleScope.launch { viewModel.webStartRequests.collect { url -> browser.loadAndStart(url) } }
        // Fast start: the player page loads the site used last (no video) a few seconds after start.
        lifecycleScope.launch { viewModel.warmUpRequests.collect { url -> browser.warmUp(url) } }
        // ... and opens YouTube's connections from the empty player page each time the app shows.
        lifecycleScope.launch { viewModel.preconnectRequests.collect { browser.preconnect() } }
        // After the collectors above: a shared link is loaded through them. The music widget's
        // Play is acted on only when it started this screen, not when Android recreates the
        // screen from it later (Recents after the process ended).
        val fresh = MusicWidget.actsOnLaunch(restored = savedInstanceState != null, intentFlags = intent?.flags ?: 0)
        handleIncomingIntent(intent, widgetActions = fresh)

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val darkTheme = isAppInDarkTheme(preferences.themeMode)

            // YouTube's pages take light or dark from YouTube's own cookie when they load.
            LaunchedEffect(darkTheme) {
                if (YouTubePageTheme.apply(darkTheme)) {
                    browser.onPageThemeChanged()
                    browsePage.onPageThemeChanged()
                    shortsPage.onPageThemeChanged()
                }
            }

            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            // Channel pictures seen in YouTube's lists, for the cards (letters until then).
            val channelAvatars by ChannelAvatars.all.collectAsStateWithLifecycle()
            // Screens that hide the bottom tabs while open (the search).
            val tabsCover = remember { TabsCover() }
            // What the ⋮ sheet of a video in a list can do (save, download, share).
            val videoMenuActions = remember {
                VideoMenuActions(
                    playlists = viewModel.playlists,
                    playlistsContaining = viewModel::playlistsContaining,
                    toggleWatchLater = viewModel::toggleWatchLater,
                    togglePlaylist = viewModel::toggleInPlaylist,
                    createPlaylist = viewModel::createPlaylistWith,
                    download = viewModel::requestDownload,
                    share = { video -> shareVideo(video.videoId) },
                    playNext = viewModel::playNext,
                    addToQueue = viewModel::addToQueue,
                    blockChannel = viewModel::blockChannel
                )
            }

            MyApplicationTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(
                    LocalChannelAvatars provides channelAvatars,
                    LocalTabsCover provides tabsCover,
                    LocalVideoMenuActions provides videoMenuActions
                ) {
                    StreamShieldApp(
                        viewModel = viewModel,
                        browser = browser,
                        browsePage = browsePage,
                        shortsPage = shortsPage,
                        offline = offline,
                        onEnterPip = { enterPip() },
                        onExit = { exitToBackground() },
                        onScanSyncCode = { startSyncScan() },
                        onTurnOnUploadAlerts = { turnOnUploadAlerts() }
                    )
                }
            }
        }
    }

    /** Android's share sheet with the video's short link. */
    private fun shareVideo(videoId: String) {
        if (videoId.isBlank()) return
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://youtu.be/$videoId")
        startActivity(Intent.createChooser(send, null))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    /**
     * YouTube links opened with the app, or text shared to it ("Share → FTATube"), and the
     * music widget's taps ([widgetActions]: not for a screen Android recreated from them).
     */
    private fun handleIncomingIntent(intent: Intent?, widgetActions: Boolean = true) {
        // The summary of several upload alerts: the Subscriptions tab.
        if (intent?.action == UploadNotifications.ACTION_OPEN_SUBSCRIPTIONS) {
            viewModel.selectTab(AppTab.SUBSCRIPTIONS)
            return
        }
        // The music widget: Play when the app's player had gone plays its last song; a tap
        // elsewhere on it shows the song's player.
        if (intent?.action == MusicWidget.ACTION_PLAY_LAST || intent?.action == MusicWidget.ACTION_SHOW) {
            if (widgetActions) {
                if (intent.action == MusicWidget.ACTION_PLAY_LAST) viewModel.playLastSong() else viewModel.showNowPlaying()
            }
            return
        }
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data?.toString()
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val link = youTubeLinkOrNull(text)
        if (link == null) {
            if (intent?.action == Intent.ACTION_SEND) viewModel.showBanner("No YouTube link in what was shared")
            return
        }
        viewModel.openLink(link)
    }

    override fun onStart() {
        super.onStart()
        viewModel.setAppVisible(true)
        browsePage.onAppShown()
        shortsPage.onAppShown()
    }

    override fun onResume() {
        super.onResume()
        pipJustClosed = false
        viewModel.onSyncActivityPaused(false)
        // Notifications may have been turned on or off in Android's settings meanwhile (upload alerts).
        viewModel.onNotificationsChecked(UploadNotifications.allowed(this))
    }

    override fun onPause() {
        super.onPause()
        // Sync's Copy code: leaving pauses at once, the onStop that takes the code off the
        // clipboard comes later (SyncClipboard).
        viewModel.onSyncActivityPaused(true)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Sync's Copy code: Android 10+ lets only the app in front see the clipboard.
        viewModel.onSyncWindowFocus(SyncClipboard.Window.ACTIVITY, hasFocus)
        // In-app update: Android's confirmation takes the focus; it is shown again only while none is above the app.
        viewModel.onAppWindowFocus(hasFocus)
    }

    override fun onStop() {
        super.onStop()
        viewModel.setAppVisible(false)
        browsePage.onAppHidden()
        shortsPage.onAppHidden()
        viewModel.flushCountsNow()
        if (pipJustClosed) {
            // The PiP window was dismissed (expanding it resumes instead of stopping): stop watching.
            pipJustClosed = false
            PlaybackCommands.send(PlaybackCommand.PAUSE)
        } else {
            browser.onActivityStopped()
            if (!viewModel.preferences.value.backgroundPlayEnabled && viewModel.playbackSource.value == PlaybackSource.OFFLINE) {
                offline.player.pause()
            }
        }
    }

    override fun onDestroy() {
        unregisterReceiver(pipActionReceiver)
        if (BuildConfig.WEBVIEW_DEBUG) unregisterReceiver(syncTestScanReceiver)
        browser.destroy()
        browsePage.destroy()
        shortsPage.destroy()
        offline.release()
        // The WebView is gone, so leftover media controls would control nothing.
        if (isFinishing) BackgroundPlaybackService.stop(this)
        super.onDestroy()
    }

    /**
     * Android asks for memory back: the Shorts tab's page goes unless its tab is in front (it is
     * made again). On Android 14 and later only UI_HIDDEN and BACKGROUND arrive (both above
     * RUNNING_LOW), i.e. when the app is put away, which onStop already handles; older versions
     * also send the RUNNING_* levels while the app is in use.
     */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) shortsPage.onTrimMemory()
    }

    // ---------------------------------------------------------------------------------------
    // Picture-in-picture
    // ---------------------------------------------------------------------------------------

    /** Any touch or key in the app: someone is there ("Still watching?" counts from here). */
    override fun onUserInteraction() {
        super.onUserInteraction()
        viewModel.noteUserActivity()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters PiP on its own via setAutoEnterEnabled (smoother animation).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        // Not leaving: the app opened its own screen over itself (the camera question, the scanner).
        if (android.os.SystemClock.uptimeMillis() < ownScreenOpeningUntil) return
        if (viewModel.preferences.value.autoPipOnLeave && showsVideo(viewModel.videoState.value)) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        viewModel.setPipMode(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) {
            if (lifecycle.currentState == Lifecycle.State.CREATED) {
                // The PiP window was closed and Android stopped the activity before saying so
                // (seen on Android 17), so onStop could not tell: stop watching here.
                PlaybackCommands.send(PlaybackCommand.PAUSE)
            } else {
                pipJustClosed = true
            }
        }
        if (isInPictureInPictureMode) {
            viewModel.closeSettings()
            viewModel.dismissSpeedSheet()
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            viewModel.showBanner("Picture-in-picture needs Android 8.0 or newer")
            return
        }
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            viewModel.showBanner("This device does not support picture-in-picture")
            return
        }
        viewModel.closeSettings()
        // Switch the page to its PiP layout first so the window does not show a frame of app UI.
        viewModel.setPipMode(true)
        val entered = try {
            enterPictureInPictureMode(buildPipParams())
        } catch (_: Exception) {
            false
        }
        if (!entered) {
            viewModel.setPipMode(false)
            viewModel.showBanner("Picture-in-picture is turned off for this app in system settings")
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildPipParams(): PictureInPictureParams {
        val video = viewModel.videoState.value
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(pipAspectRatio(video.videoWidth, video.videoHeight))
            .setActions(pipActions(video.isPlaying))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val prefs = viewModel.preferences.value
            builder.setAutoEnterEnabled(prefs.autoPipOnLeave && showsVideo(video))
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /** Previous, play/pause, next (as many as the device allows; play/pause always). */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun pipActions(playing: Boolean): List<RemoteAction> {
        val max = try { maxNumPictureInPictureActions } catch (_: Exception) { 1 }
        if (max < 3) return listOf(playPauseAction(playing))
        return listOf(
            simplePipAction(ACTION_PIP_PREVIOUS, 201, "Previous", android.R.drawable.ic_media_previous),
            playPauseAction(playing),
            simplePipAction(ACTION_PIP_NEXT, 202, "Next", android.R.drawable.ic_media_next)
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun simplePipAction(action: String, requestCode: Int, label: String, icon: Int): RemoteAction {
        val pending = PendingIntent.getBroadcast(
            this, requestCode, Intent(action).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(GraphicsIcon.createWithResource(this, icon), label, label, pending)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun playPauseAction(playing: Boolean): RemoteAction {
        val intent = Intent(ACTION_PIP_TOGGLE).setPackage(packageName)
        val pending = PendingIntent.getBroadcast(
            this, 200, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val label = if (playing) "Pause" else "Play"
        val icon = GraphicsIcon.createWithResource(
            this,
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
        return RemoteAction(icon, label, label, pending)
    }

    /** Keeps PiP params (aspect ratio, play/pause, auto-enter) and keep-screen-on in sync. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observePlaybackForWindow() {
        lifecycleScope.launch {
            // A Short stops for a moment at every swipe (YouTube moves its one video to the next
            // Short): only a pause of a few seconds lets the screen go off, or every swipe would
            // change the window's flags (a relayout) right while the Shorts slide.
            // The first value comes at once (combine waits for every source: a delayed first
            // "false" held back keep-screen-on and the PiP params for 5 s after start).
            val shortPlaying = viewModel.shortsPlaying.transformLatest { playing ->
                if (!playing) delay(SHORTS_SCREEN_ON_GRACE_MS)
                emit(playing)
            }.onStart { emit(false) }.distinctUntilChanged()
            combine(viewModel.videoState, viewModel.preferences, shortPlaying, viewModel.shortsActive) { video, prefs, short, shortsActive ->
                PipInputs(showsVideo(video), video.videoWidth, video.videoHeight, prefs.autoPipOnLeave, short && shortsActive)
            }.distinctUntilChanged().collect { inputs ->
                // A video or a Short plays: the screen stays on.
                if (inputs.playing || inputs.shortPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                ) {
                    try {
                        setPictureInPictureParams(buildPipParams())
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    /** "playing" here means a video is playing: songs (YouTube Music, downloaded audio) keep
     * neither the screen on nor open picture-in-picture. */
    private data class PipInputs(val playing: Boolean, val width: Int, val height: Int, val autoPip: Boolean, val shortPlaying: Boolean = false)

    /** A video (not a song) is playing: keep the screen on and allow auto picture-in-picture. */
    private fun showsVideo(video: WebVideoState): Boolean =
        video.isPlaying && video.videoWidth > 0 && !video.isMusicPage

    // ---------------------------------------------------------------------------------------

    /** Back on the root page: keep playing in the background if that is on, otherwise close. */
    private fun exitToBackground() {
        val keepPlaying = viewModel.preferences.value.backgroundPlayEnabled && viewModel.videoState.value.isPlaying
        if (keepPlaying) moveTaskToBack(true) else finish()
    }

    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val prefs = getSharedPreferences("streamshield_ui", MODE_PRIVATE)
        if (!granted && !prefs.getBoolean("asked_notifications", false)) {
            prefs.edit().putBoolean("asked_notifications", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        /** A Short paused this long lets the screen go off (see observePlaybackForWindow). */
        private const val SHORTS_SCREEN_ON_GRACE_MS = 5_000L
        /** How long after opening its own screen a "user leaving" hint is that screen's (ms). */
        private const val OWN_SCREEN_LEAVE_HINT_MS = 1_500L
        private const val ACTION_PIP_TOGGLE = "com.example.action.PIP_TOGGLE"
        private const val ACTION_PIP_NEXT = "com.example.action.PIP_NEXT"
        private const val ACTION_PIP_PREVIOUS = "com.example.action.PIP_PREVIOUS"

        /** Android only accepts PiP aspect ratios between 1:2.39 and 2.39:1. */
        fun pipAspectRatio(width: Int, height: Int): Rational {
            if (width <= 0 || height <= 0) return Rational(16, 9)
            val ratio = width.toFloat() / height.toFloat()
            return when {
                ratio > 2.39f -> Rational(239, 100)
                ratio < 1f / 2.39f -> Rational(100, 239)
                else -> Rational(width, height)
            }
        }
    }
}

@Composable
fun StreamShieldApp(
    viewModel: StreamShieldViewModel,
    browser: BrowserController,
    browsePage: BrowsePageController,
    shortsPage: ShortsPageController,
    offline: OfflinePlayerController,
    onEnterPip: () -> Unit,
    onExit: () -> Unit,
    /** Settings → Sync: scan a code (the activity asks for the camera, then opens the scanner). */
    onScanSyncCode: () -> Unit = {},
    /** Settings → New upload alerts turned on (the activity asks for notifications first). */
    onTurnOnUploadAlerts: () -> Unit = {}
) {
    // Hidden bottom tabs (the search): the floating card sits lower.
    val tabsCover = LocalTabsCover.current
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    // The bottom tabs wait for the stored settings: with "Hide Shorts" off they are five, and
    // drawn from the defaults first they would be four, then five.
    val tabsReady by viewModel.preferencesLoaded.collectAsStateWithLifecycle()
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val videoState by viewModel.videoState.collectAsStateWithLifecycle()
    val showSettings by viewModel.showSettings.collectAsStateWithLifecycle()
    val showSpeedSheet by viewModel.showSpeedSheet.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val bannerAction by viewModel.bannerAction.collectAsStateWithLifecycle()
    val isInPipMode by viewModel.isInPipMode.collectAsStateWithLifecycle()
    val playerExpanded by viewModel.playerExpanded.collectAsStateWithLifecycle()
    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val libraryRoute by viewModel.libraryRoute.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    // "Hide Shorts" (Settings → Playback): the subscription lists leave them out (in the query,
    // before its limit, so Shorts no longer push videos out of the list).
    val allFeed by viewModel.feed.collectAsStateWithLifecycle()
    // Blocked channels and word filters (Settings → Filters): every list of videos the app draws
    // leaves them out (the library, the person's own, is not filtered).
    val contentFilter by viewModel.contentFilter.collectAsStateWithLifecycle()
    val feed = remember(allFeed, contentFilter) { contentFilter.feed(allFeed) }
    val feedRefresh by viewModel.feedRefresh.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val showActionsSheet by viewModel.showActionsSheet.collectAsStateWithLifecycle()
    val currentActions by viewModel.currentVideoActions.collectAsStateWithLifecycle()
    val miniPlayerDismissedFor by viewModel.miniPlayerDismissedFor.collectAsStateWithLifecycle()
    val webPageUrl by viewModel.webPageUrl.collectAsStateWithLifecycle()
    val browseTab by viewModel.browseTab.collectAsStateWithLifecycle()
    val browsePageState by viewModel.browsePage.collectAsStateWithLifecycle()
    val playbackSource by viewModel.playbackSource.collectAsStateWithLifecycle()
    val offlineExpanded by viewModel.offlineExpanded.collectAsStateWithLifecycle()
    val offlineItems by viewModel.offlineItems.collectAsStateWithLifecycle()
    val downloadSheet by viewModel.downloadSheet.collectAsStateWithLifecycle()
    val forYouState by viewModel.forYouState.collectAsStateWithLifecycle()
    val homeChips by viewModel.homeChips.collectAsStateWithLifecycle()
    val homeChip by viewModel.homeChip.collectAsStateWithLifecycle()
    val chipFeed by viewModel.chipFeed.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.searchSuggestions.collectAsStateWithLifecycle()
    val sleepLabel by viewModel.sleepLabel.collectAsStateWithLifecycle()
    val showSleepSheet by viewModel.showSleepSheet.collectAsStateWithLifecycle()
    val playQueue by viewModel.playQueue.collectAsStateWithLifecycle()
    val showQueueSheet by viewModel.showQueueSheet.collectAsStateWithLifecycle()
    val stillWatching by viewModel.stillWatching.collectAsStateWithLifecycle()
    val homeRefreshing by viewModel.homeRefreshing.collectAsStateWithLifecycle()
    val musicForYouState by viewModel.musicForYouState.collectAsStateWithLifecycle()
    val musicRefreshing by viewModel.musicRefreshing.collectAsStateWithLifecycle()
    val musicPageShown by viewModel.musicPageShown.collectAsStateWithLifecycle()
    val ytmHome by viewModel.ytmHome.collectAsStateWithLifecycle()
    val musicBrowse by viewModel.musicBrowse.collectAsStateWithLifecycle()
    val recapActions = remember {
        RecapActions(
            open = viewModel.recap::open,
            close = viewModel.recap::close,
            dismissCard = viewModel.recap::dismissCard,
            showYears = viewModel.recap::showYears,
            step = viewModel.recap::step,
            share = viewModel.recap::share,
            save = if (RecapShare.canSaveToPictures) viewModel.recap::saveToPictures else null,
            playSong = viewModel::playRecapSong,
            checkCard = viewModel.recap::checkCard
        )
    }
    val webPull by viewModel.webPull.collectAsStateWithLifecycle()
    val webRefreshing by viewModel.webRefreshing.collectAsStateWithLifecycle()
    val pendingVideo by viewModel.pendingVideo.collectAsStateWithLifecycle()
    // Only whether the Lyrics sheet is open: its lines and the line playing are read in LyricsSheetHost.
    val lyricsOpen by viewModel.lyricsOpen.collectAsStateWithLifecycle()
    val unsubscribeRequest by viewModel.unsubscribeRequest.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val pendingImport by viewModel.pendingImport.collectAsStateWithLifecycle()
    val pendingImportFiles by viewModel.importPreview.collectAsStateWithLifecycle()
    // One picker for every import (Settings and the Subscriptions tab): files are told apart by
    // their content, and Takeout may come as several zips.
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.readImport(uris)
    }
    val exportNewPipeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportNewPipeSubscriptions(uri)
    }
    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }
    val backupFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.setAutoBackupFolder(uri)
    }

    // Lowest-priority back handler: the player page and settings register their own after this one.
    BackHandler(enabled = !isInPipMode) {
        if (!viewModel.navigateBackInTabs()) onExit()
    }

    val shareCurrent: () -> Unit = {
        val id = currentActions.videoId
        if (id.isNotBlank()) {
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://youtu.be/$id")
            context.startActivity(Intent.createChooser(send, null))
        }
    }

    val offlineActive = playbackSource == PlaybackSource.OFFLINE

    // ---- player slide (like the YouTube app's player sheet) ----
    // 0 = in place, 1 = one player height below the screen. The player page stays composed (and
    // its WebView attached) at all times; while a video is open it is drawn above the tabs.
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val playerSlide = remember { Animatable(0f) }
    var playerOnTop by remember { mutableStateOf(false) }
    var playerHeightPx by remember { mutableIntStateOf(1) }
    var playerWidthPx by remember { mutableIntStateOf(1) }
    // The player page's WebView height (0: not laid out yet): sideways the video fills it, not
    // the top 16:9 of the width (FloatingPlayer.videoRect).
    var playerPageAreaPx by remember { mutableIntStateOf(0) }
    // 0 = the full video page, 1 = shrunk into the floating card (live mini-player).
    val floatProgress = remember { Animatable(0f) }
    // Where a swipe has moved the floating card (px); it fades as it goes.
    val cardDrag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    fun cardDragAlpha(cardWidth: Float): Float =
        1f - 0.6f * (cardDrag.value.getDistance() / cardWidth.coerceAtLeast(1f)).coerceIn(0f, 1f)
    val slideShowing by remember { derivedStateOf { playerSlide.value > 0.001f || floatProgress.value > 0.001f } }

    // Like the YouTube app: a video fills the screen with the player controls; Back or
    // Minimize shrinks it to the mini-player over whatever was open (tab or browse page).
    val videoPage = playerExpanded && isYouTubeVideoPage(webPageUrl)
    // "Ask about this video" (optional): its sheet lies under the open video.
    val ask by viewModel.ask.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    // Local crash reports: the You tab's card and Diagnostics (diagnostics/CrashReports.kt).
    val crashState by viewModel.crashState.collectAsStateWithLifecycle()
    // "Continue on another device": the card on Home's For you and the You tab (sync/ContinueRule.kt).
    val continueOffer by viewModel.continueOffer.collectAsStateWithLifecycle()
    val askShown = ask.open && preferences.askEnabled && videoPage && !isInPipMode && ask.videoId == videoState.videoId
    val botCheckReported by viewModel.botCheck.collectAsStateWithLifecycle()
    // YouTube's bot check: its message shows only over the video it is about (another page may
    // have been loaded since, e.g. YouTube Music from the Music tab).
    val botCheck = remember(botCheckReported, browserState.url) { com.example.browser.BotCheck.shownOn(botCheckReported, browserState.url) }
    // A player page load that failed on the network and waits to be tried again (PageLoadRetry):
    // the app's notice covers WebView's unreadable error page. Also an open inside the loaded page
    // that failed while offline (InPageOpenFallback: m.youtube shows an empty page), while the
    // page's address still names that video. (The connection itself is read inside the notice,
    // so its changes recompose only the notice.)
    // Not the native player's video (the experiment, Stage 0): its SurfaceView is not moved with
    // the scaled page, so it minimizes to the bar, as downloads do. While it plays, a notice about
    // another address never covers its picture (NativeVideoRule.noticeShown).
    val nativeVideo by browser.nativeVideo.collectAsStateWithLifecycle()
    val loadFailureReported by browser.loadFailure.collectAsStateWithLifecycle()
    val loadFailure = loadFailureReported?.takeIf { com.example.nativeplayer.NativeVideoRule.noticeShown(it.url, nativeVideo) }
    val openNoticeReported by browser.openNotice.collectAsStateWithLifecycle()
    val openNotice = openNoticeReported?.takeIf {
        com.example.data.extractYouTubeVideoId(browserState.url) == it.open.videoId &&
            com.example.nativeplayer.NativeVideoRule.noticeShown(it.open.url, nativeVideo)
    }
    // A YouTube video (not a song, download, Short or a closed one) minimizes into the live
    // floating card; everything else to the mini-player bar.
    val canFloat = playbackSource == PlaybackSource.WEB && FloatingPlayer.isWatchPage(webPageUrl) &&
        videoState.videoId.isNotBlank() && !videoState.isMusicPage && videoState.videoId != miniPlayerDismissedFor &&
        nativeVideo == null
    val floating = playerOnTop && !videoPage && canFloat
    // The Shorts tab's page on screen: as in the YouTube app, no mini-player or floating card
    // there (a video or song waits, paused, and shows again on the other tabs).
    val shortsShown by viewModel.shortsShown.collectAsStateWithLifecycle()
    val shortsOverPlayer = shortsShown && !isInPipMode

    // Durations and curves are the YouTube app's (ui/components/Motion.kt).
    LaunchedEffect(videoPage) {
        if (videoPage) {
            if (playerOnTop && floatProgress.value > 0f) {
                // From the floating card (expanding it, or a new video opened meanwhile):
                // YouTube's min -> max.
                playerSlide.snapTo(0f)
                floatProgress.animateTo(0f, tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - floatProgress.value), easing = FastOutSlowInEasing))
                return@LaunchedEffect
            }
            // Opening: slide up from the bottom (from where the mini-player is). A new video
            // "reveals from the bottom"; expanding the mini-player is YouTube's min -> max.
            val fromMini = pendingVideo == null && videoState.videoId.isNotBlank()
            if (!playerOnTop) playerSlide.snapTo(1f)
            playerOnTop = true
            playerSlide.animateTo(
                0f,
                if (fromMini) tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - playerSlide.value), easing = FastOutSlowInEasing)
                else tween(Motion.PLAYER_OPEN_MS, easing = AccelerateDecelerateEasing)
            )
        } else if (playerOnTop && canFloat) {
            // Minimizing into the floating card: the page shrinks there and stays on top. From
            // rest the whole 410 ms; after a pull-down only the part still to go, slowing down.
            val from = floatProgress.value
            floatProgress.animateTo(
                1f,
                tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, from), easing = if (from > 0.001f) DecelerateEasing else FastOutSlowInEasing)
            )
        } else if (playerOnTop) {
            // Minimizing to the mini-player bar: slide down, then go back under the tabs.
            val from = playerSlide.value
            playerSlide.animateTo(
                1f,
                tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, from), easing = if (from > 0.001f) DecelerateEasing else FastOutSlowInEasing)
            )
            playerOnTop = false
            playerSlide.snapTo(0f)
            floatProgress.snapTo(0f)
        }
    }

    // The floating card goes away (closed, a download or YouTube Music took over): down and out,
    // as in the YouTube app, then the page goes back under the tabs.
    LaunchedEffect(canFloat) {
        if (!canFloat && playerOnTop && !videoPage && floatProgress.value > 0f) {
            playerSlide.animateTo(1f, tween(Motion.PLAYER_DISMISS_MS, easing = Motion.EmphasizedDecelerate))
            playerOnTop = false
            playerSlide.snapTo(0f)
            floatProgress.snapTo(0f)
        }
        cardDrag.snapTo(Offset.Zero)
    }

    // Pull-down on the video page: the player follows the finger (shrinking towards the floating
    // card, or sliding down); released short of the threshold it goes back (the view model
    // minimizes when it is far enough).
    val minimizeDistance = webPull?.takeIf { it.source == PullSource.PLAYER && it.mode == "minimize" }?.distance
    LaunchedEffect(minimizeDistance) {
        if (minimizeDistance != null) {
            if (!videoPage) return@LaunchedEffect
            val px = minimizeDistance * density.density
            if (canFloat) {
                // The video's top follows the finger down to where the card sits.
                val range = FloatingPlayer.cardRect(playerWidthPx.toFloat(), playerHeightPx.toFloat(), density, tabsCover?.covered != true).top
                floatProgress.snapTo((px / range.coerceAtLeast(1f)).coerceIn(0f, 0.95f))
            } else {
                playerSlide.snapTo((px / playerHeightPx).coerceIn(0f, 0.9f))
            }
        } else if (videoPage && (playerSlide.value > 0f || floatProgress.value > 0f)) {
            // Let go short of the threshold: back up, in the time the way back takes, slowing down.
            if (floatProgress.value > 0f) {
                floatProgress.animateTo(0f, tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - floatProgress.value), easing = DecelerateEasing))
            }
            if (playerSlide.value > 0f) {
                playerSlide.animateTo(0f, tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - playerSlide.value), easing = DecelerateEasing))
            }
        }
    }

    // Swipe down on YouTube Music's song screen (BrowserController.musicSwipe, MusicSwipe): the
    // page follows the finger down behind the bottom tabs (they stay in place) and, let go far or
    // fast enough, glides on from the finger's speed and minimizes as YouTube Music's ⌄ does.
    // Going down to the mini-player bar, the tabs (the music home with its mini-player) are under
    // the page all the way. Going back to a YouTube Music page instead, nothing is under it: the
    // page goes down out of sight, YouTube Music shows that page with its player bar (its own
    // collapse cut short, or the song screen would go down a second time), and the page fades
    // back in, as the app's pages do; meanwhile black (YouTube Music's own colour) is under it.
    // Only the start and the end recompose; the moves are read while drawing.
    val musicSwipeTo by remember {
        browser.musicSwipe.map { if (it == null) MUSIC_SWIPE_NONE else if (it.toPage) MUSIC_SWIPE_TO_PAGE else MUSIC_SWIPE_TO_BAR }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(MUSIC_SWIPE_NONE)
    val musicToBar = musicSwipeTo == MUSIC_SWIPE_TO_BAR
    // 0 = in place, 1 = down behind the tabs; and the page coming back after going back to a page.
    val musicSlide = remember { Animatable(0f) }
    val musicFade = remember { Animatable(1f) }
    // The bottom tabs under YouTube Music's page: the page goes down behind them.
    var musicNavPx by remember { mutableIntStateOf(0) }
    // Let go short on the way to the bar (the song screen stays): the tabs under the page leave at
    // once and the page stays on top until they have; faded out over it, the music home blinked.
    var musicSnapBack by remember { mutableStateOf(false) }
    // Back while the screen moves (the finger on it, or gliding down after it let go) is held: the
    // swipe does what Back does there (MusicMinimize), and both would go back two pages.
    var musicBackHeld by remember { mutableStateOf(false) }
    // The effect below lives as long as the screen; Display size can change meanwhile (MainActivity
    // handles density changes itself), and an old density would move the page off the finger.
    val currentDensity by rememberUpdatedState(density)
    val musicSheet: GraphicsLayerScope.() -> Unit = remember {
        {
            val s = musicSlide.value
            translationY = s * (playerHeightPx - musicNavPx).coerceAtLeast(1)
            alpha = (1f - Motion.PLAYER_SLIDE_FADE * s) * musicFade.value
        }
    }
    val songScreenShown by rememberUpdatedState(
        playerExpanded || (currentTab == AppTab.MUSIC && musicPageShown && browserState.url.startsWith(MUSIC_HOME_URL))
    )
    val musicPageUrl by rememberUpdatedState(browserState.url)
    LaunchedEffect(browser) {
        var toBar = false
        browser.musicSwipe.collectLatest { swipe ->
            if (swipe == null) {
                musicBackHeld = false
                // Down to the bar, the page is put back once it is under the tabs (below): here
                // it might still be on top for a frame, and the song screen would blink.
                if (!toBar) musicSlide.snapTo(0f)
                musicFade.snapTo(1f)
                return@collectLatest
            }
            musicBackHeld = true
            toBar = !swipe.toPage
            val travel = (playerHeightPx - musicNavPx).coerceAtLeast(1).toFloat()
            if (!swipe.released) {
                musicSlide.snapTo((swipe.distanceDp * currentDensity.density / travel).coerceIn(0f, 0.9f))
                return@collectLatest
            }
            try {
                if (!swipe.commit) {
                    // Let go short: back up in the time the way back takes, slowing down.
                    musicSlide.animateTo(0f, tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - musicSlide.value), easing = DecelerateEasing))
                    return@collectLatest
                }
                val from = musicSlide.value
                val glide = PullDownRule.glide(
                    (1f - from) * travel,
                    swipe.velocityDpPerMs * currentDensity.density,
                    remainingMs(Motion.PLAYER_MIN_MAX_MS, from)
                )
                musicSlide.animateTo(1f, tween(glide.ms, easing = Easing { glide.at(it) }))
                // A tab tapped, the ⌄, or a tap on the page while it glided may have moved things
                // already: then nothing more is done (MusicSwipe.stillWanted).
                if (swipe.toPage) {
                    musicFade.snapTo(0f)
                    musicSlide.snapTo(0f)
                    val before = musicPageUrl
                    val minimized = browser.finishMusicSwipe(swipe, songScreenShown)
                    musicBackHeld = false
                    if (minimized) {
                        withTimeoutOrNull(MusicSwipe.BACK_WAIT_MS) { snapshotFlow { musicPageUrl }.first { it != before } }
                    }
                    // Whatever shows now (the page gone back to, or what something else opened)
                    // fades in where the song screen went out.
                    delay(MusicSwipe.BACK_SETTLE_MS)
                    musicFade.animateTo(1f, tween(Motion.PAGE_MS, easing = DecelerateEasing))
                } else if (browser.finishMusicSwipe(swipe, songScreenShown)) {
                    musicBackHeld = false
                    // Under the tabs now: the music home (or the tab the player was opened over)
                    // takes over before the page leaves the top, so nothing blinks.
                    withTimeoutOrNull(MusicSwipe.BACK_WAIT_MS) { snapshotFlow { songScreenShown }.first { !it } }
                } else if (songScreenShown) {
                    // YouTube Music's page stays in the Music tab (a tap on it opened another of its
                    // pages meanwhile, say): back up, as after a short drag.
                    musicBackHeld = false
                    musicSlide.animateTo(0f, tween(Motion.PLAYER_MIN_MAX_MS, easing = DecelerateEasing))
                }
            } finally {
                musicBackHeld = false
                if (!swipe.toPage && songScreenShown) musicSnapBack = true
                browser.musicSwipeDone(swipe)
            }
        }
    }
    // After going down to the mini-player bar: the page is under the tabs now (not drawn), so it
    // is put back in place for the next time it shows.
    LaunchedEffect(musicToBar) {
        if (!musicToBar && musicSlide.value != 0f) {
            withFrameNanos { }
            musicSlide.snapTo(0f)
        }
    }

    // On a video page the status bar sits on black, as in the YouTube app, so its icons must be
    // light also in the light theme. The Shorts tab is black from top to bottom (both bars).
    val darkTheme = isAppInDarkTheme(preferences.themeMode)
    val shortsBlack = shortsOverPlayer && !showSettings
    LaunchedEffect(playerOnTop, videoPage, darkTheme, shortsBlack) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.isAppearanceLightStatusBars = !darkTheme && !(playerOnTop && videoPage) && !shortsBlack
        insets.isAppearanceLightNavigationBars = !darkTheme && !shortsBlack
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isInPipMode) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
        ) {
            // Music tab: the YouTube Music page itself, with the app's bottom navigation under it
            // (otherwise the tab shows the app's music home).
            val musicMode = currentTab == AppTab.MUSIC && !playerExpanded && musicPageShown &&
                browserState.url.startsWith(MUSIC_HOME_URL)
            // Kept until a song swiped down to the mini-player bar is under the tabs: the player
            // controls would show over them for a frame.
            val tabsUnderPage = musicMode || (playerExpanded && !videoPage) || musicToBar
            val musicPlaying = musicMode && videoState.videoId.isNotBlank() && videoState.isMusicPage
            // The Lyrics sheet shows over YouTube Music's page while a song plays there, or over the
            // player for downloads; anywhere else (another tab, PiP, the player minimized) it closes.
            val lyricsCanOpen = LyricsAvailability.canOpen(videoState, playbackSource, preferences)
            val lyricsOnWeb = lyricsOpen && musicPlaying && !isInPipMode
            val lyricsOnOffline = lyricsOpen && offlineActive && offlineExpanded && !isInPipMode
            LaunchedEffect(lyricsOpen, lyricsOnWeb, lyricsOnOffline) {
                if (lyricsOpen && !lyricsOnWeb && !lyricsOnOffline) viewModel.closeLyrics()
            }
            val toggleLyrics = { if (lyricsOpen) viewModel.closeLyrics() else viewModel.openLyrics() }

            // The tabs: hidden behind an open video (kept until the player has slid over them,
            // and while it is pulled down) and in the Music tab, where YouTube Music's page shows.
            // Under YouTube Music's song screen while a swipe takes it down to the mini-player bar.
            val showTabs = !isInPipMode && (musicToBar ||
                (!musicMode && (!playerExpanded || (videoPage && (!playerOnTop || slideShowing)))))
            // The page is drawn above the tabs while a video is open, and while a song is swiped down.
            val pageOnTop = playerOnTop || musicToBar || musicSnapBack
            val tabsVisibility = remember { MutableTransitionState(showTabs) }
            tabsVisibility.targetState = showTabs
            val tabsGone = tabsVisibility.isIdle && !tabsVisibility.currentState
            LaunchedEffect(musicSnapBack, musicToBar, tabsGone) {
                if (musicSnapBack && !musicToBar) {
                    if (!tabsGone) delay(MusicSwipe.BACK_WAIT_MS)
                    musicSnapBack = false
                }
            }
            // What each tab's own screen saved (how far its lists were scrolled). Kept here, outside
            // the tabs, which leave the composition behind an open video: as in the YouTube app,
            // a list is where it was after another tab, a video or a page.
            val screenStates = rememberSaveableStateHolder()
            // Fully under the opaque tabs (not while they fade), the player page is not drawn: a
            // song or video playing there was redrawn ~25 times a second for nobody (~35% of a
            // core on the emulator). It keeps playing; only the painting stops.
            // The Shorts tab hides it too (a floating card waits there, unseen).
            val playerCovered = tabsVisibility.isIdle && tabsVisibility.currentState && (!pageOnTop || shortsOverPlayer) && !isInPipMode
            // ...and its page script then skips tidying the page (shield.js pageSeen).
            LaunchedEffect(playerCovered) { viewModel.setPlayerPageCovered(playerCovered) }

            BrowserScreen(
                controller = browser,
                browserState = browserState,
                preferences = preferences,
                isInPipMode = isInPipMode,
                backEnabled = playerExpanded || musicMode,
                actionsEnabled = videoState.videoId.isNotBlank(),
                pendingVideo = if (videoPage) pendingVideo else null,
                onPageAreaHeight = { playerPageAreaPx = it },
                pull = webPull?.takeIf { it.source == PullSource.PLAYER },
                refreshing = webRefreshing == PullSource.PLAYER,
                modifier = Modifier
                    .zIndex(if (pageOnTop && !isInPipMode && !shortsOverPlayer) 2f else 0f)
                    .onSizeChanged {
                        playerHeightPx = it.height.coerceAtLeast(1)
                        playerWidthPx = it.width.coerceAtLeast(1)
                    }
                    .then(if (musicSwipeTo == MUSIC_SWIPE_TO_PAGE) Modifier.background(Color.Black) else Modifier)
                    .graphicsLayer {
                        // In picture-in-picture the page fills the window as it is.
                        val p = if (isInPipMode) 0f else floatProgress.value
                        if (isInPipMode) {
                            scaleX = 1f
                            scaleY = 1f
                            translationX = 0f
                            translationY = 0f
                            clip = false
                            alpha = 1f
                            return@graphicsLayer
                        }
                        // Shrinking into the floating card: scale the page from its top left corner
                        // so its video area lands on the card, and crop it to the video.
                        if (p > 0f) {
                            val card = FloatingPlayer.cardRect(size.width, size.height, this, tabsCover?.covered != true)
                            // The video's place on the page: the top 16:9 upright, the middle of
                            // the page area's height sideways (the page area is read live, so a
                            // rotation while minimized lands right).
                            val video = FloatingPlayer.videoRect(size.width, playerPageAreaPx.toFloat(), FloatingPlayer.PAGE_TOP.toPx())
                            val cardScale = card.width / video.width
                            val s = 1f + (cardScale - 1f) * p
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = s
                            scaleY = s
                            translationX = (card.left - video.left * cardScale) * p + cardDrag.value.x
                            translationY = (card.top - video.top * cardScale) * p + playerSlide.value * playerHeightPx +
                                cardDrag.value.y
                            shape = FloatingClipShape(p, video, FloatingPlayer.CORNER.toPx(), s)
                            clip = true
                        } else {
                            scaleX = 1f
                            scaleY = 1f
                            translationX = 0f
                            translationY = playerSlide.value * playerHeightPx
                            // A song swiped down goes behind the bottom tabs, not below them.
                            clip = musicSlide.value > 0f
                        }
                        // As in the YouTube app, the page fades as it goes down to the mini-player
                        // (and the floating card as it is swiped away).
                        alpha = if (playerCovered) 0f else (1f - Motion.PLAYER_SLIDE_FADE * playerSlide.value) *
                            (if (p > 0f) cardDragAlpha(size.width * FloatingPlayer.WIDTH_FRACTION) else 1f)
                    },
                bottomBar = if (tabsUnderPage) {
                    {
                        Column {
                            // Above the tabs: goes down with YouTube Music's page when it is swiped down.
                            Column(modifier = Modifier.graphicsLayer(musicSheet)) {
                                if (musicPlaying) {
                                    NowPlayingDownloadStrip(
                                        title = videoState.title,
                                        onDownload = viewModel::downloadCurrent,
                                        sleepLabel = sleepLabel,
                                        onSleep = viewModel::openSleepSheet,
                                        onLyrics = if (lyricsCanOpen) toggleLyrics else null,
                                        lyricsOpen = lyricsOnWeb
                                    )
                                }
                                // A download playing (or paused) keeps its mini-player in the Music tab.
                                if (offlineActive && videoState.videoId.isNotBlank() && videoState.videoId != miniPlayerDismissedFor) {
                                    MiniPlayer(
                                        video = videoState,
                                        onExpand = viewModel::expandOffline,
                                        onTogglePlay = { PlaybackCommands.send(PlaybackCommand.TOGGLE) },
                                        onNext = { PlaybackCommands.send(PlaybackCommand.NEXT) },
                                        onClose = {
                                            PlaybackCommands.send(PlaybackCommand.PAUSE)
                                            viewModel.dismissMiniPlayer()
                                        },
                                        sleepLabel = sleepLabel,
                                        onSleepClick = viewModel::openSleepSheet
                                    )
                                }
                            }
                            Box(modifier = Modifier.onSizeChanged { musicNavPx = it.height }) {
                                AppNavigationBar(
                                    currentTab = currentTab,
                                    onSelectTab = viewModel::selectTab,
                                    updateDot = updateState.showCard,
                                    showShorts = !preferences.hideShorts,
                                    tabsReady = tabsReady
                                )
                            }
                        }
                    }
                } else null,
                onBack = {
                    if (musicBackHeld) {
                        // A swipe is taking the song screen down: it does what Back does.
                        android.util.Log.i("StreamShield", "Music swipe: Back held while the screen moves")
                    } else if (musicMode) {
                        // YouTube Music's Up next / Lyrics / Related panel pulled up goes down first.
                        // Then: stay inside YouTube Music; leaving it goes back to the music home.
                        browser.backOnMusicPage {
                            if (browser.previousUrlInSession()?.startsWith(MUSIC_HOME_URL) == true) browser.goBack()
                            else viewModel.showMusicHome()
                        }
                    } else {
                        viewModel.collapsePlayer()
                    }
                },
                onMinimize = viewModel::collapsePlayer,
                onOpenActions = viewModel::openActionsSheet,
                onOpenSpeedSheet = viewModel::openSpeedSheet,
                onDownload = viewModel::downloadCurrent,
                queueCount = playQueue.size,
                onOpenQueue = viewModel::openQueueSheet,
                sheet = musicSheet,
                // Only while the page is open full size: minimized, the floating card would show
                // a shrunken copy of the message (and Back belongs to the tabs).
                notice = botCheck?.takeIf { playerExpanded || musicMode }?.let {
                    {
                        com.example.ui.components.BotCheckMessage(
                            onRetry = { viewModel.retryBotCheck()?.let(browser::load) },
                            onClose = viewModel::dismissBotCheck
                        )
                    }
                } ?: loadFailure?.let { failed ->
                    {
                        val online by viewModel.networkOnline.collectAsStateWithLifecycle()
                        com.example.ui.components.NoConnectionMessage(
                            failedUrl = failed.url,
                            online = online,
                            timedTries = failed.timedTries,
                            loadsWhenOnline = failed.loadsWhenOnline,
                            onRetry = browser::retryFailedLoad
                        )
                    }
                } ?: openNotice?.let { waiting ->
                    {
                        val online by viewModel.networkOnline.collectAsStateWithLifecycle()
                        com.example.ui.components.NoConnectionMessage(
                            failedUrl = waiting.open.url,
                            online = online,
                            timedTries = false,
                            loadsWhenOnline = waiting.loadsWhenOnline,
                            onRetry = browser::retryOpenNotice
                        )
                    }
                },
                lyricsSheet = {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = lyricsOnWeb,
                        enter = androidx.compose.animation.slideInVertically(tween(Motion.PLAYER_MIN_MAX_MS, easing = DecelerateEasing)) { it },
                        exit = androidx.compose.animation.slideOutVertically(tween(220)) { it }
                    ) {
                        LyricsSheetHost(
                            viewModel = viewModel,
                            isPlaying = videoState.isPlaying,
                            onSeek = browser::seekToMs,
                            positionMs = null
                        )
                    }
                },
                askSheet = {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = askShown,
                        enter = androidx.compose.animation.slideInVertically(tween(Motion.PLAYER_MIN_MAX_MS.toInt(), easing = DecelerateEasing)) { it },
                        exit = androidx.compose.animation.slideOutVertically(tween(220)) { it }
                    ) {
                        com.example.ui.components.AskSheet(
                            state = ask,
                            onClose = viewModel::closeAsk,
                            onFixed = viewModel::askFixed,
                            onQuestion = viewModel::askQuestion,
                            onSeek = viewModel::askSeek,
                            onOpenSettings = {
                                viewModel.closeAsk()
                                viewModel.openSettings(SettingsPage.ASK)
                            }
                        )
                    }
                }
            )

            // Back on a video page (Android 14+ shows it as you swipe): the player follows the
            // gesture down, then minimizes. Registered after the player's own handler, so it wins.
            // Not while Ask is open: Back closes its sheet first, as in the YouTube app (and the
            // bot check's message).
            PredictiveBackHandler(enabled = videoPage && !isInPipMode && !askShown && botCheck == null) { progress ->
                val toCard = canFloat
                val track = if (toCard) floatProgress else playerSlide
                try {
                    progress.collect { event -> track.snapTo(event.progress * 0.3f) }
                    viewModel.collapsePlayer()
                } catch (e: CancellationException) {
                    scope.launch {
                        track.animateTo(0f, tween(remainingMs(Motion.PLAYER_MIN_MAX_MS, 1f - track.value), easing = DecelerateEasing))
                    }
                    throw e
                }
            }

            // The floating card's own controls, once it has settled in its corner.
            val floatSettled by remember { derivedStateOf { floatProgress.value >= 0.999f && playerSlide.value < 0.001f } }
            if (floating && floatSettled && !isInPipMode && !shortsOverPlayer) {
                val card = FloatingPlayer.cardRect(playerWidthPx.toFloat(), playerHeightPx.toFloat(), density, tabsCover?.covered != true)
                val closeCard = {
                    PlaybackCommands.send(PlaybackCommand.PAUSE)
                    viewModel.dismissMiniPlayer()
                }
                FloatingPlayerControls(
                    rect = card,
                    video = videoState,
                    onExpand = viewModel::expandPlayer,
                    onTogglePlay = { PlaybackCommands.send(PlaybackCommand.TOGGLE) },
                    onClose = closeCard,
                    modifier = Modifier.zIndex(2.5f).graphicsLayer { alpha = cardDragAlpha(card.width) },
                    dragOffset = cardDrag.value,
                    onDrag = { delta -> scope.launch { cardDrag.snapTo(cardDrag.value + delta) } },
                    onDragEnd = {
                        scope.launch {
                            if (FloatingPlayer.swipedAway(cardDrag.value, card)) {
                                // Away in the direction it was swiped, then closed.
                                val d = cardDrag.value
                                val far = if (d.y > kotlin.math.abs(d.x)) Offset(d.x, card.height * 3f)
                                else Offset(if (d.x > 0) card.width * 2f else -card.width * 2f, d.y)
                                cardDrag.animateTo(far, tween(200, easing = DecelerateEasing))
                                closeCard()
                            } else {
                                cardDrag.animateTo(Offset.Zero, tween(250, easing = DecelerateEasing))
                            }
                        }
                    }
                )
            }

            AnimatedVisibility(
                visibleState = tabsVisibility,
                // Under a song swiped down: there at once (the page still covers them, and their
                // bar is the page's own bar again).
                enter = if (musicToBar) EnterTransition.None else fadeIn(tween(120)),
                exit = if (musicToBar || musicSnapBack) ExitTransition.None else fadeOut(tween(150)),
                modifier = Modifier.zIndex(1f)
            ) {
                // The bar, unless the video floats in its card instead.
                val showMini = videoState.videoId.isNotBlank() && videoState.videoId != miniPlayerDismissedFor &&
                    !(offlineActive && offlineExpanded) && !floating && !shortsOverPlayer
                TabsScaffold(
                    currentTab = currentTab,
                    onSelectTab = viewModel::selectTab,
                    updateDot = updateState.showCard,
                    showShorts = !preferences.hideShorts,
                    tabsReady = tabsReady,
                    dark = shortsOverPlayer,
                    miniPlayer = if (showMini) {
                        {
                            MiniPlayer(
                                video = videoState,
                                onExpand = {
                                    when {
                                        offlineActive -> viewModel.expandOffline()
                                        videoState.isMusicPage -> viewModel.showMusicPage()
                                        else -> viewModel.expandPlayer()
                                    }
                                },
                                onTogglePlay = { PlaybackCommands.send(PlaybackCommand.TOGGLE) },
                                onNext = { PlaybackCommands.send(PlaybackCommand.NEXT) },
                                onClose = {
                                    PlaybackCommands.send(PlaybackCommand.PAUSE)
                                    viewModel.dismissMiniPlayer()
                                },
                                sleepLabel = sleepLabel,
                                onSleepClick = viewModel::openSleepSheet
                            )
                        }
                    } else null
                ) { innerModifier ->
                    val screen = when {
                        browseTab == currentTab -> TabScreen.Browse(currentTab)
                        currentTab == AppTab.LIBRARY && libraryRoute == LibraryRoute.Downloads -> TabScreen.Downloads
                        currentTab == AppTab.LIBRARY -> TabScreen.Tab(AppTab.LIBRARY, libraryRoute)
                        else -> TabScreen.Tab(currentTab, null)
                    }
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            val into = targetState
                            val from = initialState
                            val sameTab = into.tab == from.tab
                            // The YouTube app's page transitions: 150 ms, decelerating, a fade with a 5% zoom.
                            val page = tween<Float>(Motion.PAGE_MS, easing = DecelerateEasing)
                            when {
                                // Deeper page (browse page, Library sub-screen): comes in from slightly
                                // larger; the page below fades out shrinking slightly.
                                sameTab && into.depth > from.depth || into is TabScreen.Browse && from !is TabScreen.Browse ->
                                    (fadeIn(page) + scaleIn(page, initialScale = 1f + Motion.PAGE_ZOOM)) togetherWith
                                        (fadeOut(page) + scaleOut(page, targetScale = 1f - Motion.PAGE_ZOOM))
                                // Back out of it: the page below grows back; this one fades out growing, on top.
                                sameTab && into.depth < from.depth || from is TabScreen.Browse && into !is TabScreen.Browse ->
                                    ((fadeIn(page) + scaleIn(page, initialScale = 1f - Motion.PAGE_ZOOM)) togetherWith
                                        (fadeOut(page) + scaleOut(page, targetScale = 1f + Motion.PAGE_ZOOM)))
                                        .apply { targetContentZIndex = -1f }
                                // Another tab: a quick cross-fade.
                                else -> fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                            }
                        },
                        label = "tabContent",
                        modifier = innerModifier
                    ) { shown ->
                        val inFront = transition.targetState == EnterExitState.Visible
                        // Taps on this tab while it is shown: its lists go back to the top.
                        val reselects = remember(shown.tab) { viewModel.tabReselects.filter { it == shown.tab }.map { } }
                        val content: @Composable () -> Unit = {
                            when (shown) {
                                is TabScreen.Browse -> BrowsePageScreen(
                                    controller = browsePage,
                                    state = browsePageState,
                                    onClose = viewModel::closeBrowse,
                                    modifier = Modifier.fillMaxSize(),
                                    backEnabled = inFront && showTabs && !playerExpanded,
                                    pull = webPull?.takeIf { it.source == PullSource.BROWSE },
                                    refreshing = webRefreshing == PullSource.BROWSE
                                )
                                TabScreen.Downloads -> LocalRefresh(modifier = Modifier.fillMaxSize()) {
                                    DownloadsScreen(
                                        items = offlineItems,
                                        smartSizeMb = preferences.smartSizeMb,
                                        smartSummary = preferences.smartSummary,
                                        lastSmartRefreshAt = preferences.lastSmartRefreshAt,
                                        onBack = { viewModel.openLibraryRoute(LibraryRoute.Root) },
                                        onPlay = viewModel::playDownload,
                                        onDelete = viewModel::deleteDownload,
                                        onRetry = viewModel::retryDownload,
                                        onRefreshSmart = viewModel::refreshSmartNow,
                                        // The gear opens the page with the download settings.
                                        onOpenSettings = { viewModel.openSettings(SettingsPage.MUSIC_DOWNLOADS) },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                is TabScreen.Tab -> when (shown.tab) {
                                    AppTab.HOME -> PullToRefreshContainer(
                                        refreshing = homeRefreshing,
                                        onRefresh = viewModel::refreshHome,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        HomeScreen(
                                            forYou = remember(forYouState.items, contentFilter) { contentFilter.forYou(forYouState.items) },
                                            forYouRefreshing = forYouState.refreshing,
                                            forYouNote = forYouState.note,
                                            forYouGeneration = forYouState.generation,
                                            forYouExtending = forYouState.extending,
                                            forYouEnd = forYouState.endReached,
                                            feed = feed,
                                            feedRefreshing = feedRefresh.running,
                                            hasSubscriptions = subscriptions.isNotEmpty(),
                                            subscribedChannels = remember(subscriptions) { subscriptions.map { it.channelId }.toSet() },
                                            // New to you needs every channel watched; only the Watched chip's
                                            // cards are filtered (the You tab's history is not).
                                            history = history,
                                            watched = remember(history, contentFilter) { contentFilter.watched(history) },
                                            recentSearches = recentSearches,
                                            chips = homeChips,
                                            selectedChip = homeChip,
                                            chipFeed = remember(chipFeed, contentFilter) {
                                                if (contentFilter.isEmpty) chipFeed else chipFeed.copy(videos = contentFilter.chipVideos(chipFeed.videos))
                                            },
                                            onSelectChip = viewModel::selectHomeChip,
                                            onExplore = viewModel::openExplore,
                                            onHomeShown = viewModel::onHomeShown,
                                            onSearch = viewModel::search,
                                            searchSuggestions = searchSuggestions.takeIf { !it.music }?.items.orEmpty(),
                                            onSearchQuery = { q -> viewModel.onSearchQuery(q, music = false) },
                                            onDeleteSearch = viewModel::deleteSearch,
                                            onOpenVideo = viewModel::openVideo,
                                            onOpenChannel = { id -> viewModel.openBrowse("$HOME_URL/channel/$id") },
                                            onOpenSubscriptions = { viewModel.selectTab(AppTab.SUBSCRIPTIONS) },
                                            onDownload = viewModel::requestDownload,
                                            onNotInterested = viewModel::forYouNotInterested,
                                            onHideChannel = viewModel::forYouHideChannel,
                                            onForYouOpened = viewModel::forYouOpened,
                                            onForYouSeen = viewModel::forYouSeen,
                                            onLoadMore = viewModel::forYouLoadMore,
                                            continueOffer = continueOffer,
                                            onOpenContinue = viewModel::openContinueOffer,
                                            onDismissContinue = viewModel::dismissContinueOffer,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    AppTab.MUSIC -> {
                                        // Collected here, only while the tab shows (each change at the top would recompose the app).
                                        val recapCard by viewModel.recap.card.collectAsStateWithLifecycle()
                                        val recapScreen by viewModel.recap.screen.collectAsStateWithLifecycle()
                                        PullToRefreshContainer(
                                            // On Explore, pulling down reloads the page shown; on the Recap, reads it again.
                                            refreshing = if (recapScreen != null || viewModel.musicList.value != null) {
                                                false
                                            } else {
                                                musicBrowse.lastOrNull()?.let { it.loading && it.page != null } ?: musicRefreshing
                                            },
                                            onRefresh = {
                                                val top = musicBrowse.lastOrNull()
                                                when {
                                                    viewModel.musicList.value != null -> Unit
                                                    recapScreen != null -> viewModel.recap.reload()
                                                    top != null -> viewModel.loadMusicBrowse(top.key, force = true)
                                                    else -> viewModel.refreshMusicHome()
                                                }
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            // Collected here, only while the tab shows (its search screen).
                                            val recentMusicSearches by viewModel.recentMusicSearches.collectAsStateWithLifecycle()
                                            // Liked songs and the menus' Add / Remove from liked songs.
                                            val likedSongs by viewModel.likedSongs.collectAsStateWithLifecycle()
                                            val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
                                            // The app's YouTube Music playlists, and one of them (or Liked songs) open.
                                            val musicPlaylists by viewModel.musicPlaylists.collectAsStateWithLifecycle()
                                            val musicList by viewModel.musicList.collectAsStateWithLifecycle()
                                            val songActions = remember {
                                                SongMenuActions(
                                                    playNext = { song -> viewModel.musicPlayNext(listOf(song.videoId)) },
                                                    addToQueue = { song -> viewModel.musicAddToQueue(listOf(song.videoId)) },
                                                    saveTo = viewModel::onMusicSave
                                                )
                                            }
                                            MusicScreen(
                                                // Speed dial, radios and forgotten favorites, as Home's Watched chip.
                                                history = remember(history, contentFilter) { contentFilter.watched(history) },
                                                forYou = remember(musicForYouState.items, contentFilter) { contentFilter.songs(musicForYouState.items) },
                                                forYouRefreshing = musicForYouState.refreshing,
                                                forYouNote = musicForYouState.note,
                                                forYouGeneration = musicForYouState.generation,
                                                ytm = ytmHome,
                                                onSearch = viewModel::searchMusic,
                                                searchSuggestions = searchSuggestions.takeIf { it.music }?.items.orEmpty(),
                                                onSearchQuery = { q -> viewModel.onSearchQuery(q, music = true) },
                                                recentSearches = recentMusicSearches,
                                                onRemoveSearch = viewModel::deleteMusicSearch,
                                                onOpenExplore = viewModel::openMusicExplore,
                                                browse = musicBrowse,
                                                onBrowseBack = viewModel::musicBrowseBack,
                                                onOpenButton = viewModel::openMusicButton,
                                                onOpenMore = viewModel::openMusicMore,
                                                onRetryBrowse = { key -> viewModel.loadMusicBrowse(key, force = true) },
                                                onPlaySong = viewModel::playSong,
                                                onPlayRadio = viewModel::playRadio,
                                                onOpenArtist = viewModel::openMusicArtist,
                                                onOpenYtmItem = viewModel::openYtmItem,
                                                onSelectChip = viewModel::selectYtmChip,
                                                onLoadMoreYtm = viewModel::loadMoreYtm,
                                                onDownload = viewModel::requestDownload,
                                                onNotInterested = viewModel::musicNotInterested,
                                                likedSongs = likedSongs,
                                                likedIds = likedIds,
                                                onToggleLike = viewModel::toggleLikedSong,
                                                onSeen = viewModel::musicSeen,
                                                forYouEnd = musicForYouState.endReached,
                                                onLoadMoreForYou = viewModel::musicLoadMore,
                                                recapCard = recapCard,
                                                recapScreen = recapScreen,
                                                recapActions = recapActions,
                                                musicPlaylists = musicPlaylists,
                                                onOpenPlaylist = viewModel::openMusicPlaylist,
                                                onCreatePlaylist = viewModel::createMusicPlaylist,
                                                onOpenLikedSongs = viewModel::openLikedSongs,
                                                songActions = songActions,
                                                listOverlay = musicList?.let { route -> { MusicListOverlay(viewModel, route, playlists, likedIds) } },
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                    AppTab.SUBSCRIPTIONS -> PullToRefreshContainer(
                                        refreshing = feedRefresh.running,
                                        onRefresh = viewModel::refreshFeeds,
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        // Collected here, only while the tab shows (its chips and progress bars).
                                        val feedWatch by viewModel.feedWatch.collectAsStateWithLifecycle()
                                        SubscriptionsScreen(
                                            subscriptions = subscriptions,
                                            starred = preferences.starredChannels,
                                            feed = feed,
                                            refreshState = feedRefresh,
                                            onRefresh = viewModel::refreshFeeds,
                                            onImport = { importLauncher.launch(arrayOf("*/*")) },
                                            onOpenChannel = { id -> viewModel.openBrowse("$HOME_URL/channel/$id") },
                                            onUnsubscribe = viewModel::unsubscribe,
                                            onToggleStar = viewModel::toggleStar,
                                            onOpenVideo = { id -> viewModel.openVideo(id) },
                                            onDownload = viewModel::requestDownload,
                                            hideShorts = preferences.hideShorts,
                                            watch = feedWatch,
                                            alertsOn = preferences.uploadAlertsEnabled,
                                            onDismissGone = viewModel::dismissGoneNotice,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    AppTab.SHORTS -> ShortsScreen(
                                        controller = shortsPage,
                                        onBack = { viewModel.navigateBackInTabs() },
                                        modifier = Modifier.fillMaxSize(),
                                        backEnabled = inFront && showTabs && !playerExpanded
                                    )
                                    AppTab.LIBRARY -> LocalRefresh(modifier = Modifier.fillMaxSize()) {
                                        // Collected here only: Liked's count reads tables playback writes.
                                        val youPlaylists by viewModel.youTabPlaylists.collectAsStateWithLifecycle()
                                        LibraryScreen(
                                            route = shown.route ?: LibraryRoute.Root,
                                            history = history,
                                            playlists = youPlaylists,
                                            continueWatching = continueWatching,
                                            historyPaused = preferences.historyPaused,
                                            playlistItems = viewModel.playlistItemsFlow,
                                            onNavigate = viewModel::openLibraryRoute,
                                            onOpenVideo = viewModel::openVideo,
                                            onDeleteHistoryEntry = viewModel::deleteHistoryEntry,
                                            onClearHistory = viewModel::clearWatchHistory,
                                            onToggleHistoryPaused = viewModel::toggleHistoryPaused,
                                            onClearSearches = viewModel::clearSearchHistory,
                                            onCreatePlaylist = viewModel::createPlaylist,
                                            onRenamePlaylist = viewModel::renamePlaylist,
                                            onDeletePlaylist = viewModel::deletePlaylist,
                                            onRemoveFromPlaylist = viewModel::removeFromPlaylist,
                                            onMovePlaylistItem = viewModel::movePlaylistItem,
                                            onOpenSettings = { viewModel.openSettings() },
                                            downloadsSummary = downloadsSummary(offlineItems),
                                            onDownload = viewModel::requestDownload,
                                            update = updateState,
                                            onUpdate = viewModel::startUpdate,
                                            onUpdateLater = viewModel::updateLater,
                                            onUpdateInBrowser = viewModel::updateInBrowser,
                                            onDismissNotice = viewModel::dismissReleaseNotice,
                                            crash = crashState.notice,
                                            onDismissCrash = viewModel::dismissCrashNotice,
                                            continueOffer = continueOffer,
                                            onOpenContinue = viewModel::openContinueOffer,
                                            onDismissContinue = viewModel::dismissContinueOffer,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                        CompositionLocalProvider(LocalTabReselects provides reselects) {
                            // A tab's own screen keeps its place; deeper pages start afresh each time.
                            if (shown.depth == 0) screenStates.SaveableStateProvider(shown.toString(), content)
                            else content()
                        }
                    }
                }
            }

            // Downloads play in their own player, over everything (also in picture-in-picture).
            if (offlineActive && (offlineExpanded || isInPipMode)) {
                // From the Liked list itself: currentActions keeps the last download's like for a
                // moment after the player moves on to the next one.
                val likedIds by viewModel.likedIds.collectAsStateWithLifecycle()
                OfflinePlayerScreen(
                    controller = offline,
                    video = videoState,
                    isInPipMode = isInPipMode,
                    onMinimize = viewModel::collapseOffline,
                    onEnterPip = onEnterPip,
                    modifier = Modifier.zIndex(3f),
                    sleepLabel = sleepLabel,
                    onOpenSleepTimer = viewModel::openSleepSheet,
                    liked = videoState.videoId in likedIds,
                    onToggleLike = viewModel::toggleLikeCurrent,
                    onLyrics = if (lyricsCanOpen) toggleLyrics else null,
                    lyricsOpen = lyricsOnOffline,
                    lyricsSheet = {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = lyricsOnOffline,
                            enter = androidx.compose.animation.slideInVertically(tween(Motion.PLAYER_MIN_MAX_MS, easing = DecelerateEasing)) { it },
                            exit = androidx.compose.animation.slideOutVertically(tween(220)) { it }
                        ) {
                            LyricsSheetHost(
                                viewModel = viewModel,
                                isPlaying = videoState.isPlaying,
                                onSeek = { ms -> offline.player.seekTo(ms) },
                                positionMs = { offline.player.currentPosition }
                            )
                        }
                    }
                )
            }

            // Settings slide over everything; the WebView stays alive (and playing) underneath.
            AnimatedVisibility(
                visible = showSettings && !isInPipMode,
                enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
                exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
                modifier = Modifier.zIndex(4f)
            ) {
                // Read here, only while Settings shows: read at the top, each blocked request or
                // diagnostics change redrew the whole app.
                val blockCounts by viewModel.blockCounts.collectAsStateWithLifecycle()
                val lastStart by viewModel.lastStart.collectAsStateWithLifecycle()
                val recentBlocked by viewModel.recentBlocked.collectAsStateWithLifecycle()
                val tapFixes by viewModel.tapFixes.collectAsStateWithLifecycle()
                val botCheckStats by viewModel.botCheckStats.collectAsStateWithLifecycle()
                val autoplayDiagnostics by viewModel.autoplayDiagnostics.collectAsStateWithLifecycle()
                val upNextStats by viewModel.upNextStats.collectAsStateWithLifecycle()
                val fallbackDiagnostics by viewModel.fallbackDiagnostics.collectAsStateWithLifecycle()
                val backgroundSongs by viewModel.backgroundSongsDiagnostics.collectAsStateWithLifecycle()
                val idleDiagnostics by viewModel.idleDiagnostics.collectAsStateWithLifecycle()
                val nativeVideoStats by com.example.nativeplayer.NativeVideoStats.stats.collectAsStateWithLifecycle()
                val askTrace by viewModel.askTrace.collectAsStateWithLifecycle()
                val sponsorDiagnostics by viewModel.sponsorDiagnostics.collectAsStateWithLifecycle()
                val geminiHasKey by viewModel.geminiHasKey.collectAsStateWithLifecycle()
                val geminiKeyStatus by viewModel.geminiKeyStatus.collectAsStateWithLifecycle()
                val hiddenChannels by viewModel.hiddenChannelCount.collectAsStateWithLifecycle()
                val recStats by viewModel.recStats.collectAsStateWithLifecycle()
                val syncState by viewModel.syncState.collectAsStateWithLifecycle()
                // Shown only under Settings' Import row (progress at most every 15 s).
                val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
                val importReading by viewModel.importReading.collectAsStateWithLifecycle()
                // Which "Video quality" choice applies now (Diagnostics' quality line).
                val networkKind by viewModel.networkKind.collectAsStateWithLifecycle()
                // The page Settings opens on (the Ask sheet's link, the Downloads gear).
                val settingsPage by viewModel.settingsPage.collectAsStateWithLifecycle()
                val context = LocalContext.current
                // Join and Add a computer both scan; the code itself says which it is. The activity
                // asks for the camera and opens the scanner (MainActivity.startSyncScan).
                val scanSyncCodeNow = androidx.compose.runtime.rememberUpdatedState(onScanSyncCode)
                val scanSyncCode = { scanSyncCodeNow.value() }
                // Cloudflare's pages and the guides (sync, Ask, backups) open in the phone's browser
                // (Cloudflare's sign-in does not work in a WebView).
                val openWebPage: (String) -> Unit = { url -> com.example.ui.Guides.openInBrowser(context, url) }
                val syncActions = remember(viewModel) {
                    SyncSettingsActions(
                        onStart = viewModel::startSync,
                        onJoin = scanSyncCode,
                        onOpenCloudflare = { openWebPage(CloudflareSetup.TOKEN_PAGE) },
                        onPasteKey = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                                ?.coerceToText(context)?.toString().orEmpty().trim()
                            // The key must not stay where other apps and the keyboard can read it.
                            if (CloudflareSetup.looksLikeKey(text) && Build.VERSION.SDK_INT >= 28) {
                                runCatching { clipboard?.clearPrimaryClip() }
                            }
                            viewModel.setUpSyncPostBox(text)
                        },
                        onOpenGuide = openWebPage,
                        onRetrySetup = viewModel::retrySyncPostBoxSetup,
                        onOpenWorkersPage = { openWebPage(CloudflareSetup.WORKERS_PAGE) },
                        onShowInvite = viewModel::showSyncInvite,
                        onHideInvite = viewModel::hideSyncInvite,
                        onAddComputer = scanSyncCode,
                        // For a refused or broken camera: the clipboard, read on the tap only.
                        onPasteCode = viewModel::pasteSyncCode,
                        onConfirmPaste = viewModel::confirmSyncPaste,
                        onCancelPaste = viewModel::cancelSyncPaste,
                        onCopyInvite = viewModel::copySyncInvite,
                        onSheetFocus = { focused -> viewModel.onSyncWindowFocus(SyncClipboard.Window.SHEET, focused) },
                        onLoadDevices = viewModel::loadSyncDevices,
                        onSyncNow = viewModel::syncNow,
                        onStop = viewModel::stopSync,
                        onSetServerUrl = viewModel::setSyncServerUrl,
                        onDismissCheckCode = viewModel::dismissSyncCheckCode,
                        onToggleContinueOffers = viewModel::toggleContinueOffers
                    )
                }
                LaunchedEffect(Unit) {
                    viewModel.loadRecStats()
                    viewModel.loadUploadAlertStatus()
                }
                val notificationsAllowed by viewModel.notificationsAllowed.collectAsStateWithLifecycle()
                val uploadAlertsBlockedDialog by viewModel.uploadAlertsBlockedDialog.collectAsStateWithLifecycle()
                val uploadAlertStatus by viewModel.uploadAlertStatus.collectAsStateWithLifecycle()
                val feedFallbackStatus by viewModel.feedFallbackStatus.collectAsStateWithLifecycle()
                val turnOnUploadAlertsNow = androidx.compose.runtime.rememberUpdatedState(onTurnOnUploadAlerts)
                val uploadAlerts = UploadAlertsUi(
                    notificationsAllowed = notificationsAllowed,
                    hasStarred = preferences.starredChannels.isNotEmpty(),
                    blockedDialog = uploadAlertsBlockedDialog,
                    status = uploadAlertStatus,
                    channels = subscriptions.size,
                    stale = subscriptions.count { it.stale && !it.isGone },
                    gone = subscriptions.count { it.isGone },
                    fallback = feedFallbackStatus
                )
                SettingsScreen(
                    // The step-by-step guides at the top of Sync, Ask and Backup & restore (Guides).
                    onOpenGuide = openWebPage,
                    uploadAlerts = uploadAlerts,
                    onToggleUploadAlerts = { on -> if (on) turnOnUploadAlertsNow.value() else viewModel.toggleUploadAlerts(false) },
                    onOpenNotificationSettings = {
                        viewModel.showUploadAlertsBlocked(false)
                        runCatching { context.startActivity(UploadNotifications.settingsIntent(context)) }
                    },
                    onDismissUploadAlertsDialog = { viewModel.showUploadAlertsBlocked(false) },
                    hiddenChannels = hiddenChannels,
                    recStats = recStats,
                    onShowHiddenChannels = viewModel::showHiddenChannelsAgain,
                    onUnblockChannel = viewModel::unblockChannel,
                    onAddWordFilter = viewModel::addWordFilter,
                    onRemoveWordFilter = viewModel::removeWordFilter,
                    onToggleSkipAiShorts = viewModel::toggleSkipAiShorts,
                    preferences = preferences,
                    blockCounts = blockCounts,
                    lastStart = lastStart,
                    pipStats = PipStats(videoState.pipBlockedPauses, videoState.pipSystemPauses, videoState.pipStalls),
                    lyricsLine = com.example.lyrics.LyricsService.lastLookupLine(),
                    musicAudioLine = com.example.diagnostics.MusicAudio.line(videoState.musicAudio),
                    qualityLine = VideoQuality.diagnosticsLine(
                        asked = videoState.qualityAsked,
                        low = videoState.qualityLow,
                        youtube = videoState.qualityNow,
                        width = videoState.videoWidth,
                        height = videoState.videoHeight,
                        kind = networkKind,
                        lowStalls = videoState.qualityLowStalls,
                        released = videoState.qualityReleased,
                        lastLow = videoState.lastLowQuality,
                        lastLowMs = videoState.lastLowMs
                    ),
                    onSetVideoQuality = viewModel::setVideoQuality,
                    tapFixes = tapFixes.count to tapFixes.lastTop,
                    botChecks = botCheckStats,
                    autoplayDiagnostics = autoplayDiagnostics,
                    upNextStats = upNextStats,
                    fallbackDiagnostics = fallbackDiagnostics,
                    backgroundSongsLine = backgroundSongs.line(),
                    idleLine = idleDiagnostics.line(),
                    nativeVideoOn = preferences.nativeVideoExperiment,
                    onToggleNativeVideo = viewModel::toggleNativeVideoExperiment,
                    nativeVideoLine = com.example.nativeplayer.NativeVideoStats.line(nativeVideoStats),
                    nativeVideoLast = nativeVideoStats.last,
                    recentBlocked = recentBlocked,
                    onClose = viewModel::closeSettings,
                    onToggleAdBlock = viewModel::toggleAdBlock,
                    onToggleSponsorSkip = viewModel::toggleSponsorSkip,
                    onSetSponsorMode = viewModel::setSponsorMode,
                    sponsorDiagnostics = sponsorDiagnostics,
                    onToggleReturnDislike = viewModel::toggleReturnDislike,
                    onToggleBackgroundPlay = viewModel::toggleBackgroundPlay,
                    onToggleAutoPip = viewModel::toggleAutoPip,
                    onOpenSpeedSheet = viewModel::openSpeedSheet,
                    onSetThemeMode = viewModel::setThemeMode,
                    onResetCounts = viewModel::resetBlockCounts,
                    onToggleAutoplay = viewModel::toggleAutoplay,
                    onToggleHideShorts = viewModel::toggleHideShorts,
                    onToggleOriginalAudio = viewModel::toggleOriginalAudio,
                    onToggleSyncedLyrics = viewModel::toggleSyncedLyrics,
                    onToggleShowStartTime = viewModel::toggleShowStartTime,
                    askTrace = askTrace,
                    geminiHasKey = geminiHasKey,
                    geminiKeyStatus = geminiKeyStatus,
                    onToggleAsk = viewModel::toggleAsk,
                    onSaveGeminiKey = viewModel::setGeminiKey,
                    onCheckGeminiKey = viewModel::checkGeminiKey,
                    onSetSmartSize = viewModel::setSmartSize,
                    onToggleUpNextCache = viewModel::toggleUpNextCache,
                    onToggleBackgroundSavedSongs = viewModel::toggleBackgroundSavedSongs,
                    onToggleVolumeLevelling = viewModel::toggleVolumeLevelling,
                    sleepLabel = sleepLabel,
                    onOpenSleepTimer = viewModel::openSleepSheet,
                    onSetStillWatching = viewModel::setStillWatchingMinutes,
                    onSetAskLanguage = viewModel::setAskLanguage,
                    updateState = updateState,
                    onToggleUpdateChecks = viewModel::toggleUpdateChecks,
                    onToggleNightlyUpdates = viewModel::toggleNightlyUpdates,
                    onCheckForUpdates = viewModel::checkForUpdates,
                    onStartUpdate = viewModel::startUpdate,
                    onUpdateInBrowser = viewModel::updateInBrowser,
                    onDismissNotice = viewModel::dismissReleaseNotice,
                    crashState = crashState,
                    onRefreshSmart = viewModel::refreshSmartNow,
                    onExportBackup = { exportBackupLauncher.launch(BackupManager.defaultFileName()) },
                    onToggleAutoBackup = viewModel::toggleAutoBackup,
                    onChooseBackupFolder = { backupFolderLauncher.launch(null) },
                    onBackupNow = viewModel::backupNow,
                    onImport = { importLauncher.launch(arrayOf("*/*")) },
                    importStatus = when {
                        importProgress != null -> ImportTexts.progress(importProgress!!.done, importProgress!!.total)
                        importReading -> "Reading the file…"
                        else -> null
                    },
                    onExportNewPipe = { exportNewPipeLauncher.launch(NewPipeExport.defaultFileName()) },
                    sync = syncState,
                    syncActions = syncActions,
                    startPage = settingsPage
                )
            }

            AnimatedVisibility(
                visible = statusBanner != null && !isInPipMode,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .zIndex(5f)
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 140.dp, start = 16.dp, end = 16.dp)
            ) {
                statusBanner?.let { message ->
                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shape = RoundedCornerShape(14.dp),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .clickable { viewModel.dismissBanner() }
                            .testTag("status_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = message, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            // SponsorBlock's Undo when the page could not show its own chip.
                            bannerAction?.let { action ->
                                Spacer(modifier = Modifier.width(4.dp))
                                TextButton(
                                    onClick = viewModel::onBannerAction,
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inverseOnSurface),
                                    modifier = Modifier.testTag("status_banner_action")
                                ) { Text(action.label, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }

        // Black behind the status bar while a video page is on top, as in the YouTube app; it fades
        // as the page slides down. Drawn last, over the screens (which leave the status bar's
        // room empty), and in a Box of its own: the Surface gives its children its whole size,
        // which made the strip as tall as the screen and put it under everything (it never showed).
        Box(modifier = Modifier.fillMaxSize()) {
            StatusBarStrip {
                if (shortsBlack) 1f
                else if (playerOnTop && !isInPipMode && !showSettings) {
                    (1f - playerSlide.value) * (1f - floatProgress.value)
                } else 0f
            }
            // ... and behind the navigation bar on the Shorts tab, under its black tabs.
            if (shortsBlack) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsBottomHeight(WindowInsets.navigationBars)
                        .background(Color.Black)
                )
            }
        }
    }

    unsubscribeRequest?.let { request ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPageUnsubscribe,
            title = { Text("Unsubscribe?") },
            text = { Text("Remove ${request.name} from your subscriptions in this app.") },
            confirmButton = { TextButton(onClick = viewModel::confirmPageUnsubscribe) { Text("Unsubscribe") } },
            dismissButton = { TextButton(onClick = viewModel::dismissPageUnsubscribe) { Text("Cancel") } }
        )
    }

    pendingImportFiles?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::cancelImportFiles,
            title = { Text(ImportTexts.title(preview.summary)) },
            text = {
                Text(
                    ImportTexts.body(preview.summary, preview.leftOutForSync, preview.searchesLeftOut, preview.recordsWithoutSync, preview.localHistory),
                    modifier = Modifier.verticalScroll(rememberScrollState()).testTag("import_summary_text")
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmImportFiles, modifier = Modifier.testTag("import_confirm")) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelImportFiles) { Text("Cancel") } }
        )
    }

    pendingImport?.let { pending ->
        val sum = pending.summary
        AlertDialog(
            onDismissRequest = viewModel::cancelImport,
            title = { Text("Import backup?") },
            text = {
                Text(
                    buildString {
                        append("From ${sum.device.ifBlank { "another device" }}")
                        if (sum.exportedAt > 0) append(", saved ${formatAgo(sum.exportedAt)}")
                        append(".\n\n").append(ImportTexts.backupContents(sum)).append("\n\n")
                        append("Merge keeps what is on this phone and adds the backup. Replace deletes this phone's library first.")
                    }
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { viewModel.confirmImport(ImportMode.REPLACE) }) { Text("Replace") }
                    TextButton(onClick = { viewModel.confirmImport(ImportMode.MERGE) }) { Text("Merge") }
                }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelImport) { Text("Cancel") } }
        )
    }

    if (showActionsSheet && !isInPipMode) {
        VideoActionsSheet(
            actions = currentActions,
            // YouTube's playlists for a video page, YouTube Music's for a song (PlaylistKindRule).
            playlists = remember(playlists, videoState.isMusicPage) {
                PlaylistKindRule.shownIn(playlists, viewModel.currentSaveKind, withWatchLater = false)
            },
            onDismiss = viewModel::dismissActionsSheet,
            onToggleSubscribe = viewModel::toggleSubscribeCurrent,
            onToggleLike = viewModel::toggleLikeCurrent,
            onToggleWatchLater = viewModel::toggleWatchLaterCurrent,
            onTogglePlaylist = viewModel::toggleCurrentInPlaylist,
            onCreatePlaylist = viewModel::createPlaylistWithCurrent,
            onToggleNotInterested = viewModel::toggleNotInterestedCurrent,
            onShare = shareCurrent,
            onDownload = {
                viewModel.dismissActionsSheet()
                viewModel.downloadCurrent()
            },
            channelBlocked = remember(contentFilter, currentActions.channelId, currentActions.channelName) {
                contentFilter.blocksChannel(currentActions.channelId, currentActions.channelName)
            },
            onToggleBlockChannel = viewModel::toggleBlockCurrentChannel
        )
    }

    downloadSheet?.let { sheet ->
        if (!isInPipMode) {
            DownloadQualitySheet(
                state = sheet,
                onConfirm = viewModel::confirmDownload,
                onDismiss = viewModel::dismissDownloadSheet
            )
        }
    }

    if (showSpeedSheet && !isInPipMode) {
        PlaybackSpeedBottomSheet(
            currentSpeed = preferences.playbackSpeed,
            rememberSpeed = preferences.rememberSpeedAcrossVideos,
            onSpeedSelected = viewModel::setPlaybackSpeed,
            onToggleRememberSpeed = viewModel::toggleRememberSpeed,
            onDismiss = viewModel::dismissSpeedSheet,
            sleepLabel = sleepLabel,
            onOpenSleepTimer = {
                viewModel.dismissSpeedSheet()
                viewModel.openSleepSheet()
            }
        )
    }

    // "Save to playlist" in a Short's menu (the Shorts tab): the app's playlist sheet, not
    // YouTube's sign-in prompt.
    val shortsSaveTarget by viewModel.shortsSaveTarget.collectAsStateWithLifecycle()
    shortsSaveTarget?.let { target ->
        if (!isInPipMode) {
            ItemMenuSheet(
                actions = emptyList(),
                onDismiss = viewModel::closeShortsSave,
                video = target,
                canDownload = false,
                startWithPlaylists = true
            )
        }
    }

    // "Save to playlist" of a song (YouTube Music's own ⋮ menus, the Music tab's song menus): the
    // app's sheet of YouTube Music playlists only, never YouTube's (PlaylistKindRule).
    val musicSaveTarget by viewModel.musicSaveTarget.collectAsStateWithLifecycle()
    musicSaveTarget?.let { target ->
        if (!isInPipMode) {
            ItemMenuSheet(
                actions = emptyList(),
                onDismiss = viewModel::closeMusicSave,
                video = target,
                canDownload = false,
                startWithPlaylists = true,
                kind = PlaylistKind.MUSIC
            )
        }
    }

    // The play queue, from "Queue · N" under the video.
    if (showQueueSheet && !isInPipMode) {
        PlayQueueSheet(
            queue = playQueue,
            current = videoState,
            onPlay = viewModel::playFromQueueNow,
            onRemove = viewModel::removeFromQueue,
            onMove = viewModel::moveInQueue,
            onClear = viewModel::clearQueue,
            onDismiss = viewModel::dismissQueueSheet
        )
    }

    if (showSleepSheet && !isInPipMode) {
        SleepTimerSheet(
            label = sleepLabel,
            music = videoState.isMusic,
            onSelect = viewModel::setSleepTimer,
            onDismiss = viewModel::dismissSleepSheet
        )
    }

    // "Still watching?": pauses when the minute is up (see SleepRule).
    if (stillWatching > 0L && !isInPipMode) {
        var secondsLeft by remember(stillWatching) { mutableIntStateOf((SleepRule.ANSWER_MS / 1000).toInt()) }
        LaunchedEffect(stillWatching) {
            while (true) {
                secondsLeft = ((stillWatching - android.os.SystemClock.elapsedRealtime()) / 1000).toInt().coerceAtLeast(0)
                delay(500)
            }
        }
        AlertDialog(
            onDismissRequest = { viewModel.answerStillWatching(true) },
            title = { Text(if (videoState.isMusic) "Still listening?" else "Still watching?") },
            text = { Text("Playback pauses in $secondsLeft s.") },
            confirmButton = {
                TextButton(onClick = { viewModel.answerStillWatching(true) }, modifier = Modifier.testTag("still_watching_yes")) {
                    Text("Keep playing")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.answerStillWatching(false) }, modifier = Modifier.testTag("still_watching_pause")) {
                    Text("Pause")
                }
            }
        )
    }
}

/** What the tab area shows; the key for its transitions. [depth]: 0 = a tab's own screen. */
private sealed interface TabScreen {
    val tab: AppTab
    val depth: Int

    data class Tab(override val tab: AppTab, val route: LibraryRoute?) : TabScreen {
        override val depth: Int get() = if (route != null && route != LibraryRoute.Root) 1 else 0
    }

    data object Downloads : TabScreen {
        override val tab: AppTab get() = AppTab.LIBRARY
        override val depth: Int get() = 1
    }

    data class Browse(override val tab: AppTab) : TabScreen {
        override val depth: Int get() = 2
    }
}

/**
 * The black strip behind the status bar on video pages and the Shorts tab ([alpha]: 0 elsewhere).
 * As tall as the top inset the screens leave free (their content is padded by
 * `WindowInsets.safeDrawing`), so it meets them on a phone whose camera cutout reaches below the
 * status bar too. (The 5 px cream line above the video in the light theme on the emulator of the
 * final check, 28 Dec 2026, was not this inset: status bar and inset were both 63 px there. It
 * was the player screen's 2 dp loading slot, now black: `PageLoadingSlot` in BrowserScreen.)
 */
@Composable
internal fun StatusBarStrip(alpha: () -> Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsTopHeight(WindowInsets.safeDrawing)
            .graphicsLayer { this.alpha = alpha() }
            .background(Color.Black)
            .testTag("status_bar_strip")
    )
}

/**
 * Pull-to-refresh on a screen whose content is all on the phone (Library, Downloads, Music):
 * the same gesture as elsewhere; the lists are already current, so it only shows briefly.
 */
@Composable
private fun LocalRefresh(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(600)
            refreshing = false
        }
    }
    PullToRefreshContainer(refreshing = refreshing, onRefresh = { refreshing = true }, modifier = modifier, content = content)
}

/** "3 downloads · 120 smart songs" for the You tab. */
private fun downloadsSummary(items: List<OfflineItemEntity>): String {
    val manual = items.count { !it.isSmart && it.isDone }
    val smart = items.count { it.isSmart && it.isDone }
    val active = items.count { !it.isDone && it.status != OfflineStatus.FAILED.name }
    val parts = buildList {
        add(if (manual == 1) "1 download" else "$manual downloads")
        if (smart > 0) add("$smart smart songs")
        if (active > 0) add("$active in progress")
    }
    return if (manual == 0 && smart == 0 && active == 0) "Nothing downloaded yet" else parts.joinToString(" · ")
}

/**
 * The Lyrics sheet with its state, read here and not at the app's top level (a line change
 * redraws only the sheet). [positionMs]: the player for downloads, whose position is read every
 * 200 ms while the sheet shows and the app is in front (never in the background or PiP); null
 * for YouTube Music, whose page reports the line itself.
 */
@Composable
private fun LyricsSheetHost(
    viewModel: StreamShieldViewModel,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    positionMs: (() -> Long)?
) {
    val current by viewModel.lyrics.collectAsStateWithLifecycle()
    // While the sheet slides away after closing, it keeps showing what it showed.
    val lastOpen = remember { arrayOf(current) }
    if (current.open) lastOpen[0] = current
    val state = lastOpen[0]
    val pageLine by viewModel.lyricLine.collectAsStateWithLifecycle()
    var playerLine by remember { mutableIntStateOf(-1) }
    if (positionMs != null) {
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        val lyrics = state.lyrics
        LaunchedEffect(lyrics, lifecycle) {
            playerLine = -1
            val times = lyrics?.takeIf { it.synced && it.lines.isNotEmpty() }?.times ?: return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    playerLine = com.example.lyrics.LyricsLines.indexAt(times, positionMs() + com.example.lyrics.LyricsLines.LEAD_MS)
                    delay(200)
                }
            }
        }
    }
    com.example.ui.components.LyricsSheet(
        state = state,
        line = if (positionMs != null) playerLine else pageLine,
        isPlaying = isPlaying,
        onClose = viewModel::closeLyrics,
        onSeek = onSeek,
        onTogglePlay = { PlaybackCommands.send(PlaybackCommand.TOGGLE) },
        onRetry = viewModel::retryLyrics
    )
}

/**
 * One of the app's YouTube Music playlists, or Liked songs, over the Music tab's home
 * ([MusicPlaylistScreen]); its songs play in YouTube Music's queue (StreamShieldViewModel's
 * music playlists functions).
 */
@Composable
private fun MusicListOverlay(
    viewModel: StreamShieldViewModel,
    route: MusicListRoute,
    playlists: List<com.example.data.PlaylistSummary>,
    likedIds: Set<String>
) {
    val liked = route == MusicListRoute.LikedSongs
    val playlistId = (route as? MusicListRoute.Playlist)?.id
    val songs by remember(route) {
        if (playlistId != null) viewModel.playlistItemsFlow(playlistId) else viewModel.allLikedSongs
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val title = if (liked) "Liked songs" else playlists.firstOrNull { it.id == playlistId }?.name ?: "Playlist"
    val actions = remember(route, title) {
        MusicListActions(
            play = { list, start -> viewModel.playMusicList(list, title, start) },
            shuffle = { list -> viewModel.shuffleMusicList(list, title) },
            playNext = { ids -> viewModel.musicPlayNext(ids, title) },
            addToQueue = { ids -> viewModel.musicAddToQueue(ids, title) },
            radio = { list -> viewModel.musicListRadio(list, title) },
            songRadio = viewModel::playRadio,
            downloadAll = viewModel::downloadSongs,
            download = { target -> viewModel.requestDownload(target) },
            remove = { song -> if (liked) viewModel.unlikeSong(song) else viewModel.removeFromPlaylist(song.playlistId, song.videoId) },
            move = viewModel::moveMusicPlaylistItem,
            toggleLike = viewModel::toggleLikedSong,
            saveTo = viewModel::onMusicSave,
            rename = playlistId?.let { id -> { name: String -> viewModel.renamePlaylist(id, name) } },
            delete = playlistId?.let { id -> { viewModel.deletePlaylist(id) } }
        )
    }
    MusicPlaylistScreen(
        title = title,
        songs = songs,
        likedIds = likedIds,
        onBack = viewModel::closeMusicList,
        actions = actions,
        likedSongs = liked
    )
}

/** What a swipe down on YouTube Music's song screen is doing (StreamShieldApp). */
private const val MUSIC_SWIPE_NONE = 0
private const val MUSIC_SWIPE_TO_BAR = 1
private const val MUSIC_SWIPE_TO_PAGE = 2
