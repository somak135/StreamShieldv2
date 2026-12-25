package com.example.sync

/**
 * What the library tells sync after each change (SPEC 4, "Local changes"). [com.example.data.LibraryRepository]
 * calls it after every write to a synced table, and [com.example.data.BackupManager] wraps
 * restores and imports in [recordingAllChanges]. Every method is a no-op by default, so the
 * library works the same without sync ([None]); [SyncEngine.recorder] is the real one, which
 * does nothing while sync is off and never throws.
 */
interface SyncRecorder {
    /** A watch entry was written or removed (progress, removal from history). */
    suspend fun watchChanged(videoId: String) {}

    /** All watch history was cleared (sends one `clear` record). */
    suspend fun watchCleared() {}

    /** All searches were cleared (sends one `clear` record). */
    suspend fun searchesCleared() {}

    /** Subscribed, unsubscribed or renamed. */
    suspend fun subscriptionChanged(channelId: String) {}

    /** Feedback ([com.example.data.FeedbackType] name [type]) given or taken back. */
    suspend fun feedbackChanged(targetId: String, type: String) {}

    /** A search was recorded or deleted ([query] as stored). */
    suspend fun searchChanged(query: String) {}

    /** A custom playlist was created or renamed. */
    suspend fun playlistChanged(localId: Long) {}

    /** Call *before* a custom playlist is deleted: its items are kept for sync, then it is marked deleted. */
    suspend fun playlistDeleting(localId: Long) {}

    /** Call *before* adding to or reordering a playlist (lets sync renumber it first if needed). */
    suspend fun playlistItemsChanging(playlistLocalId: Long) {}

    /** An item was added to, removed from or moved in a playlist. */
    suspend fun playlistItemChanged(playlistLocalId: Long, videoId: String) {}

    /**
     * Runs [write], which changes [videoId]'s details (title, channel, length, music) in the
     * `videos` row. Its watch and playlist items read those details, so they first keep what they
     * show: a version's content never changes without a new version. The records' next local
     * change sends the new details. Not a change of its own (nothing to send).
     */
    suspend fun <T> videoDetailsChanging(videoId: String, write: suspend () -> T): T = write()

    /** Watch entries of [videoIds] were written (an import's batch): one change each, recorded together. */
    suspend fun watchesChanged(videoIds: Collection<String>) {
        for (id in videoIds) watchChanged(id)
    }

    /**
     * [videoDetailsChanging] for many videos at once (an import's batch): [write] changes their
     * rows; their records first keep what they show.
     */
    suspend fun <T> videosDetailsChanging(videoIds: Collection<String>, write: suspend () -> T): T = write()

    /**
     * Runs [block] (a bulk write such as a backup restore) and records whatever it changed. It
     * compares the whole library before and after; imports from other apps, which can be large,
     * record each row they change instead ([watchesChanged], [videosDetailsChanging]).
     */
    suspend fun <T> recordingAllChanges(block: suspend () -> T): T = block()

    /**
     * For a row being made local history now (an import or restore,
     * [com.example.data.WatchEntryEntity.localSince]): the `u` a sync version written now would
     * carry while this device syncs (above its watch `clear`); 0 while it does not, and the row
     * then counts by its own time, as joining marks a record. Records nothing.
     */
    suspend fun localHistoryVersion(): Long = 0L

    companion object {
        /** The recorder of a library that does not sync. */
        val None: SyncRecorder = object : SyncRecorder {}
    }
}
