package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.recap.MusicRecap
import com.example.recap.MusicRecapRule
import com.example.recap.RecapCardState
import com.example.recap.RecapScreenState
import com.example.ui.components.ChipRow
import com.example.ui.components.EmptyState
import com.example.ui.components.LocalChannelAvatars
import com.example.ui.components.flareColors
import com.example.ui.components.flareTint

/**
 * Music Recap ([MusicRecapRule]), over the Music tab as Explore's pages are: Month / Year chips
 * and the period with arrows, the minutes in the logo's gradient, plays · songs · artists · days,
 * the top 5 songs and artists as YouTube Music's rows (72 dp, a 56 dp picture, 14 sp), the
 * biggest day, then Share and Save to Pictures, and what is counted. Too little listening shows
 * "Not enough listening yet". Back, the arrow or the Music tab closes it.
 */
@Composable
internal fun RecapScreen(
    state: RecapScreenState,
    onBack: () -> Unit,
    onShowYears: (Boolean) -> Unit,
    onStep: (Int) -> Unit,
    onShare: () -> Unit,
    /** Save to Pictures; null where Android cannot without a permission (9 and older). */
    onSave: (() -> Unit)?,
    onPlaySong: (String) -> Unit,
    onOpenArtist: (channelId: String, name: String) -> Unit
) {
    BackHandler(onBack = onBack)
    val recap = state.recap
    val canShare = recap != null && recap.enough && !state.working
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Touches stay on this page: the music home underneath must not get them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag("recap_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("recap_list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)
        ) {
            item(key = "recap_top") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("recap_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        "Your Recap",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.weight(1f).padding(start = 4.dp)
                    )
                    IconButton(onClick = onShare, enabled = canShare, modifier = Modifier.testTag("recap_share_top")) {
                        Icon(Icons.Default.Share, contentDescription = "Share")
                    }
                }
            }
            item(key = "recap_picker") { Picker(state, onShowYears, onStep) }
            when {
                recap == null -> item(key = "recap_loading") { Loading() }
                !recap.enough -> item(key = "recap_empty") {
                    EmptyState(
                        icon = Icons.Outlined.Insights,
                        title = MusicRecapRule.NOT_ENOUGH_TITLE,
                        message = MusicRecapRule.notEnough(recap.period),
                        modifier = Modifier.testTag("recap_empty")
                    )
                }
                else -> {
                    item(key = "recap_minutes") { Minutes(recap) }
                    item(key = "recap_counts") { Counts(recap) }
                    if (recap.topSongs.isNotEmpty()) {
                        item(key = "recap_songs_title") { ShelfHeader("Top songs") }
                        itemsIndexed(recap.topSongs, key = { _, s -> "song_${s.videoId}" }) { i, s ->
                            RecapRow(
                                rank = i + 1,
                                image = songImage(s.videoId),
                                round = false,
                                title = s.title,
                                detail = MusicRecapRule.songDetail(s),
                                testTag = "recap_song_$i"
                            ) { onPlaySong(s.videoId) }
                        }
                    }
                    if (recap.topArtists.isNotEmpty()) {
                        item(key = "recap_artists_title") { ShelfHeader("Top artists") }
                        itemsIndexed(recap.topArtists, key = { _, a -> "artist_${a.key}" }) { i, a ->
                            val avatars = LocalChannelAvatars.current
                            // The channel's picture when the app has seen one, else the artist's top song.
                            val picture = a.channelIds.firstNotNullOfOrNull { avatars[it] } ?: songImage(a.topVideoId)
                            RecapRow(
                                rank = i + 1,
                                image = picture,
                                round = true,
                                title = a.name,
                                detail = MusicRecapRule.artistDetail(a),
                                testTag = "recap_artist_$i",
                                zoom = if (picture.startsWith("https://i.ytimg.com/")) SONG_ZOOM else 1f
                            ) { onOpenArtist(a.channelId, a.name) }
                        }
                    }
                    val day = recap.busiestDay
                    if (day != null && recap.busiestDaySeconds >= 60) {
                        item(key = "recap_day") {
                            Column {
                                ShelfHeader("Your biggest day")
                                Text(
                                    "${MusicRecapRule.dayLabel(day)} · ${MusicRecapRule.count(recap.busiestDaySeconds / 60, "minute")}",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp).testTag("recap_day")
                                )
                            }
                        }
                    }
                    item(key = "recap_actions") { Actions(state.working, onShare, onSave) }
                }
            }
            item(key = "recap_footnote") {
                Text(
                    MusicRecapRule.FOOTNOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp).testTag("recap_footnote")
                )
            }
        }
    }
}

/** Month / Year, and the period with arrows to the one before and after. */
@Composable
private fun Picker(state: RecapScreenState, onShowYears: (Boolean) -> Unit, onStep: (Int) -> Unit) {
    val period = state.period
    val soFar = if (period.isYear) period.year >= state.latest.year else period.index >= state.latest.index
    Column {
        ChipRow(
            titles = listOf("Month", "Year"),
            selected = if (period.isYear) 1 else 0,
            onSelect = { onShowYears(it == 1) },
            musicStyle = true,
            modifier = Modifier.testTag("recap_kind")
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { onStep(-1) }, enabled = state.canGoBack, modifier = Modifier.testTag("recap_prev")) {
                Icon(Icons.Default.ChevronLeft, contentDescription = "Earlier")
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    period.label,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.testTag("recap_period")
                )
                if (soFar) {
                    Text("So far", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { onStep(1) }, enabled = state.canGoForward, modifier = Modifier.testTag("recap_next")) {
                Icon(Icons.Default.ChevronRight, contentDescription = "Later")
            }
        }
    }
}

/** The minutes, large, in the logo's gradient. */
@Composable
private fun Minutes(recap: MusicRecap) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            MusicRecapRule.number(recap.minutes),
            fontSize = 64.sp,
            lineHeight = 70.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.flareTint().testTag("recap_minutes")
        )
        Text(
            if (recap.minutes == 1L) "minute listened" else "minutes listened",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Plays, songs, artists and days, side by side. */
@Composable
private fun Counts(recap: MusicRecap) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("recap_counts")
    ) {
        listOf(
            recap.plays to (if (recap.plays == 1) "play" else "plays"),
            recap.songs to (if (recap.songs == 1) "song" else "songs"),
            recap.artists to (if (recap.artists == 1) "artist" else "artists"),
            recap.days to (if (recap.days == 1) "day" else "days")
        ).forEach { (n, label) ->
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(MusicRecapRule.number(n.toLong()), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A place in a top list: YouTube Music's chart row (rank, 56 dp picture, title and a grey line). */
@Composable
private fun RecapRow(
    rank: Int,
    image: String,
    round: Boolean,
    title: String,
    detail: String,
    testTag: String,
    zoom: Float = SONG_ZOOM,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "$rank",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(40.dp).padding(end = 8.dp)
        )
        Cover(image, 56.dp, if (round) CircleShape else RoundedCornerShape(2.dp), zoom)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
    }
}

/** Share (the logo's gradient) and Save to Pictures, and what the picture shows. */
@Composable
private fun Actions(working: Boolean, onShare: () -> Unit, onSave: (() -> Unit)?) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val pill = RoundedCornerShape(50)
            Text(
                "Share",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .clip(pill)
                    .background(Brush.horizontalGradient(flareColors))
                    .clickable(enabled = !working, role = Role.Button, onClick = onShare)
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .alpha(if (working) 0.5f else 1f)
                    .testTag("recap_share")
            )
            if (onSave != null) {
                TextButton(onClick = onSave, enabled = !working, modifier = Modifier.testTag("recap_save")) {
                    Text("Save to Pictures", fontWeight = FontWeight.Bold)
                }
            }
        }
        Text(
            if (working) "Making the picture…" else "The picture shows your top songs and artists and your minutes.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/**
 * The Music tab's card in a month's first days (and January's, for the year): "Your November
 * Recap is here", the minutes and songs, "See your Recap" and ✕; drawn as the app's other cards
 * (the You tab's, Continue).
 */
@Composable
internal fun RecapCard(card: RecapCardState, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("recap_card")
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClickLabel = "See your Recap", onClick = onOpen)
                ) {
                    Icon(Icons.Outlined.Insights, contentDescription = null, modifier = Modifier.size(28.dp).flareTint())
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            card.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("recap_card_dismiss")) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onOpen, modifier = Modifier.testTag("recap_card_open")) {
                    Text("See your Recap", fontWeight = FontWeight.Bold, modifier = Modifier.flareTint())
                }
            }
        }
    }
}

/** What the Music tab can do with the Recap (its card and screen; [com.example.recap.RecapController]). */
class RecapActions(
    /** Opens the Recap on a period (the card's), or on the default one (null). */
    val open: (com.example.recap.RecapPeriod?) -> Unit,
    val close: () -> Unit,
    val dismissCard: () -> Unit,
    val showYears: (Boolean) -> Unit,
    val step: (Int) -> Unit,
    val share: () -> Unit,
    /** Null where Android cannot save to Pictures without a permission. */
    val save: (() -> Unit)?,
    val playSong: (String) -> Unit,
    /** The Music tab came into view: the card is looked for (once per period). */
    val checkCard: () -> Unit
)
