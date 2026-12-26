package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddToQueue
import androidx.compose.material.icons.filled.QueuePlayNext
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.PlaylistVideo
import com.example.data.WatchedVideo
import com.example.recap.RecapCardState
import com.example.recap.RecapScreenState
import com.example.recommend.MusicForYouRule
import com.example.recommend.MusicShelves
import com.example.recommend.RecLog
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
import com.example.recommend.SongStat
import com.example.recommend.YtmButton
import com.example.recommend.YtmHomeState
import com.example.recommend.YtmItem
import com.example.recommend.YtmKind
import com.example.recommend.YtmLink
import com.example.recommend.YtmShelf
import com.example.ui.DownloadTarget
import com.example.ui.downloadTargetOf
import com.example.ui.MusicBrowsePage
import com.example.ui.MusicPlaylistCard
import com.example.ui.components.AppTopBar
import com.example.ui.components.ChipRow
import com.example.ui.components.EmptyState
import com.example.ui.components.MenuAction
import com.example.ui.components.LocalVideoMenuActions
import com.example.ui.components.blockChannelAction
import com.example.ui.components.OverflowMenu
import com.example.ui.components.SearchScreen
import com.example.ui.components.rememberTabListState
import com.example.ui.theme.BrandAccent
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The Music tab's home, laid out like the YouTube Music Android app: a top bar with search and
 * YouTube Music, mood chips, then shelves. First the app's own, from the songs played here:
 * Speed dial (3 x 3 tiles, swipe for more), Quick picks (the music "For you", see
 * MusicForYouRule), Liked songs (newest like first, when there is one), Mixed for you (radios),
 * Forgotten favorites, New releases from your artists, Your playlists (the app's YouTube Music
 * playlists; YouTube's own are in the You tab). Then YouTube Music's own home shelves (signed out; YouTubeMusicHome), more as it is scrolled.
 * A mood chip shows YouTube Music's home for that mood. Songs play in YouTube Music, whose page
 * then fills the tab (Back, or the tab, returns here). The compass opens Explore, YouTube Music's
 * own Explore page and the pages under it, drawn over this home ([browse]). The chart icon opens
 * Music Recap ([RecapScreen], also over this home); in a month's first days a card at the top
 * offers last month's (in January, last year's).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicScreen(
    history: List<WatchedVideo>,
    forYou: List<MusicSong>,
    forYouRefreshing: Boolean,
    forYouNote: String,
    /** Changes with every new "For you" list. */
    forYouGeneration: Int,
    ytm: YtmHomeState,
    onSearch: (String) -> Unit,
    /** Suggestions for what is typed in the search, and each change of it. */
    searchSuggestions: List<String> = emptyList(),
    onSearchQuery: (String) -> Unit = {},
    /** The Music tab's own recent searches, newest first (data/MusicSearchHistory), and the ✕ beside one. */
    recentSearches: List<String> = emptyList(),
    onRemoveSearch: ((String) -> Unit)? = null,
    onOpenExplore: () -> Unit,
    /** Explore and the pages opened from it, the one shown last (empty: this home). */
    browse: List<MusicBrowsePage> = emptyList(),
    onBrowseBack: () -> Unit = {},
    onOpenButton: (YtmButton) -> Unit = {},
    onOpenMore: (YtmLink, String) -> Unit = { _, _ -> },
    onRetryBrowse: (key: String) -> Unit = {},
    /** A song tapped, and on which shelf (RecLog.SURFACE_QUICK_PICKS ...). */
    onPlaySong: (videoId: String, surface: String) -> Unit,
    onPlayRadio: (videoId: String) -> Unit,
    onOpenArtist: (channelId: String, name: String) -> Unit,
    onOpenYtmItem: (YtmItem) -> Unit,
    onSelectChip: (params: String) -> Unit,
    onLoadMoreYtm: () -> Unit,
    onDownload: (DownloadTarget) -> Unit,
    onNotInterested: (MusicSong) -> Unit,
    /** The Liked list's songs, newest like first (the Liked songs shelf; none: no shelf). */
    likedSongs: List<PlaylistVideo> = emptyList(),
    /** Every liked video and song: a song's menu offers Add to or Remove from liked songs. */
    likedIds: Set<String> = emptySet(),
    onToggleLike: (DownloadTarget) -> Unit = {},
    onSeen: (Collection<String>) -> Unit,
    /** Nothing more to add to Quick picks until the next list. */
    forYouEnd: Boolean = false,
    /** Quick picks was swiped to the end of the songs loaded: add more. */
    onLoadMoreForYou: () -> Unit = {},
    /** Music Recap's card (a month's first days), or null. */
    recapCard: RecapCardState? = null,
    /** Music Recap's screen over this home, or null. */
    recapScreen: RecapScreenState? = null,
    /** What the Recap can do; null: no Recap (no button in the top bar). */
    recapActions: RecapActions? = null,
    /** The app's YouTube Music playlists, newest first ("Your playlists"). */
    musicPlaylists: List<MusicPlaylistCard> = emptyList(),
    onOpenPlaylist: (Long) -> Unit = {},
    /** "+" on Your playlists: a new (empty) YouTube Music playlist of this name. */
    onCreatePlaylist: (String) -> Unit = {},
    /** The Liked songs shelf's arrow: the Liked songs screen. */
    onOpenLikedSongs: () -> Unit = {},
    /** Play next / Add to queue / Save to playlist in the songs' menus; null: not offered. */
    songActions: SongMenuActions? = null,
    /** A music playlist or Liked songs, drawn over this home (null: none). */
    listOverlay: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var creatingPlaylist by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val now = remember(history, forYouGeneration) { System.currentTimeMillis() }
    val songs = remember(history) {
        history.filter { it.isMusic }.map {
            SongStat(it.videoId, it.title, it.channelName, it.channelId, it.durationSec, it.watchedFraction, it.lastWatchedAt, it.playCount)
        }
    }
    val speedDial = remember(songs, now) { MusicShelves.speedDial(songs, now) }
    val radios = remember(songs, now) { MusicShelves.radios(songs, now) }
    val forgotten = remember(songs, now) { MusicShelves.forgottenFavorites(songs, now) }
    // Quick picks: 32 songs (8 columns of 4), 20 more each time it is swiped to the end; past the
    // songs loaded, more are fetched (MusicForYouRule).
    var quickPicksShown by rememberSaveable(forYouGeneration) { mutableIntStateOf(MusicForYouRule.FIRST_PAGE) }
    val quickPicks = remember(forYou, quickPicksShown) { forYou.take(quickPicksShown) }
    val loadMoreForYou by rememberUpdatedState(onLoadMoreForYou)
    val forYouSize by rememberUpdatedState(forYou.size)
    val forYouAtEnd by rememberUpdatedState(forYouEnd)
    val newReleases = remember(forYou) {
        forYou.filter { it.source == MusicSource.ARTIST && it.publishedAt > 0 }.sortedByDescending { it.publishedAt }.take(20)
    }
    val filtered = ytm.selected.isNotBlank()

    val listState = rememberTabListState()
    val moreYtm by rememberUpdatedState(onLoadMoreYtm)
    val canLoadMore by rememberUpdatedState(ytm.hasMore && !ytm.loadingMore && !ytm.loading)
    LaunchedEffect(listState) {
        // Near the end, and YouTube Music has more: load it (also when the first shelves were
        // too few to scroll, as soon as they are there).
        snapshotFlow {
            val info = listState.layoutInfo
            canLoadMore && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 3
        }.distinctUntilChanged().collect { load -> if (load) moreYtm() }
    }
    // The Recap's card is looked for when this home is shown (once per period, see RecapController),
    // and again when the app comes back to it (StreamShieldViewModel.setAppVisible).
    LaunchedEffect(recapActions != null) { recapActions?.checkCard?.invoke() }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "music_top") {
                AppTopBar("Music") {
                    IconButton(onClick = { searching = true }, modifier = Modifier.testTag("music_search")) {
                        Icon(Icons.Default.Search, contentDescription = "Search")
                    }
                    if (recapActions != null) {
                        IconButton(onClick = { recapActions.open(null) }, modifier = Modifier.testTag("music_recap")) {
                            Icon(Icons.Outlined.Insights, contentDescription = "Your Recap")
                        }
                    }
                    IconButton(onClick = onOpenExplore, modifier = Modifier.testTag("music_explore")) {
                        Icon(Icons.Default.Explore, contentDescription = "Explore")
                    }
                }
            }
            if (ytm.chips.isNotEmpty()) {
                // As in the YouTube Music app: the title scrolls away, the chips stay at the top.
                stickyHeader(key = "music_chips") {
                    ChipRow(
                        titles = ytm.chips.map { it.title },
                        selected = ytm.chips.indexOfFirst { it.params == ytm.selected },
                        onSelect = { i -> onSelectChip(ytm.chips[i].params) },
                        musicStyle = true,
                        modifier = Modifier.background(MaterialTheme.colorScheme.background)
                    )
                }
            }

            if (!filtered) {
                if (recapCard != null && recapActions != null) {
                    item(key = "recap_card_${recapCard.period.key}") {
                        RecapCard(recapCard, onOpen = { recapActions.open(recapCard.period) }, onDismiss = recapActions.dismissCard)
                    }
                }
                if (speedDial.size >= 3) {
                    item(key = "speed_dial") {
                        Column {
                            ShelfHeader("Speed dial")
                            SpeedDial(speedDial, { onPlaySong(it, RecLog.SURFACE_SPEED_DIAL) }, onOpenArtist)
                        }
                    }
                }
                if (forYouNote.isNotBlank()) {
                    item(key = "music_note") {
                        Text(
                            forYouNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
                if (quickPicks.isNotEmpty()) {
                    item(key = "quick_picks_$forYouGeneration") {
                        Column {
                            ShelfHeader("Quick picks", trailing = if (forYouRefreshing) "Updating…" else "")
                            val block = LocalVideoMenuActions.current?.blockChannel
                            SongColumns(
                                rows = quickPicks.map { s ->
                                    val target = downloadTargetOf(s)
                                    SongRowData(
                                        id = s.videoId,
                                        image = songImage(s.videoId),
                                        zoom = SONG_ZOOM,
                                        title = s.title,
                                        subtitle = artistName(s.artist),
                                        menu = songQueueActions(target, songActions) + listOfNotNull(
                                            likeSongAction(target, s.videoId in likedIds, onToggleLike),
                                            songActions?.let { a -> MenuAction("Save to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) { a.saveTo(target) } },
                                            MenuAction("Download", Icons.Default.Download) { onDownload(target) },
                                            MenuAction("Not interested", Icons.Default.ThumbDown) { onNotInterested(s) },
                                            blockChannelAction(target, block)
                                        ),
                                        onClick = { onPlaySong(s.videoId, RecLog.SURFACE_QUICK_PICKS) }
                                    )
                                },
                                onVisible = onSeen,
                                onEnd = {
                                    if (quickPicksShown < forYouSize) {
                                        quickPicksShown += MusicForYouRule.PAGE
                                    } else if (!forYouAtEnd) {
                                        // The songs it adds show as they arrive.
                                        quickPicksShown = forYouSize + MusicForYouRule.PAGE
                                        loadMoreForYou()
                                    }
                                }
                            )
                        }
                    }
                } else if (songs.isEmpty() || !forYouRefreshing) {
                    item(key = "music_empty") {
                        EmptyState(
                            icon = if (forYouRefreshing) Icons.Default.AutoAwesome else Icons.Default.MusicNote,
                            title = if (forYouRefreshing) "Finding songs for you…" else "Your shelves fill up as you listen",
                            message = "Speed dial, Quick picks and mixes are built from the songs you play here " +
                                "(at least half of each). Pull down to refresh."
                        )
                    }
                }
                if (likedSongs.isNotEmpty()) {
                    item(key = "liked_songs") {
                        Column {
                            ShelfHeader("Liked songs", onMore = onOpenLikedSongs)
                            SongColumns(
                                rows = likedSongs.map { s ->
                                    // The library's names (YouTube Music's when liked on its page).
                                    val target = DownloadTarget(s.videoId, s.title, s.channelName, s.channelId, s.durationSec, isMusic = true)
                                    SongRowData(
                                        id = s.videoId,
                                        image = songImage(s.videoId),
                                        zoom = SONG_ZOOM,
                                        title = s.title,
                                        subtitle = artistName(s.channelName),
                                        menu = songQueueActions(target, songActions) + listOfNotNull(
                                            likeSongAction(target, true, onToggleLike),
                                            songActions?.let { a -> MenuAction("Save to playlist", Icons.AutoMirrored.Filled.PlaylistAdd) { a.saveTo(target) } },
                                            MenuAction("Download", Icons.Default.Download) { onDownload(target) }
                                        ),
                                        onClick = { onPlaySong(s.videoId, RecLog.SURFACE_LIKED_SONGS) }
                                    )
                                }
                            )
                        }
                    }
                }
                item(key = "your_playlists") {
                    Column {
                        ShelfHeader("Your playlists", action = {
                            IconButton(onClick = { creatingPlaylist = true }, modifier = Modifier.size(32.dp).testTag("music_new_playlist")) {
                                Icon(Icons.Default.Add, contentDescription = "New playlist")
                            }
                        })
                        PlaylistShelf(musicPlaylists, onOpenPlaylist, onNew = { creatingPlaylist = true })
                    }
                }
                if (radios.isNotEmpty()) {
                    item(key = "mixed_for_you") {
                        Column {
                            ShelfHeader("Mixed for you")
                            TileRow(radios.map { s ->
                                TileData(s.videoId, songImage(s.videoId), SONG_ZOOM, "${s.title} radio", artistName(s.artist), false, false) { onPlayRadio(s.videoId) }
                            })
                        }
                    }
                }
                if (forgotten.size >= 3) {
                    item(key = "forgotten") {
                        Column {
                            ShelfHeader("Forgotten favorites")
                            TileRow(forgotten.map { s ->
                                TileData(s.videoId, songImage(s.videoId), SONG_ZOOM, s.title, artistName(s.artist), false, false) { onPlaySong(s.videoId, RecLog.SURFACE_FORGOTTEN) }
                            })
                        }
                    }
                }
                if (newReleases.isNotEmpty()) {
                    item(key = "new_releases_yours") {
                        Column {
                            ShelfHeader("New releases from your artists")
                            TileRow(newReleases.map { s ->
                                TileData(s.videoId, songImage(s.videoId), SONG_ZOOM, s.title, artistName(s.artist), false, false) { onPlaySong(s.videoId, RecLog.SURFACE_NEW_RELEASES) }
                            })
                        }
                    }
                }
                if (ytm.shelves.isNotEmpty()) {
                    item(key = "ytm_divider") {
                        Text(
                            "FROM YOUTUBE MUSIC",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, top = 20.dp)
                        )
                    }
                }
            }

            ytmShelves(ytm.shelves, onOpenYtmItem, onOpenButton, onOpenMore)
            if (ytm.loading || ytm.loadingMore) item(key = "ytm_loading") { Loading() }
            if (ytm.error.isNotBlank()) {
                item(key = "ytm_error") {
                    Text(
                        ytm.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        if (browse.isNotEmpty()) {
            MusicBrowseView(
                stack = browse,
                onBack = onBrowseBack,
                onSearch = { searching = true },
                onOpenItem = onOpenYtmItem,
                onOpenButton = onOpenButton,
                onOpenMore = onOpenMore,
                onRetry = onRetryBrowse
            )
        }

        listOverlay?.invoke()

        if (recapScreen != null && recapActions != null) {
            RecapScreen(
                state = recapScreen,
                onBack = recapActions.close,
                onShowYears = recapActions.showYears,
                onStep = recapActions.step,
                onShare = recapActions.share,
                onSave = recapActions.save,
                onPlaySong = recapActions.playSong,
                onOpenArtist = onOpenArtist
            )
        }

        if (searching) {
            BackHandler { searching = false }
            SearchScreen(
                placeholder = "Search songs, albums, artists",
                recent = recentSearches,
                onSearch = { q ->
                    searching = false
                    onSearch(q)
                },
                onClose = { searching = false },
                onRemove = onRemoveSearch,
                suggestions = searchSuggestions,
                onQueryChange = onSearchQuery
            )
        }
    }
    if (creatingPlaylist) {
        NameDialog("New playlist", "", "Create", onConfirm = { name ->
            onCreatePlaylist(name)
            creatingPlaylist = false
        }, onDismiss = { creatingPlaylist = false })
    }
}

/** What a song's ⋮ in the Music tab can do besides liking and downloading (YouTube Music's queue, the app's playlists). */
class SongMenuActions(
    val playNext: (DownloadTarget) -> Unit,
    val addToQueue: (DownloadTarget) -> Unit,
    val saveTo: (DownloadTarget) -> Unit
)

/** "Play next" and "Add to queue" for a song (YouTube Music's own queue), first in its menu as there. */
private fun songQueueActions(song: DownloadTarget, actions: SongMenuActions?): List<MenuAction> =
    if (actions == null) emptyList() else listOf(
        MenuAction("Play next", Icons.Default.QueuePlayNext) { actions.playNext(song) },
        MenuAction("Add to queue", Icons.Default.AddToQueue) { actions.addToQueue(song) }
    )

/**
 * "Your playlists": the app's YouTube Music playlists as YouTube Music's cards (the first songs'
 * covers, the name, the number of songs); without any, one tile that makes the first.
 */
@Composable
private fun PlaylistShelf(cards: List<MusicPlaylistCard>, onOpen: (Long) -> Unit, onNew: () -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (cards.isEmpty()) {
            item(key = "new_playlist_tile") {
                Column(modifier = Modifier.width(150.dp).clickable(onClick = onNew).testTag("music_new_playlist_tile")) {
                    Box(
                        modifier = Modifier
                            .size(150.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(48.dp))
                    }
                    Text("New playlist", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        items(cards.size, key = { cards[it].id }) { i ->
            val card = cards[i]
            Column(modifier = Modifier.width(150.dp).clickable { onOpen(card.id) }.testTag("music_playlist_${card.id}")) {
                PlaylistCover(card.coverIds, 150.dp)
                Text(
                    card.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    if (card.songCount == 1) "Playlist \u2022 1 song" else "Playlist \u2022 ${card.songCount} songs",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/** Song pictures are YouTube's 4:3 video thumbnails; zoomed so the square shows the cover. */
internal const val SONG_ZOOM = 1.34f

internal fun songImage(videoId: String) = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

/** "Add to liked songs" / "Remove from liked songs" in a song's ⋮ menu (the Liked list, as the song screen's thumb). */
private fun likeSongAction(song: DownloadTarget, liked: Boolean, onToggle: (DownloadTarget) -> Unit) = MenuAction(
    if (liked) "Remove from liked songs" else "Add to liked songs",
    if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp
) { onToggle(song) }

/** "Artist - Topic" (YouTube's auto-generated music channels) shown as "Artist". */
private fun artistName(name: String): String = name.trim().removeSuffix(" - Topic")

@Composable
internal fun ShelfHeader(
    title: String,
    strapline: String = "",
    trailing: String = "",
    onMore: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null
) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp)) {
        if (strapline.isNotBlank()) {
            Text(strapline.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 20 sp bold, as YouTube Music's shelf titles (measured on 9.10, December 2026).
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (trailing.isNotBlank()) Text(trailing, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onMore != null) {
                // YouTube Music's "More": an arrow after the title.
                IconButton(onClick = onMore, modifier = Modifier.size(32.dp).testTag("shelf_more")) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "More")
                }
            }
            action?.invoke()
        }
    }
}

/** A square (or round, or 16:9) picture; [zoom] crops letterboxed video thumbnails. */
@Composable
internal fun Cover(url: String, size: Dp, shape: Shape, zoom: Float, wide: Boolean = false) {
    Box(
        modifier = Modifier
            .width(size)
            .aspectRatio(if (wide) 16f / 9f else 1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        AsyncImage(
            model = url,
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

// ---- Speed dial: pages of 3 x 3 tiles --------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpeedDial(
    tiles: List<com.example.recommend.SpeedDialTile>,
    onPlaySong: (String) -> Unit,
    onOpenArtist: (String, String) -> Unit
) {
    val pages = tiles.chunked(9)
    val pager = rememberPagerState { pages.size }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val tile = (maxWidth - 32.dp - 16.dp) / 3
        Column {
            HorizontalPager(state = pager, contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 16.dp) { page ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pages[page].chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { t ->
                                val s = t.song
                                Column(
                                    modifier = Modifier
                                        .width(tile)
                                        .clickable {
                                            if (t.isArtist) onOpenArtist(s.channelId, s.artist) else onPlaySong(s.videoId)
                                        }
                                ) {
                                    Cover(songImage(s.videoId), tile, if (t.isArtist) CircleShape else RoundedCornerShape(6.dp), SONG_ZOOM)
                                    Text(
                                        if (t.isArtist) artistName(s.artist) else s.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (pages.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    repeat(pages.size) { i ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (i == pager.currentPage) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                        )
                    }
                }
            }
        }
    }
}

// ---- song rows in columns of 4 (Quick picks) ------------------------------------------------

private class SongRowData(
    val id: String,
    val image: String,
    val zoom: Float,
    val title: String,
    val subtitle: String,
    val menu: List<MenuAction>,
    /** Place in a chart, shown before the picture ("" = none). */
    val rank: String = "",
    /** Round picture (an artist). */
    val round: Boolean = false,
    val onClick: () -> Unit
)

@Composable
private fun SongColumns(
    rows: List<SongRowData>,
    onVisible: ((Collection<String>) -> Unit)? = null,
    /** The last column came into view (more can be added). */
    onEnd: (() -> Unit)? = null
) {
    val columns = rows.chunked(4)
    val state = rememberLazyListState()
    val visibleCallback by rememberUpdatedState(onVisible)
    val endCallback by rememberUpdatedState(onEnd)
    val currentColumns by rememberUpdatedState(columns)
    LaunchedEffect(state) {
        snapshotFlow {
            val info = state.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 1
        }.distinctUntilChanged().collect { atEnd -> if (atEnd) endCallback?.invoke() }
    }
    LaunchedEffect(state) {
        // Rows on screen count as shown (the music "For you" fades songs passed over).
        val reported = HashSet<String>()
        snapshotFlow { state.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indices ->
                val ids = indices.flatMap { currentColumns.getOrNull(it).orEmpty() }.map { it.id }.filter { reported.add(it) }
                if (ids.isNotEmpty()) visibleCallback?.invoke(ids)
            }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // As YouTube Music's: the next column shows only its pictures' first 16 dp.
        val columnWidth = maxWidth - 32.dp
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 8.dp)) {
            items(columns.size) { c ->
                Column(modifier = Modifier.width(columnWidth)) {
                    columns[c].forEach { r -> SongRow(r) }
                }
            }
        }
    }
}

@Composable
private fun SongRow(r: SongRowData) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = r.onClick)
            // YouTube Music's rows (9.10, measured): 72 dp, a 56 dp picture with 2 dp corners,
            // the text 16 dp after it, title and artist both 14 sp.
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (r.rank.isNotBlank()) {
            // As in YouTube Music's charts: a large, light number.
            Text(
                r.rank,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.width(40.dp).padding(end = 8.dp)
            )
        }
        Cover(r.image, 56.dp, if (r.round) CircleShape else RoundedCornerShape(2.dp), r.zoom)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.subtitle.isNotBlank()) {
                Text(
                    r.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
        }
        if (r.menu.isNotEmpty()) OverflowMenu(r.menu, vertical = true, modifier = Modifier.padding(end = 8.dp))
    }
}

// ---- tiles (albums, playlists, mixes, artists) ---------------------------------------------

private class TileData(
    val id: String,
    val image: String,
    val zoom: Float,
    val title: String,
    val subtitle: String,
    val round: Boolean,
    val wide: Boolean,
    val onClick: () -> Unit
)

@Composable
private fun TileRow(tiles: List<TileData>) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tiles.size) { i ->
            val t = tiles[i]
            val width = if (t.wide) 256.dp else 150.dp
            Column(modifier = Modifier.width(width).clickable(onClick = t.onClick)) {
                Cover(t.image, width, if (t.round) CircleShape else RoundedCornerShape(6.dp), t.zoom, t.wide)
                Text(
                    t.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp)
                )
                if (t.subtitle.isNotBlank()) {
                    Text(
                        t.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ---- YouTube Music's own shelves --------------------------------------------------------------

private fun LazyListScope.ytmShelves(
    shelves: List<YtmShelf>,
    onOpen: (YtmItem) -> Unit,
    onButton: (YtmButton) -> Unit = {},
    onMore: (YtmLink, String) -> Unit = { _, _ -> }
) {
    shelves.forEachIndexed { index, shelf ->
        val key = "ytm_${index}_${shelf.title}"
        val more = shelf.more?.let { link -> { onMore(link, shelf.title) } }
        when {
            shelf.buttons.isNotEmpty() -> item(key = key) {
                Column {
                    if (shelf.title.isNotBlank()) ShelfHeader(shelf.title, shelf.strapline, onMore = more)
                    when {
                        shelf.buttons.any { it.icon.isNotBlank() } -> ExploreButtons(shelf.buttons, onButton)
                        shelf.grid -> MoodGrid(shelf.buttons, onButton)
                        else -> MoodColumns(shelf.buttons, onButton)
                    }
                }
            }
            // A page of its own (a "More" page, Charts' list): the items one under the other.
            shelf.grid && shelf.rows -> {
                if (shelf.title.isNotBlank()) item(key = key) { ShelfHeader(shelf.title, shelf.strapline, onMore = more) }
                items(shelf.items.size, key = { "${key}_$it" }) { i -> SongRow(rowOf(shelf.items[i], onOpen)) }
            }
            shelf.grid -> {
                if (shelf.title.isNotBlank()) item(key = key) { ShelfHeader(shelf.title, shelf.strapline, onMore = more) }
                val rows = shelf.items.chunked(2)
                items(rows.size, key = { "${key}_r$it" }) { r -> TileGridRow(rows[r], onOpen) }
            }
            else -> item(key = key) {
                Column {
                    ShelfHeader(shelf.title, shelf.strapline, onMore = more)
                    if (shelf.rows) {
                        SongColumns(shelf.items.map { item -> rowOf(item, onOpen) })
                    } else {
                        TileRow(shelf.items.map { item ->
                            TileData(
                                id = item.videoId.ifBlank { item.browseId.ifBlank { item.playlistId } },
                                image = item.thumbnailUrl,
                                zoom = 1f,
                                title = item.title,
                                subtitle = item.subtitle,
                                round = item.kind == YtmKind.ARTIST,
                                wide = item.wide
                            ) { onOpen(item) }
                        })
                    }
                }
            }
        }
    }
}

private fun rowOf(item: YtmItem, onOpen: (YtmItem) -> Unit) = SongRowData(
    id = item.videoId.ifBlank { item.browseId },
    image = item.thumbnailUrl,
    zoom = 1f,
    title = item.title,
    subtitle = item.subtitle,
    menu = emptyList(),
    rank = item.rank,
    round = item.kind == YtmKind.ARTIST
) { onOpen(item) }

/** Two tiles side by side (a grid page: new albums, music videos...). */
@Composable
private fun TileGridRow(items: List<YtmItem>, onOpen: (YtmItem) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val width = (maxWidth - 32.dp - 12.dp) / 2
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items.forEach { item ->
                Column(modifier = Modifier.width(width).clickable { onOpen(item) }) {
                    Cover(item.thumbnailUrl, width, if (item.kind == YtmKind.ARTIST) CircleShape else RoundedCornerShape(6.dp), 1f, item.wide)
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            item.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

// ---- Explore: YouTube Music's own pages, over the music home ---------------------------------

/** The page shown last of [stack], with Back and search; the home underneath keeps its place. */
@Composable
private fun MusicBrowseView(
    stack: List<MusicBrowsePage>,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onOpenItem: (YtmItem) -> Unit,
    onOpenButton: (YtmButton) -> Unit,
    onOpenMore: (YtmLink, String) -> Unit,
    onRetry: (String) -> Unit
) {
    val page = stack.last()
    // Each page keeps how far it was scrolled while a page opened from it is shown.
    val pages = rememberSaveableStateHolder()
    BackHandler(onBack = onBack)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Touches stay on this page: the music home underneath must not get them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .testTag("music_browse")
    ) {
        pages.SaveableStateProvider(page.key) {
            LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "browse_top") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("music_browse_back")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                        Text(
                            page.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 4.dp)
                        )
                        IconButton(onClick = onSearch) { Icon(Icons.Default.Search, contentDescription = "Search") }
                    }
                }
                val content = page.page
                if (content != null) ytmShelves(content.shelves, onOpenItem, onOpenButton, onOpenMore)
                if (content == null && page.loading) item(key = "browse_loading") { Loading() }
                if (content == null && page.error.isNotBlank()) {
                    item(key = "browse_error") {
                        Column(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(page.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { onRetry(page.key) }) { Text("Try again") }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Explore's big buttons (New releases, Charts, Moods & genres, Podcasts), two to a row, as in the
 * YouTube Music app: a tall rounded tile, the icon at the top left, the name at the bottom.
 */
@Composable
private fun ExploreButtons(buttons: List<YtmButton>, onClick: (YtmButton) -> Unit) {
    Column(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        buttons.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { b ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { onClick(b) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(exploreIcon(b.icon), contentDescription = null, modifier = Modifier.size(22.dp))
                        Text(b.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

/** YouTube Music's icon names for Explore's buttons, as Material icons. */
private fun exploreIcon(name: String): ImageVector = when (name) {
    "MUSIC_NEW_RELEASE" -> Icons.Outlined.NewReleases
    "TRENDING_UP" -> Icons.AutoMirrored.Filled.TrendingUp
    "STICKER_EMOTICON" -> Icons.Outlined.Mood
    "BROADCAST" -> Icons.Outlined.Podcasts
    else -> Icons.Outlined.LibraryMusic
}

/** A mood or genre: its name on a tile with YouTube Music's coloured stripe at the left. */
@Composable
private fun MoodButton(button: YtmButton, onClick: (YtmButton) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onClick(button) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(6.dp)
                .fillMaxHeight()
                .background(if (button.stripeColor != 0L) Color(button.stripeColor.toInt()) else MaterialTheme.colorScheme.outline)
        )
        Text(
            button.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
    }
}

/** Moods & genres on Explore: columns of four to swipe through. */
@Composable
private fun MoodColumns(buttons: List<YtmButton>, onClick: (YtmButton) -> Unit) {
    val columns = buttons.chunked(4)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(columns.size) { c ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                columns[c].forEach { b -> MoodButton(b, onClick, Modifier.width(168.dp)) }
            }
        }
    }
}

/** The Moods & genres page: two to a row. */
@Composable
private fun MoodGrid(buttons: List<YtmButton>, onClick: (YtmButton) -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        buttons.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { b -> MoodButton(b, onClick, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun Loading() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = BrandAccent)
    }
}
