package com.example.diagnostics

import android.content.Context
import android.os.Build
import android.webkit.WebView
import com.example.BuildConfig
import com.example.data.ShieldPreferencesState
import com.example.data.ThemeMode
import com.example.data.VideoQuality
import com.example.data.formatSpeedBadge
import com.example.update.AppSigning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What this copy of the app is and what it runs on: the head of Diagnostics' Copy and of crash
 * reports, so a report says which build, phone, Android and WebView it came from. Nothing here
 * is personal: no account, no post box address, no keys, no history.
 */
data class AppInfo(
    val versionName: String,
    val versionCode: Int,
    /** BuildConfig.GIT_COMMIT: 12 hex characters, or "unknown" (AI Studio). */
    val commit: String,
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    /** "com.google.android.webview 143.0.7499.34", or why it is not known. */
    val webView: String,
    /** The app that installed this copy, in words ("com.google.android.packageinstaller"). */
    val installer: String,
    /** Signed with StreamShield's key ([AppSigning]); null when Android would not say. */
    val officialKey: Boolean?
)

/** The Diagnostics header and the settings line, from [AppInfo] and the live settings. */
object AppReport {
    @Volatile
    private var cached: AppInfo? = null

    /**
     * The settings line ([settingsLine]) as it is now, for crash reports (written on whichever
     * thread crashed, so it cannot wait for DataStore). A copy kept up to date by the ViewModel:
     * a plain string holds nothing of the ViewModel once that is gone.
     */
    @Volatile
    var settingsSnapshot: String? = null

    /** The update line ([updatesLine]) as it is now, for crash reports (as [settingsSnapshot]). */
    @Volatile
    var updatesSnapshot: String? = null

    /**
     * This copy's [AppInfo] (worked out once per process: a few package manager calls, so the
     * first call belongs off the main thread; nothing in it changes while the process lives).
     */
    fun info(context: Context): AppInfo = cached ?: collect(context.applicationContext ?: context).also { cached = it }

    /** [info] if it was worked out already (no package manager calls: fine on the main thread). */
    fun cachedInfo(): AppInfo? = cached

    /** Works the information out now (each part on its own: one failing leaves the others). */
    fun collect(context: Context): AppInfo {
        val pm = context.packageManager
        val pkg = context.packageName
        val webView = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } ?: "none"
            } else {
                "not shown before Android 8"
            }
        }.getOrDefault("unknown")
        val installer = runCatching {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(pkg).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(pkg)
            }
            when (name) {
                null -> "none (installed from a computer)"
                pkg -> "StreamShield (its own update)"
                else -> name
            }
        }.getOrDefault("unknown")
        return AppInfo(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            commit = BuildConfig.GIT_COMMIT,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdk = Build.VERSION.SDK_INT,
            webView = webView,
            installer = installer,
            officialKey = AppSigning.installedIsOfficial(context)
        )
    }

    /**
     * The lines that head Diagnostics' Copy and a crash report. Starts "StreamShield <version>"
     * (the owner reads the version first); [settings] is [settingsLine] and [updates] is
     * [updatesLine] (which builds the phone takes), each left out when unknown.
     */
    fun header(info: AppInfo, settings: String?, updates: String? = null): String = buildString {
        append("StreamShield ").append(info.versionName).append(" (").append(info.versionCode).append(')')
        append(", commit ").append(info.commit)
        append('\n').append("Phone: ").append(phoneName(info.manufacturer, info.model))
        append(", Android ").append(info.androidRelease).append(" (API ").append(info.sdk).append(')')
        append('\n').append("WebView: ").append(info.webView)
        append('\n').append("Installed by: ").append(info.installer)
        append('\n').append("Signed with StreamShield's key: ").append(
            when (info.officialKey) {
                true -> "yes"
                false -> "no"
                null -> "unknown"
            }
        )
        if (!updates.isNullOrBlank()) append('\n').append("Updates: ").append(updates)
        if (!settings.isNullOrBlank()) append('\n').append("Settings: ").append(settings)
    }

    /**
     * Which builds this phone takes (Settings → App): "test builds (every change)" or "releases",
     * and whether it still looks once a day.
     */
    fun updatesLine(p: ShieldPreferencesState): String =
        (if (p.nightlyUpdates) "test builds (every change)" else "releases") +
            if (p.updateChecks) "" else ", daily check off"

    /** "Google Pixel 9 Pro"; the maker once when the model already names it ("samsung SM-..."). */
    internal fun phoneName(manufacturer: String, model: String): String = when {
        manufacturer.isBlank() -> model
        model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
    }.trim().ifEmpty { "unknown" }

    /**
     * The settings that most often explain a problem, on one line: ad blocking, SponsorBlock,
     * dislike counts (they change YouTube's row under the video and ask another service),
     * background play, automatic PiP, autoplay, the playback speed and whether it is kept for
     * every video, the video quality on Wi-Fi and mobile data, the theme and whether sync is on.
     * Never the post box, keys or the library.
     */
    fun settingsLine(p: ShieldPreferencesState, syncOn: Boolean): String {
        fun onOff(on: Boolean) = if (on) "on" else "off"
        val theme = when (p.themeMode) {
            ThemeMode.LIGHT -> "light"
            ThemeMode.DARK -> "dark"
            else -> "match device"
        }
        return listOf(
            "ad blocking ${onOff(p.adBlockEnabled)}",
            "SponsorBlock ${onOff(p.sponsorSkipEnabled)}",
            "dislike counts ${onOff(p.returnDislikeEnabled)}",
            "background play ${onOff(p.backgroundPlayEnabled)}",
            "auto PiP ${onOff(p.autoPipOnLeave)}",
            "autoplay ${onOff(p.autoplayEnabled)}",
            "speed ${formatSpeedBadge(p.playbackSpeed)} " + if (p.rememberSpeedAcrossVideos) "kept" else "reset each video",
            VideoQuality.reportText(p.qualityWifi, p.qualityMobile),
            "theme $theme",
            "sync ${onOff(syncOn)}"
        ).let { parts ->
            // Named only when on (it sends songs played to ListenBrainz); never the token.
            if (p.listenBrainzEnabled) parts + "ListenBrainz on" else parts
        }.joinToString(" · ")
    }

    /** The header for Diagnostics' Copy: [header] and when it was copied. */
    fun diagnosticsHeader(info: AppInfo, settings: String?, updates: String? = null, now: Long = System.currentTimeMillis()): String =
        header(info, settings, updates) + "\nCopied: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now))
}
