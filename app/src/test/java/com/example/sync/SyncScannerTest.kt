package com.example.sync

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.client.android.Intents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The sync code scanner is ZXing's open-source camera screen ([SyncScanActivity]), asked for the
 * camera only when a scan starts; Google's code scanner and ML Kit are gone. The scan itself needs
 * a camera (a device).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncScannerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `the scanner is ZXing's upright screen, and Google's code scanner and ML Kit are gone`() {
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_PROVIDERS or PackageManager.GET_SERVICES or
            PackageManager.GET_PERMISSIONS
        val info = context.packageManager.getPackageInfo(context.packageName, flags)
        val activities = info.activities.orEmpty()
        val scan = activities.firstOrNull { it.name == SyncScanActivity::class.java.name }
        assertNotNull(activities.map { it.name }.toString(), scan)
        assertFalse("other apps cannot open it", scan!!.exported)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, scan.screenOrientation)
        // The library's own landscape screen is removed from the manifest.
        assertTrue(activities.none { it.name == "com.journeyapps.barcodescanner.CaptureActivity" })
        // Nothing of Google's scanner: no ML Kit start-up provider or component services, no
        // telemetry (datatransport), no Play services scanner screens.
        val names = activities.map { it.name } + info.providers.orEmpty().map { it.name } + info.services.orEmpty().map { it.name }
        assertTrue(names.toString(), names.none { it.contains("mlkit") || it.contains("datatransport") || it.contains("codescanner") })
        assertTrue(listOf(
            "com.google.mlkit.vision.codescanner.GmsBarcodeScanning",
            "com.google.mlkit.common.sdkinternal.MlKitContext",
            "com.google.android.datatransport.runtime.TransportRuntime"
        ).none { runCatching { Class.forName(it) }.isSuccess })
        // The camera is declared (asked for at the first scan) but not needed to install the app.
        assertTrue(info.requestedPermissions.orEmpty().contains(Manifest.permission.CAMERA))
    }

    @Test
    fun `a scan asks for the camera first, and only when it is not allowed yet`() {
        assertEquals(SyncScanner.Start.SCAN, SyncScanner.start(hasCamera = true, cameraAllowed = true))
        assertEquals(SyncScanner.Start.ASK_CAMERA, SyncScanner.start(hasCamera = true, cameraAllowed = false))
        assertEquals(SyncScanner.Start.NO_CAMERA, SyncScanner.start(hasCamera = false, cameraAllowed = false))
        assertEquals(SyncScanner.Start.NO_CAMERA, SyncScanner.start(hasCamera = false, cameraAllowed = true))
    }

    @Test
    fun `a refused camera says how to go on`() {
        assertEquals(SyncScanner.CAMERA_REFUSED, SyncScanner.refusedMessage(canAskAgain = true))
        // Refused for good: Android no longer asks, so the message points to its settings.
        assertEquals(SyncScanner.CAMERA_OFF, SyncScanner.refusedMessage(canAskAgain = false))
        assertTrue(SyncScanner.CAMERA_OFF.contains("Permissions → Camera"))
    }

    @Test
    fun `the scanner's answer`() {
        val code = "ss-sync:1:join:abc"
        assertEquals(SyncScanner.Outcome.Code(code), SyncScanner.outcome(code, missingPermission = false, canAskAgain = true))
        assertEquals(SyncScanner.Outcome.Code(code), SyncScanner.outcome(" $code\n", missingPermission = false, canAskAgain = true))
        // Backed out: nothing to say.
        assertEquals(SyncScanner.Outcome.Cancelled, SyncScanner.outcome(null, missingPermission = false, canAskAgain = true))
        assertEquals(SyncScanner.Outcome.Failed(SyncScanner.NOT_READ), SyncScanner.outcome("  ", missingPermission = false, canAskAgain = true))
        // The camera was taken away while the screen opened.
        assertEquals(SyncScanner.Outcome.Failed(SyncScanner.CAMERA_OFF), SyncScanner.outcome(null, missingPermission = true, canAskAgain = false))
        assertEquals(SyncScanner.Outcome.Failed(SyncScanner.CAMERA_REFUSED), SyncScanner.outcome(null, missingPermission = true, canAskAgain = true))
    }

    @Test
    fun `the scanner opens the app's own screen for QR codes only, upright and silent`() {
        val intent = SyncScanner.options().createScanIntent(context)
        assertEquals(SyncScanActivity::class.java.name, intent.component?.className)
        assertEquals("QR_CODE", intent.getStringExtra(Intents.Scan.FORMATS))
        assertFalse(intent.getBooleanExtra(Intents.Scan.BEEP_ENABLED, true))
        assertFalse(intent.getBooleanExtra(Intents.Scan.BARCODE_IMAGE_ENABLED, true))
        assertTrue(intent.getBooleanExtra(Intents.Scan.ORIENTATION_LOCKED, false))
        assertFalse(intent.getBooleanExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, true))
        assertEquals(SyncScanner.PROMPT, intent.getStringExtra(Intents.Scan.PROMPT_MESSAGE))
    }

    @Test
    fun `the camera screen opens and closes with its prompt above the navigation bar`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
        val intent = SyncScanner.options().createScanIntent(context)
        val controller = Robolectric.buildActivity(SyncScanActivity::class.java, intent).create().start().resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        val status = controller.get().findViewById<android.widget.TextView>(com.google.zxing.client.android.R.id.zxing_status_view)
        assertEquals(SyncScanner.PROMPT, status.text.toString())
        assertTrue("a gap under the prompt", status.paddingBottom > 0)
        controller.pause().stop().destroy()
    }
}
