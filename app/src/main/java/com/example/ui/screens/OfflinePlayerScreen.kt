package com.example.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.WebVideoState
import com.example.offline.OfflinePlayerController
import com.example.ui.components.LyricsTexts

/**
 * Full-screen player for downloads (works offline): the video, or the cover for a song, with
 * Media3's controls (play/pause, seek, previous/next). In picture-in-picture only the video shows.
 */
@Composable
fun OfflinePlayerScreen(
    controller: OfflinePlayerController,
    video: WebVideoState,
    isInPipMode: Boolean,
    onMinimize: () -> Unit,
    onEnterPip: () -> Unit,
    modifier: Modifier = Modifier,
    /** The sleep timer button ("23 min" / "end" while it runs). */
    sleepLabel: String = "",
    onOpenSleepTimer: () -> Unit = {},
    /** The Like button: the download is in the Liked list ([liked]: a filled thumb); a tap adds or removes it. */
    liked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    /** The Lyrics button (a downloaded song, "Synced lyrics" on); [lyricsOpen]: its sheet shows. */
    onLyrics: (() -> Unit)? = null,
    lyricsOpen: Boolean = false,
    /** The Lyrics sheet, over the player (its controls are in the sheet's header). */
    lyricsSheet: (@Composable () -> Unit)? = null
) {
    BackHandler(enabled = !isInPipMode, onBack = onMinimize)
    Surface(color = Color.Black, modifier = modifier.fillMaxSize().testTag("offline_player")) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!isInPipMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onMinimize, modifier = Modifier.testTag("offline_minimize")) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimize")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            video.title.ifBlank { "Download" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        DownloadedLine(video.channel)
                    }
                    if (onToggleLike != null) {
                        IconButton(onClick = onToggleLike, modifier = Modifier.testTag("offline_like")) {
                            Icon(
                                if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                contentDescription = if (liked) "Remove from liked" else "Like",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    if (onLyrics != null) {
                        IconButton(onClick = onLyrics, modifier = Modifier.testTag("offline_lyrics")) {
                            Icon(
                                Icons.Default.Lyrics,
                                contentDescription = if (lyricsOpen) LyricsTexts.CLOSE else LyricsTexts.BUTTON,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    // A running timer shows its time beside the icon (monochrome: not by colour
                    // alone), as the download strip does.
                    if (sleepLabel.isNotBlank()) {
                        Text(
                            sleepLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("offline_sleep_label")
                        )
                    }
                    IconButton(onClick = onOpenSleepTimer, modifier = Modifier.testTag("offline_sleep_timer")) {
                        Icon(
                            Icons.Default.Bedtime,
                            contentDescription = if (sleepLabel.isNotBlank()) "Sleep timer: $sleepLabel" else "Sleep timer",
                            tint = if (sleepLabel.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (video.videoWidth > 0) {
                        IconButton(onClick = onEnterPip) {
                            Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Pop out")
                        }
                    }
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = {
                        controller.playerView.also { (it.parent as? ViewGroup)?.removeView(it) }
                    },
                    update = { view -> view.useController = !isInPipMode },
                    modifier = Modifier.fillMaxSize()
                )
                if (!isInPipMode) lyricsSheet?.invoke()
            }
        }
    }
}

/**
 * "✓ <channel>" under the downloads player's title: the downloaded mark in the secondary text
 * colour, as its words (monochrome: it was green).
 */
@Composable
internal fun DownloadedLine(channel: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("offline_downloaded")) {
        Icon(
            Icons.Default.DownloadDone,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 4.dp)
        )
        Text(
            channel.ifBlank { "Downloaded" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
