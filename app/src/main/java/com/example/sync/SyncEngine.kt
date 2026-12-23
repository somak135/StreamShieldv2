package com.example.sync

import android.content.Context
import android.os.Build
import com.example.data.StreamShieldDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.security.KeyPair
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Library sync for this device: history and resume positions, subscriptions, likes, Watch
 * later, playlists, feedback and searches, kept in step with the person's other devices through
 * an encrypted post box (the contract is `sync/SPEC.md`). No account: devices that share one
 * secret form a space.
 *
 * ## Public API (for the UI and app wiring)
 *
 * Use the app's one engine, [getInstance] (the ViewModel and a background worker must share
 * it: operations exclude each other only within one engine), and hand [recorder] to the
 * library: `LibraryRepository(dao, engine.recorder)` and `BackupManager(db, prefs, engine.recorder)`.
 * The recorder does nothing while sync is off.
 *
 * Every operation is a suspend function that never throws (except coroutine cancellation) and
 * returns a [SyncResult] whose [SyncResult.message] is short plain text for the screen.
 * Operations never overlap (one [Mutex]); call them from any coroutine, they move to the IO
 * dispatcher themselves.
 *
 * - [startNew] (serverUrl): "Start syncing" on the first device: makes the secret, creates the
 *   space, marks the library to be sent and syncs.
 * - [inviteQr]: the text of this device's invitation QR code (holds the secret: show it only
 *   on request, hide it after 2 minutes or when the screen is left). [joinFromInvite] (the
 *   scanned text) joins with it on the new device.
 * - Joining with a code, for a device that cannot scan (computers) or when the new device
 *   shows the code: the new device calls [makeJoinCode] (serverUrl), shows [JoinCode.qr], then
 *   [awaitRendezvous] (polls every 2 s for up to 10 minutes; cancel the coroutine to give up).
 *   The existing phone scans it and calls [sendToJoiner] (the scanned text).
 *   [SyncCodec.parseQr] tells the two kinds of code apart.
 * - [syncNow]: pull, push, and a snapshot when one is due (SPEC 4). Call it on start, when
 *   the app comes to the front, about 30 s after [onLocalChange] fires, when the app goes to
 *   the background, and from an hourly background job (WorkManager, needs a network).
 * - [stop]: "Stop syncing on this device"; the library stays.
 * - [status] (a StateFlow) and [refreshStatus]: on/off, last success and last error in plain
 *   words, changes waiting to be sent, skipped batches, a newer app seen, other devices' names.
 * - [devices]: the space's devices with names and when they were last seen.
 * - [setDeviceName]: the name other devices see (default: the phone's model, e.g. "Pixel 9 Pro").
 *
 * Nothing secret (the secret, the auth token, keys) is logged or put in a message.
 */
class SyncEngine(
    private val db: StreamShieldDatabase,
    store: SyncStateStore,
    private val http: OkHttpClient = defaultHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
    defaultDeviceName: String = defaultName(),
    private val config: Config = Config()
) {
    /** Tunables; tests make them small. */
    data class Config(
        val snapshotEveryMs: Long = 7L * DAY_MS,
        val snapshotAfterDeltas: Long = 2_000,
        val tombstoneKeepMs: Long = 365L * DAY_MS,
        val recordsPerBatch: Int = 500,
        /** Most delta batches sent per [syncNow]; the rest go next time. */
        val maxBatchesPerSync: Int = 200,
        val pageSize: Int = 100,
        val maxBlobChars: Int = 1_500_000,
        /** Uncompressed JSON per snapshot part; gzip and base64 keep the sealed part well under [maxBlobChars]. */
        val snapshotPartBytes: Int = 1_000_000,
        val rendezvousPollMs: Long = 2_000,
        val rendezvousTimeoutMs: Long = 10 * 60_000L
    )

    private val state = SyncState(store, defaultDeviceName, random)
    private val library = SyncLibrary(db, { state.deviceId }, now, random)
    private val mutex = Mutex()

    private val _status = MutableStateFlow(readStatus(pending = 0, busy = false))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** Called (on the writing thread) after each recorded local change while sync is on. */
    @Volatile
    var onLocalChange: (() -> Unit)? = null

    /** Give this to [com.example.data.LibraryRepository] and [com.example.data.BackupManager]. */
    val recorder: SyncRecorder = Recorder()

    val isOn: Boolean get() = state.isOn
    val deviceId: String get() = state.deviceId

    // ---- starting and joining -------------------------------------------------------------------

    suspend fun startNew(serverUrl: String): SyncResult = locked {
        if (state.isOn) return@locked SyncResult(false, "This device already syncs.")
        val url = serverUrl.trim()
        if (!SyncCodec.isServerUrl(url)) return@locked SyncResult(false, "That sync server address is not valid.")
        val secret = SyncCrypto.randomBytes(32, random)
        val keys = SyncCrypto.deriveKeys(secret)
        try {
            SyncClient(url, http).createSpace(auth(keys))
        } catch (e: Exception) {
            return@locked fail(e)
        }
        state.begin(secret, url, now())
        library.markAllForJoin()
        val result = syncLocked()
        if (result.ok) result.copy(message = "Syncing is on.") else result
    }

    /** The invitation QR text (contains the secret), or null while sync is off. */
    fun inviteQr(): String? {
        val secret = state.secret ?: return null
        val url = state.serverUrl ?: return null
        return SyncCodec.inviteQr(url, secret)
    }

    suspend fun joinFromInvite(qrText: String): SyncResult {
        val qr = SyncCodec.parseQr(qrText) as? SyncCodec.Qr.Invite
            ?: return SyncResult(false, "This is not a StreamShield sync code.")
        return join(qr.secret, qr.serverUrl, from = "")
    }

    /** A new device's join code: show [JoinCode.qr], then call [awaitRendezvous]. */
    fun makeJoinCode(serverUrl: String): JoinCode {
        val url = serverUrl.trim()
        val keyPair = SyncCrypto.newKeyPair(random)
        val rid = SyncBase64.encodeUrl(SyncCrypto.randomBytes(16, random))
        return JoinCode(SyncCodec.joinQr(url, rid, SyncCrypto.encodePublic(keyPair.public)), rid, url, keyPair)
    }

    /** Waits (every 2 s, up to 10 minutes) for a device to scan [code], then joins its space. */
    suspend fun awaitRendezvous(code: JoinCode): SyncResult {
        val client = SyncClient(code.serverUrl, http)
        val attempts = (config.rendezvousTimeoutMs / config.rendezvousPollMs.coerceAtLeast(1)).coerceAtLeast(1)
        for (i in 0 until attempts) {
            val found = try {
                withContext(Dispatchers.IO) { client.getRendezvous(code.rid) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // no connection for a moment, or too many tries: keep waiting
            }
            if (found != null) {
                val payload = try {
                    val other = SyncCrypto.decodePublic(SyncBase64.decodeUrl(found.pub))
                    val key = SyncCrypto.joinKey(SyncCrypto.sharedSecret(code.keyPair.private, other), code.rid)
                    SyncCodec.decodeJoinPayload(SyncCrypto.open(key, SyncCrypto.joinAad(code.rid), found.blob))
                } catch (e: Exception) {
                    null
                } ?: return SyncResult(false, "The code could not be read. Show a new one.")
                return join(payload.secret, payload.serverUrl, payload.from)
            }
            delay(config.rendezvousPollMs)
        }
        return SyncResult(false, "The code expired. Show a new one.")
    }

    /** On a syncing device: sends this space to the new device whose join code was scanned. */
    suspend fun sendToJoiner(joinQrText: String): SyncResult = withContext(Dispatchers.IO) {
        val qr = SyncCodec.parseQr(joinQrText) as? SyncCodec.Qr.Join
            ?: return@withContext SyncResult(false, "This is not a StreamShield join code.")
        val secret = state.secret ?: return@withContext SyncResult(false, "Sync is off on this device.")
        val url = state.serverUrl ?: return@withContext SyncResult(false, "Sync is off on this device.")
        try {
            val keyPair = SyncCrypto.newKeyPair(random)
            val key = SyncCrypto.joinKey(SyncCrypto.sharedSecret(keyPair.private, SyncCrypto.decodePublic(qr.publicKey)), qr.rid)
            val payload = SyncCodec.encodeJoinPayload(SyncCodec.JoinPayload(secret, url, state.deviceName))
            val blob = SyncCrypto.seal(key, SyncCrypto.joinAad(qr.rid), payload, random)
            SyncClient(qr.serverUrl, http).putRendezvous(qr.rid, SyncBase64.encodeUrl(SyncCrypto.encodePublic(keyPair.public)), blob)
            SyncResult(true, "Sent. The other device joins in a moment.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncHttpException) {
            if (e.status == 409) SyncResult(false, "This code was already used. Show a new one.") else fail(e)
        } catch (e: Exception) {
            fail(e)
        }
    }

    private suspend fun join(secret: ByteArray, serverUrl: String, from: String): SyncResult = locked {
        if (state.isOn) {
            return@locked if (state.secret?.contentEquals(secret) == true) {
                syncLocked()
            } else {
                SyncResult(false, "This device already syncs with another library. Stop syncing first.")
            }
        }
        val keys = SyncCrypto.deriveKeys(secret)
        try {
            SyncClient(serverUrl, http).createSpace(auth(keys))
        } catch (e: Exception) {
            return@locked fail(e)
        }
        state.begin(secret, serverUrl, now())
        // Marked before the first pull (the same result as after it): local versions then
        // merge with the space's like any others, and nothing is lost on either side.
        library.markAllForJoin()
        val result = syncLocked()
        if (!result.ok) result else result.copy(message = if (from.isBlank()) "Joined. Your library is syncing." else "Joined $from. Your library is syncing.")
    }

    // ---- syncing ----------------------------------------------------------------------------------

    suspend fun syncNow(): SyncResult = locked { syncLocked() }

    /** Uploads a snapshot now (normally done by [syncNow] every 7 days or after 2,000 batches). */
    suspend fun snapshotNow(): SyncResult = locked {
        val keys = state.secret?.let { SyncCrypto.deriveKeys(it) } ?: return@locked SyncResult(false, "Sync is off.")
        val url = state.serverUrl ?: return@locked SyncResult(false, "Sync is off.")
        try {
            uploadSnapshot(SyncClient(url, http), auth(keys), keys)
            SyncResult(true, "Snapshot saved.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    suspend fun stop(): SyncResult = locked {
        state.end()
        library.forgetDirty()
        SyncResult(true, "Sync is off on this device. Your library stays.")
    }

    fun setDeviceName(name: String) {
        state.deviceName = name
        _status.value = _status.value.copy(deviceName = state.deviceName)
    }

    /** The space's devices (this one included), or an empty list without a connection. */
    suspend fun devices(): List<SyncDevice> = withContext(Dispatchers.IO) {
        val keys = state.secret?.let { SyncCrypto.deriveKeys(it) } ?: return@withContext emptyList()
        val url = state.serverUrl ?: return@withContext emptyList()
        val names = state.deviceNames
        try {
            SyncClient(url, http).devices(auth(keys)).map {
                val self = it.device == state.deviceId
                SyncDevice(it.device, if (self) state.deviceName else names[it.device] ?: "Another device", it.first, it.last, self)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun refreshStatus(): SyncStatus {
        val pending = withContext(Dispatchers.IO) { runCatching { library.pendingCount() }.getOrDefault(0) }
        return readStatus(pending, mutex.isLocked).also { _status.value = it }
    }

    private suspend fun syncLocked(): SyncResult {
        val keys = state.secret?.let { SyncCrypto.deriveKeys(it) } ?: return SyncResult(false, "Sync is off.")
        val url = state.serverUrl ?: return SyncResult(false, "Sync is off.")
        val client = SyncClient(url, http)
        val auth = auth(keys)
        return try {
            val received = pull(client, auth, keys)
            val sent = push(client, auth, keys)
            if (now() - state.lastSnapshotAt >= config.snapshotEveryMs || state.deltasSinceSnapshot >= config.snapshotAfterDeltas) {
                uploadSnapshot(client, auth, keys)
            }
            state.lastSuccessAt = now()
            state.lastError = null
            val note = if (state.newerBatchId > 0) " A newer version of StreamShield is syncing; update to keep up." else ""
            SyncResult(true, (if (received + sent > 0) "Synced." else "Up to date.") + note, received, sent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    /** Fetches and applies everything after the cursor (SPEC 4, "Pull"); returns records that changed the library. */
    private suspend fun pull(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys): Int {
        // After an update, read again what an older version of this app had to skip.
        if (state.newerBatchId > 0 && SyncCodec.VERSION > state.newerSkippedBy) {
            state.cursor = minOf(state.cursor, state.newerBatchId - 1)
            state.newerBatchId = 0
        }
        var received = 0
        var page = client.batches(auth, state.cursor, config.pageSize)
        noteSnapshot(page.snapshot)
        val snapshot = page.snapshot
        // Deltas up to the snapshot's base were deleted: what they held is in the snapshot.
        if (snapshot != null && state.cursor < snapshot.base) {
            received += applySnapshot(client, auth, keys)
            page = client.batches(auth, state.cursor, config.pageSize)
        }
        while (true) {
            for (b in page.batches) {
                if (b.id <= state.cursor) continue
                if (b.device != auth.deviceId && b.kind == SyncCodec.KIND_DELTA) received += applyBatch(keys, b.device, b.kind, b.blob, b.id)
                state.cursor = b.id
                state.deltasSinceSnapshot = state.deltasSinceSnapshot + 1
            }
            if (!page.more || page.batches.isEmpty()) break
            page = client.batches(auth, state.cursor, config.pageSize)
        }
        return received
    }

    private suspend fun applySnapshot(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys): Int {
        val snapshot = client.snapshot(auth) ?: return 0
        var received = 0
        for (part in snapshot.parts.sortedBy { it.part }) {
            // A snapshot from a newer app: after an update, start again from the beginning.
            received += applyBatch(keys, part.device, SyncCodec.KIND_SNAPSHOT, part.blob, newerId = 1)
        }
        state.cursor = maxOf(state.cursor, snapshot.base)
        state.snapshotGroup = snapshot.group
        return received
    }

    /** Opens and applies one batch; a damaged one is skipped and counted (SPEC 7). */
    private suspend fun applyBatch(keys: SyncKeys, device: String, kind: String, blob: String, newerId: Long): Int = try {
        val batch = SyncCodec.openBatch(keys, device, kind, blob)
        noteName(device, batch.name)
        library.apply(batch.records)
    } catch (e: SyncBatchException) {
        if (e.newerVersion) {
            if (state.newerBatchId == 0L || newerId < state.newerBatchId) {
                state.newerBatchId = newerId
                state.newerSkippedBy = SyncCodec.VERSION.toLong()
            }
        } else {
            state.skippedBatches = state.skippedBatches + 1
        }
        0
    }

    /** Sends dirty records in batches of at most 500 (SPEC 4, "Push"); returns how many were sent. */
    private suspend fun push(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys): Int {
        var sent = 0
        repeat(config.maxBatchesPerSync) {
            val records = library.preparePush(config.recordsPerBatch)
            if (records.isEmpty()) return sent
            sendDelta(client, auth, keys, records)
            library.markSent(records)
            sent += records.size
        }
        return sent
    }

    private fun sendDelta(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys, records: List<SyncRecord>) {
        val blob = SyncCodec.sealBatch(keys, auth.deviceId, SyncCodec.KIND_DELTA, SyncCodec.encodeBatch(auth.deviceId, state.deviceName, now(), records))
        if (blob.length > config.maxBlobChars && records.size > 1) {
            sendDelta(client, auth, keys, records.subList(0, records.size / 2))
            sendDelta(client, auth, keys, records.subList(records.size / 2, records.size))
        } else {
            client.postDelta(auth, blob)
        }
    }

    /** The whole state as a snapshot group, parts of at most 1.5 MB sealed, `base` = the cursor. */
    private suspend fun uploadSnapshot(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys) {
        val records = library.snapshotRecords(now() - config.tombstoneKeepMs)
        val parts = sealSnapshotParts(keys, auth.deviceId, records)
        val group = SyncBase64.encodeUrl(SyncCrypto.randomBytes(16, random))
        val base = state.cursor
        parts.forEachIndexed { i, blob -> client.postSnapshotPart(auth, blob, group, i, parts.size, base) }
        state.snapshotGroup = group
        state.lastSnapshotAt = now()
        state.deltasSinceSnapshot = 0
    }

    private fun sealSnapshotParts(keys: SyncKeys, deviceId: String, records: List<SyncRecord>): List<String> {
        val out = ArrayList<String>()
        val at = now()
        fun add(list: List<SyncRecord>) {
            val blob = SyncCodec.sealBatch(keys, deviceId, SyncCodec.KIND_SNAPSHOT, SyncCodec.encodeBatch(deviceId, state.deviceName, at, list))
            when {
                blob.length <= config.maxBlobChars -> out += blob
                list.size > 1 -> {
                    add(list.subList(0, list.size / 2))
                    add(list.subList(list.size / 2, list.size))
                }
                // A single record larger than a part cannot be sent; it is left out.
            }
        }
        var chunk = ArrayList<SyncRecord>()
        var bytes = 0
        for (r in records) {
            val size = SyncJson.write(r.toJson()).toByteArray(Charsets.UTF_8).size + 1
            if (chunk.isNotEmpty() && bytes + size > config.snapshotPartBytes) {
                add(chunk)
                chunk = ArrayList()
                bytes = 0
            }
            chunk += r
            bytes += size
        }
        add(chunk)
        return out
    }

    /** Someone else made a snapshot: the 7-day and 2,000-delta counts start again. */
    private fun noteSnapshot(info: SyncClient.SnapshotInfo?) {
        if (info == null || info.group == state.snapshotGroup) return
        state.snapshotGroup = info.group
        state.lastSnapshotAt = now()
        state.deltasSinceSnapshot = 0
    }

    private fun noteName(device: String, name: String) {
        if (name.isBlank() || device == state.deviceId) return
        val names = state.deviceNames
        if (names[device] != name) state.deviceNames = names + (device to name.take(60))
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun auth(keys: SyncKeys) = SyncClient.Auth(keys.spaceId, keys.authToken, state.deviceId)

    /** Runs [block] alone (no other operation meanwhile) on the IO dispatcher, then refreshes [status]. */
    private suspend fun locked(block: suspend () -> SyncResult): SyncResult = mutex.withLock {
        _status.value = _status.value.copy(busy = true)
        val result = try {
            withContext(Dispatchers.IO) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
        val pending = withContext(Dispatchers.IO) { runCatching { library.pendingCount() }.getOrDefault(0) }
        _status.value = readStatus(pending, busy = false)
        result
    }

    private fun fail(e: Exception): SyncResult {
        val message = plainMessage(e)
        if (state.isOn) {
            state.lastError = message
            state.lastErrorAt = now()
        }
        return SyncResult(false, message)
    }

    private fun readStatus(pending: Int, busy: Boolean) = SyncStatus(
        on = state.isOn,
        busy = busy,
        deviceName = state.deviceName,
        serverUrl = state.serverUrl,
        lastSuccessAt = state.lastSuccessAt,
        lastError = state.lastError,
        lastErrorAt = state.lastErrorAt,
        pending = pending,
        skippedBatches = state.skippedBatches,
        newerVersionSeen = state.newerBatchId > 0,
        otherDevices = state.deviceNames
    )

    /** The real recorder: records local changes while sync is on; never throws into the library. */
    private inner class Recorder : SyncRecorder {
        private suspend inline fun guard(crossinline block: suspend () -> Unit) {
            if (!state.isOn) return
            try {
                block()
                onLocalChange?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed mark is caught up by the next snapshot or join; the library must not fail.
            }
        }

        override suspend fun watchChanged(videoId: String) = guard { library.recordLocal(SyncTypes.WATCH, videoId) }
        override suspend fun watchCleared() = guard { library.recordClear(SyncTypes.WATCH) }
        override suspend fun searchesCleared() = guard { library.recordClear(SyncTypes.SEARCH) }
        override suspend fun subscriptionChanged(channelId: String) = guard { library.recordLocal(SyncTypes.SUB, channelId) }
        override suspend fun feedbackChanged(targetId: String, type: String) =
            guard { library.recordLocal(SyncTypes.FB, SyncRecord.fbKey(type, targetId)) }
        override suspend fun searchChanged(query: String) = guard { library.recordLocal(SyncTypes.SEARCH, query) }
        override suspend fun playlistChanged(localId: Long) = guard { library.recordPlaylist(localId) }
        override suspend fun playlistDeleting(localId: Long) = guard { library.recordPlaylistDeleting(localId) }
        override suspend fun playlistItemsChanging(playlistLocalId: Long) = guard { library.renumberIfNeeded(playlistLocalId) }
        override suspend fun playlistItemChanged(playlistLocalId: Long, videoId: String) =
            guard { library.recordItem(playlistLocalId, videoId) }

        override suspend fun <T> recordingAllChanges(block: suspend () -> T): T {
            if (!state.isOn) return block()
            val before = try {
                library.liveFingerprints()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val result = block()
            if (before != null) guard { library.recordDifferences(before) }
            return result
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        fun defaultName(): String = (Build.MODEL ?: "").trim().ifBlank { "Android phone" }

        @Volatile
        private var instance: SyncEngine? = null

        /** The app's engine (one per process): the app's database and the `sync` preferences file. */
        fun getInstance(context: Context): SyncEngine = instance ?: synchronized(this) {
            instance ?: SyncEngine(StreamShieldDatabase.getInstance(context), PrefsSyncStateStore(context)).also { instance = it }
        }

        /** Short plain words for a failure (no codes, no secrets). */
        fun plainMessage(e: Throwable): String = when (e) {
            is SyncHttpException -> when {
                e.status == 401 -> "The sync server did not accept this device. Set up sync again."
                e.status == 404 && e.code == "no_space" -> "The sync server no longer has this library. Set up sync again."
                e.status == 409 -> "Could not start syncing. Try again."
                e.status == 413 -> "Too much to send at once."
                e.status == 429 -> "Too many tries. Sync tries again later."
                e.status == 507 -> "The sync space is full."
                e.status >= 500 -> "The sync server has a problem. Sync tries again later."
                else -> "The sync server refused the request."
            }
            is IOException -> "No connection to the sync server."
            else -> "Sync failed."
        }
    }
}

/** What an operation did, in plain words for the screen. */
data class SyncResult(val ok: Boolean, val message: String, val received: Int = 0, val sent: Int = 0)

/** What the sync settings show. Times are ms since 1970; 0 = never. */
data class SyncStatus(
    val on: Boolean,
    val busy: Boolean,
    val deviceName: String,
    val serverUrl: String?,
    val lastSuccessAt: Long,
    val lastError: String?,
    val lastErrorAt: Long,
    /** Local changes waiting to be sent. */
    val pending: Int,
    /** Batches that could not be opened (Diagnostics). */
    val skippedBatches: Long,
    val newerVersionSeen: Boolean,
    /** Names of the other devices whose changes arrived (device id → name). */
    val otherDevices: Map<String, String>
)

/** One device of the space. */
data class SyncDevice(val id: String, val name: String, val firstSeen: Long, val lastSeen: Long, val isThisDevice: Boolean)

/** A new device's join code: show [qr]; it waits at [rid] with its own key pair. */
class JoinCode internal constructor(val qr: String, val rid: String, val serverUrl: String, internal val keyPair: KeyPair) {
    override fun toString() = "JoinCode(rid=$rid)"
}
