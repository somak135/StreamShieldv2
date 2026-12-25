package com.example.sync

import com.example.data.formatAgo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What Settings → Sync shows. Times are ms since 1970; 0 = never. */
data class SyncUiState(
    val on: Boolean = false,
    /** A sync or another operation runs (the buttons wait). */
    val busy: Boolean = false,
    /** What an action started from Settings is doing, in plain words ("Joining…"). */
    val working: String? = null,
    val lastSyncedAt: Long = 0L,
    /** The last failed sync in plain words; null after a successful one. */
    val error: String? = null,
    /** The last action's failure in plain words (a start, a join, a scan), until one succeeds. */
    val message: String? = null,
    /** The post box in use (on), or the one "Start syncing" would use (off; "" = none set). */
    val serverUrl: String = "",
    /** This device's name, as the others see it. */
    val deviceName: String = "",
    /** Names of the other devices whose changes arrived here. */
    val otherDevices: List<String> = emptyList(),
    /** The space's devices from the post box; null until loaded, empty when they could not be. */
    val devices: List<SyncDevice>? = null,
    val devicesLoading: Boolean = false,
    /** Watched videos that stay on this phone, out of sync (local history, SPEC 4), counted when Devices opens. */
    val localHistory: Int = 0,
    /** The invitation QR code's text while it is shown (it holds the secret), and when it hides. */
    val invite: String? = null,
    val inviteUntil: Long = 0L,
    /** Changes waiting to be sent (as of the last operation). */
    val pending: Int = 0,
    /** Batches that could not be opened (Diagnostics). */
    val skippedBatches: Long = 0L,
    val newerVersionSeen: Boolean = false,
    /** When a snapshot was last left out because the library is too big for one (0: not now; Diagnostics). */
    val snapshotTooLargeAt: Long = 0L,
    /**
     * After a computer's join code was answered: the check code it must show too ("752 218",
     * SPEC 6), until the person closes the dialog.
     */
    val checkCode: String? = null,
    /** Setting up a post box stopped for something fixable on Cloudflare's side: "Try again" reuses the key. */
    val setupCanRetry: Boolean = false,
    /** ... and Cloudflare wants its Workers page opened once first (a new account's subdomain). */
    val setupOpenWorkersPage: Boolean = false,
    /** A pasted code waiting for the person's yes ([SyncController.confirmPaste]); never the code itself. */
    val pasteCheck: SyncPasteCheck? = null
)

/**
 * A pasted code asked about before it is used ("Paste a code"): someone else can fill a clipboard
 * far more easily than the camera's view (a message saying "copy this and tap Paste a code", or any
 * app writing it in the background), and a code is acted on at once. What it would do, and the
 * post box it names.
 */
data class SyncPasteCheck(
    /** True: a computer's join code (this library's key would be sent); false: an invitation (this phone would join). */
    val forComputer: Boolean,
    /** The post box the code names. */
    val postBox: String,
    /**
     * A computer's code naming another post box than this library's: this library's, for a
     * warning (a computer the person set up asks for the address this phone shows); else null.
     */
    val ownPostBox: String? = null
)

/**
 * The status line of Settings → Sync: "Synced · 2 minutes ago", what runs, or the last error
 * with when the last sync worked (SPEC 7: "No connection to the post box. Last synced 2 hours
 * ago."), so a phone that has been offline for a while says how old its library is.
 */
fun syncStatusLine(s: SyncUiState, now: Long = System.currentTimeMillis()): String = when {
    !s.on -> s.working ?: "Off"
    s.working != null -> s.working
    s.busy -> "Syncing…"
    s.error != null && s.lastSyncedAt > 0L -> "${s.error} Last synced ${formatAgo(s.lastSyncedAt, now)}."
    s.error != null -> s.error
    s.lastSyncedAt > 0L -> "Synced · ${formatAgo(s.lastSyncedAt, now)}"
    else -> "Not synced yet"
}

/**
 * Library sync as the app uses it: when to sync ([SyncScheduleRule]), what Settings shows
 * ([state]) and the actions behind Settings → Sync. The ViewModel makes one around the app's one
 * [SyncEngine] and passes the activity's visibility ([onAppVisible]); the engine reports local
 * changes through [SyncEngine.onLocalChange], history cleared on another device through
 * [SyncEngine.onHistoryCleared] and videos watched there through [SyncEngine.onWatchesArrived],
 * which this sets (and [close] clears).
 *
 * Every method may be called from any thread. Actions report their result through [notify] (the
 * app's banner); automatic syncs are silent, their failures show in the status line.
 */
class SyncController(
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
    /** The post box to start with, read when "Start syncing" is pressed (Settings may change it). */
    private val serverUrl: StateFlow<String>,
    /** Turns the hourly background job ([SyncWorker]) on or off. */
    private val scheduleBackground: (Boolean) -> Unit,
    /** A short result for the screen. */
    private val notify: (String) -> Unit = {},
    /** Each QR code text put on screen; test builds log it (emulators cannot scan), others ignore it. */
    private val codeShown: (String) -> Unit = {},
    private val timing: SyncScheduleRule.Timing = SyncScheduleRule.Timing(),
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Another device cleared the watch history before this time (ms since 1970): forget what this
     * device's own Clear history forgets outside the library ([SyncEngine.onHistoryCleared]).
     * Called on any thread; launch the work.
     */
    private val historyCleared: (Long) -> Unit = {},
    /**
     * This device joined a library and its first sync brought records in: lists built from the
     * library before (Home's For you, Quick picks) are out of date at once.
     */
    private val libraryArrived: () -> Unit = {},
    /**
     * Makes a post box in the person's Cloudflare account with their key ([CloudflareSetup.run]);
     * null where the app cannot (tests that do not need it). Blocking: called on an IO thread.
     */
    private val makePostBox: ((String, (CloudflareSetup.Step) -> Unit) -> CloudflareSetup.Result)? = null,
    /** Keeps a post box address as Settings → Sync → Post box (the one Start syncing uses). */
    private val saveServerUrl: (String) -> Unit = {},
    /**
     * A code shown with [codeShown] was hidden again (the sheet closed, its 2 minutes ended, the
     * app was left, sync stopped): a copy of it comes off the clipboard ([SyncClipboard.release]).
     * Called on the thread that hid it.
     */
    private val codeHidden: (String) -> Unit = {},
    /**
     * A sync brought watch records from another device ([SyncEngine.onWatchesArrived]): look
     * again whether to offer "Continue on another device". Called on any thread; keep it short.
     */
    private val watchesArrived: () -> Unit = {}
) {
    private data class Local(
        val working: String? = null,
        val message: String? = null,
        val devices: List<SyncDevice>? = null,
        val devicesLoading: Boolean = false,
        val localHistory: Int = 0,
        val invite: String? = null,
        val inviteUntil: Long = 0L,
        val checkCode: String? = null,
        val setupCanRetry: Boolean = false,
        val setupOpenWorkersPage: Boolean = false,
        val pasteCheck: SyncPasteCheck? = null
    )

    private val local = MutableStateFlow(Local())

    val state: StateFlow<SyncUiState> = combine(engine.status, local, serverUrl) { status, l, url ->
        SyncUiState(
            on = status.on,
            busy = status.busy || l.working != null,
            working = l.working,
            lastSyncedAt = status.lastSuccessAt,
            error = status.lastError,
            message = l.message,
            serverUrl = if (status.on) status.serverUrl.orEmpty() else url.trim(),
            deviceName = status.deviceName,
            otherDevices = status.otherDevices.values.distinct().sorted(),
            devices = l.devices,
            devicesLoading = l.devicesLoading,
            localHistory = l.localHistory,
            invite = if (status.on) l.invite else null,
            inviteUntil = l.inviteUntil,
            pending = status.pending,
            skippedBatches = status.skippedBatches,
            newerVersionSeen = status.newerVersionSeen,
            snapshotTooLargeAt = status.snapshotTooLargeAt,
            checkCode = l.checkCode,
            setupCanRetry = l.setupCanRetry && !status.on,
            setupOpenWorkersPage = l.setupOpenWorkersPage && !status.on,
            pasteCheck = l.pasteCheck
        )
    }.stateIn(scope, SharingStarted.Eagerly, SyncUiState(on = engine.isOn))

    private val lock = Any()
    /** Settings actions, one at a time ([act]). */
    private val actions = Mutex()
    private var visible = true
    private var shownBefore = false
    private var startJob: Job? = null
    /** A local change not yet in a sync that started after it. */
    private var changed = false
    private var firstChangeAt = 0L
    private var lastChangeAt = 0L
    /** When the last automatic or manual sync started. */
    private var lastSyncAt = 0L
    private var pushJob: Job? = null
    private var syncJob: Job? = null
    private var syncAgain = false
    /**
     * Playback stopped while the app was hidden and a sync ran ([onPlaybackStopped]): if that
     * sync ends well with records still waiting, it missed the stop, and one more runs at once.
     */
    private var stoppedDuringSync = false
    private var inviteJob: Job? = null
    /**
     * The key of a setup that stopped for something the person fixes on Cloudflare's side (an
     * email to confirm, the Workers page to open): kept in memory only, for [RETRY_KEY_MS], so
     * "Try again" needs no new key (the clipboard was cleared). Never stored or logged.
     */
    @Volatile private var retryKey: String? = null
    @Volatile private var retryKeyUntil = 0L
    /** A pasted code waiting for the person's yes ([SyncUiState.pasteCheck]): here only, never in [state] or a log. */
    @Volatile private var pastedCode: String? = null

    private val localChange: () -> Unit = { onLocalChange() }
    private val clearedElsewhere: (Long) -> Unit = { before -> historyCleared(before) }
    private val watchesElsewhere: () -> Unit = { watchesArrived() }

    init {
        engine.onLocalChange = localChange
        engine.onHistoryCleared = clearedElsewhere
        engine.onWatchesArrived = watchesElsewhere
        scheduleBackground(engine.isOn)
        scope.launch {
            engine.refreshStatus()
            // A clear a background sync applied while the app was not running.
            engine.deliverHistoryCleared()
        }
    }

    /** The ViewModel is going away: the engine (one per process) must not call into it any more. */
    fun close() {
        if (engine.onLocalChange === localChange) engine.onLocalChange = null
        if (engine.onHistoryCleared === clearedElsewhere) engine.onHistoryCleared = null
        if (engine.onWatchesArrived === watchesElsewhere) engine.onWatchesArrived = null
        synchronized(lock) { pushJob?.cancel() }
    }

    // ---- when to sync ----------------------------------------------------------------------------

    /** The app came to the front (true) or went to the background (false). */
    fun onAppVisible(visible: Boolean) {
        val first = synchronized(lock) {
            this.visible = visible
            (visible && !shownBefore).also { if (visible) shownBefore = true }
        }
        if (!visible) {
            // The invitation is hidden when the screen is left (SPEC 6), and a pasted code
            // waiting for a yes is forgotten with its question.
            hideInvite()
            cancelPaste()
            synchronized(lock) {
                pushJob?.cancel()
                startJob?.cancel()
            }
        }
        if (!engine.isOn) return
        if (visible) {
            val due = synchronized(lock) { SyncScheduleRule.syncOnShow(lastSyncAt, now(), timing) }
            when {
                // The first sync after the app starts waits a few seconds: a video opened at
                // once gets the connection first (as the update check does).
                due && first -> synchronized(lock) {
                    startJob?.cancel()
                    startJob = scope.launch {
                        delay(timing.startDelayMs)
                        autoSync()
                    }
                }
                due -> autoSync()
                // Changes made while hidden (playback in the background) get their own timer.
                synchronized(lock) { changed } -> schedulePush()
            }
        } else if (SyncScheduleRule.pushOnHide(synchronized(lock) { changed }, engine.status.value.pending)) {
            autoSync()
        }
    }

    /** The library changed here (called by the engine, on the writing thread). */
    fun onLocalChange() {
        val t = now()
        synchronized(lock) {
            changed = true
            if (firstChangeAt == 0L) firstChangeAt = t
            lastChangeAt = t
            if (!visible) return
        }
        schedulePush()
    }

    /**
     * Playback stopped (a pause written to the history that another device could offer, or the
     * playback service stopped): while the app is hidden, what waits is pushed once
     * ([SyncScheduleRule.pushOnPlaybackStopped]), so another device can offer to continue from
     * here. A sync running then (the push on leaving the app) usually takes the stop along (its
     * push reads the waiting records again after each batch); if it ends with records still
     * waiting, one more runs right after it ([stoppedDuringSync]), instead of the stop waiting
     * for the app to come back or the hourly sync. True when that push was started or may follow
     * the running one.
     */
    fun onPlaybackStopped(): Boolean {
        if (!engine.isOn) return false
        var due = false
        val push = synchronized(lock) {
            due = SyncScheduleRule.pushOnPlaybackStopped(visible, changed, lastSyncAt, now(), timing.stopGapMs)
            when {
                due -> true
                // Only the gap said no, because of the sync running now: see its end.
                !visible && changed && syncJob?.isActive == true -> {
                    stoppedDuringSync = true
                    true
                }
                else -> false
            }
        }
        if (due) autoSync()
        return push
    }

    private fun schedulePush() {
        synchronized(lock) {
            val wait = SyncScheduleRule.pushDelay(firstChangeAt, lastChangeAt, now(), timing)
            pushJob?.cancel()
            pushJob = scope.launch {
                delay(wait)
                autoSync()
            }
        }
    }

    /**
     * Syncs in the background (no banner). One at a time: asked again while one runs, it runs
     * once more afterwards. Not tied to [pushJob], so a later change cannot cancel a sync halfway.
     */
    private fun autoSync() {
        synchronized(lock) {
            if (!engine.isOn) return
            if (syncJob?.isActive == true) {
                syncAgain = true
                return
            }
            startedSync()
            val job = scope.launch {
                val result = engine.syncNow()
                synchronized(lock) {
                    if (!result.ok) {
                        changed = true
                    } else if (stoppedDuringSync && engine.status.value.pending > 0) {
                        // Playback stopped while this ran, after its push read the last records.
                        syncAgain = true
                    }
                    stoppedDuringSync = false
                }
            }
            syncJob = job
            job.invokeOnCompletion {
                val again = synchronized(lock) { syncAgain.also { syncAgain = false } }
                if (again) autoSync()
            }
        }
    }

    /** Called under [lock] when a sync starts: what changed so far goes with it. */
    private fun startedSync() {
        lastSyncAt = now()
        changed = false
        firstChangeAt = 0L
        pushJob?.cancel()
    }

    // ---- Settings → Sync -------------------------------------------------------------------------

    /** "Try again" after a setup stopped for something fixable: the same key, if still kept. */
    fun retryPostBoxSetup() {
        val key = retryKey?.takeIf { now() < retryKeyUntil }
        if (key == null) {
            retryKey = null
            local.update { it.copy(setupCanRetry = false, setupOpenWorkersPage = false) }
            say(NO_KEY_TO_RETRY)
            return
        }
        setUpPostBox(key)
    }

    /**
     * "Paste the key" (This is my first device, no post box yet): makes the post box in the
     * person's own Cloudflare account ([CloudflareSetup]), keeps its address and starts syncing.
     * The key goes to the setup only: it is never kept or logged.
     */
    fun setUpPostBox(key: String) {
        val make = makePostBox ?: return
        if (engine.isOn) return
        if (!CloudflareSetup.looksLikeKey(key)) {
            say(if (key.isBlank()) NO_KEY_COPIED else CloudflareSetup.NOT_A_KEY)
            return
        }
        local.update { it.copy(setupCanRetry = false, setupOpenWorkersPage = false) }
        act(CloudflareSetup.Step.CHECKING_KEY.words) {
            // Not a post box for a library sync could not start with (the key is not kept).
            engine.tooLargeToSync()?.let { return@act it }
            val made = try {
                withContext(Dispatchers.IO) { make(key) { step -> local.update { it.copy(working = step.words) } } }
            } catch (e: CloudflareSetupException) {
                val again = e.keyStillGood
                retryKey = if (again) key else null
                retryKeyUntil = if (again) now() + RETRY_KEY_MS else 0L
                local.update {
                    it.copy(setupCanRetry = again, setupOpenWorkersPage = e.reason == CloudflareSetupException.Reason.OPEN_WORKERS_PAGE)
                }
                return@act SyncResult(false, e.message ?: SETUP_FAILED)
            }
            retryKey = null
            retryKeyUntil = 0L
            saveServerUrl(made.url)
            if (!made.reachable) return@act SyncResult(false, ADDRESS_NOT_READY)
            local.update { it.copy(working = "Starting…") }
            synchronized(lock) { startedSync() }
            val started = engine.startNew(made.url)
            if (started.ok) {
                scheduleBackground(true)
                started.copy(message = POST_BOX_READY)
            } else started
        }
    }

    /** "Start syncing": a new library space at the post box set in Settings (or the build's). */
    fun start() {
        val url = serverUrl.value.trim()
        if (url.isEmpty()) {
            say(NO_POST_BOX)
            return
        }
        act("Starting…") {
            synchronized(lock) { startedSync() }
            engine.startNew(url).also { if (it.ok) scheduleBackground(true) }
        }
    }

    /**
     * "Paste a code" (next to every scan): what the clipboard held ([SyncPaste.decide]). A code
     * that would send this library's key or join another library is asked about first
     * ([SyncUiState.pasteCheck], then [confirmPaste]); then, and for every other code, it is
     * handled exactly as a scanned one ([onScanned]: the same messages, the check code for a
     * computer).
     */
    fun onPasted(paste: SyncPaste.Decision) {
        when (paste) {
            SyncPaste.Decision.Empty -> say(SyncPaste.NOTHING_TO_PASTE)
            SyncPaste.Decision.NotACode -> say(NOT_A_CODE)
            is SyncPaste.Decision.Code -> {
                val check = pasteCheck(paste.code)
                if (check == null) {
                    onScanned(paste.code)
                } else {
                    pastedCode = paste.code
                    // An earlier "Nothing to paste yet" no longer applies: a code was read.
                    local.update { it.copy(pasteCheck = check, message = null) }
                }
            }
        }
    }

    /**
     * What to ask before a pasted code is used, or null when it is used at once because nothing
     * leaves this phone: a computer's code while sync is off (refused), an invitation while on (it
     * only syncs the same library, or is refused).
     */
    private fun pasteCheck(code: String): SyncPasteCheck? = when (val qr = SyncCodec.parseQr(code)) {
        is SyncCodec.Qr.Invite -> if (engine.isOn) null else SyncPasteCheck(forComputer = false, postBox = qr.serverUrl)
        is SyncCodec.Qr.Join -> if (!engine.isOn) {
            null
        } else {
            val own = engine.status.value.serverUrl.orEmpty()
            SyncPasteCheck(
                forComputer = true,
                postBox = qr.serverUrl,
                ownPostBox = own.takeIf { it.isNotBlank() && !SyncPaste.samePostBox(it, qr.serverUrl) }
            )
        }
        null -> null
    }

    /** The pasted code's question was answered yes: it is used as a scanned one. */
    fun confirmPaste() {
        val code = pastedCode ?: return
        pastedCode = null
        local.update { it.copy(pasteCheck = null) }
        onScanned(code)
    }

    /** The pasted code's question was answered no (or the app was left): the code is forgotten. */
    fun cancelPaste() {
        pastedCode = null
        if (local.value.pasteCheck != null) local.update { it.copy(pasteCheck = null) }
    }

    /**
     * A scanned code ("Join" or "Add a computer", or the test builds' broadcast), or a pasted one
     * ([onPasted]): an invitation joins that library; a computer's join code gets this library's
     * secret through the post box.
     */
    fun onScanned(text: String) {
        when (SyncCodec.parseQr(text)) {
            is SyncCodec.Qr.Invite -> act("Joining…") {
                synchronized(lock) { startedSync() }
                engine.joinFromInvite(text).also {
                    if (it.ok) scheduleBackground(true)
                    if (it.ok && it.received > 0) libraryArrived()
                }
            }
            is SyncCodec.Qr.Join ->
                if (!engine.isOn) say(JOIN_CODE_WHILE_OFF)
                else act("Sending…") {
                    // The computer joins only once the person sees the same code on both (SPEC 6).
                    engine.sendToJoiner(text).also { r -> r.checkCode?.let { code -> local.update { it.copy(checkCode = code) } } }
                }
            null -> say(NOT_A_CODE)
        }
    }

    /** The check code's dialog was closed. */
    fun dismissCheckCode() {
        local.update { it.copy(checkCode = null) }
    }

    /** The scanner could not be used (its plain-words reason). */
    fun onScanFailed(message: String) = say(message)

    /** "Sync now". */
    fun syncNow() {
        act("Syncing…") {
            synchronized(lock) { startedSync() }
            engine.syncNow().also { if (!it.ok) synchronized(lock) { changed = true } }
        }
    }

    /** Test builds only (the TEST_SNAPSHOT broadcast): a snapshot now, not after 7 days or 2,000 batches. */
    fun snapshotNow() {
        act("Saving a snapshot…") { engine.snapshotNow() }
    }

    /** "Stop syncing on this phone" (after its confirmation): the library stays. */
    fun stop() {
        hideInvite()
        cancelPaste()
        synchronized(lock) {
            pushJob?.cancel()
            changed = false
            firstChangeAt = 0L
        }
        // Queued behind an action that runs (act), never dropped.
        act("Stopping…") {
            engine.stop().also {
                scheduleBackground(false)
                local.update { l -> l.copy(devices = null, checkCode = null) }
            }
        }
    }

    /** "Add a device": shows the invitation QR code for 2 minutes. */
    fun showInvite() {
        val qr = engine.inviteQr() ?: return
        synchronized(lock) {
            inviteJob?.cancel()
            local.update { it.copy(invite = qr, inviteUntil = now() + timing.inviteShownMs) }
            inviteJob = scope.launch {
                delay(timing.inviteShownMs)
                removeInvite()
            }
        }
        codeShown(qr)
    }

    /** The invitation sheet was closed (or the screen left): the code goes. */
    fun hideInvite() {
        synchronized(lock) { inviteJob?.cancel() }
        removeInvite()
    }

    /** Takes the invitation off the screen and says so ([codeHidden]), if one was shown. */
    private fun removeInvite() {
        var hidden: String? = null
        local.update { l ->
            hidden = l.invite
            if (l.invite != null) l.copy(invite = null, inviteUntil = 0L) else l
        }
        hidden?.let(codeHidden)
    }

    /** "Devices": the space's devices with when each was last seen. */
    fun loadDevices() {
        if (!engine.isOn) return
        local.update { it.copy(devicesLoading = true) }
        scope.launch {
            // One count, only when the list is opened.
            val localHistory = try {
                engine.localHistoryCount()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                0
            }
            local.update { it.copy(localHistory = localHistory) }
            val list = try {
                engine.devices()
            } finally {
                local.update { it.copy(devicesLoading = false) }
            }
            // This device first, then the most recently seen.
            val sorted = list.sortedWith(compareByDescending<SyncDevice> { d -> d.isThisDevice }.thenByDescending { d -> d.lastSeen })
            local.update { it.copy(devices = sorted) }
        }
    }

    /**
     * Runs a Settings action, shows "working" meanwhile and reports its result. Actions run one
     * at a time in the order asked: one asked while another runs waits for it (a Stop confirmed
     * during Sync now, a computer's code scanned meanwhile), it is never dropped. Started
     * undispatched so the queue takes them in call order.
     */
    private fun act(working: String, block: suspend () -> SyncResult) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            actions.withLock {
                local.update { it.copy(working = working) }
                var result: SyncResult? = null
                try {
                    result = block()
                } finally {
                    // One update: the screen never shows "done" with the old message.
                    val r = result
                    local.update { it.copy(working = null, message = if (r == null) it.message else if (r.ok) null else r.message) }
                }
                // A check code has its own dialog; the banner would only repeat it.
                result?.takeIf { it.checkCode == null }?.let { notify(it.message) }
            }
        }
    }

    private fun say(message: String) {
        local.update { it.copy(message = message) }
        notify(message)
    }

    companion object {
        /** Test builds only (-PwebviewDebug=true): a "scanned" code by broadcast, string extra [TEST_SCAN_EXTRA]. */
        const val TEST_SCAN_ACTION = "com.example.sync.TEST_SCAN"
        const val TEST_SCAN_EXTRA = "code"
        /** Test builds only: upload a snapshot now ([snapshotNow]), to test catching up from one. */
        const val TEST_SNAPSHOT_ACTION = "com.example.sync.TEST_SNAPSHOT"

        const val NO_POST_BOX = "Set the post box address first (Post box, below)."
        const val NO_KEY_COPIED =
            "Nothing to paste yet. On Cloudflare's page, tap Copy next to the new key, then Paste the key here."
        const val SETUP_FAILED = "Setting up the post box failed. Try again."
        const val NO_KEY_TO_RETRY = "Make a new key with Open Cloudflare, then Paste the key."
        /** How long a key is kept for "Try again" (in memory only). */
        const val RETRY_KEY_MS = 30 * 60_000L
        const val POST_BOX_READY = "Your post box is ready and sync is on. You can delete the key on Cloudflare now."
        const val ADDRESS_NOT_READY =
            "Your post box is ready, but its new address doesn't answer yet. In a few minutes, tap This is my first device again."
        const val NOT_A_CODE = "This is not a StreamShield sync code."
        const val JOIN_CODE_WHILE_OFF =
            "That code adds a computer to a library that syncs. Start syncing here first, or scan an invitation."
    }
}
