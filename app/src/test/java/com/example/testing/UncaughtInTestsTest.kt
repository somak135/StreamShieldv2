package com.example.testing

import androidx.test.core.app.ApplicationProvider
import com.example.diagnostics.CrashReports
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * An exception nobody caught, on a thread a test left running, must not end the test process
 * (FreshAppSingletons). The app's crash handler ends the process with exit value 10 when no
 * handler was before it, and the test JVM has none: a ViewModel's progress write that outlived
 * its test (the next test had closed the database) ended whole unit-test runs that way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UncaughtInTestsTest {

    @get:Rule val hangGuard = HangGuard()

    @Test
    fun `an uncaught exception on another thread leaves the run going`() {
        // The Application is made: its crash handler is in front, with the test's handler behind it.
        ApplicationProvider.getApplicationContext<android.app.Application>()
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue("the app's crash handler is installed", handler is CrashReports.Handler)
        assertSame(
            "a handler is behind the app's, so it never ends the process",
            TestUncaughtHandler, (handler as CrashReports.Handler).previous
        )

        val crash = IllegalStateException("Cannot perform this operation because the connection pool has been closed.")
        TestUncaughtHandler.lastSeen = null
        val worker = Thread({ throw crash }, "outlived its test")
        worker.start()
        worker.join(TimeUnit.SECONDS.toMillis(10))
        // Still here: the crash went through the app's handler to the test's.
        assertSame(crash, TestUncaughtHandler.lastSeen)
    }
}
