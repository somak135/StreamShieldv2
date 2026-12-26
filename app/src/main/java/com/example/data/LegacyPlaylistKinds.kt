package com.example.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A one-time pass that gives YouTube back the playlists older versions stored as YouTube Music's.
 *
 * Since December 2026 a playlist's kind follows the surface it is made or saved from
 * ([PlaylistKindRule]: the You tab and YouTube's Save sheets make YouTube playlists, the Music tab
 * and YouTube Music's menus YouTube Music ones). Published builds up to 51 had no YouTube Music
 * surface that made playlists, but stored kind MUSIC for a playlist made from a music video on
 * regular YouTube (the kind came from the video's `isMusic`). Such a playlist would leave the You
 * tab for the Music tab after the update. So on the first start of a version with this pass, every
 * MUSIC playlist of the user's own becomes VIDEO ([LibraryRepository.makeMusicPlaylistsYouTubes],
 * recorded for sync, so other devices get the change); the built-in lists are not touched.
 *
 * It runs once only: the flag [DONE_KEY] in the SharedPreferences file [PREFS] is written after
 * the pass, and YouTube Music playlists made afterwards stay YouTube Music's. A fresh install runs
 * it on an empty library and never again. The flag is left in Android's Auto Backup and device
 * transfer on purpose: it must travel with the database it describes (a database restored from a
 * backup taken after the pass holds real YouTube Music playlists, one taken before still needs the
 * pass). It is not a preference, so the app's own backup file never carries it; that file marks
 * its kinds instead ([BackupManager]'s `playlistKindsBySurface`).
 */
object LegacyPlaylistKinds {
    const val PREFS = "playlist_kinds"
    const val DONE_KEY = "legacy_music_made_video"

    /** Two callers at once (an activity recreated while the first pass runs) never both run it. */
    private val lock = Mutex()

    /** True once the pass has run on this installation (or the backup it was restored from). */
    fun done(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE_KEY, false)

    /**
     * Runs the pass if it has not run yet; returns the number of playlists changed (0 when it had
     * run already). Call off the main thread (Room, and a synchronous write of the flag). A failure
     * leaves the flag unset, so the next start tries again; it never throws.
     */
    suspend fun runOnce(context: Context, library: LibraryRepository): Int = lock.withLock {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE_KEY, false)) return@withLock 0
        try {
            val changed = library.makeMusicPlaylistsYouTubes()
            prefs.edit().putBoolean(DONE_KEY, true).commit()
            if (changed > 0) Log.i("StreamShield", "Playlists: $changed made by an older version moved back to YouTube's")
            changed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("StreamShield", "Playlists: the one-time kind fix failed (${e.javaClass.simpleName}), trying at the next start")
            0
        }
    }
}
