package com.example.update

import android.app.DownloadManager

/**
 * How Android's installer is reached for a downloaded update ([UpdateInstallRule.route]). The app
 * holds no install permission (28 Dec 2026, AGENTS.md "In-app updates"), so on Android 8 and later
 * it may not start the installer itself: Android's installer refuses an install asked for by an app
 * that does not declare REQUEST_INSTALL_PACKAGES. Opened from Android's Downloads screen or the
 * "Download complete" notification, the Downloads provider passes the app that made the download
 * as the asker, and the install is refused without a word (logcat `Requesting uid … needs to
 * declare permission`): found on Android 13 (experiments E1, E2) and on Android 17 (28 Dec 2026,
 * Google's package installer, PIA V2), although AOSP's Android 14+ InstallStart takes the caller.
 */
enum class InstallRoute {
    /**
     * Android 8+: the Files app opened at the folder holding the file (by storage path, not the
     * Downloads root): Files starts the installer as itself (MANAGE_DOCUMENTS); Android shows its
     * unknown-apps warning, then "Update this app?" (no screen to allow Files came on Android 13 or
     * 17). Checked on Android 13 (E2b, installed) and Android 17 ("Update this
     * app?", 28 Dec 2026).
     */
    FILES_APP,
    /**
     * Android 7: no per-app install permission yet; the app opens the downloaded file itself and
     * Android's installer asks (with "Unknown sources" on in Android's settings).
     */
    OPEN_FILE
}

/** Where Android's DownloadManager writes the update ([UpdateInstallRule.destination]). */
enum class UpdateDestination {
    /**
     * The phone's Download folder (Environment.DIRECTORY_DOWNLOADS): Android 10+ lets any app's
     * download go there without a storage permission, and Files shows it under "Download".
     */
    PUBLIC_DOWNLOADS,
    /**
     * The app's own folder on shared storage, `Android/data/<package>/files/Download`: no storage
     * permission on any version. Android 7-9 would need WRITE_EXTERNAL_STORAGE for the public
     * Download folder; Files can still open this one there (Android/data is hidden only from
     * Android 11).
     */
    APP_DOWNLOADS
}

/**
 * The update's download and install steps per Android version (28 Dec 2026, the owner: the update
 * stays in the app, no browser, and no "Harmful app blocked"). Pure, tested without Android
 * (UpdateInstallRuleTest).
 *
 * - Android 10+: downloaded to Download; "Open Files" opens Files at Download: tap
 *   FTATube-N.apk, then Update.
 * - Android 8-9: the same in the app's own Download folder (no storage permission).
 * - On Android 8+ DownloadManager's notification shows only while it runs: its "Download complete"
 *   tap would open nothing (refused, see [InstallRoute]).
 * - Android 7: the app's own folder; Install opens the file, and so does the notification.
 *
 * The first time, Android asks to allow the source (Files on 8+, "Unknown sources" on 7): its own
 * screen, nothing the app can or should do for the person.
 */
object UpdateInstallRule {
    const val APK_MIME = "application/vnd.android.package-archive"

    /** ExternalStorageProvider (the Files app's internal storage). */
    const val STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    const val STORAGE_ROOT = "primary"

    /**
     * DocumentsContract.EXTRA_SHOW_ADVANCED (hidden): before Android 11 the Files app hides
     * "Internal storage" unless asked to show it (or the person turned it on), and may then open
     * at Recent or Downloads instead of the folder, where the file's tap is refused (review of
     * 18b0c68, U1). Harmless on Android 11+.
     */
    const val EXTRA_SHOW_ADVANCED = "android.content.extra.SHOW_ADVANCED"

    fun route(sdk: Int): InstallRoute = if (sdk >= 26) InstallRoute.FILES_APP else InstallRoute.OPEN_FILE

    fun destination(sdk: Int): UpdateDestination =
        if (sdk >= 29) UpdateDestination.PUBLIC_DOWNLOADS else UpdateDestination.APP_DOWNLOADS

    /** Whether DownloadManager keeps a "Download complete" notification: only where its tap installs (Android 7). */
    fun notifyWhenDone(sdk: Int): Boolean = route(sdk) == InstallRoute.OPEN_FILE

    /** The file's name (DownloadManager adds "-1" when one of that name is there already). */
    fun fileName(code: Int): String = "FTATube-$code.apk"

    /** The download's title: its notification's while it runs (and Android's Downloads list). */
    fun title(code: Int): String = "FTATube $code"

    /** The folder holding the file, as a document of the Files app's internal storage. */
    fun folderDocumentId(sdk: Int, packageName: String): String = when (destination(sdk)) {
        UpdateDestination.PUBLIC_DOWNLOADS -> "$STORAGE_ROOT:Download"
        UpdateDestination.APP_DOWNLOADS -> "$STORAGE_ROOT:Android/data/$packageName/files/Download"
    }

    /** The card's button once the download is ready. */
    fun buttonLabel(sdk: Int): String = if (route(sdk) == InstallRoute.FILES_APP) "Open Files" else "Install"

    /** Said before Update: what follows (the card). */
    fun beforeNote(sdk: Int): String = when (route(sdk)) {
        InstallRoute.FILES_APP -> "FTATube downloads it, then you install it from the Files app."
        InstallRoute.OPEN_FILE -> "FTATube downloads it, then Android asks you to install it."
    }

    /**
     * Said once the download is ready and checked: what to tap. [fileName] is the name the file
     * got (DownloadManager may have added "-1"); blank for [fileName] of [code].
     */
    fun readyNote(sdk: Int, code: Int, fileName: String = ""): String {
        val name = fileName.ifBlank { fileName(code) }
        return when (route(sdk)) {
            InstallRoute.FILES_APP -> when (destination(sdk)) {
                UpdateDestination.PUBLIC_DOWNLOADS -> "Downloaded. Tap Open Files, then $name in Download, then Update."
                UpdateDestination.APP_DOWNLOADS -> "Downloaded. Tap Open Files, then $name in the folder it opens, then Update."
            }
            InstallRoute.OPEN_FILE -> "Downloaded. Tap Install, then Install in Android's screen."
        }
    }

    /**
     * Said below [readyNote] (review of 18b0c68, U2 and U5): opened from the Downloads list (Files'
     * "Downloads", the Downloads app, its notification) Android refuses the install without a word,
     * and the checked file sits where other apps could replace it before the tap (Android 8-10:
     * apps with the storage permission), which Android shows as a new app to install rather than
     * an update of this one.
     */
    fun readyHint(sdk: Int): String = when (route(sdk)) {
        InstallRoute.FILES_APP -> "Use the Open Files button: from the Downloads list Android won't install it. " + UPDATE_NOT_INSTALL
        InstallRoute.OPEN_FILE -> UPDATE_NOT_INSTALL
    }

    private const val UPDATE_NOT_INSTALL = "Android should ask to update this app; if it asks to install a new one, cancel."

    /** A failed download's reason (DownloadManager.COLUMN_REASON) as the card's problem. */
    fun problemOf(reason: Int): UpdateProblem = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> UpdateProblem.NO_SPACE
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> UpdateProblem.NO_STORAGE
        else -> UpdateProblem.DOWNLOAD_FAILED
    }

    /**
     * How far the download got, 0..1: DownloadManager's total when it knows it, else the
     * published size (GitHub's redirect may come without a length).
     */
    fun fraction(bytes: Long, total: Long, publishedSize: Long): Float {
        val whole = if (total > 0L) total else publishedSize
        if (whole <= 0L || bytes <= 0L) return 0f
        return (bytes.toFloat() / whole).coerceIn(0f, 1f)
    }
}
