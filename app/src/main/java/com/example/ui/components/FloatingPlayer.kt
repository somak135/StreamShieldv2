package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.WebVideoState
import kotlin.math.roundToInt

/**
 * The live floating mini-player, like the YouTube app's: when a video page is minimized, the
 * player page itself shrinks into a card at the bottom right, cropped to the video (which sits at
 * the top 16:9 of the page, shield.js WATCH_TOP_CSS), and keeps playing there. These are the
 * geometry and the controls drawn over it; MainActivity animates between the full page (progress
 * 0) and the card (progress 1). Sizes are the YouTube app's (8 dp inset and corners).
 */
object FloatingPlayer {
    /** Card width as a share of the screen width (the YouTube app's is about half). */
    const val WIDTH_FRACTION = 0.48f
    val MAX_WIDTH = 360.dp
    val INSET = 8.dp
    val CORNER = 8.dp
    /** The app's bottom navigation bar (56 dp and its 0.5 dp divider), which the card sits above. */
    val BOTTOM_BAR = 56.5.dp
    /** The player screen's loading-bar slot above the page (BrowserScreen). */
    val PAGE_TOP = 2.dp

    /**
     * Where the video is on the player page, in the page layer's own coordinates: m.youtube's
     * player is as wide as the page and 16:9, but never taller than the page area under the
     * loading slot ([pageAreaHeight], the WebView's height; 0: not known yet). Sideways the page
     * is wider than 16:9 of its height, so the player fills the page area's height and the 16:9
     * picture sits in its middle (the rest is black bars): the card shows that middle.
     */
    fun videoRect(pageWidth: Float, pageAreaHeight: Float, pageTop: Float): Rect {
        val box = if (pageAreaHeight > 0f) minOf(pageWidth * 9f / 16f, pageAreaHeight) else pageWidth * 9f / 16f
        val width = minOf(pageWidth, box * 16f / 9f)
        val height = width * 9f / 16f
        val left = (pageWidth - width) / 2f
        val top = pageTop + (box - height) / 2f
        return Rect(left, top, left + width, top + height)
    }

    /**
     * The card is never taller than this share of the screen area: sideways the screen is low,
     * and a card as wide as upright (360 dp) covered half of it, up to Home's chips.
     */
    const val MAX_HEIGHT_FRACTION = 0.3f

    /** Where the card sits, in the coordinates of the screen area the player page fills. */
    fun cardRect(containerWidth: Float, containerHeight: Float, density: Density, tabsShown: Boolean = true): Rect = with(density) {
        val width = minOf(containerWidth * WIDTH_FRACTION, MAX_WIDTH.toPx(), containerHeight * MAX_HEIGHT_FRACTION * 16f / 9f)
        val height = width * 9f / 16f
        val right = containerWidth - INSET.toPx()
        // Over the bottom tabs; at the bottom while a screen (the search) has hidden them.
        val bottom = containerHeight - (if (tabsShown) BOTTOM_BAR.toPx() else 0f) - INSET.toPx()
        Rect(right - width, bottom - height, right, bottom)
    }

    /**
     * A swipe sends the card away (closes it) past these shares of its size: down, or sideways
     * either way. Shorter swipes spring back.
     */
    const val DISMISS_DOWN = 0.5f
    const val DISMISS_SIDEWAYS = 0.35f

    /** True if a card swiped by [drag] (px) is let go far enough to close. */
    fun swipedAway(drag: Offset, card: Rect): Boolean =
        drag.y > card.height * DISMISS_DOWN || kotlin.math.abs(drag.x) > card.width * DISMISS_SIDEWAYS

    /** A YouTube (not Music) watch page, whose video sits at the top 16:9 of the page. */
    fun isWatchPage(url: String): Boolean {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
        val host = uri.host?.lowercase() ?: return false
        if (host == "music.youtube.com" || !(host == "youtube.com" || host.endsWith(".youtube.com"))) return false
        val path = uri.path.orEmpty()
        return path == "/watch" || (path.startsWith("/live/") && path.length > "/live/".length)
    }
}

/**
 * Clips the player page while it shrinks to the card: from the whole page (progress 0) to the
 * video area [video] ([FloatingPlayer.videoRect]) with rounded corners (progress 1). Coordinates
 * are the page's own (before scaling), so the corner radius is divided by the current [scale] to
 * look [cornerPx] on screen.
 */
class FloatingClipShape(
    private val progress: Float,
    private val video: Rect,
    private val cornerPx: Float,
    private val scale: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val p = progress.coerceIn(0f, 1f)
        val left = video.left * p
        val top = video.top * p
        val right = size.width + (video.right - size.width) * p
        val bottom = size.height + (video.bottom - size.height) * p
        val radius = cornerPx * p / scale.coerceAtLeast(0.01f)
        return Outline.Rounded(RoundRect(left, top, right, bottom, CornerRadius(radius, radius)))
    }
}

/**
 * Controls over the floating video: a tap expands it; play/pause at the top left and close at the
 * top right (as in the YouTube app); the progress along the bottom edge. The card can be swiped
 * away: [dragOffset] is where the finger has moved it (the page under it moves along), [onDrag]
 * reports each move and [onDragEnd] the release (the caller decides: away or back).
 */
@Composable
fun FloatingPlayerControls(
    rect: Rect,
    video: WebVideoState,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    dragOffset: Offset = Offset.Zero,
    onDrag: (Offset) -> Unit = {},
    onDragEnd: () -> Unit = {}
) {
    val density = LocalDensity.current
    val widthDp = with(density) { rect.width.toDp() }
    val heightDp = with(density) { rect.height.toDp() }
    // The gesture handler lives across recompositions: always call the latest callbacks.
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = modifier
            .offset { IntOffset((rect.left + dragOffset.x).roundToInt(), (rect.top + dragOffset.y).roundToInt()) }
            .size(widthDp, heightDp)
            .clip(RoundedCornerShape(FloatingPlayer.CORNER))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() }
                ) { change, amount ->
                    change.consume()
                    currentOnDrag(amount)
                }
            }
            .clickable(onClick = onExpand)
            .testTag("floating_player")
    ) {
        RoundIconButton(
            onClick = onTogglePlay,
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp).testTag("floating_player_toggle")
        ) {
            Icon(
                if (video.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (video.isPlaying) "Pause" else "Play",
                tint = Color.White
            )
        }
        RoundIconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).testTag("floating_player_close")
        ) {
            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }
        val duration = video.bestDurationSec
        if (duration > 0) {
            val fraction = (video.positionSec.toFloat() / duration).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color.White.copy(alpha = 0.3f))
            ) {
                Box(modifier = Modifier.fillMaxWidth(fraction).height(2.dp).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

@Composable
private fun RoundIconButton(onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))) {
        IconButton(onClick = onClick, modifier = Modifier.fillMaxSize()) { content() }
    }
}
