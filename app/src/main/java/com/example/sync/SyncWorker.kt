package com.example.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Library sync from the background (SPEC 4): about every hour, only with a network, while sync
 * is on. Uses the app's one engine ([SyncEngine.getInstance]), so it never overlaps a sync the
 * app started. A failure waits for the next hour (or the app's next start); no retries.
 * WorkManager's own R8 rules keep this class (as the other workers).
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val engine = SyncEngine.getInstance(applicationContext)
        if (engine.isOn) engine.syncNow()
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "library_sync"

        /** On while sync is on; [enabled] false removes the job. Keeps an existing job's timing. */
        fun schedule(context: Context, enabled: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!enabled) {
                work.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
