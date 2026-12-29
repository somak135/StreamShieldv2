package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.example.ui.components.FlareSwitch
import com.example.ui.components.flareTint
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BuiltInPlaylist
import com.example.data.PlaylistKindRule
import com.example.data.PlaylistSummary
import com.example.data.PlaylistVideo
import com.example.data.WatchedVideo
import com.example.data.formatAgo
import com.example.ui.DownloadTarget
import com.example.ui.LibraryRoute
import com.example.ui.components.CrashCard
import com.example.ui.components.EmptyState
import com.example.ui.components.ReleaseNoticeCard
import com.example.ui.components.MenuAction
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.blockChannelAction
import com.example.ui.components.SectionHeader
import com.example.ui.components.VideoCard
import com.example.ui.components.VideoRow
import com.example.ui.components.VideoThumbnail
import com.example.ui.components.queueMenuActions
import com.example.ui.components.rememberTabListState
import kotlinx.coroutines.flow.Flow

/**
 * The "You" tab (YouTube's name for its library since 2023; internally still the library):
 * downloads, continue watching, history, Watch later, Liked and playlists. The gear at the top
 * right of the page opens Settings, where the YouTube app keeps it too. Only YouTube's playlists
 * show here (and Liked videos without the liked songs): YouTube Music's are in the Music tab
 * (the owner's decision, 26 Dec 2026; PlaylistKindRule).
 */
@Composable
fun LibraryScreen(
    route: LibraryRoute,
    history: List<WatchedVideo>,
    playlists: List<PlaylistSummary>,
    /** Started but not finished videos (moved here from Home, as in the YouTube app's You tab). */
    continueWatching: List<WatchedVideo> = emptyList(),
    historyPaused: Boolean,
    playlistItems: (Long) -> Flow<List<PlaylistVideo>>,
    onNavigate: (LibraryRoute) -> Unit,
    onOpenVideo: (videoId: String, startSec: Int) -> Unit,
    onDeleteHistoryEntry: (String) -> Unit,
    onClearHistory: () -> Unit,
    onToggleHistoryPaused: (Boolean) -> Unit,
    /** History's "Search history · Clear": Home's and the Music tab's recent searches. */
    onClearSearches: () -> Unit = {},
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onRemoveFromPlaylist: (Long, String) -> Unit,
    onMovePlaylistItem: (List<PlaylistVideo>, Int, Int) -> Unit,
    onOpenSettings: () -> Unit,
    downloadsSummary: String,
    onDownload: (DownloadTarget) -> Unit,
    /** A newer StreamShield on GitHub (update/AppUpdater.kt): the card at the top. */
    update: com.example.update.UpdateUiState = com.example.update.UpdateUiState(),
    onUpdate: () -> Unit = {},
    onUpdateLater: () -> Unit = {},
    /** "Download in browser instead" when the in-app update could not finish. */
    onUpdateInBrowser: () -> Unit = {},
    /** A note from StreamShield (update/ReleaseNotices.kt) is [update]'s notice; Dismiss hides it. */
    onDismissNotice: (String) -> Unit = {},
    /** The last crash's report, until dismissed (diagnostics/CrashReports.kt). */
    crash: com.example.diagnostics.CrashReport? = null,
    onDismissCrash: () -> Unit = {},
    /** "Continue on another device" (sync/ContinueRule.kt): the card at the top, or null. */
    continueOffer: com.example.sync.ContinueOffer? = null,
    onOpenContinue: (com.example.sync.ContinueOffer) -> Unit = {},
    onDismissContinue: (com.example.sync.ContinueOffer) -> Unit = {},
    modifier: Modifier = Modifier
) {
    when (route) {
        LibraryRoute.Root -> LibraryRoot(
            history = history,
            continueWatching = continueWatching,
            playlists = remember(playlists) { PlaylistKindRule.youTab(playlists) },
            downloadsSummary = downloadsSummary,
            onNavigate = onNavigate,
            onOpenVideo = onOpenVideo,
            onCreatePlaylist = onCreatePlaylist,
            onOpenSettings = onOpenSettings,
            update = update,
            onUpdate = onUpdate,
            onUpdateLater = onUpdateLater,
            onUpdateInBrowser = onUpdateInBrowser,
            onDismissNotice = onDismissNotice,
            crash = crash,
            onDismissCrash = onDismissCrash,
            continueOffer = continueOffer,
            onOpenContinue = onOpenContinue,
            onDismissContinue = onDismissContinue,
            modifier = modifier
        )
        // Shown by the activity (DownloadsScreen); nothing to draw here.
        LibraryRoute.Downloads -> Unit
        LibraryRoute.History -> HistoryList(
            history = history,
            historyPaused = historyPaused,
            onBack = { onNavigate(LibraryRoute.Root) },
            onOpenVideo = onOpenVideo,
            onDelete = onDeleteHistoryEntry,
            onClear = onClearHistory,
            onTogglePaused = onToggleHistoryPaused,
            onClearSearches = onClearSearches,
            onDownload = onDownload,
            modifier = modifier
        )
        is LibraryRoute.Playlist -> {
            val summary = playlists.firstOrNull { it.id == route.id }
            val items by remember(route.id) { playlistItems(route.id) }.collectAsState(initial = emptyList())
            PlaylistDetail(
                summary = summary,
                items = items,
                onBack = { onNavigate(LibraryRoute.Root) },
                onOpenVideo = onOpenVideo,
                onRename = { name -> onRenamePlaylist(route.id, name) },
                onDelete = { onDeletePlaylist(route.id) },
                onRemove = { videoId -> onRemoveFromPlaylist(route.id, videoId) },
                onMove = onMovePlaylistItem,
                onDownload = onDownload,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun LibraryRoot(
    history: List<WatchedVideo>,
    continueWatching: List<WatchedVideo>,
    playlists: List<PlaylistSummary>,
    downloadsSummary: String,
    onNavigate: (LibraryRoute) -> Unit,
    onOpenVideo: (String, Int) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onOpenSettings: () -> Unit,
    update: com.example.update.UpdateUiState,
    onUpdate: () -> Unit,
    onUpdateLater: () -> Unit,
    onUpdateInBrowser: () -> Unit,
    onDismissNotice: (String) -> Unit,
    crash: com.example.diagnostics.CrashReport?,
    onDismissCrash: () -> Unit,
    continueOffer: com.example.sync.ContinueOffer?,
    onOpenContinue: (com.example.sync.ContinueOffer) -> Unit,
    onDismissContinue: (com.example.sync.ContinueOffer) -> Unit,
    modifier: Modifier
) {
    var creating by remember { mutableStateOf(false) }

    LazyColumn(state = rememberTabListState(), modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("You", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                // YouTube's top-bar gear is an outline.
                IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("library_settings")) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                }
            }
        }

        // A video just stopped on another device on top (under the title, so at the top of the
        // list it shows as it arrives); then a note about a YouTube breakage, the update that
        // may fix it, and a crash. The card's item is always there, empty (no height) without
        // an offer: the rows below have no keys, so a card coming or going above a scrolled list
        // would move it by a row, and the list's saved place (by index) would come back one off.
        item(key = "continue_card") {
            if (continueOffer != null) {
                com.example.ui.components.ContinueCard(
                    continueOffer,
                    onOpen = { onOpenContinue(continueOffer) },
                    onDismiss = { onDismissContinue(continueOffer) }
                )
            }
        }
        update.notice?.let { notice ->
            item(key = "notice_card") { ReleaseNoticeCard(notice, onDismiss = { onDismissNotice(notice.id) }) }
        }
        if (update.showCard) {
            item(key = "update_card") { UpdateCard(update, onUpdate = onUpdate, onLater = onUpdateLater, onBrowser = onUpdateInBrowser) }
        }
        if (crash != null) {
            item(key = "crash_card") { CrashCard(crash, onDismiss = onDismissCrash) }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigate(LibraryRoute.Downloads) }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("library_downloads"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.DownloadForOffline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Downloads", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(downloadsSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (continueWatching.isNotEmpty()) {
            item { SectionHeader("Continue watching") }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(continueWatching, key = { "continue_" + it.videoId }) { video ->
                        VideoCard(
                            videoId = video.videoId,
                            title = video.title,
                            subtitle = video.channelName,
                            durationSec = video.durationSec,
                            progress = video.watchedFraction,
                            width = 180.dp,
                            onClick = { onOpenVideo(video.videoId, video.positionSec) }
                        )
                    }
                }
            }
        }

        item {
            SectionHeader("History", onClick = { onNavigate(LibraryRoute.History) })
        }
        if (history.isEmpty()) {
            item {
                Text(
                    "Videos you watch appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        } else {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(history.take(15), key = { it.videoId }) { video ->
                        VideoCard(
                            videoId = video.videoId,
                            title = video.title,
                            subtitle = video.channelName,
                            durationSec = video.durationSec,
                            progress = video.watchedFraction,
                            width = 150.dp,
                            onClick = { onOpenVideo(video.videoId, if (video.watchedFraction < 0.9f) video.positionSec else 0) }
                        )
                    }
                }
            }
        }

        item {
            SectionHeader("Playlists") {
                IconButton(onClick = { creating = true }, modifier = Modifier.testTag("library_new_playlist")) {
                    Icon(Icons.Default.Add, contentDescription = "New playlist")
                }
            }
        }
        // A row of cards, as on the YouTube app's You tab (it was a list of rows).
        item(key = "playlists") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(playlists, key = { it.id }) { playlist ->
                    PlaylistCard(playlist = playlist, onClick = { onNavigate(LibraryRoute.Playlist(playlist.id)) })
                }
            }
        }
    }

    if (creating) {
        NameDialog(
            title = "New playlist",
            initial = "",
            confirmLabel = "Create",
            onConfirm = { name ->
                onCreatePlaylist(name)
                creating = false
            },
            onDismiss = { creating = false }
        )
    }
}

/**
 * A playlist as a card on the YouTube app's You tab: its first video's picture under a thin
 * "stack" edge, with the count in a corner; an empty one is a dark tile with its icon and the
 * count. The name and the number of videos below.
 */
@Composable
private fun PlaylistCard(playlist: PlaylistSummary, onClick: () -> Unit) {
    // Outline icons on the tile, as YouTube's.
    val icon: ImageVector = when (playlist.builtIn) {
        BuiltInPlaylist.WATCH_LATER.name -> Icons.Outlined.WatchLater
        BuiltInPlaylist.LIKED.name -> Icons.Outlined.ThumbUp
        else -> Icons.AutoMirrored.Filled.PlaylistPlay
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tile = if (dark) Color(0xFF272727) else Color(0xFF4F4F4F)
    Column(
        modifier = Modifier
            .width(150.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag("library_playlist_${playlist.id}")
    ) {
        // The stack edge above the picture.
        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .fillMaxWidth()
                .height(4.dp)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
        )
        val first = playlist.firstVideoId
        if (first != null) {
            Box {
                VideoThumbnail(videoId = first, durationSec = 0, modifier = Modifier.fillMaxWidth())
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text(" ${playlist.itemCount}", style = MaterialTheme.typography.labelSmall, color = Color.White)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(tile, RoundedCornerShape(8.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                Text("${playlist.itemCount}", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
        // As the YouTube app's You tab: the name in 16 sp regular, the count in 12 sp below.
        Text(
            playlist.name,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp)
        )
        Text(
            "${playlist.itemCount} video${if (playlist.itemCount == 1) "" else "s"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

@Composable
private fun TitleBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
private fun HistoryList(
    history: List<WatchedVideo>,
    historyPaused: Boolean,
    onBack: () -> Unit,
    onOpenVideo: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onClear: () -> Unit,
    onTogglePaused: (Boolean) -> Unit,
    onClearSearches: () -> Unit,
    onDownload: (DownloadTarget) -> Unit,
    modifier: Modifier
) {
    var confirmClear by remember { mutableStateOf(false) }
    var confirmSearchClear by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize()) {
        TitleBar("History", onBack) {
            IconButton(onClick = { confirmClear = true }, enabled = history.isNotEmpty()) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "Clear history")
            }
        }
        // The whole row toggles, as Settings' switch rows do (SettingSwitchRow); the switch only
        // shows the state.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = historyPaused,
                    role = androidx.compose.ui.semantics.Role.Switch,
                    onValueChange = onTogglePaused
                )
                .testTag("history_pause_switch")
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Pause history", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified
            ) {
                FlareSwitch(checked = historyPaused, onCheckedChange = null)
            }
        }
        // Searches are kept apart from watch history, as in the YouTube apps.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Search history", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { confirmSearchClear = true }, modifier = Modifier.testTag("clear_search_history")) { Text("Clear") }
        }
        if (history.isEmpty()) {
            EmptyState(Icons.Default.History, "No history", "Videos you watch appear here.")
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(history, key = { it.videoId }) { video ->
                val target = DownloadTarget(
                    video.videoId, video.title, video.channelName, video.channelId, video.durationSec, video.isMusic,
                    isShort = video.isShort
                )
                // Play next / Add to queue (not for songs: the history cannot tell a song from a
                // music video, and songs go on through YouTube Music's own queue; nor for Shorts).
                val queueActions = queueMenuActions(target)
                VideoRow(
                    videoId = video.videoId,
                    title = video.title,
                    subtitle = listOfNotNull(
                        video.channelName.takeIf { it.isNotBlank() },
                        formatAgo(video.lastWatchedAt)
                    ).joinToString(" • "),
                    durationSec = video.durationSec,
                    progress = video.watchedFraction,
                    onClick = { onOpenVideo(video.videoId, if (video.watchedFraction < 0.9f) video.positionSec else 0) },
                    menu = queueActions + listOfNotNull(
                        MenuAction("Download", Icons.Default.Download) { onDownload(target) },
                        MenuAction("Remove from history", Icons.Default.Delete) { onDelete(video.videoId) },
                        // The history itself is not filtered (it is the person's own).
                        blockChannelAction(target, LocalVideoMenuActions.current?.blockChannel)
                    )
                )
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear watch history?") },
            text = { Text("This removes all watched videos and resume positions from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    onClear()
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
    if (confirmSearchClear) {
        AlertDialog(
            onDismissRequest = { confirmSearchClear = false },
            title = { Text("Clear search history?") },
            text = { Text("This removes your recent searches on Home and in the Music tab. Home's also go from the devices you sync with.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearSearches()
                        confirmSearchClear = false
                    },
                    modifier = Modifier.testTag("clear_search_history_confirm")
                ) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmSearchClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PlaylistDetail(
    summary: PlaylistSummary?,
    items: List<PlaylistVideo>,
    onBack: () -> Unit,
    onOpenVideo: (String, Int) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onRemove: (String) -> Unit,
    onMove: (List<PlaylistVideo>, Int, Int) -> Unit,
    onDownload: (DownloadTarget) -> Unit,
    modifier: Modifier
) {
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val editable = summary?.builtIn == null
    Column(modifier = modifier.fillMaxSize()) {
        TitleBar(summary?.name ?: "Playlist", onBack) {
            if (editable && summary != null) {
                IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, contentDescription = "Rename") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, contentDescription = "Delete playlist") }
            }
        }
        if (items.isEmpty()) {
            EmptyState(
                Icons.Default.VideoLibrary,
                "Nothing here yet",
                "Open a video and use Save to add it to this list."
            )
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(items, key = { _, item -> item.videoId }) { index, video ->
                val target = DownloadTarget(
                    video.videoId, video.title, video.channelName, video.channelId, video.durationSec,
                    isMusic = summary?.kind == "MUSIC",
                    isShort = video.isShort
                )
                // Play next / Add to queue: videos only (a music playlist's songs have YouTube
                // Music's own queue; Shorts saved or liked in the Shorts tab play there).
                val queueActions = queueMenuActions(target)
                val block = blockChannelAction(target, LocalVideoMenuActions.current?.blockChannel)
                val menu = buildList {
                    addAll(queueActions)
                    add(MenuAction("Download", Icons.Default.Download) { onDownload(target) })
                    if (index > 0) add(MenuAction("Move up", Icons.Default.ArrowUpward) { onMove(items, index, -1) })
                    if (index < items.lastIndex) add(MenuAction("Move down", Icons.Default.ArrowDownward) { onMove(items, index, 1) })
                    add(MenuAction("Remove", Icons.Default.Delete) { onRemove(video.videoId) })
                    // Playlists are not filtered (they are the person's own).
                    if (block != null) add(block)
                }
                VideoRow(
                    videoId = video.videoId,
                    title = video.title,
                    subtitle = video.channelName,
                    durationSec = video.durationSec,
                    onClick = { onOpenVideo(video.videoId, 0) },
                    menu = menu
                )
            }
        }
    }
    if (renaming && summary != null) {
        NameDialog("Rename playlist", summary.name, "Rename", onConfirm = {
            onRename(it)
            renaming = false
        }, onDismiss = { renaming = false })
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete playlist?") },
            text = { Text("The videos themselves are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirmLabel: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, singleLine = true, label = { Text("Name") })
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * "Update available" at the top of the You tab: the newer build on GitHub, what changed (its
 * commit line), and Update / Later. Update downloads it with Android's DownloadManager (how far
 * it got; Cancel and the browser while Android holds it back) and checks it; the card then says
 * what to tap, and where not (the Downloads list), and its button opens the Files app at the
 * download (Android 8+; the file itself on Android 7), where Android's installer is started
 * (update/AppUpdater.kt, UpdateInstallRule). When the app cannot finish (the download failed or
 * was refused, nothing opened), the card says why and offers Try again and "Download in browser
 * instead" ([UpdateFallbackRule]); the browser link also stays beside a ready download.
 */
@Composable
internal fun UpdateCard(
    state: com.example.update.UpdateUiState,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onBrowser: () -> Unit = {}
) {
    val latest = state.latest ?: return
    androidx.compose.material3.Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("update_card")
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                Icon(
                    androidx.compose.material.icons.Icons.Default.SystemUpdate,
                    contentDescription = null,
                    modifier = Modifier.flareTint()
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Update available", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val day = com.example.update.UpdateRule.builtDay(latest.builtAt)
                    Text(
                        "Version ${latest.versionCode}" + (if (day.isNotEmpty()) " · $day" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val failed = state.error.isNotEmpty() && !state.busy
            val note = when {
                state.busy && state.waiting -> com.example.update.AppUpdater.WAITING_NOTE
                state.busy -> "Downloading… ${(state.progress * 100).toInt()}%"
                failed -> state.error
                state.ready -> state.readyNote
                state.sentLatest -> com.example.update.AppUpdater.BROWSER_HINT
                else -> latest.notes
            }
            if (note.isNotBlank()) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 38.dp, top = 8.dp, end = 8.dp).testTag("update_note")
                )
            }
            // Ready: where not to open it, and what Android should ask (UpdateInstallRule.readyHint).
            if (state.ready && !state.busy && !failed) {
                Text(
                    state.readyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 38.dp, top = 4.dp, end = 8.dp).testTag("update_ready_hint")
                )
            }
            // Before Update: the truth about what follows on this phone (UpdateInstallRule).
            if (!state.busy && !failed && !state.ready && !state.sentLatest) {
                Text(
                    state.beforeNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 38.dp, top = 4.dp, end = 8.dp).testTag("update_asks")
                )
            }
            // The way out when the app cannot finish, or the person's choice beside a ready
            // download; after the browser got it, it opens it again.
            if (state.offerBrowser || (state.sentLatest && !state.busy)) {
                com.example.ui.components.RowLink(
                    text = com.example.update.AppUpdater.BROWSER_ACTION,
                    onClick = onBrowser,
                    modifier = Modifier.padding(start = 38.dp, top = 4.dp).testTag("update_browser")
                )
            }
            if (state.busy) {
                if (state.waiting) {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(start = 38.dp, top = 10.dp, end = 8.dp, bottom = 10.dp)
                    )
                    // Held back (it may wait for hours): a way out.
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = onUpdate, modifier = Modifier.testTag("update_cancel")) {
                            Text(state.actionLabel, fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
                        }
                    }
                } else {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth().padding(start = 38.dp, top = 10.dp, end = 8.dp, bottom = 10.dp)
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onLater, modifier = Modifier.testTag("update_later")) {
                        Text("Later", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onUpdate, modifier = Modifier.testTag("update_now")) {
                        Text(state.actionLabel, fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
                    }
                }
            }
        }
    }
}
