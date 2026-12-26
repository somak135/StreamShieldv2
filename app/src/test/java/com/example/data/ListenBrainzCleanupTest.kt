package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.core.app.ApplicationProvider
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * What ListenBrainz (test build 51) left on a phone goes at the next start ([ListenBrainzCleanup]):
 * its token store, waiting listens, a one-time fix's flag and its sender's work; its switches leave
 * the preferences, and a backup that still names them restores without them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListenBrainzCleanupTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val tokenFile get() = File(context.dataDir, "shared_prefs/${ListenBrainzCleanup.TOKEN_PREFS}.xml")
    private val fixesFile get() = File(context.dataDir, "shared_prefs/${ListenBrainzCleanup.FIXES_PREFS}.xml")
    private val queueFile get() = File(context.noBackupFilesDir, ListenBrainzCleanup.QUEUE_FILE)
    /** Build 51 wrote the queue here first and renamed it; a process that died in between left it. */
    private val queueTmpFile get() = File(context.noBackupFilesDir, ListenBrainzCleanup.QUEUE_FILE + ".tmp")

    /** Stands in for the sender's class; every request below names the removed class instead. */
    class StandInWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result = Result.success()
    }

    /** The sender as build 51 enqueued it (needs a network), naming its class, which is gone now. */
    private fun oldSender(network: Boolean): OneTimeWorkRequest {
        val builder = OneTimeWorkRequestBuilder<StandInWorker>()
        if (network) builder.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        return builder.build().also { it.workSpec.workerClassName = "com.example.scrobble.ListenBrainzWorker" }
    }

    private fun senderStates(): List<WorkInfo.State> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(ListenBrainzCleanup.WORK_NAME).get().map { it.state }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `leftovers go and the waiting sender is cancelled`() {
        // As build 51 left them (written at once, so the files are there).
        context.getSharedPreferences(ListenBrainzCleanup.TOKEN_PREFS, Context.MODE_PRIVATE).edit()
            .putString("token", "test-token-not-real").putString("user_name", "tester").commit()
        context.getSharedPreferences(ListenBrainzCleanup.FIXES_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("smart_song_marks_v1", true).commit()
        queueFile.writeText("{\"at\":1766664000,\"artist\":\"Artist\",\"track\":\"Song\",\"sec\":200}\n")
        queueTmpFile.writeText("{\"at\":1766664000,\"artist\":\"Artist\",\"track\":\"Song\",\"sec\":200}\n")
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ListenBrainzCleanup.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, oldSender(network = true)).result.get()
        assertTrue(tokenFile.exists() && fixesFile.exists() && queueFile.exists() && queueTmpFile.exists())
        assertEquals(listOf(WorkInfo.State.ENQUEUED), senderStates())

        assertTrue(ListenBrainzCleanup.run(context))
        assertFalse(tokenFile.exists() || fixesFile.exists() || queueFile.exists() || queueTmpFile.exists())
        assertEquals(listOf(WorkInfo.State.CANCELLED), senderStates())
        // Read again in this process: nothing (the cached copy went with the file).
        assertNull(context.getSharedPreferences(ListenBrainzCleanup.TOKEN_PREFS, Context.MODE_PRIVATE).getString("token", null))
        assertFalse(tokenFile.exists())

        // The next start finds nothing and does nothing.
        assertFalse(ListenBrainzCleanup.run(context))
    }

    @Test
    fun `only the fix's flag left is removed too`() {
        context.getSharedPreferences(ListenBrainzCleanup.FIXES_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("smart_song_marks_v1", true).commit()
        assertTrue(ListenBrainzCleanup.run(context))
        assertFalse(fixesFile.exists())
        assertFalse(ListenBrainzCleanup.run(context))
    }

    @Test
    fun `a half-written queue alone goes too`() {
        queueTmpFile.writeText("{\"at\":1766664000,\"artist\":\"Artist\",\"track\":\"Song\",\"sec\":200}\n")
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ListenBrainzCleanup.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, oldSender(network = true)).result.get()
        assertTrue(ListenBrainzCleanup.run(context))
        assertFalse(queueTmpFile.exists())
        assertEquals(listOf(WorkInfo.State.CANCELLED), senderStates())
        assertFalse(ListenBrainzCleanup.run(context))
    }

    @Test
    fun `a sender whose class is gone fails without a crash`() {
        // Started before the cleanup could cancel it (a network was there): WorkManager cannot
        // make the worker and marks the work failed; nothing throws.
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ListenBrainzCleanup.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, oldSender(network = false)).result.get()
        assertEquals(listOf(WorkInfo.State.FAILED), senderStates())
        queueFile.writeText("\n")
        assertTrue(ListenBrainzCleanup.run(context))
        assertFalse(queueFile.exists())
    }

    @Test
    fun `old switches are dropped and ignored in backups`() = runBlocking {
        val prefs = mutablePreferencesOf(
            booleanPreferencesKey("listenbrainz") to true,
            booleanPreferencesKey("listenbrainz_now_playing") to true,
            booleanPreferencesKey("hide_shorts") to false
        )
        ListenBrainzCleanup.dropSettings(prefs)
        assertEquals(setOf("hide_shorts"), prefs.asMap().keys.map { it.name }.toSet())

        // Stored by build 51 in the app's own preferences: the start's dropRemovedSettings removes
        // them and leaves the other settings.
        val repo = UserPreferencesRepository(context)
        val switches = listOf(booleanPreferencesKey("listenbrainz"), booleanPreferencesKey("listenbrainz_now_playing"))
        val stored = repo.editStoredForTest { p ->
            switches.forEach { p[it] = true }
            p[booleanPreferencesKey("hide_shorts")] = false
        }
        assertTrue(switches.all { stored[it] == true })
        repo.dropRemovedSettings()
        val after = repo.editStoredForTest()
        assertTrue(switches.none { after.contains(it) })
        assertEquals(false, after[booleanPreferencesKey("hide_shorts")])

        // A backup made with build 51: restores without error, and the switches do not come back.
        repo.restoreFromBackup(JSONObject().put("listenBrainzEnabled", true).put("listenBrainzNowPlaying", true).put("hideShorts", false))
        assertTrue(switches.none { repo.editStoredForTest().contains(it) })
        repo.dropRemovedSettings()
        val restored = repo.preferencesFlow.first()
        assertFalse(restored.hideShorts)
        val exported = repo.toBackupJson(restored)
        assertFalse(exported.has("listenBrainzEnabled") || exported.has("listenBrainzNowPlaying"))
        repo.setHideShorts(true)
    }
}
