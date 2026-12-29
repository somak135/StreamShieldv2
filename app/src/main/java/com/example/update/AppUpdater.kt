package com.example.update

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What the You tab's card and Settings show about updates. */
data class UpdateUiState(
    val installedCode: Int = 0,
    val installedName: String = "",
    /** The commit this build was made from (BuildConfig.GIT_COMMIT; "unknown" in AI Studio). */
    val installedCommit: String = "",
    /**
     * This copy is signed with StreamShield's key ([AppSigning]); null until known. Updates are
     * offered only when true: a copy signed with another key updates from where it came from.
     */
    val officialKey: Boolean? = null,
    /** A release notice for this build (`notice.json`, [NoticeRule]) not dismissed; null for none. */
    val notice: ReleaseNotice? = null,
    /** The builds this phone takes (Settings → App → Test builds). */
    val channel: UpdateChannel = UpdateChannel.STABLE,
    /** The newest build of [channel], as last checked (null: not checked, or nothing published). */
    val latest: LatestBuild? = null,
    /** The last check of [channel] found nothing published (releases before the first version tag). */
    val nothingReleased: Boolean = false,
    val dismissedCode: Int = 0,
    val lastCheckAt: Long = 0L,
    val checking: Boolean = false,
    /** The last check could not reach GitHub (looked at again within the hour). */
    val checkFailed: Boolean = false,
    /** Downloading (or checking the downloaded file): 0..1; -1 when not. */
    val progress: Float = -1f,
    /** Android's download manager holds the download back (no connection yet, for instance). */
    val waiting: Boolean = false,
    /**
     * The build downloaded and checked (size, SHA-256, FTATube's key), waiting for the person to
     * install it through Android ([UpdateInstallRule]); 0 for none.
     */
    val readyCode: Int = 0,
    /** That download's file name (DownloadManager may have added "-1"). */
    val readyFile: String = "",
    /** The Android version (SDK_INT): which way Android's installer is reached ([UpdateInstallRule.route]). */
    val sdk: Int = Build.VERSION.SDK_INT,
    /** Why the in-app update stopped ([UpdateFallbackRule] says what is offered); NONE while fine. */
    val problem: UpdateProblem = UpdateProblem.NONE,
    /** [problem]'s message for the card ([UpdateFallbackRule.Offer.text]); empty while fine. */
    val error: String = "",
    /**
     * The build whose download was handed to the phone's browser ("Download in browser instead",
     * [AppUpdater.useBrowser]); 0 for none. Android's own installer takes it from there.
     */
    val sentToBrowser: Int = 0
) {
    val available: Boolean get() = officialKey == true && UpdateRule.isNewer(latest, installedCode)
    val busy: Boolean get() = progress >= 0f
    /** The newest build is downloaded and checked: the card says how to install it. */
    val ready: Boolean get() = available && readyCode > 0 && readyCode == latest?.versionCode
    /** The newest build's download was opened in the browser: say how to finish ([AppUpdater.BROWSER_HINT]). */
    val sentLatest: Boolean get() = sentToBrowser > 0 && sentToBrowser == latest?.versionCode
    /**
     * "Download in browser instead" is offered: the in-app update stopped where the browser can
     * help, or the download is ready (the person may still prefer the browser).
     */
    val offerBrowser: Boolean get() =
        available && (!busy || waiting) && (UpdateFallbackRule.offersBrowser(problem) || ready || waiting)
    /**
     * Android's download manager holds the download back (no connection, waiting to retry): the
     * card offers Cancel and the browser rather than a bar that may never move (review of 18b0c68, U3).
     */
    val canCancel: Boolean get() = busy && waiting
    /** The You tab's card: an update not set aside, or one being fetched, ready, or one that stopped. */
    val showCard: Boolean get() =
        (officialKey == true && UpdateRule.showCard(latest, installedCode, dismissedCode)) || busy ||
            (available && (ready || error.isNotEmpty()))
    /** Said before Update: what follows on this phone ([UpdateInstallRule.beforeNote]). */
    val beforeNote: String get() = UpdateInstallRule.beforeNote(sdk)
    /** Said once [ready]: what to tap ([UpdateInstallRule.readyNote]). */
    val readyNote: String get() = UpdateInstallRule.readyNote(sdk, readyCode, readyFile)
    /** Said below [readyNote]: where not to open it, and what Android should ask ([UpdateInstallRule.readyHint]). */
    val readyHint: String get() = UpdateInstallRule.readyHint(sdk)
    /** The update button's words: Cancel while held back, Try again after a stop, Install / Open Files when ready, else Update. */
    val actionLabel: String get() = when {
        canCancel -> "Cancel"
        error.isNotEmpty() && !busy -> "Try again"
        ready -> UpdateInstallRule.buttonLabel(sdk)
        else -> "Update"
    }
    /** "Version 46 · dev-78892a3" (Settings → App). */
    val versionTitle: String get() = UpdateRule.versionTitle(installedCode, installedName, installedCommit)
    /** On releases with a newer build than the newest release: it stays until a newer release. */
    val aheadOfRelease: Boolean get() = UpdateRule.aheadOfRelease(channel, latest, installedCode)
}

/**
 * Looks for a newer build on GitHub, downloads it with Android's DownloadManager and shows how to
 * install it (Settings → "Check for updates" and the You tab's card; [UpdateRule] says when). It
 * looks in the chosen [UpdateChannel]: releases, or every push with Settings → App → Test builds
 * ([setChannel]). The channel is also recorded here, so the first state after start is already
 * the right channel's; until the switch is used it is releases ([UpdateRule.startChannel]). Only a
 * copy signed with StreamShield's key ([AppSigning]) is offered updates. The download must match
 * the published size and SHA-256 and be StreamShield signed with that key (Android itself also
 * only installs it over this app if it is signed with the same key). The same check fetches the
 * release notices ([NoticeRule]); their failures are silent.
 *
 * **The app holds no install permission** (28 Dec 2026, AGENTS.md "In-app updates"): with
 * REQUEST_INSTALL_PACKAGES, Google Play Protect blocked new builds as a "Harmful app" (every one
 * with the silent install, and 2 of 3 fresh files of the build where Android always asked), and
 * scanned every build without it as safe. Without it the app may not start Android's installer
 * itself, nor may Android's Downloads screen or "Download complete" notification for it (they pass
 * the app as the asker, [InstallRoute]). So Update downloads the APK with DownloadManager (progress
 * on the card, the notification while it runs), checks it, and the card then says what to tap
 * ([UpdateInstallRule]): "Open Files" opens the Files app at the Download folder, which starts
 * Android's installer as itself (Android 8+), or Install opens the file on Android 7. Android shows
 * its unknown-apps warning, then "Update this app?" (Android 13 and 17 asked nothing more). No browser. The
 * manifest, the "Build APK" workflow and UpdateNoInstallPermissionTest refuse the install
 * permissions. "Download in browser instead" ([useBrowser], [UpdateFallbackRule]) stays for when
 * the app cannot finish, or by choice beside a ready download. After the update
 * [PackageReplacedReceiver] removes the download and posts "FTATube updated".
 *
 * Main thread, except the network, DownloadManager and file work (on [Dispatchers.IO]).
 */
class AppUpdater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val http: OkHttpClient = DEFAULT_HTTP,
    private val installedCode: Int = BuildConfig.VERSION_CODE,
    private val installedName: String = BuildConfig.VERSION_NAME,
    installedCommit: String = BuildConfig.GIT_COMMIT,
    /** Whether this copy carries StreamShield's key; null: ask Android (off the main thread). */
    official: Boolean? = null,
    /** Android's answer about this copy's key ([AppSigning]; null when it would not say; a stand-in in tests). */
    private val installedKey: () -> Boolean? = { AppSigning.installedIsOfficial(context) },
    /** Whether a downloaded APK is StreamShield signed with its key ([AppSigning]; a stand-in in tests). */
    private val apkIsOfficial: (File) -> Boolean = { AppSigning.apkIsOfficial(context, it) },
    /** Test builds' stand-in for GitHub ([UpdateRule.TEST_BASE_URL]); empty: GitHub. */
    private val baseUrl: String = UpdateRule.TEST_BASE_URL,
    /** Opens an address in the phone's browser; false when nothing did ([openInBrowser]; a stand-in in tests). */
    private val openUrl: (String) -> Boolean = { openInBrowser(context, it) },
    /** Android's DownloadManager ([SystemUpdateDownloads]; a stand-in in tests). */
    private val downloads: UpdateDownloads = SystemUpdateDownloads(context),
    /** The Android version, which decides how the installer is reached ([UpdateInstallRule]). */
    private val sdk: Int = Build.VERSION.SDK_INT,
    /** Opens one of Android's screens; false when none took it ([openScreen]; a stand-in in tests). */
    private val openScreen: (Intent) -> Boolean = { openScreen(context, it) },
    /** How often a running download is looked at (ms). */
    private val pollMs: Long = POLL_MS,
    /** ... while Android's download manager holds it back, or the app is hidden (ms). */
    private val slowPollMs: Long = SLOW_POLL_MS,
    /** A download Android has not started (no bytes) this long counts as held back (ms). */
    private val pendingHeldMs: Long = PENDING_HELD_MS,
    /** Elapsed time (ms; a stand-in in tests). */
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last notice list fetched (kept between starts, so a notice shows without a new check). */
    private var notices: List<ReleaseNotice> = prefs.getString(KEY_NOTICES, null)?.let(NoticeRule::parse).orEmpty()

    /**
     * The channel looked in: changed on the main thread ([setChannel]), also read by a download
     * being followed (a download from a channel left meanwhile is removed, [follow]).
     */
    @Volatile
    private var channel: UpdateChannel = UpdateRule.startChannel(UpdateChannel.of(prefs.getString(KEY_CHANNEL, null)))

    /** The channel changed during a check: look again once that is over. */
    private var lookAgain = false

    private val _state = MutableStateFlow(
        UpdateUiState(
            installedCode = installedCode,
            installedName = installedName,
            installedCommit = installedCommit,
            officialKey = official,
            notice = pickNotice(),
            channel = channel,
            latest = kept(channel),
            nothingReleased = prefs.getString(latestKey(channel), null) == NOTHING_PUBLISHED,
            dismissedCode = prefs.getInt(dismissedKey(channel), 0),
            lastCheckAt = prefs.getLong(KEY_LAST_CHECK, 0L),
            sdk = sdk
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var job: Job? = null

    /** Removals of downloads under way: a new download starts only after them ([dropDownload]). */
    private var removal: Job? = null

    /** Called once the download being followed has been dealt with ([downloadCompleted]). */
    private val afterFollow = mutableListOf<() -> Unit>()

    /** The app's screens are in front ([onAppShown] / [onAppHidden]): a running download is looked at often only then. */
    @Volatile
    private var visible = true

    /** Wakes a download's slow look when the app comes to the front ([follow]). */
    private val nudge = Channel<Unit>(Channel.CONFLATED)

    /** The notice request: short timeouts, it must never hold up the update check. */
    private val noticeHttp: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    init {
        // Which key signed this copy: a package manager call, so not on the main thread.
        if (official == null) scope.launch { resolveOfficial() }
        // Just updated by this app: a short note, and "FTATube updated" is no longer needed
        // (Android may reopen the app by itself; the notification is for when it does not).
        uiStarted = true
        live = java.lang.ref.WeakReference(this)
        if (prefs.getInt(KEY_UPDATED_TO, 0) == installedCode) {
            prefs.edit().remove(KEY_UPDATED_TO).apply()
            android.widget.Toast.makeText(context, "FTATube updated to version $installedCode", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        resume()
    }

    /**
     * A download started before this start (the app was closed while DownloadManager went on): a
     * finished and checked one is ready again, a running one is followed, a finished unchecked one
     * is checked; one of a build no longer wanted (installed, replaced, another channel) is removed.
     */
    private fun resume() {
        val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        if (id < 0L) return
        val code = prefs.getInt(KEY_DOWNLOAD_CODE, 0)
        val from = UpdateChannel.of(prefs.getString(KEY_DOWNLOAD_CHANNEL, null))
        val latest = from?.let { kept(it) }
        val wanted = channel
        if (code <= installedCode || from != wanted || latest == null || latest.versionCode != code) {
            dropDownload(id)
            return
        }
        _state.update { it.copy(progress = 0f) }
        job = scope.launch {
            val looked = look(id)
            val d = looked.getOrNull()
            when {
                // Android's download manager did not answer: followed, it is asked again.
                looked.isFailure -> follow(id, latest, wanted, null)
                d == null || d.state == UpdateDownload.State.FAILED -> {
                    dropDownload(id)
                    _state.update { it.copy(progress = -1f, waiting = false) }
                }
                d.state == UpdateDownload.State.DONE && prefs.getBoolean(KEY_DOWNLOAD_CHECKED, false) ->
                    if (fileThere(id) == false) {
                        // Its file deleted behind the download manager's back (the update tester,
                        // 28 Dec 2026): the card offers Update again.
                        dropDownload(id)
                        _state.update { it.copy(progress = -1f, waiting = false) }
                    } else {
                        _state.update {
                            it.copy(progress = -1f, waiting = false, readyCode = code, readyFile = prefs.getString(KEY_DOWNLOAD_FILE, null).orEmpty())
                        }
                    }
                else -> follow(id, latest, wanted, d)
            }
        }
    }

    /** Looks once a day (while [enabled]); also call when the app comes back to the front. */
    fun checkIfDue(enabled: Boolean, now: Long = System.currentTimeMillis()) {
        if (UpdateRule.shouldCheck(now, _state.value.lastCheckAt, enabled, installedCode)) check()
    }

    /**
     * Looks now ("Check now" in Settings, or when due): the release notices, and the newest build
     * when this copy is signed with StreamShield's key (other copies are never offered one).
     */
    fun check() {
        // Also while Android's download manager holds a download back (it may wait for hours):
        // a newer build is still seen (review of 18b0c68, U3).
        val heldBack = _state.value.busy && _state.value.waiting
        if (_state.value.checking || (_state.value.busy && !heldBack) || !UpdateRule.looksForUpdates(installedCode)) return
        val asked = channel
        _state.update { it.copy(checking = true) }
        scope.launch {
            // Asked again while unknown: a package manager call that failed once must not stop
            // this copy from being offered updates until the next start.
            val official = _state.value.officialKey ?: resolveOfficial()
            // Side by side: the notice request has short timeouts of its own.
            val noticesAsk = async(Dispatchers.IO) { runCatching { fetchNotices() }.getOrNull() }
            // null: not asked (another key, or the key unknown); a success holding null: nothing
            // published in that channel (releases before the first version tag).
            val result = if (official != true) null else runCatching { withContext(Dispatchers.IO) { fetchLatest(asked) } }
                .onFailure { android.util.Log.w("StreamShield", "Update check failed (${asked.key}): ${it.javaClass.simpleName}: ${it.message?.take(120)}") }
            // A failed notice request is silent and keeps the last list.
            val fetched = noticesAsk.await()
            if (fetched != null) {
                notices = fetched
                prefs.edit().putString(KEY_NOTICES, NoticeRule.toJson(fetched)).apply()
            }
            // Only a check that worked counts for "once a day": a failed one (no answer from
            // GitHub, or none from Android about the key) is tried again at the next hourly look.
            // Without updates to offer, the notices were the check. A channel left meanwhile
            // keeps what was found, and the chosen one is looked at next.
            val now = System.currentTimeMillis()
            val current = asked == channel
            if (result != null && result.isSuccess) {
                val latest = result.getOrNull()
                prefs.edit().putString(latestKey(asked), latest?.let { latestJson(it) } ?: NOTHING_PUBLISHED).apply()
                android.util.Log.i("StreamShield", "Update check (${asked.key}): newest ${latest?.versionCode ?: "none"}, this is $installedCode")
                if (current) {
                    prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
                    _state.update {
                        it.copy(checking = false, checkFailed = false, lastCheckAt = now, latest = latest,
                            nothingReleased = latest == null, notice = pickNotice())
                    }
                } else {
                    _state.update { it.copy(checking = false, notice = pickNotice()) }
                }
            } else if (official == false && fetched != null) {
                prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
                _state.update { it.copy(checking = false, checkFailed = false, lastCheckAt = now, notice = pickNotice()) }
            } else {
                _state.update { it.copy(checking = false, checkFailed = current, notice = pickNotice()) }
            }
            if (lookAgain || !current) {
                lookAgain = false
                check()
            }
        }
    }

    /**
     * Settings → App → Test builds: [nightly] takes every push, else releases. A change shows what
     * is known of the new channel at once and looks at it now (or once the check going on is
     * over). A download from the channel left is removed (one still running stops, [follow]), and
     * the new one is looked at then; a download handed to the browser is left to it. Never offers
     * an older build: a test build newer than the newest release stays until a newer release comes
     * ([UpdateUiState.aheadOfRelease]). "Later" is kept per channel.
     */
    fun setChannel(nightly: Boolean) {
        val next = if (nightly) UpdateChannel.NIGHTLY else UpdateChannel.STABLE
        if (next == channel) return
        channel = next
        prefs.edit().putString(KEY_CHANNEL, next.key).apply()
        val busy = _state.value.busy
        // A finished download of the channel left: removed (a running one is, by [follow]).
        if (!busy) prefs.getLong(KEY_DOWNLOAD_ID, -1L).takeIf { it >= 0L }?.let { dropDownload(it) }
        _state.update {
            it.copy(
                channel = next,
                latest = kept(next),
                nothingReleased = prefs.getString(latestKey(next), null) == NOTHING_PUBLISHED,
                dismissedCode = prefs.getInt(dismissedKey(next), 0),
                checkFailed = false,
                error = if (busy) it.error else "",
                problem = if (busy) it.problem else UpdateProblem.NONE,
                readyCode = if (busy) it.readyCode else 0,
                readyFile = if (busy) it.readyFile else ""
            )
        }
        if (_state.value.checking || busy) lookAgain = true else check()
    }

    /** What the last check of [channel] found (kept between starts). */
    private fun kept(channel: UpdateChannel): LatestBuild? =
        prefs.getString(latestKey(channel), null)?.takeIf { it != NOTHING_PUBLISHED }?.let(UpdateRule::parse)

    /** "Dismiss" on a release notice: it is not shown again (remembered by its id). */
    fun dismissNotice(id: String) {
        val kept = (dismissedNotices() - id + id).takeLast(NoticeRule.KEEP_DISMISSED)
        prefs.edit().putString(KEY_DISMISSED_NOTICES, kept.joinToString("\n")).apply()
        _state.update { it.copy(notice = pickNotice()) }
    }

    private fun dismissedNotices(): List<String> =
        prefs.getString(KEY_DISMISSED_NOTICES, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    private fun pickNotice(): ReleaseNotice? =
        NoticeRule.pick(notices, installedCode, NoticeRule.today(), dismissedNotices())

    /**
     * Which key signed this copy. Only Android's real answer is kept; when it would not say, the
     * key stays unknown (no update is offered meanwhile) and the next check asks again.
     */
    private suspend fun resolveOfficial(): Boolean? {
        val official = withContext(Dispatchers.IO) { runCatching { installedKey() }.getOrNull() }
        if (official != null) _state.update { it.copy(officialKey = official) }
        return official
    }

    /** "Later": the card goes until a newer build comes (in this channel: the other keeps its own). */
    fun later() {
        val code = _state.value.latest?.versionCode ?: return
        prefs.edit().putInt(dismissedKey(channel), code).apply()
        _state.update { it.copy(dismissedCode = code, error = "", problem = UpdateProblem.NONE) }
    }

    /**
     * "Update" (and "Try again"): downloads the newest build with Android's DownloadManager and
     * checks it; once ready, the same button ("Open Files", "Install" on Android 7) opens where
     * Android's installer is reached ([openInstaller]). A download of this build already there, finished
     * and checked or still running, is used rather than fetched again.
     */
    fun update() {
        // Held back by Android's download manager: the button is Cancel, also when the last check
        // found nothing to offer any more (review of 5ab6fb0, finding 4).
        if (_state.value.canCancel) {
            cancelDownload()
            return
        }
        val latest = _state.value.latest ?: return
        // available: newer, and this copy is signed with StreamShield's key.
        if (_state.value.busy || !_state.value.available) return
        if (_state.value.ready) {
            openInstaller()
            return
        }
        val from = channel
        _state.update { it.copy(error = "", problem = UpdateProblem.NONE, progress = 0f, waiting = false, sentToBrowser = 0) }
        job = scope.launch {
            // An old download still being removed goes first, or DownloadManager names the new
            // file "-1" (review of 5ab6fb0, finding 6: Cancel, then Update at once).
            removal?.join()
            val stored = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
            if (stored >= 0L) {
                val same = prefs.getInt(KEY_DOWNLOAD_CODE, 0) == latest.versionCode &&
                    prefs.getString(KEY_DOWNLOAD_CHANNEL, null) == from.key
                val looked = if (same) look(stored) else null
                val d = looked?.getOrNull()
                if (looked?.isFailure == true || (d != null && d.state != UpdateDownload.State.FAILED)) {
                    android.util.Log.i("StreamShield", "Update ${latest.versionCode}: the download already there is used")
                    follow(stored, latest, from, d)
                    return@launch
                }
                // Removed before the new one starts, or DownloadManager names it "-1" beside the
                // old file (review of 18b0c68, U4).
                removeNow(stored)
            }
            val url = UpdateRule.apkUrl(from, baseUrl)
            val id = try {
                withContext(Dispatchers.IO) { downloads.start(url, latest.versionCode, sdk) }
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "Update: the download could not start: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
                stopped(if (e is IllegalStateException) UpdateProblem.NO_STORAGE else UpdateProblem.NO_DOWNLOADER)
                return@launch
            }
            prefs.edit()
                .putLong(KEY_DOWNLOAD_ID, id)
                .putInt(KEY_DOWNLOAD_CODE, latest.versionCode)
                .putString(KEY_DOWNLOAD_CHANNEL, from.key)
                .putBoolean(KEY_DOWNLOAD_CHECKED, false)
                .remove(KEY_DOWNLOAD_FILE)
                .apply()
            android.util.Log.i("StreamShield", "Update ${latest.versionCode} (${from.key}) handed to Android's download manager")
            follow(id, latest, from, null)
        }
    }

    /**
     * Follows download [id] (nothing else polls): once a [pollMs] while it runs with the app in
     * front, once a [slowPollMs] while Android's download manager holds it back or the app is
     * hidden (a download waiting for a connection may wait for hours; review of 18b0c68, U3), and
     * at once when the app comes back. Progress on the card, then the check ([verify]). Removed by
     * the person (its notification's Cancel), failed, or from a channel left meanwhile: the card
     * says so, or the chosen channel is looked at. A download manager that does not answer is
     * asked again ([MAX_LOOK_FAILURES] times in a row, then the card says it failed and the
     * download is kept for Try again).
     */
    private suspend fun follow(id: Long, latest: LatestBuild, from: UpdateChannel, first: UpdateDownload?) {
        try {
            followLoop(id, latest, from, first)
        } finally {
            val waiting = afterFollow.toList()
            afterFollow.clear()
            waiting.forEach { runCatching { it() } }
        }
    }

    private suspend fun followLoop(id: Long, latest: LatestBuild, from: UpdateChannel, first: UpdateDownload?) {
        // Since when Android has not started it (no bytes yet): a download asked for with no
        // connection stays pending and never reports a pause (review of 5ab6fb0, finding 1).
        var pendingSince = -1L
        var looked: Result<UpdateDownload?> = if (first != null) Result.success(first) else look(id)
        var d: UpdateDownload? = null
        var failures = 0
        while (true) {
            if (looked.isFailure) {
                failures++
                if (failures >= MAX_LOOK_FAILURES) {
                    android.util.Log.w("StreamShield", "Update ${latest.versionCode}: Android's download manager does not answer")
                    stopped(UpdateProblem.DOWNLOAD_FAILED)
                    return
                }
            } else {
                failures = 0
                d = looked.getOrNull()
            }
            if (channel != from) {
                android.util.Log.i("StreamShield", "Update from ${from.key} set aside: the channel changed")
                dropDownload(id)
                _state.update { it.copy(progress = -1f, waiting = false, error = "", problem = UpdateProblem.NONE) }
                lookAgain = false
                check()
                return
            }
            val cur = d
            when (if (looked.isFailure) UpdateDownload.State.WAITING else cur?.state) {
                null -> {
                    android.util.Log.i("StreamShield", "Update ${latest.versionCode}: the download was removed")
                    forgetDownload()
                    stopped(UpdateProblem.CANCELLED)
                    return
                }
                UpdateDownload.State.FAILED -> {
                    android.util.Log.w("StreamShield", "Update ${latest.versionCode}: the download failed (reason ${cur?.reason})")
                    dropDownload(id)
                    stopped(UpdateInstallRule.problemOf(cur?.reason ?: 0))
                    return
                }
                UpdateDownload.State.DONE -> {
                    verify(id, latest, from, cur?.fileName.orEmpty())
                    return
                }
                else -> if (looked.isSuccess && cur != null) {
                    val fraction = UpdateInstallRule.fraction(cur.bytes, cur.total, latest.size)
                    val notStarted = cur.state == UpdateDownload.State.WAITING && cur.bytes <= 0L
                    if (!notStarted) pendingSince = -1L else if (pendingSince < 0L) pendingSince = clock()
                    val waiting = cur.state == UpdateDownload.State.PAUSED ||
                        (notStarted && clock() - pendingSince >= pendingHeldMs)
                    _state.update { it.copy(progress = fraction, waiting = waiting) }
                }
            }
            val interval = if (_state.value.waiting || !visible) slowPollMs else pollMs
            withContext(Dispatchers.IO) { withTimeoutOrNull(interval) { nudge.receive() } }
            looked = look(id)
        }
    }

    /**
     * DownloadManager's answer about download [id]: null inside is "no such download" (removed),
     * a failure is no answer (a binder failure), which must not be taken for "removed" (review
     * of 18b0c68, U4: a checked APK was left in Download untracked).
     */
    private suspend fun look(id: Long): Result<UpdateDownload?> =
        withContext(Dispatchers.IO) { runCatching { downloads.query(id) } }

    /**
     * Held back by Android's download manager: Cancel removes the download, and the card is back
     * to Update (with the browser beside it while it waited). A new Update waits for the removal
     * ([removal]).
     */
    fun cancelDownload() {
        if (!_state.value.canCancel) return
        job?.cancel()
        val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        if (id >= 0L) dropDownload(id)
        android.util.Log.i("StreamShield", "Update: the download waiting for Android's download manager was cancelled")
        _state.update { it.copy(progress = -1f, waiting = false, error = "", problem = UpdateProblem.NONE) }
    }

    /**
     * Checks a finished download: GitHub's size and SHA-256, and StreamShield signed with its key
     * (read from a copy in the cache, deleted afterwards). Good: ready, the card says what to tap.
     * Bad: removed from the phone, and the card says why (a newer build may have replaced the one
     * looked for: looked at again).
     */
    private suspend fun verify(id: Long, latest: LatestBuild, from: UpdateChannel, fileName: String) {
        _state.update { it.copy(progress = 1f, waiting = false) }
        val problem = withContext(Dispatchers.IO) {
            try {
                checkFile(id, latest)
            } catch (_: FileNotFoundException) {
                UpdateProblem.CANCELLED
            } catch (e: Exception) {
                android.util.Log.w("StreamShield", "Update ${latest.versionCode}: the download could not be read: ${e.javaClass.simpleName}")
                UpdateProblem.DOWNLOAD_FAILED
            }
        }
        if (channel != from) {
            dropDownload(id)
            _state.update { it.copy(progress = -1f, error = "", problem = UpdateProblem.NONE) }
            lookAgain = false
            check()
            return
        }
        if (problem != null) {
            android.util.Log.w("StreamShield", "Update ${latest.versionCode}: the download was refused ($problem) and removed")
            dropDownload(id)
            stopped(problem)
            if (problem == UpdateProblem.MISMATCH) check()
            return
        }
        // A newer build was found while this one downloaded (a check while held back): this one is
        // set aside, and nothing names it (review of 5ab6fb0, finding 3); the card offers the newer.
        if (_state.value.latest?.versionCode != latest.versionCode) {
            android.util.Log.i("StreamShield", "Update ${latest.versionCode}: set aside, no longer the build offered")
            dropDownload(id)
            _state.update { it.copy(progress = -1f, waiting = false) }
            return
        }
        val name = fileName.ifBlank { UpdateInstallRule.fileName(latest.versionCode) }
        // For "FTATube updated" once Android has replaced the app (PackageReplacedReceiver): the
        // person installs when they get to it, so the longer window.
        prefs.edit()
            .putBoolean(KEY_DOWNLOAD_CHECKED, true)
            .putString(KEY_DOWNLOAD_FILE, name)
            .putLong(KEY_STARTED_AT, System.currentTimeMillis())
            .putBoolean(KEY_LONG_WINDOW, true)
            .apply()
        android.util.Log.i("StreamShield", "Update ${latest.versionCode}: downloaded and checked, ${UpdateInstallRule.route(sdk)}")
        _state.update { it.copy(progress = -1f, waiting = false, readyCode = latest.versionCode, readyFile = name, error = "", problem = UpdateProblem.NONE) }
        // Android 8+ show the download's notification only while it runs: with the app hidden
        // nothing would say it is ready (review of 18b0c68, U7).
        if (!visible) notifyReady(latest.versionCode)
    }

    /** null when download [id] is the published build signed with StreamShield's key, else why not. */
    private fun checkFile(id: Long, latest: LatestBuild): UpdateProblem? {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val copy = File(dir, "check.apk")
        try {
            val input = downloads.open(id) ?: return UpdateProblem.CANCELLED
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            input.use { stream ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        read += n
                        if (read > UpdateRule.MAX_APK_BYTES) return UpdateProblem.MISMATCH
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (read != latest.size || hash != latest.sha256) return UpdateProblem.MISMATCH
            // Size and SHA-256 matched what GitHub published; it must also be StreamShield signed
            // with its key (a replaced release file would fail here).
            if (!apkIsOfficial(copy)) return UpdateProblem.NOT_OFFICIAL
            return null
        } finally {
            copy.delete()
        }
    }

    /**
     * Open Files / Install: opens where Android's installer is reached for this Android version
     * ([UpdateInstallRule.route]); the first that opens counts. A download gone meanwhile (deleted
     * in Files) is fetched again.
     */
    private fun openInstaller() {
        val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        scope.launch {
            // No answer from Android's download manager: the file is most likely there, so Files
            // is opened all the same. Gone (or not finished, or its file deleted behind the
            // download manager's back): removed, and fetched again.
            if (readyGone(id)) {
                android.util.Log.i("StreamShield", "Update: the downloaded file is gone, downloading again")
                if (id >= 0L) removeNow(id) else forgetDownload()
                _state.update { it.copy(readyCode = 0, readyFile = "") }
                update()
                return@launch
            }
            val intents = when (UpdateInstallRule.route(sdk)) {
                InstallRoute.FILES_APP -> filesIntents()
                InstallRoute.OPEN_FILE -> listOfNotNull(
                    withContext(Dispatchers.IO) { runCatching { downloads.contentUri(id) }.getOrNull() }?.let {
                        Intent(Intent.ACTION_VIEW).setDataAndType(it, UpdateInstallRule.APK_MIME)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
            }
            val opened = intents.firstOrNull { openScreen(it) }
            if (opened != null) {
                android.util.Log.i("StreamShield", "Update: opened ${opened.action} ${opened.type.orEmpty()}")
                _state.update { it.copy(error = "", problem = UpdateProblem.NONE) }
            } else {
                android.util.Log.w("StreamShield", "Update: Files did not open")
                stopped(UpdateProblem.NO_INSTALL_SCREEN)
            }
        }
    }

    /**
     * The Files app at the folder holding the download (by storage path: the Downloads root would
     * open the file as the Downloads provider, which passes this app as the asker and Android refuses
     * the install, [InstallRoute]); else at the storage root; else the Files app itself.
     */
    private fun filesIntents(): List<Intent> {
        val folder = DocumentsContract.buildDocumentUri(
            UpdateInstallRule.STORAGE_AUTHORITY, UpdateInstallRule.folderDocumentId(sdk, context.packageName)
        )
        val root = DocumentsContract.buildRootUri(UpdateInstallRule.STORAGE_AUTHORITY, UpdateInstallRule.STORAGE_ROOT)
        return buildList {
            add(Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
                .putExtra(UpdateInstallRule.EXTRA_SHOW_ADVANCED, true))
            add(Intent(Intent.ACTION_VIEW).setDataAndType(root, ROOT_MIME)
                .putExtra(UpdateInstallRule.EXTRA_SHOW_ADVANCED, true))
            if (sdk >= Build.VERSION_CODES.Q) add(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_FILES))
        }
    }

    /**
     * "Download in browser instead" ([UpdateUiState.offerBrowser]): opens the channel's APK
     * address ([UpdateRule.apkUrl]) in the phone's browser, which downloads it; opening the file
     * shows Android's own installer, which installs it over the app (the same key keeps the
     * library). The browser asks once to be allowed to install apps. The address always serves
     * the channel's newest build: Android takes any newer build with the same key.
     */
    fun useBrowser() {
        val latest = _state.value.latest ?: return
        if ((_state.value.busy && !_state.value.canCancel) || !_state.value.available) return
        // A download Android's download manager holds back goes: the browser fetches it instead.
        if (_state.value.canCancel) cancelDownload()
        val url = UpdateRule.apkUrl(channel, baseUrl)
        // For "FTATube updated" once Android has replaced the app (PackageReplacedReceiver).
        prefs.edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).putBoolean(KEY_LONG_WINDOW, true).apply()
        if (openUrl(url)) {
            android.util.Log.i("StreamShield", "Update ${latest.versionCode} (${channel.key}) handed to the browser")
            _state.update { it.copy(sentToBrowser = latest.versionCode, error = "", problem = UpdateProblem.NONE) }
            runCatching { android.widget.Toast.makeText(context, BROWSER_HINT, android.widget.Toast.LENGTH_LONG).show() }
        } else {
            android.util.Log.w("StreamShield", "Update: no browser opened the download")
            stopped(UpdateProblem.NO_BROWSER)
        }
    }

    /**
     * The app is in front again: a notice past its last day goes, and a ready download deleted
     * meanwhile (in Files or Downloads) turns the card back to Update.
     */
    fun onAppShown() {
        visible = true
        // A download being followed is looked at now (it was looked at slowly while hidden).
        nudge.trySend(Unit)
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(READY_NOTIFICATION_ID) }
        // A notice past its last day goes (the app may have stayed open overnight).
        val notice = pickNotice()
        if (notice != _state.value.notice) _state.update { it.copy(notice = notice) }
        if (_state.value.readyCode > 0 && !_state.value.busy) {
            val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
            scope.launch {
                // Only a real "gone" counts (no answer is not one), and it is removed, not just
                // forgotten (review of 18b0c68, U4); a file deleted behind the download manager's
                // back is gone too (the update tester, 28 Dec 2026: Files opened an empty folder).
                if (readyGone(id) && !_state.value.busy && _state.value.readyCode > 0) {
                    if (id >= 0L) dropDownload(id) else forgetDownload()
                    _state.update { it.copy(readyCode = 0, readyFile = "") }
                }
            }
        }
    }

    /**
     * The ready download [id] is gone: no such download, not finished, or its file deleted behind
     * Android's download manager's back (it still says finished). False when it does not answer.
     */
    private suspend fun readyGone(id: Long): Boolean {
        if (id < 0L) return true
        val looked = look(id)
        if (looked.isFailure) return false
        if (looked.getOrNull()?.state != UpdateDownload.State.DONE) return true
        return fileThere(id) == false
    }

    /** Download [id]'s file can be opened: true, false (gone), null (no answer). */
    private suspend fun fileThere(id: Long): Boolean? = withContext(Dispatchers.IO) {
        try {
            downloads.open(id)?.use { true } ?: false
        } catch (_: FileNotFoundException) {
            false
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Android's download manager says download [id] ended ([UpdateDownloadReceiver]): the download
     * being followed is looked at now, so it is checked (and "FTATube update downloaded" posted
     * while hidden) even when the app's process was frozen in the background and its slow look
     * would not come (review of 5ab6fb0, finding 2). [done] runs once that is dealt with.
     */
    internal fun downloadCompleted(id: Long, done: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (job?.isActive == true && prefs.getLong(KEY_DOWNLOAD_ID, -1L) == id) {
                afterFollow += done
                nudge.trySend(Unit)
            } else {
                done()
            }
        }
    }

    /** The app went to the background: a download being followed is looked at slowly ([follow]). */
    fun onAppHidden() {
        visible = false
    }

    /**
     * "Update downloaded" while the app is hidden (Android 8+ show the download's own notification
     * only while it runs); its tap opens the app, whose card says what to tap. Gone when the app
     * shows. Not allowed (notifications off): nothing.
     */
    private fun notifyReady(code: Int) = postDownloaded(context, "Open FTATube to install version $code.")

    /** The in-app update stopped: the card says why and what it offers ([UpdateFallbackRule]). */
    private fun stopped(problem: UpdateProblem) {
        val offer = UpdateFallbackRule.offer(problem) ?: return
        _state.update { it.copy(progress = -1f, waiting = false, problem = problem, error = offer.text) }
    }

    /** Removes download [id] (its file too) and forgets it, and waits for the removal. */
    private suspend fun removeNow(id: Long) {
        dropDownload(id)
        removal?.join()
    }

    /**
     * Removes download [id] (its file too) and forgets it. The removal is kept in [removal], which
     * a new download waits for.
     */
    private fun dropDownload(id: Long) {
        forgetDownload()
        _state.update { it.copy(readyCode = 0, readyFile = "") }
        val before = removal
        removal = scope.launch(Dispatchers.IO) {
            before?.join()
            runCatching { downloads.remove(id) }
        }
    }

    private fun forgetDownload() {
        prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_DOWNLOAD_CODE).remove(KEY_DOWNLOAD_CHANNEL)
            .remove(KEY_DOWNLOAD_CHECKED).remove(KEY_DOWNLOAD_FILE).apply()
    }

    /**
     * `notice.json`: its notices (none when the file is gone or broken); other failures throw,
     * and the last list stays.
     */
    private fun fetchNotices(): List<ReleaseNotice> {
        val request = Request.Builder().url(NoticeRule.NOTICE_URL).header("Cache-Control", "no-cache").build()
        noticeHttp.newCall(request).execute().use { response ->
            if (response.code == 404) return emptyList()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.peekBody(NoticeRule.MAX_BYTES + 1).string()
            if (body.length > NoticeRule.MAX_BYTES) return emptyList()
            return NoticeRule.parse(body)
        }
    }

    /**
     * [channel]'s newest build; null when nothing is published there
     * ([UpdateRule.nothingPublished]: releases before the first version tag). Failures throw.
     */
    private fun fetchLatest(channel: UpdateChannel): LatestBuild? {
        val request = Request.Builder().url(UpdateRule.versionUrl(channel, baseUrl)).header("Cache-Control", "no-cache").build()
        http.newCall(request).execute().use { response ->
            val body = if (response.isSuccessful) response.body?.string().orEmpty() else ""
            if (UpdateRule.nothingPublished(channel, response.code, body)) return null
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return UpdateRule.parse(body) ?: throw IOException("not a version file")
        }
    }

    companion object {
        private const val PREFS = "app_update"
        /** The newest test build last seen (the key builds before channels kept it under), or [NOTHING_PUBLISHED]. */
        private const val KEY_LATEST = "latest"
        /** The newest release last seen, or [NOTHING_PUBLISHED]. */
        private const val KEY_LATEST_STABLE = "latest_stable"
        /** "Checked, nothing published" (no release before the first version tag). */
        private const val NOTHING_PUBLISHED = ""
        /** The channel ([UpdateChannel.key]): absent (releases) until Test builds is first switched. */
        private const val KEY_CHANNEL = "channel"
        /** "Later" on test builds (the key builds before channels used) and on releases. */
        private const val KEY_DISMISSED = "dismissed_code"
        private const val KEY_DISMISSED_STABLE = "dismissed_code_stable"
        private const val KEY_LAST_CHECK = "last_check_at"
        /** When a download became ready to install, or went to the browser. */
        private const val KEY_STARTED_AT = "install_started_at"
        /**
         * [KEY_STARTED_AT] was a download the person installs when they get to it (all of them
         * now; the name is older builds', which used it for the browser only).
         */
        private const val KEY_LONG_WINDOW = "install_via_browser"
        /** The update's download: DownloadManager's id, the build, its channel, checked, its file name. */
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_DOWNLOAD_CODE = "download_code"
        private const val KEY_DOWNLOAD_CHANNEL = "download_channel"
        private const val KEY_DOWNLOAD_CHECKED = "download_checked"
        private const val KEY_DOWNLOAD_FILE = "download_file"
        private const val KEY_UPDATED_TO = "updated_to"
        private const val KEY_NOTICES = "notices"
        private const val KEY_DISMISSED_NOTICES = "dismissed_notices"
        /** Said when the browser got the download (a short note, and the You tab's card). */
        const val BROWSER_HINT = "Your browser downloads the update; open it and tap Install. Your library stays."
        /** The browser link's words (the You tab's card and About & updates). */
        const val BROWSER_ACTION = "Download in browser instead"
        /** Said while Android's download manager holds the download back. */
        const val WAITING_NOTE = "The download waits for a connection…"
        private const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 7301
        /** A running download is looked at this often (ms). */
        const val POLL_MS = 1000L
        /** ... while Android's download manager holds it back, or the app is hidden (ms). */
        const val SLOW_POLL_MS = 20_000L
        /** DownloadManager not answering this many looks in a row: the card says the download failed. */
        private const val MAX_LOOK_FAILURES = 10
        /** A download Android has not started for this long counts as held back ([follow], ms). */
        const val PENDING_HELD_MS = 5000L
        /** "FTATube update downloaded" while the app was hidden ([notifyReady]). */
        private const val READY_NOTIFICATION_ID = 7302
        /** DocumentsContract.Root.MIME_TYPE_ITEM: a storage root, which the Files app opens. */
        private const val ROOT_MIME = "vnd.android.document/root"
        /** "FTATube updated" within this of a download ready to install, or handed to the browser. */
        private const val UPDATED_NOTICE_WINDOW_MS = 24 * 60 * 60 * 1000L

        /** The app's screens are up in this process (an updater exists): no notification needed. */
        @Volatile
        private var uiStarted = false

        /** This process's updater ([downloadCompleted]); null when the app's screens never started. */
        @Volatile
        private var live: java.lang.ref.WeakReference<AppUpdater>? = null

        /** Tests: no updater in this process (the app closed and Android started it for the broadcast). */
        internal fun forgetLiveForTests() {
            live = null
        }

        /**
         * "FTATube update downloaded" ([text] says what next); its tap opens the app, whose card
         * says what to tap. Gone when the app shows. Not allowed (notifications off): nothing.
         */
        private fun postDownloaded(context: Context, text: String) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            try {
                ensureChannel(manager)
                val open = PendingIntent.getActivity(
                    context, 1,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("FTATube update downloaded")
                    .setContentText(text)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                manager.notify(READY_NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // Notifications not allowed: the card says it when the app is opened.
            }
        }

        /**
         * Android's download manager says download [id] ended (DOWNLOAD_COMPLETE, sent to this
         * app's package; [UpdateDownloadReceiver]). Only the update's own download counts (the
         * stored id; a broadcast from anyone else names nothing it can change). With the app's
         * updater in this process, it is looked at now ([downloadCompleted]); without one (the app
         * was closed and Android started the process for this), a finished download is announced
         * and the app checks it when opened ([resume]). [done] runs once, when that is over.
         */
        internal fun onDownloadComplete(
            context: Context,
            id: Long,
            done: () -> Unit,
            downloads: UpdateDownloads = SystemUpdateDownloads(context)
        ) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (id < 0L || prefs.getLong(KEY_DOWNLOAD_ID, -1L) != id) {
                done()
                return
            }
            val updater = live?.get()
            if (updater != null) {
                updater.downloadCompleted(id, done)
                return
            }
            Thread {
                try {
                    val d = runCatching { downloads.query(id) }.getOrNull()
                    if (d?.state == UpdateDownload.State.DONE && prefs.getLong(KEY_DOWNLOAD_ID, -1L) == id) {
                        postDownloaded(context, "Open FTATube to check and install version ${prefs.getInt(KEY_DOWNLOAD_CODE, 0)}.")
                    }
                } finally {
                    done()
                }
            }.start()
        }

        private val DEFAULT_HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        private fun ensureChannel(manager: NotificationManager) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
            }
        }

        private fun latestKey(channel: UpdateChannel): String =
            if (channel == UpdateChannel.NIGHTLY) KEY_LATEST else KEY_LATEST_STABLE

        private fun dismissedKey(channel: UpdateChannel): String =
            if (channel == UpdateChannel.NIGHTLY) KEY_DISMISSED else KEY_DISMISSED_STABLE

        private fun latestJson(b: LatestBuild): String = org.json.JSONObject()
            .put("versionCode", b.versionCode).put("commit", b.commit).put("builtAt", b.builtAt)
            .put("notes", b.notes).put("size", b.size).put("sha256", b.sha256).toString()

        /** Starts one of Android's screens from the app; false when none took it. */
        internal fun openScreen(context: Context, intent: Intent): Boolean =
            runCatching { context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

        /**
         * Opens [url] in the phone's browser rather than another app that claims GitHub's
         * addresses: the default browser when Android names one (`<queries>` in the manifest lets
         * the app see it), else whatever takes a browsable https address. False when nothing did.
         */
        internal fun openInBrowser(context: Context, url: String): Boolean {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val browser = runCatching {
                context.packageManager.resolveActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE),
                    PackageManager.MATCH_DEFAULT_ONLY
                )?.activityInfo?.packageName
            }.getOrNull()
                // "android": Android's chooser (no default browser set).
                ?.takeIf { it != "android" }
            if (browser != null && runCatching { context.startActivity(Intent(view).setPackage(browser)) }.isSuccess) return true
            return runCatching { context.startActivity(view) }.isSuccess
        }

        /**
         * After an update (whoever installed it): the update's download is removed from the
         * phone (and its file), and, shortly after one this app downloaded or pointed the browser
         * to, a notification to open the new version.
         */
        internal fun onPackageReplaced(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val started = prefs.getLong(KEY_STARTED_AT, 0L)
            val download = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
            prefs.edit().remove(KEY_STARTED_AT).remove(KEY_LONG_WINDOW).remove(KEY_DISMISSED).remove(KEY_DISMISSED_STABLE)
                .remove(KEY_DOWNLOAD_ID).remove(KEY_DOWNLOAD_CODE).remove(KEY_DOWNLOAD_CHANNEL)
                .remove(KEY_DOWNLOAD_CHECKED).remove(KEY_DOWNLOAD_FILE).apply()
            if (download >= 0L) runCatching { context.getSystemService(DownloadManager::class.java)?.remove(download) }
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
            runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(READY_NOTIFICATION_ID) }
            if (started <= 0L || System.currentTimeMillis() - started > UPDATED_NOTICE_WINDOW_MS) return
            // The app is open already (Android may reopen it by itself): the short note instead.
            if (uiStarted) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(context, "FTATube updated to version ${BuildConfig.VERSION_CODE}", android.widget.Toast.LENGTH_LONG).show()
                }
                return
            }
            prefs.edit().putInt(KEY_UPDATED_TO, BuildConfig.VERSION_CODE).apply()
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            ensureChannel(manager)
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("FTATube updated")
                .setContentText("Tap to open the new version (${BuildConfig.VERSION_CODE}).")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try {
                manager.notify(NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // Notifications not allowed: the app is simply there when opened.
            }
        }
    }
}

/**
 * This app was replaced by a newer version (MY_PACKAGE_REPLACED, sent to the app itself whatever
 * installed it; no permission needed).
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) AppUpdater.onPackageReplaced(context)
    }
}

/**
 * Android's download manager finished (or gave up on) a download of this app's
 * (DOWNLOAD_COMPLETE, sent to the package itself): the update's download is checked now
 * ([AppUpdater.onDownloadComplete]), even while the app's process was frozen in the background.
 * Exported, since the download manager runs as another app; a broadcast from anyone else only
 * makes the app look at its own stored download.
 */
class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        val pending = goAsync()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) runCatching { pending.finish() } }
        // A receiver has about 10 s: whatever is still going on then goes on without it.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ finish() }, 9_000L)
        AppUpdater.onDownloadComplete(context.applicationContext, id, { finish() })
    }
}
