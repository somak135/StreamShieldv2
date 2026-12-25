package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.WebVideoState
import com.example.data.formatDuration
import com.example.ui.QueuedVideo

/**
 * The play queue (PlayQueueRule), from "Queue · N" in the bar under the video: what plays now,
 * then the queued videos in order. A tap plays one now; ✕ removes it; its ⋮ moves it (to the top,
 * up, down) or removes it; Clear empties the queue. Back closes the sheet first (it is a sheet).
 * Moving is by menu rather than by dragging: dragging in a list needs Compose APIs that changed
 * between versions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayQueueSheet(
    queue: List<QueuedVideo>,
    current: WebVideoState,
    onPlay: (videoId: String) -> Unit,
    onRemove: (videoId: String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    // In its rows' colour, as the speed sheet (Material's sheet is a shade darker than list rows).
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        PlayQueueContent(queue, current, onPlay, onRemove, onMove, onClear)
    }
}

/** The sheet's content (internal for the UI test: a sheet's window is awkward to test). */
@Composable
internal fun PlayQueueContent(
    queue: List<QueuedVideo>,
    current: WebVideoState,
    onPlay: (videoId: String) -> Unit,
    onRemove: (videoId: String) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onClear: () -> Unit
) {
    Column(modifier = Modifier.padding(bottom = 16.dp).testTag("queue_sheet")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    when (queue.size) {
                        0 -> "Empty"
                        1 -> "1 video, after this one"
                        else -> "${queue.size} videos, after this one"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (queue.isNotEmpty()) {
                TextButton(onClick = onClear, modifier = Modifier.testTag("queue_clear")) { Text("Clear") }
            }
        }
        if (current.videoId.isNotBlank() && !current.isMusicPage) {
            Text(
                "Now playing",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)
            )
            QueueRow(current.videoId, current.title, current.channel, current.bestDurationSec, modifier = Modifier.testTag("queue_now_playing"))
        }
        if (queue.isEmpty()) {
            Text(
                "Nothing queued. Use Play next or Add to queue in a video's ⋮ menu.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
            )
            return@Column
        }
        Text(
            "Up next",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp)
        )
        // At most 60% of the screen: the list scrolls inside, and the page behind stays in view.
        val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
        LazyColumn(modifier = Modifier.heightIn(max = maxHeight).testTag("queue_list")) {
            itemsIndexed(queue, key = { _, v -> v.videoId }) { index, video ->
                QueueRow(
                    videoId = video.videoId,
                    title = video.title,
                    channel = video.channelName,
                    durationSec = video.durationSec,
                    onClick = { onPlay(video.videoId) },
                    modifier = Modifier.testTag("queue_item_${video.videoId}")
                ) {
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("queue_menu_${video.videoId}")) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More", modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            QueueMenuItem("Play now", Icons.Default.PlayArrow, "queue_play_now") {
                                menuOpen = false
                                onPlay(video.videoId)
                            }
                            if (index > 0) {
                                QueueMenuItem("Move to top", Icons.Default.VerticalAlignTop, "queue_move_top") {
                                    menuOpen = false
                                    onMove(index, 0)
                                }
                                QueueMenuItem("Move up", Icons.Default.ArrowUpward, "queue_move_up") {
                                    menuOpen = false
                                    onMove(index, index - 1)
                                }
                            }
                            if (index < queue.lastIndex) {
                                QueueMenuItem("Move down", Icons.Default.ArrowDownward, "queue_move_down") {
                                    menuOpen = false
                                    onMove(index, index + 1)
                                }
                            }
                            QueueMenuItem("Remove from queue", Icons.Default.Delete, "queue_menu_remove") {
                                menuOpen = false
                                onRemove(video.videoId)
                            }
                        }
                    }
                    IconButton(onClick = { onRemove(video.videoId) }, modifier = Modifier.testTag("queue_remove_${video.videoId}")) {
                        Icon(Icons.Default.Close, contentDescription = "Remove from queue", modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** A video in the sheet: thumbnail, title and channel · length, then [trailing] (the row's buttons). */
@Composable
private fun QueueRow(
    videoId: String,
    title: String,
    channel: String,
    durationSec: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumbnail(videoId = videoId, durationSec = 0, modifier = Modifier.width(112.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title.ifBlank { "YouTube video" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = listOf(channel, formatDuration(durationSec)).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing()
    }
}

@Composable
private fun QueueMenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, testTag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = onClick,
        modifier = Modifier.testTag(testTag)
    )
}
