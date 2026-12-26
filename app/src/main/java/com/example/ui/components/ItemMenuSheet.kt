package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddToQueue
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BuiltInPlaylist
import com.example.data.PlaylistKind
import com.example.data.PlaylistKindRule
import com.example.data.PlaylistSummary
import com.example.ui.DownloadTarget
import com.example.ui.PlayQueueRule
import com.example.ui.screens.NameDialog
import com.example.ui.theme.BrandAccent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the ⋮ sheet can do with a video in a list, as in the YouTube app's menu: play next or add
 * to the queue, Watch later, a playlist, download, share. Provided by the activity
 * ([LocalVideoMenuActions]); without [playNext] / [addToQueue] the sheet has no queue rows.
 */
class VideoMenuActions(
    val playlists: StateFlow<List<PlaylistSummary>>,
    val playlistsContaining: (videoId: String) -> Flow<List<Long>>,
    val toggleWatchLater: (DownloadTarget, currentlyIn: Boolean) -> Unit,
    /** A Save sheet checkbox; the last argument is the sheet's kind (PlaylistKindRule). */
    val togglePlaylist: (DownloadTarget, playlistId: Long, currentlyIn: Boolean, PlaylistKind) -> Unit,
    /** A Save sheet's "New playlist": one of the sheet's kind with the video in it. */
    val createPlaylist: (DownloadTarget, name: String, PlaylistKind) -> Unit,
    val download: (DownloadTarget) -> Unit,
    val share: (DownloadTarget) -> Unit,
    val playNext: ((DownloadTarget) -> Unit)? = null,
    val addToQueue: ((DownloadTarget) -> Unit)? = null,
    /** "Block channel": the video's channel is hidden wherever videos are listed (null: not offered). */
    val blockChannel: ((DownloadTarget) -> Unit)? = null
)

val LocalVideoMenuActions = staticCompositionLocalOf<VideoMenuActions?> { null }

/**
 * "Block channel" as a row's own action, for lists whose ⋮ menu is built by hand (the library's
 * lists, the Music tab's rows); [block] is `LocalVideoMenuActions.current?.blockChannel`. Null
 * without it or without a channel.
 */
fun blockChannelAction(video: DownloadTarget, block: ((DownloadTarget) -> Unit)?): MenuAction? =
    if (block == null || (!video.channelId.startsWith("UC") && video.channelName.isBlank())) null
    else MenuAction("Block channel", Icons.Default.PersonOff) { block(video) }

/**
 * "Play next" and "Add to queue" for [video], for lists whose ⋮ menu is their own list of actions
 * (History, a playlist). Empty for a song or a Short (PlayQueueRule.canQueue) and without the
 * activity's actions.
 */
@Composable
fun queueMenuActions(video: DownloadTarget): List<MenuAction> {
    val actions = LocalVideoMenuActions.current ?: return emptyList()
    val playNext = actions.playNext ?: return emptyList()
    val addToQueue = actions.addToQueue ?: return emptyList()
    if (!PlayQueueRule.canQueue(video)) return emptyList()
    return listOf(
        MenuAction(PLAY_NEXT, Icons.Default.QueuePlayNext) { playNext(video) },
        MenuAction(ADD_TO_QUEUE, Icons.Default.AddToQueue) { addToQueue(video) }
    )
}

private const val PLAY_NEXT = "Play next"
private const val ADD_TO_QUEUE = "Add to queue"

/**
 * The ⋮ menu as a sheet from the bottom, like the YouTube app's: for a [video], its standard
 * actions ([LocalVideoMenuActions]; no download when [canDownload] is false, e.g. live) above
 * the item's own [actions] ("Not interested", "Remove"...). [startWithPlaylists]: opens on the
 * playlist list ("Save video to…"; a Short's "Save to playlist" in the Shorts tab). [kind]: the
 * surface it was opened from, whose playlists it lists and makes (PlaylistKindRule): YouTube's
 * (with Watch later) or YouTube Music's ("Save song to…", a song's Save to playlist).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemMenuSheet(
    actions: List<MenuAction>,
    onDismiss: () -> Unit,
    video: DownloadTarget? = null,
    canDownload: Boolean = true,
    startWithPlaylists: Boolean = false,
    kind: PlaylistKind = PlaylistKind.VIDEO
) {
    val videoActions = if (video != null) LocalVideoMenuActions.current else null
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var choosingPlaylist by remember { mutableStateOf(startWithPlaylists) }
    var creating by remember { mutableStateOf(false) }
    // Hide with the sheet's own animation, then do what was picked.
    fun close(then: () -> Unit = {}) {
        scope.launch { state.hide() }.invokeOnCompletion {
            onDismiss()
            then()
        }
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        // YouTube's raised grey in the dark theme, the page colour in the light one.
        containerColor = if (dark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(bottom = 12.dp)) {
            if (videoActions != null && video != null) {
                val playlists by videoActions.playlists.collectAsState()
                val inLists by remember(video.videoId) { videoActions.playlistsContaining(video.videoId) }
                    .collectAsState(initial = emptyList())
                val laterId = playlists.firstOrNull { it.builtIn == BuiltInPlaylist.WATCH_LATER.name }?.id
                if (choosingPlaylist) {
                    Text(
                        if (kind == PlaylistKind.MUSIC) "Save song to…" else "Save video to…",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp)
                    )
                    PlaylistKindRule.shownIn(playlists, kind, withWatchLater = true).forEach { playlist ->
                        val inList = playlist.id in inLists
                        SheetRow(
                            icon = if (inList) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            label = if (playlist.id == laterId) "Watch later" else playlist.name,
                            highlighted = inList,
                            testTag = "menu_playlist_${playlist.id}"
                        ) { videoActions.togglePlaylist(video, playlist.id, inList, kind) }
                    }
                    SheetRow(Icons.Default.Add, "New playlist", testTag = "menu_new_playlist") { creating = true }
                } else {
                    // The queue first, as in the YouTube app's menu; not for songs and Shorts.
                    val playNext = videoActions.playNext
                    val addToQueue = videoActions.addToQueue
                    if (playNext != null && addToQueue != null && PlayQueueRule.canQueue(video)) {
                        SheetRow(Icons.Default.QueuePlayNext, PLAY_NEXT, testTag = "menu_play_next") { close { playNext(video) } }
                        SheetRow(Icons.Default.AddToQueue, ADD_TO_QUEUE, testTag = "menu_add_to_queue") { close { addToQueue(video) } }
                    }
                    val inLater = laterId != null && laterId in inLists
                    SheetRow(
                        icon = if (inLater) Icons.Default.WatchLater else Icons.Outlined.WatchLater,
                        label = if (inLater) "Remove from Watch later" else "Save to Watch later",
                        testTag = "menu_watch_later"
                    ) { close { videoActions.toggleWatchLater(video, inLater) } }
                    SheetRow(Icons.AutoMirrored.Filled.PlaylistAdd, "Save to playlist", testTag = "menu_save_playlist") {
                        choosingPlaylist = true
                    }
                    if (canDownload) {
                        SheetRow(Icons.Default.Download, "Download video", testTag = "menu_download") { close { videoActions.download(video) } }
                    }
                    SheetRow(Icons.Default.Share, "Share", testTag = "menu_share") { close { videoActions.share(video) } }
                }
            }
            if (!choosingPlaylist) {
                actions.forEach { action ->
                    SheetRow(action.icon, action.label, testTag = "menu_" + action.label.lowercase().replace(' ', '_')) {
                        close(action.onClick)
                    }
                }
                // Last, as YouTube's channel-wide actions are ("Don't recommend channel").
                val block = videoActions?.blockChannel
                if (block != null && video != null && (video.channelId.startsWith("UC") || video.channelName.isNotBlank())) {
                    SheetRow(Icons.Default.PersonOff, "Block channel", testTag = "menu_block_channel") { close { block(video) } }
                }
            }
        }
    }
    if (creating && video != null && videoActions != null) {
        NameDialog("New playlist", "", "Create", onConfirm = {
            videoActions.createPlaylist(video, it, kind)
            creating = false
            close()
        }, onDismiss = { creating = false })
    }
}

/** A row of the sheet: icon and label, 48 dp tall as in the YouTube app. */
@Composable
private fun SheetRow(
    icon: ImageVector?,
    label: String,
    testTag: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp)
            .testTag(testTag)
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (highlighted) BrandAccent else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(20.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
