package com.example.imports

import com.example.data.BuiltInPlaylist
import java.util.EnumMap

/**
 * Adds up what readers find in one import (one or more files): one entry per watched video (views
 * counted, first and last time, the newest known position), subscriptions, playlists in their
 * order, searches and what was left out. Memory grows with the distinct videos (a few hundred
 * bytes each), not with the files' size. [finish] cleans Takeout titles and settles playlists
 * once everything is read.
 */
class ImportCollector : ImportSink {

    class HistoryAgg(val videoId: String) {
        var title = ""
        /** [title] still has Takeout's "Watched …" words. */
        var wrapped = false
        var channelId = ""
        var channelName = ""
        var durationSec = 0
        var first = 0L
        var last = 0L
        var count = 0
        var music = false
        var short = false
        var positionSec = -1
        private var positionAt = Long.MIN_VALUE
        var finished = false
        /** Order among rows without a time (newest first), when none of its rows had one. */
        var undatedOrder = -1

        val dated: Boolean get() = last > 0

        internal fun add(w: ImportItem.Watch, nextUndated: () -> Int) {
            count += w.count.coerceAtLeast(1)
            if (w.time > 0) {
                val firstTime = if (w.firstTime in 1..w.time) w.firstTime else w.time
                if (first == 0L || firstTime < first) first = firstTime
                if (w.time > last) last = w.time
                if (w.positionSec >= 0 && w.time >= positionAt) {
                    positionSec = w.positionSec
                    positionAt = w.time
                }
                undatedOrder = -1
            } else {
                if (!dated && undatedOrder < 0) undatedOrder = nextUndated()
                if (w.positionSec >= 0 && positionSec < 0) positionSec = w.positionSec
            }
            // A clean title beats one with Takeout's words around it; an address is no title
            // (wrapped ones are checked once their words are gone, TitleCleaner.Affix.clean).
            if (w.title.isNotBlank() && (w.wrappedTitle || !TitleCleaner.isAddress(w.title)) &&
                (title.isBlank() || (wrapped && !w.wrappedTitle))
            ) {
                title = w.title
                wrapped = w.wrappedTitle
            }
            if (channelId.isBlank()) channelId = w.channelId
            if (channelName.isBlank()) channelName = w.channelName
            if (w.durationSec > durationSec) durationSec = w.durationSec
            music = music || w.music
            short = short || w.short
            finished = finished || w.finished
        }
    }

    class EntryAgg(
        val videoId: String,
        var title: String,
        var channelId: String,
        var channelName: String,
        var durationSec: Int,
        var addedAt: Long,
        var music: Boolean
    )

    class PlaylistAgg(var name: String, var builtIn: String?) {
        val items = LinkedHashMap<String, EntryAgg>()
    }

    val history = LinkedHashMap<String, HistoryAgg>()
    val subscriptions = LinkedHashMap<String, String>()
    /**
     * Subscriptions saved by name ([ImportItem.ChannelByAddress]), by lower-case address (handles
     * are not case-sensitive) → (the address as found, the name). [ChannelLookup] turns them into
     * [subscriptions].
     */
    val channelAddresses = LinkedHashMap<String, Pair<String, String>>()
    /** By [BuiltInPlaylist] name, or "custom:<name>". */
    val playlists = LinkedHashMap<String, PlaylistAgg>()
    /** Query → time (0: not known). */
    val searches = LinkedHashMap<String, Long>()
    val skipped = EnumMap<SkipReason, Int>(SkipReason::class.java)
    val sources = LinkedHashSet<ImportSource>()
    var ownBackup = false
        private set

    private val positions = HashMap<String, Int>()
    /** Takeout's playlists.csv: title (lower case) → playlist id. */
    private val playlistIndex = HashMap<String, String>()
    private var undatedSeq = 0

    override fun add(item: ImportItem) {
        when (item) {
            is ImportItem.Watch -> history.getOrPut(item.videoId) { HistoryAgg(item.videoId) }.add(item) { undatedSeq++ }
            is ImportItem.Position -> positions[item.videoId] = item.positionSec
            is ImportItem.Subscription -> {
                val old = subscriptions[item.channelId]
                if (old == null || (old.isBlank() && item.name.isNotBlank())) subscriptions[item.channelId] = item.name.trim()
            }
            is ImportItem.ChannelByAddress -> {
                val key = item.address.lowercase()
                val old = channelAddresses[key]
                if (old == null || (old.second.isBlank() && item.name.isNotBlank())) channelAddresses[key] = item.address to item.name.trim()
            }
            is ImportItem.Playlist -> playlist(item.name, item.builtIn)
            is ImportItem.PlaylistEntry -> {
                val p = playlist(item.playlistName, item.builtIn)
                val e = p.items[item.videoId]
                if (e == null) {
                    p.items[item.videoId] = EntryAgg(item.videoId, item.title, item.channelId, item.channelName, item.durationSec, item.addedAt, item.music)
                } else {
                    if (e.title.isBlank()) e.title = item.title
                    if (e.channelId.isBlank()) e.channelId = item.channelId
                    if (e.channelName.isBlank()) e.channelName = item.channelName
                    if (e.durationSec <= 0) e.durationSec = item.durationSec
                    if (e.addedAt <= 0) e.addedAt = item.addedAt
                    e.music = e.music || item.music
                }
            }
            is ImportItem.PlaylistIndex -> playlistIndex[item.title.trim().lowercase()] = item.playlistId
            is ImportItem.Search -> {
                val q = item.query.trim().take(MAX_QUERY)
                if (q.isNotEmpty()) searches[q] = maxOf(searches[q] ?: 0L, item.time)
            }
            is ImportItem.Skip -> skipped[item.reason] = (skipped[item.reason] ?: 0) + item.count
            ImportItem.OwnBackup -> ownBackup = true
            is ImportItem.From -> sources += item.source
        }
    }

    private fun playlist(name: String, builtIn: String?): PlaylistAgg {
        val key = builtIn ?: "custom:$name"
        return playlists.getOrPut(key) { PlaylistAgg(name, builtIn) }
    }

    /**
     * After everything is read: LibreTube's positions go to their videos, Takeout's Watch later
     * and Liked playlists are found by their ids in playlists.csv, and Takeout titles lose their
     * "Watched …" words ([TitleCleaner]; [knownTitles] gives the library's titles of some videos,
     * which vote for the words).
     */
    suspend fun finish(knownTitles: suspend (List<String>) -> Map<String, String> = { emptyMap() }) {
        for ((id, sec) in positions) {
            val h = history[id] ?: continue
            if (h.positionSec < 0) h.positionSec = sec
        }
        positions.clear()
        if (playlistIndex.isNotEmpty()) {
            for ((key, p) in playlists.entries.toList()) {
                if (p.builtIn != null) continue
                val builtIn = when (playlistIndex[p.name.trim().lowercase()]) {
                    "WL" -> BuiltInPlaylist.WATCH_LATER
                    "LL", "LM" -> BuiltInPlaylist.LIKED
                    else -> continue
                }
                playlists.remove(key)
                val target = playlist(builtIn.title, builtIn.name)
                for ((videoId, e) in p.items) target.items.putIfAbsent(videoId, e)
            }
        }
        val wrapped = history.values.filter { it.wrapped && it.title.isNotBlank() }
        if (wrapped.isNotEmpty()) {
            val asked = wrapped.take(KNOWN_TITLES_ASKED)
            val known = knownTitles(asked.map { it.videoId })
            val votes = asked.mapNotNull { h -> known[h.videoId]?.takeIf { it.isNotBlank() }?.let { h.title to it } }
            val affix = TitleCleaner.learn(wrapped.map { it.title }, votes)
            for (h in wrapped) {
                h.title = affix.clean(h.title)
                h.wrapped = false
            }
        }
    }

    /**
     * What was found. Subscriptions saved by name count as [ImportSummary.channelsToLookUp] (up to
     * [ChannelLookup.MAX]; those past it are counted as channels without an id).
     */
    fun summary(): ImportSummary {
        val over = (channelAddresses.size - ChannelLookup.MAX).coerceAtLeast(0)
        val skippedNow = if (over == 0) skipped.toMap()
        else skipped.toMap() + (SkipReason.CHANNEL_WITHOUT_ID to (skipped[SkipReason.CHANNEL_WITHOUT_ID] ?: 0) + over)
        return ImportSummary(
            sources = sources.toList(),
            subscriptions = subscriptions.size,
            watched = history.size,
            undated = history.values.count { !it.dated },
            playlists = playlists.size,
            playlistVideos = playlists.values.sumOf { it.items.size },
            searches = searches.size,
            skipped = skippedNow,
            ownBackup = ownBackup,
            channelsToLookUp = channelAddresses.size - over
        )
    }

    companion object {
        /** The app keeps searches up to this length (LibraryRepository.recordSearch). */
        const val MAX_QUERY = 120
        private const val KNOWN_TITLES_ASKED = 400
    }
}
