package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.formatDuration
import com.example.data.thumbnailUrl

/** One entry in a row's overflow menu. */
data class MenuAction(val label: String, val icon: ImageVector? = null, val onClick: () -> Unit)

/** 16:9 thumbnail with a duration badge and an optional progress line (watched fraction). */
@Composable
fun VideoThumbnail(
    videoId: String,
    durationSec: Int,
    modifier: Modifier = Modifier,
    progress: Float = 0f
) {
    Box(
        modifier = modifier
            .aspectRatio(16f / 9f)
            // 8 dp, as the YouTube app's small thumbnails (You tab, lists).
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        AsyncImage(
            model = thumbnailUrl(videoId),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        val duration = formatDuration(durationSec)
        if (duration.isNotEmpty()) {
            Text(
                text = duration,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
        if (progress > 0.01f) WatchedLine(progress, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * The watched part along a thumbnail's bottom edge: a 3 dp see-through white track with the
 * watched [progress] in the text colour (monochrome; it was YouTube's red). The track has a dark
 * backing, so the near-white watched part of the dark theme still stands out over a bright
 * thumbnail.
 */
@Composable
internal fun WatchedLine(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(Color.Black.copy(alpha = 0.5f))
            .background(Color.White.copy(alpha = 0.35f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(3.dp)
                .background(MaterialTheme.colorScheme.primary)
        )
    }
}

/** List row: thumbnail on the left, title and subtitle on the right, optional overflow menu. */
@Composable
fun VideoRow(
    videoId: String,
    title: String,
    subtitle: String,
    durationSec: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    menu: List<MenuAction> = emptyList(),
    thumbnailWidth: Dp = 150.dp
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        VideoThumbnail(videoId = videoId, durationSec = durationSec, progress = progress, modifier = Modifier.width(thumbnailWidth))
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.ifBlank { "YouTube video" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (menu.isNotEmpty()) OverflowMenu(menu)
    }
}

/** Card for horizontal shelves ("Continue watching", ...). */
@Composable
fun VideoCard(
    videoId: String,
    title: String,
    subtitle: String,
    durationSec: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    width: Dp = 200.dp,
    menu: List<MenuAction> = emptyList()
) {
    Column(
        modifier = modifier
            .width(width)
            // Not clipped (the thumbnail rounds itself): the channel line ends the card, and the
            // card's rounded clip cut the left of its first letter ("jawed" drawn as "iawed": the
            // j's tail reaches a little left of the text's edge, inside the bottom corner).
            .clickable(onClick = onClick)
    ) {
        VideoThumbnail(videoId = videoId, durationSec = durationSec, progress = progress, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Top) {
            // The YouTube app's You tab cards: a 16 sp title in regular weight, lines 20 sp apart,
            // the channel in 12 sp a little below (measured, December 2026).
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title.ifBlank { "YouTube video" },
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            if (menu.isNotEmpty()) OverflowMenu(menu)
        }
    }
}

/**
 * The "more" button: opens [ItemMenuSheet], a sheet from the bottom as in the YouTube app (it was
 * a small drop-down). For a [video] the sheet also has its standard actions. Three dots side by
 * side as in the YouTube app; [vertical] for YouTube Music's rows, whose dots are stacked.
 */
@Composable
fun OverflowMenu(
    actions: List<MenuAction>,
    video: com.example.ui.DownloadTarget? = null,
    canDownload: Boolean = true,
    modifier: Modifier = Modifier,
    vertical: Boolean = false
) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier.size(36.dp)) {
        if (vertical) Icon(Icons.Default.MoreVert, contentDescription = "More", modifier = Modifier.size(18.dp))
        else Icon(Icons.Default.MoreHoriz, contentDescription = "More", modifier = Modifier.size(22.dp))
    }
    if (open) {
        ItemMenuSheet(actions = actions, onDismiss = { open = false }, video = video, canDownload = canDownload)
    }
}

/**
 * A section's title, 18 sp bold as on the YouTube app's You tab. With [onClick] the title opens
 * the whole section and carries an arrow ("History ›"), as there.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick) else Modifier,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (onClick != null) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 2.dp).size(26.dp)
                    )
                }
            }
        }
        trailing?.invoke()
    }
}

/** Centered message for empty screens. */
@Composable
fun EmptyState(icon: ImageVector, title: String, message: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

/**
 * Channel pictures known to the app, by channel id ([com.example.recommend.ChannelAvatars]),
 * provided by the activity.
 */
val LocalChannelAvatars = compositionLocalOf<Map<String, String>> { emptyMap() }

/**
 * The channel's picture ([imageUrl]) as in the YouTube app; its initial-letter circle until the
 * picture is there, and when none is known (the RSS feeds and the history carry none).
 */
@Composable
fun ChannelAvatar(name: String, size: Dp = 48.dp, imageUrl: String = "") {
    val letter = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val palette = listOf(Color(0xFFEF5350), Color(0xFF42A5F5), Color(0xFF66BB6A), Color(0xFFFFA726), Color(0xFFAB47BC), Color(0xFF26A69A))
    val color = palette[(name.hashCode() and 0x7fffffff) % palette.size]
    Surface(shape = CircleShape, color = color, modifier = Modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) {
            Text(letter, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (imageUrl.isNotBlank()) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            }
        }
    }
}
