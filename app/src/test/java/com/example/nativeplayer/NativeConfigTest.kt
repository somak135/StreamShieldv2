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
}
