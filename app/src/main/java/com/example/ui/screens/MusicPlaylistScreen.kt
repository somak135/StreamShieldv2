package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AddToQueue
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.data.PlaylistVideo
import com.example.ui.DownloadTarget
import com.example.ui.components.MenuAction
import com.example.ui.components.OverflowMenu

/**
 * What a music list screen ([MusicPlaylistScreen]) does; the activity wires the view model. The
 * songs play in YouTube Music's own queue (MusicListPlayer), so Up next, next / previous, shuffle
 * and repeat are YouTube Music's.
 */
class MusicListActions(
    /** Play the list from [start] (Play: 0; a song tapped: its place). */
    val play: (songs: List<PlaylistVideo>, start: Int) -> Unit = { _, _ -> },
    val shuffle: (songs: List<PlaylistVideo>) -> Unit = {},
    val playNext: (ids: List<String>) -> Unit = {},
    val addToQueue: (ids: List<String>) -> Unit = {},
    /** YouTube Music's radio of the list. */
    val radio: (songs: List<PlaylistVideo>) -> Unit = {},
    /** YouTube Music's radio of one song. */
    val songRadio: (videoId: String) -> Unit = {},
    /** Every song, audio only. */
    val downloadAll: (songs: List<PlaylistVideo>) -> Unit = {},
    /** One song (the quality sheet, audio pre-selected). */
    val download: (DownloadTarget) -> Unit = {},
    /** Out of this list (on Liked songs: unliked). */
    val remove: (PlaylistVideo) -> Unit = {},
    /** The Edit screen's drag: the song at from moves to to. */
    val move: (items: List<PlaylistVideo>, from: Int, to: Int) -> Unit = { _, _, _ -> },
    val toggleLike: (DownloadTarget) -> Unit = {},
    /** "Save to playlist": the app's sheet of YouTube Music playlists. */
    val saveTo: (DownloadTarget) -> Unit = {},
    /** Null on Liked songs (it cannot be renamed or deleted). */
    val rename: ((String) -> Unit)? = null,
    val delete: (() -> Unit)? = null
)

/**
 * One of the app's YouTube Music playlists, or Liked songs ([likedSongs]), over the Music tab's
 * home, laid out like a YouTube Music playlist page: the cover (the first songs' covers), the name,
 * "N songs · length", Download, Shuffle, Play and a ⋮ (Play next, Add to queue, Start radio,
 * Rename, Delete); each song plays the list from there and has its own ⋮. The pencil switches to
 * an Edit mode where songs are moved by dragging their handle (not on Liked songs, which keeps
 * the order of liking).
 */
@Composable
fun MusicPlaylistScreen(
    title: String,
    songs: List<PlaylistVideo>,
    likedIds: Set<String>,
    onBack: () -> Unit,
    actions: MusicListActions,
    modifier: Modifier = Modifier,
    likedSongs: Boolean = false
) {
    var editing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler { if (editing) editing = false else onBack() }
    val canEdit = !likedSongs && songs.size > 1

    // The Edit mode's order while a song is dragged (written when it is let go).
    val order = remember(songs) { mutableStateListOf<PlaylistVideo>().apply { addAll(songs) } }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    val currentSongs by rememberUpdatedState(songs)
    val currentOrder by rememberUpdatedState(order)
    val move by rememberUpdatedState(actions.move)
    fun endDrag() {
        val key = dragKey ?: return
        val to = currentOrder.indexOfFirst { it.videoId == key }
        if (dragFrom >= 0 && to >= 0 && to != dragFrom) move(currentSongs, dragFrom, to)
        dragKey = null
        dragFrom = -1
        dragOffset = 0f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Touches stay on this screen: the music home underneath must not get them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag("music_list")
    ) {
        LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "music_list_top") {
                Row(
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { if (editing) editing = false else onBack() }, modifier = Modifier.testTag("music_list_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (canEdit) {
                        if (editing) {
                            TextButton(onClick = { editing = false }, modifier = Modifier.testTag("music_list_done")) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(" Done")
                            }
                        } else {
                            IconButton(onClick = { editing = true }, modifier = Modifier.testTag("music_list_edit")) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit playlist")
                            }
                        }
                    }
                }
            }
            item(key = "music_list_header") {
                ListHeader(
                    title = title,
                    songs = songs,
                    likedSongs = likedSongs,
                    actions = actions,
                    onRename = if (actions.rename != null) ({ renaming = true }) else null,
                    onDelete = if (actions.delete != null) ({ confirmDelete = true }) else null
                )
            }
            if (songs.isEmpty()) {
                item(key = "music_list_empty") {
                    Text(
                        if (likedSongs) "Songs you like appear here. Use the thumb on a song's screen, or Add to liked songs in its ⋮ menu."
                        else "No songs yet. Use Save to playlist in a song's ⋮ menu in the Music tab or in YouTube Music.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp)
                    )
                }
            }
            val shown = if (editing) order else songs
            itemsIndexed(shown, key = { _, s -> s.videoId }) { index, song ->
                val dragging = editing && dragKey == song.videoId
                val target = DownloadTarget(song.videoId, song.title, song.channelName, song.channelId, song.durationSec, isMusic = true)
                val liked = song.videoId in likedIds
                Row(
                    modifier = Modifier
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                        // Not clickable while editing: the drag handle is its own control then.
                        .then(if (editing) Modifier else Modifier.clickable { actions.play(songs, index) })
                        .padding(start = 16.dp)
                        .testTag("music_list_song_$index"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Cover(songImage(song.videoId), 48.dp, RoundedCornerShape(2.dp), SONG_ZOOM)
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(song.title.ifBlank { "Song" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val line = listOf(song.channelName.trim().removeSuffix(" - Topic"), lengthText(song.durationSec))
                            .filter { it.isNotBlank() }.joinToString(" \u2022 ")
                        if (line.isNotBlank()) {
                            Text(
                                line,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (editing) {
                        Icon(
                            Icons.Default.DragHandle,
                            contentDescription = "Move",
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .size(40.dp)
                                .padding(8.dp)
                                .testTag("music_list_handle_$index")
                                .pointerInput(song.videoId) {
                                    detectDragGestures(
                                        onDragStart = {
                                            dragKey = song.videoId
                                            dragFrom = currentOrder.indexOfFirst { it.videoId == song.videoId }
                                            dragOffset = 0f
                                        },
                                        onDragEnd = { endDrag() },
                                        onDragCancel = { endDrag() },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val list = currentOrder
                                            val i = list.indexOfFirst { it.videoId == dragKey }
                                            if (i >= 0 && dragOffset > rowPx / 2 && i < list.lastIndex) {
                                                list.add(i + 1, list.removeAt(i))
                                                dragOffset -= rowPx
                                            } else if (i > 0 && dragOffset < -rowPx / 2) {
                                                list.add(i - 1, list.removeAt(i))
                                                dragOffset += rowPx
                                            }
                                        }
                                    )
                                }
                        )
                    } else {
                        val menu = buildList {
                            add(MenuAction("Play next", Icons.Default.QueuePlayNext) { actions.playNext(listOf(song.videoId)) })
                            add(MenuAction("Add to queue", Icons.Default.AddToQueue) { actions.addToQueue(listOf(song.videoId)) })
                            add(MenuAction("Start radio", Icons.Default.Sensors) { actions.songRadio(song.videoId) })
                            if (likedSongs) {
                                add(MenuAction("Remove from liked songs", Icons.Filled.ThumbUp) { actions.remove(song) })
                            } else {
                                add(MenuAction("Remove from playlist", Icons.Default.RemoveCircleOutline) { actions.remove(song) })
                                add(
                                    MenuAction(
                                        if (liked) "Remove from liked songs" else "Add to liked songs",
                                        if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp
                                    ) { actions.toggleLike(target) }
                                )
                            }
                            add(MenuAction("Download", Icons.Default.Download) { actions.download(target) })
                            add(MenuAction("Save to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) { actions.saveTo(target) })
                        }
                        OverflowMenu(menu, vertical = true, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
        }
    }

    if (renaming) {
        NameDialog("Rename playlist", title, "Rename", onConfirm = {
            actions.rename?.invoke(it)
            renaming = false
        }, onDismiss = { renaming = false })
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete playlist?") },
            text = { Text("\"$title\" will be deleted. The songs themselves are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.delete?.invoke()
                }, modifier = Modifier.testTag("music_list_delete_confirm")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ListHeader(
    title: String,
    songs: List<PlaylistVideo>,
    likedSongs: Boolean,
    actions: MusicListActions,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PlaylistCover(songs.take(4).map { it.videoId }, 200.dp, liked = likedSongs)
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 16.dp).testTag("music_list_title")
        )
        Text(
            songsLine(songs.size, songs.sumOf { it.durationSec }),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp).testTag("music_list_count")
        )
        Row(
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconButton(onClick = { actions.downloadAll(songs) }, enabled = songs.isNotEmpty(), modifier = Modifier.testTag("music_list_download")) {
                Icon(Icons.Default.Download, contentDescription = "Download")
            }
            OutlinedButton(onClick = { actions.shuffle(songs) }, enabled = songs.isNotEmpty(), modifier = Modifier.testTag("music_list_shuffle")) {
                Icon(Icons.Default.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(" Shuffle")
            }
            // Play: a large round button, as YouTube Music's.
            Button(
                onClick = { actions.play(songs, 0) },
                enabled = songs.isNotEmpty(),
                shape = CircleShape,
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.size(56.dp).testTag("music_list_play")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Play", modifier = Modifier.size(32.dp))
            }
            val ids = songs.map { it.videoId }
            val menu = buildList {
                if (ids.isNotEmpty()) {
                    add(MenuAction("Play next", Icons.Default.QueuePlayNext) { actions.playNext(ids) })
                    add(MenuAction("Add to queue", Icons.Default.AddToQueue) { actions.addToQueue(ids) })
                    add(MenuAction("Start radio", Icons.Default.Sensors) { actions.radio(songs) })
                }
                if (onRename != null) add(MenuAction("Rename", Icons.Default.Edit) { onRename() })
                if (onDelete != null) add(MenuAction("Delete playlist", Icons.Default.Delete) { onDelete() })
            }
            if (menu.isNotEmpty()) OverflowMenu(menu, vertical = true, modifier = Modifier.testTag("music_list_more"))
        }
    }
}

/**
 * A playlist's picture, as YouTube Music draws one: the first song's cover, or a 2x2 collage of
 * the first four once there are four; an empty list shows its icon.
 */
@Composable
internal fun PlaylistCover(ids: List<String>, size: Dp, liked: Boolean = false) {
    val shape = RoundedCornerShape(6.dp)
    when {
        ids.size >= 4 -> Column(modifier = Modifier.size(size).background(Color.Black, shape)) {
            ids.take(4).chunked(2).forEach { row ->
                Row {
                    row.forEach { id -> Cover(songImage(id), size / 2, RoundedCornerShape(0.dp), SONG_ZOOM) }
                }
            }
        }
        ids.isNotEmpty() -> Cover(songImage(ids.first()), size, shape, SONG_ZOOM)
        else -> Box(
            modifier = Modifier.size(size).aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh, shape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (liked) Icons.Default.Favorite else Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size / 3)
            )
        }
    }
}

/** "1 song", "12 songs · 48 min", "60 songs · 3 hr 5 min". */
internal fun songsLine(count: Int, totalSec: Int): String {
    val songs = if (count == 1) "1 song" else "$count songs"
    if (totalSec <= 0) return songs
    val minutes = (totalSec + 30) / 60
    val length = when {
        minutes < 1 -> "$totalSec sec"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} hr"
        else -> "${minutes / 60} hr ${minutes % 60} min"
    }
    return "$songs \u2022 $length"
}

private fun lengthText(sec: Int): String {
    if (sec <= 0) return ""
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
}

/** YouTube Music's list rows: 64 dp, a 48 dp cover. */
private val ROW_HEIGHT = 64.dp
