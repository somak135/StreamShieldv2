package com.example.sync

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.google.mlkit.common.sdkinternal.MlKitContext
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * ML Kit is not set up at app start (its start-up provider is removed from the manifest) but by
 * [SyncScanner] right before a scan. The scan itself needs Google Play services (a device).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncScannerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `ML Kit's start-up provider is not in the app`() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS)
        val names = info.providers.orEmpty().map { it.name }
        assertTrue(names.toString(), names.none { it.contains("MlKitInitProvider") })
        // ML Kit's components are still declared (what the set-up before a scan reads).
        @Suppress("DEPRECATION")
        val services = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SERVICES).services.orEmpty()
        assertTrue(services.any { it.name == "com.google.mlkit.common.internal.MlKitComponentDiscoveryService" })
    }

    @Test
    fun `a scan sets ML Kit up once and reports in plain words without Play services`() {
        val errors = ArrayList<String>()
        SyncScanner.scan(context, onCode = { error("no code without a camera: $it") }, onError = { errors += it })
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(MlKitContext.getInstance())
        // Robolectric has no Play services: one plain-words reason, nothing thrown.
        assertTrue(errors.toString(), errors.size == 1 && errors[0] in setOf(SyncScanner.NOT_AVAILABLE, SyncScanner.SETTING_UP))
        // Every scan sets ML Kit up again: that must do nothing once done. Called directly, since a
        // set-up that threw inside scan would give the same plain-words error as no Play services.
        val first = MlKitContext.getInstance()
        SyncScanner.setUp(context)
        SyncScanner.setUp(context)
        assertSame(first, MlKitContext.getInstance())
    }
}
