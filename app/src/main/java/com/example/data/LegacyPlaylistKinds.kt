package com.example.data

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.util.concurrent.atomic.AtomicLong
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
 * does ever waits for the pass.
 *
 * The earliest start known is used: each view model notes its start process-wide when it is made
 * ([noteStart]), and the first attempt's cutoff is stored ([BEFORE_KEY]). So a second view model
 * (an activity finished and opened again in the same process) whose pass happens to take the lock
 * first, or a pass that failed and runs again at the next start, still leaves the YouTube Music
 * playlists made since the first start alone. A playlist with an older `createdAt` that arrives
 * in that moment (synced from another device, restored) is turned like one already there, as
 * before (see the known limit under Music playlists in AGENTS.md).
 *
 * The other gaps are the wall clock's. A playlist made in the milliseconds before the pass reads,
 * while the clock went back since the view model's start, is turned. A MUSIC playlist whose
 * `createdAt` is more than a day ([CLOCK_FAULT_MS]) after this start was not made since: the
 * phone's clock is behind now, or was ahead when it was made. Left alone it would stay a YouTube
 * Music playlist for good and refuse YouTube videos (`addToPlaylist`), so the pass turns it too,
 * at once. Leaving the flag unset for a later start would not help: the stored cutoff keeps the
 * early time, and a corrected clock no longer shows the playlist as being in the future.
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
    /** A playlist made this much after the start was made under a wrong clock, not since the start. */
    const val CLOCK_FAULT_MS = 24 * 60 * 60_000L

    /** Two callers at once (an activity recreated while the first pass runs) never both run it. */
    private val lock = Mutex()

    /** The earliest view model start of this process ([noteStart]); MAX_VALUE before any. */
    private val earliestStart = AtomicLong(Long.MAX_VALUE)

    /** Tests only: run inside the lock before the pass reads anything, to hold it at a chosen moment. */
    @VisibleForTesting
    @Volatile
    internal var beforePassForTests: (suspend () -> Unit)? = null

    /**
     * Notes a view model's start (`System.currentTimeMillis()` taken synchronously when it is made),
     * so every pass of this process uses the earliest one, whichever view model's pass runs first.
     */
    fun noteStart(madeAt: Long) {
        while (true) {
            val known = earliestStart.get()
            if (madeAt >= known || earliestStart.compareAndSet(known, madeAt)) return
        }
    }

    /** True once the pass has run on this installation (or the backup it was restored from). */
    fun done(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DONE_KEY, false)

    /**
     * Runs the pass if it has not run yet; returns the number of playlists changed (0 when it had
     * run already). [madeBefore] is the caller's start (`System.currentTimeMillis()` taken
     * synchronously when it was made, before anything it starts can make a playlist): only
     * playlists made strictly before it, before an earlier start of this process ([noteStart]) or
     * before an earlier attempt's change, plus those made more than [CLOCK_FAULT_MS] after it (a
     * clock fault). Call off the main thread (Room, and synchronous writes of the preferences). A
     * failure leaves the flag unset, so the next start tries again; it never throws.
     */
    suspend fun runOnce(context: Context, library: LibraryRepository, madeBefore: Long): Int = lock.withLock {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE_KEY, false)) return@withLock 0
        try {
            beforePassForTests?.invoke()
            val before = minOf(prefs.getLong(BEFORE_KEY, madeBefore), earliestStart.get(), madeBefore)
            prefs.edit().putLong(BEFORE_KEY, before).commit()
            val after = if (madeBefore > Long.MAX_VALUE - CLOCK_FAULT_MS) Long.MAX_VALUE else madeBefore + CLOCK_FAULT_MS
            val changed = library.makeMusicPlaylistsYouTubes(before, after)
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

    /** Tests only: the earliest start noted in this process (MAX_VALUE before any). */
    @VisibleForTesting
    internal fun earliestStartForTests(): Long = earliestStart.get()

    /** Tests only: a fresh process (FreshAppSingletons). */
    @VisibleForTesting
    internal fun resetForTests() {
        earliestStart.set(Long.MAX_VALUE)
        beforePassForTests = null
    }
}
