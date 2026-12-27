package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import android.graphics.Bitmap
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.platform.LocalContext
import com.example.data.thumbnailUrl
import com.example.download.OfflineStorage
import com.example.service.SongCover
import java.io.File
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ai.AskPrompts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import com.example.data.SleepRule
import com.example.data.VideoQuality
import com.example.data.durationLabel
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.NotInterested
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PlaylistSummary
import com.example.data.WebVideoState
import com.example.ui.CurrentVideoActions
import com.example.ui.SLEEP_END_OF_VIDEO
import com.example.ui.screens.NameDialog
import com.example.ui.screens.SONG_ZOOM
import com.example.ui.screens.songImage

/**
 * Card above the bottom navigation while a video is loaded in the (hidden) player page. Floats
 * like the YouTube app's mini-player (its values: 8 dp from the edges, 8 dp corners, 2 dp
 * shadow), with the progress line along its bottom edge.
 */
@Composable
fun MiniPlayer(
    video: WebVideoState,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** While the sleep timer runs ("23 min" / "end"), shown under the title; a tap opens it. */
    sleepLabel: String = "",
    onSleepClick: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            .testTag("mini_player")
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpand)
                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MiniPlayerPicture(video)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(video.title.ifBlank { "Playing" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sleepLabel.isNotBlank()) {
                        Row(
                            modifier = Modifier.clickable(onClick = onSleepClick).testTag("mini_player_sleep"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                            Text(
                                " " + sleepText(sleepLabel, video.isMusic),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    } else {
                        Text(
                            video.channel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onTogglePlay, modifier = Modifier.testTag("mini_player_toggle")) {
                    Icon(if (video.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (video.isPlaying) "Pause" else "Play")
                }
                IconButton(onClick = onNext, modifier = Modifier.testTag("mini_player_next")) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next")
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("mini_player_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            val duration = video.bestDurationSec
            if (duration > 0) {
                LinearProgressIndicator(
                    progress = { (video.positionSec.toFloat() / duration).coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    drawStopIndicator = {},
                    gapSize = 0.dp,
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }
        }
    }
}

/**
 * The mini-player's picture: a song's square cover (48 dp, as the YouTube Music app's
 * mini-player), else the video's 16:9 thumbnail. A download (the downloads player) shows its
 * saved picture, so it is there offline too ([miniPlayerPicture]).
 */
@Composable
private fun MiniPlayerPicture(video: WebVideoState) {
    val model = rememberMiniPlayerPicture(video)
    // Only YouTube's 4:3 hqdefault has bars to zoom past; the saved picture (16:9) and the cover
    // (square) are centred by Crop alone.
    val zoom = if (model == songImage(video.videoId)) SONG_ZOOM else 1f
    val square = video.isMusicPage || (video.isOffline && video.isSong)
    Box(
        modifier = (if (square) Modifier.size(48.dp) else Modifier.width(96.dp).aspectRatio(16f / 9f))
            .clip(RoundedCornerShape(if (square) 4.dp else 8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(if (square) "mini_player_cover" else "mini_player_thumbnail")
    ) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                }
        )
    }
}

/**
 * [miniPlayerPicture] for [video], kept up to date: a download's saved file is looked for off the
 * main thread (once per download; an empty file does not count), and when there is none, the song
 * cover is taken as soon as [SongCover] keeps it (it loads for the notification, often after the
 * bar is drawn).
 */
@Composable
internal fun rememberMiniPlayerPicture(video: WebVideoState): Any {
    val context = LocalContext.current
    val id = video.videoId
    val offline = video.isOffline && id.isNotBlank()
    // Keyed by the id it was looked for: produceState keeps the last value when its keys change,
    // and the previous download's file must not show for the next one meanwhile.
    val found by produceState<Pair<String, File?>?>(null, id, offline) {
        value = id to if (offline) {
            withContext(Dispatchers.IO) {
                File(OfflineStorage.thumbnailPath(context, id)).takeIf { it.isFile && it.length() > 0 }
            }
        } else {
            null
        }
    }
    val saved = found?.takeIf { it.first == id }?.second
    val wantsCover = offline && saved == null
    // SongCover is not Compose state: each cover it keeps for this song bumps a count, which
    // reads the cover again below.
    val coversKept by produceState(0, id, wantsCover) {
        if (!wantsCover) return@produceState
        // Runs on SongCover's thread; a State may be written from any thread.
        val listener: (String) -> Unit = { kept -> if (kept == id) value += 1 }
        SongCover.addListener(listener)
        // A cover kept between the first read and the listener's start.
        value += 1
        awaitDispose { SongCover.removeListener(listener) }
    }
    val cover = if (wantsCover && coversKept >= 0) SongCover.sessionBitmapFor(id) else null
    return miniPlayerPicture(video, saved, cover)
}

/**
 * What the mini-player's picture loads for [video]: for a download, its [savedFile] (kept on the
 * phone), else the song cover already loaded for the notification ([cover]); else YouTube's
 * thumbnail (a song on YouTube Music's page: the 4:3 one the Music tab zooms into).
 */
internal fun miniPlayerPicture(video: WebVideoState, savedFile: File?, cover: Bitmap?): Any = when {
    video.isOffline && savedFile != null -> savedFile
    video.isOffline && cover != null -> cover
    video.isMusicPage -> songImage(video.videoId)
    else -> thumbnailUrl(video.videoId)
}

/** "Pauses in 23 min" / "Pauses at the end of this song" from the view model's sleep label. */
fun sleepText(label: String, music: Boolean): String = when {
    label.isBlank() -> "Off"
    label == "end" -> "Pauses at the end of this ${if (music) "song" else "video"}"
    else -> "Pauses in $label"
}

/** The sleep timer, as in the apps: pause after a while, or at the end of what is playing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(label: String, music: Boolean, onSelect: (minutes: Int) -> Unit, onDismiss: () -> Unit) {
    // In its rows' colour, as the speed sheet (Material's sheet is a shade darker than list rows).
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                "Sleep timer",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Text(
                sleepText(label, music),
                style = MaterialTheme.typography.bodySmall,
                color = if (label.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            listOf(15, 30, 45, 60).forEach { m ->
                ListItem(
                    headlineContent = { Text(if (m == 60) "1 hour" else "$m minutes") },
                    leadingContent = { Icon(Icons.Default.Bedtime, contentDescription = null) },
                    modifier = Modifier.clickable { onSelect(m) }.testTag("sleep_$m")
                )
            }
            ListItem(
                headlineContent = { Text("End of this ${if (music) "song" else "video"}") },
                leadingContent = { Icon(Icons.Default.Bedtime, contentDescription = null) },
                modifier = Modifier.clickable { onSelect(SLEEP_END_OF_VIDEO) }.testTag("sleep_end")
            )
            if (label.isNotBlank()) {
                ListItem(
                    headlineContent = { Text("Turn off") },
                    leadingContent = { Icon(Icons.Default.TimerOff, contentDescription = null) },
                    modifier = Modifier.clickable { onSelect(0) }.testTag("sleep_off")
                )
            }
        }
    }
}

/**
 * "Ask if I'm still watching" (Settings → Playback): off, or how long without a touch before the
 * app asks ([SleepRule.STILL_WATCHING_CHOICES]). Looks like [SleepTimerSheet]; the current choice
 * is bold with a check mark. [onSelect] runs at once, then the sheet slides away and calls
 * [onDismiss].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StillWatchingSheet(minutes: Int, onSelect: (minutes: Int) -> Unit, onDismiss: () -> Unit) {
    // Opened fully: half open, the longest choices would be below the edge.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        // Scrolls on a short (landscape) screen.
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Ask if I'm still watching",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Text(
                // Short, as Settings is: the details (headset buttons count; with the screen off it
                // can't ask, so it just pauses) are in SleepRule's KDoc.
                "Asks after this long without a touch. With no answer in a minute, playback pauses " +
                    "(also with the screen off).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            SleepRule.STILL_WATCHING_CHOICES.forEach { m ->
                val selected = m == minutes
                ListItem(
                    headlineContent = {
                        Text(durationLabel(m, long = true), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    },
                    leadingContent = {
                        Icon(if (m == 0) Icons.Default.TimerOff else Icons.Default.Timer, contentDescription = null)
                    },
                    // The row is a selectable radio button, so TalkBack already says "selected".
                    trailingContent = if (selected) {
                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.flareTint()) }
                    } else null,
                    modifier = Modifier
                        .selectable(selected = selected, role = Role.RadioButton) {
                            onSelect(m)
                            // Slide away with the sheet's own animation, as YouTube's menus do.
                            scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
                        }
                        .testTag("still_watching_choice_$m")
                )
            }
        }
    }
}

/**
 * Settings → Ask → Language: the language Ask writes in, by its English name with its own name
 * under it. Another language can still be asked for in the chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskLanguageSheet(language: String, onSelect: (name: String) -> Unit, onDismiss: () -> Unit) {
    // Opened fully, and scrolled to the chosen one, as the list is longer than the screen.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val chosen = AskPrompts.LANGUAGES.indexOfFirst { it.name == language }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (chosen - 2).coerceAtLeast(0))
    // The sheet in the list's own colour (Material's sheet is a shade darker than its rows).
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Text(
            "Ask's language",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Text(
            "Answers and suggestions are written in it, whatever the video's language. To switch, ask in the chat.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )
        // At most 60% of the screen: the list scrolls inside, and the page behind stays in view.
        val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
        LazyColumn(state = list, modifier = Modifier.heightIn(max = maxHeight).padding(bottom = 24.dp).testTag("ask_language_list")) {
            items(AskPrompts.LANGUAGES, key = { it.name }) { lang ->
                val selected = lang.name == language
                ListItem(
                    headlineContent = { Text(lang.name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                    supportingContent = if (lang.native != lang.name) {
                        { Text(lang.native) }
                    } else null,
                    // The row is a selectable radio button, so TalkBack already says "selected".
                    trailingContent = if (selected) {
                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.flareTint()) }
                    } else null,
                    modifier = Modifier
                        .selectable(selected = selected, role = Role.RadioButton) {
                            onSelect(lang.name)
                            scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
                        }
                        .testTag("ask_language_${lang.name}")
                )
            }
        }
    }
}

/**
 * Settings → Playback → Video quality: one list for Wi-Fi and one for mobile data
 * ([VideoQuality]), as YouTube's own quality preferences have. A choice applies at once and the
 * sheet stays open for the other list (Back or a swipe closes it); the chosen one is bold with a
 * check mark, as in [StillWatchingSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoQualitySheet(
    wifi: VideoQuality,
    mobile: VideoQuality,
    onSelect: (wifi: Boolean, quality: VideoQuality) -> Unit,
    onDismiss: () -> Unit
) {
    // Opened fully: half open, the mobile data list would be below the edge.
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        // Scrolls on a short (landscape) screen.
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("video_quality_sheet")) {
            Text(
                "Playback quality",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Text(
                "Videos play in this quality at most: lower when a video does not have it or the " +
                    "connection is too slow for it. While only the sound plays, they drop to the lowest " +
                    "to save data and battery.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            VideoQualityChoices("On Wi-Fi", null, VideoQuality.WIFI_CHOICES, wifi, "wifi") { onSelect(true, it) }
            VideoQualityChoices(
                "On mobile data",
                "Also a phone's hotspot and Wi-Fi set as metered",
                VideoQuality.MOBILE_CHOICES,
                mobile,
                "mobile"
            ) { onSelect(false, it) }
        }
    }
}

/** One of [VideoQualitySheet]'s lists: a heading, an optional note and the choices as radio rows. */
@Composable
private fun VideoQualityChoices(
    title: String,
    note: String?,
    choices: List<VideoQuality>,
    selected: VideoQuality,
    tag: String,
    onSelect: (VideoQuality) -> Unit
) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)
    )
    if (note != null) {
        Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
    }
    Column(modifier = Modifier.selectableGroup().padding(top = 4.dp)) {
        choices.forEach { q ->
            val chosen = q == selected
            // The row is a selectable radio button, so TalkBack already says "selected".
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = chosen, role = Role.RadioButton) { onSelect(q) }
                    .padding(horizontal = 20.dp)
                    .testTag("video_quality_${tag}_${q.key}")
            ) {
                Text(
                    if (q == VideoQuality.AUTO) "Auto (YouTube chooses)" else q.label,
                    fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.weight(1f)
                )
                if (chosen) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.flareTint())
            }
        }
    }
}

/** Library actions for the video open in the player (YouTube's own buttons need a login). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoActionsSheet(
    actions: CurrentVideoActions,
    playlists: List<PlaylistSummary>,
    onDismiss: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleWatchLater: () -> Unit,
    onTogglePlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onToggleNotInterested: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    /** The video's channel is blocked (Settings → Filters); the video itself plays. */
    channelBlocked: Boolean = false,
    /** "Block channel" / undo; null: not offered. */
    onToggleBlockChannel: (() -> Unit)? = null
) {
    var creating by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        LazyColumn(modifier = Modifier.padding(bottom = 24.dp)) {
            item {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text(actions.title.ifBlank { "This video" }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (actions.channelName.isNotBlank()) {
                        Text(actions.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                ActionRow(
                    icon = Icons.Default.Subscriptions,
                    label = if (actions.subscribed) "Unsubscribe from ${actions.channelName.ifBlank { "channel" }}"
                    else "Subscribe to ${actions.channelName.ifBlank { "channel" }}",
                    highlighted = actions.subscribed,
                    enabled = actions.channelId.isNotBlank(),
                    onClick = onToggleSubscribe,
                    testTag = "action_subscribe"
                )
            }
            item {
                ActionRow(
                    icon = if (actions.liked) Icons.Default.ThumbUp else Icons.Outlined.ThumbUp,
                    label = if (actions.liked) "Liked" else "Like",
                    highlighted = actions.liked,
                    onClick = onToggleLike,
                    testTag = "action_like"
                )
            }
            item {
                ActionRow(
                    icon = if (actions.inWatchLater) Icons.Default.WatchLater else Icons.Outlined.WatchLater,
                    label = if (actions.inWatchLater) "In Watch later" else "Save to Watch later",
                    highlighted = actions.inWatchLater,
                    onClick = onToggleWatchLater,
                    testTag = "action_watch_later"
                )
            }
            item {
                ActionRow(icon = Icons.Default.Download, label = "Download", onClick = onDownload, testTag = "action_download")
            }
            item {
                ActionRow(icon = Icons.Default.Share, label = "Share", onClick = onShare, testTag = "action_share")
            }
            item {
                ActionRow(
                    icon = Icons.Default.NotInterested,
                    label = if (actions.notInterested) "Marked not interested (undo)" else "Not interested",
                    highlighted = actions.notInterested,
                    onClick = onToggleNotInterested,
                    testTag = "action_not_interested"
                )
            }
            if (onToggleBlockChannel != null) {
                item {
                    ActionRow(
                        icon = Icons.Default.PersonOff,
                        label = if (channelBlocked) "Channel blocked (undo)" else "Block channel",
                        highlighted = channelBlocked,
                        enabled = actions.channelId.isNotBlank() || actions.channelName.isNotBlank(),
                        onClick = onToggleBlockChannel,
                        testTag = "action_block_channel"
                    )
                }
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(modifier = Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null)
                    Text("  Save to playlist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { creating = true }) { Icon(Icons.Default.Add, contentDescription = "New playlist") }
                }
            }
            items(playlists.filter { it.builtIn == null }, key = { it.id }) { playlist ->
                val inList = playlist.id in actions.playlistIds
                ListItem(
                    headlineContent = { Text(playlist.name) },
                    leadingContent = {
                        Icon(if (inList) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, contentDescription = null, tint = if (inList) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    modifier = Modifier.clickable { onTogglePlaylist(playlist.id) }
                )
            }
        }
    }
    if (creating) {
        NameDialog("New playlist", "", "Create", onConfirm = {
            onCreatePlaylist(it)
            creating = false
        }, onDismiss = { creating = false })
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    highlighted: Boolean = false,
    enabled: Boolean = true
) {
    ListItem(
        headlineContent = {
            Text(
                label,
                color = if (!enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                // Monochrome: the state also shows in the weight (and the filled icon, the label's words).
                fontWeight = if (highlighted && enabled) FontWeight.Medium else null
            )
        },
        leadingContent = { Icon(icon, contentDescription = null, tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = Modifier
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    )
}
