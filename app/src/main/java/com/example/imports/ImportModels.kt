package com.example.imports

/**
 * Imports from other apps and services (Settings → Backup & restore → Import): Google Takeout,
 * NewPipe, Tubular, PipePipe, LibreTube and FreeTube. A file is recognised by its content, never by
 * its name ([ImportSniffer]); readers stream it ([ImportScanner]) and hand what they find to an
 * [ImportSink] as [ImportItem]s, one at a time. [ImportCollector] adds them up; [ImportWriter]
 * merges the result into the library in batches. Nothing is ever read whole into memory (a
 * Takeout history can be tens of megabytes).
 */

/** Where imported items came from (the summary's title). */
enum class ImportSource(val label: String) {
    TAKEOUT("Google Takeout"),
    NEWPIPE("NewPipe"),
    PIPEPIPE("PipePipe"),
    LIBRETUBE("LibreTube"),
    FREETUBE("FreeTube"),
    /** An OPML or YouTube-style subscriptions list (FreeTube, Invidious and others write them). */
    SUBSCRIPTION_LIST("a subscriptions file")
}

/** What a reader found and left out, shown in the summary ("Not imported: ..."). */
enum class SkipReason(private val one: String, private val many: String) {
    AD("ad", "ads"),
    NOT_A_VIDEO("post or other non-video", "posts and other non-videos"),
    REMOVED("removed or private video", "removed or private videos"),
    SONG_WITHOUT_ID("song without a video id", "songs without video ids"),
    OTHER_SITE("item from another site", "items from other sites"),
    CHANNEL_WITHOUT_ID("channel without a channel id", "channels without a channel id"),
    BOOKMARKED_PLAYLIST("bookmarked playlist", "bookmarked playlists"),
    /**
     * A search made in YouTube Music. Home's searches are YouTube's (synced, and For you reads
     * them); the Music tab's recent searches are only those made on this phone.
     */
    MUSIC_SEARCH("YouTube Music search", "YouTube Music searches"),
    UNREADABLE("file that could not be read", "files that could not be read"),
    /** A part of a database (its playlists, its searches ...) kept in a way this version does not read. */
    UNREADABLE_PART("part of a file that could not be read", "parts of files that could not be read");

    /** "1 ad", "41 ads". */
    fun count(n: Int): String = "${formatCount(n)} ${if (n == 1) one else many}"
}

/** One thing a reader found. */
sealed class ImportItem {
    /**
     * A watched video. [time] is when it was watched (ms since 1970), 0 when the source does not
     * say; such rows arrive newest first and go to the bottom of History. [count] is how many
     * views the row stands for, [firstTime] (0: [time]) the first of them. [positionSec] -1: not
     * known. [wrappedTitle]: a Takeout title that still carries the account language's
     * "Watched …" words ([TitleCleaner] removes them).
     */
    class Watch(
        val videoId: String,
        val title: String = "",
        val channelId: String = "",
        val channelName: String = "",
        val durationSec: Int = 0,
        val time: Long = 0L,
        val firstTime: Long = 0L,
        val count: Int = 1,
        val music: Boolean = false,
        val short: Boolean = false,
        val positionSec: Int = -1,
        val finished: Boolean = false,
        val wrappedTitle: Boolean = false
    ) : ImportItem()

    /** Where a watched video was left ([positionSec]); LibreTube keeps it apart from its history. */
    class Position(val videoId: String, val positionSec: Int) : ImportItem()

    class Subscription(val channelId: String, val name: String) : ImportItem()

    /**
     * A subscription saved by the channel's name, not its id ([YouTubeRefs.channelAddress]:
     * `https://www.youtube.com/user/<name>` or `/@<handle>`): looked up on YouTube when the
     * import runs ([ChannelLookup]), imported if it resolves to a `UC…` id, counted otherwise.
     */
    class ChannelByAddress(val address: String, val name: String) : ImportItem()

    /**
     * A video in a playlist. [builtIn] is a [com.example.data.BuiltInPlaylist] name (Watch later,
     * Liked videos) or null for a playlist of its own, found again by [playlistName]. [addedAt] 0:
     * not known.
     */
    class PlaylistEntry(
        val playlistName: String,
        val builtIn: String?,
        val videoId: String,
        val title: String = "",
        val channelId: String = "",
        val channelName: String = "",
        val durationSec: Int = 0,
        val addedAt: Long = 0L,
        val music: Boolean = false
    ) : ImportItem()

    /** A playlist, also when it is empty. */
    class Playlist(val name: String, val builtIn: String?) : ImportItem()

    /** Takeout's playlist list (playlists.csv): which title is Watch later (WL) or Liked (LL). */
    class PlaylistIndex(val playlistId: String, val title: String) : ImportItem()

    /** A search; [time] 0 when the source does not say. */
    class Search(val query: String, val time: Long) : ImportItem()

    class Skip(val reason: SkipReason, val count: Int = 1) : ImportItem()

    /** The file is a StreamShield backup: the backup's own import (Merge / Replace) takes it. */
    object OwnBackup : ImportItem()

    /** The reader recognised the file as coming from [source]. */
    class From(val source: ImportSource) : ImportItem()
}

/** Where readers put what they find. */
fun interface ImportSink {
    fun add(item: ImportItem)
}

/** What a set of files holds, before anything is written (the summary sheet). */
data class ImportSummary(
    val sources: List<ImportSource> = emptyList(),
    val subscriptions: Int = 0,
    /** Distinct watched videos. */
    val watched: Int = 0,
    /** Of [watched]: without a viewing time (they go to the bottom of History). */
    val undated: Int = 0,
    val playlists: Int = 0,
    val playlistVideos: Int = 0,
    val searches: Int = 0,
    val skipped: Map<SkipReason, Int> = emptyMap(),
    val ownBackup: Boolean = false,
    /** Subscriptions saved by name ([ImportItem.ChannelByAddress]) that the import looks up (at most [ChannelLookup.MAX]). */
    val channelsToLookUp: Int = 0
) {
    val isEmpty: Boolean get() = subscriptions == 0 && channelsToLookUp == 0 && watched == 0 && playlists == 0 && searches == 0
}

/** What an import wrote. */
data class ImportResult(
    val subscriptionsAdded: Int = 0,
    val historyAdded: Int = 0,
    val historyUpdated: Int = 0,
    /** Watched videos left out so that library sync keeps working ([com.example.sync.SyncBudget]). */
    val historyLeftOut: Int = 0,
    val playlistsCreated: Int = 0,
    val playlistVideosAdded: Int = 0,
    val searchesAdded: Int = 0,
    /**
     * With sync on: the import's watched videos that are local history afterwards (older than 90
     * days, they stay on this phone; [com.example.data.WatchEntryEntity.localOnly]). 0 without sync.
     */
    val historyLocal: Int = 0,
    /** Subscriptions saved by name that YouTube said it does not know ([ChannelLookup]). */
    val channelsNotFound: Int = 0,
    /** Subscriptions saved by name not looked up: no answer from YouTube (twice), or the import stopped. */
    val channelsNotLookedUp: Int = 0,
    /** Subscriptions saved by name past the [ChannelLookup.MAX] looked up per import. */
    val channelsOverLimit: Int = 0
)

internal fun formatCount(n: Int): String = String.format(java.util.Locale.US, "%,d", n)
