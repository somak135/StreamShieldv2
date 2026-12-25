package com.example.scrobble

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * ListenBrainz scrobbling (Settings → ListenBrainz; optional, off until the user turns it on and
 * saves their own token). One per process, shared by the ViewModel and [ListenBrainzWorker]: the
 * token ([store]), the waiting listens ([queue]) and the API ([client]). Which plays count is
 * [ScrobbleRule]; the caller checks that ListenBrainz is on (read live, at call time).
 */
class ListenBrainz private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val store = ListenBrainzStore(app)
    /** Made on first call (the HTTP client is not needed to count or clear listens). */
    val client: ListenBrainzClient by lazy { ListenBrainzClient() }
    /**
     * A new listen written starts the sender, except while ListenBrainz signed the user out (a run
     * would only start and stop): checking the token again sends what waits ([sendWaiting]).
     */
    val queue = ScrobbleQueue(File(app.noBackupFilesDir, QUEUE_FILE), scope, onAdded = {
        if (!store.account.value.signedOut) ListenBrainzWorker.enqueue(app)
    })

    /** A song counted: kept until sent (also while signed out). Nothing is kept without a token. */
    fun listened(listen: Listen) {
        if (store.token.isBlank()) return
        queue.add(listen)
    }

    /** "Send what's playing now": one call when a song starts; not kept or tried again. */
    fun playingNow(listen: Listen) {
        val token = store.token
        if (token.isBlank() || store.account.value.signedOut) return
        scope.launch {
            if (client.submit(token, ListenType.PLAYING_NOW, listOf(listen)) == ListenBrainzClient.Submit.SignedOut) {
                store.markSignedOut()
            }
        }
    }

    /** Starts sending what waits (a token was saved, ListenBrainz turned on). */
    fun sendWaiting() {
        scope.launch { if (queue.count() > 0) ListenBrainzWorker.enqueue(app) }
    }

    /** Reads the waiting listens' file, for Settings' count (background thread). */
    fun loadQueue() {
        scope.launch { queue.count() }
    }

    companion object {
        /** In `noBackupFilesDir`: never in Android's backups or transfers. */
        const val QUEUE_FILE = "listenbrainz_queue.jsonl"

        @Volatile
        private var instance: ListenBrainz? = null

        fun get(context: Context): ListenBrainz =
            instance ?: synchronized(this) { instance ?: ListenBrainz(context).also { instance = it } }

        /** Tests: each test's app gets its own (Robolectric makes a new one per test). */
        internal fun resetForTest() {
            instance = null
        }
    }
}
