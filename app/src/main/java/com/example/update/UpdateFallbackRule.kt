package com.example.update

/** Why an in-app update stopped ([AppUpdater.update]); [UpdateFallbackRule] says what the card offers then. */
enum class UpdateProblem {
    NONE,
    /** The download was removed before it finished (its notification's Cancel, Files or the Downloads list). */
    CANCELLED,
    /** Not enough free space for the download (DownloadManager.ERROR_INSUFFICIENT_SPACE). */
    NO_SPACE,
    /** The phone's shared storage is not there (DownloadManager.ERROR_DEVICE_NOT_FOUND). */
    NO_STORAGE,
    /** Android's download manager is turned off or missing (the download could not be started). */
    NO_DOWNLOADER,
    /** The download failed (no connection, an error answer). */
    DOWNLOAD_FAILED,
    /** The download's size or SHA-256 is not the published one (a newer build replaced it). */
    MISMATCH,
    /** The download is not FTATube signed with its key: removed, and not offered elsewhere. */
    NOT_OFFICIAL,
    /** The Files app did not open (or, on Android 7, the file). */
    NO_INSTALL_SCREEN,
    /** "Download in browser instead" found no browser. */
    NO_BROWSER
}

/**
 * What the update card says and offers when the in-app update stops (December 2026, the owner:
 * the update stays in the app, and the browser is the way out when the app cannot finish).
 * Every stop but two offers "Download in browser instead": the browser downloads the APK and
 * Android's installer takes it from there, refusing one signed with another key just as it would
 * from the app. For some it cannot help (no space stops that download too), but it does no harm
 * and never loops. Not offered when the download is not FTATube's own
 * ([UpdateProblem.NOT_OFFICIAL]: the same file would come) or when no browser opened
 * ([UpdateProblem.NO_BROWSER]). The card also offers it beside a ready download (the person's
 * choice, [UpdateUiState.offerBrowser]). Pure, tested without Android (UpdateFallbackTest).
 */
object UpdateFallbackRule {

    /** The card's message, and whether it offers Try again (in the app) and the browser. */
    data class Offer(val text: String, val tryAgain: Boolean, val browser: Boolean)

    fun offer(problem: UpdateProblem): Offer? = when (problem) {
        UpdateProblem.NONE -> null
        UpdateProblem.CANCELLED -> Offer(CANCELLED, tryAgain = true, browser = true)
        UpdateProblem.NO_SPACE -> Offer(NO_SPACE, tryAgain = true, browser = true)
        UpdateProblem.NO_STORAGE -> Offer(NO_STORAGE, tryAgain = true, browser = true)
        UpdateProblem.NO_DOWNLOADER -> Offer(NO_DOWNLOADER, tryAgain = true, browser = true)
        UpdateProblem.DOWNLOAD_FAILED -> Offer(DOWNLOAD_FAILED, tryAgain = true, browser = true)
        UpdateProblem.MISMATCH -> Offer(MISMATCH, tryAgain = true, browser = true)
        UpdateProblem.NOT_OFFICIAL -> Offer(NOT_OFFICIAL, tryAgain = true, browser = false)
        UpdateProblem.NO_INSTALL_SCREEN -> Offer(NO_INSTALL_SCREEN, tryAgain = true, browser = true)
        UpdateProblem.NO_BROWSER -> Offer(NO_BROWSER, tryAgain = true, browser = false)
    }

    /** Whether the card offers "Download in browser instead" for [problem]. */
    fun offersBrowser(problem: UpdateProblem): Boolean = offer(problem)?.browser == true

    const val CANCELLED = "The download was cancelled."
    const val NO_SPACE = "Not enough free space on the phone for the update."
    const val NO_STORAGE = "The phone's storage isn't available for the download."
    const val NO_DOWNLOADER = "Android's download manager is turned off, so FTATube can't download the update."
    const val DOWNLOAD_FAILED = "The update couldn't be downloaded. Check the connection and try again."
    const val MISMATCH = "The download didn't match the published update. Try again."
    const val NOT_OFFICIAL = "The download isn't signed with FTATube's key, so it was deleted."
    const val NO_INSTALL_SCREEN = "The Files app didn't open on this phone."
    const val NO_BROWSER = "No browser opened the download. Install a web browser, or tap Try again."
}
