package com.example.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.example.data.thumbnailUrl
import com.example.ui.PULL_REFRESH_THRESHOLD_DP
import com.example.ui.PULL_DRAG_RATE
import com.example.ui.PendingVideo
import com.example.ui.WebPull
import com.example.ui.components.PullIndicator
import com.example.ui.theme.AccentOnBlack
import com.example.ui.components.webPullOffsetPx
import com.example.browser.BrowserController
import com.example.data.ShieldPreferencesState
import com.example.data.formatSpeedBadge
import com.example.ui.BrowserUiState

/**
 * The player page: the YouTube WebView (YouTube's own header and search stay visible) with a thin
 * loading indicator on top and one row of controls at the bottom (minimize to the tabs, save to a
 * playlist, download, speed). In picture-in-picture only the WebView is shown.
 */
@Composable
fun BrowserScreen(
    controller: BrowserController,
    browserState: BrowserUiState,
    preferences: ShieldPreferencesState,
    isInPipMode: Boolean,
    backEnabled: Boolean,
    actionsEnabled: Boolean,
    onBack: () -> Unit,
    onMinimize: () -> Unit,
    onOpenActions: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    /** A video being opened: its thumbnail and title cover the page until it starts. */
    pendingVideo: PendingVideo? = null,
    /** A pull-to-refresh in progress on this page (YouTube Music), and the refresh itself. */
    pull: WebPull? = null,
    refreshing: Boolean = false,
    /** Replaces the player controls (the Music tab shows the app's bottom navigation here). */
    bottomBar: (@Composable () -> Unit)? = null,
    /** "Ask about this video": shown below the video, over the rest of the page and the controls. */
    askSheet: (@Composable () -> Unit)? = null,
    /** A message over the page, above the controls (YouTube's bot check: BotCheckMessage). */
    notice: (@Composable () -> Unit)? = null,
    /** The Lyrics sheet (YouTube Music's songs): over the whole page, above the bottom bar. */
    lyricsSheet: (@Composable () -> Unit)? = null,
    /** Videos in the play queue: "Queue · N" in the controls opens the queue sheet ([onOpenQueue]). */
    queueCount: Int = 0,
    onOpenQueue: () -> Unit = {},
    /**
     * Moves the page itself (not the bottom bar under it): the swipe down on YouTube Music's song
     * screen slides it down behind the bottom tabs. Read while drawing, so a move does not recompose.
     */
    sheet: GraphicsLayerScope.() -> Unit = {},
    /** The page area's (the WebView's) height in px, each time it changes (the floating card's crop). */
    onPageAreaHeight: (Int) -> Unit = {}
) {
    // Only while the page is shown full screen; with the tabs on top, Back belongs to them.
    BackHandler(enabled = backEnabled && !isInPipMode, onBack = onBack)
    val density = LocalDensity.current.density

    androidx.compose.foundation.layout.BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    // The video is the top 16:9 of the page (below the 2 dp loading slot); Ask lies under it.
    val videoBottom = 2.dp + maxWidth * 9f / 16f
    Column(modifier = Modifier.fillMaxSize()) {
        if (!isInPipMode) PageLoadingSlot(browserState.isLoading)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { onPageAreaHeight(it.height) }
                .graphicsLayer(sheet)
                .background(Color.Black)
        ) {
            AndroidView(
                factory = {
                    // The WebView (in its drag layout) outlives this composable (it belongs to the
                    // activity), so make sure it is not still attached to a previous host.
                    controller.playerHost.also { (it.parent as? ViewGroup)?.removeView(it) }
                },
                modifier = Modifier.fillMaxSize()
            )
            if (!isInPipMode) {
                // No pointer handling here: touches still reach the page underneath.
                // The last video stays drawn while the placeholder fades out.
                val shownPending = remember { arrayOfNulls<PendingVideo>(1) }
                if (pendingVideo != null) shownPending[0] = pendingVideo
                // Qualified: inside this Box (in a Column) the ColumnScope variant must not be used.
                androidx.compose.animation.AnimatedVisibility(
                    visible = pendingVideo != null,
                    enter = fadeIn(tween(90)),
                    exit = fadeOut(tween(260))
                ) {
                    shownPending[0]?.let { VideoPlaceholder(it) }
                }
                val refreshPull = pull?.takeIf { it.mode == "refresh" }
                PullIndicator(
                    offsetPx = webPullOffsetPx(refreshPull?.distance ?: 0f, refreshing, density),
                    progress = (refreshPull?.distance ?: 0f) * PULL_DRAG_RATE / PULL_REFRESH_THRESHOLD_DP,
                    refreshing = refreshing
                )
                notice?.invoke()
                lyricsSheet?.invoke()
            }
        }

        if (!isInPipMode && bottomBar != null) {
            bottomBar()
        } else if (!isInPipMode) {
            PlayerControlBar(
                playbackSpeed = preferences.playbackSpeed,
                actionsEnabled = actionsEnabled,
                onMinimize = onMinimize,
                onOpenActions = onOpenActions,
                onOpenSpeedSheet = onOpenSpeedSheet,
                onDownload = onDownload,
                queueCount = queueCount,
                onOpenQueue = onOpenQueue
            )
        }
    }
    if (!isInPipMode && askSheet != null) {
        Box(modifier = Modifier.fillMaxSize().padding(top = videoBottom)) { askSheet() }
    }
    }
}

/**
 * The fixed-height (2 dp) slot above the page where the loading bar runs, so the page does not
 * jump when loading starts or stops (`FloatingPlayer.PAGE_TOP` is this slot). It is black in both
 * themes: it lies between the black strip behind the status bar and the top of the video (or
 * YouTube Music's black page), and in the light theme the cream background there showed as a
 * 5 px line above the video (final check of 28 Dec 2026). On the black the bar takes the dark
 * theme's colours in the light theme (its primary is near-black there); the dark theme keeps
 * Material's defaults, as before.
 */
@Composable
internal fun PageLoadingSlot(isLoading: Boolean) {
    val lightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(Color.Black).testTag("page_loading_slot")) {
        if (isLoading) {
            if (lightTheme) {
                LinearProgressIndicator(
                    color = AccentOnBlack,
                    trackColor = LOADING_TRACK_ON_BLACK,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LinearProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** The dark scheme's secondaryContainer (Material's track colour for a linear bar there). */
private val LOADING_TRACK_ON_BLACK = Color(0xFF2A2A2A)

/**
 * What the video page will look like (the 16:9 thumbnail at the top, the title) while YouTube
 * loads it, so opening a video does not flash an empty or old page. The page shows no header
 * above the video (`WATCH_TOP_CSS` in shield.js), so the placeholder has none either.
 */
@Composable
private fun VideoPlaceholder(video: PendingVideo) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = thumbnailUrl(video.videoId),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            CircularProgressIndicator(modifier = Modifier.size(36.dp), color = Color.White, strokeWidth = 3.dp)
        }
        if (video.title.isNotBlank()) {
            Text(
                video.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)
            )
        }
        if (video.channel.isNotBlank()) {
            Text(
                video.channel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

/**
 * The row under the video: Minimize, Save, Download and the speed. No Settings button: it opened
 * the whole app's Settings (not the video's) next to YouTube's own player gear, and the YouTube
 * app has none there. Settings is at You → gear; speed and the sleep timer are in the speed
 * sheet. While videos are queued, "Queue · N" opens the queue sheet. Internal for the UI test
 * (`YouTabTest`, `PlayQueueUiTest`).
 */
@Composable
internal fun PlayerControlBar(
    playbackSpeed: Float,
    actionsEnabled: Boolean,
    onMinimize: () -> Unit,
    onOpenActions: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onDownload: () -> Unit,
    queueCount: Int = 0,
    onOpenQueue: () -> Unit = {}
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ControlButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    label = "Minimize",
                    active = false,
                    onClick = onMinimize,
                    testTag = "browser_minimize_button"
                )
                ControlButton(
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                    label = "Save",
                    active = false,
                    onClick = { if (actionsEnabled) onOpenActions() },
                    testTag = "browser_actions_button",
                    enabled = actionsEnabled
                )
                ControlButton(
                    icon = Icons.Default.Download,
                    label = "Download",
                    active = false,
                    onClick = { if (actionsEnabled) onDownload() },
                    testTag = "browser_download_button",
                    enabled = actionsEnabled
                )
                if (queueCount > 0) {
                    ControlButton(
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        label = "Queue · $queueCount",
                        active = true,
                        onClick = onOpenQueue,
                        testTag = "browser_queue_button"
                    )
                }
                ControlButton(
                    icon = Icons.Default.Speed,
                    label = formatSpeedBadge(playbackSpeed),
                    active = playbackSpeed != 1.0f,
                    onClick = onOpenSpeedSheet,
                    testTag = "browser_speed_button"
                )
            }
        }
    }
}

/** One consistent style for every control in the bottom bar. */
@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
        )
    }
}
