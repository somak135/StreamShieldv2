package com.example.update

import android.content.pm.PackageInstaller

/** Why an in-app update stopped ([AppUpdater.update]); [UpdateFallbackRule] says what the card offers then. */
enum class UpdateProblem {
    NONE,
    /** Back from Android's "Install unknown apps" page without allowing FTATube. */
    PERMISSION_OFF,
    /** Android's "Install unknown apps" page could not be opened. */
    PERMISSION_PAGE,
    /** Cancelled in Android's confirmation (STATUS_FAILURE_ABORTED). */
    CANCELLED,
    /** Not enough space (STATUS_FAILURE_STORAGE). */
    NO_SPACE,
    /** Any other refusal: blocked (Google Play Protect), conflict, incompatible, invalid. */
    INSTALL_FAILED,
    /** Android asked for the confirmation, but its screen could not be shown. */
    NO_CONFIRMATION,
    /** Android dropped the install without an answer (the session is gone). */
    NO_ANSWER,
    /** The download failed (no connection, an error answer). */
    DOWNLOAD_FAILED,
    /** The download's size or SHA-256 is not the published one (a newer build replaced it). */
    MISMATCH,
    /** The download is not FTATube signed with its key: not installed, and not offered elsewhere. */
    NOT_OFFICIAL,
    /** "Download in browser instead" found no browser. */
    NO_BROWSER
}

/**
 * What the update card says and offers when the in-app update stops (December 2026, the owner:
 * the update stays in the app, and the browser is the way out when the app cannot finish).
 * Every failure but two offers "Download in browser instead": Android's installer then takes the
 * APK the browser downloaded, and refuses one signed with another key just as it would here. For
 * some it cannot help (a Google Play Protect block is per file and is met again at Android's
 * installer; no space stops that install too), but it does no harm and never loops.
 * Not offered when the download is not FTATube's own ([UpdateProblem.NOT_OFFICIAL]:
 * the same file would come) or when no browser opened ([UpdateProblem.NO_BROWSER]). Pure, tested
 * without Android (UpdateFallbackTest).
 */
object UpdateFallbackRule {

    /** The card's message, and whether it offers Try again (in the app) and the browser. */
    data class Offer(val text: String, val tryAgain: Boolean, val browser: Boolean)

    fun offer(problem: UpdateProblem, detail: String = ""): Offer? = when (problem) {
        UpdateProblem.NONE -> null
        UpdateProblem.PERMISSION_OFF -> Offer(PERMISSION_OFF, tryAgain = true, browser = true)
        UpdateProblem.PERMISSION_PAGE -> Offer(PERMISSION_PAGE, tryAgain = true, browser = true)
        UpdateProblem.CANCELLED -> Offer(CANCELLED, tryAgain = true, browser = true)
        UpdateProblem.NO_SPACE -> Offer(NO_SPACE, tryAgain = true, browser = true)
        UpdateProblem.INSTALL_FAILED -> Offer(STOPPED + shortDetail(detail), tryAgain = true, browser = true)
        UpdateProblem.NO_CONFIRMATION -> Offer(NO_CONFIRMATION, tryAgain = true, browser = true)
        UpdateProblem.NO_ANSWER -> Offer(NO_ANSWER, tryAgain = true, browser = true)
        UpdateProblem.DOWNLOAD_FAILED -> Offer(DOWNLOAD_FAILED, tryAgain = true, browser = true)
        UpdateProblem.MISMATCH -> Offer(MISMATCH, tryAgain = true, browser = true)
        UpdateProblem.NOT_OFFICIAL -> Offer(NOT_OFFICIAL, tryAgain = true, browser = false)
        UpdateProblem.NO_BROWSER -> Offer(NO_BROWSER, tryAgain = true, browser = false)
    }

    /** Whether the card offers "Download in browser instead" for [problem]. */
    fun offersBrowser(problem: UpdateProblem): Boolean = offer(problem)?.browser == true

    /**
     * Android's answer ([PackageInstaller.EXTRA_STATUS]) as a problem; null for an answer that is
     * not one (success, or the confirmation Android asks for, which [UpdateInstallReceiver] shows).
     */
    fun problemOf(status: Int, detail: String = ""): UpdateProblem? = when (status) {
        PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_PENDING_USER_ACTION -> null
        // Google Play Protect's "Harmful app blocked" comes as ABORTED too (28 Dec 2026, Android
        // 17: "INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed ..."): not the person's
        // cancel, and the card must say who stopped it.
        PackageInstaller.STATUS_FAILURE_ABORTED ->
            if (detail.contains(VERIFICATION_FAILURE)) UpdateProblem.INSTALL_FAILED else UpdateProblem.CANCELLED
        PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateProblem.NO_SPACE
        // STATUS_FAILURE_BLOCKED (Google Play Protect, a device policy), CONFLICT, INCOMPATIBLE,
        // INVALID and plain FAILURE: Android refused it, whoever decided.
        else -> UpdateProblem.INSTALL_FAILED
    }

    /** Android's own words in brackets when short enough for the card (the log keeps them all). */
    private fun shortDetail(detail: String): String {
        val d = detail.trim()
        return if (d.isEmpty() || d.length > DETAIL_MAX) "." else " ($d)."
    }

    private const val DETAIL_MAX = 60

    /** Android's words when its package verifier (Google Play Protect) refused the install. */
    private const val VERIFICATION_FAILURE = "INSTALL_FAILED_VERIFICATION_FAILURE"

    const val PERMISSION_OFF = "FTATube isn't allowed to install apps, so it can't install the update itself."
    const val PERMISSION_PAGE = "Android's settings didn't open. Allow FTATube to install apps there, then try again."
    const val CANCELLED = "The update was cancelled."
    const val NO_SPACE = "Not enough free space on the phone to install the update."
    /** Followed by Android's words in brackets, or a full stop. */
    const val STOPPED = "Android or Google Play Protect stopped the update"
    const val NO_CONFIRMATION = "Android didn't show its update screen."
    const val NO_ANSWER = "Android didn't finish the update."
    const val DOWNLOAD_FAILED = "The update couldn't be downloaded. Check the connection and try again."
    const val MISMATCH = "The download didn't match the published update. Try again."
    const val NOT_OFFICIAL = "The download isn't signed with FTATube's key, so it wasn't installed."
    const val NO_BROWSER = "No browser opened the download. Install a web browser, or tap Try again."
}
