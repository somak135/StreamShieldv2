package com.example.sync

import android.content.Context
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Scans a sync QR code with Google's code scanner: Google Play services shows the camera, so the
 * app needs no camera permission. The scanner's own part is downloaded by Play services the first
 * time; until then (or without Play services) a plain-words reason goes to `onError`. Backing out
 * of the scanner calls neither.
 *
 * ML Kit is set up here, right before a scan, not at every app start: the manifest removes its
 * `MlKitInitProvider`, which did the same set-up when the app started.
 */
object SyncScanner {

    const val NOT_AVAILABLE = "The code scanner is not available on this phone. It needs Google Play services."
    const val SETTING_UP = "The code scanner is still being set up by Google Play services. Try again in a minute."
    const val NOT_READ = "The code could not be read. Try again."

    fun scan(context: Context, onCode: (String) -> Unit, onError: (String) -> Unit) {
        val scanner = try {
            setUp(context)
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build()
            GmsBarcodeScanning.getClient(context, options)
        } catch (e: Exception) {
            onError(NOT_AVAILABLE)
            return
        }
        try {
            scanner.startScan()
                .addOnSuccessListener { code -> code.rawValue?.takeIf { it.isNotBlank() }?.let(onCode) ?: onError(NOT_READ) }
                .addOnFailureListener { e -> onError(message(e)) }
        } catch (e: Exception) {
            onError(NOT_AVAILABLE)
        }
    }

    /**
     * What MlKitInitProvider did at start (the scanner's client needs it). Safe to call before
     * every scan: once done it does nothing (a plain `initialize` would throw the second time).
     */
    internal fun setUp(context: Context) {
        MlKitContext.initializeIfNeeded(context.applicationContext)
    }

    /** Plain words for a scanner failure. */
    fun message(e: Exception): String =
        if (e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE) SETTING_UP else NOT_AVAILABLE
}
