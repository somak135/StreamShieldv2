package com.example.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The hourly background sync: scheduled while sync is on, with a network, and harmless while off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncWorkerTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    private fun infos(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(SyncWorker.WORK_NAME).get()

    @Test
    fun `an hourly job with a network while on, none while off`() {
        SyncWorker.schedule(context, true)
        val job = infos().single()
        assertEquals(WorkInfo.State.ENQUEUED, job.state)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        assertEquals(TimeUnit.HOURS.toMillis(1), job.periodicityInfo?.repeatIntervalMillis)

        // Scheduling again (each app start) keeps the one job.
        SyncWorker.schedule(context, true)
        assertEquals(job.id, infos().single { !it.state.isFinished }.id)

        SyncWorker.schedule(context, false)
        assertTrue(infos().all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun `the job does nothing while sync is off`() = runBlocking {
        val worker = TestListenableWorkerBuilder<SyncWorker>(context).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
    }
}
