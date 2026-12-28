package com.example.testing

import com.example.data.LegacyPlaylistKinds
import com.example.data.PreferencesStore
import com.example.data.StreamShieldDatabase
import com.example.diagnostics.CrashReports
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
 *
 * It also gives the test process a handler for exceptions nobody caught ([TestUncaughtHandler]),
 * before the app's crash handler (`CrashReports`, installed by each Application) is put in front
 * of it. That handler hands a crash on to the handler before it, and with none (the test JVM has
 * none; Android always has one) it ends the process with exit value 10, which ended the whole
 * unit-test run ("Gradle Test Executor 1 finished with non-zero exit value 10"; December 2026,
 * a ViewModel's progress write on `Dispatchers.IO` that outlived its test and met the database
 * this class had closed for the next one). `UncaughtInTestsTest` checks it.
 */
class FreshAppSingletons : TestEnvironmentLifecyclePlugin {

    override fun onSetupApplicationState() = resetAll()

    companion object {
        fun resetAll() {
            keepTestProcessOnUncaught()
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
            com.example.nativeplayer.NativeVideoPlayer.shortsAnswerForTests = null
            com.example.nativeplayer.NativeVideoPlayer.prepareInputsForTests = null
            com.example.nativeplayer.NativeVideoPlayer.extractedOnce = false
            com.example.nativeplayer.NativeTestFallback.prepareHandler = null
            // YouTube's /shorts/ answers kept for the process (none asked in tests, but kept clean).
            com.example.nativeplayer.ShortsAddressCheck.shared.clearForTests()
            com.example.nativeplayer.NativeTestFallback.handler = null
            // Diagnostics' native counts ("N played, M fell back"), which the native tests' fallbacks raise.
            com.example.nativeplayer.NativeVideoStats.resetForTests()
            com.example.nativeplayer.NativeCaptionLimit.resetForTests()
        }

        /**
         * Puts [TestUncaughtHandler] behind the app's crash handler: as the process's handler when
         * there is none, and in place of an earlier test's app crash handler (whose crash could end
         * the test process). A handler a test set itself is left alone. Matched by class name:
         * Robolectric loads the app's classes once per SDK sandbox (tests run on 28, 30, 33 and
         * 35), so a handler left by a test in another sandbox is no `CrashReports.Handler` here;
         * `CrashReports.install` then nested it, and one with nothing behind it ended the run.
         */
        private fun keepTestProcessOnUncaught() {
            val current = Thread.getDefaultUncaughtExceptionHandler()
            val name = current?.javaClass?.name
            if (current == null || name == CrashReports.Handler::class.java.name || name == TestUncaughtHandler::class.java.name) {
                Thread.setDefaultUncaughtExceptionHandler(TestUncaughtHandler)
            }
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

/**
 * The test process's handler for exceptions no code caught (see [FreshAppSingletons]): prints
 * them as the JVM itself would and lets the run go on. Such an exception is usually work a test
 * started that outlived it (the next test's fresh singletons closed what it used); the test that
 * is running then is not failed for it.
 */
object TestUncaughtHandler : Thread.UncaughtExceptionHandler {
    /** The last exception passed here (for UncaughtInTestsTest). */
    @Volatile
    var lastSeen: Throwable? = null

    override fun uncaughtException(thread: Thread, error: Throwable) {
        lastSeen = error
        System.err.println("Uncaught exception in thread \"${thread.name}\" (work that outlived its test?); the test run goes on:")
        error.printStackTrace()
    }
}
