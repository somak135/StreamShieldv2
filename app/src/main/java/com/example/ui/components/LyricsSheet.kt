package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lyrics.LyricLine
import com.example.lyrics.LyricsStatus
import com.example.lyrics.LyricsUiState
import kotlinx.coroutines.delay

/** What the sheet says when there are no lines to show. */
object LyricsTexts {
    const val LOADING = "Looking for lyrics…"
    const val NONE = "No lyrics for this song"
    const val NO_CONNECTION = "Lyrics need a connection"
    const val FAILED = "Couldn't load lyrics"
    const val BUSY = "LRCLIB is busy. Try again in a minute."
    const val INSTRUMENTAL = "Instrumental"
    const val TRY_AGAIN = "Try again"
    const val CLOSE = "Close lyrics"
    const val BUTTON = "Lyrics"
}

/** Lyrics are always drawn light on black, as in YouTube Music (whose site and app are dark only). */
private val SheetBlack = Color(0xFF000000)
private const val DIM = 0.42f
/** After the user scrolls the lines by hand, they follow the song again this much later. */
private const val FOLLOW_AGAIN_MS = 3_000L

/**
 * The Lyrics sheet, after YouTube Music's lyrics screen (its layout comes from YouTube's server,
 * so only the look is followed: large bold lines, the line being sung bright and the others
 * dimmed, the list keeping that line about a third from the top, the provider credited under
 * the lines). Synced lines can be tapped to play from there; plain lyrics are just text. A header
 * names the song, with play/pause (the sheet covers the player's own controls) and a close
 * button. Lies over the player and takes every touch; Back closes it.
 *
 * [line]: the line playing (-1: none yet), from the page (YouTube Music) or the player
 * (downloads), never computed here.
 */
@Composable
fun LyricsSheet(
    state: LyricsUiState,
    line: Int,
    isPlaying: Boolean,
    onClose: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SheetBlack)
            // Touches stay on the sheet: the page or player underneath must not get them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag("lyrics_sheet")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("lyrics_close")) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = LyricsTexts.CLOSE, tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    state.title.ifBlank { LyricsTexts.BUTTON },
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (state.artist.isNotBlank()) {
                    Text(
                        state.artist,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.testTag("lyrics_play_pause")) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White
                )
            }
        }
        val lyrics = state.lyrics
        when {
            state.status == LyricsStatus.FOUND && lyrics != null && lyrics.instrumental -> Message(LyricsTexts.INSTRUMENTAL, credit = lyrics.credit)
            state.status == LyricsStatus.FOUND && lyrics != null && lyrics.lines.isNotEmpty() ->
                Lines(lyrics.lines, lyrics.synced, if (lyrics.synced) line else -1, lyrics.credit, onSeek)
            state.status == LyricsStatus.LOADING -> Loading()
            state.status == LyricsStatus.NO_CONNECTION -> Message(LyricsTexts.NO_CONNECTION, onRetry = onRetry)
            state.status == LyricsStatus.FAILED -> Message(LyricsTexts.FAILED, onRetry = onRetry)
            state.status == LyricsStatus.BUSY -> Message(LyricsTexts.BUSY, onRetry = onRetry)
            else -> Message(LyricsTexts.NONE)
        }
    }
}

@Composable
private fun Loading() {
    Column(
        modifier = Modifier.fillMaxSize().padding(bottom = 56.dp).testTag("lyrics_loading"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
        Spacer(modifier = Modifier.height(16.dp))
        Text(LyricsTexts.LOADING, color = Color.White.copy(alpha = 0.7f), fontSize = 16.sp)
    }
}

@Composable
private fun Message(text: String, onRetry: (() -> Unit)? = null, credit: String = "") {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = 56.dp).testTag("lyrics_message"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onRetry, modifier = Modifier.testTag("lyrics_retry")) {
                Text(LyricsTexts.TRY_AGAIN, color = Color.White, fontSize = 16.sp)
            }
        }
        if (credit.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(credit, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun Lines(lines: List<LyricLine>, synced: Boolean, line: Int, credit: String, onSeek: (Long) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val listState = rememberLazyListState()
        val dragged by listState.interactionSource.collectIsDraggedAsState()
        // Scrolled by hand: the lines stay where the user put them, then follow again.
        var held by remember { mutableStateOf(false) }
        LaunchedEffect(dragged) {
            if (dragged) {
                held = true
            } else if (held) {
                delay(FOLLOW_AGAIN_MS)
                held = false
            }
        }
        val anchorPx = with(LocalDensity.current) { (maxHeight * 0.3f).roundToPx() }
        var placed by remember(lines) { mutableStateOf(false) }
        LaunchedEffect(lines, line, held) {
            if (!synced || held || line < 0) return@LaunchedEffect
            // The first time at once (the sheet just opened mid-song), then smoothly.
            if (!placed) listState.scrollToItem(line, -anchorPx) else listState.animateScrollToItem(line, -anchorPx)
            placed = true
        }
        LazyColumn(
            state = listState,
            // Room below the last line, so it can come up to the current-line position.
            contentPadding = PaddingValues(top = 16.dp, bottom = maxHeight * 0.5f),
            modifier = Modifier.fillMaxSize().testTag("lyrics_lines")
        ) {
            itemsIndexed(lines) { index, item ->
                if (synced) {
                    SyncedLine(item, current = index == line, onClick = { onSeek(item.startMs) }, index = index)
                } else if (item.text.isEmpty()) {
                    Spacer(modifier = Modifier.height(20.dp))
                } else {
                    Text(
                        item.text,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
                    )
                }
            }
            if (credit.isNotBlank()) {
                item {
                    Text(
                        credit,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp).testTag("lyrics_credit")
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncedLine(item: LyricLine, current: Boolean, index: Int, onClick: () -> Unit) {
    val alpha by animateFloatAsState(if (current) 1f else DIM, tween(250), label = "lyricLine")
    Text(
        if (item.isGap) "♪" else item.text,
        color = Color.White,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Play from this line",
                onClick = onClick
            )
            .graphicsLayer { this.alpha = alpha }
            .padding(horizontal = 24.dp, vertical = 10.dp)
            .testTag("lyrics_line_$index")
    )
}
