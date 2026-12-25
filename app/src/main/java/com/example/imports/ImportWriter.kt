package com.example.imports

import androidx.room.withTransaction
import com.example.data.BuiltInPlaylist
import com.example.data.LibraryRepository
import com.example.data.PlaylistKind
import com.example.data.StreamShieldDatabase
import com.example.sync.SyncBudget

/**
 * Writes what an [ImportCollector] gathered into the library, in transactions of [BATCH] rows, so
 * a large import neither holds the database for long (playback keeps writing its progress) nor
 * keeps much in memory; each batch is complete on its own, so an import that is stopped keeps
 * what it wrote and running it again adds the rest. Every write goes through [LibraryRepository]
 * (built with the sync engine's recorder): each changed row is recorded for library sync, and
 * rows the import does not change are not touched. Watched videos last watched more than 90 days
 * before the import (and undated ones) are local history instead: they stay on this phone and
 * are never recorded ([HistoryPlan.local], [LibraryRepository.importWatches]).
 *
 * Watched videos without a viewing time (LibreTube, the old Takeout history, Takeout HTML in a
 * language whose dates are not read) go below everything in History (the owner's choice): one
 * second apart in the file's order, from a day before the oldest entry, at the latest 400 days ago
 * (out of the 90 days the recommendations look at). Playlist videos without the time they were
 * added (NewPipe, LibreTube, Takeout rows without one) get times from the same place, so they
 * are not taken for videos saved just now (For you and Quick picks count a save as a recent
 * signal); their order in the playlist is kept by its positions.
 */
class ImportWriter(
    private val db: StreamShieldDatabase,
    private val library: LibraryRepository,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val dao = db.libraryDao()

    /**
     * What an import writes: the watched videos ([kept], newest first) and searches ([searches],
     * newest first, those without a time after them), what stays out so that library sync keeps
     * working ([leftOut] watched videos and [searchesLeftOut] searches; [SyncBudget]), and how
     * many sync records the library holds afterwards ([recordsAfter]).
     *
     * [local] of the kept videos are local history afterwards (last watched before [localBefore],
     * 90 days before the plan, or undated: [com.example.data.WatchEntryEntity.localOnly]). They
     * stay on this phone, out of sync and of the budget, whether sync is on ([syncOn]) or not, so
     * sync can still be turned on later.
     */
    class HistoryPlan(
        val kept: List<ImportCollector.HistoryAgg>,
        val leftOut: Int,
        val searches: List<String>,
        val searchesLeftOut: Int,
        val recordsAfter: Int,
        val local: Int = 0,
        val localBefore: Long = Long.MIN_VALUE,
        val syncOn: Boolean = false
    )

    /**
     * The plan for [c]. Watched videos last watched more than 90 days ago (and undated ones)
     * become local history ([HistoryPlan.local]) and cost nothing. With library sync on, the new
     * records an import adds are held to what a snapshot can carry ([budget] for the whole
     * library): new subscriptions, playlists and playlist videos come first, then new searches
     * while the library holds fewer than [SYNCED_SEARCHES] (the app shows a few dozen), then the
     * watched videos that sync, newest first. Rows the library has already cost nothing, and an
     * import run again adds nothing more.
     */
    suspend fun planHistory(c: ImportCollector, syncOn: Boolean, budget: Int = SyncBudget.RECORDS): HistoryPlan {
        val ordered = c.history.values.sortedWith(
            compareBy<ImportCollector.HistoryAgg>({ !it.dated }, { -it.last }, { it.undatedOrder })
        )
        val localBefore = now() - LOCAL_AFTER_MS
        val existing = HashSet<String>()
        val existingLocal = HashSet<String>()
        val versioned = HashSet<String>()
        for (chunk in ordered.map { it.videoId }.chunked(BATCH)) {
            existing += dao.watchedIdsAmong(chunk)
            existingLocal += dao.localWatchIdsAmong(chunk)
            versioned += dao.versionedWatchIdsAmong(chunk)
        }
        // As LibraryRepository.importWatches decides it (a local row's own time is older still).
        fun isLocal(h: ImportCollector.HistoryAgg): Boolean =
            (h.videoId !in existing || h.videoId in existingLocal) && h.videoId !in versioned && (!h.dated || h.last < localBefore)
        // A new row that syncs, or local history the import brings into the last 90 days.
        fun costs(h: ImportCollector.HistoryAgg): Boolean = (h.videoId !in existing || h.videoId in existingLocal) && !isLocal(h)
        val local = ordered.count { isLocal(it) }
        val newHistory = ordered.count { costs(it) }

        // Searches newest first; those without a time keep the file's order after them (a stable sort).
        val searchOrder = c.searches.entries.sortedByDescending { it.value }.map { it.key }
        val knownSearches = HashSet<String>()
        for (chunk in searchOrder.chunked(BATCH)) knownSearches += dao.searchesAmong(chunk)
        var searches = searchOrder
        var newSearches = searchOrder.count { it !in knownSearches }

        val fixed = newSubscriptions(c) + newPlaylistRecords(c)
        val librarySize = dao.syncedRowCount()
        if (!syncOn) return HistoryPlan(ordered, 0, searches, 0, librarySize + fixed + newSearches + newHistory, local, localBefore, false)
        var allowance = SyncBudget.historyAllowance(true, librarySize, fixed, budget) ?: Int.MAX_VALUE
        val searchRoom = minOf((SYNCED_SEARCHES - dao.searchCount()).coerceAtLeast(0), allowance)
        if (newSearches > searchRoom) {
            var room = searchRoom
            searches = searchOrder.filter { it in knownSearches || room-- > 0 }
            newSearches = searchRoom
        }
        allowance -= newSearches
        val kept = ArrayList<ImportCollector.HistoryAgg>(ordered.size)
        var leftOut = 0
        for (h in ordered) {
            when {
                !costs(h) -> kept += h
                allowance > 0 -> { kept += h; allowance-- }
                else -> leftOut++
            }
        }
        return HistoryPlan(
            kept, leftOut, searches, searchOrder.size - searches.size, librarySize + fixed + newSearches + newHistory - leftOut,
            local, localBefore, true
        )
    }

    /** Subscriptions the library does not have yet. */
    private suspend fun newSubscriptions(c: ImportCollector): Int {
        val known = HashSet<String>()
        for (chunk in c.subscriptions.keys.toList().chunked(BATCH)) known += dao.subscribedAmong(chunk)
        return c.subscriptions.keys.count { it !in known }
    }

    /** Playlists of its own the library does not have yet, and videos the playlists do not hold yet. */
    private suspend fun newPlaylistRecords(c: ImportCollector): Int {
        var n = 0
        for (p in c.playlists.values) {
            val id = if (p.builtIn != null) dao.getBuiltInPlaylist(p.builtIn!!)?.id
            else dao.customPlaylistNamed(LibraryRepository.importedPlaylistName(p.name), PlaylistKind.VIDEO.name)?.id
            if (id == null) {
                // Built-in lists are not records of their own (SPEC 3); their videos are.
                n += p.items.size + (if (p.builtIn == null) 1 else 0)
            } else {
                val present = dao.playlistVideoIds(id).toHashSet()
                n += p.items.keys.count { it !in present }
            }
        }
        return n
    }

    /**
     * Writes [c] (history and searches as [plan] says). [onProgress] hears (done, total) after
     * each batch; [isStopped] is asked between batches (true: stop, keeping what was written).
     */
    suspend fun write(
        c: ImportCollector,
        plan: HistoryPlan,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
        isStopped: () -> Boolean = { false }
    ): ImportResult {
        val total = c.subscriptions.size + plan.kept.size + c.playlists.values.sumOf { it.items.size } + plan.searches.size
        var done = 0
        var result = ImportResult(historyLeftOut = plan.leftOut)
        library.ensureBuiltInPlaylists()

        // Subscriptions.
        var subsAdded = 0
        for (chunk in c.subscriptions.entries.chunked(BATCH)) {
            if (isStopped()) return result
            db.withTransaction { for ((id, name) in chunk) if (library.importSubscription(id, name)) subsAdded++ }
            done += chunk.size
            result = result.copy(subscriptionsAdded = subsAdded)
            onProgress(done, total)
        }

        // Watched videos, newest first.
        val time = now()
        val oldestDated = plan.kept.filter { it.dated }.minOfOrNull { it.first.takeIf { f -> f > 0 } ?: it.last }
        val oldest = listOfNotNull(dao.oldestWatchedAt(), oldestDated).minOrNull() ?: time
        // Where rows without a time go: below everything, out of the recommendations' 90 days.
        val bottom = minOf(oldest - DAY_MS, time - UNDATED_AGE_MS)
        var undated = 0
        for (chunk in plan.kept.chunked(BATCH)) {
            if (isStopped()) return result
            val videos = chunk.map { ImportedVideo(it.videoId, it.title, it.channelId, it.channelName, it.durationSec, it.music, it.short) }
            val watches = chunk.map { h ->
                val at = if (h.dated) h.last else bottom - (undated++) * 1000L
                val fraction = when {
                    h.finished -> 1f
                    h.positionSec >= 0 && h.durationSec > 0 -> (h.positionSec.toFloat() / h.durationSec).coerceIn(0f, 1f)
                    else -> ImportMerge.WATCHED
                }
                ImportedWatch(
                    videoId = h.videoId,
                    positionSec = h.positionSec,
                    durationSec = h.durationSec,
                    watchedFraction = fraction,
                    firstWatchedAt = if (h.dated) (h.first.takeIf { it > 0 } ?: h.last) else at,
                    lastWatchedAt = at,
                    playCount = h.count.coerceAtLeast(1),
                    isMusic = h.music,
                    dated = h.dated
                )
            }
            val written = db.withTransaction {
                library.importVideos(videos)
                library.importWatches(watches, plan.localBefore)
            }
            done += chunk.size
            result = result.copy(
                historyAdded = result.historyAdded + written.added,
                historyUpdated = result.historyUpdated + written.updated,
                // Said only with sync on (ImportTexts.done): without sync nothing goes anywhere.
                historyLocal = result.historyLocal + if (plan.syncOn) written.local else 0
            )
            onProgress(done, total)
        }

        // Playlists, each in its own order after what it holds; videos without the time they
        // were added get one below everything, a second apart in the playlist's order.
        var undatedItems = 0
        for (p in c.playlists.values) {
            if (isStopped()) return result
            val playlistId = if (p.builtIn != null) {
                library.builtInPlaylistId(BuiltInPlaylist.valueOf(p.builtIn!!))
            } else {
                val (id, created) = library.importPlaylist(p.name)
                if (created) result = result.copy(playlistsCreated = result.playlistsCreated + 1)
                id
            }
            if (playlistId < 0) continue
            for (chunk in p.items.values.chunked(BATCH)) {
                if (isStopped()) return result
                val items = chunk.map { it.videoId to (if (it.addedAt > 0) it.addedAt else bottom - (undatedItems++) * 1000L) }
                val added = db.withTransaction {
                    library.importVideos(chunk.map { ImportedVideo(it.videoId, it.title, it.channelId, it.channelName, it.durationSec, it.music, false) })
                    library.importPlaylistItems(playlistId, items)
                }
                done += chunk.size
                result = result.copy(playlistVideosAdded = result.playlistVideosAdded + added)
                onProgress(done, total)
            }
        }

        // Searches; those without a time below the others.
        val oldestSearch = listOfNotNull(dao.oldestSearchAt(), c.searches.values.filter { it > 0 }.minOrNull()).minOrNull() ?: time
        val searchBottom = minOf(oldestSearch - DAY_MS, time - UNDATED_AGE_MS)
        var undatedSearches = 0
        val searches = plan.searches.map { q ->
            val at = c.searches[q] ?: 0L
            q to (if (at > 0) at else searchBottom - (undatedSearches++) * 1000L)
        }
        var searchesAdded = 0
        for (chunk in searches.chunked(BATCH)) {
            if (isStopped()) return result
            db.withTransaction { for ((q, at) in chunk) if (library.importSearch(q, at)) searchesAdded++ }
            done += chunk.size
            result = result.copy(searchesAdded = searchesAdded)
            onProgress(done, total)
        }
        return result
    }

    companion object {
        /** Rows per transaction. */
        const val BATCH = 500
        /** With library sync on, an import adds searches only while the library holds fewer ([planHistory]). */
        const val SYNCED_SEARCHES = 1000
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** Undated imports sit at least this far back: out of the recommendations' 90 days. */
        const val UNDATED_AGE_MS = 400L * DAY_MS
        /**
         * Imported history last watched longer ago than this before the import stays on this
         * phone, out of library sync (local history, SPEC 4; the owner's decision, 25 December 2026).
         */
        const val LOCAL_AFTER_MS = 90L * DAY_MS
    }
}
