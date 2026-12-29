package com.example.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.example.BuildConfig
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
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
    /** Downloading: 0..1; -1 when not downloading. */
    val progress: Float = -1f,
    /** Handed to Android's installer: Android asks the user to confirm ([AppUpdater.CONFIRM_HINT]). */
    val installing: Boolean = false,
    /** Android's "Install unknown apps" page is open for FTATube (asked the first time). */
    val needsPermission: Boolean = false,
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
    val busy: Boolean get() = progress >= 0f || installing
    /** The newest build's download was opened in the browser: say how to finish ([AppUpdater.BROWSER_HINT]). */
    val sentLatest: Boolean get() = sentToBrowser > 0 && sentToBrowser == latest?.versionCode
    /** "Download in browser instead" is offered: the in-app update stopped where the browser can help. */
    val offerBrowser: Boolean get() = available && !busy && UpdateFallbackRule.offersBrowser(problem)
    /** The You tab's card: an update not set aside, or one being fetched or installed, or one that stopped. */
    val showCard: Boolean get() =
        (officialKey == true && UpdateRule.showCard(latest, installedCode, dismissedCode)) || busy ||
            (available && (needsPermission || error.isNotEmpty()))
    /** "Version 46 · dev-78892a3" (Settings → App). */
    val versionTitle: String get() = UpdateRule.versionTitle(installedCode, installedName, installedCommit)
    /** On releases with a newer build than the newest release: it stays until a newer release. */
    val aheadOfRelease: Boolean get() = UpdateRule.aheadOfRelease(channel, latest, installedCode)
}

/**
 * Looks for a newer build on GitHub, downloads it and hands it to Android's installer (Settings →
 * "Check for updates" and the You tab's card; [UpdateRule] says when). It looks in the chosen
 * [UpdateChannel]: releases, or every push with Settings → App → Test builds ([setChannel]). The
 * channel is also recorded here, so the first state after start is already the right channel's;
 * until the switch is used it is releases ([UpdateRule.startChannel]). Only a copy signed with
 * StreamShield's key ([AppSigning]) is offered updates. The download must match the published
 * size and SHA-256 and be StreamShield signed with that key (Android itself also only installs it
 * over this app if it is signed with the same key). The same check fetches the release notices
 * ([NoticeRule]); their failures are silent.
 *
 * The install goes through Android's [PackageInstaller] with REQUEST_INSTALL_PACKAGES (Android's
 * "Install unknown apps", asked the first time), and **Android always asks the user to confirm**
 * ("Do you want to update this app?", [UpdateInstallReceiver] shows it). Never ask for an update
 * without the user (`setRequireUserAction(USER_ACTION_NOT_REQUIRED)`, the
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION permission): with them, Google Play Protect blocked every
 * new build as a "Harmful app" (28 Dec 2026, AGENTS.md "In-app updates"); the "Build APK" workflow
 * and UpdateNoSilentInstallTest refuse them. When the app cannot finish (installs not allowed,
 * the confirmation cancelled, Android or Play Protect refused it, the download failed), the card
 * offers "Download in browser instead" ([useBrowser], [UpdateFallbackRule]): the browser downloads
 * the APK and Android's own installer installs it. Android then stops the app;
 * [PackageReplacedReceiver] posts "FTATube updated".
 *
 * Main thread, except the network and file work (on [Dispatchers.IO]).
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
    private val openUrl: (String) -> Boolean = { openInBrowser(context, it) }
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last notice list fetched (kept between starts, so a notice shows without a new check). */
    private var notices: List<ReleaseNotice> = prefs.getString(KEY_NOTICES, null)?.let(NoticeRule::parse).orEmpty()

    /**
     * The channel looked in: changed on the main thread ([setChannel]), also read by a download
     * on its own thread (a download from a channel left meanwhile stops, [update]).
     */
    @Volatile
    private var channel: UpdateChannel = UpdateRule.startChannel(UpdateChannel.of(prefs.getString(KEY_CHANNEL, null)))

    /** The channel changed during a check or a download: look again once that is over. */
    private var lookAgain = false

    /** The app's screens are in front ([onAppShown] / [onAppHidden]): Android's confirmation may be shown. */
    private var visible = true

    /** The app went to the background after Android's "Install unknown apps" page was opened. */
    private var leftForPermission = false

    /** The install session handed to Android, and when its confirmation was shown (0: not yet). */
    private var sessionId = -1
    private var confirmShownAt = 0L

    /**
     * Android's confirmation last shown for [sessionId]: shown again when the app comes back while
     * the session still waits (the person left Android's screen with Home; it stays only in Recents,
     * and the card would otherwise spin with no way out).
     */
    private var shownConfirm: Intent? = null

    /**
     * The app's window focus ([onWindowFocus]): Android's confirmation is a translucent dialog in
     * another task, so the app is not stopped under it, but it has the focus. Shown again only
     * when the app has had the focus for a while (no dialog above it: after the screen went off
     * and on with the dialog up, a second one was stacked on it), and never once the person
     * answered it (the focus came back to the app while it stayed in front: Update tapped, and a
     * Play Protect scan or the install still running; a Cancel on a stale second dialog would
     * have aborted an approved update). Review of 5308de4..cb33eb7, finding 2.
     */
    private var focused = true
    private var focusSince = 0L
    private var appShownAt = 0L
    private var focusLostSinceConfirm = false

    /**
     * Android's confirmation is (as far as the app knows) above it: from [showConfirmation] until
     * the focus comes back as the app itself comes back (the confirmation is behind it then). Only
     * a focus loss while it is above counts towards an answer: the app's own dialogs and sheets,
     * the notification shade or a permission dialog later are not the person answering it (review
     * of 8656fd0, H3: such a loss and regain once made the confirmation never shown again).
     */
    private var confirmOnTop = false
    private var confirmAnswered = false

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
            lastCheckAt = prefs.getLong(KEY_LAST_CHECK, 0L)
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var job: Job? = null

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
        if (prefs.getInt(KEY_UPDATED_TO, 0) == installedCode) {
            prefs.edit().remove(KEY_UPDATED_TO).apply()
            android.widget.Toast.makeText(context, "FTATube updated to version $installedCode", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        // An install that Android turned down (reported by UpdateInstallReceiver).
        scope.launch {
            installFailures.collect { failure ->
                if (failure != null) {
                    installFailures.value = null
                    // Android may send one answer twice (a cancel, 4 ms apart, on the emulator):
                    // only an install under way takes it.
                    if (!_state.value.installing) return@collect
                    stopped(failure.problem, failure.detail)
                    // The channel changed while Android had the install: look at the new one.
                    if (lookAgain) {
                        lookAgain = false
                        check()
                    }
                }
            }
        }
        // Android's "Do you want to update this app?" (UpdateInstallReceiver): shown while the
        // app is in front, else when it comes back ([onAppShown]).
        scope.launch {
            confirmations.collect { confirm -> if (confirm != null && visible) showConfirmation(confirm) }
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
        if (_state.value.checking || _state.value.busy || !UpdateRule.looksForUpdates(installedCode)) return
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
     * over). A download from the channel left stops and is not installed, and the new one is
     * looked at then ([update]); an APK already handed to Android, or a download handed to the
     * browser, is left to it. Never offers an older build: a test build newer than the newest
     * release stays until a newer release comes ([UpdateUiState.aheadOfRelease]). "Later" is kept
     * per channel.
     */
    fun setChannel(nightly: Boolean) {
        val next = if (nightly) UpdateChannel.NIGHTLY else UpdateChannel.STABLE
        if (next == channel) return
        channel = next
        prefs.edit().putString(KEY_CHANNEL, next.key).apply()
        _state.update {
            it.copy(
                channel = next,
                latest = kept(next),
                nothingReleased = prefs.getString(latestKey(next), null) == NOTHING_PUBLISHED,
                dismissedCode = prefs.getInt(dismissedKey(next), 0),
                checkFailed = false,
                error = if (it.busy) it.error else "",
                problem = if (it.busy) it.problem else UpdateProblem.NONE,
                needsPermission = false
            )
        }
        leftForPermission = false
        if (_state.value.checking || _state.value.busy) lookAgain = true else check()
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
        leftForPermission = false
        _state.update { it.copy(dismissedCode = code, error = "", problem = UpdateProblem.NONE, needsPermission = false) }
    }

    /**
     * "Update" (and "Try again"): downloads and hands the APK to Android's installer, which asks
     * the user to confirm. The first time Android asks to allow installing apps (its own settings
     * page); coming back with it allowed goes on by itself, coming back without offers the browser
     * ([onAppShown]).
     */
    fun update() {
        val latest = _state.value.latest ?: return
        // available: newer, and this copy is signed with StreamShield's key.
        if (_state.value.busy || !_state.value.available) return
        if (!canInstall()) {
            _state.update { it.copy(needsPermission = true, error = "", problem = UpdateProblem.NONE) }
            leftForPermission = false
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                _state.update { it.copy(needsPermission = false) }
                stopped(UpdateProblem.PERMISSION_PAGE)
            }
            return
        }
        _state.update { it.copy(needsPermission = false, error = "", problem = UpdateProblem.NONE, progress = 0f, sentToBrowser = 0) }
        // The APK of the channel [latest] came from. Test builds switched meanwhile: the download
        // stops (or, finished, is not installed) and the chosen channel is looked at instead.
        val from = channel
        val apkUrl = UpdateRule.apkUrl(from, baseUrl)
        job = scope.launch {
            val result = runCatching {
                val apk = withContext(Dispatchers.IO) {
                    val apk = download(latest, apkUrl, wanted = { channel == from }) { p -> _state.update { s -> s.copy(progress = p) } }
                    // Size and SHA-256 matched what GitHub published; it must also be StreamShield
                    // signed with its key (a replaced release file would fail here).
                    if (!apkIsOfficial(apk)) {
                        apk.delete()
                        throw UpdateException(UpdateProblem.NOT_OFFICIAL)
                    }
                    apk
                }
                // On the main thread, as setChannel: once installing, the switch leaves it to Android.
                if (channel != from) {
                    apk.delete()
                    throw ChannelLeft()
                }
                _state.update { it.copy(progress = -1f, installing = true) }
                confirmShownAt = 0L
                shownConfirm = null
                sessionId = withContext(Dispatchers.IO) { install(apk) }
            }
            result.onFailure { e ->
                if (e is ChannelLeft) {
                    android.util.Log.i("StreamShield", "Update from ${from.key} set aside: the channel changed")
                    _state.update { it.copy(progress = -1f, installing = false, error = "", problem = UpdateProblem.NONE) }
                    lookAgain = false
                    check()
                    return@onFailure
                }
                android.util.Log.w("StreamShield", "Update failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                stopped((e as? UpdateException)?.problem ?: UpdateProblem.DOWNLOAD_FAILED)
                // A newer build may have replaced the one this was looking for, or the channel
                // changed during the download.
                if ((e is UpdateException && e.problem == UpdateProblem.MISMATCH) || lookAgain) {
                    lookAgain = false
                    check()
                }
            }
        }
    }

    /**
     * "Download in browser instead" (offered when the in-app update stopped, [UpdateUiState.offerBrowser]):
     * opens the channel's APK address ([UpdateRule.apkUrl]) in the phone's browser, which
     * downloads it; opening the file shows Android's own installer, which installs it over the app
     * (the same key keeps the library). The browser asks once to be allowed to install apps. The
     * address always serves the channel's newest build: Android takes any newer build with the
     * same key.
     */
    fun useBrowser() {
        val latest = _state.value.latest ?: return
        if (_state.value.busy || !_state.value.available) return
        val url = UpdateRule.apkUrl(channel, baseUrl)
        // For "FTATube updated" once Android has replaced the app (PackageReplacedReceiver).
        prefs.edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).putBoolean(KEY_VIA_BROWSER, true).apply()
        leftForPermission = false
        if (openUrl(url)) {
            android.util.Log.i("StreamShield", "Update ${latest.versionCode} (${channel.key}) handed to the browser")
            _state.update { it.copy(sentToBrowser = latest.versionCode, error = "", problem = UpdateProblem.NONE, needsPermission = false) }
            runCatching { android.widget.Toast.makeText(context, BROWSER_HINT, android.widget.Toast.LENGTH_LONG).show() }
        } else {
            android.util.Log.w("StreamShield", "Update: no browser opened the download")
            stopped(UpdateProblem.NO_BROWSER)
        }
    }

    /**
     * The app is in front again: after Android's "Install unknown apps" page, go on (allowed) or
     * offer the browser (not allowed); a confirmation Android asked for while the app was away is
     * shown now; an install Android dropped without a word is said.
     */
    fun onAppShown() {
        visible = true
        appShownAt = android.os.SystemClock.elapsedRealtime()
        // A notice past its last day goes (the app may have stayed open overnight).
        val notice = pickNotice()
        if (notice != _state.value.notice) _state.update { it.copy(notice = notice) }
        if (_state.value.needsPermission) {
            if (canInstall()) {
                _state.update { it.copy(needsPermission = false) }
                leftForPermission = false
                update()
            } else if (leftForPermission) {
                leftForPermission = false
                _state.update { it.copy(needsPermission = false) }
                stopped(UpdateProblem.PERMISSION_OFF)
            }
        }
        val fresh = confirmations.value
        fresh?.let { showConfirmation(it) }
        if (_state.value.installing && confirmShownAt > 0L) {
            val id = sessionId
            val shownAt = confirmShownAt
            scope.launch {
                // Android's answer to a cancel comes in this moment too; only silence counts.
                delay(SESSION_LOOK_MS)
                val info = if (id < 0) null else withContext(Dispatchers.IO) {
                    runCatching { context.packageManager.packageInstaller.getSessionInfo(id) }
                }
                if (!_state.value.installing || sessionId != id || info == null) return@launch
                val gone = info.isSuccess && info.getOrNull() == null
                if (gone) {
                    stopped(UpdateProblem.NO_ANSWER)
                } else if (info.isSuccess && fresh == null && visible && confirmShownAt == shownAt && mayShowAgain()) {
                    // Still waiting, and no new confirmation came: Android's screen went behind
                    // the app. Show it again rather than leave the card spinning.
                    shownConfirm?.let { showConfirmation(it) }
                }
            }
        }
    }

    /** The app went to the background (Android's own pages count). */
    fun onAppHidden() {
        visible = false
        if (_state.value.needsPermission) leftForPermission = true
    }

    /**
     * The app's window gained or lost the focus (MainActivity). The focus coming back while the
     * app stayed in front, after Android's confirmation had taken it, is the person's answer to
     * it; the focus coming back as the app itself comes back ([FOCUS_ON_SHOW_MS] after
     * [onAppShown]: Home, then the launcher) is not.
     */
    fun onWindowFocus(hasFocus: Boolean) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!hasFocus) {
            focused = false
            if (shownConfirm != null && confirmOnTop) focusLostSinceConfirm = true
            return
        }
        if (!focused && shownConfirm != null && focusLostSinceConfirm && visible) {
            if (now - appShownAt > FOCUS_ON_SHOW_MS) {
                confirmAnswered = true
            } else {
                // The app came back over it (Home, then the launcher or Recents).
                confirmOnTop = false
                focusLostSinceConfirm = false
            }
        }
        focused = true
        focusSince = now
    }

    /** Android's confirmation may be shown again: not answered, and no dialog above the app for a while. */
    private fun mayShowAgain(): Boolean =
        !confirmAnswered && focused && android.os.SystemClock.elapsedRealtime() - focusSince >= FOCUS_HELD_MS

    /** Shows Android's confirmation ([UpdateInstallReceiver] passed it on). */
    private fun showConfirmation(confirm: Intent) {
        confirmations.value = null
        try {
            context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            confirmShownAt = System.currentTimeMillis()
            shownConfirm = confirm
            focusLostSinceConfirm = false
            confirmAnswered = false
            confirmOnTop = true
        } catch (e: Exception) {
            android.util.Log.w("StreamShield", "Update: Android's confirmation didn't open: ${e.javaClass.simpleName}")
            runCatching { if (sessionId >= 0) context.packageManager.packageInstaller.abandonSession(sessionId) }
            stopped(UpdateProblem.NO_CONFIRMATION)
        }
    }

    /** The in-app update stopped: the card says why and what it offers ([UpdateFallbackRule]). */
    private fun stopped(problem: UpdateProblem, detail: String = "") {
        val offer = UpdateFallbackRule.offer(problem, detail) ?: return
        sessionId = -1
        confirmShownAt = 0L
        shownConfirm = null
        _state.update { it.copy(progress = -1f, installing = false, problem = problem, error = offer.text) }
    }

    private fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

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

    /**
     * Downloads the published APK into the cache; it must match [latest]'s size and SHA-256. Stops
     * (the partial file deleted, [ChannelLeft]) as soon as it is no longer [wanted].
     */
    private fun download(latest: LatestBuild, url: String, wanted: () -> Boolean, onProgress: (Float) -> Unit): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "FTATube-${latest.versionCode}.apk")
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("no body")
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0L
            var shown = -1
            var left = false
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (!wanted()) {
                            left = true
                            break
                        }
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        read += n
                        if (read > UpdateRule.MAX_APK_BYTES) throw UpdateException(UpdateProblem.MISMATCH)
                        val percent = (read * 100 / latest.size).toInt().coerceIn(0, 100)
                        if (percent != shown) {
                            shown = percent
                            onProgress(percent / 100f)
                        }
                    }
                }
            }
            if (left) {
                file.delete()
                throw ChannelLeft()
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (read != latest.size || hash != latest.sha256) {
                file.delete()
                throw UpdateException(UpdateProblem.MISMATCH)
            }
        }
        return file
    }

    /**
     * Hands the APK to Android's installer; its answer comes to [UpdateInstallReceiver]: first
     * the confirmation Android asks for (always: no USER_ACTION_NOT_REQUIRED here, see the class
     * KDoc), then a failure or nothing (Android stops the app to replace it). Returns the session.
     */
    private fun install(apk: File): Int {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("StreamShield.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // For "FTATube updated" after Android restarts the app.
                prefs.edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).putBoolean(KEY_VIA_BROWSER, false).commit()
                val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
        return sessionId
    }

    private class UpdateException(val problem: UpdateProblem) : IOException(problem.name)

    /** Test builds were switched during a download: its build is not installed ([update]). */
    private class ChannelLeft : IOException("the update channel changed")

    /** Android's refusal of an install ([UpdateInstallReceiver] → the updater). */
    internal data class InstallFailure(val problem: UpdateProblem, val detail: String = "")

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
        /** When an install was handed to Android, or a download to the browser. */
        private const val KEY_STARTED_AT = "install_started_at"
        /** [KEY_STARTED_AT] was the browser's: the person installs when they get to it. */
        private const val KEY_VIA_BROWSER = "install_via_browser"
        private const val KEY_UPDATED_TO = "updated_to"
        private const val KEY_NOTICES = "notices"
        private const val KEY_DISMISSED_NOTICES = "dismissed_notices"
        const val ACTION_INSTALL_STATUS = "com.example.update.INSTALL_STATUS"
        /** Said while Android has the install: it always asks before it updates the app. */
        const val CONFIRM_HINT = "Android asks you to confirm the update."
        /** Said when the browser got the download (a short note, and the You tab's card). */
        const val BROWSER_HINT = "Your browser downloads the update; open it and tap Install. Your library stays."
        /** The browser link's words (the You tab's card and About & updates). */
        const val BROWSER_ACTION = "Download in browser instead"
        private const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 7301
        /** How long after coming back a silent install session is looked at ([onAppShown]). */
        private const val SESSION_LOOK_MS = 3000L

        /** The focus coming back within this of [onAppShown] is the app coming back, not an answer to Android's confirmation (ms). */
        private const val FOCUS_ON_SHOW_MS = 1500L

        /** Android's confirmation is shown again only after the app has held the focus this long (ms). */
        private const val FOCUS_HELD_MS = 1500L
        /** "FTATube updated" only shortly after an install started from the app. */
        private const val UPDATED_NOTICE_WINDOW_MS = 15 * 60 * 1000L
        /** ... or within a day of a download handed to the browser (installed when the person gets to it). */
        private const val BROWSER_NOTICE_WINDOW_MS = 24 * 60 * 60 * 1000L

        /** The app's screens are up in this process (an updater exists): no notification needed. */
        @Volatile
        private var uiStarted = false

        /** Failures Android reported for an install (UpdateInstallReceiver → the updater). */
        internal val installFailures = MutableStateFlow<InstallFailure?>(null)

        /** Android's confirmation screen waiting to be shown (UpdateInstallReceiver → the updater). */
        internal val confirmations = MutableStateFlow<Intent?>(null)

        /** Whether an updater runs in this process (UpdateInstallReceiver passes the confirmation to it). */
        internal val hasUi: Boolean get() = uiStarted

        private val DEFAULT_HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        private fun latestKey(channel: UpdateChannel): String =
            if (channel == UpdateChannel.NIGHTLY) KEY_LATEST else KEY_LATEST_STABLE

        private fun dismissedKey(channel: UpdateChannel): String =
            if (channel == UpdateChannel.NIGHTLY) KEY_DISMISSED else KEY_DISMISSED_STABLE

        private fun latestJson(b: LatestBuild): String = org.json.JSONObject()
            .put("versionCode", b.versionCode).put("commit", b.commit).put("builtAt", b.builtAt)
            .put("notes", b.notes).put("size", b.size).put("sha256", b.sha256).toString()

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

        /** After an update this app started (or pointed the browser to): a notification to open the new version. */
        internal fun onPackageReplaced(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val started = prefs.getLong(KEY_STARTED_AT, 0L)
            val window = if (prefs.getBoolean(KEY_VIA_BROWSER, false)) BROWSER_NOTICE_WINDOW_MS else UPDATED_NOTICE_WINDOW_MS
            prefs.edit().remove(KEY_STARTED_AT).remove(KEY_VIA_BROWSER).remove(KEY_DISMISSED).remove(KEY_DISMISSED_STABLE).apply()
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
            if (started <= 0L || System.currentTimeMillis() - started > window) return
            // The app is open already (Android may reopen it by itself): the short note instead.
            if (uiStarted) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(context, "FTATube updated to version ${BuildConfig.VERSION_CODE}", android.widget.Toast.LENGTH_LONG).show()
                }
                return
            }
            prefs.edit().putInt(KEY_UPDATED_TO, BuildConfig.VERSION_CODE).apply()
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
            }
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
 * Android's answer to an install. First the confirmation Android asks for ("Do you want to update
 * this app?", always: the app never asks to skip it): passed to the updater, which shows it while
 * the app is in front (an activity started from the background would be refused on Android 10+),
 * or shown at once when no screen of the app runs in this process. A failure goes to the card
 * with what it offers ([UpdateFallbackRule]); a cancel is STATUS_FAILURE_ABORTED, a Google Play
 * Protect block one of the other failures. Success needs nothing here: Android stops the app to
 * replace it.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Android always names the status; a broadcast without one says nothing (silence is
        // caught by AppUpdater.onAppShown's look at the session).
        if (!intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: run {
                AppUpdater.installFailures.value = AppUpdater.InstallFailure(UpdateProblem.NO_CONFIRMATION)
                return
            }
            if (AppUpdater.hasUi) {
                AppUpdater.confirmations.value = confirm
            } else {
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            return
        }
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val problem = UpdateFallbackRule.problemOf(status, detail) ?: return
        android.util.Log.w("StreamShield", "Update install stopped: status $status ${detail.take(200)}")
        AppUpdater.installFailures.value = AppUpdater.InstallFailure(problem, detail)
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
