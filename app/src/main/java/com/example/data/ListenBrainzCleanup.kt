package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.work.WorkManager
import java.io.File

/**
 * Removes what ListenBrainz scrobbling left on a phone. It was in test build 51 (25 Dec 2026) and
 * was taken out again on 26 Dec 2026 (the owner: ListenBrainz needs an account token and its
 * listening histories are public). What it kept:
 * - the user's token and account name in the SharedPreferences file [TOKEN_PREFS];
 * - the listens not sent yet in `noBackupFilesDir/`[QUEUE_FILE] (written as [QUEUE_FILE]`.tmp`
 *   and renamed: a process that died in between left the `.tmp`);
 * - its sender, unique WorkManager work [WORK_NAME], waiting for a network or backing off;
 * - a one-time fix's flag in the SharedPreferences file [FIXES_PREFS] (smart downloads' marks);
 * - two switches in the app's preferences ([dropSettings], from
 *   [UserPreferencesRepository.dropRemovedSettings]).
 *
 * [run] is called at every start ([com.example.StreamShieldApplication.onCreate], after
 * androidx.startup has started WorkManager) and costs four file checks when nothing is there.
 * The sender could only have been enqueued after a token was saved (or with listens waiting), so
 * the work is cancelled only when one of those files is still there. A run of that work started
 * before the cancel finds no worker class: WorkManager (2.10) logs "Could not create Worker" and
 * marks the work failed, without a crash.
 */
object ListenBrainzCleanup {
    /** The token store (`shared_prefs/listenbrainz.xml`), still excluded from backups until it is gone. */
    const val TOKEN_PREFS = "listenbrainz"
    const val QUEUE_FILE = "listenbrainz_queue.jsonl"
    const val WORK_NAME = "listenbrainz_send"
    const val FIXES_PREFS = "offline_fixes"

    /** The removed settings' keys in the app's preferences. */
    private val SETTING_KEYS = listOf(booleanPreferencesKey("listenbrainz"), booleanPreferencesKey("listenbrainz_now_playing"))

    /**
     * Deletes the files and cancels the work, once something of it is found. Returns true when
     * there was something to remove. Never throws: a cleanup must not stop the app from starting.
     */
    fun run(context: Context): Boolean {
        return try {
            val app = context.applicationContext
            val token = sharedPrefsFile(app, TOKEN_PREFS)
            val queue = File(app.noBackupFilesDir, QUEUE_FILE)
            val queueTmp = File(app.noBackupFilesDir, "$QUEUE_FILE.tmp")
            val fixes = sharedPrefsFile(app, FIXES_PREFS)
            val senderMayWait = token.exists() || queue.exists() || queueTmp.exists()
            if (!senderMayWait && !fixes.exists()) return false
            if (senderMayWait) {
                try {
                    WorkManager.getInstance(app).cancelUniqueWork(WORK_NAME)
                } catch (_: Exception) {
                    // WorkManager not started (tests without it): nothing of it can run here either.
                }
            }
            app.deleteSharedPreferences(TOKEN_PREFS)
            app.deleteSharedPreferences(FIXES_PREFS)
            queue.delete()
            queueTmp.delete()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Drops the removed switches ("ListenBrainz", "Send what's playing now") from [prefs]. */
    fun dropSettings(prefs: MutablePreferences) {
        SETTING_KEYS.forEach { prefs.remove(it) }
    }

    /** Where Android keeps the SharedPreferences file [name] (only checked, never opened). */
    private fun sharedPrefsFile(context: Context, name: String): File =
        File(context.dataDir, "shared_prefs/$name.xml")
}
