package com.example.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    /**
     * The build whose download was handed to the phone's browser ([AppUpdater.update]); 0 for
     * none. Android's own installer takes it from there, so the app never hears how it went.
     */
    val sentToBrowser: Int = 0,
    /** Update could not open a browser (none installed, or none took the address). */
    val error: String = ""
) {
    val available: Boolean get() = officialKey == true && UpdateRule.isNewer(latest, installedCode)
    /** The newest build's download was opened in the browser: say how to finish ([AppUpdater.BROWSER_HINT]). */
    val sentLatest: Boolean get() = sentToBrowser > 0 && sentToBrowser == latest?.versionCode
    /** The You tab's card: an update not set aside, or one whose Update failed just now. */
    val showCard: Boolean get() =
        (officialKey == true && UpdateRule.showCard(latest, installedCode, dismissedCode)) ||
            (available && error.isNotEmpty())
    /** "Version 46 · dev-78892a3" (Settings → App). */
    val versionTitle: String get() = UpdateRule.versionTitle(installedCode, installedName, installedCommit)
    /** On releases with a newer build than the newest release: it stays until a newer release. */
    val aheadOfRelease: Boolean get() = UpdateRule.aheadOfRelease(channel, latest, installedCode)
}

/**
 * Looks for a newer build on GitHub and offers it (Settings → "Check for updates" and the You
 * tab's card; [UpdateRule] says when). It looks in the chosen [UpdateChannel]: releases, or every
 * push with Settings → App → Test builds ([setChannel]). The channel is also recorded here, so the
 * first state after start is already the right channel's; until the switch is used it is
 * releases ([UpdateRule.startChannel]). Only a copy signed with StreamShield's key ([AppSigning])
 * is offered updates. The same check fetches the release notices ([NoticeRule]); their failures
 * are silent.
 *
 * Update opens the channel's APK address in the phone's browser ([update]); the browser downloads
 * it and Android's own installer installs it over the app (Android does so only for an APK of
 * this package signed with the same key, which keeps the library). Until December 2026 the app
 * downloaded and installed the update itself (PackageInstaller with REQUEST_INSTALL_PACKAGES and
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION); Google Play Protect then blocked test build 58 on a phone
 * as a "Harmful app", and small apps that install their own updates had the same block lifted by
 * dropping those permissions. So the app holds neither, and the "Build APK" workflow refuses a
 * build that does. [PackageReplacedReceiver] posts "FTATube updated".
 *
 * Main thread, except the network work (on [Dispatchers.IO]).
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
    /** Test builds' stand-in for GitHub ([UpdateRule.TEST_BASE_URL]); empty: GitHub. */
    private val baseUrl: String = UpdateRule.TEST_BASE_URL,
    /** Opens an address in the phone's browser; false when nothing did ([openInBrowser]; a stand-in in tests). */
    private val openUrl: (String) -> Boolean = { openInBrowser(context, it) }
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last notice list fetched (kept between starts, so a notice shows without a new check). */
    private var notices: List<ReleaseNotice> = prefs.getString(KEY_NOTICES, null)?.let(NoticeRule::parse).orEmpty()

    /** The channel looked in: changed on the main thread ([setChannel]). */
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
            lastCheckAt = prefs.getLong(KEY_LAST_CHECK, 0L)
        )
    )
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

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
        // Just updated: a short note, and "FTATube updated" is no longer needed.
        uiStarted = true
        if (prefs.getInt(KEY_UPDATED_TO, 0) == installedCode) {
            prefs.edit().remove(KEY_UPDATED_TO).apply()
            android.widget.Toast.makeText(context, "FTATube updated to version $installedCode", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        // An APK an older version downloaded itself and did not install (it no longer downloads).
        scope.launch(Dispatchers.IO) { runCatching { File(context.cacheDir, "update").deleteRecursively() } }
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
        if (_state.value.checking || !UpdateRule.looksForUpdates(installedCode)) return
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
     * over); a download already handed to the browser is left to it. Never offers an older build:
     * a test build newer than the newest release stays until a newer release comes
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
                error = ""
            )
        }
        if (_state.value.checking) lookAgain = true else check()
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
        _state.update { it.copy(dismissedCode = code, error = "") }
    }

    /**
     * "Update": opens the channel's APK address ([UpdateRule.apkUrl], GitHub's release file) in
     * the phone's browser, which downloads it; opening the file shows Android's own installer,
     * which installs it over the app (the same key keeps the library). The browser, not FTATube,
     * asks once to be allowed to install apps. A short note says what to do ([BROWSER_HINT]), and
     * the You tab's card keeps saying it. The address always serves the channel's newest build,
     * which may be newer than the one offered: Android takes any newer build with the same key.
     */
    fun update() {
        val latest = _state.value.latest ?: return
        // available: newer, and this copy is signed with StreamShield's key.
        if (!_state.value.available) return
        val url = UpdateRule.apkUrl(channel, baseUrl)
        // For "FTATube updated" once Android has replaced the app (PackageReplacedReceiver).
        prefs.edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).apply()
        if (openUrl(url)) {
            android.util.Log.i("StreamShield", "Update ${latest.versionCode} (${channel.key}) handed to the browser")
            _state.update { it.copy(sentToBrowser = latest.versionCode, error = "") }
            runCatching { android.widget.Toast.makeText(context, BROWSER_HINT, android.widget.Toast.LENGTH_LONG).show() }
        } else {
            android.util.Log.w("StreamShield", "Update: no browser opened the download")
            _state.update { it.copy(error = NO_BROWSER) }
        }
    }

    /** The app is in front again: a notice past its last day goes (it may have stayed open overnight). */
    fun onAppShown() {
        val notice = pickNotice()
        if (notice != _state.value.notice) _state.update { it.copy(notice = notice) }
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
        /** When Update last handed a download to the browser (the name is older builds'). */
        private const val KEY_STARTED_AT = "install_started_at"
        private const val KEY_UPDATED_TO = "updated_to"
        private const val KEY_NOTICES = "notices"
        private const val KEY_DISMISSED_NOTICES = "dismissed_notices"
        /** Said when Update hands the download to the browser (a short note, and the You tab's card). */
        const val BROWSER_HINT = "Your browser downloads the update; open it and tap Install. Your library stays."
        internal const val NO_BROWSER = "No browser opened the download. Install a web browser, then tap Update again."
        private const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 7301
        /**
         * "FTATube updated" only within a day of Update: the browser's download and Android's
         * installer take as long as the person takes, and an update installed some other way much
         * later gets no note.
         */
        private const val UPDATED_NOTICE_WINDOW_MS = 24 * 60 * 60 * 1000L

        /** The app's screens are up in this process (an updater exists): no notification needed. */
        @Volatile
        private var uiStarted = false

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

        /** After an update Update pointed to: a notification to open the new version. */
        internal fun onPackageReplaced(context: Context) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val started = prefs.getLong(KEY_STARTED_AT, 0L)
            prefs.edit().remove(KEY_STARTED_AT).remove(KEY_DISMISSED).remove(KEY_DISMISSED_STABLE).apply()
            File(context.cacheDir, "update").deleteRecursively()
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
 * This app was replaced by a newer version (MY_PACKAGE_REPLACED, sent to the app itself whatever
 * installed it; no permission needed).
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) AppUpdater.onPackageReplaced(context)
    }
}
