package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.FeedItemEntity
import com.example.data.FeedKind
import com.example.data.GoneRule
import com.example.data.SubscriptionEntity
import com.example.data.WatchEntryEntity
import com.example.data.formatAgo
import com.example.data.formatCount
import com.example.ui.DownloadTarget
import com.example.ui.FeedRefreshState
import com.example.ui.SubChip
import com.example.ui.SubscriptionChips
import com.example.ui.components.ChannelAvatar
import com.example.ui.components.ChipRow
import com.example.ui.components.LocalChannelAvatars
import com.example.ui.components.EmptyState
import com.example.ui.components.FeedVideoCard
import com.example.ui.components.rememberTabListState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.BrandAccent
import kotlinx.coroutines.launch

/**
 * Local subscriptions: channel row (tap = channel page, long-press = star / unsubscribe; starred
 * channels come first, get a boost in Home's "For you" and can have upload alerts), YouTube-like
 * chips (All, Today, Videos, Shorts while "Hide Shorts" is off, Live, Unwatched, Continue
 * watching; [SubscriptionChips]) and the chronological feed built from each channel's feeds. A
 * channel gone from YouTube ([GoneRule]) shows "Unavailable" and a notice that offers Unsubscribe.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SubscriptionsScreen(
    subscriptions: List<SubscriptionEntity>,
    starred: Set<String>,
    feed: List<FeedItemEntity>,
    refreshState: FeedRefreshState,
    onRefresh: () -> Unit,
    onImport: () -> Unit,
    onOpenChannel: (channelId: String) -> Unit,
    onUnsubscribe: (channelId: String) -> Unit,
    onToggleStar: (channelId: String) -> Unit,
    onOpenVideo: (videoId: String) -> Unit,
    onDownload: (DownloadTarget) -> Unit,
    modifier: Modifier = Modifier,
    /** "Hide Shorts": [feed] has none, and there is no Shorts chip. */
    hideShorts: Boolean = true,
    /** Watch rows of the feed's videos, by id (Unwatched, Continue watching, progress bars). */
    watch: Map<String, WatchEntryEntity> = emptyMap(),
    /** New upload alerts are on: starring also brings alerts. */
    alertsOn: Boolean = false,
    /** A gone channel's notice was dismissed. */
    onDismissGone: (channelId: String) -> Unit = {}
) {
    var confirmUnsubscribe by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    // Saved with the tab (TabScroll): the chip stays when another tab was shown.
    var chipName by rememberSaveable { mutableStateOf(SubChip.ALL.name) }
    val chips = remember(hideShorts) { SubscriptionChips.chips(hideShorts) }
    val chip = SubscriptionChips.shown(chipName, hideShorts)
    val shown = remember(chip, feed, watch) { SubscriptionChips.filter(chip, feed, watch, System.currentTimeMillis()) }
    // Starred channels first, otherwise as before.
    val ordered = remember(subscriptions, starred) { subscriptions.sortedByDescending { it.channelId in starred } }
    val goneNotices = remember(subscriptions) { subscriptions.filter { it.isGone && it.goneNotifiedAt == 0L } }
    val listState = rememberTabListState()
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Subscriptions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onImport, modifier = Modifier.testTag("subscriptions_import")) {
                Icon(Icons.Default.FileUpload, contentDescription = "Import from Google Takeout")
            }
            if (refreshState.running) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
                Spacer12()
            } else {
                IconButton(onClick = onRefresh, enabled = subscriptions.isNotEmpty(), modifier = Modifier.testTag("subscriptions_refresh")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                }
            }
        }
        refreshState.lastMessage?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = AmberWarning,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        if (subscriptions.isEmpty()) {
            EmptyState(
                icon = Icons.Default.Subscriptions,
                title = "No subscriptions",
                message = "Subscriptions are stored on this phone only (no Google account). Open a video and tap " +
                    "Save → Subscribe, or import the subscriptions.csv from Google Takeout (YouTube and YouTube Music data)."
            ) {
                OutlinedButton(onClick = onImport) { Text("Import subscriptions.csv") }
            }
            return@Column
        }

        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (goneNotices.isNotEmpty()) {
                item(key = "gone_notices") {
                    Column(modifier = Modifier.padding(top = 4.dp)) {
                        goneNotices.forEach { sub ->
                            GoneNotice(
                                sub = sub,
                                onUnsubscribe = { confirmUnsubscribe = sub },
                                onDismiss = { onDismissGone(sub.channelId) }
                            )
                        }
                    }
                }
            }
            item(key = "channels") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(ordered, key = { it.channelId }) { sub ->
                        val isStarred = sub.channelId in starred
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(68.dp)
                                .combinedClickable(
                                    onClick = { onOpenChannel(sub.channelId) },
                                    onLongClick = { menuFor = sub.channelId }
                                )
                                .testTag("subscription_channel_${sub.channelId}")
                        ) {
                            Box {
                                ChannelAvatar(sub.name, imageUrl = LocalChannelAvatars.current[sub.channelId].orEmpty())
                                if (isStarred) {
                                    Icon(
                                        Icons.Default.Star,
                                        contentDescription = "Starred",
                                        tint = BrandAccent,
                                        modifier = Modifier.align(Alignment.TopEnd).size(16.dp)
                                    )
                                }
                                DropdownMenu(expanded = menuFor == sub.channelId, onDismissRequest = { menuFor = null }) {
                                    val unsubscribe: @Composable () -> Unit = {
                                        DropdownMenuItem(
                                            text = { Text("Unsubscribe") },
                                            leadingIcon = { Icon(Icons.Default.PersonRemove, contentDescription = null) },
                                            onClick = {
                                                menuFor = null
                                                confirmUnsubscribe = sub
                                            }
                                        )
                                    }
                                    // A gone channel: Unsubscribe is what is left to do.
                                    if (sub.isGone) unsubscribe()
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when {
                                                    isStarred -> "Remove star"
                                                    alertsOn -> "Star (For you and alerts)"
                                                    else -> "Star (more in For you)"
                                                }
                                            )
                                        },
                                        leadingIcon = { Icon(if (isStarred) Icons.Default.StarBorder else Icons.Default.Star, contentDescription = null) },
                                        onClick = {
                                            menuFor = null
                                            onToggleStar(sub.channelId)
                                        }
                                    )
                                    if (!sub.isGone) unsubscribe()
                                }
                            }
                            Text(
                                sub.name.ifBlank { "Channel" },
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                color = when {
                                    sub.isGone -> MaterialTheme.colorScheme.error
                                    sub.stale -> AmberWarning
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.padding(top = 4.dp)
                            )
                            if (sub.isGone) {
                                Text(
                                    "Unavailable",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("subscription_unavailable")
                                )
                            }
                        }
                    }
                }
            }
            item(key = "chips") {
                ChipRow(
                    titles = chips.map { it.title },
                    selected = chips.indexOf(chip),
                    onSelect = { i ->
                        chipName = chips[i].name
                        // The new list starts under the chips (as YouTube's), not wherever the last one was.
                        val chipsIndex = if (goneNotices.isNotEmpty()) 2 else 1
                        if (listState.firstVisibleItemIndex > chipsIndex) scope.launch { listState.scrollToItem(chipsIndex) }
                    },
                    modifier = Modifier.testTag("subscriptions_chips")
                )
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (refreshState.running && feed.isEmpty()) "Loading latest uploads…" else SubscriptionChips.emptyText(chip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp).testTag("subscriptions_empty")
                    )
                }
            }
            items(shown, key = { it.videoId }) { item ->
                // Full-width cards as in the YouTube app's Subscriptions (and Home); their ⋮ sheet
                // has Watch later, playlists, download and share.
                val ago = formatAgo(item.publishedAt)
                FeedVideoCard(
                    videoId = item.videoId,
                    title = item.title,
                    channelName = item.channelName,
                    meta = listOfNotNull(
                        item.channelName.takeIf { it.isNotBlank() },
                        item.viewCount.takeIf { it > 0 }?.let { "${formatCount(it)} views" },
                        // A past stream, as YouTube writes it.
                        ago.takeIf { it.isNotBlank() }?.let { if (item.kind == FeedKind.LIVE) "Streamed $it" else it }
                    ).joinToString(" · "),
                    durationSec = 0,
                    onClick = { onOpenVideo(item.videoId) },
                    onChannelClick = item.channelId.takeIf { it.startsWith("UC") }?.let { id -> { onOpenChannel(id) } },
                    channelId = item.channelId,
                    isShort = item.isShort,
                    progress = SubscriptionChips.progress(watch[item.videoId])
                )
            }
        }
    }

    confirmUnsubscribe?.let { sub ->
        AlertDialog(
            onDismissRequest = { confirmUnsubscribe = null },
            title = { Text("Unsubscribe?") },
            text = { Text("Remove ${sub.name.ifBlank { "this channel" }} and its videos from your feed.") },
            confirmButton = {
                TextButton(onClick = {
                    onUnsubscribe(sub.channelId)
                    confirmUnsubscribe = null
                }, modifier = Modifier.testTag("unsubscribe_confirm")) { Text("Unsubscribe") }
            },
            dismissButton = { TextButton(onClick = { confirmUnsubscribe = null }) { Text("Cancel") } }
        )
    }
}

/** "<Name> no longer exists on YouTube", with Unsubscribe and a close button (it stays until one is used). */
@Composable
private fun GoneNotice(sub: SubscriptionEntity, onUnsubscribe: () -> Unit, onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp)
            .testTag("gone_notice_${sub.channelId}")
    ) {
        Icon(
            Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp)
        )
        Text(
            GoneRule.noticeText(sub.name, sub.goneText),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(start = 12.dp)
        )
        TextButton(onClick = onUnsubscribe, modifier = Modifier.testTag("gone_notice_unsubscribe")) { Text("Unsubscribe") }
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("gone_notice_dismiss")) {
            Icon(Icons.Default.Close, contentDescription = "Dismiss")
        }
    }
}

@Composable
private fun Spacer12() {
    androidx.compose.foundation.layout.Spacer(modifier = Modifier.width(12.dp).height(1.dp))
}
