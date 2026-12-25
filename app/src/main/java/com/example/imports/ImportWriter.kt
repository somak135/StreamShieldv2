package com.example.imports

import androidx.room.withTransaction
import com.example.data.BuiltInPlaylist
import com.example.data.LibraryRepository
import com.example.data.StreamShieldDatabase

/**
 * Writes what an [ImportCollector] gathered into the library, in transactions of [BATCH] rows, so
 * a large import neither holds the database for long (playback keeps writing its progress) nor
 * keeps much in memory; each batch is complete on its own, so an import that is stopped keeps
 * what it wrote and running it again adds the rest. Every write goes through [LibraryRepository]
 * (built with the sync engine's recorder): each changed row is recorded for library sync, and
 * rows the import does not change are not touched.
 *
 * Watched videos without a viewing time (LibreTube, the old Takeout history, Takeout HTML in a
 * language whose dates are not read) go below everything in History (the owner's choice): one
 * second apart in the file's order, from a day before the oldest entry, at the latest 400 days ago
 * (out of the 90 days the recommendations look at).
 */
class ImportWriter(
    private val db: StreamShieldDatabase,
    private val library: LibraryRepository,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val dao = db.libraryDao()

    /** The watched videos an import writes (newest first), and how many stay out so that sync keeps working ([SyncBudget]). */
    class HistoryPlan(val kept: List<ImportCollector.HistoryAgg>, val leftOut: Int)

    suspend fun planHistory(c: ImportCollector, syncOn: Boolean, budget: Int = SyncBudget.RECORDS): HistoryPlan {
        val ordered = c.history.values.sortedWith(
            compareBy<ImportCollector.HistoryAgg>({ !it.dated }, { -it.last }, { it.undatedOrder })
        )
        if (!syncOn) return HistoryPlan(ordered, 0)
        val existing = HashSet<String>()
        for (chunk in ordered.map { it.videoId }.chunked(BATCH)) existing += dao.watchedIdsAmong(chunk)
        val others = c.subscriptions.size + c.playlists.values.sumOf { it.items.size } + c.searches.size
        var allowance = SyncBudget.historyAllowance(true, dao.syncedRowCount(), others, budget) ?: Int.MAX_VALUE
        val kept = ArrayList<ImportCollector.HistoryAgg>(ordered.size)
        var leftOut = 0
        for (h in ordered) {
            when {
                h.videoId in existing -> kept += h
                allowance > 0 -> { kept += h; allowance-- }
                else -> leftOut++
            }
        }
        return HistoryPlan(kept, leftOut)
    }

    /**
     * Writes [c] (history as [plan] says). [onProgress] hears (done, total) after each batch;
     * [isStopped] is asked between batches (true: stop, keeping what was written).
     */
    suspend fun write(
        c: ImportCollector,
        plan: HistoryPlan,
        onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> },
        isStopped: () -> Boolean = { false }
    ): ImportResult {
        val total = c.subscriptions.size + plan.kept.size + c.playlists.values.sumOf { it.items.size } + c.searches.size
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
            val (added, updated) = db.withTransaction {
                library.importVideos(videos)
                library.importWatches(watches)
            }
            done += chunk.size
            result = result.copy(historyAdded = result.historyAdded + added, historyUpdated = result.historyUpdated + updated)
            onProgress(done, total)
        }

        // Playlists, each in its own order after what it holds.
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
                val added = db.withTransaction {
                    library.importVideos(chunk.map { ImportedVideo(it.videoId, it.title, it.channelId, it.channelName, it.durationSec, it.music, false) })
                    library.importPlaylistItems(playlistId, chunk.map { it.videoId to it.addedAt })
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
        val searches = c.searches.entries.sortedByDescending { it.value }.map { (q, at) ->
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
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** Undated imports sit at least this far back: out of the recommendations' 90 days. */
        const val UNDATED_AGE_MS = 400L * DAY_MS
    }
}
