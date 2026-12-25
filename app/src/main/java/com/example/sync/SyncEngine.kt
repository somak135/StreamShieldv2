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
 *   The existing phone scans it and calls [sendToJoiner] (the scanned text), which returns the
 *   check code to show ([SyncResult.checkCode], "752 218"). [awaitRendezvous] returns the same
 *   code and a [JoinOffer]; the new device joins with [confirmJoin] only after the user said the
 *   two codes match (SPEC 6), and otherwise drops the offer.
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
        /**
         * Uncompressed JSON tried first for a snapshot part. gzip usually shrinks it 4-6 times; a
         * part that seals larger than [maxBlobChars] is cut again to fit (with the size measured).
         */
        val snapshotPartBytes: Int = 6_000_000,
        /** Most parts the post box takes for one snapshot (SPEC 5, 413 `too_large`). */
        val maxSnapshotParts: Int = MAX_SNAPSHOT_PARTS,
        val rendezvousPollMs: Long = 2_000,
        val rendezvousTimeoutMs: Long = 10 * 60_000L,
        /**
         * The whole call to a post box a scanned or pasted code names (joining from an
         * invitation, answering a computer's join code), whatever its routes and DNS fallback
         * add up to; see [codeHttp].
         */
        val codeCallTimeoutMs: Long = 20_000
    )

    /**
     * For calls to the post box a code names. That address may not work from this phone (a
     * computer's post box on its own localhost, a test post box only the PC reaches): the person
     * waits on "Joining…" or "Sending…", so the call ends after [Config.codeCallTimeoutMs] even
     * when several addresses of the name, or the DNS fallback, are tried one after the other
     * (each connection may take 15 s). Shares [http]'s connections. A shorter whole-call limit
     * [http] has already (0: none) is kept: a code's post box never waits longer than the others.
     */
    private val codeHttp: OkHttpClient by lazy {
        val own = http.callTimeoutMillis.toLong()
        val limit = if (own > 0) minOf(own, config.codeCallTimeoutMs) else config.codeCallTimeoutMs
        http.newBuilder().callTimeout(limit, TimeUnit.MILLISECONDS).build()
    }

    private val state = SyncState(store, defaultDeviceName, random)
    private val library = SyncLibrary(db, { state.deviceId }, now, random) { before ->
        synchronized(state) { state.historyClearedBefore = maxOf(state.historyClearedBefore, before) }
    }
    private val mutex = Mutex()

    private val _status = MutableStateFlow(readStatus(pending = 0, busy = false))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** Called (on the writing thread) after each recorded local change while sync is on. */
    @Volatile
    var onLocalChange: (() -> Unit)? = null

    /**
     * Called after an operation that applied another device's Clear watch history, with its time
     * (ms since 1970), on the thread that called the operation (keep it short: launch the work).
     * The library and this device's plays from before it are gone already; the app forgets what
     * its own Clear history also forgets (the For you and Music logs, Home's topics). A clear
     * applied while nobody listens (a background sync without the app) is kept in the sync state
     * until [deliverHistoryCleared].
     */
    @Volatile
    var onHistoryCleared: ((before: Long) -> Unit)? = null

    /**
     * Called after an operation that applied watch records from another device (a video watched
     * or removed there), on the thread that called the operation (keep it short): the app looks
     * again whether to offer "Continue on another device" ([continueOffer]). Not kept for later
     * when nobody listens: the app looks again anyway when it comes to the front.
     */
    @Volatile
    var onWatchesArrived: (() -> Unit)? = null

    /** Hands a waiting history clear (see [onHistoryCleared]) to the listener, if there is one. */
    fun deliverHistoryCleared() {
        val listener = onHistoryCleared ?: return
        val before = synchronized(state) {
            state.historyClearedBefore.also { if (it != 0L) state.historyClearedBefore = 0L }
        }
        if (before != 0L) listener(before)
    }

    /** Give this to [com.example.data.LibraryRepository] and [com.example.data.BackupManager]. */
    val recorder: SyncRecorder = Recorder()

    val isOn: Boolean get() = state.isOn
    val deviceId: String get() = state.deviceId

    // ---- starting and joining -------------------------------------------------------------------

    /**
     * Starts a new library space. Like [joinFromInvite] / [confirmJoin], it refuses a library
     * larger than sync can carry ([tooLargeToSync]).
     */
    suspend fun startNew(serverUrl: String): SyncResult = locked {
        if (state.isOn) return@locked SyncResult(false, "This device already syncs.")
        val url = serverUrl.trim()
        badAddress(url)?.let { return@locked it }
        tooLargeToSync()?.let { return@locked it }
        val secret = SyncCrypto.randomBytes(32, random)
        val keys = SyncCrypto.deriveKeys(secret)
        try {
            SyncClient(url, http).createSpace(auth(keys))
        } catch (e: Exception) {
            return@locked fail(e)
        }
        markThenBegin(secret, url, readOwnBatches = false)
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

    /**
     * Waits (every 2 s, up to 10 minutes) for a device to scan [code]. Joins nothing: the result
     * carries a [JoinOffer] and the check code to show ("Check that Pixel 9 Pro shows 752 218");
     * join with [confirmJoin] once the user says it matches the other device's (SPEC 6).
     */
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
                val offer = try {
                    val other = SyncCrypto.decodePublic(SyncBase64.decodeUrl(found.pub))
                    val z = SyncCrypto.sharedSecret(code.keyPair.private, other)
                    val payload = SyncCodec.decodeJoinPayload(SyncCrypto.open(SyncCrypto.joinKey(z, code.rid), SyncCrypto.joinAad(code.rid), found.blob))
                    payload?.let { JoinOffer(it.secret, it.serverUrl, it.from, SyncCrypto.showCheckCode(SyncCrypto.checkCode(z, code.rid))) }
                } catch (e: Exception) {
                    null
                } ?: return SyncResult(false, "The code could not be read. Show a new one.")
                val who = offer.from.ifBlank { "the other device" }
                return SyncResult(true, "Check that $who shows ${offer.checkCode}.", checkCode = offer.checkCode, offer = offer)
            }
            delay(config.rendezvousPollMs)
        }
        return SyncResult(false, "The code expired. Show a new one.")
    }

    /** Joins the library [offer] came with; only after the user saw that both devices show its check code. */
    suspend fun confirmJoin(offer: JoinOffer): SyncResult = join(offer.secret, offer.serverUrl, offer.from)

    /**
     * On a syncing device: sends this space to the new device whose join code was scanned. On
     * success [SyncResult.checkCode] is the code to show ("Check that the computer shows 752 218").
     */
    suspend fun sendToJoiner(joinQrText: String): SyncResult = withContext(Dispatchers.IO) {
        val qr = SyncCodec.parseQr(joinQrText) as? SyncCodec.Qr.Join
            ?: return@withContext SyncResult(false, "This is not a StreamShield join code.")
        val secret = state.secret ?: return@withContext SyncResult(false, "Sync is off on this device.")
        val url = state.serverUrl ?: return@withContext SyncResult(false, "Sync is off on this device.")
        badAddress(qr.serverUrl)?.let { return@withContext it }
        try {
            val keyPair = SyncCrypto.newKeyPair(random)
            val z = SyncCrypto.sharedSecret(keyPair.private, SyncCrypto.decodePublic(qr.publicKey))
            val key = SyncCrypto.joinKey(z, qr.rid)
            val payload = SyncCodec.encodeJoinPayload(SyncCodec.JoinPayload(secret, url, state.deviceName))
            val blob = SyncCrypto.seal(key, SyncCrypto.joinAad(qr.rid), payload, random)
            SyncClient(qr.serverUrl, codeHttp).putRendezvous(qr.rid, SyncBase64.encodeUrl(SyncCrypto.encodePublic(keyPair.public)), blob)
            val check = SyncCrypto.showCheckCode(SyncCrypto.checkCode(z, qr.rid))
            SyncResult(true, "Check that the computer shows $check.", checkCode = check)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncHttpException) {
            if (e.status == 409) SyncResult(false, CODE_ALREADY_USED) else fail(e)
        } catch (e: IOException) {
            // The computer's post box, not this phone's: its sync status stays as it is.
            SyncResult(false, unreachableMessage(qr.serverUrl))
        } catch (e: Exception) {
            fail(e)
        }
    }

    private suspend fun join(secret: ByteArray, serverUrl: String, from: String): SyncResult = locked {
        badAddress(serverUrl)?.let { return@locked it }
        if (state.isOn) {
            return@locked if (state.secret?.contentEquals(secret) == true) {
                syncLocked()
            } else {
                SyncResult(false, "This device already syncs with another library. Stop syncing first.")
            }
        }
        tooLargeToSync()?.let { return@locked it }
        val keys = SyncCrypto.deriveKeys(secret)
        try {
            SyncClient(serverUrl, codeHttp).createSpace(auth(keys))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing changed yet: no connection to the address the code named says which one
            // it was (one this phone cannot open), so the person can check it and scan again.
            return@locked if (e is IOException && e !is SyncHttpException) SyncResult(false, unreachableMessage(serverUrl)) else fail(e)
        }
        // Marked before the first pull (the same result as after it): local versions then
        // merge with the space's like any others, and nothing is lost on either side.
        // Its own batches are read too (with the same device id, it may have synced with this
        // space before): what it removed before joining was forgotten and comes back from them,
        // and its removals the space has must win again over older versions from other devices.
        markThenBegin(secret, serverUrl, readOwnBatches = true)
        val result = syncLocked()
        if (!result.ok) result else result.copy(message = if (from.isBlank()) "Joined. Your library is syncing." else "Joined $from. Your library is syncing.")
    }

    /**
     * Marks the library for a start or join ([SyncLibrary.markAllForJoin]: its old removals
     * forgotten, live records to be sent), then turns sync on ([SyncState.begin]). In this order,
     * as the extension does: cut short in between (the marking failed, the process ended), this
     * device does not sync, and starting or joining again marks again. Turned on first, it
     * would sync without the marking: its old removals applied against the space and put in its
     * snapshots, its library sent only when the next snapshot versions it (up to 7 days), and
     * Join again only syncs.
     *
     * The recorder works meanwhile ([joining]): a library change that waited for the marking's
     * transaction comes to it before sync is on, and would otherwise not be sent.
     */
    private suspend fun markThenBegin(secret: ByteArray, url: String, readOwnBatches: Boolean) {
        joining = true
        try {
            library.markAllForJoin()
            state.begin(secret, url, now(), readOwnBatches)
        } finally {
            joining = false
        }
    }

    /**
     * Why this library cannot start syncing, or null. A library whose synced part is above
     * [SyncBudget.RECORDS] would be marked and pushed whole, but its snapshot would never fit
     * four parts: the post box would keep every delta until its space is full and sync would
     * then stop for good. Refusing up front keeps the library as it is and says why. Local
     * history (imported history more than 90 days old, SPEC 4) does not count: it stays on this
     * phone, so a large import does not stop sync. Also asked by Settings before a post box is
     * set up ([SyncController.setUpPostBox]).
     */
    suspend fun tooLargeToSync(): SyncResult? {
        val records = withContext(Dispatchers.IO) { db.libraryDao().syncedRowCount() }
        return if (records > SyncBudget.RECORDS) SyncResult(false, SyncBudget.tooLargeMessage(records)) else null
    }

    /** How many watched videos stay on this phone, out of sync (local history, SPEC 4); one count. */
    suspend fun localHistoryCount(): Int = withContext(Dispatchers.IO) { db.libraryDao().localHistoryCount() }

    /** True while [markThenBegin] runs: the recorder records as if sync were on. */
    @Volatile
    private var joining = false

    /** Whether the recorder records local changes: sync is on, or a start or join is marking the library. */
    private val recording: Boolean get() = joining || state.isOn

    // ---- syncing ----------------------------------------------------------------------------------

    suspend fun syncNow(): SyncResult = locked { syncLocked() }

    /** Uploads a snapshot now (normally done by [syncNow] every 7 days or after 2,000 batches). */
    suspend fun snapshotNow(): SyncResult = locked {
        val keys = state.secret?.let { SyncCrypto.deriveKeys(it) } ?: return@locked SyncResult(false, "Sync is off.")
        val url = state.serverUrl ?: return@locked SyncResult(false, "Sync is off.")
        // Its snapshot would delete batches it could not read (SPEC 4, "Batches from a newer version").
        if (state.newerBatchId > 0) return@locked SyncResult(false, "Update StreamShield first: a newer version is syncing.")
        try {
            if (uploadSnapshot(SyncClient(url, http), auth(keys), keys)) SyncResult(true, "Snapshot saved.")
            else SyncResult(false, SNAPSHOT_TOO_LARGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    suspend fun stop(): SyncResult = locked {
        state.end()
        library.markStopped()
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

    /**
     * "Continue on another device": what [ContinueRule] offers now from the newest watch records
     * (one small query), or none while sync is off. [newestLocalAt]: when this device last watched
     * something as far as the caller knows (0: only the records say); [dismissedKey] and
     * [playingVideoId] as in [ContinueRule] ("" for none).
     */
    suspend fun continueOffer(now: Long, dismissedKey: String, playingVideoId: String, newestLocalAt: Long = 0L): ContinueRule.Result =
        withContext(Dispatchers.IO) {
            if (!state.isOn) return@withContext ContinueRule.Result(null, "sync off")
            val self = state.deviceId
            val rows = db.syncDao().newestWatches(ContinueRule.CANDIDATES)
            ContinueRule.decide(rows.map { it.toCandidate(self) }, now, self, newestLocalAt, dismissedKey, playingVideoId, state.deviceNames)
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
        val pass = Pass()
        markLegacyShortsOnce()
        return try {
            var received: Int
            var sent: Int
            try {
                received = pull(client, auth, keys, pass)
                sent = push(client, auth, keys)
            } catch (e: SyncHttpException) {
                if (e.status != 404 || e.code != "no_space") throw e
                // The post box deleted the library (unused for 180 days) or lost it: make it
                // again with the same secret and send everything, as when starting (SPEC 7).
                // Once only: a second no_space is a failure like any other.
                recreateSpace(client, auth)
                received = pull(client, auth, keys, pass)
                sent = push(client, auth, keys)
            }
            val due = now() - state.lastSnapshotAt >= config.snapshotEveryMs || state.deltasSinceSnapshot >= config.snapshotAfterDeltas
            // Not while batches from a newer app wait unread: this snapshot would delete them
            // (SPEC 4, "Batches from a newer version").
            if (due && state.newerBatchId == 0L) uploadSnapshot(client, auth, keys)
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

    /** What happens at most once in one sync. */
    private class Pass {
        /** Everything was pulled again from 0 because the post box had lost batches (SPEC 7). */
        var startedAgain = false
    }

    /**
     * Once after the update that knows `short` (SPEC 3): videos whose records an older version
     * kept it for are marked as Shorts ([SyncLibrary.markLegacyShorts]). A failure only means the
     * next sync tries again; the sync itself goes on.
     */
    private suspend fun markLegacyShortsOnce() {
        if (state.legacyShortsMarked) return
        try {
            library.markLegacyShorts()
            state.legacyShortsMarked = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Tried again at the next sync.
        }
    }

    /**
     * The space is gone from the post box (404 `no_space`): the same space again, everything to
     * send (SPEC 7). Marked before the space is made: if this is cut short (the job cancelled,
     * the process ended), the next sync finds no space again and does it all again; made first,
     * an empty space would be found and the library never sent to it.
     */
    private suspend fun recreateSpace(client: SyncClient, auth: SyncClient.Auth) {
        library.markAllForSpaceAgain()
        client.createSpace(auth)
        state.snapshotGroup = null
        state.deltasSinceSnapshot = 0L
        state.lastSnapshotAt = now()
        // What a newer app sent went with the space; nothing is left to read again.
        readFromStart()
    }

    /**
     * Pulls everything again from 0 and sends everything this device holds, each version as it
     * is (removals included: the same space). Applying what the post box still has (this
     * device's own batches too, [SyncState.readOwnBatches]) marks those records clean again, so
     * only what it lost is sent. Batches from a newer app that are still there are noted again
     * as they are read.
     *
     * Marked first (one transaction), then the cursor reset: if the marking is cut short, the
     * cursor is still above `last` and the next sync starts again. The other way round, a cursor
     * of 0 with nothing marked would never start again, and what the post box lost was not sent.
     */
    private suspend fun startAgain() {
        library.markAllForSpaceAgain()
        readFromStart()
    }

    /** The cursor back to 0, reading this device's own batches too; what was skipped or uploaded before is forgotten. */
    private fun readFromStart() {
        state.readOwnBatches = true
        state.newerBatchId = 0L
        state.newerSkippedBy = 0L
        state.highestOwnId = 0L
        state.cursor = 0L
    }

    /** Fetches and applies everything after the cursor (SPEC 4, "Pull"); returns records that changed the library. */
    private suspend fun pull(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys, pass: Pass): Int {
        // After an update, read again what an older version of this app had to skip.
        if (state.newerBatchId > 0 && SyncCodec.VERSION > state.newerSkippedBy) {
            state.cursor = minOf(state.cursor, state.newerBatchId - 1)
            state.newerBatchId = 0
        }
        var received = 0
        var fetched: String? = null
        var readOwn = state.readOwnBatches
        var page = client.batches(auth, state.cursor, config.pageSize)
        while (true) {
            // A post box that lost its database, or was restored from an older copy, gives out
            // ids again from a lower number: with the cursor above the highest it ever gave out,
            // every new batch would be skipped and what it lost never sent again. Start again
            // from 0 (SPEC 7; the space is there, so it is not made again). The same when an id
            // it gave this device's own uploads is above it: the cursor is still below this
            // device's last push (the pull comes first), and that push is gone, its records
            // marked clean. Once per sync, so a post box that keeps answering a low `last`
            // cannot keep this device busy.
            val last = page.last
            if (last != null && maxOf(state.cursor, state.highestOwnId) > last && !pass.startedAgain) {
                pass.startedAgain = true
                startAgain()
                readOwn = true
                page = client.batches(auth, state.cursor, config.pageSize)
                continue
            }
            noteSnapshot(page.snapshot)
            val snapshot = page.snapshot
            // Deltas up to the snapshot's base may have been deleted: what they held is in the
            // snapshot (SPEC 4, "Catching up from a snapshot"). Asked on every page, as another
            // device may compact meanwhile; each group at most once per pull.
            if (snapshot != null && state.cursor < snapshot.base && snapshot.group != fetched) {
                fetched = snapshot.group
                received += applySnapshot(client, auth, keys, last)
                page = client.batches(auth, state.cursor, config.pageSize)
                continue
            }
            for (b in page.batches) {
                if (b.id <= state.cursor) continue
                // Its own batches are skipped (SPEC 4), except after joining or starting again.
                if ((b.device != auth.deviceId || readOwn) && b.kind == SyncCodec.KIND_DELTA) {
                    val changed = applyBatch(keys, b.device, b.kind, b.blob)
                    if (changed == null) noteNewer(b.id) else received += changed
                }
                state.cursor = b.id
                state.deltasSinceSnapshot = state.deltasSinceSnapshot + 1
            }
            if (!page.more || page.batches.isEmpty()) break
            page = client.batches(auth, state.cursor, config.pageSize)
        }
        // Read to the end: what this device had of its own in the space is applied.
        if (readOwn) state.readOwnBatches = false
        return received
    }

    /**
     * Applies the latest snapshot and moves the cursor to its `base`. Not past [last] (the
     * highest id the post box had given out, if it said). The post box refuses a snapshot whose
     * base is above every batch id it holds (sync/server's `postSnapshotPart`), so a stored one
     * is always below `last`; this is a defence against a post box that does not check (SPEC 5
     * does not say it must). There, a base above `last` came from a device that had not yet
     * noticed the post box lost batches, and with the cursor there this device would skip the
     * batches given those ids again (and start again at every sync); the cursor stays instead
     * and the deltas after it are read as usual.
     */
    private suspend fun applySnapshot(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys, last: Long?): Int {
        val snapshot = client.snapshot(auth) ?: return 0
        val from = state.cursor + 1
        var received = 0
        for (part in snapshot.parts.sortedBy { it.part }) {
            val changed = applyBatch(keys, part.device, SyncCodec.KIND_SNAPSHOT, part.blob)
            if (changed == null) {
                // A newer app's snapshot (all its parts are): after an update, read again from
                // just after the cursor this device had (SPEC 4).
                noteNewer(from)
                break
            }
            received += changed
        }
        if (last == null || snapshot.base <= last) state.cursor = maxOf(state.cursor, snapshot.base)
        state.snapshotGroup = snapshot.group
        return received
    }

    /**
     * Opens and applies one batch: the records that changed the library, or null if a newer app
     * made it (it is skipped). A damaged one is skipped and counted (SPEC 7).
     */
    private suspend fun applyBatch(keys: SyncKeys, device: String, kind: String, blob: String): Int? = try {
        val batch = SyncCodec.openBatch(keys, device, kind, blob)
        noteNames(device, batch)
        library.apply(batch.records)
    } catch (e: SyncBatchException) {
        if (e.newerVersion) {
            null
        } else {
            state.skippedBatches = state.skippedBatches + 1
            0
        }
    }

    /** A batch from a newer app was skipped at [id] (`skippedFrom`, SPEC 4): the smallest is kept. */
    private fun noteNewer(id: Long) {
        if (state.newerBatchId == 0L || id < state.newerBatchId) state.newerBatchId = id
        state.newerSkippedBy = SyncCodec.VERSION.toLong()
    }

    /**
     * Sends dirty records in batches of at most 500 (SPEC 4, "Push"); returns how many were sent.
     * A full space (507 `space_full`) is compacted once per push: a snapshot replaces the deltas
     * it holds (the post box takes one that frees as much as it adds, SPEC 5), then the batch is
     * sent again. Without that a space filled by deltas stayed full for good, as every sync
     * failed at the push before its snapshot was tried.
     */
    private suspend fun push(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys): Int {
        var sent = 0
        var compacted = false
        repeat(config.maxBatchesPerSync) {
            val records = library.preparePush(config.recordsPerBatch)
            if (records.isEmpty()) return sent
            try {
                sendDelta(client, auth, keys, records)
            } catch (e: SyncHttpException) {
                // Not while batches from a newer app wait unread: the snapshot would delete them.
                if (e.status != 507 || compacted || state.newerBatchId != 0L) throw e
                compacted = true
                if (!uploadSnapshot(client, auth, keys)) throw e
                // Half of a split batch may be stored already; storing it twice does no harm.
                sendDelta(client, auth, keys, records)
            }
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
            noteOwnId(client.postDelta(auth, blob))
        }
    }

    /** The post box stored one of this device's uploads under [id] ([SyncState.highestOwnId]). */
    private fun noteOwnId(id: Long) {
        if (id > state.highestOwnId) state.highestOwnId = id
    }

    /**
     * The whole state as a snapshot group of at most [Config.maxSnapshotParts] parts of at most
     * 1.5 MB sealed, `base` = the cursor. A state that needs more parts is not sent (SPEC 4): it
     * is noted for Diagnostics and tried again at the next occasion (7 days or 2,000 batches
     * later, not at every sync). Returns whether it was sent.
     *
     * One the post box refuses (the error is thrown) is also tried again at the next occasion,
     * not at every sync: each try seals the whole library, megabytes for a large one.
     */
    private suspend fun uploadSnapshot(client: SyncClient, auth: SyncClient.Auth, keys: SyncKeys): Boolean {
        val records = library.snapshotRecords(now() - config.tombstoneKeepMs)
        val parts = sealSnapshotParts(keys, auth.deviceId, records)
        if (parts == null) {
            state.snapshotTooLargeAt = now()
            state.lastSnapshotAt = now()
            state.deltasSinceSnapshot = 0
            return false
        }
        val group = SyncBase64.encodeUrl(SyncCrypto.randomBytes(16, random))
        val base = state.cursor
        try {
            parts.forEachIndexed { i, blob -> noteOwnId(client.postSnapshotPart(auth, blob, group, i, parts.size, base)) }
        } catch (e: SyncHttpException) {
            state.lastSnapshotAt = now()
            state.deltasSinceSnapshot = 0
            throw e
        }
        state.snapshotGroup = group
        state.lastSnapshotAt = now()
        state.deltasSinceSnapshot = 0
        state.snapshotTooLargeAt = 0L
        return true
    }

    /**
     * Seals [records] in parts of at most [Config.maxBlobChars], filled as far as they go: a part
     * starts at [Config.snapshotPartBytes] of JSON, and one that seals too large is cut to about
     * 90% of a part by the size just measured (gzip's ratio varies with the library). Null when
     * more than [Config.maxSnapshotParts] parts would be needed (sealing stops there).
     */
    private fun sealSnapshotParts(keys: SyncKeys, deviceId: String, records: List<SyncRecord>): List<String>? {
        val at = now()
        // Every name this device knows, its own included: the deltas that brought them go (SPEC 2).
        val names = state.deviceNames + (deviceId to state.deviceName)
        fun seal(list: List<SyncRecord>) =
            SyncCodec.sealBatch(keys, deviceId, SyncCodec.KIND_SNAPSHOT, SyncCodec.encodeBatch(deviceId, state.deviceName, at, list, names))
        if (records.isEmpty()) return listOf(seal(records))
        val sizes = IntArray(records.size) { SyncJson.write(records[it].toJson()).toByteArray(Charsets.UTF_8).size + 1 }
        val out = ArrayList<String>()
        var target = config.snapshotPartBytes.toLong().coerceAtLeast(1)
        var i = 0
        while (i < records.size) {
            var end = i
            var bytes = 0L
            while (end < records.size && (end == i || bytes + sizes[end] <= target)) {
                bytes += sizes[end]
                end++
            }
            val blob = seal(records.subList(i, end))
            when {
                blob.length <= config.maxBlobChars -> {
                    if (out.size >= config.maxSnapshotParts) return null
                    out += blob
                    i = end
                }
                // A single record larger than a part cannot be sent; it is left out.
                end - i == 1 -> i = end
                else -> target = minOf(bytes - 1, (bytes * 0.9 * config.maxBlobChars / blob.length).toLong()).coerceAtLeast(1)
            }
        }
        return out.ifEmpty { listOf(seal(emptyList())) }
    }

    /** Someone else made a snapshot: the 7-day and 2,000-delta counts start again. */
    private fun noteSnapshot(info: SyncClient.SnapshotInfo?) {
        if (info == null || info.group == state.snapshotGroup) return
        state.snapshotGroup = info.group
        state.lastSnapshotAt = now()
        state.deltasSinceSnapshot = 0
    }

    /**
     * Keeps the device names [batch] carries for the devices list (SPEC 2): those a snapshot
     * part passes on (`names`), then its sender's own (`name`), which wins for the sender.
     * This device's own name is never taken from another.
     */
    private fun noteNames(device: String, batch: SyncBatch) {
        val names = state.deviceNames
        val next = LinkedHashMap(names)
        fun keep(id: String, name: String) {
            if (name.isNotBlank() && id.isNotBlank() && id != state.deviceId) next[id] = name.take(60)
        }
        for ((id, name) in batch.names) keep(id, name)
        keep(device, batch.name)
        if (next != names) state.deviceNames = next
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun auth(keys: SyncKeys) = SyncClient.Auth(keys.spaceId, keys.authToken, state.deviceId)

    /** Why [url] cannot be used as a post box (null: it can): Android refuses plain http. */
    private fun badAddress(url: String): SyncResult? = when {
        SyncCodec.isAllowedServerUrl(url) -> null
        SyncCodec.isServerUrl(url.trim()) -> SyncResult(false, SyncCodec.HTTPS_ONLY)
        else -> SyncResult(false, "That post box address is not valid.")
    }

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
        deliverHistoryCleared()
        if (library.takeWatchesApplied() > 0) onWatchesArrived?.invoke()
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
        snapshotTooLargeAt = state.snapshotTooLargeAt,
        otherDevices = state.deviceNames
    )

    /**
     * The real recorder: records local changes while sync is on, or while a start or join marks
     * the library ([recording]); never throws into the library.
     */
    private inner class Recorder : SyncRecorder {
        private suspend inline fun guard(crossinline block: suspend () -> Unit) {
            if (!recording) return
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
        override suspend fun feedbackChanged(targetId: String, type: String) = guard { library.recordFeedback(type, targetId) }
        override suspend fun searchChanged(query: String) = guard { library.recordLocal(SyncTypes.SEARCH, query) }
        override suspend fun playlistChanged(localId: Long) = guard { library.recordPlaylist(localId) }
        override suspend fun playlistDeleting(localId: Long) = guard { library.recordPlaylistDeleting(localId) }
        override suspend fun playlistItemsChanging(playlistLocalId: Long) = guard { library.renumberIfNeeded(playlistLocalId) }
        override suspend fun playlistItemChanged(playlistLocalId: Long, videoId: String) =
            guard { library.recordItem(playlistLocalId, videoId) }

        override suspend fun <T> videoDetailsChanging(videoId: String, write: suspend () -> T): T {
            if (!recording) return write()
            try {
                return library.keepingRecords(videoId, write)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Rolled back, the write with it: write without keeping (the library must not fail).
            }
            return write()
        }

        override suspend fun watchesChanged(videoIds: Collection<String>) {
            if (videoIds.isEmpty()) return
            guard { library.recordWatches(videoIds) }
        }

        override suspend fun <T> videosDetailsChanging(videoIds: Collection<String>, write: suspend () -> T): T {
            if (!recording || videoIds.isEmpty()) return write()
            try {
                return library.keepingRecordsOf(videoIds, write)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // As videoDetailsChanging: write without keeping (the library must not fail).
            }
            return write()
        }

        override suspend fun <T> recordingAllChanges(block: suspend () -> T): T {
            if (!recording) return block()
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

        override suspend fun localHistoryVersion(): Long {
            if (!recording) return 0L
            return try {
                library.localHistoryVersion()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Now is above every clear this device made or applied (clocks permitting).
                now()
            }
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** Most parts of one snapshot the post box accepts (SPEC 5). */
        const val MAX_SNAPSHOT_PARTS = 4

        /** A computer's join code that someone (or this phone) already answered (SPEC 6). */
        const val CODE_ALREADY_USED = "This code was already used. Make a new one on the computer."

        const val SNAPSHOT_TOO_LARGE = "The library is too big for a snapshot. Changes still sync."

        /**
         * A code named a post box this phone could not reach (no connection, or no answer within
         * [Config.codeCallTimeoutMs]), with its address as the code gave it.
         */
        fun unreachableMessage(serverUrl: String): String =
            "Could not reach the post box at ${serverUrl.trim().trimEnd('/')}. Check that this phone can open it, then try again."

        val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                // A new post box's address the phone looked up too early (FallbackDns).
                .dns(FallbackDns())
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

        /** Short plain words for a failure (no codes, no secrets). The server is "the post box", as in Settings. */
        fun plainMessage(e: Throwable): String = when (e) {
            is SyncHttpException -> when {
                e.status == 401 -> "The post box did not accept this device. Stop syncing, then join again."
                // Made again at once (SPEC 7); seen only if that failed too.
                e.status == 404 && e.code == "no_space" -> "The post box no longer has this library. Sync tries again later."
                e.status == 409 -> "Could not start syncing. Try again."
                e.status == 413 -> "Too much to send at once."
                e.status == 429 -> "Too many tries. Sync tries again later."
                e.status == 507 -> "The post box is full. Sync tries again later."
                e.status >= 500 -> "The post box has a problem. Sync tries again later."
                else -> "The post box refused the request."
            }
            is IOException -> "No connection to the post box."
            else -> "Sync failed."
        }
    }
}

/**
 * How many records a library may hold for library sync to keep working. A device's snapshot
 * (SPEC 4) holds its whole library in at most four parts of 1.5 MB sealed; a library that does not
 * fit is never snapshotted, so the post box keeps every delta until its 50 MB space is full and
 * sync stops for good (SPEC 5, `space_full`: the compacting snapshot does not fit either). A
 * watch record with titles as varied as real text seals to about 135-170 characters (Latin to
 * Chinese titles; ImportSyncTest measures it, December 2026), so four parts carry about
 * 35,000-45,000; [RECORDS] stays about 30 % below the Chinese case, for the library to grow. (It
 * was 30,000 until the measurement used varied titles: with 20 words, records sealed to 85-110.)
 * Only what syncs counts: local history (imported history more than 90 days old, SPEC 4;
 * [com.example.data.WatchEntryEntity.localOnly]) stays on the phone, at any size. An import with
 * sync on adds the history that syncs only up to it ([com.example.imports.ImportWriter.planHistory]);
 * Start syncing and Join refuse a library whose synced part is above it ([SyncEngine.startNew]),
 * since its first snapshot would already fail.
 */
object SyncBudget {
    const val RECORDS = 25_000

    /** New watched videos an import may add: null without sync (no limit). */
    fun historyAllowance(syncOn: Boolean, librarySize: Int, otherNewRecords: Int, budget: Int = RECORDS): Int? =
        if (!syncOn) null else (budget - librarySize - otherNewRecords).coerceAtLeast(0)

    /** Why Start syncing or Join did nothing with a library of [records] records. */
    fun tooLargeMessage(records: Int): String =
        "Sync was not turned on: this phone's library has ${format(records)} items that sync (mostly watched videos), " +
            "more than library sync can carry (about ${format(RECORDS)}). With more, it would stop working once the post box is full. " +
            "Clearing the watch history (You → History) makes room."

    private fun format(n: Int): String = String.format(java.util.Locale.US, "%,d", n)
}

/**
 * What an operation did, in plain words for the screen. [checkCode] ("752 218") is set when a
 * join code was answered or received (SPEC 6), and [offer] when one was received.
 */
data class SyncResult(
    val ok: Boolean,
    val message: String,
    val received: Int = 0,
    val sent: Int = 0,
    val checkCode: String? = null,
    val offer: JoinOffer? = null
)

/**
 * What a join code received (SPEC 6): a library's secret and post box, from the device named
 * [from]. Join it with [SyncEngine.confirmJoin] only once the user saw [checkCode] on both
 * devices; otherwise drop it. [toString] leaves the secret out.
 */
class JoinOffer internal constructor(internal val secret: ByteArray, internal val serverUrl: String, val from: String, val checkCode: String) {
    override fun toString() = "JoinOffer(from=$from)"
}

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
    /** When a snapshot was last left out because the library needs more than 4 parts (0: not now; Diagnostics). */
    val snapshotTooLargeAt: Long = 0L,
    /** Names of the other devices whose changes arrived or that a snapshot named (device id → name). */
    val otherDevices: Map<String, String>
)

/** One device of the space. */
data class SyncDevice(val id: String, val name: String, val firstSeen: Long, val lastSeen: Long, val isThisDevice: Boolean)

/** A new device's join code: show [qr]; it waits at [rid] with its own key pair. */
class JoinCode internal constructor(val qr: String, val rid: String, val serverUrl: String, internal val keyPair: KeyPair) {
    override fun toString() = "JoinCode(rid=$rid)"
}
