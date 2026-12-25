package com.example.imports

import com.example.data.VideoEntity
import com.example.data.WatchEntryEntity

/** A watched video as an import writes it ([ImportWriter] fills in times for undated ones). */
data class ImportedWatch(
    val videoId: String,
    /** -1: not known. */
    val positionSec: Int,
    val durationSec: Int,
    val watchedFraction: Float,
    val firstWatchedAt: Long,
    val lastWatchedAt: Long,
    val playCount: Int,
    val isMusic: Boolean,
    /** False: the source has no viewing time; [lastWatchedAt] is a place at the bottom of History. */
    val dated: Boolean
)

/** What an import knows of a video's details (blank / 0: not known). */
data class ImportedVideo(
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    val isMusic: Boolean,
    val isShort: Boolean
)

/**
 * How an import meets the library (the owner's rules, December 2026): what is already there wins,
 * the import only adds, and importing the same file again changes nothing.
 */
object ImportMerge {
    /** Takeout and NewPipe without a position: a video that was watched. */
    const val WATCHED = 0.95f

    /**
     * The entry after merging [new] into [old] ([old] itself when nothing changes).
     * - A new entry takes the import as it is.
     * - An existing entry never goes backwards: its last-watched time and position change only
     *   for a dated viewing newer than its own (the position only when the import knows one);
     *   plays and the furthest point only grow; the first time only moves earlier; an undated
     *   import never changes its times.
     */
    fun watch(old: WatchEntryEntity?, new: ImportedWatch): WatchEntryEntity {
        if (old == null) {
            return WatchEntryEntity(
                videoId = new.videoId,
                positionSec = new.positionSec.coerceAtLeast(0),
                durationSec = new.durationSec.coerceAtLeast(0),
                watchedFraction = new.watchedFraction.coerceIn(0f, 1f),
                firstWatchedAt = new.firstWatchedAt,
                lastWatchedAt = new.lastWatchedAt,
                playCount = new.playCount.coerceAtLeast(1),
                isMusic = new.isMusic
            )
        }
        val newer = new.dated && new.lastWatchedAt > old.lastWatchedAt
        val first = if (!new.dated) old.firstWatchedAt
        else listOf(old.firstWatchedAt, new.firstWatchedAt).filter { it > 0 }.minOrNull() ?: 0L
        val merged = WatchEntryEntity(
            videoId = old.videoId,
            positionSec = if (newer && new.positionSec >= 0) new.positionSec else old.positionSec,
            durationSec = if (old.durationSec > 0) old.durationSec else new.durationSec.coerceAtLeast(0),
            watchedFraction = maxOf(old.watchedFraction, new.watchedFraction.coerceIn(0f, 1f)),
            firstWatchedAt = first,
            lastWatchedAt = if (newer) new.lastWatchedAt else old.lastWatchedAt,
            playCount = maxOf(old.playCount, new.playCount),
            isMusic = old.isMusic || new.isMusic
        )
        return if (merged == old) old else merged
    }

    /**
     * The video's row after an import ([old] itself when nothing changes, null when there is no
     * row and nothing to say). Only blanks are filled: a title the app has (from the video page,
     * a feed or another device) is never replaced by an imported one. A new row's `updatedAt` is 0,
     * so any title arriving later through sync counts as newer than the imported one.
     */
    fun video(old: VideoEntity?, new: ImportedVideo): VideoEntity? {
        val title = new.title.trim().takeUnless { it == "YouTube" || it == "YouTube Music" }.orEmpty()
        if (old == null) {
            if (title.isEmpty() && new.channelId.isEmpty() && new.channelName.isEmpty() && new.durationSec <= 0 && !new.isMusic && !new.isShort) return null
            return VideoEntity(
                videoId = new.videoId, title = title, channelId = new.channelId, channelName = new.channelName.trim(),
                durationSec = new.durationSec.coerceAtLeast(0), viewCount = 0L, isMusic = new.isMusic, updatedAt = 0L,
                isShort = new.isShort
            )
        }
        val merged = old.copy(
            title = old.title.ifBlank { title },
            channelId = old.channelId.ifBlank { new.channelId },
            channelName = old.channelName.ifBlank { new.channelName.trim() },
            durationSec = if (old.durationSec > 0) old.durationSec else new.durationSec.coerceAtLeast(0),
            isMusic = old.isMusic || new.isMusic,
            isShort = old.isShort || new.isShort
        )
        return if (merged == old) old else merged
    }
}

/**
 * How much history an import may add while library sync is on. A device's snapshot (SPEC 4) holds
 * its whole library in at most four parts of 1.5 MB sealed; a library that does not fit is never
 * snapshotted, so the post box keeps every delta until its 50 MB space is full and sync stops
 * (SPEC 5, `space_full`). A watch record seals to about 85-110 characters (measured December
 * 2026 on generated titles; ImportSyncTest measures it again), so four parts carry 55,000-70,000;
 * [RECORDS] keeps well below that for long and non-Latin titles and for the library to grow.
 * Without sync there is no limit.
 */
object SyncBudget {
    const val RECORDS = 30_000

    /** New watched videos the import may add: null without sync (no limit). */
    fun historyAllowance(syncOn: Boolean, librarySize: Int, otherNewRecords: Int, budget: Int = RECORDS): Int? =
        if (!syncOn) null else (budget - librarySize - otherNewRecords).coerceAtLeast(0)
}
