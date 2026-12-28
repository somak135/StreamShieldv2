package com.example.nativeplayer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import com.example.engine.AdBlockShieldEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The native video experiment's switch (off, this phone's own) and the page's config. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeConfigTest {

    @Test
    fun onlyThePlayerPageIsToldWhichVideoToStrip() {
        val prefs = ShieldPreferencesState()
        assertEquals("abcdefghijk", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, nativeVideo = "abcdefghijk")).getString("nativeVideo"))
        assertEquals("", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false)).getString("nativeVideo"))
        for (role in listOf("browse", "shorts")) {
            assertEquals(role, "", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = role, nativeVideo = "abcdefghijk")).getString("nativeVideo"))
        }
    }

    /** Make-before-break: only the player page is told which video it prepares (its streams kept). */
    @Test
    fun onlyThePlayerPagePrepares() {
        val prefs = ShieldPreferencesState()
        assertEquals("abcdefghijk", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, nativePrepare = "abcdefghijk")).getString("nativePrepare"))
        assertEquals("", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false)).getString("nativePrepare"))
        assertEquals("", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "shorts", nativePrepare = "abcdefghijk")).getString("nativePrepare"))
    }

    /** A paused handover loaded again (review of round 2, life-1): only the player page keeps it paused. */
    @Test
    fun onlyThePlayerPageKeepsAHandoverPaused() {
        val prefs = ShieldPreferencesState()
        assertEquals("abcdefghijk", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, nativePaused = "abcdefghijk")).getString("nativePaused"))
        assertEquals("", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false)).getString("nativePaused"))
        assertEquals("", JSONObject(AdBlockShieldEngine.configJson(prefs, inPip = false, role = "browse", nativePaused = "abcdefghijk")).getString("nativePaused"))
    }

    @Test
    fun offUntilTurnedOnAndNeverInABackup() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        assertFalse(repo.preferencesFlow.first().nativeVideoExperiment)
        repo.setNativeVideoExperiment(true)
        val on = repo.preferencesFlow.first()
        assertTrue(on.nativeVideoExperiment)
        val backup = repo.toBackupJson(on).toString()
        assertFalse(backup, backup.contains("native", ignoreCase = true))
        repo.setNativeVideoExperiment(false)
        assertFalse(repo.preferencesFlow.first().nativeVideoExperiment)
    }

    /**
     * Review tests-8: the switch is this installation's own. Android's Auto Backup and device
     * transfer copy the settings file but never noBackupFilesDir, so a value written by another
     * installation reads as off until the switch is turned on here.
     */
    @Test
    fun aSwitchFromAnotherInstallationReadsAsOff() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)
        repo.setNativeVideoExperiment(true)
        assertTrue(repo.preferencesFlow.first().nativeVideoExperiment)
        val idFile = java.io.File(context.noBackupFilesDir, com.example.data.InstallId.FILE)
        assertTrue(idFile.exists())
        // The new phone: the same settings file, an empty noBackupFilesDir.
        assertTrue(idFile.delete())
        val restored = UserPreferencesRepository(context)
        assertFalse(restored.preferencesFlow.first().nativeVideoExperiment)
        restored.setNativeVideoExperiment(true)
        assertTrue(restored.preferencesFlow.first().nativeVideoExperiment)
        restored.setNativeVideoExperiment(false)
    }
}
