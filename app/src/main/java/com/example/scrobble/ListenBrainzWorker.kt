package com.example.scrobble

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Sends the waiting listens to ListenBrainz ([ListenBrainzSender]). Not periodic: one run is
 * enqueued when a listen was added (and written), when a token is saved or ListenBrainz turned
 * on with listens waiting; it waits for a network, and backs off from 5 minutes when
 * ListenBrainz is busy or out of reach. Does nothing while ListenBrainz is off, without a token
 * or after a 401, and stops before its next call when one of those changes during the run
 * (turning ListenBrainz off or removing the token also cancels it: [cancel]). WorkManager's own
 * R8 rules keep this class (as the other workers).
 */
class ListenBrainzWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        runPending = false
        val listenBrainz = ListenBrainz.get(applicationContext)
        val prefs = UserPreferencesRepository(applicationContext)
        val store = listenBrainz.store
        val token = store.token
        // Read live before every call: a run sending a long queue (up to ~2 minutes) stops when
        // ListenBrainz is turned off, the token changes or ListenBrainz signed the user out.
        val allowed: suspend () -> Boolean = {
            prefs.preferencesFlow.first().listenBrainzEnabled && store.token == token && !store.account.value.signedOut
        }
        if (token.isBlank() || !allowed()) return Result.success()
        val outcome = ListenBrainzSender(
            listenBrainz.queue,
            { type, listens -> listenBrainz.client.submit(token, type, listens) },
            stillAllowed = allowed
        ).sendAll()
        listenBrainz.queue.saveNow()
        return when (outcome) {
            ListenBrainzSender.Outcome.DONE, ListenBrainzSender.Outcome.STOPPED -> Result.success()
            ListenBrainzSender.Outcome.RETRY -> Result.retry()
            ListenBrainzSender.Outcome.SIGNED_OUT -> {
                store.markSignedOut()
                Result.success()
            }
        }
    }

    companion object {
        const val WORK_NAME = "listenbrainz_send"
        const val BACKOFF_MINUTES = 5L

        /** A run is enqueued and has not started yet: it will see what was added since. */
        @Volatile
        private var runPending = false

        /** One run after the current one (if any), with a network. */
        fun enqueue(context: Context) {
            if (runPending) return
            runPending = true
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request())
            } catch (_: Exception) {
                runPending = false
            }
        }

        /**
         * ListenBrainz turned off or the token removed: the waiting run, or the one under way
         * (stopped at its next pause), is cancelled. What was not sent stays in the queue.
         */
        fun cancel(context: Context) {
            runPending = false
            try {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            } catch (_: Exception) {
            }
        }

        internal fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<ListenBrainzWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()

        /** Tests: forget a run left pending by an earlier test. */
        internal fun resetForTest() {
            runPending = false
        }
    }
}
