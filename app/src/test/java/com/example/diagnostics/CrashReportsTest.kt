package com.example.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import java.io.File

/** Local crash reports: written on a crash, kept to 3, cleaned of private things, shown once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CrashReportsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val original = Thread.getDefaultUncaughtExceptionHandler()

    @Before
    fun clean() {
        CrashReports.dir(context).deleteRecursively()
        context.getSharedPreferences("crash_reports", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun restore() {
        Thread.setDefaultUncaughtExceptionHandler(original)
        AppReport.settingsSource = null
        CrashReports.postBoxSource = null
    }

    @Test
    fun `a crash writes a report and is passed on to the handler before`() {
        val passedOn = mutableListOf<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> passedOn += e }
        val before = Thread.getDefaultUncaughtExceptionHandler()
        CrashReports.install(context)
        // A second start does not wrap the handler in itself.
        CrashReports.install(context)
        val handler = Thread.getDefaultUncaughtExceptionHandler() as CrashReports.Handler
        assertSame(before, handler.previous)

        AppReport.settingsSource = { "ad blocking on · sync on" }
        CrashReports.postBoxSource = { "https://sync.my-domain.example" }
        val crash = IllegalStateException(
            "Player gone", RuntimeException("Unable to resolve host \"sync.my-domain.example\": No address")
        )
        handler.uncaughtException(Thread.currentThread(), crash)
        assertEquals(listOf<Throwable>(crash), passedOn)

        val report = CrashReports.saved(context).single()
        assertTrue(report.text, report.text.startsWith("StreamShield stopped unexpectedly\nWhat: RuntimeException at "))
        listOf(
            "Thread: ${Thread.currentThread().name}",
            "StreamShield ",
            "Settings: ad blocking on · sync on",
            "java.lang.IllegalStateException: Player gone",
            "Caused by: java.lang.RuntimeException: Unable to resolve host \"<post box>\"",
            "\tat com.example.diagnostics.CrashReportsTest"
        ).forEach { assertTrue("missing: $it", report.text.contains(it)) }
        assertFalse(report.text.contains("my-domain"))
        assertTrue(report.summary.startsWith("RuntimeException at CrashReportsTest.kt:"))
    }

    @Test
    fun `only the newest three reports are kept, newest first`() {
        (1L..5L).forEach { CrashReports.write(context, "main", RuntimeException("crash $it"), it * 1000) }
        val saved = CrashReports.saved(context)
        assertEquals(listOf(5000L, 4000L, 3000L), saved.map { it.at })
        assertEquals(3, CrashReports.dir(context).listFiles()!!.size)
    }

    @Test
    fun `messages are cut and keep no links, post boxes, e-mail addresses or keys`() {
        val text = CrashReports.redact(
            "GET https://ss-1a2b3c4d.workers.dev/v1/space/abc?x=1 failed for me@example.com with key " +
                "AIzaSyA1b2C3d4E5f6G7h8I9j0KlMnOpQrStUv; video https://www.youtube.com/watch?v=dQw4w9WgXcQ; " +
                "in androidx.compose.foundation.lazy.layout.LazyLayoutMeasureScopeImpl; " +
                "Failed to connect to ss-9z8y.workers.dev/104.21.3.4:443"
        )
        assertFalse(text, text.contains("workers.dev") || text.contains("abc?x") || text.contains("me@example.com"))
        assertFalse(text, text.contains("AIzaSy") || text.contains("dQw4w9WgXcQ"))
        listOf("<link>", "<e-mail>", "<long value>", "https://www.youtube.com/…", "<post box>",
            "androidx.compose.foundation.lazy.layout.LazyLayoutMeasureScopeImpl").forEach {
            assertTrue("missing: $it in $text", text.contains(it))
        }

        val long = RuntimeException("x".repeat(1000))
        val report = CrashReports.reportText("HEADER", "main", long, 0L)
        assertTrue(report.contains("x".repeat(CrashReports.MAX_MESSAGE) + "…\n"))
        assertFalse(report.contains("x".repeat(CrashReports.MAX_MESSAGE + 1)))
    }

    @Test
    fun `a deep stack is cut, and so is a long chain of causes`() {
        fun recurse(n: Int): Nothing = if (n == 0) throw IllegalArgumentException("deep") else recurse(n - 1)
        val deep = runCatching { recurse(80) }.exceptionOrNull()!!
        var chained: Throwable = deep
        repeat(10) { chained = RuntimeException("level $it", chained) }
        val one = CrashReports.reportText("HEADER", "main", deep, 0L)
        assertEquals(CrashReports.MAX_FRAMES, one.lines().count { it.startsWith("\tat ") })
        assertTrue(one.contains(" more\n"))
        val report = CrashReports.reportText("HEADER", "main", chained, 0L)
        assertEquals(CrashReports.MAX_CAUSES, report.lines().count { it.startsWith("Caused by: ") })
        assertTrue(report.length <= CrashReports.MAX_REPORT_CHARS + 20)
        // The summary names the deepest cause and where in the app it was thrown.
        assertTrue(CrashReports.summary(chained), CrashReports.summary(chained).startsWith("IllegalArgumentException at CrashReportsTest.kt:"))
    }

    private fun exit(at: Long, reason: Int, importance: Int = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND, trace: String? = null): ApplicationExitInfo =
        ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
            .setProcessName(context.packageName)
            .setTimestamp(at)
            .setReason(reason)
            .setImportance(importance)
            .setDescription("Input dispatching timed out (https://private.example/x)")
            .apply { if (trace != null) setTraceInputStream(trace.byteInputStream()) }
            .build()

    @Test
    fun `freezes recorded by Android become reports from the next start, older ones are not news`() {
        val am = shadowOf(context.getSystemService(ActivityManager::class.java))
        am.addApplicationExitInfo(exit(1_000L, ApplicationExitInfo.REASON_ANR))
        // The first start only notes where Android's records end.
        val first = CrashReports.load(context)
        assertNull(first.notice)
        assertTrue(first.reports.isEmpty())
        assertEquals(1, first.exits.size)

        val trace = "----- pid 123 -----\nCmd line: x\n\n\"main\" prio=5 tid=1 Blocked\n  at com.example.MainActivity.onCreate(MainActivity.kt:12)\n\n\"other\" prio=5\n  at elsewhere\n"
        am.addApplicationExitInfo(exit(5_000L, ApplicationExitInfo.REASON_ANR, trace = trace))
        am.addApplicationExitInfo(exit(4_000L, ApplicationExitInfo.REASON_LOW_MEMORY, ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED))
        am.addApplicationExitInfo(exit(3_000L, ApplicationExitInfo.REASON_USER_REQUESTED))
        val second = CrashReports.load(context)
        val notice = assertNotNullAndGet(second.notice)
        assertEquals(5_000L, notice.at)
        assertEquals("not responding (ANR), on screen", notice.summary)
        assertTrue(notice.text.contains("Main thread when Android stopped it:\n\"main\" prio=5 tid=1 Blocked\n  at com.example.MainActivity.onCreate(MainActivity.kt:12)"))
        assertFalse(notice.text.contains("\"other\""))
        assertFalse(notice.text.contains("private.example"))
        // The ordinary exit (closed by the user) is not listed; the memory kill is.
        assertEquals(
            listOf(ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_ANR),
            second.exits.map { it.reason }
        )
        assertTrue(CrashReports.exitLine(second.exits[1]).endsWith(" · closed by Android for memory, in the background"))

        // Reported once: the next start writes nothing new; Dismiss hides the card.
        assertEquals(1, CrashReports.load(context).reports.size)
        CrashReports.dismiss(context, notice.at)
        assertNull(CrashReports.load(context).notice)
        // A later crash brings the card back.
        CrashReports.write(context, "main", RuntimeException("again"), 9_000L)
        assertEquals(9_000L, CrashReports.load(context).notice?.at)
    }

    private fun <T : Any> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }

    @Test
    fun `an ANR trace gives its main thread only`() {
        val trace = (listOf("header", "", "\"main\" prio=5 tid=1 Native") + (1..100).map { "  at frame$it" } + listOf("", "\"x\"")).joinToString("\n")
        val main = CrashReports.anrMainThread(trace, maxLines = 10)!!
        assertEquals(10, main.lines().size)
        assertTrue(main.startsWith("\"main\""))
        assertNull(CrashReports.anrMainThread("no threads here"))
    }

    @Test
    fun `reports live out of Android's backups`() {
        CrashReports.write(context, "main", RuntimeException("x"), 1L)
        val file = CrashReports.dir(context).listFiles()!!.single()
        assertTrue(file.absolutePath.startsWith(context.noBackupFilesDir.absolutePath + File.separator))
    }
}
