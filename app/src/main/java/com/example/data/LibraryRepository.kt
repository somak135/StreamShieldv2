package com.example.data

import com.example.sync.SyncRecorder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Local library: history, subscriptions, playlists, likes, feedback and searches. All writes are
 * suspend functions; callers run them off the main thread (Room requires it).
 *
 * Every write to a synced table is reported to [sync] afterwards (library sync, SPEC 4); a change
 * of a video's details, which its synced records show, runs inside
 * [SyncRecorder.videoDetailsChanging]. The original constructor keeps a library without sync (its
 * recorder does nothing); the second one takes the sync engine's recorder:
 * `LibraryRepository(dao, engine.recorder)`.
 */
class LibraryRepository(
    private val dao: LibraryDao,
    private val now: () -> Long = System::currentTimeMillis
) {
    private var sync: SyncRecorder = SyncRecorder.None

    constructor(dao: LibraryDao, sync: SyncRecorder, now: () -> Long = System::currentTimeMillis) : this(dao, now) {
        this.sync = sync
    }

    val subscriptions: Flow<List<SubscriptionEntity>> = dao.observeSubscriptions()
    val subscribedIds: Flow<Set<String>> = subscriptions.map { list -> list.mapTo(HashSet()) { it.channelId } }
    val playlists: Flow<List<PlaylistSummary>> = dao.observePlaylistSummaries()
    /**
     * The You tab's Playlists row: YouTube's playlists and the built-in lists, Liked counting its
     * videos only (its songs are the Music tab's Liked songs). Collect it only while the You tab
     * shows: [likedVideos] reads `videos` and `watch_entries`, which playback writes.
     */
    val youTabPlaylists: Flow<List<PlaylistSummary>> = combine(playlists, dao.observeLikedVideos()) { lists, liked ->
        PlaylistKindRule.youTab(lists, liked)
    }

    fun history(limit: Int = 300): Flow<List<WatchedVideo>> = dao.observeHistory(limit)
    /** The subscriptions' newest uploads; [hideShorts] leaves Shorts out before the limit ("Hide Shorts"). */
    fun feed(limit: Int = FEED_LIMIT, hideShorts: Boolean = false): Flow<List<FeedItemEntity>> = dao.observeFeed(limit, hideShorts)
    /** Ids of every Short in the subscriptions' feeds, whatever [feed] leaves out. */
    fun feedShortIds(): Flow<Set<String>> = dao.observeFeedShortIds().map { it.toHashSet() }

    /** The library knows [videoId] as a Short (its row marked, or a feed's `/shorts/` link). */
    suspend fun knownAsShort(videoId: String): Boolean =
        dao.getVideo(videoId)?.isShort == true || dao.isShortFeedItem(videoId)
    /** Watch rows of the feed's videos (the Subscriptions tab's chips). */
    fun feedWatchEntries(): Flow<List<WatchEntryEntity>> = dao.observeFeedWatchEntries()
    fun playlistVideos(playlistId: Long): Flow<List<PlaylistVideo>> = dao.observePlaylistVideos(playlistId)
    fun playlistsContaining(videoId: String): Flow<List<Long>> = dao.observePlaylistsContaining(videoId)
    /** The Liked list's songs, newest like first (the Music tab's Liked songs). */
    fun likedSongs(limit: Int = LIKED_SONGS_LIMIT): Flow<List<PlaylistVideo>> = dao.observeLikedSongs(limit)
    /** The Liked list without its songs, in its order (the You tab's Liked videos). */
    fun likedVideos(): Flow<List<PlaylistVideo>> = dao.observeLikedVideos()
    /** The YouTube Music playlists' songs in order, for the Music tab's playlist cards. */
    val musicPlaylistEntries: Flow<List<MusicPlaylistEntry>> = dao.observeMusicPlaylistEntries()
    fun recentSearches(limit: Int = 8): Flow<List<SearchHistoryEntity>> = dao.observeRecentSearches(limit)
    fun feedbackTargets(type: FeedbackType): Flow<List<String>> = dao.observeFeedbackTargets(type.name)

    // ---- videos & history --------------------------------------------------------------------

    /**
     * Stores what is known about a video, keeping earlier values where the new ones are empty.
     * [isShort]: the caller knows it is a Short (the Shorts tab, a /shorts/ address); a video a
     * subscription feed links as a Short is marked too. Once marked, a video stays a Short.
     * [fromDownload]: the details are a download's (played in the app's player); see [keepsNames].
     */
    suspend fun rememberVideo(
        videoId: String,
        title: String,
        channelId: String,
        channelName: String,
        durationSec: Int,
        viewCount: Long,
        isMusic: Boolean,
        isShort: Boolean = false,
        /** A stream live now: it has no length (one stored from its live window is cleared). */
        live: Boolean = false,
        fromDownload: Boolean = false
    ) {
        if (videoId.isBlank()) return
        val old = dao.getVideo(videoId)
        // "YouTube" / "YouTube Music" are page titles shown before the real title is known.
        val cleanTitle = title.takeUnless { it == "YouTube" || it == "YouTube Music" }.orEmpty()
        // A download only fills the blanks of a song's row (keepsNames).
        val keep = old != null && keepsNames(old, isMusic, fromDownload)
        val new = VideoEntity(
            videoId = videoId,
            title = if (keep && old!!.title.isNotBlank()) old.title else cleanTitle.ifBlank { old?.title.orEmpty() },
            channelId = if (keep && old!!.channelId.isNotBlank()) old.channelId else channelId.ifBlank { old?.channelId.orEmpty() },
            channelName = if (keep && old!!.channelName.isNotBlank()) old.channelName else channelName.ifBlank { old?.channelName.orEmpty() },
            durationSec = if (live) 0 else if (keep && old!!.durationSec > 0) old.durationSec else if (durationSec > 0) durationSec else old?.durationSec ?: 0,
            viewCount = if (viewCount > 0) viewCount else old?.viewCount ?: 0L,
            isMusic = isMusic || old?.isMusic == true,
            updatedAt = now(),
            isShort = isShort || old?.isShort == true || dao.isShortFeedItem(videoId)
        )
        // The video's watch and playlist items show these details. Only a change goes through
        // sync (which keeps what they showed), so the playback writes of a known video stay cheap.
        if (detailsDiffer(old, new)) sync.videoDetailsChanging(videoId) { dao.upsertVideo(new) } else dao.upsertVideo(new)
    }

    /**
     * [videoId] is a Short: marks its row, if the library has one (a row with no details would
     * show up empty in lists). Nothing else of the row changes.
     */
    suspend fun markShort(videoId: String) {
        val old = dao.getVideo(videoId) ?: return
        if (old.isShort) return
        sync.videoDetailsChanging(videoId) { dao.upsertVideo(old.copy(isShort = true)) }
    }

    /**
     * Those of [videoIds] (known Shorts: the Shorts tab's, a feed's) the library has are marked
     * ([markShort]); one query per 400 ids finds the rows not marked yet, so a repeat is cheap.
     */
    suspend fun markShorts(videoIds: Collection<String>) {
        for (chunk in videoIds.filter { it.isNotBlank() }.distinct().chunked(400)) {
            for (id in dao.unmarkedVideoIds(chunk)) markShort(id)
        }
    }

    /**
     * A download playing in the app's player ([fromDownload]) never renames a song the library
     * has ([old] music, or the download is): the row's title, channel and length are the ones the
     * Music tab showed (YouTube Music's), and a download can carry YouTube's names ("Artist - Song
     * (Official Video)" by the uploader, from NewPipe) and the file's length, a second off (found
     * 26 Dec 2026: a song downloaded from Liked songs renamed it in every list). It only fills
     * what the row lacks. Videos and the pages' own reports are unchanged.
     */
    internal fun keepsNames(old: VideoEntity, isMusic: Boolean, fromDownload: Boolean): Boolean =
        fromDownload && (old.isMusic || isMusic)

    /** True if records reading the video's row see other details in [new] (a missing row reads as empty). */
    private fun detailsDiffer(old: VideoEntity?, new: VideoEntity): Boolean =
        old?.title.orEmpty() != new.title || old?.channelId.orEmpty() != new.channelId ||
            old?.channelName.orEmpty() != new.channelName || (old?.durationSec ?: 0) != new.durationSec ||
            (old?.isMusic == true) != new.isMusic || (old?.isShort == true) != new.isShort

    /**
     * Records the playback position. [newSession] is true for the first write after the video
     * started playing; it increments the play count. Returns the entry as written (what its
     * watch record carries to the other devices), or null for a blank id. The row is written
     * afresh, so a video of local history watched again becomes an ordinary, synced one
     * ([WatchEntryEntity.localOnly]).
     *
     * [live]: a stream live now. It has no length and no resume point, so the entry keeps neither
     * (position, length and watched share 0, also clearing those an older build stored from the
     * live window): History lists it, "Continue watching" never does.
     */
    suspend fun recordProgress(
        videoId: String,
        positionSec: Int,
        durationSec: Int,
        isMusic: Boolean,
        newSession: Boolean,
        live: Boolean = false,
        /** A download playing: a song keeps the length it has (YouTube Music's), as [keepsNames]. */
        fromDownload: Boolean = false
    ): WatchEntryEntity? {
        if (videoId.isBlank()) return null
        val time = now()
        val old = dao.getWatchEntry(videoId)
        // History reads the watch row's length first: a download's file length (often a second
        // off) must not replace a song's, or You > History and the Music tab's history shelves
        // show it shorter after a play from Downloads. The video row's length fills a new entry.
        val keptLength = if (fromDownload) {
            val video = dao.getVideo(videoId)
            if (isMusic || old?.isMusic == true || video?.isMusic == true) {
                old?.durationSec?.takeIf { it > 0 } ?: video?.durationSec?.takeIf { it > 0 }
            } else null
        } else null
        val duration = if (live) 0 else keptLength ?: if (durationSec > 0) durationSec else old?.durationSec ?: 0
        val fraction = if (duration > 0) (positionSec.toFloat() / duration).coerceIn(0f, 1f) else 0f
        val entry = WatchEntryEntity(
            videoId = videoId,
            positionSec = if (live) 0 else positionSec.coerceAtLeast(0),
            durationSec = duration,
            watchedFraction = if (live) 0f else maxOf(fraction, old?.watchedFraction ?: 0f),
            firstWatchedAt = old?.firstWatchedAt ?: time,
            lastWatchedAt = time,
            playCount = (old?.playCount ?: 0) + if (newSession) 1 else 0,
            isMusic = isMusic || old?.isMusic == true
        )
        dao.upsertWatchEntry(entry)
        sync.watchChanged(videoId)
        return entry
    }

    suspend fun recentHistory(limit: Int): List<WatchedVideo> = dao.recentHistory(limit)

    /** Removes one video from History; local history ([WatchEntryEntity.localOnly]) goes here only (it never synced). */
    suspend fun deleteHistoryEntry(videoId: String) {
        val local = dao.getWatchEntry(videoId)?.localOnly == true
        dao.deleteWatchEntry(videoId)
        if (!local) sync.watchChanged(videoId)
    }

    suspend fun clearHistory() {
        dao.clearWatchEntries()
        sync.watchCleared()
    }

    // ---- subscriptions -----------------------------------------------------------------------

    suspend fun isSubscribed(channelId: String): Boolean = dao.getSubscription(channelId) != null

    suspend fun subscriptionName(channelId: String): String? = dao.getSubscription(channelId)?.name

    /** Returns true if this was a new subscription. */
    suspend fun subscribe(channelId: String, name: String): Boolean {
        if (!CHANNEL_ID.matches(channelId)) return false
        val added = dao.insertSubscription(
            SubscriptionEntity(channelId = channelId, name = name, subscribedAt = now(), lastRefreshedAt = 0L, stale = false)
        ) != -1L
        if (added) sync.subscriptionChanged(channelId)
        return added
    }

    suspend fun unsubscribe(channelId: String) {
        dao.unsubscribe(channelId)
        sync.subscriptionChanged(channelId)
    }

    suspend fun allSubscriptions(): List<SubscriptionEntity> = dao.allSubscriptions()

    suspend fun subscription(channelId: String): SubscriptionEntity? = dao.getSubscription(channelId)

    /** [keepMisses]: read from the channel's page, which leaves GoneRule's feed misses as they were. */
    suspend fun saveChannelFeed(channelId: String, channelName: String, items: List<FeedItemEntity>, keepMisses: Boolean = false) {
        val oldName = dao.getSubscription(channelId)?.name
        dao.replaceFeedForChannel(channelId, items)
        if (keepMisses) dao.markReadKeepingMisses(channelId, channelName, now(), stale = false)
        else dao.markRefreshed(channelId, channelName, now(), stale = false)
        // A renamed channel is a change of the subscription (its name is synced).
        if (oldName != null && oldName != channelName) sync.subscriptionChanged(channelId)
        // Shorts the library already has (liked, saved or watched before the feed listed them)
        // keep the mark after they leave the feed (ForYouRule version 8 counts them half).
        markShorts(items.filter { it.isShort }.map { it.videoId })
    }

    suspend fun markChannelStale(channelId: String) = dao.markStale(channelId)

    /** One channel's stored feed items. */
    suspend fun channelFeed(channelId: String): List<FeedItemEntity> = dao.feedForChannel(channelId)

    /** Seconds played per channel in this device's plays since [since] (the feed fallback's priority). */
    suspend fun channelPlaySecondsSince(since: Long): Map<String, Long> =
        dao.channelPlaySecondsSince(since).associate { it.channelId to it.seconds }

    /**
     * Stores a channel's feed misses and gone state ([GoneRule]). These columns are this phone's
     * own (SPEC's `sub` records carry only the name and time), so sync is not told.
     */
    suspend fun setChannelHealth(channelId: String, health: GoneRule.Health) = dao.setSubscriptionHealth(
        channelId, health.missStreak, health.firstMissAt, if (health.gone) GoneRule.GONE else 0,
        health.goneText, health.goneCheckedAt, health.goneNotifiedAt, health.pageAskedAt
    )

    /** The "no longer exists" notice for a gone channel was dismissed. */
    suspend fun dismissGoneNotice(channelId: String) = dao.setGoneNotified(channelId, now())

    // ---- new upload alerts (UploadAlerts.kt; local tables, not synced) ------------------------

    suspend fun alertBaselines(): Map<String, Long> = dao.allBaselines().associate { it.channelId to it.lastSeenAt }

    suspend fun saveAlertBaselines(baselines: Map<String, Long>) {
        if (baselines.isNotEmpty()) dao.upsertBaselines(baselines.map { (id, at) -> UploadBaselineEntity(id, at) })
    }

    /** A channel's alerts start again silently (unstarred). */
    suspend fun forgetAlertBaseline(channelId: String) = dao.deleteBaseline(channelId)

    /** Alerts turned off or on: they start silently (also over baselines a backup brought back). */
    suspend fun forgetAlertBaselines() = dao.clearBaselines()

    /**
     * The subscriptions' uploads were on screen: what is stored now is not announced later. The
     * baselines move up to the stored uploads, and those that could still be announced (the last
     * [UploadAlertRule.MAX_AGE_MS]) are recorded as decided, whatever time the feed gives them later.
     */
    suspend fun advanceAlertBaselines() {
        val at = now()
        dao.advanceBaselinesAndDecide(at - UploadAlertRule.MAX_AGE_MS, at)
    }

    suspend fun notifiedAmong(videoIds: Collection<String>): Set<String> =
        videoIds.distinct().chunked(400).flatMapTo(HashSet()) { dao.notifiedAmong(it) }

    suspend fun recordNotified(videoIds: Collection<String>) {
        if (videoIds.isNotEmpty()) dao.insertNotified(videoIds.map { NotifiedUploadEntity(it, now()) })
    }

    suspend fun pruneNotified(before: Long) = dao.pruneNotified(before)

    suspend fun forgetNotified() = dao.clearNotified()

    /** Those of [videoIds] watched (opened) here or, through sync, on another device. */
    suspend fun watchedAmong(videoIds: Collection<String>): Set<String> =
        videoIds.distinct().chunked(400).flatMapTo(HashSet()) { dao.watchedAmong(it) }

    // ---- playlists ---------------------------------------------------------------------------

    /** Creates the built-in lists on first use. */
    suspend fun ensureBuiltInPlaylists() {
        for (builtIn in BuiltInPlaylist.values()) {
            if (dao.getBuiltInPlaylist(builtIn.name) == null) {
                dao.insertPlaylist(
                    PlaylistEntity(name = builtIn.title, kind = PlaylistKind.VIDEO.name, builtIn = builtIn.name, createdAt = now())
                )
            }
        }
    }

    suspend fun builtInPlaylistId(builtIn: BuiltInPlaylist): Long {
        ensureBuiltInPlaylists()
        return dao.getBuiltInPlaylist(builtIn.name)?.id ?: -1L
    }

    /**
     * Adds or removes [videoId] from a built-in list; returns true if it is now in the list.
     * [from]: the surface's kind (Watch later takes YouTube's only, [PlaylistKindRule]).
     */
    suspend fun toggleBuiltIn(
        builtIn: BuiltInPlaylist,
        videoId: String,
        currentlyIn: Boolean,
        from: PlaylistKind = PlaylistKind.VIDEO
    ): Boolean {
        val id = builtInPlaylistId(builtIn)
        if (id < 0) return false
        return if (currentlyIn) {
            removeFromPlaylist(id, videoId)
            false
        } else {
            addToPlaylist(id, videoId, from)
        }
    }

    /** A playlist of the user's own; [kind] is fixed for good (YouTube's or YouTube Music's, [PlaylistKindRule]). */
    suspend fun createPlaylist(name: String, kind: PlaylistKind): Long {
        val id = dao.insertPlaylist(PlaylistEntity(name = name.trim().take(80), kind = kind.name, builtIn = null, createdAt = now()))
        sync.playlistChanged(id)
        return id
    }

    /**
     * Makes every playlist of the user's own stored as YouTube Music's (MUSIC) and made before
     * [madeBefore] or after [madeAfter] (`createdAt` strictly earlier or later) a YouTube playlist
     * (VIDEO), each recorded for sync (its `pl` record carries `kind`), and returns how many
     * changed. Only for [LegacyPlaylistKinds]' one-time pass: a kind is otherwise fixed for good.
     */
    suspend fun makeMusicPlaylistsYouTubes(madeBefore: Long, madeAfter: Long = Long.MAX_VALUE): Int {
        val ids = dao.userPlaylistIdsOfKind(PlaylistKind.MUSIC.name, madeBefore, madeAfter)
        for (id in ids) {
            dao.setPlaylistKind(id, PlaylistKind.VIDEO.name)
            sync.playlistChanged(id)
        }
        return ids.size
    }

    suspend fun renamePlaylist(id: Long, name: String) {
        dao.renamePlaylist(id, name.trim().take(80))
        sync.playlistChanged(id)
    }

    suspend fun deletePlaylist(id: Long) {
        sync.playlistDeleting(id)
        dao.deletePlaylist(id)
    }

    /**
     * Appends [videoId] to a playlist, saved from a surface of [from]'s kind. Returns false, and
     * changes nothing, for a playlist of the other kind (a YouTube video never goes into a YouTube
     * Music playlist, nor a song from YouTube Music into a YouTube one: [PlaylistKindRule]) or one
     * that is gone.
     */
    suspend fun addToPlaylist(playlistId: Long, videoId: String, from: PlaylistKind): Boolean {
        val playlist = dao.getPlaylist(playlistId) ?: return false
        if (!PlaylistKindRule.accepts(playlist, from)) return false
        sync.playlistItemsChanging(playlistId)
        dao.appendToPlaylist(playlistId, videoId, now())
        sync.playlistItemChanged(playlistId, videoId)
        return true
    }

    /** The name of playlist [playlistId] (null: no such playlist). */
    suspend fun playlistName(playlistId: Long): String? = dao.getPlaylist(playlistId)?.name

    suspend fun removeFromPlaylist(playlistId: Long, videoId: String) {
        dao.removeFromPlaylist(playlistId, videoId)
        sync.playlistItemChanged(playlistId, videoId)
    }

    /**
     * Moves an entry one step up (-1) or down (+1) by swapping positions with its neighbour.
     * Entries with equal positions (two devices added at the same time) are numbered first, so
     * the swap always moves something.
     */
    suspend fun moveInPlaylist(items: List<PlaylistVideo>, index: Int, delta: Int) {
        val other = index + delta
        if (index !in items.indices || other !in items.indices) return
        val a = items[index]
        val b = items[other]
        sync.playlistItemsChanging(a.playlistId)
        var posA = a.position
        var posB = b.position
        if (posA == posB) {
            items.forEachIndexed { i, item ->
                if (item.position != i) {
                    dao.setItemPosition(item.playlistId, item.videoId, i)
                    sync.playlistItemChanged(item.playlistId, item.videoId)
                }
            }
            posA = index
            posB = other
        }
        dao.setItemPosition(a.playlistId, a.videoId, posB)
        dao.setItemPosition(b.playlistId, b.videoId, posA)
        sync.playlistItemChanged(a.playlistId, a.videoId)
        sync.playlistItemChanged(b.playlistId, b.videoId)
    }

    /**
     * Moves the entry at [from] to [to] (an Edit screen's drag): the list is numbered again in its
     * new order, and only entries whose place changed are written (and recorded for sync).
     */
    suspend fun moveInPlaylistTo(items: List<PlaylistVideo>, from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices || from == to) return
        val order = items.toMutableList()
        order.add(to, order.removeAt(from))
        sync.playlistItemsChanging(items[from].playlistId)
        order.forEachIndexed { i, item ->
            if (item.position != i) {
                dao.setItemPosition(item.playlistId, item.videoId, i)
                sync.playlistItemChanged(item.playlistId, item.videoId)
            }
        }
    }

    // ---- feedback & search -------------------------------------------------------------------

    suspend fun setFeedback(targetId: String, type: FeedbackType, enabled: Boolean) {
        if (enabled) {
            val targetType = if (type == FeedbackType.HIDE_CHANNEL) "CHANNEL" else "VIDEO"
            dao.insertFeedback(FeedbackEntity(targetId, type.name, targetType, now()))
        } else {
            dao.deleteFeedback(targetId, type.name)
        }
        sync.feedbackChanged(targetId, type.name)
    }

    suspend fun allFeedback(): List<FeedbackEntity> = dao.allFeedback()

    suspend fun recordSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val stored = q.take(120)
        dao.upsertSearch(SearchHistoryEntity(stored, now()))
        sync.searchChanged(stored)
    }

    suspend fun deleteSearch(query: String) {
        dao.deleteSearch(query)
        sync.searchChanged(query)
    }

    /** "Clear search history": all of Home's searches, here and (sync's `clear` record) on the other devices. */
    suspend fun clearSearches() {
        dao.clearSearches()
        sync.searchesCleared()
    }

    // ---- imports (com.example.imports.ImportWriter) -------------------------------------------
    // Called inside the writer's batch transactions. Rows are read a batch at a time, only what
    // changed is written and recorded for sync, so importing the same file again sends nothing.

    /**
     * A subscription from an import: added if missing (true); an existing one keeps its name
     * unless it has none. Never unsubscribes.
     */
    suspend fun importSubscription(channelId: String, name: String): Boolean {
        if (!CHANNEL_ID.matches(channelId)) return false
        val old = dao.getSubscription(channelId)
        if (old == null) {
            dao.insertSubscription(SubscriptionEntity(channelId, name.trim(), now(), lastRefreshedAt = 0L, stale = false))
            sync.subscriptionChanged(channelId)
            return true
        }
        if (old.name.isBlank() && name.isNotBlank()) {
            dao.renameSubscription(channelId, name.trim())
            sync.subscriptionChanged(channelId)
        }
        return false
    }

    /**
     * Video details from an import: only blanks are filled ([com.example.imports.ImportMerge.video]).
     * Their watch and playlist records keep what they showed, as for [rememberVideo].
     */
    suspend fun importVideos(videos: List<com.example.imports.ImportedVideo>) {
        if (videos.isEmpty()) return
        val old = dao.videosFor(videos.map { it.videoId }.distinct()).associateBy { it.videoId }
        val changed = videos.mapNotNull { v ->
            val before = old[v.videoId]
            com.example.imports.ImportMerge.video(before, v)?.takeIf { it != before }
        }.distinctBy { it.videoId }
        if (changed.isEmpty()) return
        sync.videosDetailsChanging(changed.map { it.videoId }) { dao.upsertVideos(changed) }
    }

    /** What [importWatches] did with a batch: rows added, rows changed, and how many of the batch are local history afterwards. */
    data class ImportedWatches(val added: Int, val updated: Int, val local: Int)

    /**
     * Watched videos from an import ([com.example.imports.ImportMerge.watch]), one batch (at most
     * 500 different videos).
     *
     * Local history (the owner's decision, 25 December 2026; [WatchEntryEntity.localOnly]): a video
     * last watched before [localBefore] (ms since 1970; an undated one too) becomes local history,
     * written but never recorded for sync, if this phone did not have it (or had it as local
     * history) and holds no sync version of it (a removal included: such a video syncs as before).
     * A row this phone had as its own stays ordinary, and local history the import brings into
     * the last 90 days becomes ordinary and is recorded. [Long.MIN_VALUE]: nothing becomes local.
     * A local row written here keeps the time its version would carry
     * ([WatchEntryEntity.localSince], from [SyncRecorder.localHistoryVersion]: 0 without sync).
     */
    suspend fun importWatches(entries: List<com.example.imports.ImportedWatch>, localBefore: Long = Long.MIN_VALUE): ImportedWatches {
        if (entries.isEmpty()) return ImportedWatches(0, 0, 0)
        val ids = entries.map { it.videoId }.distinct()
        val old = dao.watchEntriesFor(ids).associateBy { it.videoId }
        val versioned = if (localBefore == Long.MIN_VALUE) emptySet() else dao.versionedWatchIdsAmong(ids).toHashSet()
        var added = 0
        var updated = 0
        var local = 0
        val changed = ArrayList<WatchEntryEntity>()
        var version: Long? = null
        for (e in entries) {
            val before = old[e.videoId]
            val merged = com.example.imports.ImportMerge.watch(before, e)
            val makeLocal = (before == null || before.localOnly) && e.videoId !in versioned &&
                localBefore != Long.MIN_VALUE && (!e.dated || merged.lastWatchedAt < localBefore)
            if (makeLocal) local++
            val base = if (merged.localOnly == makeLocal) merged else merged.copy(localOnly = makeLocal)
            if (base == before) continue
            val row = when {
                // Written now: as a new version would be (an unchanged row keeps its time, above).
                makeLocal -> {
                    val now = version ?: sync.localHistoryVersion().also { version = it }
                    base.copy(localSince = maxOf(before?.takeIf { it.localOnly }?.localSince ?: 0L, now))
                }
                base.localSince != 0L -> base.copy(localSince = 0L)
                else -> base
            }
            if (before == null) added++ else updated++
            changed += row
        }
        if (changed.isEmpty()) return ImportedWatches(0, 0, local)
        dao.upsertWatchEntries(changed)
        // Local history makes no record (SPEC 4); a row leaving it gets its first version here.
        sync.watchesChanged(changed.filter { !it.localOnly }.map { it.videoId })
        return ImportedWatches(added, updated, local)
    }

    /** A playlist of its own from an import: the existing one of that name and kind, else a new one. Returns its id and whether it is new. */
    suspend fun importPlaylist(name: String, kind: PlaylistKind = PlaylistKind.VIDEO): Pair<Long, Boolean> {
        val clean = importedPlaylistName(name)
        dao.customPlaylistNamed(clean, kind.name)?.let { return it.id to false }
        return createPlaylist(clean, kind) to true
    }

    /**
     * Videos added to a playlist by an import, in order, after what it holds; those already in it
     * stay where they are. Returns how many were added. The importer gives every item a time
     * (ImportWriter: one far back when the file has none); `now` is only a last resort.
     */
    suspend fun importPlaylistItems(playlistId: Long, items: List<Pair<String, Long>>): Int {
        if (items.isEmpty()) return 0
        val present = dao.playlistVideoIds(playlistId).toHashSet()
        val fresh = items.filter { present.add(it.first) }
        if (fresh.isEmpty()) return 0
        sync.playlistItemsChanging(playlistId)
        var position = dao.maxPosition(playlistId)
        for ((videoId, addedAt) in fresh) {
            dao.insertPlaylistItem(PlaylistItemEntity(playlistId, videoId, ++position, if (addedAt > 0) addedAt else now()))
            sync.playlistItemChanged(playlistId, videoId)
        }
        return fresh.size
    }

    /** A search from an import: kept unless the library has it from a later time. Returns true if written. */
    suspend fun importSearch(query: String, at: Long): Boolean {
        val stored = query.trim().take(120)
        if (stored.isEmpty()) return false
        val old = dao.getSearch(stored)
        if (old != null && old.lastUsedAt >= at) return false
        dao.upsertSearch(SearchHistoryEntity(stored, at))
        sync.searchChanged(stored)
        return true
    }

    companion object {
        /** YouTube channel ids: "UC" + 22 characters. */
        val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")

        /** The name an imported playlist is kept under ([importPlaylist]). */
        fun importedPlaylistName(name: String): String = name.trim().take(80).ifBlank { "Playlist" }

        /** How many of the subscriptions' newest uploads the lists show (after "Hide Shorts"). */
        const val FEED_LIMIT = 300

        /** How many liked songs the Music tab's Liked songs shows (25 columns of 4). */
        const val LIKED_SONGS_LIMIT = 100
    }
}
