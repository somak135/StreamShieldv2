package com.example.offline

import android.content.Context
import android.content.SharedPreferences
import com.example.data.OfflineItemEntity
import com.example.data.OfflineOrigin
import kotlinx.coroutines.delay

/**
 * Volume levelling of the user's own downloaded songs (manual and smart downloads; the owner's
 * "yes" of 28 Dec 2026), as [SongLoudness] does for songs saved for later: each plays at
 * `min(1, 10^(-loudnessDb / 20))` against YouTube Music's target, never louder than it is.
 *
 * The loudness must be known when a song plays, also offline, so each download keeps its own:
 * the song's absolute loudness (LKFS) of the audio format it was saved in, one number per
 * download in SharedPreferences [PREFS] (a small side store, no Room column; it travels with
 * Android's backup of the database it describes, and stray values of deleted downloads are
 * dropped by [prune]). Kept when the download finishes, from NewPipe's own player answer
 * ([SongLoudness.Capture], no extra request), else from one request of our own
 * ([SongLoudness.fetchOwn], only with levelling on). Songs downloaded before this, or whose
 * lookup failed, are looked up once later by [backfill], a few at a time while online.
 *
 * Only songs are levelled ([levels]): audio-only downloads marked as music. Videos, and audio
 * downloads of videos that are not music, always play at volume 1. Any thread.
 */
class DownloadLoudness(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The kept absolute loudness (LKFS) of the download [itemId], or null. */
    fun absoluteLkfs(itemId: String): Double? {
        val key = LKFS + itemId
        return if (prefs.contains(key)) prefs.getFloat(key, 0f).toDouble() else null
    }

    /**
     * The download [item]'s loudness above YouTube Music's target and the volume it plays at;
     * null when it is not levelled ([levels]) or its loudness is not known (volume 1).
     */
    fun levelling(item: OfflineItemEntity): Pair<Double, Float>? {
        if (!levels(item)) return null
        val db = (absoluteLkfs(item.id) ?: return null) - SongLoudness.MUSIC_TARGET_LKFS
        return db to SongLoudness.volumeFor(db)
    }

    /** Keeps [lkfs] for the download [itemId] (replacing an older value or a failed lookup). */
    fun keep(itemId: String, lkfs: Double) {
        if (lkfs.isNaN() || lkfs.isInfinite()) return
        prefs.edit().putFloat(LKFS + itemId, lkfs.toFloat()).remove(MISSED + itemId).apply()
    }

    /** A lookup for [itemId] found nothing at [now]: not asked again for [RETRY_MS]. */
    fun missed(itemId: String, now: Long) {
        prefs.edit().putLong(MISSED + itemId, now).apply()
    }

    /** Drops what is kept for the download [itemId] (deleted). */
    fun forget(itemId: String) {
        prefs.edit().remove(LKFS + itemId).remove(MISSED + itemId).apply()
    }

    /** Drops the values of downloads that are gone ([liveIds]: every download row's id). */
    fun prune(liveIds: Set<String>) {
        val stale = prefs.all.keys.filter { key ->
            val id = when {
                key.startsWith(LKFS) -> key.removePrefix(LKFS)
                key.startsWith(MISSED) -> key.removePrefix(MISSED)
                else -> return@filter false
            }
            id !in liveIds
        }
        if (stale.isEmpty()) return
        val edit = prefs.edit()
        stale.forEach { edit.remove(it) }
        edit.apply()
    }

    /** A finished song download without a kept loudness, not missed in the last [RETRY_MS]. */
    fun wanted(item: OfflineItemEntity, now: Long): Boolean {
        if (!levels(item) || !item.isDone || absoluteLkfs(item.id) != null) return false
        val missedAt = prefs.getLong(MISSED + item.id, 0L)
        return missedAt <= 0L || now - missedAt >= RETRY_MS || missedAt > now
    }

    /** What one [backfill] did: songs asked about, and how many of them got a loudness. */
    data class Run(val asked: Int, val found: Int, val stoppedOffline: Boolean)

    /**
     * Looks up the loudness of at most [max] downloaded songs that lack it ([wanted]), newest
     * downloads first, one at a time [gapMs] apart. [lookup] is one player request (blocking, null
     * on any failure). A failure while [online] says the network is gone ends the run without
     * marking that song (it is asked again next time); other failures are [missed].
     */
    suspend fun backfill(
        items: List<OfflineItemEntity>,
        max: Int,
        gapMs: Long,
        online: () -> Boolean,
        now: () -> Long,
        lookup: (String) -> SongLoudness.Reading?
    ): Run {
        val start = now()
        val todo = items.filter { wanted(it, start) }
            .sortedByDescending { it.completedAt }
            .take(max.coerceAtLeast(0))
        var asked = 0
        var found = 0
        for ((i, item) in todo.withIndex()) {
            if (!online()) return Run(asked, found, stoppedOffline = true)
            if (i > 0) delay(gapMs)
            asked++
            val lkfs = lookup(item.videoId)?.absoluteLkfs(itagOf(item))
            if (lkfs != null) {
                keep(item.id, lkfs)
                found++
            } else {
                if (!online()) return Run(asked, found, stoppedOffline = true)
                missed(item.id, now())
            }
        }
        return Run(asked, found, stoppedOffline = false)
    }

    companion object {
        /** SharedPreferences file of the kept values. */
        const val PREFS = "song_loudness"
        private const val LKFS = "l:"
        private const val MISSED = "m:"

        /** A lookup that found nothing is tried again after a week. */
        const val RETRY_MS = 7L * 24 * 60 * 60 * 1000

        /** Songs looked up in one [backfill] on Wi-Fi, and on mobile data (~33 KB each). */
        const val BACKFILL_WIFI = 30
        const val BACKFILL_MOBILE = 10

        /** Between two lookups of one [backfill]. */
        const val BACKFILL_GAP_MS = 2_000L

        /** At most one [backfill] this often while the app runs; the first a minute after start. */
        const val BACKFILL_EVERY_MS = 60L * 60 * 1000
        const val BACKFILL_FIRST_DELAY_MS = 60_000L

        /**
         * Whether the download [item] is a song the app's player levels: audio only and marked
         * as music, a download of the user's own or a smart download (songs saved for later are
         * [UpNextCache]'s). Videos are never levelled.
         */
        fun levels(item: OfflineItemEntity): Boolean =
            item.audioOnly && item.isMusic &&
                (item.origin == OfflineOrigin.MANUAL.name || item.origin == OfflineOrigin.SMART.name)

        /**
         * The audio format a finished download was saved in, from its type: AAC (itag 140) in an
         * .m4a, Opus (itag 251) in a .webm, .opus or .ogg; null when unknown (then the video's
         * loudness is used). Only for downloads made before their loudness was kept with them.
         */
        fun itagOf(item: OfflineItemEntity): Int? {
            val mime = item.mimeType.lowercase()
            return when {
                mime.contains("mp4") || mime.contains("m4a") -> 140
                mime.contains("webm") || mime.contains("ogg") || mime.contains("opus") -> 251
                else -> null
            }
        }
    }
}
