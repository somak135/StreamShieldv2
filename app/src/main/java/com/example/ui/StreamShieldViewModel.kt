package com.example.ui

import com.example.ui.screens.SettingsPage
import android.app.Application
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.browser.BotCheck
import com.example.browser.TemporaryListClient
import com.example.browser.BotCheckNotice
import com.example.browser.BotCheckStats
import com.example.browser.PullDownRule
import com.example.browser.MusicPageOpen
import com.example.browser.MusicMinimize
import com.example.data.AutoBackupWorker
import com.example.data.BackupFolder
import com.example.data.BackupManager
import com.example.data.BackupSummary
import com.example.data.ImportMode
import com.example.data.BuiltInPlaylist
import com.example.data.BlockedChannel
import com.example.data.ContentFilter
import com.example.data.FeedFallbackStatus
import com.example.data.FeedFallbackStore
import com.example.data.FeedItemEntity
import com.example.data.FeedRefreshText
import com.example.data.FeedbackType
import com.example.data.LibraryRepository
import com.example.data.MusicSearchHistory
import com.example.data.LegacyPlaylistKinds
import com.example.data.PlaylistKind
import com.example.data.PlaylistKindRule
import com.example.data.PlaylistSummary
import com.example.data.PlaylistVideo
import com.example.data.SearchHistoryEntity
import com.example.data.ShieldPreferencesState
import com.example.data.StreamShieldDatabase
import com.example.data.SubscriptionEntity
import com.example.data.SubscriptionRefresher
import com.example.data.UploadAlertStatus
import com.example.data.UploadAlertSwitch
import com.example.data.UploadAlertWorker
import com.example.data.UploadNotifications
import com.example.data.UploadsPageClient
import com.example.data.UserPreferencesRepository
import com.example.data.WatchEntryEntity
import com.example.data.WatchedVideo
import com.example.data.WebVideoState
import com.example.data.isYouTubeVideoPage
import com.example.data.extractYouTubeVideoId
import com.example.data.watchUrl
import com.example.data.youTubeLinkOrNull
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import com.example.data.OfflineStatus
import com.example.data.PlayEventEntity
import com.example.data.SmartRemovedEntity
import com.example.download.AudioChoice
import com.example.download.DownloadCatalog
import com.example.download.DownloadErrors
import com.example.download.DownloadWorker
import com.example.download.OfflineDownloader
import com.example.download.OfflineStorage
import com.example.download.QualityOption
import com.example.download.SmartDownloads
import com.example.download.NewPipeSupport
import com.example.recommend.ForYouRepository
import com.example.recommend.ForYouRule
import com.example.recommend.ForYouVideo
import com.example.recommend.MusicForYouRepository
import com.example.recommend.MusicSong
import com.example.recommend.MusicSource
import com.example.recommend.PlayInterruptions
import com.example.recommend.RecLog
import com.example.recommend.RelatedLists
import com.example.widget.MusicWidget
import com.example.widget.MusicWidgetRule
import com.example.widget.MusicWidgetState
import com.example.recommend.RecStats
import com.example.recommend.YtmShelf
import com.example.recommend.YouTubeMusicHome
import com.example.recommend.YtmHomeState
import com.example.recommend.YtmButton
import com.example.recommend.YtmItem
import com.example.recommend.YtmKind
import com.example.recommend.YtmLink
import com.example.recommend.YtmPage
import com.example.recommend.ChipVideo
import com.example.recommend.ExploreEntry
import com.example.recommend.HomeChip
import com.example.recommend.HomeChipKind
import com.example.recommend.HomeChipRule
import com.example.recommend.HomeTopics
import com.example.recommend.YouTubeDestinations
import com.example.data.formatAgo
import com.example.data.ResumeRule
import com.example.data.SleepRule
import com.example.data.NetworkKind
import com.example.data.VideoQuality
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.data.formatCount
import com.example.imports.ImportCollector
import com.example.imports.ImportFiles
import com.example.imports.ImportSummary
import com.example.imports.ImportTexts
import com.example.imports.ImportWorker
import com.example.imports.ImportWriter
import com.example.imports.NewPipeExport
import com.example.imports.SkipReason
import com.example.offline.FallbackRule
import com.example.offline.FallbackTrigger
import com.example.offline.LocalSong
import com.example.offline.NetworkMonitor
import com.example.offline.QueueSong
import com.example.offline.ReturnTarget
import com.example.offline.UpNextCache
import com.example.offline.UpNextRule
import com.example.offline.ListenClock
import com.example.offline.BackgroundBack
import com.example.offline.BackgroundConditions
import com.example.offline.BackgroundSongsDiagnostics
import com.example.offline.BackgroundSongsRule
import com.example.engine.SponsorSegment
import com.example.offline.WebSnapshot
import com.example.offline.artistKeyOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import com.example.engine.DislikeCount
import com.example.engine.ReturnDislikeClient
import com.example.engine.SponsorBlockClient
import com.example.engine.SponsorCategories
import com.example.engine.SponsorDiagnostics
import com.example.engine.SponsorEvent
import com.example.engine.SponsorMode
import com.example.recommend.ChannelAvatars
import kotlinx.coroutines.channels.Channel
import com.example.service.BackgroundPlaybackService
import com.example.service.PlaybackCommand
import com.example.service.PlaybackCommands
import com.example.service.SessionPosition
import com.example.sync.CloudflareSetup
import com.example.sync.ContinueOffer
import com.example.sync.ContinueRule
import com.example.sync.SyncClipboard
import com.example.sync.SyncController
import com.example.sync.SyncEngine
import com.example.sync.SyncUiState
import com.example.sync.SyncWorker
import com.example.BuildConfig
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val HOME_URL = "https://m.youtube.com"
const val MUSIC_HOME_URL = "https://music.youtube.com"
/** YouTube Music's own home shelves are loaded again after this (or on pull-down). */
private const val YTM_HOME_TTL_MS = 60L * 60 * 1000
/** Pages of YouTube Music's home shelves loaded as the music home is scrolled. */
private const val YTM_MAX_PAGES = 6
/** Explore's pages are loaded again after this (YouTube Music changes them a few times a day). */
private const val MUSIC_BROWSE_TTL_MS = 30L * 60 * 1000
/** At most this many Explore pages are kept in memory. */
private const val MUSIC_BROWSE_CACHE = 12
/** Fast start: thumbnails of each list's first cards kept ready, and the player page warmed up. */
private const val PREFETCH_PER_LIST = 12
private const val WARM_UP_DELAY_MS = 4_000L
private const val YTM_HOME_FILE = "ytm_home.json"
/** Typing pause before search suggestions are asked for, and how many are shown. */
private const val SUGGEST_DELAY_MS = 200L
private const val MAX_SUGGESTIONS = 10
/** Home's chip row is built again at most this often (and on pull-down). */
private const val HOME_CHIPS_TTL_MS = 10L * 60 * 1000
/** A topic page's list (YouTube's Music, Gaming, ... page) is loaded again after this. */
private const val PAGE_FEED_TTL_MS = 60L * 60 * 1000
/** A topic chip's list (For you matches and search) is loaded again after this. */
private const val TOPIC_FEED_TTL_MS = 6L * 60 * 60 * 1000
/** YouTube Music counts as playing (up-next cache fetches) this long after it last played. */
private const val UP_NEXT_PLAYING_MS = 60_000L
/** A song that stops this soon after music played is expected to be followed by the next one. */
private const val EXPECTED_PLAYING_MS = 30_000L
/** While downloaded songs start, the notification keeps showing "playing" for at most this. */
private const val FALLBACK_START_HOLD_MS = 10_000L
/**
 * The native video player handed its video to the page's player: the notification keeps "playing"
 * this long at most (a scheduled pre-roll's wait made the page take 12.8 s on the live site).
 */
private const val PLAYER_SWITCH_HOLD_MS = 20_000L
/**
 * Back to YouTube Music at the user's tap: how long the notification keeps "playing" and reports
 * of another song (the one the page was held at) are not shown, until the song asked for plays.
 */
private const val FALLBACK_RETURN_HOLD_MS = 15_000L
/**
 * The user paused (or stopped) on the way back to YouTube Music's page, before the page played the
 * song asked for: if YouTube Music still starts it by itself (it navigated there), it is paused
 * again, for this long after the pause at least (a page that rested can take up to
 * BackgroundSongsRule.RETURN_START_MS), or until the way back's hold would have ended.
 */
private const val PAUSED_RETURN_MS = 30_000L
/** YouTube Music songs remembered as played before the current one. */
private const val RECENT_MUSIC_MAX = 5

/** SponsorBlock's "Non-music part" (skipped in the app's player while saved songs play in the background). */
private const val MUSIC_OFFTOPIC = "music_offtopic"
/** Liked songs the Liked songs screen shows at most (the shelf shows the newest 100). */
private const val ALL_LIKED_SONGS = 5000
private val SONG_ID = Regex("^[A-Za-z0-9_-]{11}$")

data class BrowserUiState(
    val url: String = HOME_URL,
    val isLoading: Boolean = false
)

data class BlockCounts(val ads: Long = 0L, val requests: Long = 0L)

data class SponsorSegments(val videoId: String, val json: String)

/** A button on the status banner ("Undo"); [run] is called on the main thread when it is tapped. */
class BannerAction(val label: String, val run: () -> Unit)

/** How the most recent video started; shown in Settings to diagnose slow starts. */
data class StartDiagnostics(
    val title: String,
    val loadMs: Int,
    val startMs: Int,
    val adMs: Int,
    val adsPruned: Int,
    val adBlockEnabled: Boolean,
    /** YouTube's 17 s player timers that were shortened (uBlock Origin rule). */
    val timersBoosted: Int = 0,
    val videoId: String = "",
    /**
     * The video's page was loaded (opened from the app's lists, a link or a reload); then the
     * times count from the page's start: YouTube's scripts ready, its play/pause control built,
     * the title / list under the video drawn (ms; -1: not seen).
     */
    val freshLoad: Boolean = false,
    val domMs: Int = -1,
    val controlsMs: Int = -1,
    val pageMs: Int = -1,
    /** Opened from the app: from the tap until the page started loading (ms; -1: unknown). */
    val tapToPageMs: Int = -1,
    /** Opened from the app: how long the app had been open at the tap (ms; -1: unknown). */
    val appOpenMs: Long = -1L,
    /**
     * Opened from the app, measured by the app the same way for every open (a loaded page or one
     * opened inside the loaded page, [OpenTiming]): from the tap until the page said the video
     * plays, and until its first frame was drawn (ms; -1: not seen).
     */
    val tapToPlayingMs: Int = -1,
    val tapToFrameMs: Int = -1
)

/**
 * Bottom navigation tabs. They stay on screen for every browsing page (native screens, YouTube
 * search results / channels / playlists, YouTube Music); only a YouTube video page hides them.
 * [LIBRARY] is labelled "You" on screen, YouTube's name for it. [SHORTS] is shown only while
 * "Hide Shorts" is off ([ShortsTab.tabs]); the order is the bar's, left to right.
 */
enum class AppTab { HOME, MUSIC, SHORTS, SUBSCRIPTIONS, LIBRARY }

/** Which player the media buttons, mini-player and notification belong to. */
enum class PlaybackSource { WEB, OFFLINE }

/** The browse page (search results, channels, playlists) shown inside a tab. */
data class BrowsePageState(val url: String = "", val loading: Boolean = false)

/**
 * An address for the player page ([url], with the resume point). [seekIfShown]: the address
 * names a time that was asked for (a "Continue" card from another device, a link that names a
 * time), which the page jumps to if it already shows that video (BrowserController.open); a
 * resume point the app added itself, or took from its lists (History, Continue watching), never
 * moves a video that is showing.
 */
data class PlayerOpen(val url: String, val seekIfShown: Boolean = false, val then: MusicQueueAdd? = null)

/**
 * A YouTube Music page opened in the Music tab: Explore, or a page under it (New releases, a
 * mood, a shelf's "More"). [page] is null while it loads (or if it failed: [error]).
 */
data class MusicBrowsePage(
    val browseId: String,
    val params: String,
    val title: String,
    val page: YtmPage? = null,
    val loading: Boolean = false,
    val error: String = ""
) {
    val key: String get() = "$browseId|$params"
}

/** A video or song the user wants to download (what the screen knows about it). */
data class DownloadTarget(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val durationSec: Int = 0,
    val isMusic: Boolean = false,
    /** A Short (saved from the Shorts tab): its library row is marked as one. */
    val isShort: Boolean = false,
    /**
     * The For you list it was shown in when its menu was opened (RecLog.SURFACE_HOME on For you,
     * SURFACE_HOME_CHIP in Home's other chips; "" elsewhere): a pick queued from there counts as
     * opened from that list when it plays from the queue (the owner's decision, 25 Dec 2026).
     */
    val listSurface: String = "",
    /**
     * A song from the Music tab (YouTube Music's page in the player, the Music tab's own screens:
     * Quick picks, Liked songs, its playlists): its download keeps the title and artist YouTube
     * Music showed ([OfflineItemEntity.fromMusicTab], [com.example.download.OfflineDownloader.keptNames]).
     * What is done in the Music tab is YouTube Music's (the owner's surface rule, 26 Dec 2026).
     * Not set for the normal player, Home or the You tab's lists and playlists.
     */
    val fromMusicTab: Boolean = false
)

/**
 * What the player's Download button downloads ([StreamShieldViewModel.downloadCurrent]): the video
 * or song open in [v]. A song on YouTube Music's page, or a downloaded song from there, keeps
 * YouTube Music's names; a music video in the normal player gets YouTube's.
 */
fun downloadTargetOf(v: WebVideoState): DownloadTarget = DownloadTarget(
    v.videoId, v.title, v.channel, v.channelId, v.bestDurationSec, v.isMusic,
    fromMusicTab = v.isMusicPage || (v.isOffline && v.fromMusicTab)
)

/** Download in a song's menu in the Music tab's Quick picks: YouTube Music's title and artist, a song from there. */
fun downloadTargetOf(song: MusicSong): DownloadTarget = DownloadTarget(
    song.videoId, song.title, song.artist, song.channelId, song.durationSec, isMusic = true, fromMusicTab = true
)

/**
 * Download in one of the Music tab's own lists (Liked songs, its playlists, their screens): the
 * library's names, which are YouTube Music's for a song liked or saved there, kept by the download
 * ([DownloadTarget.fromMusicTab]).
 */
fun musicTabDownloadTarget(song: PlaylistVideo): DownloadTarget = DownloadTarget(
    song.videoId, song.title, song.channelName, song.channelId, song.durationSec, isMusic = true, fromMusicTab = true
)

/** The quality sheet: options load from YouTube when it opens. */
data class DownloadSheetState(
    val target: DownloadTarget,
    val loading: Boolean = true,
    val options: List<QualityOption> = emptyList(),
    val error: String? = null
)

/** YouTube Music's songs from the current one on (the current song first), from the page. */
data class Upcoming(val listId: String, val songs: List<QueueSong>)

/** [setSleepTimer]'s value for "at the end of this video / song". */
const val SLEEP_END_OF_VIDEO = -1

/** The sleep timer: pauses at [endsAt] (elapsed realtime), or at the end of [videoId] if [endOfVideo]. */
data class SleepTimer(val endsAt: Long = 0L, val endOfVideo: Boolean = false, val videoId: String = "") {
    val active: Boolean get() = endsAt > 0L || endOfVideo
}

/** Suggestions for what is typed in a search screen ([music]: YouTube Music's search). */
data class SearchSuggestions(val query: String = "", val music: Boolean = false, val items: List<String> = emptyList())

/** A topic or topic-page chip's list on Home ([key]: [HomeChip.key]). */
data class ChipFeedState(
    val key: String = "",
    val loading: Boolean = false,
    val videos: List<ChipVideo> = emptyList(),
    val note: String = "",
    val loadedAt: Long = 0L
)

/** The last switch to downloaded songs (Settings → Diagnostics). */
data class FallbackDiagnostics(
    val at: Long = 0L,
    val reason: String = "",
    val songs: Int = 0,
    val back: String = "",
    /** The downloaded songs stopped without being asked (another player took the sound). */
    val stopped: String = ""
)

/**
 * Downloaded items to play, starting at [index]. [play] false: only made ready, paused (the saved
 * songs about to take over from YouTube Music's page, BackgroundSongsRule), so the switch at the
 * song's end starts at once; with no [items], a list made ready that way is let go (the app's
 * player not playing).
 */
data class OfflinePlayRequest(val items: List<OfflineItemEntity>, val index: Int, val startMs: Long = 0L, val play: Boolean = true)

/** Largest gap between two progress writes that still counts as listening (seconds). */
private const val MAX_LISTEN_STEP_SEC = 45

/** The play queue is written this long after its last change (and when the app is left). */
private const val QUEUE_SAVE_DELAY_MS = 3_000L

/** An artist search the app opened is not recorded from the page's address for this long (a slow load). */
private const val UNRECORDED_SEARCH_MS = 60_000L

/** The opening-video placeholder goes away after this at most, or this long after the page loaded. */
private const val PENDING_MAX_MS = 5_000L
private const val PENDING_AFTER_LOAD_MS = 2_500L
/**
 * After the new video's page reports itself: time for YouTube to draw it, then it shows. A video
 * opened inside the loaded page reports itself at once and its first frame came ~1.4 s after the
 * tap on the emulator, so 1.2 s took the placeholder away just before it.
 */
private const val PENDING_AFTER_PAGE_MS = 1_800L
/**
 * Playing but its first frame not reported (shield.js `frame`): at most this, then the page shows.
 * Only a fallback (the frame report comes on current WebViews): "playing" is reported while the
 * video still buffers (~0.6 s for a video opened inside the page), and a 700 ms value took the
 * placeholder away just before the first frame.
 */
private const val PENDING_AFTER_PLAYING_MS = 1_500L
/** After the page reported the first frame: until it is on screen (0.1-0.2 s on the emulator). */
private const val PENDING_AFTER_FRAME_MS = 350L

/** Where the Shorts seen in the Shorts tab are kept (ShortsTab.SEEN_MAX ids, comma-separated). */
private const val SHORTS_PREFS = "shorts_tab"
private const val SHORTS_SEEN_KEY = "seen"

/** New channel pictures are written this long after they arrive (at most once per this). */
private const val AVATARS_SAVE_DELAY_MS = 60_000L

/** Prefetched pictures are decoded this small (only their download is kept, on disk). */
private const val PREFETCH_DECODE_PX = 32

/** A refresh spinner on a web page stops after this at most. */
private const val WEB_REFRESH_MAX_MS = 12_000L

private val CHANNEL_ID_PATTERN = Regex("^UC[A-Za-z0-9_-]{22}$")

/** Listening-log operations, applied in order by one consumer. */
private sealed interface PlayLogOp {
    data class Start(val videoId: String, val at: Long, val position: Int, val duration: Int, val isMusic: Boolean) : PlayLogOp
    data class Progress(val videoId: String, val position: Int, val duration: Int, val ended: Boolean) : PlayLogOp
    /**
     * What happened in the current play's first 30 s ([PlayInterruptions]): written at once (at
     * most one write per flag and play), so a refit never reads a play without what was learned.
     */
    data class Flags(val videoId: String, val flags: Int) : PlayLogOp
}

/** Screens inside the You tab ([AppTab.LIBRARY]). */
sealed interface LibraryRoute {
    data object Root : LibraryRoute
    data object History : LibraryRoute
    data object Downloads : LibraryRoute
    data class Playlist(val id: Long) : LibraryRoute
}

/** A list of songs shown over the Music tab's home: one of the app's YouTube Music playlists, or Liked songs. */
sealed interface MusicListRoute {
    data class Playlist(val id: Long) : MusicListRoute
    data object LikedSongs : MusicListRoute
}

/**
 * One of the app's YouTube Music playlists as a card on the Music tab ("Your playlists"): the
 * first songs' covers (a 2x2 collage from 4 songs on) and its size.
 */
data class MusicPlaylistCard(
    val id: Long,
    val name: String,
    val songCount: Int,
    val coverIds: List<String>
)

/** Which web page a pull-down gesture happened in. */
enum class PullSource { PLAYER, BROWSE }

/** A pull-down in progress on a web page ([distance] in CSS px, about dp). */
data class WebPull(val source: PullSource, val mode: String, val distance: Float)

/** A video the player is opening: shown as a placeholder (thumbnail, title) until it starts. */
data class PendingVideo(val videoId: String, val title: String, val channel: String)

/** A channel as YouTube's page knows it (Subscribe button): id and/or path (/@name). */
data class PageChannel(val id: String, val path: String, val name: String)

/** "Unsubscribe from ...?" for a Subscribed button tapped on a YouTube page. */
data class UnsubscribeRequest(val channelId: String, val name: String)

/** Taps on the page's play/pause button that the page missed (this session), for diagnostics. */
data class TapFixInfo(val count: Int = 0, val lastTop: String = "")

/**
 * Autoplay while the app was hidden (this session), for diagnostics: how the page last moved on
 * ([WebVideoState.autoAdvance], at [methodAt] in wall-clock ms), and how long the gap after the
 * last video that ended in the background lasted ([gapResult], e.g. "started after 6.2 s").
 */
data class AutoplayDiagnostics(val method: String = "", val methodAt: Long = 0L, val gapResult: String = "")

/**
 * How long, after a video ends while the app is hidden, the notification keeps showing "playing"
 * (foreground service and wake lock) while the next video loads.
 */
const val AUTOPLAY_GAP_HOLD_MS = 30_000L

/** Pull distance (dp) at which a release refreshes; the indicator moves at half the finger. */
const val PULL_REFRESH_THRESHOLD_DP = 72f
const val PULL_DRAG_RATE = 0.5f

/** Subscription feed refresh status shown in the Subscriptions tab. */
data class FeedRefreshState(val running: Boolean = false, val lastMessage: String? = null)

/** A backup file that was picked for import, waiting for Merge / Replace. */
data class PendingImport(val text: String, val summary: BackupSummary)

/**
 * Files picked under Settings → Backup & restore → Import, read and waiting for the user's
 * confirmation ([summary]); [leftOutForSync] watched videos and [searchesLeftOut] searches stay
 * out so that sync keeps working. [recordsWithoutSync]: with sync off, the items that sync the
 * library holds afterwards (0 with sync on); the summary says when sync could not be turned on
 * with that many. [localHistory]: with sync on, the watched videos older than 90 days that stay
 * on this phone (local history, SPEC 4; 0 with sync off).
 */
data class ImportPreview(
    val uris: List<Uri>,
    val summary: ImportSummary,
    val leftOutForSync: Int,
    val searchesLeftOut: Int = 0,
    val recordsWithoutSync: Int = 0,
    val localHistory: Int = 0
)

/** An import running in the background: [done] of [total] rows written (0 of 0 while the files are read). */
data class ImportProgress(val done: Int, val total: Int)

/** What the native actions sheet knows about the video currently open in the player. */
data class CurrentVideoActions(
    val videoId: String = "",
    val title: String = "",
    val channelId: String = "",
    val channelName: String = "",
    val subscribed: Boolean = false,
    val liked: Boolean = false,
    val inWatchLater: Boolean = false,
    val notInterested: Boolean = false,
    val playlistIds: Set<Long> = emptySet()
)

@OptIn(ExperimentalCoroutinesApi::class)
class StreamShieldViewModel(application: Application) : AndroidViewModel(application) {

    /**
     * When this view model was made, taken before anything it starts can make a playlist: the
     * one-time playlist kind pass leaves playlists made since alone (LegacyPlaylistKinds). Noted
     * process-wide at once, so another view model's pass that happens to run first keeps them too.
     */
    private val madeAt = System.currentTimeMillis().also { LegacyPlaylistKinds.noteStart(it) }
    private val database = StreamShieldDatabase.getInstance(application)
    private val prefsRepo = UserPreferencesRepository(application)
    private val sponsorBlock = SponsorBlockClient()
    /** Library sync (sync/): one engine per process, shared with SyncWorker; it hears every library change. */
    private val syncEngine = SyncEngine.getInstance(application)
    private val library = LibraryRepository(database.libraryDao(), syncEngine.recorder)
    /** Subscriptions: their feeds, and their pages while YouTube's feeds are down (FeedFallbackRule). */
    private val refresher = SubscriptionRefresher(
        library, uploadsPages = UploadsPageClient(), store = FeedFallbackStore.Prefs(application),
        // Read at each refresh (the monitor is made further down, before any refresh can run).
        online = { network.online.value }
    )
    private val backup = BackupManager(database, prefsRepo, syncEngine.recorder)
    private val offlineDao = database.offlineDao()

    private val _preferencesLoaded = MutableStateFlow(false)
    /**
     * The stored preferences have been read; until then [preferences] holds the defaults (e.g.
     * "Hide Shorts" on), so what depends on a setting that is often changed waits for this: the
     * bottom tabs (no fifth tab popping in) and a Shorts link opened at a cold start.
     */
    val preferencesLoaded: StateFlow<Boolean> = _preferencesLoaded.asStateFlow()

    // Eager: the page script reads the current config synchronously at document start.
    val preferences: StateFlow<ShieldPreferencesState> = prefsRepo.preferencesFlow
        .onEach { _preferencesLoaded.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ShieldPreferencesState())

    /**
     * [preferences] for the pages' config (the three page controllers): the block counters'
     * frequent writes do not count as a change, so the config (with the blocked channels and word
     * filters) is not serialised again for nothing.
     */
    val pagePreferences: Flow<ShieldPreferencesState> = preferences.distinctUntilChanged { a, b -> a.sameExceptCounts(b) }

    /**
     * The stored preferences, read from the store itself: for what must decide by a stored setting
     * before [preferencesLoaded] (a link opened at a cold start), and just after it, when
     * [preferences] may still hold the defaults (AGENTS "preferencesLoaded").
     */
    suspend fun storedPreferences(): ShieldPreferencesState = prefsRepo.preferencesFlow.first()

    /**
     * Music Recap (recap/): its screen over the Music tab, the card in a month's first days and the
     * picture to share. Reads this phone's music plays only when asked; nothing in the background.
     */
    val recap = com.example.recap.RecapController(
        context = application,
        offline = offlineDao,
        library = database.libraryDao(),
        scope = viewModelScope,
        // The stored value, not [preferences]: at a cold start that still holds the defaults.
        dismissed = { prefsRepo.preferencesFlow.first().recapDismissed },
        saveDismissed = { key -> prefsRepo.setRecapDismissed(key) },
        showBanner = { message -> showBanner(message) }
    ).also {
        it.cleanUp()
        if (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG) it.watchTestChanges()
    }

    /** A song tapped in the Recap: played in YouTube Music (not logged as opened from a list). */
    fun playRecapSong(videoId: String) {
        if (videoId.isNotBlank()) openLink("$MUSIC_HOME_URL/watch?v=$videoId")
    }

    /**
     * Blocked channels and word filters as one matcher (Settings → Filters), made again only when
     * they change. The app's lists are filtered with it where they are shown (MainActivity), the
     * Shorts tab's start here; YouTube's pages get the lists in their config (shield.js).
     */
    val contentFilter: StateFlow<ContentFilter> = preferences
        .map { it.blockedChannels to it.wordFilters }
        .distinctUntilChanged()
        .map { (channels, words) -> ContentFilter(channels, words) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ContentFilter.NONE)

    /** The stored theme setting (not [preferences]' default before it is read), and each change. */
    val themeModeSetting: Flow<String> = prefsRepo.preferencesFlow.map { it.themeMode }.distinctUntilChanged()

    // ---- local library ----
    val history: StateFlow<List<WatchedVideo>> = library.history()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Started but not finished videos (not music), newest first. */
    val continueWatching: StateFlow<List<WatchedVideo>> = history
        .map { list -> list.filter { !it.isMusic && it.durationSec > 0 && it.watchedFraction in 0.05f..0.9f }.take(15) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionEntity>> = library.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Ids of every Short in the subscriptions' feeds, for [isKnownShort] (any thread): [feed]
     * leaves them out with "Hide Shorts" on. Read along with [feed], while it is collected.
     */
    @Volatile private var feedShortIds: Set<String> = emptySet()

    /** The subscriptions' newest uploads; "Hide Shorts" leaves Shorts out in the query, before its limit. */
    val feed: StateFlow<List<FeedItemEntity>> = preferences.map { it.hideShorts }.distinctUntilChanged()
        .flatMapLatest { hide ->
            combine(library.feed(LibraryRepository.FEED_LIMIT, hideShorts = hide), library.feedShortIds()) { items, shorts ->
                feedShortIds = shorts
                items
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Watch rows of the feed's videos, by id (the Subscriptions tab's chips; collected only there). */
    val feedWatch: StateFlow<Map<String, WatchEntryEntity>> = library.feedWatchEntries()
        .map { list -> list.associateBy { it.videoId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /**
     * Android lets the app's notifications show (and the "New uploads" channel is not blocked):
     * read at start and each time the app comes to the front ([onNotificationsChecked]).
     */
    private val _notificationsAllowed = MutableStateFlow(UploadNotifications.allowed(application))
    val notificationsAllowed: StateFlow<Boolean> = _notificationsAllowed.asStateFlow()

    /** Settings' "turn notifications on in Android settings" dialog (alerts could not be turned on). */
    private val _uploadAlertsBlockedDialog = MutableStateFlow(false)
    val uploadAlertsBlockedDialog: StateFlow<Boolean> = _uploadAlertsBlockedDialog.asStateFlow()

    /** What the last upload alert check did (Diagnostics; read when Settings opens). */
    private val _uploadAlertStatus = MutableStateFlow(UploadAlertStatus())
    val uploadAlertStatus: StateFlow<UploadAlertStatus> = _uploadAlertStatus.asStateFlow()
    /** When subscriptions were last read from channel pages (Diagnostics; FeedFallbackRule). */
    private val _feedFallbackStatus = MutableStateFlow(FeedFallbackStatus())
    val feedFallbackStatus: StateFlow<FeedFallbackStatus> = _feedFallbackStatus.asStateFlow()

    val playlists: StateFlow<List<PlaylistSummary>> = library.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The You tab's Playlists row (Liked counting its videos only); collected only while the You tab shows. */
    val youTabPlaylists: StateFlow<List<PlaylistSummary>> = library.youTabPlaylists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The Music tab's Liked songs: the Liked list's songs, newest like first (collected while the tab shows). */
    val likedSongs: StateFlow<List<PlaylistVideo>> = library.likedSongs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentSearches: StateFlow<List<SearchHistoryEntity>> = library.recentSearches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The Music tab's own recent searches (this phone only; Home's above are YouTube's, synced). */
    private val musicSearches = MusicSearchHistory(application)

    /** Newest first, all of them kept (the search screen shows the newest few, and matches all). */
    val recentMusicSearches: StateFlow<List<String>> get() = musicSearches.recent

    init {
        viewModelScope.launch(Dispatchers.IO) { musicSearches.load() }
    }

    // Requests for the activity to load a URL in the WebView (the controller lives there).
    private val _openUrlRequests = MutableSharedFlow<PlayerOpen>(extraBufferCapacity = 4)
    val openUrlRequests: SharedFlow<PlayerOpen> = _openUrlRequests

    private val _pendingImport = MutableStateFlow<PendingImport?>(null)
    val pendingImport: StateFlow<PendingImport?> = _pendingImport.asStateFlow()

    private val _importPreview = MutableStateFlow<ImportPreview?>(null)
    val importPreview: StateFlow<ImportPreview?> = _importPreview.asStateFlow()

    /** An import from another app running (null: none); Settings shows it under the Import row. */
    private val _importProgress = MutableStateFlow<ImportProgress?>(null)
    val importProgress: StateFlow<ImportProgress?> = _importProgress.asStateFlow()
    /** Picked files being read for the summary. */
    private val _importReading = MutableStateFlow(false)
    val importReading: StateFlow<Boolean> = _importReading.asStateFlow()
    /** The import this app started (its result is announced once). */
    @Volatile private var importWorkId: java.util.UUID? = null

    private val _feedRefresh = MutableStateFlow(FeedRefreshState())
    val feedRefresh: StateFlow<FeedRefreshState> = _feedRefresh.asStateFlow()

    // ---- navigation ----
    private val _currentTab = MutableStateFlow(AppTab.HOME)
    val currentTab: StateFlow<AppTab> = _currentTab.asStateFlow()

    /** The tab already shown was tapped again on its own screen: its list goes back to the top. */
    private val _tabReselects = MutableSharedFlow<AppTab>(extraBufferCapacity = 1)
    val tabReselects: SharedFlow<AppTab> = _tabReselects

    /**
     * True while the YouTube page is shown instead of the native tab screens. A video page then
     * fills the screen with the player controls; any other page (search results, channel...)
     * keeps the app's tabs under it. False shows the native screens (and the mini-player).
     */
    private val _playerExpanded = MutableStateFlow(false)
    val playerExpanded: StateFlow<Boolean> = _playerExpanded.asStateFlow()

    /**
     * The page the WebView shows or is about to show: set as soon as the app asks for a page (so the
     * screen layout does not flash the previous page's layout) and updated on every navigation.
     */
    private val _webPageUrl = MutableStateFlow(HOME_URL)
    val webPageUrl: StateFlow<String> = _webPageUrl.asStateFlow()

    /**
     * The tab currently showing the browse page instead of its own screen (null: none). Opening
     * a search or channel puts the browse page into the current tab; tapping that tab again, or
     * Back from the first page, returns to the tab's own screen.
     */
    private val _browseTab = MutableStateFlow<AppTab?>(null)
    val browseTab: StateFlow<AppTab?> = _browseTab.asStateFlow()

    private val _browsePage = MutableStateFlow(BrowsePageState())
    val browsePage: StateFlow<BrowsePageState> = _browsePage.asStateFlow()

    // Requests for the activity to load a URL in the browse page.
    private val _browseRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val browseRequests: SharedFlow<String> = _browseRequests

    private val _playbackSource = MutableStateFlow(PlaybackSource.WEB)
    val playbackSource: StateFlow<PlaybackSource> = _playbackSource.asStateFlow()

    // ---- downloads ----
    val offlineItems: StateFlow<List<OfflineItemEntity>> = offlineDao.observeItems()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _downloadSheet = MutableStateFlow<DownloadSheetState?>(null)
    val downloadSheet: StateFlow<DownloadSheetState?> = _downloadSheet.asStateFlow()

    private val _offlinePlayRequests = MutableSharedFlow<OfflinePlayRequest>(extraBufferCapacity = 4)
    val offlinePlayRequests: SharedFlow<OfflinePlayRequest> = _offlinePlayRequests

    /** The offline player fills the screen (true) or shows as the mini-player (false). */
    private val _offlineExpanded = MutableStateFlow(false)
    val offlineExpanded: StateFlow<Boolean> = _offlineExpanded.asStateFlow()

    private val playLog = Channel<PlayLogOp>(Channel.UNLIMITED)
    /** Interruptions and stalls in a play's first 30 s (recommendations' labels and quick exits; main thread). */
    private val interruptions = PlayInterruptions()
    /** The video of the play log's current play (main thread). */
    private var playLogVideo = ""

    private val _libraryRoute = MutableStateFlow<LibraryRoute>(LibraryRoute.Root)
    val libraryRoute: StateFlow<LibraryRoute> = _libraryRoute.asStateFlow()

    private val _showActionsSheet = MutableStateFlow(false)
    val showActionsSheet: StateFlow<Boolean> = _showActionsSheet.asStateFlow()

    /** Video id the user closed the mini-player for; it stays hidden until another video plays. */
    private val _miniPlayerDismissedFor = MutableStateFlow("")
    val miniPlayerDismissedFor: StateFlow<String> = _miniPlayerDismissedFor.asStateFlow()

    private val _browserState = MutableStateFlow(BrowserUiState())
    val browserState: StateFlow<BrowserUiState> = _browserState.asStateFlow()

    private val _videoState = MutableStateFlow(WebVideoState())
    val videoState: StateFlow<WebVideoState> = _videoState.asStateFlow()

    /**
     * A playlist's entries in order; the Liked list without its songs (the You tab's Liked videos:
     * liked songs are the Music tab's Liked songs).
     */
    val playlistItemsFlow: (Long) -> kotlinx.coroutines.flow.Flow<List<PlaylistVideo>> = { id ->
        library.playlists
            .map { lists -> lists.firstOrNull { it.id == id }?.builtIn == BuiltInPlaylist.LIKED.name }
            .distinctUntilChanged()
            .flatMapLatest { liked -> if (liked) library.likedVideos() else library.playlistVideos(id) }
    }

    private val currentVideoId = _videoState.map { it.videoId }.distinctUntilChanged()

    val currentVideoActions: StateFlow<CurrentVideoActions> = combine(
        _videoState,
        library.subscribedIds,
        currentVideoId.flatMapLatest { id -> if (id.isBlank()) flowOf(emptyList()) else library.playlistsContaining(id) },
        library.feedbackTargets(FeedbackType.NOT_INTERESTED),
        playlists
    ) { video, subscribed, containing, notInterested, lists ->
        val likedId = lists.firstOrNull { it.builtIn == BuiltInPlaylist.LIKED.name }?.id
        val laterId = lists.firstOrNull { it.builtIn == BuiltInPlaylist.WATCH_LATER.name }?.id
        val ids = containing.toSet()
        CurrentVideoActions(
            videoId = video.videoId,
            title = video.title,
            channelId = video.channelId,
            channelName = video.channel,
            subscribed = video.channelId.isNotBlank() && video.channelId in subscribed,
            liked = likedId != null && likedId in ids,
            inWatchLater = laterId != null && laterId in ids,
            notInterested = video.videoId in notInterested,
            playlistIds = ids
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CurrentVideoActions())

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()

    /** The Settings page to open on (null: the top list); read once when Settings opens. */
    private val _settingsPage = MutableStateFlow<SettingsPage?>(null)
    val settingsPage: StateFlow<SettingsPage?> = _settingsPage.asStateFlow()

    private val _showSpeedSheet = MutableStateFlow(false)
    val showSpeedSheet: StateFlow<Boolean> = _showSpeedSheet.asStateFlow()

    // ---- the app's YouTube Music playlists (the Music tab; functions under "Music playlists") ----
    /** The YouTube Music playlists as the Music tab's cards, newest first. */
    val musicPlaylists: StateFlow<List<MusicPlaylistCard>> = combine(library.playlists, library.musicPlaylistEntries) { lists, entries ->
        val byList = entries.groupBy { it.playlistId }
        lists.filter { it.builtIn == null && PlaylistKind.of(it.kind) == PlaylistKind.MUSIC }
            .map { p ->
                val songs = byList[p.id].orEmpty()
                MusicPlaylistCard(p.id, p.name, songs.size, songs.take(4).map { it.videoId })
            }
            // Newest first (ids grow as playlists are made here or arrive by sync).
            .sortedByDescending { it.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _musicList = MutableStateFlow<MusicListRoute?>(null)
    /** A music playlist or Liked songs shown over the Music tab's home (null: the home). */
    val musicList: StateFlow<MusicListRoute?> = _musicList.asStateFlow()
    /** Every liked song, newest like first (the Liked songs screen; the shelf shows the newest). */
    val allLikedSongs: StateFlow<List<PlaylistVideo>> = library.likedSongs(ALL_LIKED_SONGS)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _musicSaveTarget = MutableStateFlow<DownloadTarget?>(null)
    /** A song's "Save to playlist" (YouTube Music's ⋮, the Music tab's menus): the app's sheet of YouTube Music playlists (null: closed). */
    val musicSaveTarget: StateFlow<DownloadTarget?> = _musicSaveTarget.asStateFlow()
    private val _musicQueueRequests = MutableSharedFlow<MusicQueueAdd>(extraBufferCapacity = 4)
    /** Songs for YouTube Music's own queue in the player page (BrowserController.musicQueueAdd). */
    val musicQueueRequests: SharedFlow<MusicQueueAdd> = _musicQueueRequests
    private val musicListPlayer = MusicListPlayer(
        scope = viewModelScope,
        lists = TemporaryListClient(),
        open = { url, then -> openMusicList(url, then) },
        queueAdd = { request -> _musicQueueRequests.tryEmit(request) },
        ytmPlaying = { ytmSongInPlayer() },
        banner = { message -> showBanner(message) }
    )

    // ---- play queue (PlayQueueRule; the functions are under "Play queue" below) ----
    private val queueStore = PlayQueueStore(java.io.File(application.noBackupFilesDir, "play_queue.json"))
    private val _playQueue = MutableStateFlow<List<QueuedVideo>>(emptyList())
    /** The videos that play after the current one, before YouTube's autoplay ("Play next" / "Add to queue"). */
    val playQueue: StateFlow<List<QueuedVideo>> = _playQueue.asStateFlow()
    private val _showQueueSheet = MutableStateFlow(false)
    val showQueueSheet: StateFlow<Boolean> = _showQueueSheet.asStateFlow()
    /** Queued videos for the player page (BrowserController starts them although nobody tapped them). */
    private val _queueOpenRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val queueOpenRequests: SharedFlow<String> = _queueOpenRequests
    /** Ends of videos that played (main thread). */
    private val queueEnds = QueueEndWatch()
    /** The last video seen starting to play (main thread): a queued one that starts leaves the queue. */
    private var queueLastStarted = ""
    private var queueLoaded = false
    private var queueDirty = false
    private var queueSaveJob: Job? = null
    private val queueSaveMutex = Mutex()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()
    /** The banner's button, if it has one (SponsorBlock's Undo when the page could not show its own). */
    private val _bannerAction = MutableStateFlow<BannerAction?>(null)
    val bannerAction: StateFlow<BannerAction?> = _bannerAction.asStateFlow()

    private val _isInPipMode = MutableStateFlow(false)
    val isInPipMode: StateFlow<Boolean> = _isInPipMode.asStateFlow()

    /** The app is on screen (between the activity's onStart and onStop). */
    private val _appVisible = MutableStateFlow(true)
    val appVisible: StateFlow<Boolean> = _appVisible.asStateFlow()

    fun setAppVisible(visible: Boolean) {
        _appVisible.value = visible
        // Library sync: pull and push on coming to the front, push what waits on leaving.
        sync.onAppVisible(visible)
        // A "Continue" card from what is here already (a sync on show looks again if it brings more).
        if (visible) lookForContinueOffer("app shown")
        // Back from Android's "Install unknown apps" page: the update goes on (or offers the
        // browser); a release notice past its last day goes.
        if (visible) updater.onAppShown() else updater.onAppHidden()
        // A video opened in the first seconds otherwise waits ~0.5-1 s for the connection
        // (BrowserController.preconnect); the player page ignores this once it holds a page.
        if (visible) _preconnectRequests.tryEmit(Unit)
        if (visible && _currentTab.value == AppTab.HOME) refreshForYou(force = false)
        if (visible && _currentTab.value == AppTab.MUSIC && !_musicPageShown.value) {
            refreshMusicForYou(force = false)
            loadYtmHome(force = false)
            // Back on the Music home on a month's first day (or its 8th): the Recap's card comes
            // (or goes) without a tab switch. Read at most once per period.
            recap.checkCard()
        }
        if (!visible) {
            // A stall going on in a play's first 30 s is noted now. (The screen going off is not
            // an interruption by itself: playback goes on; see PlayInterruptions.)
            val flags = interruptions.onHidden(System.currentTimeMillis())
            if (flags != 0) playLog.trySend(PlayLogOp.Flags(playLogVideo, flags))
        }
        if (!visible) viewModelScope.launch(Dispatchers.IO) {
            forYou.persist()
            musicForYou.persist()
            ChannelAvatars.persist()
        }
        if (!visible) saveQueueNow()
    }

    // ---- For you (Home) ----
    private val homeTopics = HomeTopics(application)
    private val forYou = ForYouRepository(application).also { repo ->
        // This week's videos are searched for the strongest of Home's own topics.
        repo.topics = { HomeChipRule.topics(homeTopics.all(), emptyList(), System.currentTimeMillis(), ForYouRule.FRESH_TOPICS) }
    }
    val forYouState: StateFlow<ForYouRepository.State> = forYou.state
    private val _homeRefreshing = MutableStateFlow(false)
    val homeRefreshing: StateFlow<Boolean> = _homeRefreshing.asStateFlow()
    private var homeRefreshJob: Job? = null

    // ---- Music tab: the app's music home (For you, recently played) or YouTube Music's page ----
    // ---- Home's chip row (HomeChipRule) ----
    private val _homeChips = MutableStateFlow(HomeChipRule.chips(emptyList(), emptyList(), 0L))
    val homeChips: StateFlow<List<HomeChip>> = _homeChips.asStateFlow()
    private val _homeChip = MutableStateFlow("all")
    /** The selected chip's [HomeChip.key]. */
    val homeChip: StateFlow<String> = _homeChip.asStateFlow()
    private val _chipFeed = MutableStateFlow(ChipFeedState())
    val chipFeed: StateFlow<ChipFeedState> = _chipFeed.asStateFlow()
    private val chipFeeds = ConcurrentHashMap<String, ChipFeedState>()
    private val chipLoads: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile
    private var homeChipsBuiltAt = 0L
    /** A topic page opened from Explore that is not in the row (shown after Subs). */
    @Volatile
    private var exploreChip: HomeChip? = null

    /** The songs of YouTube Music's (unfiltered) home, in order: a new listener's first seeds. */
    @Volatile
    private var ytmHomeSongs: List<MusicSong> = emptyList()
    /** Its playlists (ids, in order), for those seeds when the home has few songs. */
    @Volatile
    private var ytmHomePlaylists: List<String> = emptyList()
    private val musicForYou = MusicForYouRepository(application).also { repo ->
        repo.homeSongs = { ytmHomeSongs }
        repo.homePlaylists = { ytmHomePlaylists }
    }
    val musicForYouState: StateFlow<MusicForYouRepository.State> = musicForYou.state
    private val _musicRefreshing = MutableStateFlow(false)
    val musicRefreshing: StateFlow<Boolean> = _musicRefreshing.asStateFlow()
    private var musicRefreshJob: Job? = null
    /** The Music tab shows YouTube Music's page (true) or the app's music home (false). */
    private val _musicPageShown = MutableStateFlow(false)
    val musicPageShown: StateFlow<Boolean> = _musicPageShown.asStateFlow()
    /** YouTube Music pages to open without stopping a song that plays (see BrowserController). */
    private val _musicPageRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val musicPageRequests: SharedFlow<String> = _musicPageRequests
    /** YouTube Music's own home shelves, under the music home's own ones. */
    private val _ytmHome = MutableStateFlow(YtmHomeState())
    val ytmHome: StateFlow<YtmHomeState> = _ytmHome.asStateFlow()
    private var ytmPage: YtmPage? = null
    private var ytmPages = 0
    private var ytmJob: Job? = null
    /** Explore and the pages opened from it, the one shown last (empty: the music home). */
    private val _musicBrowse = MutableStateFlow<List<MusicBrowsePage>>(emptyList())
    val musicBrowse: StateFlow<List<MusicBrowsePage>> = _musicBrowse.asStateFlow()
    /** Pages loaded lately (key -> loaded at, page), so Back and reopening do not load again. */
    private val musicBrowseCache = HashMap<String, Pair<Long, YtmPage>>()

    // ---- fast start: thumbnails ready, player page warmed up ----
    private val prefetchedImages: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _warmUpRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** A YouTube page without a video to load in the (still empty) player page, a few seconds after start. */
    val warmUpRequests: SharedFlow<String> = _warmUpRequests
    private val _preconnectRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Open YouTube's connections from the (still empty) player page; sent when the app comes on screen. */
    val preconnectRequests: SharedFlow<Unit> = _preconnectRequests

    // ---- pull-down on web pages ----
    private val _webPull = MutableStateFlow<WebPull?>(null)
    val webPull: StateFlow<WebPull?> = _webPull.asStateFlow()
    private val _webRefreshing = MutableStateFlow<PullSource?>(null)
    val webRefreshing: StateFlow<PullSource?> = _webRefreshing.asStateFlow()
    private val _reloadRequests = MutableSharedFlow<PullSource>(extraBufferCapacity = 2)
    val reloadRequests: SharedFlow<PullSource> = _reloadRequests
    private var refreshSawLoading = false
    private var refreshTimeoutJob: Job? = null

    /**
     * The player page lies fully under the app's tabs (a minimized video or song): nobody sees
     * it, so its page script skips tidying it (labels, prompts) until it shows again.
     */
    private val _playerPageCovered = MutableStateFlow(false)
    val playerPageCovered: StateFlow<Boolean> = _playerPageCovered.asStateFlow()

    fun setPlayerPageCovered(covered: Boolean) {
        _playerPageCovered.value = covered
    }

    /**
     * The player page is shown full size: an open video, or YouTube Music shown in the Music tab
     * (not the floating card, the mini-player or under the tabs). Its own chips on the video
     * (SponsorBlock's Skip and Undo) are shown only then; the app's banner stands in otherwise.
     */
    val playerPageFull: StateFlow<Boolean> by lazy {
        combine(_playerExpanded, playerPullMode) { expanded, pull -> expanded || pull == "refresh" }
            .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)
    }

    /** What a pull-down does on the player page: minimize a video, refresh YouTube Music. */
    val playerPullMode: StateFlow<String> by lazy {
        combine(_playerExpanded, _webPageUrl, _browserState, _currentTab, _musicPageShown) { expanded, pageUrl, browser, tab, musicPage ->
            when {
                expanded && isYouTubeVideoPage(pageUrl) -> "minimize"
                !expanded && tab == AppTab.MUSIC && musicPage && browser.url.startsWith(MUSIC_HOME_URL) -> "refresh"
                else -> "off"
            }
        }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, "off")
    }

    // ---- opening a video: placeholder until it plays ----
    /** Diagnostics: when the app was opened, and the last video it asked the player page to open. */
    private val appStartedAt = android.os.SystemClock.elapsedRealtime()
    private var lastOpen: OpenRequest? = null
    /** The open [lastOpen] replaced: kept if the new tap only showed the video it had opened ([OpenTiming.afterSameVideo]). */
    private var openBefore: OpenRequest? = null

    private val _pendingVideo = MutableStateFlow<PendingVideo?>(null)
    val pendingVideo: StateFlow<PendingVideo?> = _pendingVideo.asStateFlow()
    private var pendingVideoJob: Job? = null
    /** When the placeholder's current clear job fires (uptime ms); later requests do not delay it. */
    private var pendingClearAt = Long.MAX_VALUE

    // ---- Subscribe buttons on YouTube pages ----
    private val _unsubscribeRequest = MutableStateFlow<UnsubscribeRequest?>(null)
    val unsubscribeRequest: StateFlow<UnsubscribeRequest?> = _unsubscribeRequest.asStateFlow()
    // ---- YouTube's Like / Dislike buttons (kept in the app) ----
    @Volatile
    private var likedSnapshot: Set<String> = emptySet()
    @Volatile
    private var dislikedSnapshot: Set<String> = emptySet()
    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    /** Every liked video and song (the Liked list's ids): the Music tab's menus say Add or Remove. */
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()
    private val _likesChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    /** Likes or dislikes changed: the page's Like buttons show the new state. */
    val likesChanged: SharedFlow<Unit> = _likesChanged
    private var lastLikeTap = 0L
    /** A song liked before the app had its details (main thread): its first state report with them fills its row. */
    private var blankLikedSong: String? = null

    private val _subscriptionsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    /** The pages re-check their Subscribe buttons when this fires. */
    val subscriptionsChanged: SharedFlow<Unit> = _subscriptionsChanged
    /** Read on the pages' JavaScript bridge threads. */
    @Volatile
    private var subscribedSnapshot: Set<String> = emptySet()
    /** "/@name" (lowercase) -> channel id, learned when a handle is resolved. */
    private val channelHandles = ConcurrentHashMap<String, String>()

    // ---- the Shorts tab (ShortsTab; its page is ShortsPageController's) ----
    private val shortsPlayback = ShortsPlayback()
    private val _shortsPlaying = MutableStateFlow(false)
    /** A Short plays in the Shorts tab (the screen stays on). */
    val shortsPlaying: StateFlow<Boolean> = _shortsPlaying.asStateFlow()
    /** The Short last reported by the Shorts page (its title and channel for Like). */
    @Volatile
    private var lastShort: WebVideoState? = null
    private val _shortsCommands = MutableSharedFlow<ShortsCommand>(extraBufferCapacity = 8)
    /** Play / pause for the Shorts page ([ShortsCommand.PLAY_SHORTS], [ShortsCommand.PAUSE_SHORTS]). */
    val shortsCommands: SharedFlow<ShortsCommand> = _shortsCommands
    private val _shortsOpenRequests = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** A Short to show in the Shorts page (a link, a Short tapped in a list or a page). */
    val shortsOpenRequests: SharedFlow<String> = _shortsOpenRequests
    private val _shortsReleaseRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** "Hide Shorts" was turned on: the Shorts page is let go. */
    val shortsReleaseRequests: SharedFlow<Unit> = _shortsReleaseRequests
    /** The tab a Short was opened from (Back on the Shorts tab returns there); null: Home. */
    private var shortsReturnTab: AppTab? = null
    /** Shorts seen in the tab, oldest first (not put first again); main thread, saved on leaving. */
    private val shortsSeen = LinkedHashSet<String>()
    @Volatile
    private var shortsSeenSnapshot: Set<String> = emptySet()
    private var shortsSeenDirty = false

    /** The Shorts tab's page is on screen (not under a video, a page or the browse page). */
    val shortsShown: StateFlow<Boolean> =
        combine(_currentTab, _playerExpanded, _browseTab, preferences.map { it.hideShorts }.distinctUntilChanged()) { tab, expanded, browse, hide ->
            tab == AppTab.SHORTS && !expanded && browse != AppTab.SHORTS && !hide
        }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The app around the Shorts tab can be watched: on screen, not in picture-in-picture, no Settings over it. */
    private val shortsWatchable: Flow<Boolean> =
        combine(_appVisible, _isInPipMode, _showSettings) { visible, pip, settings -> visible && !pip && !settings }
            .distinctUntilChanged()

    /** ... and can be watched ([shortsShown] and [shortsWatchable]). */
    val shortsActive: StateFlow<Boolean> =
        combine(shortsShown, shortsWatchable) { shown, watchable -> shown && watchable }
            .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The subscriptions' uploads are on screen ([SubscriptionFeedSeen]): upload alerts count them as seen. */
    private val subscriptionFeedShown: StateFlow<Boolean> =
        combine(
            combine(_currentTab, _playerExpanded, _browseTab, _homeChip) { tab, expanded, browse, chip ->
                SubscriptionFeedSeen.shown(tab, expanded, browse, chip, appShown = true)
            },
            shortsWatchable
        ) { shown, appShown -> shown && appShown }
            .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        // Two inputs, not one: the tab coming into view pauses the player, the app coming back
        // (from the background, PiP or Settings) never does (ShortsPlayback).
        viewModelScope.launch {
            combine(shortsShown, shortsWatchable) { shown, watchable -> shown to watchable }.collect { (shown, watchable) ->
                val video = _videoState.value
                val player = ShortsPlayerNow.of(video.videoId, video.isPlaying, video.pageUserPaused)
                runShortsCommands(shortsPlayback.update(shown, watchable, player, _shortsPlaying.value))
                if (!shown || !watchable) saveShortsSeen()
            }
        }
        // Whichever starts last wins: the player started (notification, headset, a video opened).
        viewModelScope.launch {
            _videoState.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                if (playing) runShortsCommands(shortsPlayback.onPlayerStarted())
            }
        }
        // "Hide Shorts" turned on: the tab goes (Home shows if it was open) and so does its page.
        viewModelScope.launch {
            preferences.map { it.hideShorts }.distinctUntilChanged().collect { hide ->
                if (!hide) return@collect
                if (_browseTab.value == AppTab.SHORTS) _browseTab.value = null
                if (_currentTab.value == AppTab.SHORTS) _currentTab.value = shortsReturnTab ?: AppTab.HOME
                shortsReturnTab = null
                shortsPlayback.onReleased()
                _shortsPlaying.value = false
                _shortsReleaseRequests.tryEmit(Unit)
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = getApplication<Application>().getSharedPreferences(SHORTS_PREFS, android.content.Context.MODE_PRIVATE)
                .getString(SHORTS_SEEN_KEY, "").orEmpty().split(',').filter { it.length == 11 }
            withContext(Dispatchers.Main) {
                val newer = shortsSeen.toList()
                shortsSeen.clear()
                shortsSeen.addAll(saved)
                shortsSeen.addAll(newer)
                shortsSeenSnapshot = shortsSeen.toSet()
            }
            // The library's rows of these Shorts (liked, disliked or saved before rows were marked,
            // or written by sync without the mark) are marked now: For you counts them half.
            library.markShorts(saved)
        }
    }

    private fun runShortsCommands(commands: List<ShortsCommand>) {
        for (command in commands) {
            if (command == ShortsCommand.PAUSE_PLAYER) PlaybackCommands.send(PlaybackCommand.PAUSE)
            else _shortsCommands.tryEmit(command)
        }
    }

    /** The Shorts page's state ([state] of the Short on screen; main thread). */
    fun onShortsState(state: WebVideoState) {
        if (state.videoId.isNotBlank()) {
            val swiped = state.videoId != lastShort?.videoId
            lastShort = state
            if (swiped) loadShortsDislikes()
            if (state.isPlaying && shortsSeen.add(state.videoId)) {
                while (shortsSeen.size > ShortsTab.SEEN_MAX) shortsSeen.remove(shortsSeen.first())
                shortsSeenSnapshot = shortsSeen.toSet()
                shortsSeenDirty = true
            }
        }
        val was = _shortsPlaying.value
        _shortsPlaying.value = state.isPlaying
        if (state.isPlaying && !was) runShortsCommands(shortsPlayback.onShortsStarted(_videoState.value.isPlaying))
    }

    /** The Shorts page was let go (nothing plays there now). */
    fun onShortsReleased() {
        shortsPlayback.onReleased()
        _shortsPlaying.value = false
    }

    private fun saveShortsSeen() {
        if (!shortsSeenDirty) return
        shortsSeenDirty = false
        val text = shortsSeen.joinToString(",")
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<Application>().getSharedPreferences(SHORTS_PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putString(SHORTS_SEEN_KEY, text).apply()
        }
    }

    /**
     * The watch history was cleared (here, or another device's clear arrived by sync): the
     * Shorts seen in the tab are viewing history too and go with it (main thread).
     */
    private fun forgetShortsSeen() {
        shortsSeen.clear()
        shortsSeenSnapshot = emptySet()
        shortsSeenDirty = false
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<Application>().getSharedPreferences(SHORTS_PREFS, android.content.Context.MODE_PRIVATE)
                .edit().remove(SHORTS_SEEN_KEY).apply()
        }
    }

    /**
     * [videoId] is a Short (liked, disliked or saved in the Shorts tab): kept with the Shorts seen
     * there and written now, so the library opens it in the tab later, also after a crash.
     */
    private fun rememberShort(videoId: String) {
        if (shortsSeen.add(videoId)) {
            while (shortsSeen.size > ShortsTab.SEEN_MAX) shortsSeen.remove(shortsSeen.first())
            shortsSeenSnapshot = shortsSeen.toSet()
            shortsSeenDirty = true
        }
        saveShortsSeen()
    }

    /** A Short the app knows as one: in the subscriptions' feed, or played in the Shorts tab. */
    private fun isKnownShort(videoId: String): Boolean =
        videoId in shortsSeenSnapshot || videoId in feedShortIds

    /** [videoId] is a Short the app knows from memory (the Shorts tab, the feeds; NativeVideoRule). Main thread. */
    fun knownShortNow(videoId: String): Boolean = isKnownShort(videoId)

    /** [videoId] is a Short the library knows (its row marked, or a feed's Short; NativeVideoRule). */
    suspend fun libraryKnowsShort(videoId: String): Boolean = try {
        withContext(Dispatchers.IO) { library.knownAsShort(videoId) }
    } catch (_: Exception) {
        false
    }

    /**
     * The player's [video] is a Short: the player page shows it at its /shorts/ address, or the
     * app knows it as one ([isKnownShort]). Its library row is then marked as a Short, which For
     * you counts half when liked or disliked (ForYouRule version 8). Any thread.
     */
    private fun isPlayerShort(video: WebVideoState): Boolean {
        val id = video.videoId
        if (id.isBlank()) return false
        return ShortsTab.shortId(video.url) == id || ShortsTab.shortId(_webPageUrl.value) == id || isKnownShort(id)
    }

    private val _shortsSaveTarget = MutableStateFlow<DownloadTarget?>(null)
    /** "Save to playlist" in a Short's menu: the app's playlist sheet for this Short (null: closed). */
    val shortsSaveTarget: StateFlow<DownloadTarget?> = _shortsSaveTarget.asStateFlow()

    /** "Save to playlist" was tapped in YouTube's menu of the Short on screen (no sign-in prompt). */
    fun onShortsSave(videoId: String) {
        if (videoId.isBlank()) return
        val short = lastShort?.takeIf { it.videoId == videoId }
        rememberShort(videoId)
        _shortsSaveTarget.value = DownloadTarget(
            videoId = videoId,
            title = short?.title.orEmpty(),
            channelName = short?.channel.orEmpty(),
            channelId = short?.channelId.orEmpty(),
            durationSec = short?.bestDurationSec ?: 0,
            isShort = true
        )
    }

    fun closeShortsSave() {
        _shortsSaveTarget.value = null
    }

    /**
     * Where the Shorts page starts ([resumeId]: the Short it was left on, after the page was let
     * go) and the app's own Shorts to show first (ShortsTab.startQueue).
     */
    suspend fun shortsStart(resumeId: String?): Pair<String, List<String>> {
        // Blocked channels and word filters: their Shorts are not put first.
        val feed = contentFilter.value.feed(withContext(Dispatchers.IO) { library.feed().first() })
        val queue = ShortsTab.startQueue(feed, shortsSeenSnapshot, dislikedSnapshot, System.currentTimeMillis())
        return ShortsTab.startUrl(queue, resumeId) to queue
    }

    /**
     * A Short opened from a list, a page or a link: the Shorts tab plays it, as in the YouTube
     * app (with "Hide Shorts" on, the player page does, as before). Back returns to the tab it
     * came from. Returns false if [url] is not for the tab.
     */
    private fun openShort(url: String, hideShorts: Boolean = preferences.value.hideShorts): Boolean {
        if (hideShorts || ShortsTab.shortId(url) == null) return false
        _showSettings.value = false
        _showActionsSheet.value = false
        _playerExpanded.value = false
        val from = _currentTab.value
        if (from != AppTab.SHORTS) shortsReturnTab = from
        if (_browseTab.value == AppTab.SHORTS) _browseTab.value = null
        _currentTab.value = AppTab.SHORTS
        _shortsOpenRequests.tryEmit(url)
        return true
    }

    // ---- diagnostics ----
    private val _tapFixes = MutableStateFlow(TapFixInfo())
    val tapFixes: StateFlow<TapFixInfo> = _tapFixes.asStateFlow()
    private var pageTapFixes = 0

    // ---- YouTube's bot check ("Sign in to confirm you're not a bot") ----
    private val _botCheck = MutableStateFlow<BotCheckNotice?>(null)
    /** The video page shows what the bot check means and what to do (BotCheckMessage). */
    val botCheck: StateFlow<BotCheckNotice?> = _botCheck.asStateFlow()
    private val _botCheckStats = MutableStateFlow(BotCheckStats())
    /** Bot checks this session, for Settings → Diagnostics. */
    val botCheckStats: StateFlow<BotCheckStats> = _botCheckStats.asStateFlow()

    /** Where each watched video was left (newest history entry per video), for ResumeRule. */
    @Volatile
    private var resumePoints: Map<String, WatchedVideo> = emptyMap()

    private val _autoplayDiagnostics = MutableStateFlow(AutoplayDiagnostics())
    val autoplayDiagnostics: StateFlow<AutoplayDiagnostics> = _autoplayDiagnostics.asStateFlow()

    private val _lastStart = MutableStateFlow<StartDiagnostics?>(null)
    val lastStart: StateFlow<StartDiagnostics?> = _lastStart.asStateFlow()

    // ---- downloaded songs when the connection is gone (FallbackRule) and the up-next cache ----
    private val network = NetworkMonitor(application)

    /** Whether the phone's network costs data: which "Video quality" choice applies. */
    val networkKind: StateFlow<NetworkKind> get() = network.kind

    /**
     * The video quality the player page applies now: YouTube's level name for the choice on the
     * current network ("auto": YouTube's own). Eager: the page reads its config at document start.
     */
    val pageQuality: StateFlow<String> = combine(preferences, network.kind) { p, kind ->
        VideoQuality.forNetwork(p.qualityWifi, p.qualityMobile, kind).level
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, VideoQuality.AUTO.level)

    // ---- Ask about this video (optional, the user's own Gemini key; ai/AskController) ----
    private val geminiKeys = com.example.ai.GeminiKeyStore(application)
    private val _askTranscriptRequests = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** The player page is asked for a video's captions (BrowserController.askTranscript). */
    val askTranscriptRequests: SharedFlow<String> = _askTranscriptRequests
    private val _seekRequests = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    /** A time in an Ask answer was tapped (BrowserController.seekTo). */
    val seekRequests: SharedFlow<Int> = _seekRequests
    // The language is read at each request (Settings → Ask), not captured once.
    private val askController = com.example.ai.AskController(viewModelScope, geminiKeys, language = { preferences.value.askLanguage }) {
        _askTranscriptRequests.tryEmit(it)
    }
    val ask: StateFlow<com.example.ai.AskUiState> = askController.state
    val geminiHasKey: StateFlow<Boolean> = geminiKeys.hasKey
    val geminiKeyStatus: StateFlow<String> = askController.keyStatus

    // ---- Synced lyrics (Settings → Playback; com.example.lyrics) ----
    private val lyricsController = com.example.lyrics.LyricsController(viewModelScope) {
        com.example.lyrics.LyricsService.get(getApplication())
    }
    /** The Lyrics sheet: its song, status and lines. Collected only where the sheet is drawn. */
    val lyrics: StateFlow<com.example.lyrics.LyricsUiState> = lyricsController.state
    /** The line playing in YouTube Music's page (-1: none), for the sheet. */
    val lyricLine: StateFlow<Int> = lyricsController.line
    /** The sheet is open (without the line changes, for the app's top level). */
    val lyricsOpen: StateFlow<Boolean> = lyricsController.open
    /** Line times for the player page while its song's synced lyrics show (BrowserController). */
    val lyricPageTimes: StateFlow<com.example.lyrics.PageLyricTimes?> = lyricsController.pageTimes

    init {
        // The sheet follows the song that plays (a lookup only while it is open and seen).
        viewModelScope.launch {
            combine(_videoState, _playbackSource) { video, source -> LyricsAvailability.songOf(video, source) }
                .distinctUntilChanged()
                .collect { (song, player) -> lyricsController.onSong(song, player) }
        }
        viewModelScope.launch { _appVisible.collect { lyricsController.onVisible(it) } }
        viewModelScope.launch {
            preferences.map { it.syncedLyrics }.distinctUntilChanged().collect { on -> if (!on) lyricsController.close() }
        }
        // Once: lyrics kept for downloads that are gone (deleted during their lookup, or the app
        // ended in between). One listing of a small folder; the downloads are read only if it has files.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cache = com.example.lyrics.LyricsCache(com.example.lyrics.LyricsCache.dirOf(getApplication<Application>().noBackupFilesDir))
                if (cache.keptIds().isNotEmpty()) cache.pruneKept(offlineDao.allItems().mapTo(HashSet()) { it.videoId })
            } catch (_: Exception) {
            }
        }
    }

    /** Android has a working internet connection (the default network, validated). */
    val networkOnline: StateFlow<Boolean> get() = network.online

    /** When [networkOnline] last changed (elapsed realtime; the native player's stall watchdog). */
    val networkChangedAt: Long get() = network.changedAt
    private val upNext = UpNextCache(application, viewModelScope)
    val upNextStats: StateFlow<UpNextCache.Stats> = upNext.stats

    /** The kept loudness of the user's downloaded songs (volume levelling; DownloadLoudness). */
    private val downloadLoudness = com.example.offline.DownloadLoudness(application)

    /**
     * Volume levelling of a song the app's player plays (loudness above YouTube Music's target,
     * volume), as YouTube Music's page would play it: songs saved for later ([UpNextCache]) and
     * the user's own downloaded songs (DownloadLoudness.levels: manual and smart downloads of
     * songs, never videos). Null (volume 1) with "Volume levelling" off (read live), for videos
     * and for songs whose loudness is not known. Any thread (the offline player asks while
     * building its list off the main thread).
     */
    fun savedSongLevelling(item: OfflineItemEntity): Pair<Double, Float>? = when {
        !preferences.value.volumeLevelling -> null
        item.origin == UpNextCache.ORIGIN -> upNext.levelling(item.videoId)
        else -> downloadLoudness.levelling(item)
    }

    /** When the last loudness backfill of downloaded songs started (elapsed realtime; 0: never). */
    private var loudnessBackfillAt = 0L
    private var loudnessBackfill: Job? = null

    init {
        // Downloaded songs without a kept loudness (made before it was kept, or whose lookup
        // failed) are looked up a few at a time while online and levelling is on: a minute after
        // start, then at most once an hour when the connection comes (back) or the setting is
        // turned on, and an hour after a run that took its limit. Never per play; nothing is asked
        // while all are known.
        viewModelScope.launch {
            delay(com.example.offline.DownloadLoudness.BACKFILL_FIRST_DELAY_MS)
            combine(network.online, preferences.map { it.volumeLevelling }.distinctUntilChanged()) { online, on -> online && on }
                .distinctUntilChanged()
                .collect { go -> if (go) backfillDownloadLoudness() }
        }
    }

    private fun backfillDownloadLoudness() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (loudnessBackfill?.isActive == true) return
        if (loudnessBackfillAt > 0L && now - loudnessBackfillAt < com.example.offline.DownloadLoudness.BACKFILL_EVERY_MS) return
        loudnessBackfillAt = now
        loudnessBackfill = viewModelScope.launch(Dispatchers.IO) {
            try {
                val items = offlineDao.allItems()
                downloadLoudness.prune(items.mapTo(HashSet()) { it.id })
                val max = if (network.kind.value == NetworkKind.WIFI) com.example.offline.DownloadLoudness.BACKFILL_WIFI
                else com.example.offline.DownloadLoudness.BACKFILL_MOBILE
                val run = downloadLoudness.backfill(
                    items, max, com.example.offline.DownloadLoudness.BACKFILL_GAP_MS,
                    online = { network.online.value && preferences.value.volumeLevelling },
                    now = { System.currentTimeMillis() },
                    lookup = { id -> com.example.offline.SongLoudness.fetchOwn(NewPipeSupport.http, id) }
                )
                if (run.asked > 0) {
                    Log.i("StreamShield", "Volume: download loudness looked up for ${run.asked} songs, ${run.found} found" +
                        if (run.stoppedOffline) " (stopped: offline)" else "")
                }
                // More songs than one run takes: the next run an hour later, if still online.
                if (run.asked >= max && !run.stoppedOffline) {
                    viewModelScope.launch(Dispatchers.Main) {
                        delay(com.example.offline.DownloadLoudness.BACKFILL_EVERY_MS)
                        if (network.online.value && preferences.value.volumeLevelling) backfillDownloadLoudness()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("StreamShield", "Volume: download loudness lookup failed: ${e.javaClass.simpleName}")
            }
        }
    }
    @Volatile
    private var upcoming: Upcoming? = null

    /**
     * The song [noteUpNextQueueMiss] last logged (once per song). Declared before `init`: its
     * collectors can reach refreshUpNext at once.
     */
    private var upNextQueueMissFor = ""
    /** YouTube Music songs played before the current one, newest first. */
    private val recentMusic = ArrayDeque<String>()
    /** The YouTube Music song that played last. */
    private var lastMusicId = ""
    /** How long the song playing has played, for the up-next cache's 30 s rule (UpNextRule). */
    private val listenClock = ListenClock()
    /** The song whose 30 s already let the up-next cache start (upNextListenTick, once per song). */
    private var upNextListenedFor = ""
    /** When YouTube Music last played, and since when it is not playing although it should (ms since 1970). */
    private var lastWebPlayingAt = 0L
    private var notPlayingSince = 0L
    private var fallbackActive = false
    /** The song the last switch happened at (at most one switch per song). */
    private var fallbackFromId = ""
    private var noSongsNotedFor = ""
    /** When the switch happened, and until when the notification keeps "playing" (elapsed realtime). */
    private var fallbackStartedAt = 0L
    /** Android reported no connection at the switch (a tap may go back once it is back). */
    private var fallbackOfflineAtSwitch = false
    private var fallbackStartingUntil = 0L
    /** YouTube Music's queue at the switch, and the songs played since (where it continues). */
    private var fallbackQueue: List<QueueSong> = emptyList()
    private var fallbackListId = ""
    private val fallbackPlayed = LinkedHashSet<String>()
    private var fallbackTicks = 0
    /**
     * Back to YouTube Music at the user's tap ([returnToMusicOnTap]): the song asked for, and until
     * when (elapsed realtime) the notification keeps "playing" and the page's reports of another
     * song are left out (one song on the bar, notification and widget throughout).
     */
    private var returningTo = ""
    private var returningUntil = 0L
    /**
     * The song the way back was bringing when the user paused or stopped ([PAUSED_RETURN_MS]):
     * YouTube Music may still start it by itself (shield.js's pause stops only the app's own
     * starts), and it is then paused again, the notification never "playing" in between (from the
     * background the service could not return to the foreground). "" for none. Only while hidden:
     * with the app in front a start may be the user's own tap in YouTube Music's page.
     */
    private var pausedReturnTo = ""
    private var pausedReturnUntil = 0L
    private val _offlinePauseAtEnd = MutableStateFlow(false)
    /** The offline player stops at the end of the song (YouTube Music continues then). */
    val offlinePauseAtEnd: StateFlow<Boolean> = _offlinePauseAtEnd.asStateFlow()
    private val _webStartRequests = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** YouTube Music song pages to open and start (back from downloaded songs). */
    val webStartRequests: SharedFlow<String> = _webStartRequests
    private val _webPauseRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** The web player started by itself while downloaded songs play: pause it again. */
    val webPauseRequests: SharedFlow<Unit> = _webPauseRequests
    private val _fallbackDiagnostics = MutableStateFlow(FallbackDiagnostics())
    val fallbackDiagnostics: StateFlow<FallbackDiagnostics> = _fallbackDiagnostics.asStateFlow()

    // ---- "Play saved songs in the background" (BackgroundSongsRule): the saved songs play in the
    // app's player while it is hidden, YouTube Music's page held (the offline stand-in's hold) ----
    /** Downloaded songs stand in because the app is hidden (BackgroundSongsRule), not for a lost connection. */
    private var fallbackBackground = false
    /** Since when the app is hidden (not visible, not in PiP; elapsed realtime); 0 while it shows. */
    private var hiddenSince = 0L
    private val _pageEndHold = MutableStateFlow("")
    /** The YouTube Music song at whose end the app's player takes over (the page's `config.endHold`); "" for none. */
    val pageEndHold: StateFlow<String> = _pageEndHold.asStateFlow()
    /** The list made ready ahead in the app's player (the armed song and the items), "" for none. */
    private var backgroundPrepared = ""
    /** The songs on the app's player's list while this mode plays, in order. */
    private val backgroundListed = ArrayList<String>()
    private val _offlineAppendRequests = MutableSharedFlow<List<OfflineItemEntity>>(extraBufferCapacity = 8)
    /** Saved songs to add at the end of the app's player's list (OfflinePlayerController). */
    val offlineAppendRequests: SharedFlow<List<OfflineItemEntity>> = _offlineAppendRequests
    private val _offlineSkips = MutableStateFlow<Map<String, List<SponsorSegment>>>(emptyMap())
    /** SponsorBlock's non-music parts of the songs this mode plays (by video id), skipped by the app's player. */
    val offlineSkips: StateFlow<Map<String, List<SponsorSegment>>> = _offlineSkips.asStateFlow()
    private val _backgroundSongsDiagnostics = MutableStateFlow(BackgroundSongsDiagnostics())
    /** Settings → Diagnostics: "Background saved songs". */
    val backgroundSongsDiagnostics: StateFlow<BackgroundSongsDiagnostics> = _backgroundSongsDiagnostics.asStateFlow()
    /**
     * Until when (elapsed realtime) the page, back from saved songs played in the background, may
     * take longer than FallbackRule.START_TIMEOUT_MS to start before the offline stand-in starts.
     */
    private var backgroundReturnGraceUntil = 0L
    private val _playerPageWake = MutableStateFlow(false)
    /**
     * The player page is woken (kept "visible" to Chromium, BrowserController) a few seconds before
     * the last saved song ends while the app is hidden, so the return to it does not start from a
     * page that rested for minutes (BackgroundSongsRule.wakePage).
     */
    val playerPageWake: StateFlow<Boolean> = _playerPageWake.asStateFlow()
    /** Songs whose non-music parts are being looked up (loadBackgroundSkips runs every second while armed). */
    private val backgroundSkipsAsked = HashSet<String>()

    init {
        // At construction only the first value comes (shown): nothing else is read then, as the
        // properties declared further down are not set yet.
        viewModelScope.launch {
            combine(_appVisible, _isInPipMode) { visible, pip -> !visible && !pip }.distinctUntilChanged().collect { hidden ->
                hiddenSince = if (hidden) android.os.SystemClock.elapsedRealtime() else 0L
                // In front, a start of the song paused on the way back may be the user's own tap.
                if (!hidden) pausedReturnTo = ""
                if (fallbackActive && fallbackBackground) backgroundTick()
                else if (_pageEndHold.value.isNotEmpty()) armBackgroundSongs()
            }
        }
        // A song saved meanwhile goes at the end of the app's player's list while the run is unbroken.
        viewModelScope.launch { upNext.stats.collect { if (fallbackActive && fallbackBackground) topUpBackgroundList() } }
    }

    // ---- sleep protection (SleepRule): the sleep timer and "Still watching?" ----
    private val _sleepTimer = MutableStateFlow(SleepTimer())
    private val _sleepLabel = MutableStateFlow("")
    /** While the sleep timer runs: "23 min", or "end" (at the end of the video / song); else "". */
    val sleepLabel: StateFlow<String> = _sleepLabel.asStateFlow()
    private val _showSleepSheet = MutableStateFlow(false)
    val showSleepSheet: StateFlow<Boolean> = _showSleepSheet.asStateFlow()
    /** Last touch or key in the app, or media button (elapsed realtime). */
    @Volatile
    private var lastActivityAt = android.os.SystemClock.elapsedRealtime()
    private var stillAskedAt = 0L
    private val _stillWatching = MutableStateFlow(0L)
    /** While "Still watching?" is asked: when playback pauses without an answer (elapsed realtime); else 0. */
    val stillWatching: StateFlow<Long> = _stillWatching.asStateFlow()

    // Most recent blocked requests (host + path), newest first.
    private val _recentBlocked = MutableStateFlow<List<String>>(emptyList())
    val recentBlocked: StateFlow<List<String>> = _recentBlocked.asStateFlow()

    private val _sponsorSegments = MutableStateFlow<SponsorSegments?>(null)
    val sponsorSegments: StateFlow<SponsorSegments?> = _sponsorSegments.asStateFlow()
    /** The categories the current video's segments were looked up for (a category turned on later needs a new lookup). */
    private var sponsorLookedUp: List<String> = emptyList()
    private val _sponsorDiagnostics = MutableStateFlow<SponsorDiagnostics?>(null)
    /** Settings → Diagnostics: SponsorBlock on the last video (parts found, skipped, undone). */
    val sponsorDiagnostics: StateFlow<SponsorDiagnostics?> = _sponsorDiagnostics.asStateFlow()
    private val _sponsorUndo = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** A segment id to undo on the player page (the banner's Undo; the page's own chip undoes it itself). */
    val sponsorUndo: SharedFlow<String> = _sponsorUndo

    // "Show dislike count" (Return YouTube Dislike, off by default): the estimate for the video on
    // the player page and for the Short in the Shorts tab, each for its own page (setDislikes).
    private val returnDislike = ReturnDislikeClient()

    /** One page's dislike count: the last one known, and the lookup on its way (main thread). */
    private class DislikeSlot {
        val count = MutableStateFlow<DislikeCount?>(null)
        var job: Job? = null
        var videoId = ""
    }
    private val playerDislikeSlot = DislikeSlot()
    private val shortsDislikeSlot = DislikeSlot()
    /** The estimated dislike count of the player page's video (null: none known). */
    val playerDislikes: StateFlow<DislikeCount?> = playerDislikeSlot.count.asStateFlow()
    /** The estimated dislike count of the Short on screen in the Shorts tab (null: none known). */
    val shortsDislikes: StateFlow<DislikeCount?> = shortsDislikeSlot.count.asStateFlow()

    init {
        // Only what can be seen is asked about: a video autoplay opened while the app was hidden
        // or in PiP (no Dislike button there) is looked up when the app is in front again. The
        // stored setting arriving after the first video (a link opened at start) counts too, and
        // so does the Shorts tab coming back into view at a Short not asked about yet.
        viewModelScope.launch {
            combine(_appVisible, _isInPipMode, preferences.map { it.returnDislikeEnabled }, shortsShown) { visible, pip, on, shorts ->
                if (visible && !pip && on) (if (shorts) 2 else 1) else 0
            }.distinctUntilChanged().collect { wanted ->
                if (wanted > 0) {
                    loadPlayerDislikes(enabled = true)
                    loadShortsDislikes(enabled = true)
                }
            }
        }
    }

    // Block counters: increments stay in memory and are flushed to DataStore in batches.
    private val pendingCounts = MutableStateFlow(BlockCounts())
    val blockCounts: StateFlow<BlockCounts> = combine(preferences, pendingCounts) { prefs, pending ->
        BlockCounts(prefs.adsBlockedCount + pending.ads, prefs.requestsBlockedCount + pending.requests)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BlockCounts())
    private var flushJob: Job? = null
    private val flushMutex = Mutex()
    private val progressMutex = Mutex()

    private var bannerJob: Job? = null
    private var sponsorJob: Job? = null
    private var bgSessionActive = false
    private var lastBgSignature = ""

    init {
        viewModelScope.launch { prefsRepo.dropRemovedSettings() }
        viewModelScope.launch(Dispatchers.IO) {
            ChannelAvatars.load(getApplication())
            // Also written a minute after new pictures arrive: with a video playing, Home turns
            // the app into picture-in-picture and it may never stop (and save) before it ends.
            var saving: Job? = null
            ChannelAvatars.all.collect {
                if (saving?.isActive != true) saving = launch {
                    delay(AVATARS_SAVE_DELAY_MS)
                    ChannelAvatars.persist()
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            SmartDownloads.schedule(getApplication(), prefsRepo.preferencesFlow.first().smartSizeMb)
        }
        viewModelScope.launch(Dispatchers.IO) { consumePlayLog() }
        viewModelScope.launch(Dispatchers.IO) {
            if (prefsRepo.preferencesFlow.first().autoBackupEnabled) AutoBackupWorker.schedule(getApplication(), true)
        }
        // New upload alerts: the hourly check only while it can do something (alerts on, a
        // starred channel, notifications allowed); blocked notifications cancel it until the app
        // sees them allowed again.
        viewModelScope.launch(Dispatchers.IO) {
            combine(
                prefsRepo.preferencesFlow.map { it.uploadAlertsEnabled && it.starredChannels.isNotEmpty() }.distinctUntilChanged(),
                _notificationsAllowed
            ) { on, allowed -> on && allowed }
                .distinctUntilChanged()
                .collect { run -> UploadAlertWorker.schedule(getApplication(), run) }
        }
        // The subscriptions' uploads came on screen: alerts will not announce what they show
        // (a refresh while they show does the same, refreshFeedsNow).
        viewModelScope.launch(Dispatchers.IO) {
            subscriptionFeedShown.collect { shown -> if (shown) advanceAlertBaselinesIfOn() }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Once per installation: playlists older versions stored as YouTube Music's (from a
            // music video's isMusic) go back to the You tab (LegacyPlaylistKinds); only those
            // made before this view model, not a YouTube Music playlist made since.
            LegacyPlaylistKinds.runOnce(getApplication(), library, madeBefore = madeAt)
            library.ensureBuiltInPlaylists()
            // Refresh subscriptions on start if the last refresh is older than an hour. The newest
            // refresh decides: a channel whose feed keeps failing never gets a new time.
            val subs = library.allSubscriptions()
            val newest = subs.maxOfOrNull { it.lastRefreshedAt } ?: Long.MAX_VALUE
            if (subs.isNotEmpty() && System.currentTimeMillis() - newest > 60 * 60_000L) refreshFeeds(manual = false)
        }
        viewModelScope.launch {
            PlaybackCommands.flow.collect { command ->
                // Notification, lock screen, headset and the app's own buttons: someone is there.
                noteUserActivity()
                // The user paused or stopped from the notification: no more "playing" between videos.
                if (command == PlaybackCommand.PAUSE || command == PlaybackCommand.STOP ||
                    command == PlaybackCommand.TOGGLE
                ) {
                    endAutoplayGap(GapEnd.USER)
                }
                // A pause (or a toggle of what plays) also ends the holds of a switch between the
                // page and the app's player, or the native video player and the page's: "playing"
                // until the next player starts (up to 45 s on the way back while hidden) would show
                // over the user's pause.
                val pausing = command == PlaybackCommand.PAUSE || command == PlaybackCommand.STOP ||
                    (command == PlaybackCommand.TOGGLE && servicePlaying)
                if (pausing) {
                    val held = switchHold()
                    // On the way back to YouTube Music's page: the song asked for must not play
                    // after this pause when YouTube Music starts it by itself (onVideoState).
                    if (returningTo.isNotEmpty() && hiddenNow()) {
                        pausedReturnTo = returningTo
                        pausedReturnUntil = maxOf(
                            returningUntil, android.os.SystemClock.elapsedRealtime() + PAUSED_RETURN_MS
                        )
                    }
                    endReturning()
                    fallbackStartingUntil = 0L
                    playerSwitchUntil = 0L
                    // The service follows at once when a hold was what kept it "playing": a pause
                    // from inside the app (the sleep timer, "Still watching?") during a hold while
                    // hidden left the notification, the foreground and the wake lock "playing"
                    // until the page's next report. Without a hold the page's paused report
                    // follows; a re-sync from the state before it (still "playing") only ended
                    // the autoplay gap as if the video played (resyncService never touches the gap).
                    // A pause from the notification has updated the service itself; this sends the
                    // same (deduplicated by the signature). Not for STOP: the page may still report
                    // playing, and an update would start the service the user just stopped. Not
                    // while the state is blank (just after a switch, before the next player's
                    // first report): the notification would lose the song's name and cover.
                    if (held && command != PlaybackCommand.STOP && _videoState.value.videoId.isNotBlank()) {
                        resyncService()
                    }
                } else if (command == PlaybackCommand.PLAY || command == PlaybackCommand.TOGGLE ||
                    command == PlaybackCommand.NEXT || command == PlaybackCommand.PREVIOUS
                ) {
                    // The user wants playback again: nothing more is paused for them.
                    pausedReturnTo = ""
                }
                if (command == PlaybackCommand.STOP) {
                    bgSessionActive = false
                    lastBgSignature = ""
                    servicePlaying = false
                    // No push here: it would start before the pause reaches the history. The
                    // pause that follows is written and pushes (writeProgress).
                }
            }
        }
        viewModelScope.launch {
            library.subscribedIds.collect { ids ->
                subscribedSnapshot = ids
                _subscriptionsChanged.tryEmit(Unit)
            }
        }
        viewModelScope.launch {
            playlists
                .map { lists -> lists.firstOrNull { it.builtIn == BuiltInPlaylist.LIKED.name }?.id }
                .distinctUntilChanged()
                .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else library.playlistVideos(id) }
                .collect { videos ->
                    likedSnapshot = videos.mapTo(HashSet()) { it.videoId }
                    _likedIds.value = likedSnapshot
                    _likesChanged.tryEmit(Unit)
                }
        }
        viewModelScope.launch {
            library.feedbackTargets(FeedbackType.DISLIKED).collect { ids ->
                dislikedSnapshot = ids.toHashSet()
                _likesChanged.tryEmit(Unit)
            }
        }
        viewModelScope.launch(Dispatchers.IO) { loadChannelHandles() }
        viewModelScope.launch(Dispatchers.IO) {
            forYou.load()
            refreshForYou(force = false)
        }
        viewModelScope.launch(Dispatchers.IO) { musicForYou.load() }
        viewModelScope.launch {
            // Newest first: reversed, so the newest entry of a video wins.
            library.history(500).collect { list -> resumePoints = list.asReversed().associateBy { it.videoId } }
        }
        // Fast start: YouTube Music's shelves from the last start at once; the first thumbnails
        // of each list downloaded ahead; the player page warmed up with the site used last.
        viewModelScope.launch(Dispatchers.IO) { restoreYtmHome() }
        viewModelScope.launch {
            forYou.state.map { st -> st.items.take(PREFETCH_PER_LIST).map { "https://i.ytimg.com/vi/${it.videoId}/hq720.jpg" } }
                .distinctUntilChanged().collect { prefetchImages(it) }
        }
        viewModelScope.launch {
            musicForYou.state.map { st -> st.items.take(PREFETCH_PER_LIST).map { "https://i.ytimg.com/vi/${it.videoId}/hqdefault.jpg" } }
                .distinctUntilChanged().collect { prefetchImages(it) }
        }
        viewModelScope.launch {
            _ytmHome.map { st -> st.shelves.take(2).flatMap { it.items.take(PREFETCH_PER_LIST / 2) }.map { it.thumbnailUrl } }
                .distinctUntilChanged().collect { prefetchImages(it) }
        }
        viewModelScope.launch {
            delay(WARM_UP_DELAY_MS)
            if (!network.online.value || !_appVisible.value) return@launch
            val music = try {
                withContext(Dispatchers.IO) { library.recentHistory(1).firstOrNull()?.isMusic == true }
            } catch (_: Exception) {
                false
            }
            // Pages without a video (sign-in prompts), which load the site's scripts.
            _warmUpRequests.tryEmit(if (music) "$MUSIC_HOME_URL/library" else "$HOME_URL/feed/library")
        }
        // The up-next cache starts empty (left over if the app was killed); then follow the
        // connection and YouTube Music's playback.
        viewModelScope.launch(Dispatchers.IO) { UpNextCache.clearDir(getApplication()) }
        network.start()
        // The one-second loop (fallbackTick, upNextListenTick, sleepTick, stillWatchingTick) runs
        // only while something needs it (TickNeedRule; ensureTicker, at the end of this class).
        viewModelScope.launch { network.online.collect { online -> if (online) refreshUpNext() } }
        // Wi-Fi or mobile data: how many next songs are saved (UpNextRule.ahead).
        viewModelScope.launch { network.kind.drop(1).collect { refreshUpNext() } }
        // Ask: another video closes the sheet of the previous one (its conversation is kept).
        viewModelScope.launch {
            _videoState.map { it.videoId }.distinctUntilChanged().collect { askController.onVideoChanged(it) }
        }
        viewModelScope.launch {
            preferences.map { it.upNextCacheEnabled }.distinctUntilChanged().collect { on ->
                if (on) refreshUpNext() else if (!fallbackActive) upNext.clear()
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Navigation & page state
    // ---------------------------------------------------------------------------------------

    /**
     * The player page's address or loading state changed. [revisit]: the page went back in its
     * history to this address (BrowserController sees pages after it), so a search page there
     * was recorded when it was first made and is not recorded again.
     */
    fun onPageChanged(url: String, loading: Boolean, revisit: Boolean = false) {
        val previousUrl = _browserState.value.url
        _browserState.value = BrowserUiState(url = url, isLoading = loading)
        // Another page starts loading in the player page: the bot check's message was about the old one.
        _botCheck.value?.let { if (loading && BotCheck.shownOn(it, url) == null) _botCheck.value = null }
        if (loading) extractYouTubeVideoId(url)?.let { id ->
            lastOpen = OpenTiming.started(lastOpen, id, android.os.SystemClock.elapsedRealtime())
        }
        if (url != previousUrl) {
            _webPageUrl.value = url
            handleSearchPage(url, revisit)
        }
        if (_webRefreshing.value == PullSource.PLAYER) onRefreshLoading(loading)
        val pending = _pendingVideo.value
        if (pending != null && !loading && extractYouTubeVideoId(url) == pending.videoId) {
            // The page is there; if the video does not start on its own, show the page anyway.
            schedulePendingClear(PENDING_AFTER_LOAD_MS)
        }
    }

    /**
     * The player page opened [videoId] inside the loaded YouTube page instead of loading it
     * (BrowserController.open). [navigated]: the page is moving to it, which counts as the new
     * page having started (the placeholder then waits for its first frame); otherwise the page
     * had that video already and nothing new is coming, so the placeholder goes now.
     * [stillComing]: the page is still bringing it from an earlier open (a second tap while it
     * loads); Diagnostics keep timing that open from its own tap.
     */
    fun onOpenedInPage(videoId: String, navigated: Boolean, stillComing: Boolean = false) {
        val now = android.os.SystemClock.elapsedRealtime()
        lastOpen = when {
            // Nothing started: Diagnostics keep the times of the open that did start it.
            !navigated -> OpenTiming.afterSameVideo(lastOpen, openBefore, videoId)
            stillComing -> OpenTiming.afterStillComing(lastOpen, openBefore, videoId, now)
            else -> OpenTiming.started(lastOpen, videoId, now)
        }
        if (!navigated && _pendingVideo.value?.videoId == videoId) clearPendingVideo()
    }

    /** YouTube logo (or an in-page link to YouTube's home page): the app's Home tab instead. */
    fun onHomeLogoTapped() {
        if (_currentTab.value == AppTab.MUSIC && !_playerExpanded.value && _musicPageShown.value &&
            _browserState.value.url.startsWith(MUSIC_HOME_URL)
        ) return
        _browseTab.value = null
        _playerExpanded.value = false
        _showActionsSheet.value = false
        _currentTab.value = AppTab.HOME
    }

    /** Page changes in the browse page (loading bar, searches typed into YouTube's search box). */
    fun onBrowsePageChanged(url: String, loading: Boolean) {
        val previous = _browsePage.value.url
        _browsePage.value = BrowsePageState(url, loading)
        if (url != previous) handleSearchPage(url)
        if (_webRefreshing.value == PullSource.BROWSE) onRefreshLoading(loading)
    }

    private var lastSearchRedirect = ""

    /**
     * A YouTube Music search page the app opened without it being a search the user made (an
     * artist tapped whose channel is not known, [openMusicArtist]) and when: its address is not
     * recorded either. Dropped when another search page shows, after [UNRECORDED_SEARCH_MS], or
     * when the user makes a search.
     */
    private var unrecordedMusicSearch: Pair<String, Long>? = null

    /** True when [query] on YouTube Music's search page is the one [unrecordedMusicSearch] holds. */
    private fun isUnrecordedMusicSearch(query: String): Boolean {
        val (q, at) = unrecordedMusicSearch ?: return false
        if (q.equals(query, ignoreCase = true) && android.os.SystemClock.elapsedRealtime() - at < UNRECORDED_SEARCH_MS) return true
        unrecordedMusicSearch = null
        return false
    }

    /**
     * Searches typed into YouTube's or YouTube Music's own search box land on a results page.
     * If the "query" is really a pasted link, open the link instead; otherwise remember the query:
     * YouTube's in Home's search history (it feeds Home's chips), YouTube Music's in the Music
     * tab's own (the app's own music searches land here too; recording one twice changes nothing).
     * Not recorded: a page reached by Back ([revisit]: recorded when it was made; again would put
     * it above the search made after it) and an artist search the app made for a tap.
     */
    private fun handleSearchPage(url: String, revisit: Boolean = false) {
        val uri = try { Uri.parse(url) } catch (_: Exception) { return }
        val music = uri.host == "music.youtube.com"
        val query = when {
            music && uri.path == "/search" -> uri.getQueryParameter("q")
            !music && uri.path == "/results" -> uri.getQueryParameter("search_query")
            else -> null
        }?.trim().orEmpty()
        if (query.isEmpty()) return
        val link = youTubeLinkOrNull(query)
        if (link != null) {
            if (link != lastSearchRedirect) {
                lastSearchRedirect = link
                openLink(link)
            }
            return
        }
        if (music && isUnrecordedMusicSearch(query)) return
        if (revisit) return
        viewModelScope.launch(Dispatchers.IO) {
            if (music) musicSearches.record(query) else library.recordSearch(query)
        }
    }

    fun onVideoState(state: WebVideoState) {
        if (pausedReturnTo.isNotEmpty()) {
            when {
                android.os.SystemClock.elapsedRealtime() >= pausedReturnUntil || !hiddenNow() -> pausedReturnTo = ""
                state.isPlaying && state.videoId == pausedReturnTo && _playbackSource.value == PlaybackSource.WEB -> {
                    // YouTube Music started the song the way back asked for, after the user's
                    // pause: paused again, and shown paused (the service, out of the foreground
                    // since the pause, could not return to it from the background). The page's
                    // paused report follows.
                    pausedReturnTo = ""
                    _webPauseRequests.tryEmit(Unit)
                    applyVideoState(state.copy(isPlaying = false, playRequested = false, pageUserPaused = true))
                    return
                }
                // Something else plays (another song the user started): theirs.
                state.isPlaying -> pausedReturnTo = ""
            }
        }
        if (returningUntil != 0L && _playbackSource.value == PlaybackSource.WEB) {
            val now = android.os.SystemClock.elapsedRealtime()
            when {
                now >= returningUntil -> endReturning()
                // Something plays (the song asked for, or another the user opened meanwhile): the
                // notification follows the page again.
                state.isPlaying -> endReturning()
                // The page still on the song it was held at, paused (it moves within a second or two).
                state.videoId != returningTo -> return
                // The user paused the song asked for: no more "playing" for it.
                state.pageUserPaused -> endReturning()
            }
        }
        if (_playbackSource.value != PlaybackSource.WEB) {
            // While a download plays, the (paused) web player's reports are not the current video,
            // unless the web page starts playing (e.g. a song tapped in YouTube Music): then it
            // takes over the mini-player, notification and media buttons.
            if (!state.isPlaying || state.videoId.isBlank()) return
            if (fallbackActive && !webPageInView()) {
                // YouTube Music started a song by itself (its data arrived late): the downloaded
                // songs go on, and YouTube Music continues after them (see FallbackRule).
                _webPauseRequests.tryEmit(Unit)
                return
            }
            switchToWebPlayback()
        }
        applyVideoState(state)
    }

    /** YouTube Music's page is on screen (a song tapped there is the user's choice). */
    private fun webPageInView(): Boolean =
        _appVisible.value && (_playerExpanded.value || (_currentTab.value == AppTab.MUSIC && _musicPageShown.value))

    private fun applyVideoState(state: WebVideoState) {
        val previous = _videoState.value
        _videoState.value = state
        // A song liked before its details were known: its row gets them now. The channel id comes
        // only from the song's own player response, so the title is that song's, not the last one's.
        if (state.videoId == blankLikedSong && state.title.isNotBlank() && state.channelId.isNotBlank()) {
            blankLikedSong = null
            viewModelScope.launch(Dispatchers.IO) { rememberCurrent(state) }
        }

        _pendingVideo.value?.let { pending ->
            // Reopening the video that was loaded: the old page can still report it until the
            // new page has started, so wait for that.
            val newPage = lastOpen?.let { it.videoId != pending.videoId || it.pageStartedAt != 0L } ?: true
            if (state.videoId == pending.videoId && newPage) {
                when {
                    // The video's first frame is drawn: show the page a moment later (the frame
                    // reaches the screen a little after the page reports it; "playing" comes
                    // earlier still, and clearing then showed black in between).
                    state.frameShown || state.ended -> schedulePendingClear(PENDING_AFTER_FRAME_MS)
                    // Playing (or resuming at a position) but no frame reported yet: shortly.
                    state.isPlaying || state.positionSec > 0 -> schedulePendingClear(PENDING_AFTER_PLAYING_MS)
                    // The new video's page is there (its script reported it): give YouTube a
                    // moment to draw it. (Waiting for "playing" alone left the placeholder up
                    // for its full time on a phone.)
                    else -> schedulePendingClear(PENDING_AFTER_PAGE_MS)
                }
            }
        }
        // The video the bot check was about plays after all, or another one plays: the message goes.
        if (state.isPlaying && _botCheck.value != null) _botCheck.value = null
        if (state.tapFixes < pageTapFixes) pageTapFixes = 0   // a new page counts from zero
        if (state.tapFixes > pageTapFixes) {
            _tapFixes.value = TapFixInfo(_tapFixes.value.count + (state.tapFixes - pageTapFixes), state.tapFixTop)
            pageTapFixes = state.tapFixes
        }
        if (state.autoAdvance.isNotBlank() && state.autoAdvanceAt != _autoplayDiagnostics.value.methodAt) {
            _autoplayDiagnostics.update { it.copy(method = state.autoAdvance, methodAt = state.autoAdvanceAt) }
        }

        // Settings > Diagnostics: the last video's start, kept up to date as later times arrive
        // (YouTube's page can finish drawing after the video plays). The app's own times of a
        // video it opened: when the page first said it plays ('playing') and drew its first frame.
        val openWas = lastOpen
        val openNow = OpenTiming.afterReport(openWas, state, android.os.SystemClock.elapsedRealtime())
        lastOpen = openNow
        val openTimed = openNow != null && (openNow.playingAt != openWas?.playingAt || openNow.frameAt != openWas?.frameAt)
        val hasTimes = state.loadMs >= 0 || state.startMs >= 0 || state.controlsMs >= 0 || state.pageMs >= 0 || openTimed
        if (state.videoId.isNotBlank() && hasTimes) _lastStart.value = startDiagnostics(state)
        if (state.startMs >= 0 && (state.videoId != previous.videoId || previous.startMs < 0)) {
            if (preferences.value.showStartTime && !_isInPipMode.value && !state.isMusicPage) {
                showStartNote(_lastStart.value ?: startDiagnostics(state))
            }
        }

        if (state.videoId.isNotBlank() && state.videoId != previous.videoId) {
            val prefs = preferences.value
            if (!prefs.rememberSpeedAcrossVideos && previous.videoId.isNotBlank() && prefs.playbackSpeed != 1.0f) {
                setPlaybackSpeed(1.0f)
            }
            if (_playbackSource.value == PlaybackSource.WEB) loadSponsorSegments(state.videoId)
        }
        if (state.videoId != previous.videoId || state.url != previous.url) loadPlayerDislikes()

        recordProgress(previous, state)
        noteInterruptions(previous, state)
        val videoEnded = queueOnState(state)

        // Before the notification update: going back to YouTube Music changes the source.
        val backgroundBefore = fallbackActive && fallbackBackground
        trackForFallback(state)
        // The sleep timer's pause at the end of this video wins over the queue.
        val sleeping = sleepAtEnd(state)
        if (videoEnded) advanceQueueAtEnd(sleeping)

        // Saved songs in the background started or ended with this report: the notification and
        // widget keep the song that played until the next one reports (the switch), or already show
        // the page's next song (the way back); this report's ended song would replace them.
        if ((fallbackActive && fallbackBackground) != backgroundBefore) {
            playbackInputsChanged()
            return
        }
        syncBackgroundService(state)
        // After the service: the widget shows what the notification does.
        syncWidget(state)
        // After the service: what it was told decides whether the page may rest (idea 4).
        playbackInputsChanged()
    }

    // ---------------------------------------------------------------------------------------
    // Watch history (batched: on start, pause, end, video change and at most every 15 s)
    // ---------------------------------------------------------------------------------------

    private var progressVideoId = ""
    private var lastProgressWriteAt = 0L
    private var lastWrittenPosition = -1
    private var metadataWrittenFor = ""

    private fun recordProgress(previous: WebVideoState, state: WebVideoState) {
        if (preferences.value.historyPaused) return
        val id = state.videoId
        if (id.isBlank()) return
        val newVideo = id != progressVideoId
        // A video counts once it has actually played.
        if (newVideo && !state.isPlaying) return

        // Leaving the previous video: store where it was left.
        if (newVideo && progressVideoId.isNotBlank() && previous.videoId == progressVideoId &&
            previous.positionSec != lastWrittenPosition
        ) {
            writeProgress(previous, newSession = false)
        }

        val now = System.currentTimeMillis()
        val pausedOrEnded = (previous.isPlaying && !state.isPlaying) || (state.ended && !previous.ended)
        val due = now - lastProgressWriteAt >= 15_000L
        val metadataArrived = state.channelId.isNotBlank() && metadataWrittenFor != id
        if (!newVideo && !pausedOrEnded && !metadataArrived && !(due && state.positionSec != lastWrittenPosition)) return

        progressVideoId = id
        lastProgressWriteAt = now
        writeProgress(state, newSession = newVideo, stopped = pausedOrEnded)
    }

    /**
     * [stopped]: a pause or the end; sync then pushes once if the app is hidden and the entry
     * written could be offered on another device (playbackStoppedForSync).
     */
    private fun writeProgress(state: WebVideoState, newSession: Boolean, stopped: Boolean = false) {
        val duration = state.bestDurationSec
        // A stream live now has no resume point (and its media duration is the live window).
        val position = if (state.isLive) 0 else if (state.ended && duration > 0) duration else state.positionSec
        lastWrittenPosition = state.positionSec
        val writeMetadata = newSession || (state.channelId.isNotBlank() && metadataWrittenFor != state.videoId)
        if (state.channelId.isNotBlank()) metadataWrittenFor = state.videoId
        val snapshot = state
        val isShort = writeMetadata && isPlayerShort(state)
        // A Short is offered nowhere ("Continue on another device"): its stop needs no push.
        val stoppedShort = stopped && (isShort || isPlayerShort(state))
        localWatchAt = System.currentTimeMillis()
        // Watching here ends a "Continue" card from before (once per new video, after the write).
        val lookAfter = newSession && _continueOffer.value != null
        viewModelScope.launch(Dispatchers.IO) { progressMutex.withLock {
            if (writeMetadata) {
                library.rememberVideo(
                    videoId = snapshot.videoId,
                    title = snapshot.title,
                    channelId = snapshot.channelId,
                    channelName = snapshot.channel,
                    durationSec = duration,
                    viewCount = snapshot.viewCount,
                    isMusic = snapshot.isMusic,
                    isShort = isShort,
                    live = snapshot.isLive,
                    fromDownload = snapshot.isOffline
                )
            }
            val written = library.recordProgress(
                snapshot.videoId, position, duration, snapshot.isMusic, newSession, live = snapshot.isLive,
                fromDownload = snapshot.isOffline
            )
            // After the write: it is the change the push carries. Only a stop another device
            // could offer: a song, a Short, a video that ended or the moment between two videos
            // (each track of background listening) waits for the next regular sync.
            if (stopped && written != null &&
                ContinueRule.couldOffer(written.positionSec, written.durationSec, written.isMusic, stoppedShort)
            ) {
                playbackStoppedForSync()
            }
            if (lookAfter) lookForContinueOffer("watching here")
        } }
        if (newSession) {
            val now = System.currentTimeMillis()
            // A stall the previous play was left in goes with that play, before the new one.
            val previousFlags = interruptions.started(state.videoId, now)
            if (previousFlags != 0) playLog.trySend(PlayLogOp.Flags(playLogVideo, previousFlags))
            playLogVideo = state.videoId
            playLog.trySend(PlayLogOp.Start(state.videoId, now, position, duration, state.isMusic))
        } else {
            playLog.trySend(PlayLogOp.Progress(state.videoId, position, duration, state.ended))
        }
    }

    private fun noteInterruptions(previous: WebVideoState, state: WebVideoState) {
        val id = state.videoId
        if (id != playLogVideo) return
        val flags = interruptions.onState(
            id, previous.videoId == id && previous.isPlaying, state.isPlaying, state.frameShown, state.pageUserPaused,
            state.ended, state.stallAt, System.currentTimeMillis(), ::pauseExplained
        )
        if (flags != 0) playLog.trySend(PlayLogOp.Flags(id, flags))
        // One recheck per pause (reports during the wait do not start another).
        val pauseAt = interruptions.takeRecheck()
        if (pauseAt != 0L) viewModelScope.launch {
            delay(PlayInterruptions.RECHECK_MS)
            val later = interruptions.recheck(id, pauseAt, audioTaken())
            if (later != 0) playLog.trySend(PlayLogOp.Flags(id, later))
        }
    }

    /** At a pause the page did not ask for: a call has the audio (ringing or going on), or the screen is off. */
    private fun pauseExplained(): Boolean {
        val app = getApplication<Application>()
        val audio = app.getSystemService(AudioManager::class.java)
        if (audio != null && audio.mode != AudioManager.MODE_NORMAL) return true
        return app.getSystemService(PowerManager::class.java)?.isInteractive == false
    }

    /**
     * [PlayInterruptions.RECHECK_MS] after such a pause: a call, or another app's sound. Other
     * sound is asked only then, as this app's own stream can still count as playing just after
     * the page paused, and not while the offline player (this app's too) plays.
     */
    private fun audioTaken(): Boolean {
        val audio = getApplication<Application>().getSystemService(AudioManager::class.java) ?: return false
        return audio.mode != AudioManager.MODE_NORMAL ||
            (audio.isMusicActive && _playbackSource.value != PlaybackSource.OFFLINE)
    }

    /**
     * The listening log used by smart downloads: one row per play with how far it got. A single
     * consumer applies the operations in order (start of a play, then its progress updates).
     */
    private suspend fun consumePlayLog() {
        var playId = -1L
        var playVideo = ""
        var lastPosition = 0
        var listened = 0
        for (op in playLog) {
            try {
                when (op) {
                    is PlayLogOp.Flags -> if (op.videoId == playVideo && playId >= 0) offlineDao.addPlayFlags(playId, op.flags)
                    is PlayLogOp.Start -> {
                        playVideo = op.videoId
                        lastPosition = op.position
                        listened = 0
                        playId = offlineDao.insertPlay(
                            PlayEventEntity(
                                videoId = op.videoId,
                                startedAt = op.at,
                                listenedSec = 0,
                                durationSec = op.duration,
                                completed = false,
                                isMusic = op.isMusic
                            )
                        )
                    }
                    is PlayLogOp.Progress -> {
                        if (op.videoId != playVideo || playId < 0) continue
                        // Progress is written at most every ~15-20 s while playing; a bigger jump
                        // is a seek and does not count as listening.
                        val step = op.position - lastPosition
                        if (step in 1..MAX_LISTEN_STEP_SEC) listened += step
                        lastPosition = op.position
                        val completed = (op.duration > 0 && listened >= 0.8 * op.duration) ||
                            (op.ended && op.duration > 0 && listened >= 0.5 * op.duration)
                        val counted = if (op.duration > 0) minOf(listened, op.duration) else listened
                        offlineDao.updatePlay(playId, counted, op.duration, completed)
                    }
                }
            } catch (_: Exception) {
                // The log is best effort; a failed write must not stop the consumer.
            }
        }
    }

    /**
     * Looks up [videoId]'s SponsorBlock segments (hashed: SponsorBlock is told only a 4-character
     * prefix of the id's SHA-256) in the categories that are not off, and hands them to the page.
     * What each category does is in the page's config (read live there), so changing Skip to
     * Button needs no new lookup; turning a category on does ([setSponsorMode]). A setting just
     * saved passes its new value ([enabled], [modes]): [preferences] may not have it yet.
     */
    private fun loadSponsorSegments(
        videoId: String,
        enabled: Boolean = preferences.value.sponsorSkipEnabled,
        modes: Map<String, SponsorMode> = preferences.value.sponsorModes
    ) {
        sponsorJob?.cancel()
        if (!enabled) return
        val categories = SponsorCategories.lookedUp(modes)
        sponsorJob = viewModelScope.launch {
            val lookup = withContext(Dispatchers.IO) { sponsorBlock.lookup(videoId, categories) }
            sponsorLookedUp = categories
            _sponsorDiagnostics.value = SponsorDiagnostics.of(videoId, lookup)
            _sponsorSegments.value = SponsorSegments(videoId, SponsorBlockClient.segmentsToJson(lookup.segments))
        }
    }

    /**
     * "Show dislike count": the player page's video (a YouTube watch or live page, not YouTube
     * Music, a Short or a download) is looked up once, if the setting is on ([enabled]: a value
     * just saved) and the app is in front. The client keeps answers an hour.
     */
    private fun loadPlayerDislikes(enabled: Boolean = preferences.value.returnDislikeEnabled) {
        val state = _videoState.value
        val videoId = if (_playbackSource.value == PlaybackSource.WEB) ReturnDislikeClient.videoPageId(state.url, state.videoId) else null
        askDislikes(playerDislikeSlot, videoId, enabled)
    }

    /** The same for the Short on screen in the Shorts tab (each swipe: one lookup). */
    private fun loadShortsDislikes(enabled: Boolean = preferences.value.returnDislikeEnabled) {
        askDislikes(shortsDislikeSlot, lastShort?.videoId?.takeIf { shortsShown.value }, enabled)
    }

    private fun askDislikes(slot: DislikeSlot, videoId: String?, enabled: Boolean) {
        if (!enabled || videoId.isNullOrBlank() || !_appVisible.value || _isInPipMode.value) return
        if (slot.count.value?.let { it.videoId == videoId && !it.failed } == true) return
        if (slot.videoId == videoId && slot.job?.isActive == true) return
        slot.job?.cancel()
        slot.videoId = videoId
        slot.job = viewModelScope.launch {
            val lookup = withContext(Dispatchers.IO) { returnDislike.lookup(videoId) }
            // A failure shows no dislike count, but the page is told (YouTube's own like count
            // waits for an answer about the video); it is asked about again when the app shows next.
            slot.count.value = DislikeCount(videoId, lookup.dislikes.takeUnless { lookup.failed }, failed = lookup.failed)
        }
    }

    /** "Show dislike count" on or off. On, the video and the Short on screen are looked up at once. */
    fun toggleReturnDislike(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setReturnDislikeEnabled(enabled)
            if (enabled) {
                loadPlayerDislikes(enabled = true)
                loadShortsDislikes(enabled = true)
            } else {
                // The pages take theirs away (config.returnDislike); nothing more is asked.
                for (slot in listOf(playerDislikeSlot, shortsDislikeSlot)) {
                    slot.job?.cancel()
                    slot.job = null
                    slot.videoId = ""
                    slot.count.value = null
                }
            }
        }
    }

    /**
     * The page skipped, muted or undid a segment (main thread). Counted for Diagnostics; an
     * automatic skip the page could not offer Undo for (the floating card, the mini-player,
     * YouTube Music's minimized player) gets the app's banner with Undo for 5 s, when the app is
     * on screen ([SponsorEvent.offersBannerUndo]).
     */
    fun onSponsorEvent(event: SponsorEvent) {
        _sponsorDiagnostics.update { d -> d?.after(event) }
        if (event.endsBannerUndo && _statusBanner.value != null && _bannerAction.value != null) dismissBanner()
        if (event.offersBannerUndo(appVisible = _appVisible.value, pip = _isInPipMode.value)) {
            val id = event.id
            showBannerFor(event.bannerText(), 5000L, BannerAction("Undo") { _sponsorUndo.tryEmit(id) })
        }
    }

    /** SponsorBlock's [category] now does [mode]; a category turned on is looked up for the video playing. */
    fun setSponsorMode(category: String, mode: SponsorMode) {
        viewModelScope.launch {
            // The new modes as saved ([preferences] may not have them yet when the save returns).
            val modes = SponsorCategories.modes(SponsorCategories.with(preferences.value.sponsorChoices, category, mode))
            prefsRepo.setSponsorMode(category, mode)
            val videoId = _videoState.value.videoId
            if (SponsorCategories.needsLookup(category, mode, sponsorLookedUp) && preferences.value.sponsorSkipEnabled &&
                videoId.isNotBlank() && _playbackSource.value == PlaybackSource.WEB
            ) {
                loadSponsorSegments(videoId, modes = modes)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Ad-block counters (called from WebView threads)
    // ---------------------------------------------------------------------------------------

    /** An ad/tracker network request was refused (called on WebView network threads). */
    fun onRequestBlocked(url: String) {
        val entry = url.substringBefore('?').removePrefix("https://").removePrefix("http://").take(90)
        _recentBlocked.update { (listOf(entry) + it).take(12) }
        pendingCounts.update { it.copy(requests = it.requests + 1) }
        scheduleCountFlush()
    }

    /** A whole ad was prevented (removed from a YouTube response, or skipped in the player). */
    fun onAdBlocked() {
        pendingCounts.update { it.copy(ads = it.ads + 1) }
        scheduleCountFlush()
    }

    @Synchronized
    private fun scheduleCountFlush() {
        if (flushJob?.isActive == true) return
        flushJob = viewModelScope.launch {
            delay(5_000L)
            flushCounts()
        }
    }

    private suspend fun flushCounts() = flushMutex.withLock {
        val snapshot = pendingCounts.value
        if (snapshot.ads == 0L && snapshot.requests == 0L) return@withLock
        // Written and taken off together: a flush cancelled between the two (the ViewModel being
        // cleared) would count the same blocks again in the final flush.
        withContext(kotlinx.coroutines.NonCancellable) {
            prefsRepo.addBlockedCounts(snapshot.ads, snapshot.requests)
            pendingCounts.update { BlockCounts(it.ads - snapshot.ads, it.requests - snapshot.requests) }
        }
    }

    /** Called when the app goes to the background so a process kill loses nothing. */
    fun flushCountsNow() {
        viewModelScope.launch { flushCounts() }
    }

    fun resetBlockCounts() {
        viewModelScope.launch {
            flushMutex.withLock {
                pendingCounts.value = BlockCounts()
                prefsRepo.resetBlockedCounts()
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Background playback
    // ---------------------------------------------------------------------------------------

    /**
     * A switch between players holds "playing" now (elapsed realtime): to downloaded songs or the
     * saved songs ([fallbackStartingUntil], while the app's player has the source), back to
     * YouTube Music's page ([returningUntil]) or from the native video player to the page's
     * ([playerSwitchUntil]).
     */
    private fun switchHold(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        return (_playbackSource.value == PlaybackSource.OFFLINE && now < fallbackStartingUntil) ||
            now < returningUntil || now < playerSwitchUntil
    }

    /**
     * The service and the widget told again from the state held, outside a player's report: a
     * hold ended (its time ran out, or the user paused), the autoplay gap timed out, or background
     * play was turned on. Never
     * changes the autoplay gap: the state may be from before the change (a pause that the page
     * has not reported yet still says "playing", and the gap then ended as if the video played).
     */
    private fun resyncService() {
        val state = _videoState.value
        syncBackgroundService(state, fromReport = false)
        // After the service: the widget shows what the notification does.
        syncWidget(state)
        playbackInputsChanged()
    }

    /**
     * Tells the playback service what [state] shows. [fromReport]: [state] is a player's report,
     * which also starts and ends the autoplay gap; false for a state the app set itself
     * ([resyncService], the way back's first state).
     */
    private fun syncBackgroundService(state: WebVideoState, fromReport: Boolean = true) {
        if (!preferences.value.backgroundPlayEnabled) {
            stopBackgroundSession()
            return
        }
        // Always evaluated (not `isPlaying || hold…`): it is also what ends the gap once the next
        // video plays. Skipped, the gap timed out as OVER and stayed so, and the next video's end
        // took the service out of the foreground, which Android does not let it re-enter while
        // the screen is off.
        val holding = if (fromReport) holdThroughAutoplayGap(state) else gap == Gap.HOLDING
        // The native video player handed over to the page's (holdForPlayerSwitch): over once it plays.
        if (state.isPlaying) playerSwitchUntil = 0L
        // Switching to downloaded songs: no "paused" in between (see the gap below).
        val switching = switchHold()
        // A download's player that means to play stays "playing" through a seek's moment of
        // buffering (SponsorBlock skipping a song's last seconds): reported "paused", the service
        // left the foreground and, hidden, could not return; Android 17 then muted the app and cut
        // its network, so the way back to YouTube Music never loaded (found 27 Dec 2026).
        // An ad being skipped counts too (WebVideoState.adPlaying): an ad that lasted over 3 s took
        // a hidden app out of the foreground for good. Only here and in what follows the service
        // (the widget): history, play logs, autoplay and the queue keep isPlaying, the video itself.
        val playing = state.isPlaying || state.adPlaying || state.playRequested || holding || switching
        // Nothing to show until something actually plays; after that keep the controls updated.
        if (!playing && !bgSessionActive) return
        // The player response's length (the media element's during an ad is the ad's); none for
        // a live stream, which gets no position either.
        val durationSec = if (state.isLive) 0 else state.bestDurationSec
        // Moving only while it really plays (not in the gap between two videos).
        val position = SessionPosition.fromAnchor(
            anchorMs = state.anchorMs,
            anchorAt = state.anchorAt,
            anchorRate = state.anchorRate,
            playing = state.isPlaying,
            durationMs = durationSec * 1000L,
            live = state.isLive,
            nowWall = System.currentTimeMillis(),
            nowElapsed = android.os.SystemClock.elapsedRealtime()
        )
        // The position's anchor changes only when playback jumps, so steady playback sends
        // nothing. Built from what the service gets, not the raw anchor: a live stream's
        // re-anchors at every stall change nothing there and send nothing. The anchor's own
        // moment, not the converted one, which moves by a millisecond between two reads.
        val positionKey = if (position.known) "${position.positionMs}|${position.speed}|${state.anchorAt}" else "-"
        // The song's cover on the lock screen and in the notification (songs only, the owner's
        // request; videos keep the plain look): constant per song, so it sends nothing more.
        val cover = coverSpecOf(state)
        val signature = "${state.title}|${state.channel}|$durationSec|$playing|$positionKey|${cover.key}"
        if (signature == lastBgSignature) return
        BackgroundPlaybackService.update(
            context = getApplication(),
            title = state.title,
            artist = state.channel,
            durationSec = durationSec,
            playing = playing,
            position = position,
            // Android stops a paused song's service about a minute after the app went to the
            // background: starting it again then needs startForegroundService.
            alreadyRunning = bgSessionActive && BackgroundPlaybackService.isRunning,
            cover = cover
        )
        bgSessionActive = true
        lastBgSignature = signature
        servicePlaying = playing
    }

    /**
     * Which cover the playback service shows for [state] ([com.example.service.CoverRule]): a
     * song's (YouTube Music's page, or a downloaded song with its saved picture), none for a
     * video. To give videos a picture too, widen the condition here.
     */
    private fun coverSpecOf(state: WebVideoState): com.example.service.CoverRule.Spec {
        if (!state.isSong) return com.example.service.CoverRule.Spec.NONE
        val saved = if (state.isOffline) {
            com.example.download.OfflineStorage.thumbnailPath(getApplication(), state.videoId)
        } else null
        return com.example.service.CoverRule.Spec(state.videoId, state.artUrl, saved)
    }

    private fun stopBackgroundSession() {
        val wasActive = bgSessionActive
        if (wasActive) BackgroundPlaybackService.stop(getApplication())
        bgSessionActive = false
        lastBgSignature = ""
        servicePlaying = false
        endAutoplayGap(GapEnd.USER)
        // The playback service stopped (the mini-player closed, background play turned off).
        if (wasActive) {
            playbackStoppedForSync()
            lastWidgetSignature = ""
            MusicWidget.sessionEnded(getApplication())
        }
        playbackInputsChanged()
    }

    private var lastWidgetSignature = ""

    /**
     * The home-screen music widget ([MusicWidget]): songs only (YouTube Music's page, downloaded
     * songs). Its buttons reach the player through the playback service, so the song is "live"
     * while the service holds it, and shows what the notification shows. Written and drawn only
     * when the song or its play state changes (main thread).
     */
    private fun syncWidget(state: WebVideoState) {
        // Between two songs, or a song whose title has not come yet: keep what it shows.
        if (state.videoId.isBlank() || (state.isSong && state.title.isBlank())) return
        val song = state.isSong
        val live = song && bgSessionActive
        val playing = live && servicePlaying
        val offlineId = if (state.isOffline) state.url.removePrefix(com.example.data.OFFLINE_URL_PREFIX) else ""
        val signature = if (song) "${state.videoId}|${state.title}|${state.channel}|$offlineId|$live|$playing" else "-"
        if (signature == lastWidgetSignature) return
        lastWidgetSignature = signature
        val now = if (song) {
            MusicWidgetState(
                videoId = state.videoId,
                title = state.title,
                artist = MusicWidgetRule.artistOf(state.channel),
                offlineId = offlineId
            )
        } else null
        MusicWidget.update(getApplication(), now, live, playing)
    }

    /**
     * The music widget's Play after the app's player had gone (swiped away, ended): the
     * widget's last song plays. A downloaded song plays from the phone when it is still there,
     * else (and for songs on YouTube Music) the song opens on YouTube Music as a tapped song
     * does (from its start, as songs always do). Nothing played yet: the Music tab.
     */
    fun playLastSong() {
        val last = MusicWidget.lastState(getApplication())
        _showSettings.value = false
        if (!last.hasSong) {
            selectTab(AppTab.MUSIC)
            return
        }
        val video = _videoState.value
        // Still loaded (the app was only in the background): play it where it is.
        if (_playbackSource.value == PlaybackSource.OFFLINE && video.videoId == last.videoId && last.offlineId.isNotEmpty()) {
            expandOffline()
            PlaybackCommands.send(PlaybackCommand.PLAY)
            return
        }
        viewModelScope.launch {
            val item = if (last.offlineId.isEmpty()) null else withContext(Dispatchers.IO) {
                offlineDao.getItem(last.offlineId)?.takeIf { it.isDone }?.let { it to offlineDao.allItems() }
            }
            if (item != null) playDownload(item.first, item.second)
            else openLink("$MUSIC_HOME_URL/watch?v=${last.videoId}")
        }
    }

    /** The music widget tapped (not a button): the song's player, if one is loaded. */
    fun showNowPlaying() {
        _showSettings.value = false
        val video = _videoState.value
        when {
            _playbackSource.value == PlaybackSource.OFFLINE && video.videoId.isNotBlank() -> expandOffline()
            video.isMusicPage && video.videoId.isNotBlank() -> showMusicPage()
        }
    }

    // ---- the gap between two videos while the app is hidden ----------------------------------
    // When a video ends with the screen off, the next one takes a few seconds to start (the page
    // opens it, see "autoplay while the app is hidden" in shield.js). Reporting "paused" to the
    // notification service in that gap made it leave the foreground and release its wake lock:
    // Android may then suspend the app before the next video starts, and from the background the
    // service can neither be updated (startService is refused) nor return to the foreground
    // (Android 12+). So for up to AUTOPLAY_GAP_HOLD_MS after a video ends while the app is hidden,
    // the service keeps showing "playing"; the next video playing, a pause or stop from the
    // notification, or the time limit end the gap.
    private enum class Gap { NONE, HOLDING, OVER }
    private enum class GapEnd { PLAYING, USER, TIMEOUT }
    private var gap = Gap.NONE
    private var gapStartedAt = 0L
    private var gapJob: Job? = null
    /** What the notification service was last told (true = playing). */
    private var servicePlaying = false

    private fun holdThroughAutoplayGap(state: WebVideoState): Boolean {
        if (state.isPlaying) {
            endAutoplayGap(GapEnd.PLAYING)
            return false
        }
        // Not during an ad (WebVideoState.adPlaying): the reported length is then the ad's and the
        // position the video's, so a mid-roll "reached the end" and started a gap that timed out.
        // Not for the user's own pause (WebVideoState.pageUserPaused) in a video's last seconds:
        // nothing comes after it, and the hold showed "playing" for 30 s over the pause.
        if (gap == Gap.NONE && servicePlaying && !state.adPlaying && !state.pageUserPaused && reachedEnd(state) &&
            _playbackSource.value == PlaybackSource.WEB &&
            (!_appVisible.value || _isInPipMode.value)
        ) {
            gap = Gap.HOLDING
            gapStartedAt = android.os.SystemClock.elapsedRealtime()
            gapJob?.cancel()
            gapJob = viewModelScope.launch {
                delay(AUTOPLAY_GAP_HOLD_MS)
                gapJob = null   // this job: endAutoplayGap must not cancel it
                if (gap == Gap.HOLDING) {
                    endAutoplayGap(GapEnd.TIMEOUT)
                    resyncService()
                }
            }
        }
        return gap == Gap.HOLDING
    }

    /** Ended, or paused within the last two seconds (some players pause at the end instead). */
    private fun reachedEnd(state: WebVideoState): Boolean =
        state.ended || (state.durationSec > 0 && state.positionSec >= state.durationSec - 2)

    private fun endAutoplayGap(reason: GapEnd) {
        if (gap == Gap.HOLDING) {
            gapJob?.cancel()
            gapJob = null
            val seconds = (android.os.SystemClock.elapsedRealtime() - gapStartedAt) / 1000.0
            val result = when (reason) {
                GapEnd.PLAYING -> String.format(java.util.Locale.US, "started after %.1f s", seconds)
                GapEnd.USER -> "paused or stopped from the notification"
                GapEnd.TIMEOUT -> "nothing started within ${AUTOPLAY_GAP_HOLD_MS / 1000} s"
            }
            _autoplayDiagnostics.update { it.copy(gapResult = result) }
        }
        // Over until something plays again, so the same ended video does not start a new gap.
        gap = if (reason == GapEnd.PLAYING) Gap.NONE else Gap.OVER
        playbackInputsChanged()
    }

    // ---------------------------------------------------------------------------------------
    // UI state
    // ---------------------------------------------------------------------------------------

    fun setPipMode(inPip: Boolean) {
        _isInPipMode.value = inPip
    }

    /**
     * Opens Settings on [page] (the Ask sheet's key link: Ask; the Downloads gear: Music &
     * downloads), or on its top list (the You tab's gear).
     */
    fun openSettings(page: SettingsPage? = null) {
        _settingsPage.value = page
        _showSettings.value = true
    }

    fun closeSettings() {
        _showSettings.value = false
    }

    fun openSpeedSheet() {
        _showSpeedSheet.value = true
    }

    fun dismissSpeedSheet() {
        _showSpeedSheet.value = false
    }

    fun showBanner(message: String) = showBannerFor(message, 2500L)

    @Synchronized
    private fun showBannerFor(message: String, durationMs: Long, action: BannerAction? = null) {
        bannerJob?.cancel()
        _bannerAction.value = action
        _statusBanner.value = message
        bannerJob = viewModelScope.launch {
            delay(durationMs)
            _statusBanner.value = null
            _bannerAction.value = null
        }
    }

    /** The banner's button was tapped: its action runs and the banner goes. */
    fun onBannerAction() {
        val action = _bannerAction.value ?: return
        dismissBanner()
        action.run()
    }

    /** The last video's start times for Settings > Diagnostics (and the start-time note). */
    private fun startDiagnostics(state: WebVideoState): StartDiagnostics {
        val open = lastOpen?.takeIf { it.videoId == state.videoId }
        return StartDiagnostics(
            title = state.title,
            loadMs = state.loadMs,
            startMs = state.startMs,
            adMs = state.adMs,
            adsPruned = state.adsPruned,
            adBlockEnabled = preferences.value.adBlockEnabled,
            timersBoosted = state.timersBoosted,
            videoId = state.videoId,
            freshLoad = state.freshLoad,
            domMs = state.domMs,
            controlsMs = state.controlsMs,
            pageMs = state.pageMs,
            // "Tap to page start" only for a page that was loaded (in the page there is no load).
            tapToPageMs = open?.takeIf { state.freshLoad }?.tapToPageMs ?: -1,
            appOpenMs = open?.let { it.at - appStartedAt } ?: -1L,
            tapToPlayingMs = open?.tapToPlayingMs ?: -1,
            tapToFrameMs = open?.tapToFrameMs ?: -1
        )
    }

    /**
     * "Started in 1.3 s · data 0.9 s · 3 ads removed": shown when a video starts if Settings →
     * Diagnostics → "Show start time" is on (off by default). "data" is when the video's data was
     * loaded; a long gap after it means the player waited.
     */
    private fun startTimeNote(start: StartDiagnostics): String = buildString {
        append("Started in ").append(seconds(start.startMs))
        if (start.loadMs >= 0) append(" · data ").append(seconds(start.loadMs))
        append(" · ").append(start.adsPruned).append(if (start.adsPruned == 1) " ad removed" else " ads removed")
        if (start.adMs > 0) append(" · ").append(seconds(start.adMs)).append(" in ad")
        if (start.timersBoosted > 0) append(" · timer skipped")
        if (!start.adBlockEnabled) append(" · ad shield off")
    }

    private fun seconds(ms: Int): String = String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)

    private fun showStartNote(start: StartDiagnostics) = showBannerFor(startTimeNote(start), 4000L)

    fun dismissBanner() {
        _statusBanner.value = null
        _bannerAction.value = null
    }

    // ---------------------------------------------------------------------------------------
    // Preferences
    // ---------------------------------------------------------------------------------------

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch { prefsRepo.setPlaybackSpeed(speed.coerceIn(0.25f, 3.0f)) }
    }

    /** Theme: [com.example.data.ThemeMode] (match the phone, light or dark). */
    fun setThemeMode(mode: String) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun toggleAdBlock(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAdBlockEnabled(enabled)
            showBanner(if (enabled) "Ad shield on" else "Ad shield off (reload to see ads)")
        }
    }

    fun toggleSponsorSkip(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setSponsorSkipEnabled(enabled)
            val videoId = _videoState.value.videoId
            if (enabled && videoId.isNotBlank()) loadSponsorSegments(videoId, enabled = true)
        }
    }

    fun toggleBackgroundPlay(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setBackgroundPlayEnabled(enabled)
            if (enabled) {
                resyncService()
            } else {
                stopBackgroundSession()
            }
            showBanner(if (enabled) "Background play on" else "Background play off")
        }
    }

    fun toggleShowStartTime(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setShowStartTime(enabled) }
    }

    /** Settings → Diagnostics → "Native video player (experiment)": read at each open (BrowserController). */
    fun toggleNativeVideoExperiment(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setNativeVideoExperiment(enabled) }
    }

    /**
     * The native video player handed its video to the page's player (BrowserController's native
     * video experiment): the notification stays "playing" until the page plays, at most
     * [PLAYER_SWITCH_HOLD_MS], as for the switches to and from downloaded songs (Android 12+ does
     * not let the service back into the foreground from the background).
     */
    fun holdForPlayerSwitch() {
        if (!servicePlaying) return
        val until = android.os.SystemClock.elapsedRealtime() + PLAYER_SWITCH_HOLD_MS
        playerSwitchUntil = until
        // Run out (the page never played, and may report nothing more: an error page, a stalled
        // load): the service follows the page's state, as the other holds do when theirs ends.
        // Otherwise it stayed "playing", in the foreground with the wake lock, for hours.
        viewModelScope.launch {
            delay(PLAYER_SWITCH_HOLD_MS)
            if (playerSwitchUntil == until) {
                playerSwitchUntil = 0L
                resyncService()
            }
        }
    }

    private var playerSwitchUntil = 0L

    /**
     * The native video player's video ended (or Next was pressed), and the watch-next response
     * named [url] as the next one (BrowserController.advanceFromNative): opened as a queued video
     * opens (inside the loaded page, the player where it is, timed), from its start, as YouTube's
     * autoplay does. The page's own player had no streams, so its autoplay could not move on.
     */
    fun openNextAfterNative(url: String) {
        val target = startOpening(url, expand = false, resume = false)
        _queueOpenRequests.tryEmit(target)
    }

    /** The last Ask answers' timings (Settings → Diagnostics). */
    val askTrace: StateFlow<List<String>> get() = askController.trace

    /** "Ask about videos": off removes the ✦ button from the page (config) and every conversation. */
    fun toggleAsk(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAskEnabled(enabled) }
        if (!enabled) askController.clear()
    }

    fun setGeminiKey(key: String) = askController.setKey(key)

    fun checkGeminiKey() = askController.checkKey()

    /** The ✦ button under the video was tapped. */
    fun openAsk(videoId: String) {
        if (!preferences.value.askEnabled) return
        val video = _videoState.value
        val known = video.videoId == videoId
        askController.open(videoId, if (known) video.title else "", if (known) video.channel else "")
    }

    fun closeAsk() = askController.close()

    /** A typed question, a follow-up or a video-specific suggestion. */
    fun askQuestion(text: String, fromSuggestion: Boolean = false) = askController.ask(text, fromSuggestion = fromSuggestion)

    /** One of YouTube's three fixed suggestions (Summarize, Quiz me, Flashcards). */
    fun askFixed(fixed: com.example.ai.AskPrompts.Fixed) = askController.ask(fixed.label, fixed)

    /** A time in an answer: jump the video there. */
    fun askSeek(seconds: Int) {
        _seekRequests.tryEmit(seconds)
    }

    /** The page's captions and details for Ask (WebView's bridge thread). */
    fun onAskTranscript(json: String) = askController.onPageVideo(json)

    /** The Lyrics button: the sheet opens on the song playing and looks up its lyrics. */
    fun openLyrics() {
        if (!preferences.value.syncedLyrics) return
        val (song, player) = LyricsAvailability.songOf(_videoState.value, _playbackSource.value)
        lyricsController.open(song, player)
    }

    fun closeLyrics() = lyricsController.close()

    /** "Try again" in the Lyrics sheet. */
    fun retryLyrics() = lyricsController.retry()

    /** A YouTube Music song's own title, artist and Lyrics tab (WebView's bridge thread). */
    fun onLyricsInfo(json: String) {
        if (preferences.value.syncedLyrics) lyricsController.onHint(json)
    }

    /** The page's line for the Lyrics sheet (main thread). */
    fun onLyricLine(videoId: String, index: Int) = lyricsController.onLine(videoId, index)

    /** "Synced lyrics": off, the button goes and nothing is looked up (an open sheet closes). */
    fun toggleSyncedLyrics(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setSyncedLyrics(enabled) }
    }

    fun toggleAutoplay(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoplay(enabled) }
    }

    /** "Hide Shorts": the subscription lists filter at once; YouTube's pages get it with the config. */
    fun toggleHideShorts(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setHideShorts(enabled) }
    }

    /** "Original audio and titles": applies to videos opened from now on (shield.js). */
    fun toggleOriginalAudio(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setOriginalAudio(enabled) }
    }

    /**
     * "Video quality" on Wi-Fi ([wifi] true) or on mobile data. The page gets it with its config
     * ([pageQuality]) and the playing video changes once what it has already loaded has played.
     */
    fun setVideoQuality(wifi: Boolean, quality: VideoQuality) {
        viewModelScope.launch { prefsRepo.setVideoQuality(wifi, quality) }
    }

    /** The page reported YouTube's bot check for the video on it (the bridge posts this to the main thread). */
    fun onBotCheck(notice: BotCheckNotice) {
        _botCheckStats.update { BotCheckStats(it.count + 1, System.currentTimeMillis()) }
        _botCheck.value = notice
        // Nothing will play: the opening placeholder must not keep turning over the message.
        clearPendingVideo()
    }

    fun dismissBotCheck() {
        _botCheck.value = null
    }

    /**
     * Retry: the message goes and the video opens again as when it was tapped (a YouTube video
     * expanded, with its placeholder; a song on the Music tab). Returns the address the player
     * page must load afresh: opening it inside the page would find the video already there and
     * only press play.
     */
    fun retryBotCheck(): String? {
        val notice = _botCheck.value ?: return null
        _botCheck.value = null
        _miniPlayerDismissedFor.value = ""
        _showSettings.value = false
        if (notice.url.startsWith(MUSIC_HOME_URL)) {
            showMusicLink(notice.url)
            return notice.url
        }
        return startOpening(notice.url)
    }

    fun toggleAutoPip(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoPipOnLeave(enabled) }
    }

    fun toggleRememberSpeed(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setRememberSpeed(enabled) }
    }

    // ---------------------------------------------------------------------------------------
    // History
    // ---------------------------------------------------------------------------------------

    fun clearWatchHistory() {
        forgetShortsSeen()
        viewModelScope.launch(Dispatchers.IO) {
            library.clearHistory()
            // A "Continue" card for a video of that history goes with it.
            if (_continueOffer.value != null) lookForContinueOffer("history cleared")
            homeTopics.clear()
            offlineDao.clearPlays()
            recap.playsChanged()
            forYou.clearLog()
            musicForYou.clearLog()
            database.watchHistoryDao().clearAllHistory()
            showBanner("Watch history cleared")
        }
    }

    /**
     * Another device cleared the watch history (sync, before [before] ms): sync removed the
     * library's history and this device's plays from before it; what [clearWatchHistory] also
     * forgets goes here, for the same time (IO thread).
     */
    private fun forgetHistoryBefore(before: Long) {
        homeTopics.removeBefore(before)
        recap.playsChanged()
        forYou.clearLogBefore(before)
        musicForYou.clearLogBefore(before)
        // The Shorts seen in the tab have no times: all of them go.
        viewModelScope.launch(Dispatchers.Main) { forgetShortsSeen() }
    }

    fun deleteHistoryEntry(videoId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            library.deleteHistoryEntry(videoId)
            if (_continueOffer.value?.videoId == videoId) lookForContinueOffer("removed from history")
            homeTopics.remove(videoId)
        }
    }

    fun toggleHistoryPaused(paused: Boolean) {
        viewModelScope.launch {
            prefsRepo.setHistoryPaused(paused)
            showBanner(if (paused) "History paused" else "History on")
        }
    }

    // ---------------------------------------------------------------------------------------
    // Navigation
    // ---------------------------------------------------------------------------------------

    /**
     * Opens a YouTube page: videos (and YouTube Music) in the player page, everything else
     * (results, channels, playlists) in the browse page. [seekIfShown]: [url]'s time (`&t=`) was
     * asked for (a "Continue" card, a link that names a time), so a player page already showing
     * the video jumps there ([PlayerOpen]); a time from the app's own lists (where you stopped)
     * never moves a video that is showing.
     */
    fun openInPlayer(url: String, seekIfShown: Boolean = false) {
        if (ShortsTab.shortId(url) != null && !_preferencesLoaded.value) {
            // A Shorts link opened at a cold start arrives before the settings are read (the
            // defaults have "Hide Shorts" on): where it plays waits for the stored setting.
            viewModelScope.launch {
                val hideShorts = prefsRepo.preferencesFlow.first().hideShorts
                if (!openShort(url, hideShorts)) openInPlayerNow(url, seekIfShown)
            }
            return
        }
        if (openShort(url)) return
        openInPlayerNow(url, seekIfShown)
    }

    private fun openInPlayerNow(url: String, seekIfShown: Boolean) {
        if (!isYouTubeVideoPage(url) && !url.startsWith(MUSIC_HOME_URL)) {
            openBrowse(url)
            return
        }
        // A closed mini-player comes back only now that the player page gets something new: a
        // Short handed to the Shorts tab or a page for the browse page leaves the closed video
        // in the player page closed (it would show again, and be kept running in the
        // background, after the Shorts tab).
        _miniPlayerDismissedFor.value = ""
        // Only a time in [url] as given was asked for: startOpening may add the app's own resume
        // point (a card whose time was too early to name), which must not move a video showing.
        val asked = seekIfShown && ResumeRule.hasStartTime(url)
        _openUrlRequests.tryEmit(PlayerOpen(startOpening(url), asked))
    }

    /**
     * The app's side of opening [url] (a video page or YouTube Music) in the player page: the
     * player expands, the opening placeholder shows and the start is timed. Returns the address
     * for the player page (with the resume point). [expand] false: a queued video, which plays
     * where the player is (full size or minimized); [known]: its title and channel. [resume]
     * false: the address as it is (the next video after a native one starts at 0:00, as autoplay
     * does: only a tapped video resumes).
     */
    private fun startOpening(url: String, expand: Boolean = true, known: Pair<String, String>? = null, resume: Boolean = true): String {
        switchToWebPlayback()
        // Another open after a tap back from downloaded songs: its reports are shown at once.
        endReturning()
        // A queued video coming on by itself leaves Settings open, as YouTube's autoplay does.
        if (expand) _showSettings.value = false
        _botCheck.value = null
        val id = extractYouTubeVideoId(url)
        val target = if (resume) withResume(url) else url
        if (id != null && isYouTubeVideoPage(url)) {
            openBefore = lastOpen
            lastOpen = OpenRequest(id, android.os.SystemClock.elapsedRealtime())
        }
        // The page reloads even for the video already loaded (e.g. after closing the
        // mini-player), so the placeholder covers that too.
        if (id != null && isYouTubeVideoPage(url)) {
            val titles = known ?: knownVideo(id)
            pendingVideoJob?.cancel()
            pendingClearAt = Long.MAX_VALUE
            _pendingVideo.value = PendingVideo(id, titles?.first.orEmpty(), titles?.second.orEmpty())
            schedulePendingClear(PENDING_MAX_MS)
        }
        if (expand) _playerExpanded.value = true
        _webPageUrl.value = target
        return target
    }

    /**
     * [url] continuing where you stopped, when you open a partly watched video (ResumeRule): the
     * history's position, or the playing position if it is the video on screen. Links that name
     * a time, Shorts, live streams and YouTube Music are left as they are.
     */
    private fun withResume(url: String): String {
        if (!ResumeRule.isWatchLink(url) || ResumeRule.hasStartTime(url)) return url
        val id = extractYouTubeVideoId(url) ?: return url
        val live = _videoState.value
        val sec = if (live.videoId == id && _playbackSource.value == PlaybackSource.WEB && live.positionSec > 0) {
            val duration = live.bestDurationSec
            ResumeRule.resumeAt(live.positionSec, duration, if (duration > 0) live.positionSec.toFloat() / duration else 0f, live.isMusic)
        } else {
            resumeAtFor(id)
        }
        return if (sec > 0) ResumeRule.withStart(url, sec) else url
    }

    /** Where [videoId] continues if opened again (0: the start); also asked by the page (bridge thread). */
    fun resumeAtFor(videoId: String): Int {
        val w = resumePoints[videoId] ?: return 0
        return ResumeRule.resumeAt(w.positionSec, w.durationSec, w.watchedFraction, w.isMusic)
    }

    /** Title and channel of a video the app already lists somewhere (For you, feed, history). */
    private fun knownVideo(videoId: String): Pair<String, String>? {
        forYouState.value.items.firstOrNull { it.videoId == videoId }?.let { return it.title to it.channelName }
        feed.value.firstOrNull { it.videoId == videoId }?.let { return it.title to it.channelName }
        history.value.firstOrNull { it.videoId == videoId }?.let { return it.title to it.channelName }
        return null
    }

    /**
     * The player page loads [videoId] after all: it was opened inside the loaded page, but its
     * page did not arrive (BrowserController, InPageOpenFallback). As in [startOpening], the
     * placeholder covers the page until the first frame; the start is still timed from the
     * user's tap ([OpenTiming.reopening]).
     */
    fun onReopening(videoId: String) {
        lastOpen = OpenTiming.reopening(lastOpen, videoId, android.os.SystemClock.elapsedRealtime())
        val known = knownVideo(videoId)
        pendingVideoJob?.cancel()
        pendingClearAt = Long.MAX_VALUE
        _pendingVideo.value = PendingVideo(videoId, known?.first.orEmpty(), known?.second.orEmpty())
        schedulePendingClear(PENDING_MAX_MS)
    }

    /** Hides the placeholder after [afterMs], unless it is already due to go sooner. */
    private fun schedulePendingClear(afterMs: Long) {
        val at = android.os.SystemClock.uptimeMillis() + afterMs
        if (pendingVideoJob?.isActive == true && at >= pendingClearAt) return
        pendingVideoJob?.cancel()
        pendingClearAt = at
        pendingVideoJob = viewModelScope.launch {
            delay(afterMs)
            _pendingVideo.value = null
            pendingClearAt = Long.MAX_VALUE
        }
    }

    private fun clearPendingVideo() {
        pendingVideoJob?.cancel()
        pendingClearAt = Long.MAX_VALUE
        _pendingVideo.value = null
    }

    /**
     * A video tapped in the app's lists. [startSec] is the app's own resume point (History,
     * Continue watching): it starts the video there when it is opened, but a player page already
     * showing the video plays on from where it is.
     */
    fun openVideo(videoId: String, startSec: Int = 0) {
        // A Short from the app's lists (the subscriptions' feed, or one played in the Shorts tab
        // and then liked or saved) plays in the Shorts tab, as in the YouTube app, while that
        // tab is there.
        if (startSec == 0 && isKnownShort(videoId) && openShort("${ShortsTab.FEED_URL}/$videoId")) return
        openInPlayer(watchUrl(videoId, startSec))
    }

    /**
     * A video tapped in the browse page (or a link): play it in the player page. A link that
     * names a time was asked for: a video already showing jumps there.
     */
    fun openVideoUrl(url: String) {
        val link = youTubeLinkOrNull(url) ?: url
        openInPlayer(link, seekIfShown = ResumeRule.hasStartTime(link))
    }

    /** Shows [url] in the browse page inside the current tab (Music tab: Home). */
    fun openBrowse(url: String) {
        _showSettings.value = false
        _playerExpanded.value = false
        _showActionsSheet.value = false
        val tab = if (_currentTab.value == AppTab.MUSIC) AppTab.HOME else _currentTab.value
        _currentTab.value = tab
        _browseTab.value = tab
        _browsePage.value = BrowsePageState(url, loading = true)
        _browseRequests.tryEmit(url)
    }

    /** Back from the first browse page: the tab's own screen again. */
    fun closeBrowse() {
        _browseTab.value = null
    }

    // ---- search suggestions (as the apps show them while typing) ------------------------------
    private val _searchSuggestions = MutableStateFlow(SearchSuggestions())
    val searchSuggestions: StateFlow<SearchSuggestions> = _searchSuggestions.asStateFlow()
    private var suggestJob: Job? = null
    private val suggestCache = object : LinkedHashMap<String, List<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean = size > 64
    }

    /** What is typed in a search screen changed: suggestions after a short pause (cached). */
    fun onSearchQuery(query: String, music: Boolean) {
        val q = query.trim()
        suggestJob?.cancel()
        if (q.isEmpty() || youTubeLinkOrNull(q) != null) {
            _searchSuggestions.value = SearchSuggestions(q, music)
            return
        }
        val key = (if (music) "m:" else "y:") + q.lowercase()
        synchronized(suggestCache) { suggestCache[key] }?.let {
            _searchSuggestions.value = SearchSuggestions(q, music, it)
            return
        }
        suggestJob = viewModelScope.launch {
            delay(SUGGEST_DELAY_MS)
            val items = withContext(Dispatchers.IO) { fetchSuggestions(q, music) }
            if (items.isNotEmpty()) synchronized(suggestCache) { suggestCache[key] = items }
            _searchSuggestions.value = SearchSuggestions(q, music, items)
        }
    }

    /** Blocking: YouTube Music's own suggestions for its search (else YouTube's), YouTube's otherwise. */
    private fun fetchSuggestions(query: String, music: Boolean): List<String> {
        if (music) {
            try {
                YouTubeMusicHome.suggestions(query).takeIf { it.isNotEmpty() }?.let { return it.take(MAX_SUGGESTIONS) }
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "YouTube Music suggestions", e)
            }
        }
        return try {
            NewPipeSupport.searchSuggestions(query).take(MAX_SUGGESTIONS)
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "YouTube suggestions", e)
            emptyList()
        }
    }

    /** Search box: a pasted YouTube link opens directly, anything else is a YouTube search. */
    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val link = youTubeLinkOrNull(q)
        if (link != null) {
            openLink(link)
            return
        }
        viewModelScope.launch(Dispatchers.IO) { library.recordSearch(q) }
        openBrowse("$HOME_URL/results?search_query=${Uri.encode(q)}")
    }

    /**
     * Opens a YouTube / YouTube Music link (shared to the app, pasted into a search box): music
     * links go to the Music tab, videos to the player page, other pages to the browse page. A
     * time the link names (`&t=`) was asked for: a video or song already showing jumps there.
     */
    fun openLink(url: String) {
        _showSettings.value = false
        val asked = ResumeRule.hasStartTime(url)
        when {
            url.startsWith(MUSIC_HOME_URL) -> {
                // A song replaces what the player page holds. A search, artist, album or playlist
                // page opens inside a loaded YouTube Music page (MusicPageOpen): a closed song
                // stays loaded there, so it stays closed unless that page is loaded after all
                // (onPlayerPageReplaced).
                if (!MusicPageOpen.isPage(url)) _miniPlayerDismissedFor.value = ""
                showMusicLink(url)
                _openUrlRequests.tryEmit(PlayerOpen(url, seekIfShown = asked))
            }
            isYouTubeVideoPage(url) -> openInPlayer(url, seekIfShown = asked)
            else -> openBrowse(url)
        }
    }

    /**
     * The player page loads a YouTube Music page it was asked to open inside the loaded page
     * ([com.example.browser.BrowserController] could not): what it held is gone, so a closed
     * mini-player's mark goes too, as when a link is loaded ([openLink]).
     */
    fun onPlayerPageReplaced() {
        _miniPlayerDismissedFor.value = ""
    }

    /** The app's side of opening a YouTube Music [url] in the player page: the Music tab shows it. */
    private fun showMusicLink(url: String) {
        switchToWebPlayback()
        _botCheck.value = null
        _webPageUrl.value = url
        _currentTab.value = AppTab.MUSIC
        _musicPageShown.value = true
        _playerExpanded.value = false
    }

    fun deleteSearch(query: String) {
        viewModelScope.launch(Dispatchers.IO) { library.deleteSearch(query) }
    }

    /** The ✕ beside one of the Music tab's recent searches. */
    fun deleteMusicSearch(query: String) {
        viewModelScope.launch(Dispatchers.IO) { musicSearches.remove(query) }
    }

    /**
     * History's "Clear search history": Home's searches (also on the devices this one syncs with)
     * and the Music tab's (this phone's own).
     */
    fun clearSearchHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            library.clearSearches()
            musicSearches.clear()
            showBanner("Search history cleared")
        }
    }

    fun selectTab(tab: AppTab) {
        // The Shorts tab is not there with "Hide Shorts" on; tapped itself, Back goes to Home.
        if (tab == AppTab.SHORTS) {
            if (preferences.value.hideShorts) return
            shortsReturnTab = null
        }
        val sameTab = tab == _currentTab.value
        // Already on the tab's own screen (no page or sub-screen over it to go back from).
        val reselect = sameTab && !_playerExpanded.value && _browseTab.value != tab &&
            (tab != AppTab.LIBRARY || _libraryRoute.value == LibraryRoute.Root) &&
            (tab != AppTab.MUSIC || (!_musicPageShown.value && _musicBrowse.value.isEmpty() && !recap.isOpen && _musicList.value == null))
        if (reselect) _tabReselects.tryEmit(tab)
        if (sameTab && tab == AppTab.LIBRARY) _libraryRoute.value = LibraryRoute.Root
        // The Music tab tapped again on Explore or the Recap (not over YouTube Music's page): the music home.
        if (sameTab && tab == AppTab.MUSIC && !_musicPageShown.value && !_playerExpanded.value) {
            _musicBrowse.value = emptyList()
            recap.close()
            _musicList.value = null
        }
        // Tapping the tab that shows the browse page again: back to the tab's own screen.
        if (sameTab && _browseTab.value == tab && !_playerExpanded.value) _browseTab.value = null
        _currentTab.value = tab
        _playerExpanded.value = false
        if (tab == AppTab.HOME) refreshForYou(force = false)
        if (tab == AppTab.MUSIC) {
            // The Music tab opens on the app's music home (also when tapped again on YouTube
            // Music's page). YouTube Music itself is loaded only when a song, a search or its
            // home is opened from there, so a paused video is not replaced on the way.
            _musicPageShown.value = false
            refreshMusicForYou(force = false)
            loadYtmHome(force = false)
        }
    }

    /**
     * YouTube Music's own home page. With a song loaded there, its page is shown as it is
     * (loading the home page would stop the song).
     */
    fun openYouTubeMusic() {
        switchToWebPlayback()
        _currentTab.value = AppTab.MUSIC
        _playerExpanded.value = false
        _musicPageShown.value = true
        val video = _videoState.value
        val songLoaded = _browserState.value.url.startsWith(MUSIC_HOME_URL) && video.isMusicPage && video.videoId.isNotBlank()
        if (!songLoaded) {
            _botCheck.value = null
            _openUrlRequests.tryEmit(PlayerOpen(MUSIC_HOME_URL))
        }
    }

    /** Back to YouTube Music's page as it is (the song's player): the music mini-player's tap. */
    fun showMusicPage() {
        // Downloaded songs stand in: YouTube Music's page is held at another song, so the song
        // that plays is shown in the downloads player.
        if (fallbackActive && _playbackSource.value == PlaybackSource.OFFLINE) {
            expandOffline()
            return
        }
        if (!_browserState.value.url.startsWith(MUSIC_HOME_URL)) {
            openYouTubeMusic()
            return
        }
        _currentTab.value = AppTab.MUSIC
        _playerExpanded.value = false
        _musicPageShown.value = true
    }

    /** The Music tab's Explore (the compass), as in the YouTube Music app. */
    fun openMusicExplore() {
        _musicPageShown.value = false
        if (_musicBrowse.value.lastOrNull()?.browseId == YouTubeMusicHome.EXPLORE) return
        _musicBrowse.value = emptyList()
        openMusicBrowse(YouTubeMusicHome.EXPLORE, "", "Explore")
    }

    /** A button on a YouTube Music page (New releases, a mood...): its page, on top. */
    fun openMusicButton(button: YtmButton) = openMusicBrowse(button.browseId, button.params, button.title)

    /** A shelf's "More": YouTube Music's own pages in the app; a playlist in YouTube Music. */
    fun openMusicMore(link: YtmLink, title: String) {
        if (link.browseId.startsWith("FEmusic_")) {
            openMusicBrowse(link.browseId, link.params, title)
        } else {
            val kind = if (link.browseId.startsWith("VL")) YtmKind.PLAYLIST else YtmKind.OTHER
            openYtmItem(YtmItem(kind, title, "", "", browseId = link.browseId))
        }
    }

    private fun openMusicBrowse(browseId: String, params: String, title: String) {
        val entry = MusicBrowsePage(browseId, params, title)
        _musicBrowse.update { it + entry }
        loadMusicBrowse(entry.key, force = false)
    }

    /** Loads (or reuses) the page [key] of the stack. */
    fun loadMusicBrowse(key: String, force: Boolean) {
        val entry = _musicBrowse.value.lastOrNull { it.key == key } ?: return
        val cached = synchronized(musicBrowseCache) { musicBrowseCache[key] }?.takeIf { !force && System.currentTimeMillis() - it.first < MUSIC_BROWSE_TTL_MS }
        if (cached != null) {
            updateMusicBrowse(key) { it.copy(page = cached.second, loading = false, error = "") }
            return
        }
        updateMusicBrowse(key) { it.copy(loading = true, error = "") }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val page = YouTubeMusicHome.page(entry.browseId, entry.params)
                synchronized(musicBrowseCache) {
                    if (musicBrowseCache.size >= MUSIC_BROWSE_CACHE) {
                        musicBrowseCache.entries.minByOrNull { it.value.first }?.let { musicBrowseCache.remove(it.key) }
                    }
                    musicBrowseCache[key] = System.currentTimeMillis() to page
                }
                updateMusicBrowse(key) { it.copy(page = page, title = page.title.ifBlank { it.title }, loading = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "YouTube Music page $key", e)
                updateMusicBrowse(key) { it.copy(loading = false, error = "This page could not be loaded.") }
            }
        }
    }

    private fun updateMusicBrowse(key: String, change: (MusicBrowsePage) -> MusicBrowsePage) {
        _musicBrowse.update { stack -> stack.map { if (it.key == key) change(it) else it } }
    }

    /** Back on a YouTube Music page: the page under it, or the music home. */
    fun musicBrowseBack() {
        _musicBrowse.update { it.dropLast(1) }
    }

    /** From YouTube Music's page back to the app's music home (the song keeps playing). */
    fun showMusicHome() {
        _currentTab.value = AppTab.MUSIC
        _musicPageShown.value = false
    }

    /**
     * A song from the music home: plays in YouTube Music, whose radio continues after it.
     * [surface]: the shelf it was tapped on (only Quick picks' taps teach Quick picks).
     */
    fun playSong(videoId: String, surface: String = RecLog.SURFACE_QUICK_PICKS) {
        if (videoId.isBlank()) return
        musicForYou.opened(videoId, surface)
        openLink("$MUSIC_HOME_URL/watch?v=$videoId")
    }

    /**
     * A search from the music home (typed, a suggestion or a recent search tapped), on YouTube
     * Music's search page (a playing song goes on). It goes to the top of the Music tab's own
     * recent searches, never Home's; a pasted link only opens.
     */
    fun searchMusic(query: String) = openMusicSearch(query, record = true)

    /**
     * YouTube Music's search page for [query]. [record]: a search the user made (it goes to the
     * Music tab's recent searches); otherwise the app searched for them (an artist tapped), and
     * neither this call nor the page's address records it.
     */
    private fun openMusicSearch(query: String, record: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        youTubeLinkOrNull(q)?.let { link ->
            openLink(link)
            return
        }
        if (record) {
            unrecordedMusicSearch = null
            viewModelScope.launch(Dispatchers.IO) { musicSearches.record(q) }
        } else {
            unrecordedMusicSearch = q to android.os.SystemClock.elapsedRealtime()
        }
        switchToWebPlayback()
        _currentTab.value = AppTab.MUSIC
        _playerExpanded.value = false
        _musicPageShown.value = true
        _musicPageRequests.tryEmit("$MUSIC_HOME_URL/search?q=" + Uri.encode(q))
    }

    fun expandPlayer() {
        // Downloaded songs stand in: the player page holds another song (see showMusicPage).
        if (fallbackActive && _playbackSource.value == PlaybackSource.OFFLINE) {
            expandOffline()
            return
        }
        _playerExpanded.value = true
    }

    fun collapsePlayer() {
        _playerExpanded.value = false
        _showActionsSheet.value = false
        clearPendingVideo()
    }

    /**
     * The mini-player closed (its ✕, a swipe): as in the YouTube app the playback notification
     * goes too, and the player page is no longer kept running in the background
     * (BrowserController's keep-alive excludes a closed video): it used ~7% of a core for nothing.
     */
    fun dismissMiniPlayer() {
        _miniPlayerDismissedFor.value = _videoState.value.videoId
        if (_playbackSource.value == PlaybackSource.WEB) {
            stopBackgroundSession()
        } else if (fallbackActive) {
            // Downloaded songs standing in for YouTube Music, or the background saved songs: closing
            // their mini-player ends that session too. It stayed on, and with it the one-second loop
            // (TickNeedRule's standingIn) for as long as the process lived, with nothing playing
            // (idea 4's emulator test). The songs stay paused in the downloads player; a song opened
            // later starts as any song does.
            endFallback()
        }
    }

    fun openLibraryRoute(route: LibraryRoute) {
        _currentTab.value = AppTab.LIBRARY
        _libraryRoute.value = route
    }

    /** Back inside the tabs: Library sub-screen -> Library root -> Home. Returns false at Home. */
    fun navigateBackInTabs(): Boolean {
        if (_currentTab.value == AppTab.LIBRARY && _libraryRoute.value != LibraryRoute.Root) {
            _libraryRoute.value = LibraryRoute.Root
            return true
        }
        // The Shorts tab: back to the tab a Short was opened from, else Home.
        if (_currentTab.value == AppTab.SHORTS) {
            _currentTab.value = shortsReturnTab?.takeIf { it != AppTab.SHORTS } ?: AppTab.HOME
            shortsReturnTab = null
            return true
        }
        if (_currentTab.value != AppTab.HOME) {
            _currentTab.value = AppTab.HOME
            return true
        }
        return false
    }

    fun openActionsSheet() {
        if (_videoState.value.videoId.isNotBlank()) _showActionsSheet.value = true
    }

    fun dismissActionsSheet() {
        _showActionsSheet.value = false
    }


    // ---------------------------------------------------------------------------------------
    // For you (Home), stars, pull-down
    // ---------------------------------------------------------------------------------------

    /** Rebuilds the Home tab's "For you" list ([force]: even if it is recent). */
    fun refreshForYou(force: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            forYou.refresh(prefsRepo.preferencesFlow.first().starredChannels, force)
        }
    }

    /**
     * Pull-down on Home: on a topic or topic-page chip, its list again; otherwise new uploads from
     * subscriptions, then a new "For you" list. The chip row is built again too.
     */
    fun refreshHome() {
        if (homeRefreshJob?.isActive == true) return
        val chip = _homeChips.value.firstOrNull { it.key == _homeChip.value }
        rebuildHomeChips(force = true)
        if (chip != null && (chip.kind == HomeChipKind.TOPIC || chip.kind == HomeChipKind.PAGE)) {
            homeRefreshJob = viewModelScope.launch {
                _homeRefreshing.value = true
                try {
                    loadChipFeed(chip, force = true)?.join()
                } finally {
                    _homeRefreshing.value = false
                }
            }
            return
        }
        homeRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            _homeRefreshing.value = true
            try {
                // Home's pull-down is about For you: while YouTube's feeds are down, channel pages
                // are read only within the 3-hour limit of the app's own refreshes (FeedFallbackRule).
                if (library.allSubscriptions().isNotEmpty()) refreshFeedsNow(manual = false)
                forYou.refresh(prefsRepo.preferencesFlow.first().starredChannels, force = true)
            } finally {
                _homeRefreshing.value = false
            }
        }
    }

    fun forYouNotInterested(video: ForYouVideo) {
        viewModelScope.launch(Dispatchers.IO) {
            // Kept with its channel: "Not interested" also lowers the channel a little.
            library.rememberVideo(video.videoId, video.title, video.channelId, video.channelName, video.durationSec, video.viewCount, isMusic = false)
            library.setFeedback(video.videoId, FeedbackType.NOT_INTERESTED, true)
            forYou.remove(video.videoId)
            showBanner("Got it: fewer videos like this")
        }
    }

    /** "Don't recommend channel" on a For you video (Settings can show them again). */
    fun forYouHideChannel(video: ForYouVideo) {
        val key = video.channelId.takeIf { it.startsWith("UC") } ?: video.channelKey
        if (key.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            library.setFeedback(key, FeedbackType.HIDE_CHANNEL, true)
            forYou.removeChannel(key)
            forYou.removeChannel(video.channelKey)
            showBanner("Got it: no more videos from ${video.channelName.ifBlank { "this channel" }}")
        }
    }

    /**
     * "Block channel" in a video's ⋮ menu: the channel's videos are hidden wherever videos are
     * listed (ContentFilter, shield.js section 19). "Don't recommend channel" stays separate: it
     * only keeps the channel out of the recommendations. A subscribed channel is asked about: the
     * banner offers "Unsubscribe" for 8 s (the owner's choice, 25 Dec 2026); without the tap the
     * subscription is kept and only its uploads are hidden (unsubscribing reaches the other devices).
     */
    fun blockChannel(target: DownloadTarget) = blockChannel(target.channelId, target.channelName)

    fun blockChannel(channelId: String, channelName: String) {
        val id = channelId.trim().takeIf { it.startsWith("UC") }.orEmpty()
        val name = channelName.trim()
        if (id.isEmpty() && name.isEmpty()) return
        viewModelScope.launch {
            val added = prefsRepo.blockChannel(BlockedChannel(id, name, at = System.currentTimeMillis()))
            val label = name.ifBlank { "the channel" }
            val subscribed = id.isNotEmpty() && id in library.subscribedIds.first()
            when {
                !added -> showBanner("You can block up to ${ContentFilter.MAX_CHANNELS} channels")
                // Subscribed: ask whether to unsubscribe too (kept unless the button is tapped).
                // Not unsubscribe(): its own "Unsubscribed" banner, shown later from IO, would replace this one.
                subscribed -> showBannerFor("Blocked $label. Unsubscribe too?", 8000L, BannerAction("Unsubscribe") {
                    viewModelScope.launch(Dispatchers.IO) {
                        library.unsubscribe(id)
                        showBanner("Blocked and unsubscribed from $label")
                    }
                })
                else -> showBanner("Blocked $label")
            }
        }
    }

    /** The blocked entry that covers the video on screen's channel, if any. */
    fun blockedEntryFor(channelId: String, channelName: String): BlockedChannel? =
        preferences.value.blockedChannels.firstOrNull { ContentFilter(listOf(it), emptyList()).blocksChannel(channelId, channelName) }

    /** "Block channel" for the video on screen (the sheet under the video), or its undo. The video goes on playing. */
    fun toggleBlockCurrentChannel() {
        val actions = currentVideoActions.value
        val blocked = blockedEntryFor(actions.channelId, actions.channelName)
        if (blocked != null) unblockChannel(blocked) else blockChannel(actions.channelId, actions.channelName)
    }

    /** Settings → Filters → Unblock. */
    fun unblockChannel(channel: BlockedChannel) {
        viewModelScope.launch {
            prefsRepo.unblockChannel(channel.key)
            showBanner("Unblocked ${channel.name.ifBlank { "the channel" }}")
        }
    }

    /** Settings → Filters: a word or phrase whose videos are hidden. */
    fun addWordFilter(word: String) {
        viewModelScope.launch {
            if (!prefsRepo.addWordFilter(word) && preferences.value.wordFilters.size >= ContentFilter.MAX_WORDS) {
                showBanner("You can add up to ${ContentFilter.MAX_WORDS} words")
            }
        }
    }

    fun removeWordFilter(word: String) {
        viewModelScope.launch { prefsRepo.removeWordFilter(word) }
    }

    /** "Skip Shorts made with AI" (the Shorts tab; shield.js section 19). */
    fun toggleSkipAiShorts(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setSkipAiShorts(enabled) }
    }

    /** Channels hidden with "Don't recommend channel". */
    val hiddenChannelCount: StateFlow<Int> = library.feedbackTargets(FeedbackType.HIDE_CHANNEL)
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Home's and the Music tab's last week and what their rankings learned (Settings). */
    private val _recStats = MutableStateFlow<Pair<RecStats, RecStats>?>(null)
    val recStats: StateFlow<Pair<RecStats, RecStats>?> = _recStats.asStateFlow()

    /** Settings opened: works the numbers out (reads the logs). */
    fun loadRecStats() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _recStats.value = forYou.stats() to musicForYou.stats()
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "recommendation numbers", e)
            }
        }
    }

    /** Settings: hidden channels may be recommended again. */
    fun showHiddenChannelsAgain() {
        viewModelScope.launch(Dispatchers.IO) {
            library.allFeedback().filter { it.type == FeedbackType.HIDE_CHANNEL.name }
                .forEach { library.setFeedback(it.targetId, FeedbackType.HIDE_CHANNEL, false) }
            showBanner("Hidden channels can be recommended again")
        }
    }

    /** Home reached the end of the loaded "For you" videos: add more. */
    fun forYouLoadMore() {
        viewModelScope.launch(Dispatchers.IO) {
            forYou.extend(prefsRepo.preferencesFlow.first().starredChannels)
        }
    }

    /** "For you" videos that were on screen in For you (they count as shown in the next list). */
    fun forYouSeen(videoIds: Collection<String>) = forYou.markSeen(videoIds)

    /** A "For you" video was opened (so it was not skipped); [surface]: For you itself or another chip's list. */
    fun forYouOpened(videoId: String, surface: String = RecLog.SURFACE_HOME) = forYou.opened(videoId, surface)

    // ---- Home's chip row -------------------------------------------------------------------

    /** Home is on screen: the chip row is built from what was watched (at most every 10 minutes). */
    fun onHomeShown() = rebuildHomeChips(force = false)

    private fun rebuildHomeChips(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - homeChipsBuiltAt < HOME_CHIPS_TTL_MS) return
        homeChipsBuiltAt = now
        viewModelScope.launch(Dispatchers.IO) {
            val searches = try {
                library.recentSearches(30).first().map { it.query to it.lastUsedAt }
            } catch (_: Exception) {
                emptyList()
            }
            val chips = HomeChipRule.chips(homeTopics.all(), searches, now)
            val extra = exploreChip?.takeIf { e -> chips.none { it.key == e.key } }
            _homeChips.value = if (extra == null) chips else chips.take(2) + extra + chips.drop(2)
            // The selected topic dropped out of the row: back to All.
            if (_homeChips.value.none { it.key == _homeChip.value }) _homeChip.value = HomeChip(HomeChipKind.ALL, "All").key
        }
    }

    fun selectHomeChip(chip: HomeChip) {
        _homeChip.value = chip.key
        if (chip.kind == HomeChipKind.TOPIC || chip.kind == HomeChipKind.PAGE) loadChipFeed(chip, force = false)
    }

    /** Explore: a topic page in the app (selected as a chip), or a page on YouTube. */
    fun openExplore(entry: ExploreEntry) {
        val page = entry.page
        if (page == null) {
            openBrowse(if (entry.path.startsWith("http")) entry.path else HOME_URL + entry.path)
            return
        }
        val chip = HomeChip(HomeChipKind.PAGE, page.label, page)
        val chips = _homeChips.value
        if (chips.none { it.key == chip.key }) {
            exploreChip = chip
            _homeChips.value = chips.take(2) + chip + chips.drop(2)
        }
        selectHomeChip(chip)
    }

    /** Shows [chip]'s list, loading it if it is not recent (or [force]); the job, if one started. */
    private fun loadChipFeed(chip: HomeChip, force: Boolean): Job? {
        val key = chip.key
        val cached = chipFeeds[key]
        val ttl = if (chip.kind == HomeChipKind.PAGE) PAGE_FEED_TTL_MS else TOPIC_FEED_TTL_MS
        if (!force && cached != null && !cached.loading && System.currentTimeMillis() - cached.loadedAt < ttl) {
            if (_homeChip.value == key) _chipFeed.value = cached
            return null
        }
        val loading = (cached ?: ChipFeedState(key)).copy(loading = true)
        if (_homeChip.value == key) _chipFeed.value = loading
        if (!chipLoads.add(key)) return null
        chipFeeds[key] = loading
        return viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                buildChipFeed(chip)
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "Home chip ${chip.label} could not be loaded", e)
                ChipFeedState(key, false, cached?.videos.orEmpty(), "Could not load ${chip.label}. Pull down to try again.", 0L)
            } finally {
                chipLoads.remove(key)
            }
            chipFeeds[key] = result
            if (_homeChip.value == key) _chipFeed.value = result
        }
    }

    private suspend fun buildChipFeed(chip: HomeChip): ChipFeedState {
        val now = System.currentTimeMillis()
        val finished = try {
            library.recentHistory(500).filter { it.watchedFraction >= 0.9f }.mapTo(HashSet()) { it.videoId }
        } catch (_: Exception) {
            HashSet()
        }
        val exclude = finished + dislikedSnapshot
        val page = chip.page
        if (chip.kind == HomeChipKind.PAGE && page != null) {
            val loaded: List<ChipVideo> = try {
                YouTubeDestinations.fetch(page)
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "YouTube's ${page.label} page could not be loaded", e)
                emptyList()
            }
            val fromPage = loaded.filter { it.videoId !in exclude }
            if (fromPage.isNotEmpty()) return ChipFeedState(chip.key, false, fromPage, "", now)
            // The page did not answer (or had nothing): YouTube's results for its name instead.
            val found = searchChipVideos(page.label).filter { !it.isShort && it.videoId !in exclude }
            val note = if (found.isEmpty()) "YouTube's ${page.label} page could not be loaded. Pull down to try again."
            else "YouTube's ${page.label} page could not be loaded; these are search results."
            return ChipFeedState(chip.key, false, found, note, if (found.isEmpty()) 0L else now)
        }
        val pool = forYouState.value.items.map { v ->
            ChipVideo(
                v.videoId, v.title, v.channelId, v.channelName, v.durationSec,
                chipMeta(v.viewCount, if (v.publishedAt > 0) formatAgo(v.publishedAt, now) else v.publishedText),
                isShort = v.isShort
            )
        }
        val videos = HomeChipRule.topicFeed(chip.label, pool, searchChipVideos(chip.label), exclude)
        return ChipFeedState(
            chip.key, false, videos,
            if (videos.isEmpty()) "Nothing found for ${chip.label}. Pull down to try again." else "",
            if (videos.isEmpty()) 0L else now
        )
    }

    /** Blocking: YouTube's video results for [query] (first page) as chip videos; empty on failure. */
    private fun searchChipVideos(query: String): List<ChipVideo> = try {
        val now = System.currentTimeMillis()
        NewPipeSupport.searchVideos(query).map { r ->
            ChipVideo(
                r.videoId, r.title, r.channelId, r.channelName, r.durationSec,
                chipMeta(r.viewCount, if (r.uploadedAt > 0) formatAgo(r.uploadedAt, now) else r.uploadedText),
                isShort = r.isShort
            )
        }
    } catch (e: Exception) {
        android.util.Log.w("StreamShield", "Search for \"$query\" failed", e)
        emptyList()
    }

    private fun chipMeta(views: Long, age: String): String = listOfNotNull(
        views.takeIf { it > 0 }?.let { "${formatCount(it)} views" },
        age.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    /** Channel pictures the pages saw in YouTube's lists, {channelId: url} (bridge thread). */
    fun onChannelAvatars(json: String) {
        val pictures = try {
            val o = JSONObject(json)
            o.keys().asSequence().map { it to o.optString(it) }.toList()
        } catch (_: Exception) {
            return
        }
        ChannelAvatars.record(pictures)
    }

    /** A video's category and keywords from the page, once it plays (WebView's bridge thread). */
    fun onVideoTopics(json: String) {
        if (preferences.value.historyPaused) return
        val topic = HomeTopics.parse(json, System.currentTimeMillis()) ?: return
        homeTopics.record(topic)
    }

    // ---------------------------------------------------------------------------------------
    // For you (Music tab)
    // ---------------------------------------------------------------------------------------

    /** Rebuilds the Music tab's "For you" list ([force]: even if it is recent). */
    fun refreshMusicForYou(force: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { musicForYou.refresh(force) }
    }

    /** Pull-down on the music home: a new list. */
    fun refreshMusicHome() {
        if (musicRefreshJob?.isActive == true) return
        musicRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            _musicRefreshing.value = true
            try {
                loadYtmHome(force = true)
                musicForYou.refresh(force = true)
            } finally {
                _musicRefreshing.value = false
            }
        }
    }

    /** A radio (YouTube Music's endless mix) started from a song. */
    fun playRadio(videoId: String) {
        if (videoId.isBlank()) return
        openLink("$MUSIC_HOME_URL/watch?v=$videoId&list=RDAMVM$videoId")
    }

    /**
     * An artist's page in YouTube Music (a search for the name if the channel is not known; not
     * one of the Music tab's recent searches, as the YouTube Music app does not keep artist taps).
     */
    fun openMusicArtist(channelId: String, name: String) {
        if (channelId.startsWith("UC")) openLink("$MUSIC_HOME_URL/channel/$channelId")
        else openMusicSearch(name.removeSuffix(" - Topic"), record = false)
    }

    // ---- YouTube Music's own home shelves --------------------------------------------------

    /** Loads YouTube Music's home (or the selected chip's), unless loaded within the hour. */
    private fun ytmHomeFile() = File(getApplication<Application>().filesDir, YTM_HOME_FILE)

    /** YouTube Music's shelves as kept at the last load (refreshed when the Music tab opens). */
    private fun restoreYtmHome() {
        val text = try {
            ytmHomeFile().takeIf { it.exists() }?.readText()
        } catch (_: Exception) {
            null
        } ?: return
        val saved = YouTubeMusicHome.restore(text) ?: return
        ytmHomeSongs = homeSongsOf(saved.shelves)
        ytmHomePlaylists = homePlaylistsOf(saved.shelves)
        _ytmHome.update { if (it.shelves.isEmpty() && it.selected.isBlank()) it.copy(chips = it.chips.ifEmpty { saved.chips }, shelves = saved.shelves) else it }
    }

    private fun homePlaylistsOf(shelves: List<YtmShelf>): List<String> =
        shelves.flatMap { it.items }.map { YouTubeMusicHome.playlistIdOf(it) }.filter { it.isNotBlank() }.distinct()

    private fun homeSongsOf(shelves: List<YtmShelf>): List<MusicSong> =
        shelves.flatMap { it.items }
            .filter { (it.kind == YtmKind.SONG || it.kind == YtmKind.VIDEO) && it.videoId.isNotBlank() }
            .map { MusicSong(it.videoId, it.title, it.subtitle.substringBefore(" \u2022 ").trim(), "", 0, 0L, 0L, false, MusicSource.RELATED) }
            .distinctBy { it.videoId }

    private fun saveYtmHome() {
        try {
            val file = ytmHomeFile()
            val tmp = File(file.parentFile, "$YTM_HOME_FILE.tmp")
            tmp.writeText(YouTubeMusicHome.save(_ytmHome.value))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }

    /** Downloads [urls] into the image cache (not memory) once each, so they show at once later. */
    private fun prefetchImages(urls: List<String>) {
        if (!network.online.value) return
        val app = getApplication<Application>()
        val loader = app.imageLoader
        for (url in urls) {
            if (url.isBlank() || !prefetchedImages.add(url)) continue
            // Only the disk cache is wanted: a tiny decode (was full size, up to 1280x720, and
            // thrown away) still stores the original download.
            loader.enqueue(
                ImageRequest.Builder(app).data(url).memoryCachePolicy(CachePolicy.DISABLED).size(PREFETCH_DECODE_PX).build()
            )
        }
    }

    fun loadYtmHome(force: Boolean) {
        val current = _ytmHome.value
        if (!force && (current.loading || (current.shelves.isNotEmpty() &&
                System.currentTimeMillis() - current.loadedAt < YTM_HOME_TTL_MS))
        ) return
        ytmJob?.cancel()
        val chip = current.selected
        ytmJob = viewModelScope.launch(Dispatchers.IO) {
            _ytmHome.update { it.copy(loading = true, error = "") }
            try {
                val page = YouTubeMusicHome.fetch(chip)
                ytmPage = page
                ytmPages = 1
                _ytmHome.update {
                    it.copy(
                        chips = if (chip.isBlank() && page.chips.isNotEmpty()) page.chips else it.chips,
                        shelves = page.shelves,
                        loading = false,
                        hasMore = page.continuation.isNotBlank(),
                        loadedAt = System.currentTimeMillis()
                    )
                }
                if (chip.isBlank()) {
                    saveYtmHome()
                    val hadSongs = ytmHomeSongs.isNotEmpty() || ytmHomePlaylists.isNotEmpty()
                    ytmHomeSongs = homeSongsOf(page.shelves)
                    ytmHomePlaylists = homePlaylistsOf(page.shelves)
                    // A new listener's Quick picks start from these songs: build them now.
                    if (!hadSongs && musicForYou.state.value.items.isEmpty()) musicForYou.refresh(force = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "YouTube Music home", e)
                val why = listOfNotNull(e.javaClass.simpleName, e.message?.take(100)).joinToString(": ")
                _ytmHome.update { it.copy(loading = false, error = "YouTube Music's own shelves could not be loaded ($why). Pull down to try again.") }
            }
        }
    }

    /** A mood chip: YouTube Music's home for it (the same chip again: the whole home). */
    fun selectYtmChip(params: String) {
        val next = if (_ytmHome.value.selected == params) "" else params
        _ytmHome.update { it.copy(selected = next, shelves = emptyList(), hasMore = false) }
        loadYtmHome(force = true)
    }

    /** The end of the shelves was reached: YouTube Music's next ones (a few pages at most). */
    fun loadMoreYtm() {
        val page = ytmPage ?: return
        if (page.continuation.isBlank() || ytmPages >= YTM_MAX_PAGES || ytmJob?.isActive == true) return
        ytmJob = viewModelScope.launch(Dispatchers.IO) {
            _ytmHome.update { it.copy(loadingMore = true) }
            try {
                val next = YouTubeMusicHome.more(page)
                ytmPage = next
                ytmPages++
                _ytmHome.update {
                    it.copy(
                        shelves = it.shelves + next.shelves,
                        loadingMore = false,
                        hasMore = next.continuation.isNotBlank() && ytmPages < YTM_MAX_PAGES
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "YouTube Music home, more", e)
                _ytmHome.update { it.copy(loadingMore = false, hasMore = false) }
            }
        }
    }

    fun openYtmItem(item: YtmItem) = openLink(YouTubeMusicHome.urlFor(item, MUSIC_HOME_URL))

    fun musicLoadMore() {
        viewModelScope.launch(Dispatchers.IO) { musicForYou.extend() }
    }

    /** Songs of the music "For you" that were on screen (they count as shown in the next list). */
    fun musicSeen(videoIds: Collection<String>) = musicForYou.markSeen(videoIds)

    fun musicNotInterested(song: MusicSong) {
        viewModelScope.launch(Dispatchers.IO) {
            // Kept with its artist: "Not interested" also lowers the artist a little.
            library.rememberVideo(song.videoId, song.title, song.channelId, song.artist, song.durationSec, song.viewCount, isMusic = true)
            library.setFeedback(song.videoId, FeedbackType.NOT_INTERESTED, true)
            musicForYou.remove(song.videoId)
            showBanner("Got it: fewer songs like this")
        }
    }

    /** YouTube's related list for a video the player page opened (WebView's bridge thread). */
    fun onRelatedList(json: String) {
        val (seed, items) = RelatedLists.fromPage(json, System.currentTimeMillis()) ?: return
        android.util.Log.i("StreamShield", "related list from the page: $seed, ${items.size} videos")
        forYou.addRelated(seed, items)
    }

    /** YouTube Music's queue for a song, from the page (called on the WebView's bridge thread). */
    fun onMusicQueue(json: String) {
        val (seed, items) = MusicForYouRepository.parseQueue(json) ?: return
        musicForYou.addQueue(seed, items)
    }

    // ---------------------------------------------------------------------------------------
    // No connection: downloaded songs instead of YouTube Music (FallbackRule), and the up-next
    // cache that keeps YouTube Music's next songs ready for that (UpNextCache)
    // ---------------------------------------------------------------------------------------

    /** YouTube Music's songs from the current one on, from the page (WebView's bridge thread). */
    fun onMusicUpcoming(json: String) {
        upcoming = parseUpcoming(json) ?: return
        viewModelScope.launch { refreshUpNext() }
    }

    private fun parseUpcoming(json: String): Upcoming? = try {
        val o = JSONObject(json)
        val items = o.optJSONArray("items")
        val songs = if (items == null) emptyList<QueueSong>() else (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id")
            if (!SONG_ID.matches(id)) null
            else QueueSong(id, item.optString("title"), item.optString("artist"), item.optString("channelId"), item.optInt("dur"))
        }
        if (songs.isEmpty()) null else Upcoming(o.optString("list"), songs)
    } catch (_: Exception) {
        null
    }

    /** Keeps the up-next cache in step with YouTube Music's queue (main thread). */
    private fun refreshUpNext() {
        // Saved songs playing in the background: the cache keeps saving the queue's next songs.
        if (fallbackActive && fallbackBackground) {
            refreshBackgroundUpNext()
            return
        }
        if (_playbackSource.value != PlaybackSource.WEB || fallbackActive) return
        val up = upcoming ?: return
        val current = lastMusicId
        val at = up.songs.indexOfFirst { it.videoId == current }
        val now = System.currentTimeMillis()
        if (current.isBlank() || at < 0) {
            noteUpNextQueueMiss(current, up, now)
            return
        }
        upNextQueueMissFor = ""
        upNext.noteQueueMiss(0L)
        val allowed = preferences.value.upNextCacheEnabled && network.online.value &&
            _videoState.value.isMusicPage && now - lastWebPlayingAt <= UP_NEXT_PLAYING_MS
        val download = allowed && UpNextRule.listenedEnough(listenClock.heardMs(current, now))
        val downloaded = offlineItems.value.filter { it.isDone }.mapTo(HashSet()) { it.videoId }
        upNext.update(
            current, up.songs.drop(at + 1), recentMusic.toList(), download, UpNextRule.ahead(network.kind.value),
            finishRunning = allowed
        ) { it in downloaded }
    }

    /**
     * [refreshUpNext] found YouTube Music playing [current] while the upcoming list it reported
     * ([up]) does not hold it, so nothing is saved (final review of 28 Dec 2026, finding 3: a radio
     * that saved nothing for minutes was fine after a restart; this early return fits that as well
     * as the low space Diagnostics already shows). Behaviour is unchanged: one logcat line per song
     * and a Diagnostics hint ("waiting: ..." after Saved / failed) while it lasts.
     */
    private fun noteUpNextQueueMiss(current: String, up: Upcoming, now: Long) {
        val state = _videoState.value
        if (current.isBlank() || !state.isMusicPage || !state.isPlaying) {
            upNext.noteQueueMiss(0L)
            return
        }
        upNext.noteQueueMiss(now)
        if (upNextQueueMissFor == current) return
        upNextQueueMissFor = current
        android.util.Log.i(
            "StreamShield",
            "Up next: the song playing ($current) is not in the upcoming list (${up.songs.size} songs, from " +
                "${up.songs.firstOrNull()?.videoId ?: "-"}); nothing saved until it is"
        )
    }

    /**
     * The song playing has just played 30 s (UpNextRule): the up-next cache may start saving the
     * next songs now rather than at its next 15 s refresh. Once per song.
     */
    private fun upNextListenTick() {
        val id = lastMusicId
        if (id.isBlank() || id == upNextListenedFor) return
        if (!UpNextRule.listenedEnough(listenClock.heardMs(id, System.currentTimeMillis()))) return
        upNextListenedFor = id
        refreshUpNext()
    }

    /** Follows playback for the switch to downloaded songs and back, and for the up-next cache. */
    private fun trackForFallback(state: WebVideoState) {
        if (_playbackSource.value == PlaybackSource.OFFLINE) {
            if (fallbackActive && fallbackBackground) {
                trackBackgroundSongs(state)
                return
            }
            // The user's own download, or downloaded songs standing in: YouTube Music's song no
            // longer plays (it may never report its pause), so its 30 s stop counting
            // (UpNextRule); the saved songs played in the background count as its songs do.
            listenClock.stop(System.currentTimeMillis())
            if (!fallbackActive) return
            if (state.isPlaying && state.videoId.isNotBlank()) {
                fallbackPlayed.add(state.videoId)
                fallbackStartingUntil = 0L
            }
            // The song ended: the connection is back (paused at its end), or the list ran out.
            if (state.ended && (_offlinePauseAtEnd.value || network.online.value)) returnToYouTubeMusic()
            return
        }
        // The song at whose end the app takes over has ended (the page stays on it): saved songs play.
        if (endOfArmedSong(state) && startBackgroundSongs(state)) return
        if (!state.isMusicPage || state.videoId.isBlank()) {
            notPlayingSince = 0L
            // A video took the page: the song's time stops (it never reported its pause). Not for
            // a blank report (between two songs), after which the same song may go on unreported.
            if (state.videoId.isNotBlank()) listenClock.stop(System.currentTimeMillis())
            return
        }
        val now = System.currentTimeMillis()
        listenClock.note(state.videoId, state.isPlaying, now)
        when {
            state.isPlaying -> {
                lastWebPlayingAt = now
                notPlayingSince = 0L
                if (state.videoId != lastMusicId) {
                    if (lastMusicId.isNotBlank()) {
                        recentMusic.remove(lastMusicId)
                        recentMusic.addFirst(lastMusicId)
                        while (recentMusic.size > RECENT_MUSIC_MAX) recentMusic.removeLast()
                    }
                    lastMusicId = state.videoId
                    if (state.videoId != fallbackFromId) fallbackFromId = ""
                    refreshUpNext()
                }
            }
            state.pageUserPaused -> notPlayingSince = 0L
            notPlayingSince == 0L && now - lastWebPlayingAt <= EXPECTED_PLAYING_MS && expectsPlayback(state) ->
                notPlayingSince = now
        }
    }

    /**
     * Not playing, and the song should play (FallbackRule.expectsPlayback): a song YouTube Music
     * moved on to has not started, a song ended and autoplay goes on, or the song the user went
     * back to at a tap (also at a later position). A song paused in the middle is left alone.
     */
    private fun expectsPlayback(state: WebVideoState): Boolean = FallbackRule.expectsPlayback(
        videoId = state.videoId,
        lastPlayedId = lastMusicId,
        positionSec = state.positionSec,
        reachedEnd = reachedEnd(state),
        autoplayGoesOn = preferences.value.autoplayEnabled &&
            !(state.autoAdvance == "none" && System.currentTimeMillis() - state.autoAdvanceAt < 60_000L),
        returningTo = returningTo
    )

    /** Every second: switch to downloaded songs, or prepare going back to YouTube Music. */
    private fun fallbackTick() {
        if (fallbackActive && fallbackBackground) {
            backgroundTick()
            return
        }
        // Whether the app takes over at the end of the song playing (also lets go when it no longer may).
        armBackgroundSongs()
        if (fallbackActive) {
            val back = FallbackRule.mayReturn(
                android.os.SystemClock.elapsedRealtime(), network.online.value, network.changedAt, fallbackStartedAt
            )
            if (_offlinePauseAtEnd.value != back) _offlinePauseAtEnd.value = back
            // The list ran out while offline, and the connection is back.
            if (back && _playbackSource.value == PlaybackSource.OFFLINE && _videoState.value.ended) returnToYouTubeMusic()
            return
        }
        if (_playbackSource.value != PlaybackSource.WEB) return
        val state = _videoState.value
        val from = state.videoId.ifBlank { lastMusicId }
        if (from.isNotBlank() && from != fallbackFromId) {
            val web = WebSnapshot(state.isMusicPage, state.isPlaying, state.pageUserPaused, state.stallAt)
            val trigger = FallbackRule.trigger(System.currentTimeMillis(), network.online.value, web, notPlayingSince)
            // Back from saved songs played in the background: the page, rested (hidden) for
            // minutes, gets longer than 10 s to start the song (BackgroundSongsRule.RETURN_START_MS).
            val waiting = trigger == FallbackTrigger.NOT_STARTING &&
                android.os.SystemClock.elapsedRealtime() < backgroundReturnGraceUntil
            if (trigger != FallbackTrigger.NONE && !waiting) startFallback(trigger, from, state)
        }
        if (++fallbackTicks % 15 == 0) refreshUpNext()
    }

    private fun startFallback(trigger: FallbackTrigger, from: String, state: WebVideoState) {
        fallbackFromId = from
        // Decided for this song: the stand-in no longer waits (PageRestRule), also when no songs
        // are found below and nothing else changes (review of idea 4, nit 3).
        playbackInputsChanged()
        val queue = upcoming?.songs.orEmpty()
        val listId = upcoming?.listId.orEmpty()
        val at = queue.indexOfFirst { it.videoId == from }
        val queueAfter = if (at >= 0) queue.drop(at + 1).map { it.videoId } else emptyList<String>()
        // A song that did not finish (waiting for data, or not started) plays first if it is here.
        val resumeCurrent = state.videoId == from && !reachedEnd(state)
        val startMs = if (resumeCurrent) state.positionSec * 1000L else 0L
        val artistKey = artistKeyOf(state.channel, state.channelId)
        val listed = musicForYou.listedWith(from)
        val cached = upNext.localSongs()
        val downloads = offlineItems.value.filter { it.isDone && it.isMusic }
        val offlineAtTrigger = !network.online.value
        viewModelScope.launch {
            val cutoff = System.currentTimeMillis() - FallbackRule.RECENT_HOURS * 3_600_000L
            val recent = withContext(Dispatchers.IO) {
                try {
                    library.recentHistory(300).filter { it.lastWatchedAt >= cutoff }.mapTo(HashSet()) { it.videoId }
                } catch (_: Exception) {
                    emptySet<String>()
                }
            }
            // Meanwhile YouTube Music may have started playing again, or another player took over.
            val now = _videoState.value
            if (fallbackActive || _playbackSource.value != PlaybackSource.WEB || (now.isPlaying && now.stallAt <= 0L)) return@launch
            val local = cached + downloads.map {
                LocalSong(it.videoId, it.title, it.channelName, it.channelId, it.durationSec, cached = false,
                    smartRank = if (it.isSmart) it.smartRank else Int.MAX_VALUE)
            }
            val ordered = FallbackRule.order(from, artistKey, queueAfter, listed, local, recent)
            val byId = downloads.associateBy { it.videoId }
            val first = if (resumeCurrent) byId[from] ?: upNext.item(from) else null
            val items = listOfNotNull(first) + ordered.mapNotNull { s -> if (s.cached) upNext.item(s.videoId) else byId[s.videoId] }
            val reason = fallbackReason(trigger)
            if (items.isEmpty()) {
                if (noSongsNotedFor != from) {
                    noSongsNotedFor = from
                    showBannerFor("No connection, and no downloaded songs to play", 4000L)
                }
                _fallbackDiagnostics.value = FallbackDiagnostics(System.currentTimeMillis(), "$reason; no downloaded songs to play")
                return@launch
            }
            flushProgress()
            fallbackActive = true
            fallbackStartedAt = android.os.SystemClock.elapsedRealtime()
            fallbackOfflineAtSwitch = offlineAtTrigger || !network.online.value
            fallbackStartingUntil = fallbackStartedAt + FALLBACK_START_HOLD_MS
            fallbackQueue = queue
            fallbackListId = listId
            fallbackPlayed.clear()
            if (!resumeCurrent) fallbackPlayed.add(from)
            upNext.frozen = true
            upNext.stopFetching()
            // Non-music parts are skipped only by "Play saved songs in the background", not here.
            _offlineSkips.value = emptyMap()
            _offlinePauseAtEnd.value = false
            // YouTube Music's song screen on view: the page stays on the song it was held at, so
            // the downloads player covers it with the song that plays (FallbackRule).
            val cover = FallbackRule.coversSongScreen(
                _playerExpanded.value, _currentTab.value == AppTab.MUSIC, _musicPageShown.value,
                MusicMinimize.isSongPage(_browserState.value.url)
            )
            if (cover && _currentTab.value == AppTab.MUSIC) _musicPageShown.value = false
            _playerExpanded.value = false
            _showActionsSheet.value = false
            _miniPlayerDismissedFor.value = ""
            endReturning()
            _playbackSource.value = PlaybackSource.OFFLINE
            _offlineExpanded.value = cover
            _videoState.value = WebVideoState()
            _offlinePlayRequests.tryEmit(OfflinePlayRequest(items, 0, if (first != null) startMs else 0L))
            playbackInputsChanged()
            // Android may still report a working connection (a weak signal, or a page the phone
            // slowed down in the background): then "no connection" would be wrong.
            showBannerFor(
                if (network.online.value) "YouTube Music stopped loading: playing downloaded songs"
                else "No connection: playing downloaded songs",
                3000L
            )
            _fallbackDiagnostics.value = FallbackDiagnostics(System.currentTimeMillis(), reason, items.size)
            launch {
                delay(FALLBACK_START_HOLD_MS)
                if (fallbackStartingUntil != 0L) {
                    fallbackStartingUntil = 0L
                    resyncService()
                }
            }
        }
    }

    private fun fallbackReason(trigger: FallbackTrigger): String = when (trigger) {
        FallbackTrigger.NO_CONNECTION -> "no connection when the song ended"
        FallbackTrigger.NOT_STARTING -> "the next song did not start within ${FallbackRule.START_TIMEOUT_MS / 1000} s"
        FallbackTrigger.STALLED -> "the song was waiting for data"
        FallbackTrigger.NONE -> ""
    }

    /** The connection is back: YouTube Music continues its queue after the songs that played. */
    private fun returnToYouTubeMusic() {
        val ids = fallbackQueue.map { it.videoId }
        val next = fallbackQueue.getOrNull(FallbackRule.resumeIndex(ids, fallbackPlayed))
        val listId = fallbackListId
        val played = fallbackPlayed.size
        val wasExpanded = _offlineExpanded.value
        endFallback()
        switchToWebPlayback()
        if (next == null) {
            showBanner("Back online")
            _fallbackDiagnostics.update { it.copy(back = "back online after $played songs (nothing queued)") }
            return
        }
        // The downloads player was open full size: YouTube Music's song screen takes its place,
        // as on a tap (returnNow).
        if (wasExpanded) {
            _currentTab.value = AppTab.MUSIC
            _playerExpanded.value = false
            _musicPageShown.value = true
        }
        val url = "$MUSIC_HOME_URL/watch?v=${next.videoId}" + (if (listId.isNotBlank()) "&list=" + Uri.encode(listId) else "")
        // Playback is expected now: if YouTube Music cannot start the song, the switch happens again.
        lastWebPlayingAt = System.currentTimeMillis()
        notPlayingSince = 0L
        // The one-second loop watches whether it starts (TickNeedRule's up-next window).
        playbackInputsChanged()
        _webStartRequests.tryEmit(url)
        showBanner("Back online: YouTube Music continues")
        _fallbackDiagnostics.update { it.copy(back = "back online after $played songs, continued with ${next.title.ifBlank { next.videoId }}") }
    }

    /**
     * The user tapped Play ([next] false) or Next on the downloaded song standing in (the bar, the
     * downloads player, the notification, the lock screen, the widget). With a working connection
     * YouTube Music takes over at once (FallbackRule.userReturn), without the automatic return's
     * waits: true, and the offline player leaves the tap alone. [currentId], [positionMs],
     * [durationMs] (0 if not known) and [ended]: the offline player's song. Main thread.
     */
    /** Downloaded songs are standing in for YouTube Music (their Next may go back to it). */
    val standingInForMusic: Boolean get() = fallbackActive && _playbackSource.value == PlaybackSource.OFFLINE

    fun returnToMusicOnTap(next: Boolean, currentId: String, positionMs: Long, durationMs: Long, ended: Boolean): Boolean {
        if (!fallbackActive || _playbackSource.value != PlaybackSource.OFFLINE) return false
        // Saved songs playing in the background: Next goes to the next saved song while hidden.
        if (fallbackBackground) return backgroundTap(next, currentId, ended)
        // The connection must be back (not a weak signal Android reported all along, where
        // YouTube Music was just failing: there the downloads player keeps the tap).
        val back = FallbackRule.userMayReturn(
            android.os.SystemClock.elapsedRealtime(), network.online.value, network.changedAt, fallbackStartedAt,
            fallbackOfflineAtSwitch
        )
        if (!back) return false
        val queueIds = fallbackQueue.map { it.videoId }
        val target = FallbackRule.userReturn(next, currentId, positionMs, durationMs, ended, queueIds, fallbackPlayed) ?: return false
        returnNow(target)
        return true
    }

    private fun returnNow(target: ReturnTarget) {
        val listId = fallbackListId
        val song = fallbackQueue.firstOrNull { it.videoId == target.videoId }
        val standIn = _videoState.value
        val played = fallbackPlayed.size
        val wasExpanded = _offlineExpanded.value
        var url = "$MUSIC_HOME_URL/watch?v=${target.videoId}"
        if (target.inQueue && listId.isNotBlank()) url += "&list=" + Uri.encode(listId)
        if (target.startSec > 0) url += "&t=${target.startSec}"
        endFallback()
        switchToWebPlayback()
        // Until the page plays it: the song asked for on the bar, notification and widget (the
        // stand-in's details for the same song, the queue's for the next one), still "playing".
        val shown = if (standIn.videoId == target.videoId) {
            // Not the app's player's playRequested: a page state, "playing" only by the hold.
            standIn.copy(url = url, isPlaying = false, playRequested = false, positionSec = target.startSec, anchorMs = -1L, ended = false)
        } else {
            WebVideoState(
                videoId = target.videoId, url = url, title = song?.title.orEmpty(), channel = song?.artist.orEmpty(),
                channelId = song?.channelId.orEmpty(), durationSec = song?.durationSec ?: 0
            )
        }
        // Inside the loaded page (a song it failed while held is loaded again there, shield.js),
        // at the stand-in's place: a time asked for.
        continueOnPage(url, shown, wasExpanded, seekIfShown = true)
        showBanner("Back online: YouTube Music continues")
        val how = if (target.startSec > 0) "at ${target.startSec / 60}:${"%02d".format(target.startSec % 60)}" else "from the start"
        _fallbackDiagnostics.update {
            it.copy(back = "back online after $played songs, at a tap: ${(song?.title ?: standIn.title).ifBlank { target.videoId }} $how")
        }
    }

    /**
     * Back from downloaded songs to YouTube Music's page, inside the loaded page: [url] (the song,
     * its list, a time) shown as [shown] until the page plays it, still "playing" on the bar,
     * notification and widget meanwhile. [wasExpanded]: the downloads player was open full size,
     * so YouTube Music's song screen takes its place.
     */
    private fun continueOnPage(
        url: String, shown: WebVideoState, wasExpanded: Boolean, seekIfShown: Boolean,
        holdMs: Long = FALLBACK_RETURN_HOLD_MS
    ) {
        returningTo = shown.videoId
        returningUntil = android.os.SystemClock.elapsedRealtime() + holdMs
        pausedReturnTo = ""
        _videoState.value = shown
        syncBackgroundService(shown, fromReport = false)
        syncWidget(shown)
        if (wasExpanded) {
            _currentTab.value = AppTab.MUSIC
            _playerExpanded.value = false
            _musicPageShown.value = true
        }
        // Playback is expected now: if YouTube Music cannot start the song, the switch happens again
        // (FallbackRule.trigger: "not starting" counts from now, also for a song resumed at a
        // position and for the song the switch came from).
        lastWebPlayingAt = System.currentTimeMillis()
        notPlayingSince = lastWebPlayingAt
        fallbackFromId = ""
        // The one-second loop watches for the start (TickNeedRule: the stand-in waits), and the page is awake.
        playbackInputsChanged()
        _openUrlRequests.tryEmit(PlayerOpen(url, seekIfShown = seekIfShown))
        viewModelScope.launch {
            delay(holdMs)
            if (returningUntil != 0L && android.os.SystemClock.elapsedRealtime() >= returningUntil) {
                endReturning()
                resyncService()
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // "Play saved songs in the background" (BackgroundSongsRule): with the app hidden, the saved
    // songs of YouTube Music's queue play in the app's own player from the end of a song on
    // ---------------------------------------------------------------------------------------

    private fun hiddenNow(): Boolean = !_appVisible.value && !_isInPipMode.value

    private fun backgroundConditions(state: WebVideoState, playing: Boolean): BackgroundConditions {
        val prefs = preferences.value
        return BackgroundConditions(
            enabled = prefs.backgroundSavedSongs,
            upNextOn = prefs.upNextCacheEnabled,
            appVisible = _appVisible.value,
            pip = _isInPipMode.value,
            hiddenForMs = if (hiddenSince > 0L) android.os.SystemClock.elapsedRealtime() - hiddenSince else 0L,
            webSource = _playbackSource.value == PlaybackSource.WEB,
            musicSong = state.isMusicPage && state.videoId.isNotBlank() && !state.isLive,
            playing = playing,
            appQueue = _playQueue.value.isNotEmpty(),
            sleepAtEnd = _sleepTimer.value.endOfVideo,
            shortsShown = shortsShown.value,
            standingIn = fallbackActive
        )
    }

    /** A song that plays without a connection: in the up-next cache, else an audio download of it. */
    private fun savedSong(videoId: String): OfflineItemEntity? =
        upNext.item(videoId) ?: offlineItems.value.firstOrNull { it.videoId == videoId && it.isDone && it.isMusic && it.audioOnly }

    /**
     * The saved songs that play after [fromId] (BackgroundSongsRule.savedRun), as the app's player
     * takes them. Each song is looked up once (a file check).
     */
    private fun backgroundItems(queue: List<String>, fromId: String): List<OfflineItemEntity> {
        val found = HashMap<String, OfflineItemEntity?>()
        fun saved(id: String) = found.getOrPut(id) { savedSong(id) }
        return BackgroundSongsRule.savedRun(queue, fromId) { saved(it) != null }.mapNotNull { saved(it) }
    }

    /** Time left in [state]'s song (ms), from its exact anchor when it has one; null if its length is not known. */
    private fun leftMsOf(state: WebVideoState): Long? {
        val position = if (state.anchorMs >= 0L) {
            state.anchorMs + ((System.currentTimeMillis() - state.anchorAt).coerceAtLeast(0L) * state.anchorRate).toLong()
        } else {
            state.positionSec * 1000L
        }
        return BackgroundSongsRule.leftMs(state.bestDurationSec * 1000L, position)
    }

    /**
     * Every second, and when the app is hidden or shown: whether the app's player takes over at
     * the end of the song playing (the page's `config.endHold`), and the list made ready for it
     * in the song's last seconds (BackgroundSongsRule.prepareNow).
     */
    private fun armBackgroundSongs() {
        val armed = _pageEndHold.value
        // Nothing to do for most people (the setting is off by default).
        if (!preferences.value.backgroundSavedSongs && armed.isEmpty() && backgroundPrepared.isEmpty()) return
        val state = _videoState.value
        val queue = upcoming?.songs?.map { it.videoId }.orEmpty()
        val playing = state.isPlaying || endOfArmedSong(state)
        val arm = BackgroundSongsRule.armFor(backgroundConditions(state, playing), state.videoId, queue) { savedSong(it) != null }
        if (arm != armed) {
            _pageEndHold.value = arm
            if (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG) {
                android.util.Log.i("StreamShield", if (arm.isNotEmpty()) "Background saved songs: armed at $arm" else "Background saved songs: not armed")
            }
        }
        if (arm.isEmpty()) {
            if (backgroundPrepared.isNotEmpty()) {
                backgroundPrepared = ""
                if (_playbackSource.value != PlaybackSource.OFFLINE) emitOfflinePlay(OfflinePlayRequest(emptyList(), 0, play = false))
            }
            if (_offlineSkips.value.isNotEmpty()) _offlineSkips.value = emptyMap()
            return
        }
        val items = backgroundItems(queue, arm)
        // The non-music parts are looked up while armed, so the first saved song's is known at the switch.
        loadBackgroundSkips(items)
        if (!BackgroundSongsRule.prepareNow(leftMsOf(state))) return
        val key = arm + ":" + items.joinToString(",") { it.id }
        if (key != backgroundPrepared) {
            backgroundPrepared = key
            emitOfflinePlay(OfflinePlayRequest(items, 0, play = false))
        }
    }

    /**
     * Hands [request] to the app's player. Its collector never suspends (OfflinePlayerController
     * queues each request on its own lock), so the buffer only fills if nothing collects; a
     * refused request is logged rather than lost without a word.
     */
    private fun emitOfflinePlay(request: OfflinePlayRequest) {
        if (!_offlinePlayRequests.tryEmit(request)) {
            android.util.Log.w("StreamShield", "Downloads player: a play request was not taken (${request.items.size} items, play=${request.play})")
        }
    }

    /**
     * The page reports the armed song at its end: ended, or stopped (not by the user) within 2 s
     * of it, should YouTube's player stop it a moment before its media element ends.
     */
    private fun endOfArmedSong(state: WebVideoState): Boolean {
        val armed = _pageEndHold.value
        return armed.isNotEmpty() && state.videoId == armed && !state.isPlaying && !state.pageUserPaused && reachedEnd(state)
    }

    /** The armed song ended on the page: the saved songs after it play in the app's player (false: not after all). */
    private fun startBackgroundSongs(state: WebVideoState): Boolean {
        val from = state.videoId
        val up = upcoming
        val queue = up?.songs.orEmpty()
        val items = if (BackgroundSongsRule.mayPlay(backgroundConditions(state, playing = true))) {
            backgroundItems(queue.map { it.videoId }, from)
        } else {
            emptyList()
        }
        if (items.isEmpty()) {
            // The page moves on by itself (shield.js noteEndHold).
            _pageEndHold.value = ""
            return false
        }
        flushProgress()
        fallbackActive = true
        fallbackBackground = true
        fallbackStartedAt = android.os.SystemClock.elapsedRealtime()
        fallbackOfflineAtSwitch = false
        fallbackStartingUntil = fallbackStartedAt + FALLBACK_START_HOLD_MS
        fallbackQueue = queue
        fallbackListId = up?.listId.orEmpty()
        fallbackPlayed.clear()
        fallbackPlayed.add(from)
        // At most one switch per song, also for the offline stand-in.
        fallbackFromId = from
        notPlayingSince = 0L
        backgroundListed.clear()
        backgroundListed.addAll(items.map { it.videoId })
        backgroundPrepared = ""
        _offlinePauseAtEnd.value = false
        // YouTube Music's song screen was what the user left: it would show the song the page is
        // held at, so the downloads player covers it (as for the offline stand-in).
        val cover = FallbackRule.coversSongScreen(
            _playerExpanded.value, _currentTab.value == AppTab.MUSIC, _musicPageShown.value,
            MusicMinimize.isSongPage(_browserState.value.url)
        )
        if (cover && _currentTab.value == AppTab.MUSIC) _musicPageShown.value = false
        _playerExpanded.value = false
        _showActionsSheet.value = false
        _miniPlayerDismissedFor.value = ""
        endReturning()
        // The source first: the page is held (config.hold) before it lets go of the song's end.
        _playbackSource.value = PlaybackSource.OFFLINE
        _pageEndHold.value = ""
        _offlineExpanded.value = cover
        _videoState.value = WebVideoState()
        backgroundReturnGraceUntil = 0L
        emitOfflinePlay(OfflinePlayRequest(items, 0))
        _backgroundSongsDiagnostics.update { it.copy(switchAt = System.currentTimeMillis(), back = "") }
        android.util.Log.i("StreamShield", "Background saved songs: switched after $from, ${items.size} saved")
        loadBackgroundSkips(items)
        viewModelScope.launch {
            delay(FALLBACK_START_HOLD_MS)
            if (fallbackStartingUntil != 0L) {
                fallbackStartingUntil = 0L
                resyncService()
            }
        }
        return true
    }

    /** The app's player's reports while saved songs play in the background. */
    private fun trackBackgroundSongs(state: WebVideoState) {
        val id = state.videoId
        listenClock.note(id, state.isPlaying, System.currentTimeMillis())
        if (state.isPlaying && id.isNotBlank()) {
            fallbackStartingUntil = 0L
            if (fallbackPlayed.add(id)) _backgroundSongsDiagnostics.update { it.copy(played = it.played + 1) }
            if (id != lastMusicId) {
                // As YouTube Music's own songs: the cache keeps the last ones (Previous) and saves the next.
                if (lastMusicId.isNotBlank()) {
                    recentMusic.remove(lastMusicId)
                    recentMusic.addFirst(lastMusicId)
                    while (recentMusic.size > RECENT_MUSIC_MAX) recentMusic.removeLast()
                }
                lastMusicId = id
                refreshUpNext()
                topUpBackgroundList()
            }
        }
        // The list ran out (the next song is not saved), or the app is in front (paused at the song's end).
        if (state.ended && id.isNotBlank()) {
            val back = BackgroundSongsRule.backAtEnd(!hiddenNow() || _offlinePauseAtEnd.value, fallbackQueue.map { it.videoId }, id)
            returnFromBackground(id, back)
        }
    }

    /** Every second while saved songs play in the background. */
    private fun backgroundTick() {
        // In front: the song that plays finishes, then YouTube Music's page continues.
        val hidden = hiddenNow()
        val pauseAtEnd = !hidden
        if (_offlinePauseAtEnd.value != pauseAtEnd) _offlinePauseAtEnd.value = pauseAtEnd
        if (++fallbackTicks % 15 == 0) refreshUpNext()
        topUpBackgroundList()
        // The last listed song nears its end: the page wakes, so the way back starts on a running
        // page. Only while the app's player means to play (a seek's buffering counts).
        val state = _videoState.value
        val wake = BackgroundSongsRule.wakePage(
            hidden, state.videoId.isNotBlank() && state.videoId == backgroundListed.lastOrNull(), leftMsOf(state),
            playing = state.isPlaying || state.playRequested
        )
        if (_playerPageWake.value != wake) _playerPageWake.value = wake
    }

    /** Saved songs that follow the app's player's list in the queue go at its end. */
    private fun topUpBackgroundList() {
        if (!fallbackActive || !fallbackBackground) return
        val last = backgroundListed.lastOrNull() ?: return
        val more = backgroundItems(fallbackQueue.map { it.videoId }, last).filter { it.videoId !in backgroundListed }
        if (more.isEmpty()) return
        backgroundListed.addAll(more.map { it.videoId })
        _offlineAppendRequests.tryEmit(more)
        loadBackgroundSkips(more)
    }

    /** The up-next cache in step with the queue from the song the app's player plays. */
    private fun refreshBackgroundUpNext() {
        val state = _videoState.value
        // Just after the switch the app's player has not reported yet (the state is blank, under
        // a second): "not playing" then stopped the next song's half-saved file. Nothing is
        // decided until it reports; the next refresh (its first song, a queue report, the 15 s
        // tick) does it.
        if (state.videoId.isBlank()) return
        val current = state.videoId
        val queue = fallbackQueue
        val at = queue.indexOfFirst { it.videoId == current }
        if (at < 0) return
        // Meaning to play counts (a seek's moment of buffering, as for the playback service).
        val allowed = preferences.value.upNextCacheEnabled && network.online.value &&
            (state.isPlaying || state.playRequested)
        val download = allowed && UpNextRule.listenedEnough(listenClock.heardMs(current, System.currentTimeMillis()))
        val downloaded = offlineItems.value.filter { it.isDone }.mapTo(HashSet()) { it.videoId }
        upNext.update(
            current, queue.drop(at + 1), recentMusic.toList(), download, UpNextRule.ahead(network.kind.value),
            finishRunning = allowed
        ) { it in downloaded }
    }

    /**
     * Back to YouTube Music's page after [lastId] (the queue's next song, inside the loaded page
     * with the queue's list), for [back].
     */
    private fun returnFromBackground(lastId: String, back: BackgroundBack, failedAtMs: Long = 0L) {
        val queue = fallbackQueue
        val ids = queue.map { it.videoId }
        // A saved copy that did not play: the page plays that song itself (where it stopped).
        val failedAt = if (back == BackgroundBack.FAILED) ids.indexOf(lastId) else -1
        val next = if (failedAt >= 0) queue[failedAt] else queue.getOrNull(FallbackRule.resumeIndex(ids, fallbackPlayed + lastId))
        val startSec = if (failedAt >= 0 && failedAtMs >= 5_000L) (failedAtMs / 1000L).toInt() else 0
        val listId = fallbackListId
        val wasExpanded = _offlineExpanded.value
        endFallback()
        switchToWebPlayback()
        _backgroundSongsDiagnostics.update { it.copy(back = back.text) }
        android.util.Log.i("StreamShield", "Background saved songs: back to YouTube Music (${back.text})")
        // The queue ran out: never with BackgroundSongsRule.savedRun (the page keeps its last song).
        if (next == null) return
        var url = "$MUSIC_HOME_URL/watch?v=${next.videoId}"
        if (listId.isNotBlank()) url += "&list=" + Uri.encode(listId)
        if (startSec > 0) url += "&t=$startSec"
        val shown = WebVideoState(
            videoId = next.videoId, url = url, title = next.title, channel = next.artist,
            channelId = next.channelId, durationSec = next.durationSec, positionSec = startSec
        )
        // A page that rested for minutes, with the screen off, may take longer than 10 s to start
        // the song: the stand-in waits longer, and the notification stays "playing" meanwhile, past
        // that wait until the stand-in has started (RETURN_HOLD_MS): ending both at once sent
        // "paused" just before the stand-in's "playing", and Android refused the foreground then.
        backgroundReturnGraceUntil = android.os.SystemClock.elapsedRealtime() + BackgroundSongsRule.RETURN_START_MS
        continueOnPage(url, shown, wasExpanded, seekIfShown = startSec > 0, holdMs = BackgroundSongsRule.RETURN_HOLD_MS)
    }

    /**
     * The app's player could not play the saved copy of [videoId] (stopped at [positionMs]): while
     * saved songs play in the background, YouTube Music's page plays that song instead. False when
     * this mode is not on (the offline stand-in keeps its own handling).
     */
    fun onBackgroundSongFailed(videoId: String, positionMs: Long): Boolean {
        if (!fallbackActive || !fallbackBackground || _playbackSource.value != PlaybackSource.OFFLINE) return false
        returnFromBackground(videoId, BackgroundBack.FAILED, positionMs)
        return true
    }

    /** Taps on Play / Next while saved songs play in the background (see [returnToMusicOnTap]). */
    private fun backgroundTap(next: Boolean, currentId: String, ended: Boolean): Boolean {
        if (!next && !ended) return false
        val at = backgroundListed.indexOf(currentId)
        val hasNextSaved = at >= 0 && at < backgroundListed.lastIndex
        if (next && BackgroundSongsRule.nextStaysSaved(_appVisible.value, _isInPipMode.value, hasNextSaved)) return false
        val back = if (next) BackgroundBack.NEXT_TAPPED else BackgroundSongsRule.backAtEnd(!hiddenNow(), fallbackQueue.map { it.videoId }, currentId)
        returnFromBackground(currentId, back)
        return true
    }

    /**
     * SponsorBlock's non-music parts of [items], when that category is set to Skip (hashed
     * lookups). Asked while armed (before the switch) and for songs added later; with the page's
     * own category list, so SponsorBlockClient's answer (kept by video and categories) serves the
     * page too when it plays the song later.
     */
    private fun loadBackgroundSkips(items: List<OfflineItemEntity>) {
        val prefs = preferences.value
        if (!network.online.value || !prefs.sponsorSkipEnabled || prefs.sponsorModes[MUSIC_OFFTOPIC] != com.example.engine.SponsorMode.SKIP) return
        val known = _offlineSkips.value
        val ids = items.map { it.videoId }.distinct().filter { it !in known && it !in backgroundSkipsAsked }
        if (ids.isEmpty()) return
        backgroundSkipsAsked.addAll(ids)
        val categories = SponsorCategories.lookedUp(prefs.sponsorModes)
        viewModelScope.launch(Dispatchers.IO) {
            for (id in ids) {
                val lookup = try {
                    sponsorBlock.lookup(id, categories)
                } catch (_: Exception) {
                    null
                }
                val parts = lookup?.takeIf { !it.failed }?.segments
                    ?.filter { it.category == MUSIC_OFFTOPIC && it.action == "skip" && it.end - it.start >= 1.0 }
                withContext(Dispatchers.Main) {
                    if (parts == null) {
                        // No answer: asked again a minute later at the earliest (the arming runs every second).
                        viewModelScope.launch {
                            delay(60_000L)
                            backgroundSkipsAsked.remove(id)
                        }
                        return@withContext
                    }
                    backgroundSkipsAsked.remove(id)
                    // Kept while this mode is armed or plays.
                    if ((fallbackActive && fallbackBackground) || _pageEndHold.value.isNotEmpty()) {
                        _offlineSkips.update { it + (id to parts) }
                    }
                }
            }
        }
    }

    /** The app's player skipped a non-music part (Diagnostics). */
    fun onBackgroundSkip() {
        _backgroundSongsDiagnostics.update { it.copy(skipped = it.skipped + 1) }
    }

    private fun endReturning() {
        returningTo = ""
        returningUntil = 0L
    }

    private fun endFallback() {
        if (!fallbackActive) return
        fallbackActive = false
        fallbackBackground = false
        backgroundListed.clear()
        _offlineSkips.value = emptyMap()
        _playerPageWake.value = false
        fallbackStartingUntil = 0L
        _offlinePauseAtEnd.value = false
        upNext.frozen = false
        fallbackPlayed.clear()
        fallbackQueue = emptyList()
        fallbackListId = ""
        playbackInputsChanged()
    }

    // ---------------------------------------------------------------------------------------
    // Sleep protection (SleepRule): the sleep timer, and "Still watching?" after a long time
    // without a touch in the app
    // ---------------------------------------------------------------------------------------

    fun openSleepSheet() {
        _showSleepSheet.value = true
    }

    fun dismissSleepSheet() {
        _showSleepSheet.value = false
    }

    /** [minutes] > 0: pause after that long; [SLEEP_END_OF_VIDEO]: at the end of what plays; 0: off. */
    fun setSleepTimer(minutes: Int) {
        _showSleepSheet.value = false
        val playing = _videoState.value
        val timer = when {
            minutes == SLEEP_END_OF_VIDEO -> SleepTimer(endOfVideo = true, videoId = playing.videoId)
            minutes > 0 -> SleepTimer(endsAt = android.os.SystemClock.elapsedRealtime() + minutes * SleepRule.MINUTE_MS)
            else -> SleepTimer()
        }
        _sleepTimer.value = timer
        updateSleepLabel()
        showBanner(
            when {
                !timer.active -> "Sleep timer off"
                timer.endOfVideo -> "Sleep timer: pauses at the end of this ${if (playing.isMusic) "song" else "video"}"
                minutes >= 60 && minutes % 60 == 0 -> "Sleep timer: pauses in ${minutes / 60} h"
                else -> "Sleep timer: pauses in $minutes min"
            }
        )
    }

    private fun updateSleepLabel() {
        val t = _sleepTimer.value
        val label = when {
            t.endOfVideo -> "end"
            t.endsAt > 0L -> "${SleepRule.minutesLeft(android.os.SystemClock.elapsedRealtime(), t.endsAt)} min"
            else -> ""
        }
        if (_sleepLabel.value != label) _sleepLabel.value = label
    }

    private fun sleepTick() {
        val t = _sleepTimer.value
        if (t.endsAt > 0L && android.os.SystemClock.elapsedRealtime() >= t.endsAt) {
            pauseForSleep("Sleep timer: paused")
        } else if (t.endsAt > 0L) {
            updateSleepLabel()
        }
    }

    /** An end-of-video timer: with each state of the playing video or song. True if it paused now. */
    private fun sleepAtEnd(state: WebVideoState): Boolean {
        val t = _sleepTimer.value
        if (!t.endOfVideo || state.videoId.isBlank()) return false
        if (t.videoId.isBlank()) {
            // Set while nothing played: the first video or song that plays.
            _sleepTimer.value = t.copy(videoId = state.videoId)
        } else if (SleepRule.endReached(t.videoId, state.videoId, state.ended)) {
            pauseForSleep("Sleep timer: paused at the end")
            return true
        }
        return false
    }

    private fun pauseForSleep(message: String) {
        _sleepTimer.value = SleepTimer()
        _sleepLabel.value = ""
        PlaybackCommands.send(PlaybackCommand.PAUSE)
        showBannerFor(message, 4000L)
    }

    /** A touch or key in the app (MainActivity.onUserInteraction), or a media button. */
    fun noteUserActivity() {
        lastActivityAt = android.os.SystemClock.elapsedRealtime()
    }

    private fun stillWatchingTick() {
        val now = android.os.SystemClock.elapsedRealtime()
        val deadline = _stillWatching.value
        if (deadline > 0L) {
            if (now < deadline) return
            _stillWatching.value = 0L
            if (SleepRule.pauseUnanswered(now, deadline, stillAskedAt, lastActivityAt)) {
                lastActivityAt = now
                PlaybackCommands.send(PlaybackCommand.PAUSE)
                showBannerFor("Paused: nobody answered \"Still watching?\"", 5000L)
            }
            return
        }
        if (SleepRule.shouldAsk(now, lastActivityAt, preferences.value.stillWatchingMinutes, _videoState.value.isPlaying, asking = false)) {
            stillAskedAt = now
            _stillWatching.value = now + SleepRule.ANSWER_MS
        }
    }

    /** "Still watching?" answered: keep playing, or pause. */
    fun answerStillWatching(keepPlaying: Boolean) {
        _stillWatching.value = 0L
        lastActivityAt = android.os.SystemClock.elapsedRealtime()
        if (!keepPlaying) PlaybackCommands.send(PlaybackCommand.PAUSE)
    }

    /**
     * "Ask if I'm still watching" after [minutes] without a touch (0 = off; Settings' choice
     * sheet). The time counts from this choice, and a question already showing is closed.
     */
    fun setStillWatchingMinutes(minutes: Int) {
        // Chosen in a bottom sheet, whose touches do not reach MainActivity.onUserInteraction.
        noteUserActivity()
        // Someone just chose, so a pending question is answered; with Off it must not pause at all.
        _stillWatching.value = 0L
        viewModelScope.launch { prefsRepo.setStillWatching(minutes) }
    }

    // ---------------------------------------------------------------------------------------
    // Play queue (PlayQueueRule): "Play next" / "Add to queue" in a video's ⋮ menu. The queued
    // videos play after the current one, before YouTube's autoplay suggestion or a mix's next
    // video; the page holds its own autoplay back meanwhile (`appQueue` in shield.js).
    // ---------------------------------------------------------------------------------------

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { queueStore.load() }
            // Anything queued while the file was read stays first.
            val now = _playQueue.value
            _playQueue.value = (now + saved.filter { s -> now.none { it.videoId == s.videoId } }).take(PlayQueueRule.MAX_SIZE)
            queueLoaded = true
            if (queueDirty) scheduleQueueSave()
        }
    }

    fun playNext(target: DownloadTarget) = queueVideo(target, next = true)

    fun addToQueue(target: DownloadTarget) = queueVideo(target, next = false)

    private fun queueVideo(target: DownloadTarget, next: Boolean) {
        if (!PlayQueueRule.canQueue(target)) return
        // A For you pick remembers the list, page and place it was chosen from (its opening is
        // logged against them, see openFromQueue); not in the current list: it is not a pick now.
        val video = QueuedVideo.of(target).let { v ->
            if (v.fromSurface != RecLog.SURFACE_HOME && v.fromSurface != RecLog.SURFACE_HOME_CHIP) v.copy(fromSurface = "")
            else forYou.placeOf(v.videoId)?.let { (g, pg, p0) -> v.copy(fromGeneration = g, fromPage = pg, fromPlace = p0) }
                ?: v.copy(fromSurface = "")
        }
        val player = playerNow()
        if (PlayQueueRule.startsNow(player)) {
            // Nothing to wait behind (see PlayQueueRule): it plays now, in the mini-player.
            openFromQueue(video, expand = false)
            showBanner("Playing now")
            return
        }
        val change = if (next) PlayQueueRule.playNext(_playQueue.value, video) else PlayQueueRule.add(_playQueue.value, video)
        if (change.queue != _playQueue.value) setQueue(change.queue)
        // The video in the player has ended and nothing moves on from it: the queue goes on now.
        if (PlayQueueRule.movesOnNow(player)) {
            val first = _playQueue.value.firstOrNull()
            if (first != null) {
                openFromQueue(first, expand = false)
                if (first.videoId == video.videoId) {
                    showBanner("Playing now")
                    return
                }
            }
        }
        showBanner(
            when (change.result) {
                PlayQueueRule.Result.PLAYS_NEXT -> "Plays next"
                PlayQueueRule.Result.ADDED -> "Added to queue"
                PlayQueueRule.Result.ALREADY_QUEUED -> "Already in the queue"
                PlayQueueRule.Result.FULL -> "The queue is full (${PlayQueueRule.MAX_SIZE} videos)"
            }
        )
    }

    /** What the player page holds now, for the queue's rules. */
    private fun playerNow(): PlayerNow {
        val state = _videoState.value
        val page = _webPageUrl.value
        // A video being opened has no report yet: the page the player was asked for names it.
        val pageVideo = if (isYouTubeVideoPage(page)) extractYouTubeVideoId(page) else null
        val id = state.videoId.ifBlank { pageVideo.orEmpty() }
        return PlayerNow(
            videoId = id,
            webPlayback = _playbackSource.value == PlaybackSource.WEB,
            musicPage = state.isMusicPage || (state.videoId.isBlank() && page.startsWith(MUSIC_HOME_URL)),
            short = ShortsTab.shortId(state.url.ifBlank { page }) != null,
            closed = id.isNotBlank() && id == _miniPlayerDismissedFor.value,
            // Ended after playing (not an old video's end under a new address), and no other
            // video asked of the page since (the queue's own open, a tap: the address changes).
            ended = state.ended && queueEnds.endedNow(state.videoId) && (pageVideo == null || pageVideo == state.videoId)
        )
    }

    /**
     * Opens a queued [video] the way a tapped one opens (inside the loaded page, else a load),
     * where the player is: full size stays full size, minimized stays minimized ([expand] true
     * brings the player page up). It leaves the queue.
     *
     * A For you pick queued from its list ([QueuedVideo.fromSurface]) counts as opened from that
     * list when it plays this way, as a tap does (the owner's decision, 25 Dec 2026: queuing a
     * pick is choosing it; RecRanker's labels then judge how it was watched).
     */
    private fun openFromQueue(video: QueuedVideo, expand: Boolean) {
        if ((video.fromSurface == RecLog.SURFACE_HOME || video.fromSurface == RecLog.SURFACE_HOME_CHIP) && video.fromGeneration >= 0) {
            forYou.openedFromQueue(video.videoId, video.fromSurface, video.fromGeneration, video.fromPage, video.fromPlace)
        }
        val left = PlayQueueRule.remove(_playQueue.value, video.videoId)
        if (left.size != _playQueue.value.size) setQueue(left)
        _miniPlayerDismissedFor.value = ""
        val url = startOpening(
            watchUrl(video.videoId),
            expand = expand,
            known = (video.title to video.channelName).takeIf { video.title.isNotBlank() }
        )
        _queueOpenRequests.tryEmit(url)
    }

    /** Each report of the player page: a queued video that starts leaves the queue; true at the end of a video that played. */
    private fun queueOnState(state: WebVideoState): Boolean {
        if (state.isPlaying && !state.ended && state.videoId.isNotBlank() && state.videoId != queueLastStarted) {
            queueLastStarted = state.videoId
            val left = PlayQueueRule.started(_playQueue.value, state.videoId)
            if (left.size != _playQueue.value.size) setQueue(left)
        }
        return queueEnds.onState(
            state.videoId, state.isPlaying, state.ended, android.os.SystemClock.elapsedRealtime(),
            positionSec = state.positionSec, durationSec = state.durationSec
        )
    }

    /** The player's video ended ([sleeping]: the sleep timer paused it there): the first queued video opens. */
    private fun advanceQueueAtEnd(sleeping: Boolean) {
        val next = PlayQueueRule.next(_playQueue.value, playerNow(), sleepAtEnd = sleeping) ?: return
        openFromQueue(next, expand = false)
    }

    /**
     * "Next" from the notification, lock screen, headset, mini-player or PiP window: the first
     * queued video, if there is one and a YouTube video plays (BrowserController). False: the
     * page's own next, as without a queue.
     */
    fun playNextFromQueue(): Boolean {
        val next = PlayQueueRule.next(_playQueue.value, playerNow()) ?: return false
        openFromQueue(next, expand = false)
        return true
    }

    /**
     * Play (notification, lock screen, mini-player) while the player's video has ended and nothing
     * moved on from it (the sleep timer's pause at the end, Autoplay off): the first queued video
     * rather than the ended one again from 0:00. False: play as without a queue.
     */
    fun playQueuedAfterEnd(): Boolean {
        val player = playerNow()
        if (!PlayQueueRule.movesOnNow(player)) return false
        val next = PlayQueueRule.next(_playQueue.value, player) ?: return false
        openFromQueue(next, expand = false)
        return true
    }

    fun openQueueSheet() {
        _showQueueSheet.value = true
    }

    fun dismissQueueSheet() {
        _showQueueSheet.value = false
    }

    /** A video tapped in the queue sheet plays now (the rest of the queue follows it). */
    fun playFromQueueNow(videoId: String) {
        val video = _playQueue.value.firstOrNull { it.videoId == videoId } ?: return
        _showQueueSheet.value = false
        openFromQueue(video, expand = true)
    }

    fun removeFromQueue(videoId: String) {
        setQueue(PlayQueueRule.remove(_playQueue.value, videoId))
    }

    fun moveInQueue(from: Int, to: Int) {
        setQueue(PlayQueueRule.move(_playQueue.value, from, to))
    }

    fun clearQueue() {
        if (_playQueue.value.isEmpty()) return
        setQueue(emptyList())
        _showQueueSheet.value = false
        showBanner("Queue cleared")
    }

    private fun setQueue(queue: List<QueuedVideo>) {
        if (queue == _playQueue.value) return
        _playQueue.value = queue
        queueDirty = true
        scheduleQueueSave()
    }

    /** Saved a few seconds after the last change (a burst of edits is one write), and on leaving the app. */
    private fun scheduleQueueSave() {
        if (!queueLoaded) return   // written once the saved queue has been read and merged
        queueSaveJob?.cancel()
        queueSaveJob = viewModelScope.launch {
            delay(QUEUE_SAVE_DELAY_MS)
            saveQueueNow()
        }
    }

    private fun saveQueueNow(scope: kotlinx.coroutines.CoroutineScope = viewModelScope) {
        if (!queueLoaded || !queueDirty) return
        queueDirty = false
        queueSaveJob?.cancel()
        // The latest queue at write time, so writes that overlap end with the newest.
        scope.launch(Dispatchers.IO) { queueSaveMutex.withLock { queueStore.save(_playQueue.value) } }
    }

    fun toggleUpNextCache(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setUpNextCache(enabled) }
    }

    /** Settings → Music & downloads → "Play saved songs in the background" (BackgroundSongsRule). */
    fun toggleBackgroundSavedSongs(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setBackgroundSavedSongs(enabled) }
    }

    /** "Volume levelling" (saved songs and downloaded songs); the app's player applies it at once. */
    fun toggleVolumeLevelling(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setVolumeLevelling(enabled) }
    }

    /** The language Ask writes in (Settings → Ask → Language). */
    fun setAskLanguage(name: String) {
        viewModelScope.launch { prefsRepo.setAskLanguage(name) }
    }

    // -------------------------------------------------------------------------------------------
    // App updates (update/AppUpdater.kt): GitHub's newest build, downloaded here and installed by
    // Android's installer, which asks to confirm; the browser when the app cannot finish.
    // -------------------------------------------------------------------------------------------

    private val updater = com.example.update.AppUpdater(getApplication(), viewModelScope)
    val updateState: StateFlow<com.example.update.UpdateUiState> = updater.state

    init {
        // The channel (Settings → App → Test builds; off, releases, until switched): the setting
        // leads, also after a backup is restored, and a change looks at the new channel at once.
        // Read from DataStore itself, not `preferences` (its first value is the default, not
        // what is stored).
        viewModelScope.launch {
            prefsRepo.preferencesFlow.map { it.nightlyUpdates }.distinctUntilChanged().collect { updater.setChannel(it) }
        }
        // Once a day: first 10 s after start (not to slow the first video), then looked at hourly.
        viewModelScope.launch {
            delay(UPDATE_FIRST_CHECK_MS)
            while (true) {
                if (_appVisible.value) updater.checkIfDue(preferences.value.updateChecks)
                delay(UPDATE_LOOK_EVERY_MS)
            }
        }
    }

    /** The You tab's card or Settings: download the newer build and hand it to Android's installer. */
    fun startUpdate() = updater.update()

    /** "Download in browser instead": the in-app update could not finish, the browser downloads it. */
    fun updateInBrowser() = updater.useBrowser()

    /** "Later": the card goes until an even newer build comes. */
    fun updateLater() = updater.later()

    /** Settings → "Check now". */
    fun checkForUpdates() = updater.check()

    /** "Dismiss" on a release notice (the You tab's card, Settings → App): not shown again. */
    fun dismissReleaseNotice(id: String) = updater.dismissNotice(id)

    fun toggleUpdateChecks(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setUpdateChecks(enabled) }
    }

    /** Settings → App → Test builds (the updater follows the setting, see above). */
    fun toggleNightlyUpdates(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setNightlyUpdates(enabled) }
    }

    // -------------------------------------------------------------------------------------------
    // Library sync (sync/): history, subscriptions, likes and playlists across the person's
    // devices, encrypted, through a post box. When it syncs: SyncScheduleRule.
    // -------------------------------------------------------------------------------------------

    /** The post box "Start syncing" uses: the one set in Settings, else the build's own (read live). */
    private val syncServerUrl: StateFlow<String> = preferences
        .map { it.syncServerUrl.ifBlank { BuildConfig.SYNC_URL } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BuildConfig.SYNC_URL)

    /** "Paste a code" and "Copy code" (Settings → Sync): the clipboard, read only on a tap. */
    private val syncClipboard by lazy { SyncClipboard(getApplication<Application>()) }

    // "Continue on another device" (sync/ContinueRule.kt): a card at the top of Home's For you
    // and of the You tab for a video just stopped on another synced device. Declared before the
    // sync controller, whose callback asks for a look.
    private val _continueOffer = MutableStateFlow<ContinueOffer?>(null)
    /** The card's offer, or null (setting off, sync off, nothing to continue). */
    val continueOffer: StateFlow<ContinueOffer?> = _continueOffer.asStateFlow()
    /**
     * Why to look again (for test builds' log). One look at a time: a newer reason cancels the one
     * running, and with it the wait for the shown offer's window to end. No polling.
     */
    private val continueLooks = MutableSharedFlow<String>(replay = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    /** The card dismissed or opened last, before the stored setting has it. */
    @Volatile private var continueDismissedNow: String? = null
    /** When this device last wrote playback progress (ms since 1970; 0: not since the app started). */
    @Volatile private var localWatchAt = 0L

    private val sync = SyncController(
        engine = syncEngine,
        scope = viewModelScope,
        serverUrl = syncServerUrl,
        scheduleBackground = { on -> viewModelScope.launch(Dispatchers.IO) { SyncWorker.schedule(getApplication(), on) } },
        notify = { message -> showBanner(message) },
        // Emulators cannot scan: test builds (-PwebviewDebug=true) log each code shown, so a test
        // can hand it to another emulator (MainActivity's TEST_SCAN broadcast). Never otherwise:
        // an invitation holds the library's secret.
        codeShown = { code -> if (BuildConfig.WEBVIEW_DEBUG) Log.i("StreamShield", "Sync test code: $code") },
        historyCleared = { before -> viewModelScope.launch(Dispatchers.IO) { forgetHistoryBefore(before) } },
        // A phone that just joined had built Home and Quick picks from its own (often empty)
        // library: build them again from the one that arrived (found on the emulator: a new
        // phone showed "Nothing here yet" until pulled down).
        libraryArrived = {
            refreshHome()
            refreshMusicForYou(force = true)
        },
        // "This is my first device" without a post box: one in the person's own Cloudflare
        // account, made with the key they paste (no post box is built into the app).
        makePostBox = { key, progress -> postBoxSetup.run(key, progress) },
        saveServerUrl = { url -> setSyncServerUrl(url) },
        // A copied invitation leaves the clipboard with the code on screen (the clipboard on the
        // main thread; at once when already there, as when the app is left).
        codeHidden = { code -> viewModelScope.launch(Dispatchers.Main.immediate) { syncClipboard.release(code) } },
        // Another device's watching arrived: maybe a "Continue" card.
        watchesArrived = { lookForContinueOffer("synced") }
    )
    val syncState: StateFlow<SyncUiState> = sync.state

    init {
        viewModelScope.launch {
            continueLooks.collectLatest { reason -> updateContinueOffer(reason) }
        }
        // The stored settings read, the setting switched, sync started or stopped: look (again).
        viewModelScope.launch {
            combine(
                _preferencesLoaded,
                preferences.map { it.continueOffers }.distinctUntilChanged(),
                syncEngine.status.map { it.on }.distinctUntilChanged()
            ) { loaded, on, syncOn -> Triple(loaded, on, syncOn) }
                .distinctUntilChanged()
                .collect { (loaded, _, _) -> if (loaded) lookForContinueOffer("settings") }
        }
    }

    private fun lookForContinueOffer(reason: String) {
        continueLooks.tryEmit(reason)
    }

    /**
     * Looks whether to offer "Continue" ([SyncEngine.continueOffer]: one small query; none while
     * the setting or sync is off) and shows it; then waits once until its window ends.
     */
    private suspend fun updateContinueOffer(reason: String) {
        var why = reason
        while (true) {
            // Until the stored settings are read the default (on) may be wrong: the settings
            // collector looks once they are.
            if (!_preferencesLoaded.value) return
            // The stored values, not [preferences]: the loaded flag is set just before that
            // holds them, so a look started then could read the defaults (a card dismissed
            // before the process ended would come back). DataStore keeps them in memory: cheap.
            val p = prefsRepo.preferencesFlow.first()
            val result = if (!p.continueOffers) {
                ContinueRule.Result(null, "turned off")
            } else {
                val video = _videoState.value
                val playing = if (video.isPlaying && _playbackSource.value == PlaybackSource.WEB) video.videoId else ""
                try {
                    syncEngine.continueOffer(System.currentTimeMillis(), continueDismissedNow ?: p.continueDismissed, playing, localWatchAt)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ContinueRule.Result(null, "failed: ${e.javaClass.simpleName}")
                }
            }
            _continueOffer.value = result.offer
            // Test builds only, and never the title or the device's name.
            if (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG) {
                Log.i("StreamShield", "Continue offer: ${if (result.offer != null) "shown" else "none"} ($why: ${result.reason})")
            }
            val offer = result.offer ?: return
            delay((ContinueRule.expiresAt(offer) - System.currentTimeMillis()).coerceAtLeast(0L) + 1_000L)
            why = "window ended"
        }
    }

    /**
     * The card's "Continue": the video from where it was left there, also when this phone still
     * has it loaded (paused, minimized or its mini-player closed): the page jumps to that time
     * instead of playing on from its own. The card goes. (Never a Short: ContinueRule.)
     */
    fun openContinueOffer(offer: ContinueOffer) {
        forgetContinueOffer(offer)
        openInPlayer(watchUrl(offer.videoId, offer.positionSec), seekIfShown = true)
    }

    /** The card's ✕: it goes, and so do older watchings; a newer one is offered again. */
    fun dismissContinueOffer(offer: ContinueOffer) {
        forgetContinueOffer(offer)
        lookForContinueOffer("dismissed")
    }

    private fun forgetContinueOffer(offer: ContinueOffer) {
        continueDismissedNow = offer.key
        if (_continueOffer.value?.key == offer.key) _continueOffer.value = null
        viewModelScope.launch { prefsRepo.setContinueDismissed(offer.key) }
    }

    /** Settings → Sync → Continue from other devices. */
    fun toggleContinueOffers(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setContinueOffers(enabled) }
    }

    /**
     * Playback stopped (a pause written that another device could offer, the playback service
     * ending): one push of what waits while the app is hidden, so the other devices can offer to
     * continue from here (SyncScheduleRule.pushOnPlaybackStopped; right after a sync that is
     * running, if that one may have missed the stop).
     */
    private fun playbackStoppedForSync() {
        if (sync.onPlaybackStopped() && (BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG)) {
            Log.i("StreamShield", "Sync: pushed on playback stop")
        }
    }

    // -------------------------------------------------------------------------------------------
    // Local crash reports (diagnostics/CrashReports.kt): the You tab's card after a crash and
    // Diagnostics' lines. Kept on the phone, never sent anywhere.
    // -------------------------------------------------------------------------------------------

    private val _crashState = MutableStateFlow(com.example.diagnostics.CrashState())
    val crashState: StateFlow<com.example.diagnostics.CrashState> = _crashState.asStateFlow()

    init {
        // What a crash report needs from here, copied as plain strings whenever it changes: the
        // settings and update lines, and the post box address the report must leave out.
        // Strings, not lambdas reading this ViewModel: those kept a cleared ViewModel alive for
        // the rest of the process (a download worker, the playback service), and the copies
        // outlive it.
        viewModelScope.launch {
            combine(preferences, syncState) { p, s ->
                Triple(
                    com.example.diagnostics.AppReport.settingsLine(p, s.on),
                    com.example.diagnostics.AppReport.updatesLine(p),
                    s.serverUrl.ifBlank { p.syncServerUrl }
                )
            }.distinctUntilChanged().collect { (line, updates, postBox) ->
                com.example.diagnostics.AppReport.settingsSnapshot = line
                com.example.diagnostics.AppReport.updatesSnapshot = updates
                com.example.diagnostics.CrashReports.postBox = postBox.ifBlank { null }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Worked out once here, so Diagnostics' Copy and a crash need no package manager calls.
            runCatching { com.example.diagnostics.AppReport.info(getApplication()) }
            _crashState.value = runCatching { com.example.diagnostics.CrashReports.load(getApplication()) }
                .getOrDefault(com.example.diagnostics.CrashState())
        }
    }

    /** "Dismiss" on the crash card: it comes back only after another crash. */
    fun dismissCrashNotice() {
        val at = _crashState.value.notice?.at ?: return
        _crashState.update { it.copy(notice = null) }
        viewModelScope.launch(Dispatchers.IO) { com.example.diagnostics.CrashReports.dismiss(getApplication(), at) }
    }

    /** Made on first use: it reads the post box's modules from the app's assets. */
    private val postBoxSetup by lazy {
        CloudflareSetup(SyncEngine.defaultHttpClient, CloudflareSetup.assetModules(getApplication()))
    }

    fun startSync() = sync.start()
    /** "Paste the key": the Cloudflare key the person copied (never kept or logged). */
    fun setUpSyncPostBox(key: String) = sync.setUpPostBox(key)
    /** "Try again" with the key kept from a setup that stopped for something fixable. */
    fun retrySyncPostBoxSetup() = sync.retryPostBoxSetup()
    /** A code from the scanner ("Join", "Add a computer") or, in test builds, the TEST_SCAN broadcast. */
    fun onSyncCodeScanned(text: String) = sync.onScanned(text)
    fun onSyncScanFailed(message: String) = sync.onScanFailed(message)
    /**
     * "Paste a code" (next to Join's and Add a computer's scan, for a refused or broken camera):
     * the clipboard is read on this tap only; a code is taken off it and, once the person said yes
     * where it would send the library's key or join a library, handled as a scanned one.
     */
    fun pasteSyncCode() = sync.onPasted(syncClipboard.paste())
    /** The pasted code's question: yes (it is used) or no (forgotten). */
    fun confirmSyncPaste() = sync.confirmPaste()
    fun cancelSyncPaste() = sync.cancelPaste()
    /**
     * "Copy code" under the invitation: on the clipboard marked sensitive, only while the code is
     * shown; it comes off again when the code is hidden (codeHidden above). False if not copied.
     */
    fun copySyncInvite(): Boolean {
        val code = syncState.value.invite ?: return false
        return syncClipboard.copy(code)
    }
    /**
     * A window of the app (the activity's, the Add a device sheet's) gained or lost focus: Android
     * 10+ lets only the app in front see the clipboard, which a copied code's release needs to
     * know (SyncClipboard). Main thread.
     */
    fun onSyncWindowFocus(window: SyncClipboard.Window, hasFocus: Boolean) = syncClipboard.onWindowFocus(window, hasFocus)
    /** The activity paused (true) or resumed: leaving pauses before the onStop that hides the code. Main thread. */
    fun onSyncActivityPaused(paused: Boolean) = syncClipboard.onActivityPaused(paused)
    /** The activity's window gained or lost the focus: Android's update confirmation takes it (AppUpdater.onWindowFocus). Main thread. */
    fun onAppWindowFocus(hasFocus: Boolean) = updater.onWindowFocus(hasFocus)
    fun showSyncInvite() = sync.showInvite()
    fun hideSyncInvite() = sync.hideInvite()
    fun loadSyncDevices() = sync.loadDevices()
    fun syncNow() = sync.syncNow()
    /** Test builds only (MainActivity's TEST_SNAPSHOT broadcast). */
    fun syncSnapshotNow() = sync.snapshotNow()
    fun stopSync() = sync.stop()
    fun dismissSyncCheckCode() = sync.dismissCheckCode()

    fun setSyncServerUrl(url: String) {
        viewModelScope.launch { prefsRepo.setSyncServerUrl(url) }
    }

    // ---------------------------------------------------------------------------------------
    // YouTube's Like / Dislike buttons on a video page (kept in the app; no Google account)
    // ---------------------------------------------------------------------------------------

    /** "like", "dislike" or "" for [videoId] (called on the WebView's bridge thread). */
    fun pageLikeState(videoId: String): String = when (videoId) {
        in likedSnapshot -> "like"
        in dislikedSnapshot -> "dislike"
        else -> ""
    }

    /** What YouTube Music's page knew of a song whose thumb was tapped (its player response; blank when it had none). */
    data class TappedSong(val title: String = "", val channel: String = "", val channelId: String = "", val lengthSec: Int = 0)

    /**
     * A tap on YouTube's Like or Dislike button ([kind] "like" / "dislike") for [videoId]:
     * toggles it. Like = Library > Liked videos; dislike = left out of Home and a lower weight
     * for its channel there. One excludes the other. [song]: the page's details of a YouTube
     * Music song, used when its state report has not come yet.
     */
    fun onPageLikeTap(videoId: String, kind: String, song: TappedSong = TappedSong()) {
        if (videoId.isBlank() || (kind != "like" && kind != "dislike")) return
        val now = System.currentTimeMillis()
        if (now - lastLikeTap < 500) return
        lastLikeTap = now
        // The video's title and channel for the library: the player's video, or the Short on
        // screen in the Shorts tab.
        val player = _videoState.value.takeIf { it.videoId == videoId }
        val video = player ?: lastShort?.takeIf { it.videoId == videoId }
        // A Short liked or disliked in the Shorts tab opens there again from the library.
        val fromShortsTab = video != null && player == null
        if (fromShortsTab) rememberShort(videoId)
        // Kept on its row too (the Shorts tab forgets): For you counts a Short's like or dislike half.
        val isShort = fromShortsTab || (player?.let(::isPlayerShort) ?: isKnownShort(videoId))
        // A song on YouTube Music's page whose state report has not come yet (autoplay moved on a
        // moment ago): kept as a song, so it shows in the Music tab's Liked songs, with the
        // details the page sent. Without them, its first state report fills the row
        // (applyVideoState), also while history is paused (no progress write then).
        val songNotReported = video == null && !isShort && _videoState.value.isMusicPage
        if (songNotReported && song.title.isBlank()) blankLikedSong = videoId
        viewModelScope.launch(Dispatchers.IO) {
            if (video != null) {
                rememberCurrent(video, isShort)
            } else if (isShort) {
                library.markShort(videoId)
            } else if (songNotReported) {
                library.rememberVideo(videoId, song.title, song.channelId, song.channel, song.lengthSec, 0L, isMusic = true)
            }
            val liked = videoId in likedSnapshot
            val disliked = videoId in dislikedSnapshot
            if (kind == "like") {
                if (disliked) library.setFeedback(videoId, FeedbackType.DISLIKED, false)
                val nowLiked = library.toggleBuiltIn(BuiltInPlaylist.LIKED, videoId, liked)
                showBanner(if (nowLiked) "Liked" else "Removed from liked")
            } else {
                if (liked) library.toggleBuiltIn(BuiltInPlaylist.LIKED, videoId, true)
                library.setFeedback(videoId, FeedbackType.DISLIKED, !disliked)
                if (!disliked) {
                    forYou.remove(videoId)
                    musicForYou.remove(videoId)
                }
                showBanner(if (!disliked) "Disliked: fewer videos like this" else "Dislike removed")
            }
        }
    }

    fun toggleStar(channelId: String) {
        if (channelId.isBlank()) return
        val starred = channelId in preferences.value.starredChannels
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setStarred(channelId, !starred)
            // Starred again later, its alerts start silently again (UploadAlertRule).
            if (starred) library.forgetAlertBaseline(channelId)
            showBanner(
                when {
                    starred -> "Star removed"
                    preferences.value.uploadAlertsEnabled -> "Starred: more in For you, and new upload alerts"
                    else -> "Starred: more of this channel in For you"
                }
            )
        }
    }

    // ---- new upload alerts (data/UploadAlerts.kt) ----

    /** The app came to the front: whether Android lets its notifications show (they may have been turned off). */
    fun onNotificationsChecked(allowed: Boolean) {
        _notificationsAllowed.value = allowed
    }

    /**
     * "New upload alerts". On: called once notifications are allowed (MainActivity asks Android
     * first); makes the "New uploads" channel and runs the silent first check at once. Off: no
     * more checks. Either way the baselines are forgotten ([UploadAlertSwitch]), so alerts turned
     * on start silently, also over baselines a backup brought back.
     */
    fun toggleUploadAlerts(enabled: Boolean) {
        val app = getApplication<Application>()
        if (enabled) {
            _uploadAlertsBlockedDialog.value = false
            _notificationsAllowed.value = UploadNotifications.allowed(app)
        }
        viewModelScope.launch(Dispatchers.IO) {
            UploadAlertSwitch.set(library, prefsRepo, enabled)
            if (enabled) {
                UploadNotifications.ensureChannel(app)
                if (preferences.value.starredChannels.isNotEmpty()) UploadAlertWorker.runSoon(app)
            } else {
                UploadAlertWorker.schedule(app, false)
            }
        }
    }

    /** Alerts could not be turned on: Android's notification settings are the only way (dialog). */
    fun showUploadAlertsBlocked(show: Boolean) {
        _uploadAlertsBlockedDialog.value = show
    }

    /** Settings opened: what the last check did (Diagnostics). */
    fun loadUploadAlertStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            _uploadAlertStatus.value = UploadAlertStatus.read(getApplication())
            _feedFallbackStatus.value = FeedFallbackStore.Prefs(getApplication()).read()
        }
    }

    /** "Dismiss" on a gone channel's notice in the Subscriptions tab. */
    fun dismissGoneNotice(channelId: String) {
        viewModelScope.launch(Dispatchers.IO) { library.dismissGoneNotice(channelId) }
    }

    /** A pull-down in progress on a web page (from the page script). */
    fun onWebPull(source: PullSource, mode: String, distance: Float) {
        _webPull.value = WebPull(source, mode, distance)
    }

    /** The finger was lifted: refresh, minimize, or nothing (too short / cancelled). */
    fun onWebPullEnd(source: PullSource, mode: String, distance: Float, velocity: Float, cancelled: Boolean) {
        _webPull.value = null
        if (cancelled) return
        when (mode) {
            "refresh" -> if (distance * PULL_DRAG_RATE >= PULL_REFRESH_THRESHOLD_DP && _webRefreshing.value == null) {
                startWebRefresh(source)
            }
            "minimize" -> if (source == PullSource.PLAYER && _playerExpanded.value &&
                PullDownRule.minimizes(distance, velocity)
            ) {
                collapsePlayer()
            }
        }
    }

    private fun startWebRefresh(source: PullSource) {
        _webRefreshing.value = source
        refreshSawLoading = false
        _reloadRequests.tryEmit(source)
        refreshTimeoutJob?.cancel()
        refreshTimeoutJob = viewModelScope.launch {
            delay(WEB_REFRESH_MAX_MS)
            _webRefreshing.value = null
        }
    }

    /** The refreshing page started (true) and then finished (false) loading. */
    private fun onRefreshLoading(loading: Boolean) {
        if (loading) {
            refreshSawLoading = true
        } else if (refreshSawLoading) {
            refreshTimeoutJob?.cancel()
            _webRefreshing.value = null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Subscribe buttons on YouTube pages (local subscriptions)
    // ---------------------------------------------------------------------------------------

    /** Handles (/@name) looked up in the background this session. */
    private val handleLookups: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Called on a page's JavaScript bridge thread: is this channel subscribed in the app? */
    fun isChannelSubscribed(id: String, path: String): Boolean {
        val key = path.lowercase()
        val channelId = id.takeIf { CHANNEL_ID_PATTERN.matches(it) } ?: channelHandles[key]
        if (channelId == null) {
            // A handle the app has not seen: look it up once; the page's buttons update then.
            if (key.startsWith("/@") && subscribedSnapshot.isNotEmpty() && handleLookups.add(key)) {
                viewModelScope.launch(Dispatchers.IO) {
                    val resolved = try {
                        NewPipeSupport.resolveChannelId("https://www.youtube.com$path")
                    } catch (_: Exception) {
                        null
                    }
                    if (resolved != null) {
                        channelHandles[key] = resolved
                        saveChannelHandles()
                        if (resolved in subscribedSnapshot) _subscriptionsChanged.tryEmit(Unit)
                    }
                }
            }
            return false
        }
        return channelId in subscribedSnapshot
    }

    /** YouTube's Subscribe / Subscribed button was tapped on a page. */
    fun onPageSubscribeTap(channel: PageChannel) {
        viewModelScope.launch(Dispatchers.IO) {
            val key = channel.path.lowercase()
            var id = channel.id.takeIf { CHANNEL_ID_PATTERN.matches(it) } ?: channelHandles[key]
            if (id == null && channel.path.startsWith("/@")) {
                id = try {
                    NewPipeSupport.resolveChannelId("https://www.youtube.com" + channel.path)
                } catch (e: Exception) {
                    android.util.Log.w("StreamShield", "Channel lookup failed for ${channel.path}", e)
                    null
                }
            }
            if (id == null) {
                showBanner("Could not identify this channel. Try Save → Subscribe on one of its videos.")
                return@launch
            }
            if (channel.path.startsWith("/@") && channelHandles[key] != id) {
                channelHandles[key] = id
                saveChannelHandles()
            }
            val name = channel.name.trim()
            if (library.isSubscribed(id)) {
                val known = library.subscriptionName(id).orEmpty().ifBlank { name }
                _unsubscribeRequest.value = UnsubscribeRequest(id, known.ifBlank { "this channel" })
            } else if (library.subscribe(id, name)) {
                // The channel's feed also brings its proper name (the page may not have shown it).
                refresher.refreshOne(id, name, preferences.value.hideShorts)
                val known = library.subscriptionName(id).orEmpty().ifBlank { name }
                showBanner("Subscribed to ${known.ifBlank { "this channel" }}")
            }
        }
    }

    fun confirmPageUnsubscribe() {
        val request = _unsubscribeRequest.value ?: return
        _unsubscribeRequest.value = null
        setSubscribed(request.channelId, request.name, subscribe = false)
    }

    fun dismissPageUnsubscribe() {
        _unsubscribeRequest.value = null
        _subscriptionsChanged.tryEmit(Unit)
    }

    private fun channelHandlesFile() = File(getApplication<Application>().filesDir, "channel_handles.json")

    private fun loadChannelHandles() {
        try {
            val file = channelHandlesFile()
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            o.keys().forEach { k -> o.optString(k).takeIf { CHANNEL_ID_PATTERN.matches(it) }?.let { channelHandles[k] = it } }
        } catch (_: Exception) {
        }
    }

    private fun saveChannelHandles() {
        try {
            val o = JSONObject()
            channelHandles.forEach { (k, v) -> o.put(k, v) }
            channelHandlesFile().writeText(o.toString())
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------------------------------
    // Library actions for the current video
    // ---------------------------------------------------------------------------------------

    fun toggleSubscribeCurrent() {
        val a = currentVideoActions.value
        if (a.channelId.isBlank()) {
            showBanner("Channel not known yet, try again in a moment")
            return
        }
        setSubscribed(a.channelId, a.channelName, !a.subscribed)
    }

    fun setSubscribed(channelId: String, name: String, subscribe: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (subscribe) {
                if (library.subscribe(channelId, name)) {
                    showBanner("Subscribed to ${name.ifBlank { "channel" }}")
                    refresher.refreshOne(channelId, name, preferences.value.hideShorts)
                }
            } else {
                library.unsubscribe(channelId)
                showBanner("Unsubscribed")
            }
        }
    }

    /**
     * Like / unlike what plays. Decided by the Liked list itself, read now: [currentVideoActions]
     * keeps the last video's like for a moment after the player moves on (its playlist query
     * answers later), and a tap then went the wrong way.
     */
    fun toggleLikeCurrent() {
        val id = _videoState.value.videoId
        toggleBuiltIn(BuiltInPlaylist.LIKED, id.isNotBlank() && id in likedSnapshot, "Liked", "Removed from liked")
    }

    fun toggleWatchLaterCurrent() =
        toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, currentVideoActions.value.inWatchLater, "Saved to Watch later", "Removed from Watch later")

    private fun toggleBuiltIn(builtIn: BuiltInPlaylist, currentlyIn: Boolean, added: String, removed: String) {
        val video = _videoState.value
        if (video.videoId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            rememberCurrent(video)
            val nowIn = library.toggleBuiltIn(builtIn, video.videoId, currentlyIn)
            showBanner(if (nowIn) added else removed)
        }
    }

    /**
     * The playlists the player's Save sheet saves to: YouTube's for a YouTube video page,
     * YouTube Music's for a song on YouTube Music's page (PlaylistKindRule: the surface decides).
     */
    val currentSaveKind: PlaylistKind get() = if (_videoState.value.isMusicPage) PlaylistKind.MUSIC else PlaylistKind.VIDEO

    fun toggleCurrentInPlaylist(playlistId: Long) {
        val video = _videoState.value
        if (video.videoId.isBlank()) return
        val inList = playlistId in currentVideoActions.value.playlistIds
        val kind = currentSaveKind
        viewModelScope.launch(Dispatchers.IO) {
            rememberCurrent(video)
            if (inList) library.removeFromPlaylist(playlistId, video.videoId)
            else if (!library.addToPlaylist(playlistId, video.videoId, kind)) showBanner(otherKindMessage(kind))
        }
    }

    fun createPlaylistWithCurrent(name: String) {
        val video = _videoState.value
        if (name.isBlank()) return
        val kind = currentSaveKind
        viewModelScope.launch(Dispatchers.IO) {
            val id = library.createPlaylist(name, kind)
            if (video.videoId.isNotBlank()) {
                rememberCurrent(video)
                library.addToPlaylist(id, video.videoId, kind)
            }
            showBanner("Saved to $name")
        }
    }

    private fun otherKindMessage(kind: PlaylistKind): String =
        if (kind == PlaylistKind.MUSIC) "That is a YouTube playlist: songs from YouTube Music go into YouTube Music playlists"
        else "That is a YouTube Music playlist: videos go into YouTube playlists"

    fun toggleNotInterestedCurrent() {
        val a = currentVideoActions.value
        if (a.videoId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            library.setFeedback(a.videoId, FeedbackType.NOT_INTERESTED, !a.notInterested)
            showBanner(if (a.notInterested) "Feedback removed" else "Got it: fewer videos like this")
        }
    }

    // ---- a video in a list (the ⋮ sheet) ----

    /** The playlists [videoId] is in. */
    fun playlistsContaining(videoId: String): Flow<List<Long>> = library.playlistsContaining(videoId)

    fun toggleWatchLater(video: DownloadTarget, currentlyIn: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            rememberTarget(video)
            val nowIn = library.toggleBuiltIn(BuiltInPlaylist.WATCH_LATER, video.videoId, currentlyIn)
            showBanner(if (nowIn) "Saved to Watch later" else "Removed from Watch later")
        }
    }

    /**
     * "Add to liked songs" / "Remove from liked songs" in the Music tab's song menus: the Liked
     * list (Library > Liked videos, the Music tab's Liked songs), as the song screen's thumb. A like
     * takes back a dislike, as there.
     */
    fun toggleLikedSong(song: DownloadTarget) {
        if (song.videoId.isBlank()) return
        val liked = song.videoId in likedSnapshot
        viewModelScope.launch(Dispatchers.IO) {
            rememberTarget(song)
            if (!liked && song.videoId in dislikedSnapshot) library.setFeedback(song.videoId, FeedbackType.DISLIKED, false)
            val nowLiked = library.toggleBuiltIn(BuiltInPlaylist.LIKED, song.videoId, liked)
            showBanner(if (nowLiked) "Added to liked songs" else "Removed from liked songs")
        }
    }

    /**
     * A Save sheet's checkbox: [video] into or out of a playlist. [kind]: the sheet's (the surface
     * it was opened from); a playlist of the other kind takes nothing (PlaylistKindRule).
     */
    fun toggleInPlaylist(video: DownloadTarget, playlistId: Long, currentlyIn: Boolean, kind: PlaylistKind = PlaylistKind.VIDEO) {
        viewModelScope.launch(Dispatchers.IO) {
            rememberTarget(video)
            if (currentlyIn) library.removeFromPlaylist(playlistId, video.videoId)
            else if (library.addToPlaylist(playlistId, video.videoId, kind)) {
                if (kind == PlaylistKind.MUSIC) showBanner("Saved to " + (library.playlistName(playlistId) ?: "playlist"))
            } else showBanner(otherKindMessage(kind))
        }
    }

    /** "New playlist" in a Save sheet: a playlist of the sheet's [kind], with [video] in it. */
    fun createPlaylistWith(video: DownloadTarget, name: String, kind: PlaylistKind = PlaylistKind.VIDEO) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = library.createPlaylist(name, kind)
            rememberTarget(video)
            library.addToPlaylist(id, video.videoId, kind)
            showBanner("Saved to $name")
        }
    }

    private suspend fun rememberTarget(video: DownloadTarget) {
        library.rememberVideo(
            video.videoId, video.title, video.channelId, video.channelName, video.durationSec, 0L, video.isMusic,
            isShort = video.isShort || isKnownShort(video.videoId)
        )
    }

    /** Keeps [video]'s details in the library ([isShort]: a Short, e.g. the Shorts tab's; else [isPlayerShort]). */
    private suspend fun rememberCurrent(video: WebVideoState, isShort: Boolean = isPlayerShort(video)) {
        library.rememberVideo(
            video.videoId, video.title, video.channelId, video.channel, video.bestDurationSec, video.viewCount, video.isMusic,
            isShort = isShort,
            live = video.isLive,
            fromDownload = video.isOffline
        )
    }

    // ---------------------------------------------------------------------------------------
    // Playlists (Library tab)
    // ---------------------------------------------------------------------------------------

    /** The You tab's "New playlist": a YouTube playlist. */
    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) { library.createPlaylist(name, PlaylistKind.VIDEO) }
    }

    fun renamePlaylist(id: Long, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) { library.renamePlaylist(id, name) }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { library.deletePlaylist(id) }
        _libraryRoute.value = LibraryRoute.Root
        if (_musicList.value == MusicListRoute.Playlist(id)) _musicList.value = null
    }

    fun removeFromPlaylist(playlistId: Long, videoId: String) {
        viewModelScope.launch(Dispatchers.IO) { library.removeFromPlaylist(playlistId, videoId) }
    }

    fun movePlaylistItem(items: List<PlaylistVideo>, index: Int, delta: Int) {
        viewModelScope.launch(Dispatchers.IO) { library.moveInPlaylist(items, index, delta) }
    }

    // ---------------------------------------------------------------------------------------
    // Music playlists (the Music tab): YouTube Music playlists of the app's own, played in
    // YouTube Music's queue (MusicListPlayer). Never YouTube's: PlaylistKindRule.
    // ---------------------------------------------------------------------------------------

    /** The Music tab's "+" on Your playlists: a YouTube Music playlist (empty). */
    fun createMusicPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            library.createPlaylist(name, PlaylistKind.MUSIC)
            showBanner("Playlist made: ${name.trim()}")
        }
    }

    fun openMusicPlaylist(id: Long) {
        _musicList.value = MusicListRoute.Playlist(id)
    }

    fun openLikedSongs() {
        _musicList.value = MusicListRoute.LikedSongs
    }

    fun closeMusicList() {
        _musicList.value = null
    }

    /**
     * A song's "Save to playlist": in YouTube Music's own ⋮ (the page, BrowserController) or in a
     * song's ⋮ in the Music tab (Quick picks, Liked songs, a playlist). Opens the app's sheet.
     */
    fun onMusicSave(song: DownloadTarget) {
        if (song.videoId.isBlank()) return
        _musicSaveTarget.value = song.copy(isMusic = true)
    }

    fun closeMusicSave() {
        _musicSaveTarget.value = null
    }

    /** Play (from the first song) or a song tapped ([start]) in a music playlist or Liked songs. */
    fun playMusicList(songs: List<PlaylistVideo>, title: String, start: Int = 0) =
        musicListPlayer.play(songs.map { it.videoId }, title, start)

    fun shuffleMusicList(songs: List<PlaylistVideo>, title: String) = musicListPlayer.shuffle(songs.map { it.videoId }, title)

    /** "Play next" of songs (a song's ⋮, a playlist's ⋮): after the song playing in YouTube Music, else they play. */
    fun musicPlayNext(ids: List<String>, title: String = "") = musicListPlayer.playNext(ids, title)

    /** "Add to queue" of songs: at the end of YouTube Music's queue, else they play. */
    fun musicAddToQueue(ids: List<String>, title: String = "") = musicListPlayer.addToQueue(ids, title)

    /** "Start radio" in a playlist's ⋮: YouTube Music's radio of the list. */
    fun musicListRadio(songs: List<PlaylistVideo>, title: String) = musicListPlayer.radio(songs.map { it.videoId }, title)

    /** The page had no YouTube Music to take songs into its queue: they play instead. */
    fun onMusicQueueRefused(request: MusicQueueAdd) = musicListPlayer.onRefused(request)

    /** The page took songs into YouTube Music's queue (the banner says so only now). */
    fun onMusicQueueAccepted(request: MusicQueueAdd) = musicListPlayer.onAccepted(request)

    /** YouTube Music did not take songs the page put into its queue (main thread; [rest]: the rest of a long playlist). */
    fun onMusicQueueFailed(rest: Boolean) = musicListPlayer.onFailed(rest)

    /** A playlist's Download: every song, audio only, as the Music tab's Download (no quality to choose for songs). */
    fun downloadSongs(songs: List<PlaylistVideo>) {
        if (songs.isEmpty()) return
        songs.forEach { s ->
            enqueueDownload(musicTabDownloadTarget(s), height = 0, quiet = true)
        }
        showBanner(if (songs.size == 1) "Downloading audio… (You → Downloads)" else "Downloading ${songs.size} songs… (You → Downloads)")
    }

    /** An Edit screen's drag: the song at [from] moves to [to]. */
    fun moveMusicPlaylistItem(items: List<PlaylistVideo>, from: Int, to: Int) {
        viewModelScope.launch(Dispatchers.IO) { library.moveInPlaylistTo(items, from, to) }
    }

    /** "Remove from liked songs" in the Liked songs screen (removing there is unliking). */
    fun unlikeSong(song: PlaylistVideo) {
        viewModelScope.launch(Dispatchers.IO) {
            library.toggleBuiltIn(BuiltInPlaylist.LIKED, song.videoId, currentlyIn = true)
            showBanner("Removed from liked songs")
        }
    }

    /** A YouTube Music song is in the player now (not closed, not ended): Play next / Add to queue go into its queue. */
    private fun ytmSongInPlayer(): Boolean {
        val v = _videoState.value
        return _playbackSource.value == PlaybackSource.WEB && v.isMusicPage && v.videoId.isNotBlank() && !v.ended &&
            v.videoId != _miniPlayerDismissedFor.value
    }

    /** Opens a YouTube Music address for the app's music lists; [then]: songs for its queue once it plays. */
    private fun openMusicList(url: String, then: MusicQueueAdd?) {
        _showSettings.value = false
        _miniPlayerDismissedFor.value = ""
        showMusicLink(url)
        _openUrlRequests.tryEmit(PlayerOpen(url, then = then))
    }

    // ---------------------------------------------------------------------------------------
    // Subscriptions
    // ---------------------------------------------------------------------------------------

    /**
     * [manual]: the pull-down or the refresh button (while YouTube's feeds are down, channel pages
     * may be read each time); false for the app's own refreshes (at most every 3 hours; FeedFallbackRule).
     */
    fun refreshFeeds(manual: Boolean = true) {
        if (_feedRefresh.value.running) return
        viewModelScope.launch(Dispatchers.IO) { refreshFeedsNow(manual) }
    }

    private suspend fun refreshFeedsNow(manual: Boolean) {
        if (_feedRefresh.value.running) return
        _feedRefresh.value = FeedRefreshState(running = true)
        val result = try {
            // The settings now (Shorts shown: their pages too; starred channels first).
            val prefs = preferences.value
            refresher.refreshAll(manual, prefs.hideShorts, prefs.starredChannels)
        } catch (e: Exception) {
            null
        }
        // On screen now: alerts will not announce these uploads later. Only while the list shows
        // (a refresh at start, with another tab in front, must not silence the next alert).
        if (result != null && subscriptionFeedShown.value) advanceAlertBaselinesIfOn()
        _feedRefresh.value = FeedRefreshState(
            running = false,
            lastMessage = if (result == null) "Refresh failed" else FeedRefreshText.message(result)
        )
    }

    /** The subscriptions' uploads are on screen: each starred channel's alert baseline moves up to its newest stored upload. */
    private suspend fun advanceAlertBaselinesIfOn() {
        if (preferences.value.uploadAlertsEnabled) runCatching { library.advanceAlertBaselines() }
    }

    fun unsubscribe(channelId: String) = setSubscribed(channelId, "", subscribe = false)

    // ---------------------------------------------------------------------------------------
    // Downloads
    // ---------------------------------------------------------------------------------------

    /**
     * Download button anywhere: opens the quality sheet (songs pre-select audio only). Every
     * download asks; no quality is remembered (the owner's choice, 24 Dec 2026).
     */
    fun requestDownload(target: DownloadTarget) {
        if (target.videoId.isBlank()) return
        _downloadSheet.value = DownloadSheetState(target)
        viewModelScope.launch(Dispatchers.IO) {
            val next = try {
                val (options, meta) = DownloadCatalog.qualityOptions(target.videoId)
                val known = target.copy(
                    title = target.title.ifBlank { meta.title },
                    channelName = target.channelName.ifBlank { meta.channelName },
                    durationSec = if (target.durationSec > 0) target.durationSec else meta.durationSec
                )
                if (options.isEmpty()) {
                    DownloadSheetState(known, loading = false, error = "This video has no downloadable formats.")
                } else {
                    DownloadSheetState(known, loading = false, options = options)
                }
            } catch (e: Exception) {
                DownloadSheetState(target, loading = false, error = "Could not load download options. " + DownloadErrors.describe(e))
            }
            if (_downloadSheet.value?.target?.videoId == target.videoId) _downloadSheet.value = next
        }
    }

    /** Download button in the player: the video or song that is open ([downloadTargetOf]). */
    fun downloadCurrent() {
        val v = _videoState.value
        if (v.videoId.isBlank()) return
        requestDownload(downloadTargetOf(v))
    }

    fun confirmDownload(option: QualityOption) {
        val sheet = _downloadSheet.value ?: return
        _downloadSheet.value = null
        enqueueDownload(sheet.target, option.height, quiet = false, audio = option.audio ?: AudioChoice.preferred())
    }

    fun dismissDownloadSheet() {
        _downloadSheet.value = null
    }

    /**
     * Saves the download row and starts its worker. [OfflineItemEntity.fromMusicTab] only ever
     * goes from 0 to 1 for a row: a finished download asked for again in the Music tab takes
     * YouTube Music's title and artist (the file is the one a new download would make), and a
     * Music tab download that did not finish asked for again in the normal player keeps the names
     * it had ([com.example.download.OfflineDownloader.keptNames]).
     */
    private fun enqueueDownload(target: DownloadTarget, height: Int) = enqueueDownload(target, height, quiet = false)

    /**
     * [quiet]: no banner (a playlist's Download shows one for all its songs). [audio]: the audio a
     * song is saved in (the sheet's choice; a playlist's "Download as audio" takes the default,
     * Opus from Android 10), kept in the row's targetHeight ([AudioChoice.stored]).
     */
    private fun enqueueDownload(target: DownloadTarget, height: Int, quiet: Boolean, audio: AudioChoice = AudioChoice.preferred()) {
        val audioOnly = height == 0
        val id = OfflineItemEntity.idFor(target.videoId, audioOnly)
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val existing = offlineDao.getItem(id)
            if (existing != null && !existing.isSmart && existing.isDone && OfflineStorage.exists(app, existing.location)) {
                if (target.fromMusicTab && !existing.fromMusicTab) {
                    offlineDao.markFromMusicTab(
                        id, target.title.ifBlank { existing.title }, target.channelName.ifBlank { existing.channelName }
                    )
                }
                if (!quiet) showBanner("Already downloaded")
                return@launch
            }
            // A smart download of the same song becomes a regular download (saved to Music).
            if (existing != null && existing.isSmart) OfflineDownloader.deleteFiles(app, existing)
            // Only a download made by hand: a smart row's mark is test build 51's, not the Music tab's.
            val stillSong = existing?.takeIf { !it.isSmart && it.fromMusicTab && !target.fromMusicTab }
            offlineDao.upsertItem(
                OfflineItemEntity(
                    id = id,
                    videoId = target.videoId,
                    title = stillSong?.title.orEmpty().ifBlank { target.title },
                    channelId = target.channelId,
                    channelName = stillSong?.channelName.orEmpty().ifBlank { target.channelName },
                    durationSec = target.durationSec,
                    isMusic = target.isMusic,
                    audioOnly = audioOnly,
                    targetHeight = if (audioOnly) audio.stored else height,
                    qualityLabel = "",
                    origin = OfflineOrigin.MANUAL.name,
                    status = OfflineStatus.QUEUED.name,
                    totalBytes = 0L,
                    downloadedBytes = 0L,
                    location = "",
                    mimeType = "",
                    error = "",
                    createdAt = System.currentTimeMillis(),
                    completedAt = 0L,
                    smartSection = "",
                    smartRank = 0,
                    fromMusicTab = target.fromMusicTab || stillSong != null
                )
            )
            DownloadWorker.enqueue(app, id, restart = existing != null && existing.status == OfflineStatus.FAILED.name)
            if (!quiet) showBanner(if (audioOnly) "Downloading audio… (You → Downloads)" else "Downloading ${height}p… (You → Downloads)")
        }
    }

    fun retryDownload(item: OfflineItemEntity) {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            offlineDao.updateStatus(item.id, OfflineStatus.QUEUED.name, "")
            if (item.isSmart) SmartDownloads.refreshNow(app) else DownloadWorker.enqueue(app, item.id, restart = true)
        }
    }

    /** Deletes a download. A removed smart download is not downloaded again for 60 days. */
    fun deleteDownload(item: OfflineItemEntity) {
        val app = getApplication<Application>()
        // The download playing in the app's player: stop it and close its mini-player, as its X
        // does (it went on playing from the deleted file).
        if (DownloadPlayback.isPlayingItem(_playbackSource.value, _videoState.value, item.id)) {
            PlaybackCommands.send(PlaybackCommand.PAUSE)
            _offlineExpanded.value = false
            dismissMiniPlayer()
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (!item.isSmart) DownloadWorker.cancel(app, item.id)
            OfflineDownloader.deleteFiles(app, item)
            offlineDao.deleteItem(item.id)
            downloadLoudness.forget(item.id)
            if (offlineDao.allItems().none { it.videoId == item.videoId }) {
                OfflineStorage.deleteThumbnail(app, item.videoId)
                // Lyrics kept with the download go with it.
                com.example.lyrics.LyricsService.get(app).dropDownload(item.videoId)
            }
            if (item.isSmart) offlineDao.insertRemoved(SmartRemovedEntity(item.videoId, System.currentTimeMillis()))
            showBanner("Download deleted")
        }
    }

    /** Writes where the current video was left (before another player takes over). */
    private fun flushProgress() {
        val current = _videoState.value
        if (!preferences.value.historyPaused && progressVideoId.isNotBlank() && current.videoId == progressVideoId) {
            writeProgress(current, newSession = false)
        }
        progressVideoId = ""
    }

    /**
     * Plays a downloaded item, with the other finished items of the same list as the queue.
     * [all]: the downloads (the list on screen, or read from the database at a cold start).
     */
    fun playDownload(item: OfflineItemEntity, all: List<OfflineItemEntity> = offlineItems.value) {
        if (!item.isDone) return
        endFallback()
        flushProgress()
        val list = all.filter { it.isDone && it.isSmart == item.isSmart }.ifEmpty { listOf(item) }
        val index = list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        _showSettings.value = false
        _playerExpanded.value = false
        _miniPlayerDismissedFor.value = ""
        _playbackSource.value = PlaybackSource.OFFLINE
        _offlineExpanded.value = true
        _videoState.value = WebVideoState()
        _offlinePlayRequests.tryEmit(OfflinePlayRequest(list, index))
    }

    fun onOfflineState(state: WebVideoState) {
        if (_playbackSource.value == PlaybackSource.OFFLINE) applyVideoState(state)
    }

    /**
     * The offline player was paused because another player took Android's audio focus. While it
     * stands in for YouTube Music this is noted in Settings → Diagnostics (on a phone the page
     * once took the sound back and both stayed silent; the page is now held silent).
     */
    fun onOfflineSoundTaken() {
        if (!fallbackActive) return
        // Saved songs playing in the background, not standing in for a lost connection: their own line.
        if (fallbackBackground) {
            _backgroundSongsDiagnostics.update { it.copy(soundTakenAt = System.currentTimeMillis()) }
            return
        }
        val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        _fallbackDiagnostics.update { it.copy(stopped = "at $at: another player took the sound") }
    }

    fun expandOffline() {
        if (_playbackSource.value == PlaybackSource.OFFLINE) _offlineExpanded.value = true
    }

    fun collapseOffline() {
        _offlineExpanded.value = false
    }

    /** Opening anything on YouTube hands the media controls back to the web player. */
    private fun switchToWebPlayback() {
        endFallback()
        if (_playbackSource.value != PlaybackSource.OFFLINE) return
        flushProgress()
        _playbackSource.value = PlaybackSource.WEB
        _offlineExpanded.value = false
        _videoState.value = WebVideoState()
    }

    fun setSmartSize(mb: Int) {
        viewModelScope.launch {
            prefsRepo.setSmartSize(mb)
            SmartDownloads.onSizeChanged(getApplication(), mb)
            showBanner(if (mb <= 0) "Smart downloads off" else "Smart downloads: next refresh on Wi-Fi while charging")
        }
    }

    fun refreshSmartNow() {
        SmartDownloads.refreshNow(getApplication())
        showBanner("Refreshing smart downloads (on Wi-Fi)")
    }

    // ---------------------------------------------------------------------------------------
    // Backup & restore (no account: a JSON file the user keeps, plus optional daily auto-backup)
    // ---------------------------------------------------------------------------------------

    fun exportBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = try {
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { backup.export(it) }
            } catch (_: Exception) {
                null
            }
            // Longer than the usual banner: it comes back from the system's file picker, and the
            // result (what was written) is worth reading.
            showBannerFor(if (saved != null) ImportTexts.backupSaved(saved) else "Could not save the backup", RESULT_BANNER_MS)
        }
    }

    fun prepareImport(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val text = readText(uri)
            if (text == null) {
                showBanner("Could not read that file")
                return@launch
            }
            try {
                _pendingImport.value = PendingImport(text, backup.summarize(text))
            } catch (e: IllegalArgumentException) {
                showBanner(e.message ?: "Not a backup file")
            }
        }
    }

    fun confirmImport(mode: ImportMode) {
        val pending = _pendingImport.value ?: return
        _pendingImport.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                backup.import(pending.text, mode)
                showBannerFor(ImportTexts.backupImported(pending.summary, merged = mode == ImportMode.MERGE), RESULT_BANNER_MS)
                refreshFeeds(manual = false)
            } catch (e: Exception) {
                showBannerFor("Import failed: ${e.message ?: "unknown error"}", RESULT_BANNER_MS)
            }
        }
    }

    fun cancelImport() {
        _pendingImport.value = null
    }

    /** Folder picked for automatic backups: keep access across restarts and back up right away. */
    fun setAutoBackupFolder(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            prefsRepo.setAutoBackup(true, uri.toString())
            AutoBackupWorker.schedule(getApplication(), true)
            backupNow()
        }
    }

    fun toggleAutoBackup(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            prefsRepo.setAutoBackup(enabled, null)
            AutoBackupWorker.schedule(getApplication(), enabled && preferences.value.autoBackupFolder.isNotBlank())
        }
    }

    fun backupNow() {
        viewModelScope.launch(Dispatchers.IO) {
            val folder = prefsRepo.preferencesFlow.first().autoBackupFolder
            if (folder.isBlank()) {
                showBanner("Choose a backup folder first")
                return@launch
            }
            val ok = BackupFolder.writeAutoBackup(getApplication(), folder, { backup.export(it) })
            if (ok) prefsRepo.setLastAutoBackup(System.currentTimeMillis())
            showBanner(if (ok) "Backed up to ${BackupFolder.displayName(folder)}" else "Backup failed (folder no longer accessible?)")
        }
    }

    // ---- Imports from other apps (Settings → Backup & restore → Import) --------------------

    /**
     * Files picked to import: read them (by content: Takeout, NewPipe, Tubular, PipePipe,
     * LibreTube, FreeTube) and show what they hold before anything is written ([importPreview]).
     * A StreamShield backup goes to the backup's own import (Merge / Replace).
     */
    fun readImport(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (_importProgress.value != null) {
            showBanner("An import is already running")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _importReading.value = true
            // A large Takeout takes a few seconds; the Subscriptions tab has no other sign of it.
            showBannerFor(readingBanner, 60_000L)
            try {
                val collector = ImportCollector()
                ImportFiles.collect(getApplication(), uris, collector)
                // Playlists settled as the import will write them (Takeout's Watch later and Liked).
                collector.finish()
                val summary = collector.summary()
                when {
                    summary.ownBackup && summary.isEmpty -> {
                        if (uris.size == 1) prepareImport(uris[0]) else showBanner(ImportTexts.BACKUP_ON_ITS_OWN)
                    }
                    summary.isEmpty -> showBanner(
                        if ((summary.skipped[SkipReason.UNREADABLE] ?: 0) > 0) "Could not read that file" else "Nothing to import in that file"
                    )
                    else -> {
                        val syncOn = syncEngine.isOn
                        val plan = ImportWriter(database, library).planHistory(collector, syncOn)
                        _importPreview.value = ImportPreview(
                            uris, summary, plan.leftOut, plan.searchesLeftOut,
                            recordsWithoutSync = if (syncOn) 0 else plan.recordsAfter,
                            localHistory = if (syncOn) plan.local else 0
                        )
                    }
                }
            } catch (e: Exception) {
                showBanner("Could not read that file")
            } finally {
                _importReading.value = false
                if (_statusBanner.value == readingBanner) dismissBanner()
            }
        }
    }

    private val readingBanner = "Reading the file…"

    /** "Import" on the summary: the import runs in the background ([ImportWorker]). */
    fun confirmImportFiles() {
        val preview = _importPreview.value ?: return
        _importPreview.value = null
        if (_importProgress.value != null) {
            showBanner("An import is already running")
            return
        }
        _importProgress.value = ImportProgress(0, 0)
        importWorkId = ImportWorker.start(getApplication(), preview.uris)
    }

    fun cancelImportFiles() {
        _importPreview.value = null
    }

    init {
        watchImports()
    }

    /** Follows the import worker: progress for Settings, the result once as a banner. */
    private fun watchImports() {
        viewModelScope.launch {
            androidx.work.WorkManager.getInstance(getApplication())
                .getWorkInfosForUniqueWorkFlow(ImportWorker.NAME)
                .collect { infos ->
                    val running = infos.firstOrNull { !it.state.isFinished }
                    _importProgress.value = running?.let {
                        ImportProgress(it.progress.getInt(ImportWorker.KEY_DONE, 0), it.progress.getInt(ImportWorker.KEY_TOTAL, 0))
                    }
                    val mine = infos.firstOrNull { it.id == importWorkId && it.state.isFinished } ?: return@collect
                    importWorkId = null
                    when (mine.state) {
                        androidx.work.WorkInfo.State.SUCCEEDED -> {
                            val result = ImportWorker.resultOf(mine.outputData)
                            // Longer when it also says what stays on this phone.
                            showBannerFor(ImportTexts.done(result), if (result.historyLocal > 0) 10_000L else 6000L)
                            // New channels: their uploads (the feed refresh is what a subscribe does too).
                            if (result.subscriptionsAdded > 0) refreshFeeds(manual = false)
                        }
                        androidx.work.WorkInfo.State.CANCELLED -> showBanner("Import stopped. What was imported so far is kept.")
                        else -> showBannerFor("Import stopped: " + (mine.outputData.getString(ImportWorker.KEY_ERROR) ?: "unknown error") +
                            ". What was imported so far is kept.", 6000L)
                    }
                }
        }
    }

    /** "Export subscriptions for NewPipe": the file NewPipe, Tubular, PipePipe, LibreTube and FreeTube import. */
    fun exportNewPipeSubscriptions(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val subs = library.allSubscriptions()
            val ok = try {
                val json = NewPipeExport.subscriptionsJson(subs)
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) } != null
            } catch (_: Exception) {
                false
            }
            showBanner(if (ok) "Saved ${subs.size} subscriptions for NewPipe" else "Could not save the file")
        }
    }

    private fun readText(uri: Uri): String? = try {
        getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    } catch (_: Exception) {
        null
    }

    // ---------------------------------------------------------------------------------------
    // Lower idle drain (idea 4): the paused player page rests in the background (PageRestRule),
    // and the one-second loop runs only while something needs it (TickNeedRule). Declared last:
    // reports that come during construction find [idleReady] false and wait for the first check
    // below (the properties above are all set by then).
    // ---------------------------------------------------------------------------------------

    private val _playerPageResting = MutableStateFlow(false)
    /** The player page rests (not kept "visible" to Chromium; BrowserController, PageRestRule). */
    val playerPageResting: StateFlow<Boolean> = _playerPageResting.asStateFlow()
    private val _idleDiagnostics = MutableStateFlow(IdleDiagnostics())
    /** Settings → Diagnostics: "Idle". */
    val idleDiagnostics: StateFlow<IdleDiagnostics> = _idleDiagnostics.asStateFlow()
    /** Since when (elapsed realtime) the page may rest without a break; 0 while it may not. */
    private var restCandidateSince = 0L
    private var restJob: Job? = null
    private var tickJob: Job? = null
    private var idleReady = false

    init {
        idleReady = true
        // Inputs that are flows; the player's reports, the service's holds and the stand-in call
        // [playbackInputsChanged] themselves.
        viewModelScope.launch {
            combine(
                combine(_appVisible, _isInPipMode, _playbackSource) { _, _, _ -> Unit },
                combine(_sleepTimer, _stillWatching, _pageEndHold) { _, _, _ -> Unit },
                preferences.map { it.stillWatchingMinutes to it.backgroundPlayEnabled }.distinctUntilChanged()
            ) { _, _, _ -> Unit }.collect { playbackInputsChanged() }
        }
        playbackInputsChanged()
    }

    /** Something the page's rest or the one-second loop depends on may have changed (main thread). */
    private fun playbackInputsChanged() {
        if (!idleReady) return
        updatePageRest()
        ensureTicker()
    }

    private fun pageRestInputs(): PageRestRule.Inputs {
        val state = _videoState.value
        return PageRestRule.Inputs(
            hidden = !_appVisible.value,
            pip = _isInPipMode.value,
            webSource = _playbackSource.value == PlaybackSource.WEB,
            hasMedia = state.videoId.isNotBlank(),
            playing = state.isPlaying || state.playRequested || state.adPlaying,
            userPaused = state.pageUserPaused,
            ended = state.ended,
            servicePlaying = servicePlaying || gap == Gap.HOLDING || switchHold(),
            standInWaiting = standInWaiting(state),
            endHoldArmed = _pageEndHold.value.isNotEmpty()
        )
    }

    /** The stand-in waits for the song to start (FallbackRule.trigger's notPlayingSince), not decided yet for it. */
    private fun standInWaiting(state: WebVideoState): Boolean =
        notPlayingSince > 0L && state.videoId.ifBlank { lastMusicId }.let { it.isNotBlank() && it != fallbackFromId }

    private fun updatePageRest() {
        if (!PageRestRule.mayRest(pageRestInputs())) {
            restCandidateSince = 0L
            restJob?.cancel()
            restJob = null
            if (_playerPageResting.value) setPageResting(false)
            return
        }
        if (restCandidateSince != 0L) return
        restCandidateSince = android.os.SystemClock.elapsedRealtime()
        restJob?.cancel()
        restJob = viewModelScope.launch {
            // Uptime, which stops in deep sleep: elapsed realtime has moved at least as far.
            delay(PageRestRule.REST_AFTER_MS)
            restJob = null
            if (PageRestRule.restsNow(restCandidateSince, android.os.SystemClock.elapsedRealtime()) &&
                PageRestRule.mayRest(pageRestInputs())
            ) setPageResting(true)
        }
    }

    /** The current rest was counted in Diagnostics (it changed something). */
    private var restCounted = false

    private fun setPageResting(resting: Boolean) {
        _playerPageResting.value = resting
        // Counted and logged only where the rest changes something: with background play off, or
        // a closed mini-player, the page was not kept alive anyway (review of idea 4, nit 4).
        if (resting) {
            val kept = preferences.value.backgroundPlayEnabled && _videoState.value.videoId != _miniPlayerDismissedFor.value
            if (!kept) return
            restCounted = true
        } else {
            if (!restCounted) return
            restCounted = false
        }
        _idleDiagnostics.update {
            if (resting) it.copy(resting = true, restingSince = System.currentTimeMillis(), rests = it.rests + 1)
            else it.copy(resting = false)
        }
        android.util.Log.i("StreamShield", if (resting) "Player page: resting (paused 2 min in the background)" else "Player page: awake")
    }

    /**
     * Before anything may start playback on the player page (BrowserController calls it first):
     * the page is awake, and its 2 minutes towards rest start again.
     */
    fun wakePlayerPage() {
        restCandidateSince = 0L
        restJob?.cancel()
        restJob = null
        if (_playerPageResting.value) setPageResting(false)
        // The 2 minutes start again from the wake: a play that never reports (a queue add or a
        // load while paused, a play the page ignores) no longer leaves the page awake until some
        // other input changes (review of idea 4, nit 3). A play reported meanwhile stops them.
        if (idleReady) updatePageRest()
    }

    private fun tickInputs(): TickNeedRule.Inputs {
        val state = _videoState.value
        val web = _playbackSource.value == PlaybackSource.WEB
        val now = System.currentTimeMillis()
        return TickNeedRule.Inputs(
            sleepTimerCounting = _sleepTimer.value.endsAt > 0L,
            stillWatchingAsked = _stillWatching.value > 0L,
            stillWatchingOn = preferences.value.stillWatchingMinutes > 0,
            playing = state.isPlaying,
            standingIn = fallbackActive,
            backgroundArmed = _pageEndHold.value.isNotEmpty() || backgroundPrepared.isNotEmpty(),
            webSongPlaying = web && state.isMusicPage && state.videoId.isNotBlank() && (state.isPlaying || state.playRequested),
            standInWaiting = web && standInWaiting(state),
            sinceSongPlayedMs = if (web && !fallbackActive) TickNeedRule.sinceMs(now, lastWebPlayingAt) else -1L
        )
    }

    /** Starts the one-second loop if something needs it and it is not running. */
    private fun ensureTicker() {
        if (tickJob?.isActive == true || !TickNeedRule.needed(tickInputs())) return
        _idleDiagnostics.update { it.copy(tickerRunning = true, tickerStarts = it.tickerStarts + 1) }
        tickJob = viewModelScope.launch {
            while (true) {
                delay(1_000L)
                fallbackTick()
                upNextListenTick()
                sleepTick()
                stillWatchingTick()
                if (!TickNeedRule.needed(tickInputs())) break
            }
            // Nothing between the check and here suspends, so no start is missed meanwhile.
            tickJob = null
            _idleDiagnostics.update { it.copy(tickerRunning = false) }
            // The up-next cache's last word: fetching stops when YouTube Music no longer plays.
            refreshUpNext()
        }
    }

    /** Test hook: the one-second loop runs now. */
    @androidx.annotation.VisibleForTesting
    internal fun tickerRunningForTests(): Boolean = tickJob?.isActive == true

    override fun onCleared() {
        sync.close()
        network.stop()
        upNext.stopFetching()
        // Best effort: persist counts that have not been flushed yet, off the main thread. This
        // ran blocking on the main thread, and once (an app update closing the app on Android 17)
        // held it up long enough for "Input dispatching timed out". Going to the background
        // already flushes (flushCountsNow), so little is left here.
        val snapshot = pendingCounts.value
        if (snapshot.ads > 0L || snapshot.requests > 0L) {
            finalFlushScope.launch { flushCounts() }
        }
        // A queue change of the last few seconds.
        saveQueueNow(finalFlushScope)
        // The players go with the screen: the music widget's Play now opens the app.
        MusicWidget.sessionEnded(getApplication())
        super.onCleared()
    }

    private companion object {
        /** The first update check this long after start (not to slow the first video), then hourly looks. */
        const val UPDATE_FIRST_CHECK_MS = 10_000L
        const val UPDATE_LOOK_EVERY_MS = 60 * 60_000L
        /** A backup's Export / Merge / Restore result: back from the system's file picker, worth reading. */
        const val RESULT_BANNER_MS = 5000L
        /** Outlives the ViewModel (its own scope is cancelled before [onCleared]). */
        val finalFlushScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    }
}
