package com.example.sync

import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Scanning a sync QR code ("I already sync on another device", "Add a computer") with ZXing, an
 * open-source scanner (zxing-android-embedded, Apache 2.0; its camera screen is
 * [SyncScanActivity]). It replaced Google's code scanner in December 2026 (the owner's choice):
 * that one was closed source, brought Google's datatransport telemetry and ML Kit, and failed in
 * the fast build until R8 was told to keep ML Kit's parts.
 *
 * The app asks for the camera only when a scan starts (MainActivity runs [start], asks Android,
 * then opens the scanner with [options] and reads the result with [outcome]). Backing out of the
 * scanner reports nothing.
 */
object SyncScanner {

    /** The line under the camera picture. */
    const val PROMPT = "Point the camera at the code on your other device"

    const val NOT_AVAILABLE = "The camera could not start. Try again; if it keeps happening, restart the phone."
    const val NO_CAMERA = "This device has no camera to scan the code with."
    const val NOT_READ = "The code could not be read. Try again."

    /** The camera was refused at the question: asking again shows the question again. */
    const val CAMERA_REFUSED = "StreamShield needs the camera only to scan the code. Tap again and choose Allow."

    /**
     * Refused for good ("Don't allow" twice, or turned off in settings): Android no longer asks.
     * (A question dismissed without an answer looks the same to the app, hence "if".)
     */
    const val CAMERA_OFF =
        "StreamShield needs the camera to scan the code. If Android doesn't ask, allow it in Android settings: Apps → StreamShield → Permissions → Camera."

    /** What a tap on "scan" does first. */
    enum class Start { SCAN, ASK_CAMERA, NO_CAMERA }

    fun start(hasCamera: Boolean, cameraAllowed: Boolean): Start = when {
        !hasCamera -> Start.NO_CAMERA
        cameraAllowed -> Start.SCAN
        else -> Start.ASK_CAMERA
    }

    /**
     * The message after Android's camera question was answered with no. [canAskAgain]: Android
     * would show the question again (`shouldShowRequestPermissionRationale`); false after the
     * second refusal, when Android answers no by itself.
     */
    fun refusedMessage(canAskAgain: Boolean): String = if (canAskAgain) CAMERA_REFUSED else CAMERA_OFF

    /**
     * QR codes only, upright, no beep and no picture kept, on the app's own camera screen. If the
     * camera is not allowed after all, the screen closes and says so to the app (its own dialog
     * for that wrongly blames "a problem with the Android camera").
     */
    fun options(): ScanOptions = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt(PROMPT)
        .setBeepEnabled(false)
        .setBarcodeImageEnabled(false)
        .setOrientationLocked(true)
        .setCaptureActivity(SyncScanActivity::class.java)
        .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)

    /** What a finished scan means for the app. */
    sealed interface Outcome {
        data class Code(val code: String) : Outcome
        data class Failed(val message: String) : Outcome
        /** Backed out (or the camera screen already said what went wrong): nothing to say. */
        data object Cancelled : Outcome
    }

    /**
     * The scanner's answer: [contents] is the code read (null when backed out), [missingPermission]
     * the scanner's own "no camera permission" (the permission was taken away while it opened),
     * [canAskAgain] as for [refusedMessage].
     */
    fun outcome(contents: String?, missingPermission: Boolean, canAskAgain: Boolean): Outcome = when {
        missingPermission -> Outcome.Failed(refusedMessage(canAskAgain))
        contents == null -> Outcome.Cancelled
        contents.isBlank() -> Outcome.Failed(NOT_READ)
        else -> Outcome.Code(contents.trim())
    }
}
