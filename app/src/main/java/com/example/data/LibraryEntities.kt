package com.example.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local library (added in database version 2). Nothing here needs a YouTube account: subscriptions,
 * history, playlists and likes live only on the device.
 *
 * Every table has a plain primary key, so the hand-written migrations in [StreamShieldDatabase]
 * stay easy to keep in sync with these classes; the only indices are feed_items' (version 8),
 * made by name in the migration. A column added later needs a default in both the entity
 * (`@ColumnInfo(defaultValue = …)`) and its `ALTER TABLE`.
 */

/** Metadata cache for any video the app has seen (page state, feeds, imports). */
@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    val viewCount: Long,
    val isMusic: Boolean,
    val updatedAt: Long,
    /**
     * A YouTube Short (liked, disliked or saved in the Shorts tab or at a /shorts/ address, or a
     * feed item linked as /shorts/). Once true it stays true. For you counts a Short's like and
     * dislike half (ForYouRule version 8). Added in database version 7.
     */
    @ColumnInfo(defaultValue = "0") val isShort: Boolean = false
)

/** One row per watched video: resume position and how much of it was watched. */
@Entity(tableName = "watch_entries")
data class WatchEntryEntity(
    @PrimaryKey val videoId: String,
    val positionSec: Int,
    val durationSec: Int,
    /** Furthest point reached, as a fraction of the duration (0..1). */
    val watchedFraction: Float,
    val firstWatchedAt: Long,
    val lastWatchedAt: Long,
    val playCount: Int,
    val isMusic: Boolean,
    /**
     * Local history (database version 9, the owner's decision of 25 December 2026; SPEC 3/4): a
     * video imported from another app or service whose last viewing was more than 90 days before
     * the import. It stays on this phone, out of library sync: no record is made or sent for it,
     * joins and snapshots leave it out and the sync budget does not count it
     * ([com.example.sync.SyncBudget]). History, resume and the recommendations use it as any row.
     * It becomes an ordinary row (false) when the video is watched here again (every progress
     * write makes a fresh row) or a watch record for it arrives from another device. A local row
     * never has a `sync_records` version ([com.example.sync.SyncLibrary] keeps it so).
     */
    @ColumnInfo(defaultValue = "0") val localOnly: Boolean = false,
    /**
     * For a row of local history: the `u` a sync version written at the same moment would have
     * carried, which is what a watch `clear` is measured against (SPEC 3/4; database version 9).
     * Made local history while this device syncs: that time (above the watch clear it held
     * then, [com.example.sync.SyncRecorder.localHistoryVersion]), so a clear made before the
     * import (arriving late, or again when this device joins once more) does not take it, as it
     * does not take the import's ordinary rows. Made while not syncing: 0, and the row counts by
     * its own [lastWatchedAt], as joining marks a record. A clear removes the row when its `u` is
     * above both. Always 0 on an ordinary row.
     */
    @ColumnInfo(defaultValue = "0") val localSince: Long = 0L
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val channelId: String,
    val name: String,
    val subscribedAt: Long,
    val lastRefreshedAt: Long,
    /** The last refresh of this channel failed; its feed items are from an earlier refresh. */
    val stale: Boolean,
    /**
     * Refreshes whose channel feed answered 404 ([GoneRule]; only those count), and when the
     * first of them was. Reset by a refresh that works. Added in database version 8, as are the
     * columns below; all of them are this phone's own (not synced, not in backups).
     */
    @ColumnInfo(defaultValue = "0") val missStreak: Int = 0,
    @ColumnInfo(defaultValue = "0") val firstMissAt: Long = 0L,
    /** [GoneRule.GONE]: YouTube's channel page says the channel does not exist; 0 otherwise. */
    @ColumnInfo(defaultValue = "0") val goneState: Int = 0,
    /** YouTube's own words for a gone channel ("This channel does not exist."). */
    @ColumnInfo(defaultValue = "''") val goneText: String = "",
    /** When YouTube's channel page was last asked about this channel (at most daily, weekly once gone). */
    @ColumnInfo(defaultValue = "0") val goneCheckedAt: Long = 0L,
    /** When the "no longer exists" notice for this gone channel was dismissed; 0 = still shown. */
    @ColumnInfo(defaultValue = "0") val goneNotifiedAt: Long = 0L,
    /** When the channel page was last asked, whatever it answered (no answer: tried again after [GoneRule.RETRY_MS]). */
    @ColumnInfo(defaultValue = "0") val pageAskedAt: Long = 0L
) {
    val isGone: Boolean get() = goneState == GoneRule.GONE
}

/**
 * What a feed item is ([FeedItemEntity.kind]), from the channel's feeds: a Short (linked as
 * /shorts/), a live stream or premiere (in the channel's Live playlist), else a video.
 */
object FeedKind {
    const val VIDEO = 0
    const val SHORT = 1
    const val LIVE = 2
}

/**
 * Latest uploads of subscribed channels, from the channel RSS feeds. Indexed by channel (each
 * refresh reads and replaces one channel's rows; a 2000-channel import made that a full scan per
 * channel) and by time (the feed's newest first, up to its limit). Indices since version 8.
 */
@Entity(tableName = "feed_items", indices = [Index("channelId"), Index("publishedAt")])
data class FeedItemEntity(
    @PrimaryKey val videoId: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val publishedAt: Long,
    val viewCount: Long,
    /** A YouTube Short (the feed links it as /shorts/...). Added in database version 4. */
    @ColumnInfo(defaultValue = "0") val isShort: Boolean = false,
    /**
     * [FeedKind]: video, Short or live stream ([ChannelClassifier]). Always [FeedKind.SHORT]
     * exactly when [isShort] (kept for the readers of that column). Added in database version 8.
     */
    @ColumnInfo(defaultValue = "0") val kind: Int = if (isShort) FeedKind.SHORT else FeedKind.VIDEO
)

/** Seconds played of one channel's videos ([LibraryDao.channelPlaySecondsSince]); not a table. */
data class ChannelPlayTime(val channelId: String, val seconds: Long)

/**
 * New upload alerts (UploadAlerts.kt): the newest upload time seen in a starred channel's feed.
 * A starred channel without a row is checked silently the first time (alerts start from then).
 * This phone's own; added in database version 8.
 */
@Entity(tableName = "upload_baselines")
data class UploadBaselineEntity(
    @PrimaryKey val channelId: String,
    val lastSeenAt: Long
)

/** Videos an upload alert was sent for (kept 30 days), so none is sent twice. Database version 8. */
@Entity(tableName = "notified_uploads")
data class NotifiedUploadEntity(
    @PrimaryKey val videoId: String,
    val notifiedAt: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    /** [PlaylistKind] name. */
    val kind: String,
    /** Non-null for the built-in lists ([BuiltInPlaylist] name); those cannot be renamed or deleted. */
    val builtIn: String?,
    val createdAt: Long
)

@Entity(tableName = "playlist_items", primaryKeys = ["playlistId", "videoId"])
data class PlaylistItemEntity(
    val playlistId: Long,
    val videoId: String,
    val position: Int,
    val addedAt: Long
)

/** "Not interested" in a video, or "don't recommend" a channel. Used by recommendations. */
@Entity(tableName = "feedback", primaryKeys = ["targetId", "type"])
data class FeedbackEntity(
    val targetId: String,
    /** [FeedbackType] name. */
    val type: String,
    val targetType: String,
    val at: Long
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val lastUsedAt: Long
)

/**
 * A playlist is YouTube's (VIDEO) or YouTube Music's (MUSIC), fixed when it is made and never
 * mixed ([PlaylistKindRule]).
 */
enum class PlaylistKind {
    VIDEO, MUSIC;

    companion object {
        /** A stored kind; anything but "MUSIC" (an older or unknown value) is a YouTube list. */
        fun of(stored: String?): PlaylistKind = if (stored == MUSIC.name) MUSIC else VIDEO
    }
}

enum class BuiltInPlaylist(val title: String) {
    WATCH_LATER("Watch later"),
    LIKED("Liked videos")
}

/**
 * Which playlists a surface may save to (the owner's decision, 26 Dec 2026: "any playlist to be
 * either of youtube's or youtube music's -- not mixing the two"). What may go in follows the
 * surface it is saved from, not whether the video is music: YouTube's surfaces (the video page's
 * Save, the ⋮ of videos in lists, the You tab) save to YouTube lists only, YouTube Music's (its own
 * ⋮ menus, the Music tab's song menus, music playlist screens) to YouTube Music lists only.
 * Watch later is a YouTube list. Liked takes both (YouTube's likes and liked songs; the You tab
 * shows its videos, the Music tab its songs). Existing playlists keep their stored kind.
 */
object PlaylistKindRule {
    /** True if [playlist] takes a video saved from a surface of [from]'s kind. */
    fun accepts(playlist: PlaylistEntity, from: PlaylistKind): Boolean = when (playlist.builtIn) {
        BuiltInPlaylist.LIKED.name -> true
        null -> PlaylistKind.of(playlist.kind) == from
        else -> from == PlaylistKind.VIDEO
    }

    /** The playlists a Save sheet of [kind] lists: its own kind's, plus Watch later on YouTube's ([withWatchLater]). */
    fun shownIn(lists: List<PlaylistSummary>, kind: PlaylistKind, withWatchLater: Boolean): List<PlaylistSummary> =
        lists.filter { p ->
            if (p.builtIn == null) PlaylistKind.of(p.kind) == kind
            else withWatchLater && kind == PlaylistKind.VIDEO && p.builtIn == BuiltInPlaylist.WATCH_LATER.name
        }

    /**
     * The You tab's Playlists row: the built-in lists and YouTube's own (never YouTube Music's).
     * With [likedVideos] (the Liked list without its songs), Liked shows their number and the first.
     */
    fun youTab(lists: List<PlaylistSummary>, likedVideos: List<PlaylistVideo>? = null): List<PlaylistSummary> =
        lists.filter { it.builtIn != null || PlaylistKind.of(it.kind) == PlaylistKind.VIDEO }.map { p ->
            if (likedVideos == null || p.builtIn != BuiltInPlaylist.LIKED.name) p
            else p.copy(itemCount = likedVideos.size, firstVideoId = likedVideos.firstOrNull()?.videoId)
        }
}

/** DISLIKED: YouTube's Dislike button on a video (left out of Home, lowers its channel). */
enum class FeedbackType { NOT_INTERESTED, HIDE_CHANNEL, DISLIKED }

// -------------------------------------------------------------------------------------------
// Query results (joins)
// -------------------------------------------------------------------------------------------

/** A watched video with its metadata, for history and "continue watching". */
data class WatchedVideo(
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    val positionSec: Int,
    val watchedFraction: Float,
    val lastWatchedAt: Long,
    val playCount: Int,
    val isMusic: Boolean,
    /** A Short ([VideoEntity.isShort]): no Play next / Add to queue for it. */
    val isShort: Boolean = false
)

/** A playlist entry with its metadata. */
data class PlaylistVideo(
    val playlistId: Long,
    val videoId: String,
    val position: Int,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    /** A Short saved or liked in the Shorts tab ([VideoEntity.isShort]): no Play next / Add to queue. */
    val isShort: Boolean = false
)

/** One song of a YouTube Music playlist, in order, for the Music tab's playlist cards. */
data class MusicPlaylistEntry(
    val playlistId: Long,
    val videoId: String,
    val durationSec: Int
)

/** A playlist with its size and first video (for the thumbnail). */
data class PlaylistSummary(
    val id: Long,
    val name: String,
    val kind: String,
    val builtIn: String?,
    val itemCount: Int,
    val firstVideoId: String?
)
