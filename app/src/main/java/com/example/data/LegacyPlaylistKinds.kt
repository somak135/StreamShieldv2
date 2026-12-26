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
 * MUSIC playlist of the user's own made before that start becomes VIDEO
 * ([LibraryRepository.makeMusicPlaylistsYouTubes], recorded for sync, so other devices get the
 * change); the built-in lists are not touched.
 *
 * Why "made before that start": the pass runs off the main thread a moment after the view model
 * is made, so a YouTube Music playlist could be made (or arrive by sync, or from a restored
 * backup file) before the pass reads the table; turning that
 * one into YouTube's would be wrong (seen as a flaky unit test on a busy PC; on a phone a slow
 * first database open, such as the 7 to 10 migration, widens the window). So the caller passes
 * a time taken synchronously when it starts (`madeBefore`, the view model's construction), and
 * only playlists whose `createdAt` is strictly earlier change. A check on the data rather than a
 * wait: it covers every writer (the sheets, the Music tab's "+", imports, restores and sync,
 * which keeps a playlist's own `createdAt`), not only the view model's, and nothing the user
 * does ever waits for the pass. The first attempt's time is stored ([BEFORE_KEY]) and the
 * earliest stored or given time is used, so a pass that failed and runs again at the next start,
 * or a second view model whose pass happens to run first, still leaves the YouTube Music
 * playlists made since that first attempt alone. A playlist with an older `createdAt` that
 * arrives in that moment (synced from another device, restored) is turned like one already
 * there, as before (see the known limit under Music playlists in AGENTS.md). The other gaps are
 * the wall clock's: a playlist made in the milliseconds before the pass reads, while the clock
 * went back since the view model's start, is turned; a phone whose clock is far behind at that
 * first start keeps its old playlists as YouTube Music's (no harm beyond where they are listed).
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
    /** The first attempt's `madeBefore` (ms since 1970); kept with the flag, it travels the same way. */
    const val BEFORE_KEY = "legacy_music_made_before"

    /** Two callers at once (an activity recreated while the first pass runs) never both run it. */
    private val lock = Mutex()

    /** True once the pass has run on this installation (or the backup it was restored from). */
    fun done(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE_KEY, false)

    /**
     * Runs the pass if it has not run yet; returns the number of playlists changed (0 when it had
     * run already). [madeBefore] is the caller's start (`System.currentTimeMillis()` taken
     * synchronously when it was made, before anything it starts can make a playlist): only
     * playlists made strictly before it, or before an earlier attempt's, change. Call off the main
     * thread (Room, and synchronous writes of the preferences). A failure leaves the flag unset, so
     * the next start tries again; it never throws.
     */
    suspend fun runOnce(context: Context, library: LibraryRepository, madeBefore: Long): Int = lock.withLock {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE_KEY, false)) return@withLock 0
        try {
            val before = minOf(prefs.getLong(BEFORE_KEY, madeBefore), madeBefore)
            prefs.edit().putLong(BEFORE_KEY, before).commit()
            val changed = library.makeMusicPlaylistsYouTubes(before)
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
