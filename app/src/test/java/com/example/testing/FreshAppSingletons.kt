package com.example.testing

import com.example.data.LegacyPlaylistKinds
import com.example.data.PreferencesStore
import com.example.data.StreamShieldDatabase
import com.example.lyrics.LyricsService
import com.example.recommend.ChannelAvatars
import com.example.service.SongCover
import com.example.sync.SyncEngine
import org.robolectric.pluginapi.TestEnvironmentLifecyclePlugin

/**
 * Gives every Robolectric test the app's process-wide singletons fresh, made for its own
 * Application and temp folder (registered in `META-INF/services`, so it runs before each test's
 * Application is created, for every test class, also future ones).
 *
 * Why (the hang of full unit-test runs, December 2026): Robolectric keeps one sandbox, with its
 * statics, for all tests of an SDK level, so the app's one DataStore, database and sync engine
 * lived on from the first test that made them. DataStore runs an edit's transform in the caller's
 * context while it holds its write lock; an edit a ViewModel started on the main thread needs one
 * more main-looper task, and when the test ended first, Robolectric emptied the main looper for
 * the next test and that task was lost. The shared DataStore then kept its lock for good, and the
 * next test to write a preference (ContinueVmTest.setUp, PagePushTest, ...) waited forever with
 * every thread idle. `PendingPrefsWriteTest` shows it.
 */
class FreshAppSingletons : TestEnvironmentLifecyclePlugin {

    override fun onSetupApplicationState() = resetAll()

    companion object {
        fun resetAll() {
            PreferencesStore.resetForTests()
            closeDatabase()
            setStatic(SyncEngine::class.java, "instance", null)
            setStatic(LyricsService::class.java, "instance", null)
            ChannelAvatars::class.java.getDeclaredField("file").apply { isAccessible = true }.set(ChannelAvatars, null)
            LegacyPlaylistKinds.resetForTests()
            // The lock screen and widget cover (one per process), its loads and listeners.
            SongCover.resetForTest()
            // The native video experiment's extraction stand-in and the test fallback's handler.
            com.example.nativeplayer.NativeVideoPlayer.extractionForTests = null
            com.example.nativeplayer.NativeVideoPlayer.preparedForTests = null
            com.example.nativeplayer.NativeTestFallback.handler = null
            // Diagnostics' native counts ("N played, M fell back"), which the native tests' fallbacks raise.
            com.example.nativeplayer.NativeVideoStats.resetForTests()
        }

        /** Closes the previous test's database (on a helper thread: a lost transaction must not block this one). */
        private fun closeDatabase() {
            val field = StreamShieldDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
            val db = synchronized(StreamShieldDatabase.Companion) {
                (field.get(null) as StreamShieldDatabase?).also { field.set(null, null) }
            } ?: return
            val closer = Thread({ runCatching { db.close() } }, "close previous test's database")
            closer.isDaemon = true
            closer.start()
            closer.join(5_000)
            if (closer.isAlive) System.err.println("FreshAppSingletons: the previous test's database did not close within 5 s")
        }

        private fun setStatic(owner: Class<*>, name: String, value: Any?) {
            owner.getDeclaredField(name).apply { isAccessible = true }.set(null, value)
        }
    }
}
