package com.example.sync

import androidx.room.withTransaction
import com.example.data.BuiltInPlaylist
import com.example.data.FeedbackEntity
import com.example.data.FeedbackType
import com.example.data.PlaylistEntity
import com.example.data.PlaylistItemEntity
import com.example.data.PlaylistKind
import com.example.data.SearchHistoryEntity
import com.example.data.StreamShieldDatabase
import com.example.data.SubscriptionEntity
import com.example.data.VideoEntity
import com.example.data.WatchEntryEntity
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.TreeMap

/**
 * The library as sync sees it: records read back from the library tables, merged records
 * written into them (SPEC 4 "Apply", without counting as local changes), the local change
 * marks the [SyncRecorder] makes, the marks of a device that joins, and snapshots.
 *
 * Invariant: for every row of `sync_records`, reading the record back from the tables (plus the
 * row's `extra`) gives that version's content. Applying keeps it by storing in `extra` the exact
 * values the tables cannot hold (a fraction of a second, a title the table keeps from before);
 * a local change drops them and makes a new version. A row whose table row appeared or vanished
 * without a new version (a write that was not recorded) gets one at the next push or snapshot.
 *
 * [onWatchCleared] hears, after the transaction, that a `clear` of the watch history from
 * another device was applied (its `u`): the app then forgets what its own Clear history also
 * forgets outside the library (the For you and Music logs, Home's topics).
 *
 * Local history (SPEC 4; [WatchEntryEntity.localOnly]: imported history more than 90 days old)
 * is invisible here: the sources leave it out, so no record is read, made, marked for a join or
 * put in a snapshot for it, and the recorder makes none ([recordLocal], [recordWatches]). Second
 * invariant: a local row never has a `watch` version in `sync_records` (the import and a
 * restore make a row local only without one). A watch record arriving for it ends it first
 * ([applyOne]): the row is then an ordinary one without a version, merged as such. A `clear`
 * removes it when its `u` is above both the row's own `l` and [WatchEntryEntity.localSince] (the
 * time its version would have carried: see [localHistoryVersion]), as it would remove the row
 * had it synced ([cover]).
 */
internal class SyncLibrary(
    private val db: StreamShieldDatabase,
    private val selfId: () -> String,
    private val now: () -> Long,
    private val random: SecureRandom,
    private val onWatchCleared: (before: Long) -> Unit = {}
) {
    private val lib = db.libraryDao()
    private val sync = db.syncDao()

    /** A table-backed live record now, and its own time (`l`, `at`, ...) for a first version. */
    class Live(val body: Map<String, Any?>, val ownTime: Long)

    // ---- where table rows come from ---------------------------------------------------------

    /** Library rows by key: live queries ([DbSource]) or everything loaded at once ([BulkSource]). */
    interface Source {
        suspend fun watchEntry(id: String): WatchEntryEntity?
        suspend fun video(id: String): VideoEntity?
        suspend fun heard(id: String): List<SyncHeardEntity>
        suspend fun ownHeard(id: String): Int
        suspend fun subscription(id: String): SubscriptionEntity?
        suspend fun feedback(target: String, type: String): FeedbackEntity?
        suspend fun search(query: String): SearchHistoryEntity?
        suspend fun playlist(localId: Long): PlaylistEntity?
        suspend fun builtInPlaylist(name: String): PlaylistEntity?
        suspend fun localIdFor(syncId: String): Long?
        suspend fun playlistItem(playlistId: Long, videoId: String): PlaylistItemEntity?
    }

    private inner class DbSource : Source {
        private var own: Map<String, Int>? = null
        // Local history is not part of sync (see the class).
        override suspend fun watchEntry(id: String) = lib.getWatchEntry(id)?.takeUnless { it.localOnly }
        override suspend fun video(id: String) = lib.getVideo(id)
        override suspend fun heard(id: String) = sync.heardFor(id)
        override suspend fun ownHeard(id: String): Int {
            val totals = own ?: sync.ownListenedTotals().associate { it.videoId to it.listenedSec }.also { own = it }
            return totals[id] ?: 0
        }
        override suspend fun subscription(id: String) = lib.getSubscription(id)
        override suspend fun feedback(target: String, type: String) = sync.feedback(target, type)
        override suspend fun search(query: String) = lib.getSearch(query)
        override suspend fun playlist(localId: Long) = lib.getPlaylist(localId)
        override suspend fun builtInPlaylist(name: String) = lib.getBuiltInPlaylist(name)
        override suspend fun localIdFor(syncId: String) = sync.localIdFor(syncId)
        override suspend fun playlistItem(playlistId: Long, videoId: String) = sync.playlistItem(playlistId, videoId)
    }

    private class BulkSource(
        val watch: Map<String, WatchEntryEntity>,
        val videos: Map<String, VideoEntity>,
        val heardBy: Map<String, List<SyncHeardEntity>>,
        val own: Map<String, Int>,
        val subs: Map<String, SubscriptionEntity>,
        val feedbacks: Map<String, FeedbackEntity>,
        val searches: Map<String, SearchHistoryEntity>,
        val playlists: Map<Long, PlaylistEntity>,
        val ids: HashMap<String, Long>,
        val items: Map<Pair<Long, String>, PlaylistItemEntity>
    ) : Source {
        override suspend fun watchEntry(id: String) = watch[id]
        override suspend fun video(id: String) = videos[id]
        override suspend fun heard(id: String) = heardBy[id].orEmpty()
        override suspend fun ownHeard(id: String) = own[id] ?: 0
        override suspend fun subscription(id: String) = subs[id]
        override suspend fun feedback(target: String, type: String) = feedbacks[SyncRecord.fbKey(type, target)]
        override suspend fun search(query: String) = searches[query]
        override suspend fun playlist(localId: Long) = playlists[localId]
        override suspend fun builtInPlaylist(name: String) = playlists.values.firstOrNull { it.builtIn == name }
        override suspend fun localIdFor(syncId: String) = ids[syncId]
        override suspend fun playlistItem(playlistId: Long, videoId: String) = items[playlistId to videoId]
    }

    private suspend fun bulkSource(): BulkSource {
        val ids = HashMap<String, Long>()
        sync.allPlaylistIds().forEach { ids[it.syncId] = it.localId }
        return BulkSource(
            // Local history is not part of sync (see the class); not even loaded.
            watch = lib.syncedWatchEntries().associateBy { it.videoId },
            videos = lib.allVideos().associateBy { it.videoId },
            heardBy = sync.allHeard().groupBy { it.videoId },
            own = sync.ownListenedTotals().associate { it.videoId to it.listenedSec },
            subs = lib.allSubscriptions().associateBy { it.channelId },
            feedbacks = lib.allFeedback().associateBy { SyncRecord.fbKey(it.type, it.targetId) },
            searches = lib.allSearches().associateBy { it.query },
            playlists = lib.allPlaylists().associateBy { it.id },
            ids = ids,
            items = lib.allPlaylistItems().associateBy { it.playlistId to it.videoId }
        )
    }

    /** Per apply or push: caches what does not change meanwhile. */
    inner class Session(val src: Source) {
        private val clears = HashMap<String, Long>()
        val touchedPlaylists = HashSet<Long>()
        /** `u` of the newest watch `clear` applied in this session, or Long.MIN_VALUE. */
        var watchClearedBefore = Long.MIN_VALUE

        /** `u` of the live `clear` record of [type], or Long.MIN_VALUE. */
        suspend fun clearU(type: String): Long = clears.getOrPut(type) { clearRowU(type) }

        fun setClear(type: String, u: Long) {
            clears[type] = u
        }
    }

    private suspend fun clearRowU(type: String): Long = sync.get(SyncTypes.CLEAR, type)?.takeIf { !it.x }?.u ?: Long.MIN_VALUE

    // ---- reading records back -----------------------------------------------------------------

    private suspend fun resolvePlaylist(syncId: String, src: Source): Long? =
        if (syncId in SyncTypes.BUILT_IN_PLAYLISTS) {
            src.builtInPlaylist(syncId)?.id
        } else {
            src.localIdFor(syncId)?.takeIf { id -> src.playlist(id)?.let { it.builtIn == null } == true }
        }

    /** True for records kept whole in `extra` because no table holds them (see [SyncRecordEntity]). */
    private suspend fun isDetached(t: String, k: String, src: Source): Boolean = when (t) {
        SyncTypes.WATCH, SyncTypes.SUB, SyncTypes.SEARCH -> false
        SyncTypes.FB -> SyncRecord.splitFbKey(k)?.let { it.first !in FEEDBACK_TYPES } ?: true
        SyncTypes.PL -> k in SyncTypes.BUILT_IN_PLAYLISTS
        SyncTypes.PLI -> SyncRecord.splitPliKey(k)?.let { resolvePlaylist(it.first, src) == null } ?: true
        else -> true
    }

    /** The live record's body from the tables, or null if its table row is missing. */
    private suspend fun liveBody(t: String, k: String, extra: Map<String, Any?>, src: Source): Live? {
        val table: Map<String, Any?>
        val own: Long
        when (t) {
            SyncTypes.WATCH -> {
                val w = src.watchEntry(k) ?: return null
                val heardBefore = SyncJson.long(extra[HEARD_BEFORE]) ?: 0L
                table = watchFields(w, src.video(k), src.heard(k), src.ownHeard(k) - heardBefore, counts(extra["plays"]))
                own = w.lastWatchedAt
            }
            SyncTypes.SUB -> {
                val s = src.subscription(k) ?: return null
                table = mapOf("name" to s.name, "at" to s.subscribedAt)
                own = s.subscribedAt
            }
            SyncTypes.FB -> {
                val (type, target) = SyncRecord.splitFbKey(k) ?: return null
                val f = src.feedback(target, type) ?: return null
                table = mapOf("tt" to f.targetType.lowercase(Locale.ROOT), "at" to f.at)
                own = f.at
            }
            SyncTypes.PL -> {
                val id = src.localIdFor(k) ?: return null
                val p = src.playlist(id)?.takeIf { it.builtIn == null } ?: return null
                table = mapOf("name" to p.name, "kind" to p.kind, "at" to p.createdAt)
                own = p.createdAt
            }
            SyncTypes.PLI -> {
                val (playlistId, videoId) = SyncRecord.splitPliKey(k) ?: return null
                val local = resolvePlaylist(playlistId, src) ?: return null
                val item = src.playlistItem(local, videoId) ?: return null
                val v = src.video(videoId)
                table = withShort(
                    mapOf(
                        "pos" to item.position.toLong(), "at" to item.addedAt,
                        "ti" to (v?.title ?: ""), "ci" to (v?.channelId ?: ""), "cn" to (v?.channelName ?: ""),
                        "n" to (v?.durationSec ?: 0).toLong(), "m" to (v?.isMusic == true)
                    ),
                    v
                )
                own = item.addedAt
            }
            SyncTypes.SEARCH -> {
                val q = src.search(k) ?: return null
                table = mapOf("at" to q.lastUsedAt)
                own = q.lastUsedAt
            }
            else -> return null
        }
        val known = SyncTypes.FIELDS[t].orEmpty()
        val body = LinkedHashMap<String, Any?>()
        for ((key, value) in extra) if (key !in LOCAL_KEYS && (key !in known || isLegacyFlag(t, key, value))) body[key] = value
        body.putAll(table)
        (extra[EXACT] as? Map<*, *>)?.forEach { (key, value) ->
            if (key !is String || key !in known) return@forEach
            // A flag's exact value says whether the version has it (true) or not (false).
            if (SyncTypes.isFlag(t, key)) {
                if (value == true) body[key] = true else body.remove(key)
            } else {
                body[key] = value
            }
        }
        return Live(body, own)
    }

    /** [table] plus `short` when the video's row marks it as a Short (SPEC 3: written only when true). */
    private fun withShort(table: Map<String, Any?>, v: VideoEntity?): Map<String, Any?> =
        if (v?.isShort == true) table + ("short" to true) else table

    /** A watch's fields from the tables; [ownHeard] is this device's listening since the video was last removed. */
    private fun watchFields(
        w: WatchEntryEntity,
        v: VideoEntity?,
        heard: List<SyncHeardEntity>,
        ownHeard: Long,
        otherPlays: Map<String, Long>
    ): Map<String, Any?> {
        val self = selfId()
        val others = otherPlays.filterKeys { it != self }
        val plays = TreeMap(others)
        val ownPlays = w.playCount - others.values.sum()
        if (ownPlays > 0) plays[self] = ownPlays
        val heardMap = TreeMap<String, Long>()
        for (h in heard) if (h.deviceId != self) heardMap[h.deviceId] = h.sec.toLong()
        if (ownHeard > 0) heardMap[self] = ownHeard
        return withShort(
            mapOf(
                "p" to w.positionSec.toLong(), "n" to w.durationSec.toLong(),
                // Float → its shortest text → Double: 0.6f reads back as 0.6, not 0.6000000238.
                "f" to w.watchedFraction.toString().toDouble(),
                "f0" to w.firstWatchedAt, "l" to w.lastWatchedAt, "m" to w.isMusic,
                "plays" to plays, "heard" to heardMap,
                "ti" to (v?.title ?: ""), "ci" to (v?.channelId ?: ""), "cn" to (v?.channelName ?: "")
            ),
            v
        )
    }

    /** The record as this device holds it now; null when nothing at all is known of it. */
    private suspend fun read(t: String, k: String, row: SyncRecordEntity?, src: Source): SyncRecord? {
        val extra = parseExtra(row?.extra)
        if (isDetached(t, k, src)) {
            row ?: return null
            return SyncRecord(t, k, row.u, row.d, row.x, sendable(extra))
        }
        val live = liveBody(t, k, extra, src)
        if (live == null) {
            row ?: return null
            return SyncRecord(t, k, row.u, row.d, true, if (row.x) sendable(extra) else emptyMap())
        }
        return SyncRecord(t, k, row?.u ?: live.ownTime, row?.d ?: selfId(), false, live.body)
    }

    // ---- applying merged records --------------------------------------------------------------

    /** Merges [records] (from one batch or snapshot part) into the library; returns how many changed it. */
    suspend fun apply(records: List<SyncRecord>): Int {
        var cleared = Long.MIN_VALUE
        var watches = 0
        val changed = db.withTransaction {
            ensureBuiltIns()
            val s = Session(DbSource())
            var changed = 0
            watches = 0
            for (r in records) {
                if (!applyOne(r, s)) continue
                changed++
                if (r.t == SyncTypes.WATCH || (r.t == SyncTypes.CLEAR && r.k == SyncTypes.WATCH)) watches++
            }
            for (playlist in s.touchedPlaylists) normalizeOrder(playlist)
            cleared = s.watchClearedBefore
            changed
        }
        if (watches > 0) watchesApplied.addAndGet(watches)
        if (cleared != Long.MIN_VALUE) onWatchCleared(cleared)
        return changed
    }

    /** Watch records (and watch history clears) from other devices that changed the library, counted since the last [takeWatchesApplied]. */
    private val watchesApplied = java.util.concurrent.atomic.AtomicInteger()

    /** How many watch records [apply] brought in since the last call, and starts counting again. */
    fun takeWatchesApplied(): Int = watchesApplied.getAndSet(0)

    private suspend fun applyOne(raw: SyncRecord, s: Session): Boolean {
        val inc = normalize(raw)
        if (inc.t == SyncTypes.CLEAR) return applyClear(inc, s)
        if (inc.t in SyncTypes.CLEARABLE && inc.u < s.clearU(inc.t)) return false // cleared since
        val row = sync.get(inc.t, inc.k)
        // A watch record for a video of local history: it becomes an ordinary row without a
        // version (SPEC 4), merged as one (its own time, this device's plays, the larger `f`).
        // One primary-key update, which matches nothing in a library without local history.
        if (inc.t == SyncTypes.WATCH && row == null) lib.endLocalHistory(inc.k)
        val local = read(inc.t, inc.k, row, s.src)
        val merged = SyncMerge.merge(local, inc)
        // The post box has `inc`; it has the local version too unless that is still to be sent.
        val dirty = merged != inc && (if (row == null) local != null else row.dirty)
        if (row != null && merged == local) {
            if (row.dirty != dirty) sync.upsert(row.copy(dirty = dirty))
            return false
        }
        store(merged, dirty, s)
        return true
    }

    private suspend fun applyClear(inc: SyncRecord, s: Session): Boolean {
        val row = sync.get(SyncTypes.CLEAR, inc.k)
        val local = row?.let { SyncRecord(SyncTypes.CLEAR, inc.k, it.u, it.d, it.x, parseExtra(it.extra)) }
        val merged = SyncMerge.merge(local, inc)
        val dirty = merged != inc && (row?.dirty ?: false)
        if (row != null && merged == local) {
            if (row.dirty != dirty) sync.upsert(row.copy(dirty = dirty))
            return false
        }
        sync.upsert(SyncRecordEntity(SyncTypes.CLEAR, inc.k, merged.u, merged.d, merged.x, dirty, encodeExtra(merged.body)))
        val u = if (merged.x) Long.MIN_VALUE else merged.u
        s.setClear(inc.k, u)
        if (!merged.x && inc.k in SyncTypes.CLEARABLE) cover(inc.k, merged.u, s)
        return true
    }

    /**
     * Removes every record of [type] older than a clear at [clearU] (SPEC 3, `clear`). A watch
     * clear from another device does here what this device's own Clear history does, for the
     * time before it: this device's plays (so a later watch's `heard` counts from the clear, not
     * from before it, SPEC 3) and the old history table go too, and [onWatchCleared] tells the
     * app to forget its logs.
     *
     * Local history goes when the clear is newer than both its own time and the time its version
     * would have carried ([WatchEntryEntity.localSince]): as an ordinary row, a clear made before
     * a syncing phone imported it (arriving late, or brought back when the phone joins again)
     * leaves it.
     */
    private suspend fun cover(type: String, clearU: Long, s: Session) {
        val rows = sync.ofType(type)
        val versioned = rows.mapTo(HashSet()) { it.key }
        for (row in rows) {
            if (row.u >= clearU) continue
            if (!row.x) removeLive(SyncRecord.tombstone(type, row.key, row.u, row.d), s)
            sync.delete(type, row.key)
        }
        // Rows never versioned count with their own time.
        when (type) {
            SyncTypes.WATCH -> {
                // Local history in one statement (it can be tens of thousands of rows); it has no
                // versions, so no other device's plays (`sync_heard`) either.
                lib.deleteLocalHistoryBefore(clearU)
                lib.syncedWatchEntries().forEach {
                    if (it.videoId !in versioned && it.lastWatchedAt < clearU) {
                        lib.deleteWatchEntry(it.videoId)
                        sync.deleteHeard(it.videoId)
                    }
                }
                sync.deletePlaysBefore(clearU)
                sync.deleteOldHistoryBefore(clearU)
                s.watchClearedBefore = maxOf(s.watchClearedBefore, clearU)
            }
            SyncTypes.SEARCH -> lib.allSearches().forEach {
                if (it.query !in versioned && it.lastUsedAt < clearU) lib.deleteSearch(it.query)
            }
        }
    }

    /** Writes [rec] into the tables (not as a local change) and stores its version. */
    private suspend fun store(rec: SyncRecord, dirty: Boolean, s: Session) {
        val extra: Map<String, Any?> = when {
            isDetached(rec.t, rec.k, s.src) -> rec.body
            rec.x -> {
                removeLive(rec, s)
                if (rec.t == SyncTypes.WATCH) withHeardBefore(rec.body, s.src.ownHeard(rec.k).toLong()) else rec.body
            }
            else -> {
                writeLive(rec, s)
                extraFor(rec, s)
            }
        }
        sync.upsert(SyncRecordEntity(rec.t, rec.k, rec.u, rec.d, rec.x, dirty, encodeExtra(extra)))
        if (rec.t == SyncTypes.PL && !rec.x && rec.k !in SyncTypes.BUILT_IN_PLAYLISTS) unstash(rec.k, s)
    }

    /** What the row keeps besides the tables: unknown fields, others' plays, exact values (see [SyncRecordEntity]). */
    private suspend fun extraFor(rec: SyncRecord, s: Session): Map<String, Any?> {
        val base = LinkedHashMap<String, Any?>(rec.unknownFields())
        // This device's own keys are never taken from another device.
        LOCAL_KEYS.forEach { base.remove(it) }
        if (rec.t == SyncTypes.WATCH) {
            val self = selfId()
            val others = rec.counts("plays").filterKeys { it != self }
            if (others.isNotEmpty()) base["plays"] = TreeMap(others)
            // Listening from before the video was last removed stays left out of `heard` (SPEC 3).
            sync.get(rec.t, rec.k)?.let { parseExtra(it.extra)[HEARD_BEFORE] }?.let { base[HEARD_BEFORE] = it }
        }
        val back = liveBody(rec.t, rec.k, base, s.src)?.body ?: return base
        val exact = TreeMap<String, Any?>()
        for (field in SyncTypes.FIELDS[rec.t].orEmpty()) {
            if (SyncTypes.isFlag(rec.t, field)) {
                // Absent in the version but set on the video's row (or the other way): kept as false (true).
                val has = rec.body[field] == true
                if (has != (back[field] == true)) exact[field] = has
            } else if (field in rec.body && SyncJson.canonical(rec.body[field]) != SyncJson.canonical(back[field])) {
                exact[field] = rec.body[field]
            }
        }
        if (exact.isNotEmpty()) base[EXACT] = exact
        return base
    }

    private suspend fun writeLive(rec: SyncRecord, s: Session) {
        when (rec.t) {
            SyncTypes.WATCH -> {
                rememberVideo(rec.k, rec.str("ti"), rec.str("ci"), rec.str("cn"), int(rec.long("n")), rec.bool("m"), rec.bool("short"), rec.u, rec.id, s)
                val plays = rec.counts("plays")
                lib.upsertWatchEntry(
                    WatchEntryEntity(
                        videoId = rec.k,
                        positionSec = int(rec.long("p")).coerceAtLeast(0),
                        durationSec = int(rec.long("n")).coerceAtLeast(0),
                        watchedFraction = rec.double("f").toFloat().coerceIn(0f, 1f),
                        firstWatchedAt = rec.long("f0"),
                        lastWatchedAt = rec.long("l"),
                        playCount = int(plays.values.sum()),
                        isMusic = rec.bool("m")
                    )
                )
                val before = sync.heardFor(rec.k).associateBy { it.deviceId }
                sync.deleteHeard(rec.k)
                val self = selfId()
                val duration = int(rec.long("n"))
                // When a device's seconds grew (local only, for the learned ranking): the record's
                // last-watched time; unchanged seconds keep their time.
                val grewAt = rec.long("l").takeIf { it > 0 } ?: rec.u
                sync.insertHeard(rec.counts("heard").filter { it.key != self }.map {
                    val sec = int(it.value)
                    val old = before[it.key]
                    SyncHeardEntity(rec.k, it.key, sec, duration, if (old != null && sec <= old.sec) old.at else grewAt)
                })
            }
            SyncTypes.SUB -> {
                if (lib.getSubscription(rec.k) != null) {
                    sync.updateSubscription(rec.k, rec.str("name"), rec.long("at"))
                } else {
                    lib.insertSubscription(SubscriptionEntity(rec.k, rec.str("name"), rec.long("at"), lastRefreshedAt = 0L, stale = false))
                }
            }
            SyncTypes.FB -> {
                val (type, target) = SyncRecord.splitFbKey(rec.k) ?: return
                val targetType = rec.str("tt").uppercase(Locale.ROOT).ifBlank {
                    if (type == FeedbackType.HIDE_CHANNEL.name) "CHANNEL" else "VIDEO"
                }
                lib.insertFeedback(FeedbackEntity(target, type, targetType, rec.long("at")))
            }
            SyncTypes.PL -> {
                val kind = rec.str("kind").takeIf { k -> PlaylistKind.values().any { it.name == k } } ?: PlaylistKind.VIDEO.name
                val existing = sync.localIdFor(rec.k)?.takeIf { id -> lib.getPlaylist(id)?.let { it.builtIn == null } == true }
                if (existing != null) {
                    sync.updatePlaylist(existing, rec.str("name"), kind, rec.long("at"))
                } else {
                    sync.deletePlaylistIdsFor(rec.k)
                    val id = lib.insertPlaylist(PlaylistEntity(name = rec.str("name"), kind = kind, builtIn = null, createdAt = rec.long("at")))
                    sync.insertPlaylistId(SyncPlaylistIdEntity(id, rec.k))
                }
            }
            SyncTypes.PLI -> {
                val (playlistId, videoId) = SyncRecord.splitPliKey(rec.k) ?: return
                val local = resolvePlaylist(playlistId, s.src) ?: return
                rememberVideo(videoId, rec.str("ti"), rec.str("ci"), rec.str("cn"), int(rec.long("n")), rec.bool("m"), rec.bool("short"), rec.u, rec.id, s)
                val pos = rec.double("pos")
                // A whole number is the position itself; anything else is ordered by normalizeOrder.
                val position = if (pos == Math.rint(pos) && pos >= Int.MIN_VALUE && pos <= Int.MAX_VALUE) pos.toInt() else 0
                sync.upsertPlaylistItem(PlaylistItemEntity(local, videoId, position, rec.long("at")))
                s.touchedPlaylists += local
            }
            SyncTypes.SEARCH -> lib.upsertSearch(SearchHistoryEntity(rec.k, rec.long("at")))
        }
    }

    private suspend fun removeLive(rec: SyncRecord, s: Session) {
        when (rec.t) {
            SyncTypes.WATCH -> {
                lib.deleteWatchEntry(rec.k)
                sync.deleteHeard(rec.k)
            }
            SyncTypes.SUB -> lib.unsubscribe(rec.k)
            SyncTypes.FB -> SyncRecord.splitFbKey(rec.k)?.let { (type, target) -> lib.deleteFeedback(target, type) }
            SyncTypes.PL -> {
                val id = sync.localIdFor(rec.k)
                val p = id?.let { lib.getPlaylist(it) }
                if (id != null && p != null && p.builtIn == null) {
                    stashItems(id, rec.k, s)
                    lib.deletePlaylist(id)
                }
                sync.deletePlaylistIdsFor(rec.k)
            }
            SyncTypes.PLI -> SyncRecord.splitPliKey(rec.k)?.let { (playlistId, videoId) ->
                resolvePlaylist(playlistId, s.src)?.let { lib.removeFromPlaylist(it, videoId) }
            }
            SyncTypes.SEARCH -> lib.deleteSearch(rec.k)
        }
    }

    /** Before a playlist goes: its items keep their content in `extra`, so they can come back with it. */
    private suspend fun stashItems(localId: Long, syncId: String, s: Session) {
        for (item in sync.playlistItems(localId)) {
            val key = SyncRecord.pliKey(syncId, item.videoId)
            val row = sync.get(SyncTypes.PLI, key) ?: continue
            if (row.x) continue
            val rec = read(SyncTypes.PLI, key, row, s.src) ?: continue
            if (!rec.x) sync.upsert(row.copy(extra = encodeExtra(rec.body)))
        }
    }

    /** A playlist is (back) on this device: its kept items return to it. */
    private suspend fun unstash(syncId: String, s: Session) {
        for (row in sync.withKeyPrefix("$syncId|")) {
            if (row.x || row.extra.isEmpty()) continue
            val local = resolvePlaylist(syncId, s.src) ?: return
            val videoId = SyncRecord.splitPliKey(row.key)?.second ?: continue
            if (sync.playlistItem(local, videoId) != null) continue
            store(normalize(SyncRecord(SyncTypes.PLI, row.key, row.u, row.d, false, parseExtra(row.extra))), row.dirty, s)
        }
    }

    /**
     * Keeps a playlist's local whole-number positions in the records' order (`pos`, then `at`).
     * Only needed when some record's `pos` is not a whole number: the items are then numbered
     * 0, 1, 2 ... and each record's own `pos` is kept in its row.
     */
    private suspend fun normalizeOrder(playlistLocalId: Long) {
        val p = lib.getPlaylist(playlistLocalId) ?: return
        val syncId = p.builtIn ?: sync.syncIdFor(playlistLocalId) ?: return
        class Entry(val item: PlaylistItemEntity, val row: SyncRecordEntity?, val exactPos: Double?) {
            val pos: Double get() = exactPos ?: item.position.toDouble()
        }
        val rows = sync.withKeyPrefix("$syncId|").associateBy { it.key }
        val entries = sync.playlistItems(playlistLocalId).map { item ->
            val row = rows[SyncRecord.pliKey(syncId, item.videoId)]
            val exact = row?.let { exactOf(it.extra)["pos"] }?.let { SyncJson.double(it) }
            Entry(item, row, exact)
        }
        if (entries.none { it.exactPos != null }) return
        entries.sortedWith(compareBy<Entry>({ it.pos }, { it.item.addedAt }, { it.item.videoId })).forEachIndexed { i, e ->
            if (e.item.position != i) sync.upsertPlaylistItem(e.item.copy(position = i))
            val row = e.row ?: return@forEachIndexed
            val wanted = if (e.pos == i.toDouble()) null else e.pos
            if (wanted != e.exactPos) sync.upsert(row.copy(extra = withExact(row.extra, "pos", wanted)))
        }
    }

    /**
     * Stores a video's details from an applied record ([except], `t|k`). The video's other
     * records (its watch, its playlist items) read their title, channel, length and music flag
     * from this one row, so what they show is first kept in their rows' exact values: each
     * record keeps its own version's content (a song liked as "Midnight Drive" and watched later
     * as "Midnight Drive (Official Audio)" keeps one title in its `pli` and the other in its
     * `watch`), and no version's content changes without a new `u`.
     *
     * What the library shows (History, playlists read this row) is the newest details: the row's
     * `updatedAt` is the time of the title it shows, and a record made at [madeAt] (its `u`)
     * before it, or without a title, only fills what the row lacks. So the title shown does not
     * depend on the order records arrive in. "YouTube" / "YouTube Music" are page titles from
     * before the real one is known, as for this device's own
     * [com.example.data.LibraryRepository.rememberVideo]: no title. A video marked as a Short
     * ([isShort], a record's `short`) stays one.
     */
    private suspend fun rememberVideo(
        videoId: String,
        title: String,
        channelId: String,
        channelName: String,
        durationSec: Int,
        isMusic: Boolean,
        isShort: Boolean,
        madeAt: Long,
        except: String,
        s: Session
    ) {
        if (videoId.isBlank()) return
        val old = lib.getVideo(videoId)
        val cleanTitle = title.takeUnless { it == "YouTube" || it == "YouTube Music" }.orEmpty()
        val newer = cleanTitle.isNotBlank() && (old == null || madeAt >= old.updatedAt)
        fun pick(value: String, kept: String?): String = if (value.isNotBlank() && (newer || kept.isNullOrBlank())) value else kept.orEmpty()
        val oldDuration = old?.durationSec ?: 0
        val new = VideoEntity(
            videoId = videoId,
            title = pick(cleanTitle, old?.title),
            channelId = pick(channelId, old?.channelId),
            channelName = pick(channelName, old?.channelName),
            durationSec = if (durationSec > 0 && (newer || oldDuration <= 0)) durationSec else oldDuration,
            viewCount = old?.viewCount ?: 0L,
            isMusic = isMusic || old?.isMusic == true,
            updatedAt = if (newer) madeAt else old?.updatedAt ?: 0L,
            isShort = isShort || old?.isShort == true
        )
        if (new == old) return
        // Without a row nothing reads it yet (records write the video before their own row).
        val shown = if (old != null && showsDifferently(old, new)) recordsShowing(videoId, except, s) else emptyList()
        lib.upsertVideo(new)
        for ((row, before) in shown) keepShown(row, before, s)
    }

    /** True if records of the video would read back other details from [new] than from [old]. */
    private fun showsDifferently(old: VideoEntity, new: VideoEntity) =
        old.title != new.title || old.channelId != new.channelId || old.channelName != new.channelName ||
            old.durationSec != new.durationSec || old.isMusic != new.isMusic || old.isShort != new.isShort

    /** The live versions that read [videoId]'s row (its watch and playlist items) but [except], as they read now. */
    private suspend fun recordsShowing(videoId: String, except: String, s: Session): List<Pair<SyncRecordEntity, SyncRecord>> {
        val ids = ArrayList<Pair<String, String>>()
        ids += SyncTypes.WATCH to videoId
        // Each playlist asked by key: playlist_items has no index on videoId alone, and
        // playlists are few while their items (Liked) can be thousands.
        for (p in lib.allPlaylists()) {
            if (sync.playlistItem(p.id, videoId) == null) continue
            val syncId = p.builtIn ?: sync.syncIdFor(p.id) ?: continue
            ids += SyncTypes.PLI to SyncRecord.pliKey(syncId, videoId)
        }
        val out = ArrayList<Pair<SyncRecordEntity, SyncRecord>>()
        for ((t, k) in ids) {
            if (id(t, k) == except) continue
            val row = sync.get(t, k)?.takeIf { !it.x } ?: continue
            val rec = read(t, k, row, s.src)?.takeIf { !it.x } ?: continue
            out += row to rec
        }
        return out
    }

    /** After the video's row changed: the fields [row]'s record now reads differently keep [before]'s values. */
    private suspend fun keepShown(row: SyncRecordEntity, before: SyncRecord, s: Session) {
        val after = read(row.type, row.key, row, s.src) ?: return
        var extra = row.extra
        for (field in SyncTypes.FIELDS[row.type].orEmpty()) {
            if (SyncTypes.isFlag(row.type, field)) {
                // Written only when true: a version without it keeps "absent" as false.
                val had = before.body[field] == true
                if (had != (after.body[field] == true)) extra = withExact(extra, field, had)
                continue
            }
            if (field !in before.body) continue
            if (SyncJson.canonical(before.body[field]) != SyncJson.canonical(after.body[field])) extra = withExact(extra, field, before.body[field])
        }
        if (extra != row.extra) sync.upsert(row.copy(extra = extra))
    }

    /**
     * A local write of [videoId]'s details ([write], [SyncRecorder.videoDetailsChanging]): its
     * versioned records keep what they show, as when an applied record changes the row. A
     * record's next local change drops the kept values and sends the new details.
     */
    suspend fun <T> keepingRecords(videoId: String, write: suspend () -> T): T = db.withTransaction {
        val s = Session(DbSource())
        val shown = recordsShowing(videoId, except = "", s)
        val result = write()
        for ((row, before) in shown) keepShown(row, before, s)
        result
    }

    /**
     * [keepingRecords] for many videos (an import's batch): one query per 500 videos for their
     * watch records and one per playlist for their items, instead of several per video.
     */
    suspend fun <T> keepingRecordsOf(videoIds: Collection<String>, write: suspend () -> T): T = db.withTransaction {
        val s = Session(DbSource())
        val shown = ArrayList<Pair<SyncRecordEntity, SyncRecord>>()
        val playlists = lib.allPlaylists()
        for (chunk in videoIds.distinct().chunked(BATCH_KEYS)) {
            for (row in sync.getMany(SyncTypes.WATCH, chunk)) {
                if (row.x) continue
                val rec = read(row.type, row.key, row, s.src)?.takeIf { !it.x } ?: continue
                shown += row to rec
            }
            for (p in playlists) {
                val inList = sync.playlistItemIdsAmong(p.id, chunk)
                if (inList.isEmpty()) continue
                val syncId = p.builtIn ?: sync.syncIdFor(p.id) ?: continue
                for (row in sync.getMany(SyncTypes.PLI, inList.map { SyncRecord.pliKey(syncId, it) })) {
                    if (row.x) continue
                    val rec = read(row.type, row.key, row, s.src)?.takeIf { !it.x } ?: continue
                    shown += row to rec
                }
            }
        }
        val result = write()
        for ((row, before) in shown) keepShown(row, before, s)
        result
    }

    /**
     * Local changes of many watch entries at once (an import's batch; [recordLocal] for each,
     * the rows written just before): one query per 500 for their versions.
     */
    suspend fun recordWatches(videoIds: Collection<String>): Unit = db.withTransaction {
        val t = SyncTypes.WATCH
        val clearU = clearRowU(t)
        val self = selfId()
        for (chunk in videoIds.distinct().chunked(BATCH_KEYS)) {
            val rows = sync.getMany(t, chunk).associateBy { it.key }
            val present = lib.watchedIdsAmong(chunk).toHashSet()
            // Local history makes no record (the import leaves it out already).
            val local = lib.localWatchIdsAmong(chunk).toHashSet()
            for (k in chunk) {
                if (k in local) continue
                // A row that is not there after all: the single path makes its tombstone.
                if (k !in present) { recordLocal(t, k); continue }
                val row = rows[k]
                var u = maxOf(now(), (row?.u ?: Long.MIN_VALUE) + 1)
                if (clearU != Long.MIN_VALUE) u = maxOf(u, clearU + 1)
                val old = parseExtra(row?.extra)
                val extra: Map<String, Any?> = when {
                    row == null -> emptyMap()
                    row.x -> keptLocal(old)
                    else -> localExtra(t, old)
                }
                sync.upsert(SyncRecordEntity(t, k, u, self, false, true, encodeExtra(extra)))
            }
        }
    }

    /**
     * Marks the videos whose records carry a `short` (SPEC 3) that an app version from before the
     * field kept as an unknown field ([isLegacyFlag]): that version never marked the video's row,
     * so For you would count its like or dislike in full. Each record keeps its content, as in
     * [keepingRecords]; the flag stays in `extra` (the row now says the same). Returns how many
     * videos were marked. Run once after the update ([SyncEngine]); a video without a row is left
     * alone (its record marks it when it is applied again, or a later version does).
     */
    suspend fun markLegacyShorts(): Int = db.withTransaction {
        val videoIds = LinkedHashSet<String>()
        for (t in listOf(SyncTypes.WATCH, SyncTypes.PLI)) {
            for (row in sync.ofType(t)) {
                // Most rows have no `short` at all: their extra is not parsed.
                if (row.x || !row.extra.contains("\"short\"")) continue
                if (!isLegacyFlag(t, "short", parseExtra(row.extra)["short"])) continue
                videoIds += if (t == SyncTypes.WATCH) row.key else SyncRecord.splitPliKey(row.key)?.second ?: continue
            }
        }
        val s = Session(DbSource())
        var marked = 0
        for (videoId in videoIds) {
            val old = lib.getVideo(videoId)?.takeIf { !it.isShort } ?: continue
            val shown = recordsShowing(videoId, except = "", s)
            lib.upsertVideo(old.copy(isShort = true))
            for ((row, before) in shown) keepShown(row, before, s)
            marked++
        }
        marked
    }

    private suspend fun ensureBuiltIns() {
        for (builtIn in BuiltInPlaylist.values()) {
            if (lib.getBuiltInPlaylist(builtIn.name) == null) {
                lib.insertPlaylist(PlaylistEntity(name = builtIn.title, kind = PlaylistKind.VIDEO.name, builtIn = builtIn.name, createdAt = now()))
            }
        }
    }

    // ---- local changes (the recorder) ---------------------------------------------------------

    /**
     * The `u` a new watch version made now would carry ([recordLocal]: now, and after the watch
     * `clear`): what a row made local history now keeps as [WatchEntryEntity.localSince], so
     * clears treat it as they would the same row had it synced (SPEC 4).
     */
    suspend fun localHistoryVersion(): Long {
        val clear = clearRowU(SyncTypes.WATCH)
        return if (clear == Long.MIN_VALUE) now() else maxOf(now(), clear + 1)
    }

    /**
     * A local change of `(t, k)`: a new version `u = max(now, previous u + 1)` (and after the
     * type's `clear`, so the change is not cleared away), made by this device, to be sent.
     *
     * A watch removed from history keeps this device's listening so far ([HEARD_BEFORE]) and
     * forgets the other devices' (`sync_heard`): a later watch of the video starts its `heard`
     * again, as a live version that wins over a removal is taken as it is (SPEC 3). The play
     * log itself stays, as this device's own removal leaves it.
     */
    suspend fun recordLocal(t: String, k: String, deleted: Boolean? = null): Unit = db.withTransaction {
        // Local history makes no record, nor a removal (SPEC 4): it was never sent.
        if (t == SyncTypes.WATCH && lib.getWatchEntry(k)?.localOnly == true) return@withTransaction
        val row = sync.get(t, k)
        var u = maxOf(now(), (row?.u ?: Long.MIN_VALUE) + 1)
        if (t in SyncTypes.CLEARABLE) clearRowU(t).takeIf { it != Long.MIN_VALUE }?.let { u = maxOf(u, it + 1) }
        val x = deleted ?: !exists(t, k)
        val old = parseExtra(row?.extra)
        val extra: Map<String, Any?> = when {
            t == SyncTypes.WATCH && x -> {
                sync.deleteHeard(k)
                if (row?.x == true) keptLocal(old) else withHeardBefore(emptyMap(), DbSource().ownHeard(k).toLong())
            }
            x || row == null -> emptyMap()
            row.x -> keptLocal(old)
            else -> localExtra(t, old)
        }
        sync.upsert(SyncRecordEntity(t, k, u, selfId(), x, true, encodeExtra(extra)))
    }

    /** Only this device's own keys of [extra] (a tombstone's or a removed watch's): no exact values. */
    private fun keptLocal(extra: Map<String, Any?>): Map<String, Any?> = extra.filterKeys { it == HEARD_BEFORE }

    /**
     * The `extra` of a tombstone this device makes for a table row that vanished without being
     * recorded; for a watch as in [recordLocal] (its listening so far kept, others' forgotten).
     */
    private suspend fun removalExtra(t: String, k: String, src: Source): String {
        if (t != SyncTypes.WATCH) return ""
        sync.deleteHeard(k)
        return encodeExtra(withHeardBefore(emptyMap(), src.ownHeard(k).toLong()))
    }

    /** Feedback given or taken back here; a channel hidden by its name stays on this device ([syncsFeedback]). */
    suspend fun recordFeedback(type: String, targetId: String) {
        val k = SyncRecord.fbKey(type, targetId)
        if (!syncsFeedback(type, targetId) && sync.get(SyncTypes.FB, k) == null) return
        recordLocal(SyncTypes.FB, k)
    }

    /**
     * After a local change the tables are the truth: keep only unknown fields, others' plays and
     * [HEARD_BEFORE] (and a flag an older version kept as unknown, [isLegacyFlag]: it stays set).
     */
    private fun localExtra(t: String, extra: Map<String, Any?>): Map<String, Any?> {
        val known = SyncTypes.FIELDS[t].orEmpty()
        val out = LinkedHashMap<String, Any?>()
        for ((key, value) in extra) {
            if (key != EXACT && key != AT_STOP && (key !in known || isLegacyFlag(t, key, value))) out[key] = value
        }
        if (t == SyncTypes.WATCH) extra["plays"]?.let { out["plays"] = it }
        return out
    }

    private suspend fun exists(t: String, k: String): Boolean = when (t) {
        SyncTypes.WATCH -> lib.getWatchEntry(k)?.let { !it.localOnly } ?: false
        SyncTypes.SUB -> lib.getSubscription(k) != null
        SyncTypes.FB -> SyncRecord.splitFbKey(k)?.let { (type, target) -> sync.feedback(target, type) != null } ?: false
        SyncTypes.PL -> sync.localIdFor(k)?.let { id -> lib.getPlaylist(id)?.let { it.builtIn == null } } ?: false
        SyncTypes.PLI -> SyncRecord.splitPliKey(k)?.let { (playlistId, videoId) ->
            resolvePlaylist(playlistId, DbSource())?.let { sync.playlistItem(it, videoId) != null }
        } ?: false
        SyncTypes.SEARCH -> lib.getSearch(k) != null
        else -> false
    }

    /** "All of [type] was cleared": one `clear` record newer than every record of that type. */
    suspend fun recordClear(type: String): Unit = db.withTransaction {
        val previous = sync.get(SyncTypes.CLEAR, type)?.u ?: Long.MIN_VALUE
        val newest = sync.maxU(type) ?: Long.MIN_VALUE
        val u = maxOf(now(), previous + 1, newest + 1)
        sync.upsert(SyncRecordEntity(SyncTypes.CLEAR, type, u, selfId(), false, true, ""))
        sync.deleteType(type)
        if (type == SyncTypes.WATCH) sync.clearHeard()
    }

    suspend fun recordPlaylist(localId: Long) {
        val p = lib.getPlaylist(localId) ?: return
        if (p.builtIn != null) return
        recordLocal(SyncTypes.PL, ensureSyncId(localId))
    }

    suspend fun recordItem(playlistLocalId: Long, videoId: String) {
        val p = lib.getPlaylist(playlistLocalId) ?: return
        val syncId = p.builtIn ?: ensureSyncId(playlistLocalId)
        // An item of a playlist nobody has heard of would wait for it forever.
        if (p.builtIn == null && sync.get(SyncTypes.PL, syncId) == null) recordLocal(SyncTypes.PL, syncId)
        recordLocal(SyncTypes.PLI, SyncRecord.pliKey(syncId, videoId))
    }

    suspend fun recordPlaylistDeleting(localId: Long): Unit = db.withTransaction {
        val p = lib.getPlaylist(localId)
        if (p == null || p.builtIn != null) return@withTransaction
        val syncId = sync.syncIdFor(localId) ?: return@withTransaction
        stashItems(localId, syncId, Session(DbSource()))
        recordLocal(SyncTypes.PL, syncId, deleted = true)
        sync.deletePlaylistIdsFor(syncId)
    }

    /** Before a local reorder or append: items whose `pos` is kept in their row get plain numbers again. */
    suspend fun renumberIfNeeded(playlistLocalId: Long) {
        val p = lib.getPlaylist(playlistLocalId) ?: return
        val syncId = p.builtIn ?: sync.syncIdFor(playlistLocalId) ?: return
        // One query; almost always nothing to do (Liked can hold thousands of items).
        val numbered = sync.withKeyPrefix("$syncId|").filter { !it.x && it.extra.contains(EXACT) && exactOf(it.extra).containsKey("pos") }
        if (numbered.isEmpty()) return
        db.withTransaction { numbered.forEach { recordLocal(SyncTypes.PLI, it.key) } }
    }

    private suspend fun ensureSyncId(localId: Long): String =
        sync.syncIdFor(localId) ?: newId().also { sync.insertPlaylistId(SyncPlaylistIdEntity(localId, it)) }

    private fun newId(): String = SyncBase64.encodeUrl(SyncCrypto.randomBytes(16, random))

    // ---- the whole library at once ------------------------------------------------------------

    /**
     * Calls [block] for every live record the tables hold, in an order where playlists come
     * before their items; custom playlists without a sync id get one.
     */
    private suspend fun forEachLive(
        src: BulkSource,
        rows: Map<String, SyncRecordEntity>,
        block: suspend (t: String, k: String, live: Live, row: SyncRecordEntity?) -> Unit
    ) {
        suspend fun emit(t: String, k: String) {
            val row = rows[id(t, k)]
            val live = liveBody(t, k, parseExtra(row?.extra), src) ?: return
            block(t, k, live, row)
        }
        for (k in src.watch.keys) emit(SyncTypes.WATCH, k)
        for (k in src.subs.keys) emit(SyncTypes.SUB, k)
        for (k in src.feedbacks.keys) {
            val (type, target) = SyncRecord.splitFbKey(k) ?: continue
            // A channel hidden by its name stays on this device (unless it already has a version).
            if (type in FEEDBACK_TYPES && (syncsFeedback(type, target) || id(SyncTypes.FB, k) in rows)) emit(SyncTypes.FB, k)
        }
        val syncIds = HashMap<Long, String>()
        src.ids.forEach { (syncId, localId) -> syncIds[localId] = syncId }
        for (p in src.playlists.values) {
            if (p.builtIn != null) {
                syncIds[p.id] = p.builtIn
                continue
            }
            val syncId = syncIds[p.id]?.takeIf { src.ids[it] == p.id } ?: newId().also {
                sync.insertPlaylistId(SyncPlaylistIdEntity(p.id, it))
                src.ids[it] = p.id
            }
            syncIds[p.id] = syncId
            emit(SyncTypes.PL, syncId)
        }
        for ((key, _) in src.items) {
            val syncId = syncIds[key.first] ?: continue
            emit(SyncTypes.PLI, SyncRecord.pliKey(syncId, key.second))
        }
        for (k in src.searches.keys) emit(SyncTypes.SEARCH, k)
    }

    /** The `u` of a first version made from the tables: its own time, after the type's clear. */
    private suspend fun firstU(t: String, ownTime: Long, row: SyncRecordEntity?): Long {
        var u = if (row == null) ownTime else maxOf(ownTime, row.u + 1)
        if (t in SyncTypes.CLEARABLE) clearRowU(t).takeIf { it != Long.MIN_VALUE }?.let { u = maxOf(u, it + 1) }
        return u
    }

    /**
     * The `u` of a record marked for a join: its own time (SPEC 4), unless this device holds a
     * version of it ([row]) that the own time does not show. The recorder records nothing while
     * sync is off, and stopping forgets the marks of changes not yet sent; a playlist renamed or
     * an item moved then keeps its old own time (created, added), so with the own time the
     * space's copy of the old version would win and the change would be lost. Such a record gets
     * `max(own time, its version + 1)`: a record whose content is what it was when sync stopped
     * ([AT_STOP], written by [markStopped]) has no such change and takes its own time; one without
     * that note (changed then, not yet sent when sync stopped, or stopped by an older app) does
     * not.
     */
    private fun joinU(live: Live, row: SyncRecordEntity?): Long {
        if (row == null || row.x) return live.ownTime
        val atStop = parseExtra(row.extra)[AT_STOP] as? String
        return if (atStop != null && atStop == fingerprint(live.body)) live.ownTime else maxOf(live.ownTime, row.u + 1)
    }

    /**
     * Joining or starting (SPEC 4, "Joining with an existing library"; "Joining only adds"):
     * every live local record gets a version of this device with `u` = its own time ([joinU]),
     * to be sent. Nothing is removed from the space: this device's removals are forgotten, not
     * sent. Returns how many records were marked.
     *
     * One exception to "this device": a record unchanged since sync stopped whose own time is
     * the `u` of the version it has keeps that version whole (maker and exact values), so it
     * meets the space's copy as the same version and is not sent again.
     *
     * Forgotten first: the tombstones and `clear` records this device kept after Stop syncing
     * (the removals of a space it synced with before). Sent, they would remove that space's
     * records, and an old `clear` its whole older history; kept but not sent they hid them on
     * this device alone. Rejoining the same space brings them back with the pull. Then the
     * versions whose table row went while sync was off (a removal made before joining, as SPEC 4
     * counts it): forgotten too, so the pull brings the space's version back (with a playlist
     * that went, its items' versions).
     *
     * Records no table holds (unknown types, the built-in lists' own records) are sent as they
     * are; items of a playlist that is not on this device are not sent. Local history is not
     * marked (SPEC 4: it stays on this device).
     */
    suspend fun markAllForJoin(): Int = db.withTransaction {
        sync.forgetRemovals()
        ensureBuiltIns()
        val src = bulkSource()
        val rows = sync.all().associateBy { id(it.type, it.key) }
        val seen = HashSet<String>()
        val self = selfId()
        forEachLive(src, rows) { t, k, live, row ->
            seen += id(t, k)
            val u = joinU(live, row)
            if (row != null && !row.x && u == row.u) {
                // Unchanged since sync stopped, and its own time is its version's `u` (made from
                // one clock reading, as most are): that version as it is, its maker and exact
                // values kept. With this device as maker the tie with the space's copy went by
                // device id, and a larger id sent again every unchanged record another device
                // made; with the exact values dropped one version had two contents.
                sync.upsert(row.copy(dirty = true, extra = encodeExtra(parseExtra(row.extra) - AT_STOP)))
                return@forEachLive
            }
            val extra = if (row == null || row.x) "" else encodeExtra(localExtra(t, parseExtra(row.extra)))
            sync.upsert(SyncRecordEntity(t, k, u, self, false, true, extra))
        }
        // The rest: records no table holds, and versions whose table row went while sync was off.
        val left = rows.values.filter { id(it.type, it.key) !in seen }
        val detached = left.filterTo(HashSet()) { isDetached(it.type, it.key, src) }
        // A playlist's items went with it, and nothing was kept of them (no recorder): their
        // versions are forgotten with the playlist's, and the space's come back with it.
        val goneLists = left.filter { it.type == SyncTypes.PL && it !in detached }.mapTo(HashSet()) { it.key }
        for (row in left) {
            val gone = row !in detached || (row.type == SyncTypes.PLI && SyncRecord.splitPliKey(row.key)?.first in goneLists)
            when {
                gone -> {
                    sync.delete(row.type, row.key)
                    // The other devices' listening goes with it, as with a removal made here (recordLocal).
                    if (row.type == SyncTypes.WATCH) sync.deleteHeard(row.key)
                }
                row.type != SyncTypes.PLI && !row.dirty -> sync.upsert(row.copy(dirty = true))
            }
        }
        goneLists.forEach { sync.deletePlaylistIdsFor(it) }
        seen.size
    }

    /**
     * The post box lost this device's space, which was made again (SPEC 7): everything this
     * device holds is sent again with the version it has (the same space: tombstones, `clear`
     * records and records no table holds included). An unchanged version changes nothing on the
     * space's other devices. Table rows without a version get their first; a table row that
     * appeared or vanished without being recorded gets a new version at the push. Returns how
     * many records were marked.
     */
    suspend fun markAllForSpaceAgain(): Int = db.withTransaction {
        ensureBuiltIns()
        val src = bulkSource()
        val rows = sync.all().associateBy { id(it.type, it.key) }
        val self = selfId()
        var first = 0
        forEachLive(src, rows) { t, k, live, row ->
            if (row != null) return@forEachLive
            sync.upsert(SyncRecordEntity(t, k, firstU(t, live.ownTime, null), self, false, true, ""))
            first++
        }
        sync.markAllDirty()
        rows.size + first
    }

    /**
     * Every record for a snapshot (SPEC 4): live ones from the tables, tombstones, `clear` and
     * kept records; tombstones made before [tombstoneCutoff] are left out, and so is local history.
     */
    suspend fun snapshotRecords(tombstoneCutoff: Long): List<SyncRecord> = db.withTransaction {
        ensureBuiltIns()
        val src = bulkSource()
        val rows = sync.all().associateBy { id(it.type, it.key) }
        val out = ArrayList<SyncRecord>(rows.size)
        val seen = HashSet<String>()
        val self = selfId()
        forEachLive(src, rows) { t, k, live, row ->
            seen += id(t, k)
            if (row != null && !row.x) {
                out += SyncRecord(t, k, row.u, row.d, false, live.body)
            } else {
                // A table row without a live version (written without being recorded): version it now.
                val extra = if (row == null) emptyMap() else localExtra(t, parseExtra(row.extra))
                val u = if (row == null) firstU(t, live.ownTime, null) else maxOf(now(), row.u + 1)
                sync.upsert(SyncRecordEntity(t, k, u, self, false, true, encodeExtra(extra)))
                out += SyncRecord(t, k, u, self, false, liveBody(t, k, extra, src)?.body ?: live.body)
            }
        }
        for (row in rows.values) {
            if (id(row.type, row.key) in seen) continue
            val extra = sendable(parseExtra(row.extra))
            when {
                isDetached(row.type, row.key, src) -> out += SyncRecord(row.type, row.key, row.u, row.d, row.x, extra)
                row.x -> out += SyncRecord(row.type, row.key, row.u, row.d, true, extra)
                else -> {
                    // Its table row vanished without being recorded: a tombstone of this device.
                    val u = maxOf(now(), row.u + 1)
                    sync.upsert(row.copy(u = u, d = self, x = true, dirty = true, extra = removalExtra(row.type, row.key, src)))
                    out += SyncRecord.tombstone(row.type, row.key, u, self)
                }
            }
        }
        out.filter { !(it.x && it.u < tombstoneCutoff) }
    }

    /** Every live record's content by id, to see what a bulk write changed. */
    suspend fun liveFingerprints(): Map<String, String> = db.withTransaction {
        ensureBuiltIns()
        val src = bulkSource()
        val rows = sync.all().associateBy { id(it.type, it.key) }
        val out = HashMap<String, String>()
        forEachLive(src, rows) { t, k, live, _ -> out[id(t, k)] = SyncJson.canonical(live.body) }
        out
    }

    /** Records every difference between [before] and the library now as a local change. */
    suspend fun recordDifferences(before: Map<String, String>) {
        val after = liveFingerprints()
        for (key in before.keys + after.keys) {
            if (before[key] == after[key]) continue
            val i = key.indexOf('|')
            recordLocal(key.substring(0, i), key.substring(i + 1), deleted = key !in after)
        }
    }

    // ---- push -----------------------------------------------------------------------------------

    /**
     * Up to [limit] records to send, read back as they are now (a missing row is a tombstone).
     * A record whose table row appeared or vanished without being recorded gets a new version first.
     */
    suspend fun preparePush(limit: Int): List<SyncRecord> = db.withTransaction {
        val rows = sync.dirty(limit)
        val src = DbSource()
        rows.mapNotNull { row ->
            var rec = read(row.type, row.key, row, src) ?: return@mapNotNull null
            if (rec.x != row.x && !isDetached(row.type, row.key, src)) {
                recordLocal(row.type, row.key)
                rec = read(row.type, row.key, sync.get(row.type, row.key), src) ?: return@mapNotNull null
            }
            rec
        }
    }

    /** The post box stored [records]: clean, unless they changed again meanwhile. */
    suspend fun markSent(records: List<SyncRecord>): Unit = db.withTransaction {
        for (r in records) sync.markClean(r.t, r.k, r.u, r.d)
    }

    suspend fun pendingCount(): Int = sync.dirtyCount()

    /**
     * Stop syncing: forgets the dirty marks (versions are kept, so a later join knows them and
     * does not count other devices' plays as this device's) and notes in each sent live record
     * what it reads now ([AT_STOP]). The recorder records nothing while sync is off, so a later
     * join tells by that note which records changed meanwhile ([joinU]). Records not yet sent
     * get no note: their version holds a change the space does not have.
     */
    suspend fun markStopped(): Unit = db.withTransaction {
        val src = bulkSource()
        val rows = sync.all().associateBy { id(it.type, it.key) }
        forEachLive(src, rows) { _, _, live, row ->
            if (row == null || row.x || row.dirty) return@forEachLive
            val extra = LinkedHashMap(parseExtra(row.extra))
            extra[AT_STOP] = fingerprint(live.body)
            sync.upsert(row.copy(extra = encodeExtra(extra)))
        }
        sync.markAllClean()
    }

    companion object {
        /** Keys per query of a batch (SQLite allows 999 parameters). */
        private const val BATCH_KEYS = 500

        /** Key in `extra` of the exact values of known fields the tables cannot give back. */
        const val EXACT = "~exact"

        /**
         * Key in a watch row's `extra`: this device's seconds of the video (its play log) up to
         * when it was last removed from history. Its `heard` counts only what came after (SPEC 3:
         * counts from before a removal are not brought back); the play log itself stays, as this
         * device's own removal from history leaves it. Never sent.
         */
        const val HEARD_BEFORE = "~heardBefore"

        /**
         * Key in a live record's `extra` while sync is off: a fingerprint of what the record read
         * when sync stopped ([markStopped]), so a later join can tell whether it changed meanwhile
         * ([joinU]). Never sent; a join or any new version drops it.
         */
        const val AT_STOP = "~atStop"

        /** Keys in `extra` that are this device's own and never part of a record. */
        private val LOCAL_KEYS = setOf(EXACT, HEARD_BEFORE, AT_STOP)

        /**
         * A flag ([SyncTypes.FLAGS], e.g. `short`) set at the top of a row's `extra`: kept there as
         * an unknown field by an app version from before it knew the field. Still part of the
         * record's content (the video's row was never marked), so it is read back and kept.
         */
        private fun isLegacyFlag(t: String, key: String, value: Any?): Boolean = value == true && SyncTypes.isFlag(t, key)

        /** A short fingerprint of a record's body (SHA-256 of its canonical JSON, 12 bytes, base64url). */
        fun fingerprint(body: Map<String, Any?>): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(SyncJson.canonical(body).toByteArray(Charsets.UTF_8))
            return SyncBase64.encodeUrl(digest.copyOf(12))
        }

        private val FEEDBACK_TYPES = FeedbackType.values().map { it.name }.toSet()

        /**
         * Whether feedback of [type] on [targetId] is synced. A HIDE_CHANNEL target must be a
         * channel id (UC…): For you hides a channel it has no id for by its lower-case name,
         * which is not the `<TYPE>:<target id>` key SPEC 3 defines, so that hide stays here.
         */
        fun syncsFeedback(type: String, targetId: String): Boolean =
            type != FeedbackType.HIDE_CHANNEL.name || targetId.startsWith("UC")

        private fun id(t: String, k: String) = "$t|$k"

        /** [extra] without this device's own keys: what a tombstone or detached record sends. */
        private fun sendable(extra: Map<String, Any?>): Map<String, Any?> =
            if (LOCAL_KEYS.none { it in extra }) extra else extra.filterKeys { it !in LOCAL_KEYS }

        private fun withHeardBefore(extra: Map<String, Any?>, sec: Long): Map<String, Any?> =
            if (sec <= 0) extra.filterKeys { it != HEARD_BEFORE } else extra + (HEARD_BEFORE to sec)

        fun parseExtra(text: String?): Map<String, Any?> =
            if (text.isNullOrEmpty()) emptyMap() else runCatching { SyncJson.parseObject(text) }.getOrDefault(emptyMap())

        fun encodeExtra(extra: Map<String, Any?>): String = if (extra.isEmpty()) "" else SyncJson.write(extra)

        private fun exactOf(text: String?): Map<*, *> = parseExtra(text)[EXACT] as? Map<*, *> ?: emptyMap<String, Any?>()

        private fun withExact(text: String, field: String, value: Any?): String {
            val extra = LinkedHashMap(parseExtra(text))
            val exact = TreeMap<String, Any?>()
            (extra[EXACT] as? Map<*, *>)?.forEach { (key, v) -> if (key is String) exact[key] = v }
            if (value == null) exact.remove(field) else exact[field] = value
            if (exact.isEmpty()) extra.remove(EXACT) else extra[EXACT] = exact
            return encodeExtra(extra)
        }

        private fun counts(value: Any?): Map<String, Long> {
            val map = value as? Map<*, *> ?: return emptyMap()
            val out = LinkedHashMap<String, Long>()
            for ((key, v) in map) (SyncJson.long(v) ?: SyncJson.double(v)?.toLong())?.let { out[key.toString()] = it }
            return out
        }

        private fun int(value: Long): Int = value.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

        /** Every known field present (defaults for missing ones), so versions compare field by field. */
        private val DEFAULTS: Map<String, Map<String, Any?>> = mapOf(
            SyncTypes.WATCH to mapOf(
                "p" to 0L, "n" to 0L, "f" to 0L, "f0" to 0L, "l" to 0L, "m" to false,
                "plays" to emptyMap<String, Long>(), "heard" to emptyMap<String, Long>(), "ti" to "", "ci" to "", "cn" to ""
            ),
            SyncTypes.SUB to mapOf("name" to "", "at" to 0L),
            SyncTypes.FB to mapOf("tt" to "", "at" to 0L),
            SyncTypes.PL to mapOf("name" to "", "kind" to PlaylistKind.VIDEO.name, "at" to 0L),
            SyncTypes.PLI to mapOf("pos" to 0L, "at" to 0L, "ti" to "", "ci" to "", "cn" to "", "n" to 0L, "m" to false),
            SyncTypes.SEARCH to mapOf("at" to 0L)
        )

        /**
         * Every known field present ([DEFAULTS]); a flag ([SyncTypes.FLAGS]) only when true, so a
         * version without it and one with any other value read the same (SPEC 3).
         */
        fun normalize(r: SyncRecord): SyncRecord {
            if (r.x) return r
            val defaults = DEFAULTS[r.t] ?: return r
            val strayFlag = r.body.any { (key, value) -> value != true && SyncTypes.isFlag(r.t, key) }
            if (!strayFlag && defaults.keys.all { it in r.body }) return r
            val body = LinkedHashMap(r.body)
            for ((key, value) in defaults) if (key !in body) body[key] = value
            if (strayFlag) body.entries.removeAll { (key, value) -> value != true && SyncTypes.isFlag(r.t, key) }
            return r.with(body = body)
        }
    }
}
