package com.example.sync

import android.content.Context
import java.security.SecureRandom

/**
 * Where sync keeps its small state: a key-value store, so tests can use [MemorySyncStateStore].
 * On the phone it is the SharedPreferences file `sync` ([PrefsSyncStateStore]), which is left
 * out of Android's backups and device transfer (res/xml/backup_rules.xml,
 * data_extraction_rules.xml) because it holds the sync secret.
 */
interface SyncStateStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String, default: Long = 0L): Long
    fun putLong(key: String, value: Long)
}

class PrefsSyncStateStore(context: Context) : SyncStateStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    companion object {
        /** File name (sync.xml); excluded from backups in res/xml. */
        const val FILE = "sync"
    }
}

class MemorySyncStateStore : SyncStateStore {
    private val strings = HashMap<String, String>()
    private val longs = HashMap<String, Long>()

    @Synchronized override fun getString(key: String): String? = strings[key]
    @Synchronized override fun putString(key: String, value: String?) {
        if (value == null) strings.remove(key) else strings[key] = value
    }
    @Synchronized override fun getLong(key: String, default: Long): Long = longs[key] ?: default
    @Synchronized override fun putLong(key: String, value: Long) {
        longs[key] = value
    }
}

/**
 * Typed view of the sync state (SPEC 1, 4, 7). The secret is kept base64url-encoded and never
 * logged; [toString] leaves it out.
 */
class SyncState(private val store: SyncStateStore, private val defaultName: String, private val random: SecureRandom) {

    /** The sync secret `S`, or null while this device does not sync. */
    var secret: ByteArray?
        get() = store.getString(SECRET)?.let { runCatching { SyncBase64.decodeUrl(it) }.getOrNull() }?.takeIf { it.size == 32 }
        set(value) = store.putString(SECRET, value?.let { SyncBase64.encodeUrl(it) })

    val isOn: Boolean get() = secret != null

    /** This install's id (16 random bytes, base64url), made on first use and kept when sync stops. */
    val deviceId: String
        @Synchronized get() = store.getString(DEVICE_ID) ?: SyncBase64.encodeUrl(SyncCrypto.randomBytes(16, random)).also {
            store.putString(DEVICE_ID, it)
        }

    var deviceName: String
        get() = store.getString(DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: defaultName
        set(value) = store.putString(DEVICE_NAME, value.trim().take(60).ifBlank { null })

    var serverUrl: String?
        get() = store.getString(SERVER_URL)
        set(value) = store.putString(SERVER_URL, value)

    /** The highest batch id applied. */
    var cursor: Long
        get() = store.getLong(CURSOR, 0L)
        set(value) = store.putLong(CURSOR, value)

    /**
     * The highest id the post box gave this device's own uploads (deltas and snapshot parts)
     * since it began or last started again (0: none). The pull comes before the push, so the
     * cursor stays below this device's last push until its next pull; a post box restored to a
     * copy from in between has lost that push, which only this id shows (`last` below it, SPEC 7).
     */
    var highestOwnId: Long
        get() = store.getLong(HIGHEST_OWN_ID, 0L)
        set(value) = store.putLong(HIGHEST_OWN_ID, value)

    var deltasSinceSnapshot: Long
        get() = store.getLong(DELTAS, 0L)
        set(value) = store.putLong(DELTAS, value)

    /** When this device last made a snapshot or saw a new one appear. */
    var lastSnapshotAt: Long
        get() = store.getLong(SNAPSHOT_AT, 0L)
        set(value) = store.putLong(SNAPSHOT_AT, value)

    var snapshotGroup: String?
        get() = store.getString(SNAPSHOT_GROUP)
        set(value) = store.putString(SNAPSHOT_GROUP, value)

    var lastSuccessAt: Long
        get() = store.getLong(LAST_SUCCESS, 0L)
        set(value) = store.putLong(LAST_SUCCESS, value)

    /** The last failure in plain words (null after a successful sync). */
    var lastError: String?
        get() = store.getString(LAST_ERROR)
        set(value) = store.putString(LAST_ERROR, value)

    var lastErrorAt: Long
        get() = store.getLong(LAST_ERROR_AT, 0L)
        set(value) = store.putLong(LAST_ERROR_AT, value)

    /** Batches that could not be opened (damaged, wrong key); shown in Diagnostics. */
    var skippedBatches: Long
        get() = store.getLong(SKIPPED, 0L)
        set(value) = store.putLong(SKIPPED, value)

    /** The lowest id of a batch skipped because a newer app made it (0: none). */
    var newerBatchId: Long
        get() = store.getLong(NEWER_ID, 0L)
        set(value) = store.putLong(NEWER_ID, value)

    /** [SyncCodec.VERSION] of the app that skipped [newerBatchId]; after an update it is read again. */
    var newerSkippedBy: Long
        get() = store.getLong(NEWER_BY, 0L)
        set(value) = store.putLong(NEWER_BY, value)

    /** When a snapshot was last left out because the library needs more than 4 parts (0: never; Diagnostics). */
    var snapshotTooLargeAt: Long
        get() = store.getLong(TOO_LARGE_AT, 0L)
        set(value) = store.putLong(TOO_LARGE_AT, value)

    /**
     * The newest Clear watch history from another device that the app has not yet been told
     * about (its time, ms since 1970; 0: none); see [SyncEngine.onHistoryCleared]. Kept when sync
     * stops: the clear happened.
     */
    var historyClearedBefore: Long
        get() = store.getLong(HISTORY_CLEARED, 0L)
        set(value) = store.putLong(HISTORY_CLEARED, value)

    /**
     * True until a pull has read to the end after joining or starting again (a post box that
     * lost batches): this device's own batches are then applied too, not skipped as SPEC 4 says.
     * A device that synced with this space before (its id stays when sync stops) forgot its
     * removals when it joined, and what it removed while sync was off comes back only from its
     * own versions; after a lost database, applying them marks clean what the post box still
     * has, so only what it lost is sent again. Merging is idempotent: they cost only the
     * download. Kept here, not per sync, so a first sync that fails does not lose it.
     */
    var readOwnBatches: Boolean
        get() = store.getLong(READ_OWN, 0L) != 0L
        set(value) = store.putLong(READ_OWN, if (value) 1L else 0L)

    /**
     * True once the videos whose records carry a `short` kept by an app version from before the
     * field (SPEC 3) were marked ([SyncLibrary.markLegacyShorts]); kept when sync stops (no
     * version made since keeps it that way).
     */
    var legacyShortsMarked: Boolean
        get() = store.getLong(LEGACY_SHORTS, 0L) != 0L
        set(value) = store.putLong(LEGACY_SHORTS, if (value) 1L else 0L)

    /**
     * Names of the other devices (device id → name), as JSON: from each batch's `name` and from
     * the `names` a snapshot part passes on (SPEC 2), so a device that joins after the deltas
     * were deleted still knows them. This device's own is [deviceName].
     */
    var deviceNames: Map<String, String>
        get() = store.getString(DEVICE_NAMES)?.let { text ->
            runCatching { SyncJson.parseObject(text).mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap() }.getOrNull()
        } ?: emptyMap()
        set(value) = store.putString(DEVICE_NAMES, if (value.isEmpty()) null else SyncJson.write(value))

    /**
     * Starts syncing with [secret] at [url]: a fresh cursor and counters, and [readOwnBatches].
     * The secret, which turns sync on, is written last: SharedPreferences keeps its writes in
     * order, so a process that ends part way leaves sync off rather than on with an old address
     * or without [readOwnBatches].
     */
    fun begin(secret: ByteArray, url: String, now: Long, readOwnBatches: Boolean = false) {
        serverUrl = url
        cursor = 0L
        highestOwnId = 0L
        deltasSinceSnapshot = 0L
        lastSnapshotAt = now
        snapshotGroup = null
        lastError = null
        lastErrorAt = 0L
        newerBatchId = 0L
        newerSkippedBy = 0L
        snapshotTooLargeAt = 0L
        deviceNames = emptyMap()
        this.readOwnBatches = readOwnBatches
        this.secret = secret
    }

    /** Stops syncing: forgets the secret, the cursor and the counters; keeps the device id and name. */
    fun end() {
        secret = null
        cursor = 0L
        highestOwnId = 0L
        deltasSinceSnapshot = 0L
        lastSnapshotAt = 0L
        snapshotGroup = null
        lastSuccessAt = 0L
        lastError = null
        lastErrorAt = 0L
        newerBatchId = 0L
        newerSkippedBy = 0L
        snapshotTooLargeAt = 0L
        deviceNames = emptyMap()
        readOwnBatches = false
    }

    override fun toString(): String = "SyncState(on=$isOn, cursor=$cursor)"

    private companion object {
        const val SECRET = "secret"
        const val DEVICE_ID = "device_id"
        const val DEVICE_NAME = "device_name"
        const val SERVER_URL = "server_url"
        const val CURSOR = "cursor"
        const val HIGHEST_OWN_ID = "highest_own_id"
        const val DELTAS = "deltas_since_snapshot"
        const val SNAPSHOT_AT = "last_snapshot_at"
        const val SNAPSHOT_GROUP = "snapshot_group"
        const val LAST_SUCCESS = "last_success_at"
        const val LAST_ERROR = "last_error"
        const val LAST_ERROR_AT = "last_error_at"
        const val SKIPPED = "skipped_batches"
        const val NEWER_ID = "newer_batch_id"
        const val NEWER_BY = "newer_skipped_by"
        const val DEVICE_NAMES = "device_names"
        const val TOO_LARGE_AT = "snapshot_too_large_at"
        const val HISTORY_CLEARED = "history_cleared_before"
        const val READ_OWN = "read_own_batches"
        const val LEGACY_SHORTS = "legacy_shorts_marked"
    }
}
