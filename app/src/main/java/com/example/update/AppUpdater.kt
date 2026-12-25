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
    val installing: Boolean = false,
    /** Android's "Install unknown apps" is off for StreamShield (asked once). */
    val needsPermission: Boolean = false,
    val error: String = ""
) {
    val available: Boolean get() = officialKey == true && UpdateRule.isNewer(latest, installedCode)
    val busy: Boolean get() = progress >= 0f || installing
    /** The You tab's card: an update not set aside, or one being fetched or installed. */
    val showCard: Boolean get() =
        (officialKey == true && UpdateRule.showCard(latest, installedCode, dismissedCode)) || busy ||
            (available && (needsPermission || error.isNotEmpty()))
    /** "Version 46 · dev-78892a3" (Settings → App). */
    val versionTitle: String get() = UpdateRule.versionTitle(installedCode, installedName, installedCommit)
    /** On releases with a newer build than the newest release: it stays until a newer release. */
    val aheadOfRelease: Boolean get() = UpdateRule.aheadOfRelease(channel, latest, installedCode)
}

/**
 * Looks for a newer build on GitHub, downloads it and installs it (Settings → "Check for updates"
 * and the You tab's card; [UpdateRule] says when). It looks in the chosen [UpdateChannel]:
 * releases, or every push with Settings → App → Test builds ([setChannel]). The channel is also
 * recorded here, so the first state after start is already the right channel's; until the
 * switch is used it is releases ([UpdateRule.startChannel]). Only a copy signed with
 * StreamShield's key ([AppSigning]) is offered updates. The download must match the published
 * size and SHA-256 and be StreamShield signed with that key (Android itself also only installs it
 * over this app if it is signed with the same key). The same check fetches the release notices
 * ([NoticeRule]); their failures are silent. The install goes through Android's
 * [PackageInstaller]: once StreamShield may install apps (Android's "Install unknown apps", asked
 * the first time), Android 12+ installs its own update without asking again
 * ([PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED] with the
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION permission); older versions show their own confirmation.
 * Android then stops the app; [PackageReplacedReceiver] posts "StreamShield updated".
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
    private val baseUrl: String = UpdateRule.TEST_BASE_URL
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
        // Just updated by this app: a short note, and "StreamShield updated" is no longer needed
        // (Android may reopen the app by itself; the notification is for when it does not).
        uiStarted = true
        if (prefs.getInt(KEY_UPDATED_TO, 0) == installedCode) {
            prefs.edit().remove(KEY_UPDATED_TO).apply()
            android.widget.Toast.makeText(context, "StreamShield updated to version $installedCode", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        // An install that Android turned down (reported by UpdateInstallReceiver).
        scope.launch {
            installFailures.collect { message ->
                if (message != null) {
                    installFailures.value = null
                    _state.update { it.copy(installing = false, progress = -1f, error = message) }
                    // The channel changed while Android had the install: look at the new one.
                    if (lookAgain) {
                        lookAgain = false
                        check()
                    }
                }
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
     * looked at then ([update]); an APK already handed to Android is left to it. Never offers an
     * older build: a test build newer than the newest release stays until a newer release comes
     * ([UpdateUiState.aheadOfRelease]). "Later" is kept per channel.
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
                needsPermission = false
            )
        }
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
        _state.update { it.copy(dismissedCode = code, error = "", needsPermission = false) }
    }

    /**
     * "Update": downloads and installs. The first time Android asks to allow installing apps
     * (its own settings page); coming back with it allowed goes on by itself ([onAppShown]).
     */
    fun update() {
        val latest = _state.value.latest ?: return
        // available: newer, and this copy is signed with StreamShield's key.
        if (_state.value.busy || !_state.value.available) return
        if (!canInstall()) {
            _state.update { it.copy(needsPermission = true, error = "") }
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                _state.update { it.copy(error = "Allow StreamShield to install apps in Android's settings, then tap Update.") }
            }
            return
        }
        _state.update { it.copy(needsPermission = false, error = "", progress = 0f) }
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
                        throw UpdateException(NOT_OFFICIAL)
                    }
                    apk
                }
                // On the main thread, as setChannel: once installing, the switch leaves it to Android.
                if (channel != from) {
                    apk.delete()
                    throw ChannelLeft()
                }
                _state.update { it.copy(progress = -1f, installing = true) }
                withContext(Dispatchers.IO) { install(apk) }
            }
            result.onFailure { e ->
                if (e is ChannelLeft) {
                    android.util.Log.i("StreamShield", "Update from ${from.key} set aside: the channel changed")
                    _state.update { it.copy(progress = -1f, installing = false, error = "") }
                    lookAgain = false
                    check()
                    return@onFailure
                }
                android.util.Log.w("StreamShield", "Update failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
                val message = (e as? UpdateException)?.message ?: "The update couldn't be downloaded. Check the connection and try again."
                _state.update { it.copy(progress = -1f, installing = false, error = message) }
                // A newer build may have replaced the one this was looking for, or the channel
                // changed during the download.
                if ((e is UpdateException && e.recheck) || lookAgain) {
                    lookAgain = false
                    check()
                }
            }
        }
    }

    /** The app is in front again: after Android's "Install unknown apps" page, go on. */
    fun onAppShown() {
        // A notice past its last day goes (the app may have stayed open overnight).
        val notice = pickNotice()
        if (notice != _state.value.notice) _state.update { it.copy(notice = notice) }
        if (_state.value.needsPermission && canInstall()) {
            _state.update { it.copy(needsPermission = false) }
            update()
        }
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
        val file = File(dir, "StreamShield-${latest.versionCode}.apk")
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
                        if (read > UpdateRule.MAX_APK_BYTES) throw UpdateException(MISMATCH, recheck = true)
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
                throw UpdateException(MISMATCH, recheck = true)
            }
        }
        return file
    }

    /** Hands the APK to Android's installer; the result comes to [UpdateInstallReceiver]. */
    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("StreamShield.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // For "StreamShield updated" after Android restarts the app.
                prefs.edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).commit()
                val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    private class UpdateException(message: String, val recheck: Boolean = false) : IOException(message)

    /** Test builds were switched during a download: its build is not installed ([update]). */
    private class ChannelLeft : IOException("the update channel changed")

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
        private const val KEY_STARTED_AT = "install_started_at"
        private const val KEY_UPDATED_TO = "updated_to"
        private const val KEY_NOTICES = "notices"
        private const val KEY_DISMISSED_NOTICES = "dismissed_notices"
        const val ACTION_INSTALL_STATUS = "com.example.update.INSTALL_STATUS"
        private const val MISMATCH = "The download didn't match the published update. Try again."
        internal const val NOT_OFFICIAL = "The download isn't signed with StreamShield's key, so it wasn't installed."
        private const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 7301
        /** "StreamShield updated" only shortly after an install started from the app. */
        private const val UPDATED_NOTICE_WINDOW_MS = 15 * 60 * 1000L

        /** The app's screens are up in this process (an updater exists): no notification needed. */
        @Volatile
        private var uiStarted = false

        /** Failures Android reported for an install (UpdateInstallReceiver → the updater). */
        internal val installFailures = MutableStateFlow<String?>(null)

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

        /** After an update this app started: a notification to open the new version. */
        internal fun onPackageReplaced(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val started = prefs.getLong(KEY_STARTED_AT, 0L)
            prefs.edit().remove(KEY_STARTED_AT).remove(KEY_DISMISSED).remove(KEY_DISMISSED_STABLE).apply()
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
            if (started <= 0L || System.currentTimeMillis() - started > UPDATED_NOTICE_WINDOW_MS) return
            // The app is open already (Android may reopen it by itself): the short note instead.
            if (uiStarted) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(context, "StreamShield updated to version ${BuildConfig.VERSION_CODE}", android.widget.Toast.LENGTH_LONG).show()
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
                .setContentTitle("StreamShield updated")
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
 * Android's answer to an install: it may first need the user's confirmation (older Android, or
 * when it does not allow an update without one), which is shown at once; a failure goes to the
 * You tab's card. Success needs nothing here: Android stops the app to replace it.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    AppUpdater.installFailures.value = "Android didn't show its install screen. Try again."
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                AppUpdater.installFailures.value = "The update was cancelled."
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                android.util.Log.w("StreamShield", "Update install failed: $detail")
                AppUpdater.installFailures.value = "Android couldn't install the update" +
                    (if (detail.isNotBlank()) " ($detail)." else ".")
            }
        }
    }
}

/** This app was replaced by a newer version (MY_PACKAGE_REPLACED). */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) AppUpdater.onPackageReplaced(context)
    }
}
