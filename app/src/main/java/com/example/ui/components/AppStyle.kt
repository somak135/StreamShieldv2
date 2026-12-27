package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import com.example.R
import com.example.data.formatDuration
import com.example.ui.theme.BrandAccent

// Pieces laid out like the YouTube and YouTube Music Android apps (full-width feed cards, the
// top bar, the tabs under it, the search screen).

/** Top bar: the app's mark and [title] on the left, [actions] on the right. */
@Composable
fun AppTopBar(title: String, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The logo's play symbol and bars without its dark square (tools/icons/README.md), so it
        // sits on the page's colour like the YouTube app's logo.
        Image(
            painter = painterResource(R.drawable.header_logo),
            contentDescription = null,
            modifier = Modifier.padding(start = 12.dp, end = 8.dp).height(26.dp)
        )
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        actions()
    }
}

/** Text tabs under the top bar, the selected one underlined (YouTube's Home · Subs · …). */
@Composable
fun TopTabs(titles: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        titles.forEachIndexed { i, title ->
            val on = i == selected
            Column(
                modifier = Modifier
                    .clickable { onSelect(i) }
                    .padding(horizontal = 10.dp)
                    .testTag("top_tab_$i"),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
                )
                Box(
                    modifier = Modifier
                        .height(3.dp)
                        .width(if (on) 24.dp else 0.dp)
                        .background(BrandAccent, RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

/**
 * Chips row (YouTube Music's moods, Home's topics …); [selected] is highlighted and scrolled into
 * view when it changes; [leading] comes first.
 */
@Composable
fun ChipRow(
    titles: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    /**
     * YouTube Music's home chips (9.10, measured on the live app in December 2026): 32 dp tall,
     * 14 sp, 10 dp inside, no outline, 20 dp from the edge. YouTube's own are 32 dp, 14 sp, 12 dp
     * inside. (An earlier reading of 40 dp / 16 sp with an outline did not match the live home.)
     */
    musicStyle: Boolean = false
) {
    val state = rememberLazyListState()
    val offset = if (leading != null) 1 else 0
    LaunchedEffect(selected, titles.size) {
        if (selected < 0) return@LaunchedEffect
        val index = selected + offset
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        val fullyVisible = item != null && item.offset >= info.viewportStartOffset &&
            item.offset + item.size <= info.viewportEndOffset
        if (!fullyVisible) state.animateScrollToItem((index - 1).coerceAtLeast(0))
    }
    LazyRow(
        state = state,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = if (musicStyle) 20.dp else 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) item(key = "chip_leading") { leading() }
        itemsIndexed(titles) { i, title ->
            val on = i == selected
            val shape = RoundedCornerShape(8.dp)
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant, shape)
                    .clip(shape)
                    .clickable { onSelect(i) }
                    .padding(horizontal = if (musicStyle) 10.dp else 12.dp, vertical = if (musicStyle) 6.dp else 7.dp)
            )
        }
    }
}

/**
 * A feed card as in the YouTube app: the thumbnail across the whole width (720p picture, the
 * 480 one if a video has none), then the channel's picture (or letter), a two-line title, "channel ·
 * views · age" and the overflow menu.
 */
@Composable
fun FeedVideoCard(
    videoId: String,
    title: String,
    channelName: String,
    meta: String,
    durationSec: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onChannelClick: (() -> Unit)? = null,
    menu: List<MenuAction> = emptyList(),
    /** Shown instead of the length, e.g. "LIVE" (red). */
    badge: String = "",
    /** For the channel's picture ([LocalChannelAvatars]); [avatarUrl] when the list gave one. */
    channelId: String = "",
    avatarUrl: String = "",
    /** A Short (the Subscriptions feed with "Hide Shorts" off): its sheet has no queue rows. */
    isShort: Boolean = false,
    /** The For you list the card is a pick in (DownloadTarget.listSurface; "" for other cards). */
    listSurface: String = "",
    /** How much of it was watched (0..1): a red bar along the picture's bottom, as YouTube's; 0 = none. */
    progress: Float = 0f
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            // The YouTube app leaves about 33 dp under each card's text (measured, December 2026).
            .padding(bottom = 32.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            AsyncImage(
                model = "https://i.ytimg.com/vi/$videoId/hq720.jpg",
                error = rememberAsyncImagePainter("https://i.ytimg.com/vi/$videoId/hqdefault.jpg"),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            val duration = badge.ifBlank { formatDuration(durationSec) }
            if (duration.isNotEmpty()) {
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = if (badge.isNotBlank()) FontWeight.Bold else null,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(
                            if (badge.isNotBlank()) Color(0xFFCC0000) else Color.Black.copy(alpha = 0.75f),
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            if (progress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.35f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            // Watched part in the text colour (monochrome; it was YouTube's red).
                            .background(BrandAccent)
                    )
                }
            }
        }
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 13.5.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(modifier = if (onChannelClick != null) Modifier.clickable(onClick = onChannelClick) else Modifier) {
                ChannelAvatar(
                    channelName.ifBlank { title },
                    size = 36.dp,
                    imageUrl = avatarUrl.ifBlank { LocalChannelAvatars.current[channelId].orEmpty() }
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                // As in the YouTube app: regular weight, lines 20 sp apart, the channel line
                // about 8 dp below.
                Text(
                    text = title.ifBlank { "YouTube video" },
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
            // The sheet has the video's own actions (Watch later, playlist, download, share) above
            // the card's ([menu], e.g. "Not interested"); no download for a live stream.
            if (menu.isNotEmpty() || LocalVideoMenuActions.current != null) {
                OverflowMenu(
                    menu,
                    video = com.example.ui.DownloadTarget(videoId, title, channelName, channelId, durationSec, isShort = isShort, listSurface = listSurface),
                    canDownload = badge.isBlank(),
                    // Level with the title's first line and in from the edge, as YouTube's.
                    modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp)
                )
            } else {
                Spacer(modifier = Modifier.width(12.dp))
            }
        }
    }
}

/** Recent searches a search screen lists before anything is typed (the apps show about as many). */
const val RECENT_SHOWN = 8

/**
 * Full-screen search as in the apps: Back, the query field (focused), then the newest
 * [RECENT_SHOWN] recent searches, and while typing the matching recent searches (from all of
 * [recent]) and [suggestions] (each with an arrow that puts it in the field). [recent] (newest
 * first) and [suggestions] may be empty; [onRemove] null hides the remove buttons;
 * [onQueryChange] gets every change (for suggestions).
 */
@Composable
fun SearchScreen(
    placeholder: String,
    recent: List<String>,
    onSearch: (String) -> Unit,
    onClose: () -> Unit,
    onRemove: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    suggestions: List<String> = emptyList(),
    onQueryChange: (String) -> Unit = {}
) {
    // A page of its own, as in the YouTube app: the keyboard gets the bottom tabs' room.
    HideTabsWhileShown()
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        onQueryChange("")
    }
    fun setQuery(text: String) {
        query = text
        onQueryChange(text)
    }
    val typed = query.trim()
    val rows: List<Pair<String, Boolean>> = if (typed.isEmpty()) {
        recent.take(RECENT_SHOWN).map { it to true }
    } else {
        val mine = recent.filter { it.contains(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }.take(3)
        // Distinct: the rows are keyed by their text, and a repeated key throws.
        mine.map { it to true } +
            suggestions.distinct().filter { sug -> mine.none { it.equals(sug, ignoreCase = true) } }.take(10).map { it to false }
    }
    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            TextField(
                value = query,
                onValueChange = { setQuery(it) },
                placeholder = { Text(placeholder) },
                singleLine = true,
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { setQuery("") }) { Icon(Icons.Default.Close, contentDescription = "Clear") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearch(query) }),
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    // A hardware Enter searches on key up, and both halves stay here: run on key
                    // down, the search screen closed and the key up "clicked" a Home chip.
                    .onPreviewKeyEvent { e ->
                        if (e.key == Key.Enter || e.key == Key.NumPadEnter) {
                            if (e.type == KeyEventType.KeyUp && query.isNotBlank()) onSearch(query)
                            true
                        } else false
                    }
                    .testTag("search_screen_input")
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(rows, key = { (if (it.second) "r:" else "s:") + it.first }) { (entry, isRecent) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSearch(entry) }
                        .padding(start = 16.dp, end = 4.dp)
                        .testTag(if (isRecent) "search_recent" else "search_suggestion"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (isRecent) Icons.Default.History else Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(
                        entry,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                    if (typed.isEmpty() && isRecent && onRemove != null) {
                        IconButton(onClick = { onRemove(entry) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove search", modifier = Modifier.size(18.dp))
                        }
                    } else if (typed.isNotEmpty()) {
                        // As in the apps: the arrow puts the text in the field to keep typing.
                        IconButton(onClick = { setQuery("$entry ") }) {
                            Icon(Icons.Default.NorthWest, contentDescription = "Edit this search", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
