package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Continue from other devices": on by default and in backups; the dismissed card is not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContinuePreferencesTest {

    private val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())

    @Before
    fun clear() = runBlocking {
        repo.setContinueOffers(true)
        repo.setContinueDismissed("")
    }

    @Test
    fun `stored and backed up`() = runBlocking {
        assertTrue(ShieldPreferencesState().continueOffers)
        assertEquals("", ShieldPreferencesState().continueDismissed)
        repo.setContinueOffers(false)
        repo.setContinueDismissed("videoAAAAAA@1767000000000")
        val p = repo.preferencesFlow.first()
        assertFalse(p.continueOffers)
        assertEquals("videoAAAAAA@1767000000000", p.continueDismissed)

        val json = repo.toBackupJson(p)
        assertFalse(json.getBoolean("continueOffers"))
        // This phone's own: no dismissed card in a backup.
        assertFalse(json.toString().contains("videoAAAAAA"))

        repo.restoreFromBackup(JSONObject().put("continueOffers", true))
        assertTrue(repo.preferencesFlow.first().continueOffers)
        // A backup without the key leaves it as it is.
        repo.setContinueOffers(false)
        repo.restoreFromBackup(JSONObject())
        assertFalse(repo.preferencesFlow.first().continueOffers)
    }

    @Test
    fun `the dismissed card does not count as a page setting`() {
        val a = ShieldPreferencesState()
        assertTrue(a.sameExceptCounts(a.copy(continueDismissed = "videoAAAAAA@1")))
        assertFalse(a.sameExceptCounts(a.copy(continueOffers = false)))
    }
}
