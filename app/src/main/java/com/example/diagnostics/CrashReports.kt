package com.example.diagnostics

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/** A saved crash report: when, one line saying what happened, and the whole text (to copy). */
data class CrashReport(val at: Long, val summary: String, val text: String)

/** One of Android's records of how the app's process ended (Android 11+), the notable kinds only. */
data class AppExit(val at: Long, val reason: Int, val importance: Int, val description: String)

/** What the You tab's card and Diagnostics show about crashes. */
data class CrashState(
    /** The card: the newest report, unless it was dismissed. */
    val notice: CrashReport? = null,
    /** The reports kept on this phone, newest first (at most [CrashReports.KEEP]). */
    val reports: List<CrashReport> = emptyList(),
    /** Android's recent records of crashes, freezes and memory kills, newest first. */
    val exits: List<AppExit> = emptyList()
)

/**
 * Local crash reports, never sent anywhere (owner's choice: people copy one into a GitHub issue
 * themselves, the "Report on GitHub" link carries nothing).
 *
 * - An uncaught exception (any thread) writes a short report to `noBackupFilesDir/crash/`
 *   (out of Android's backups): [AppReport.header] and the stack trace, messages cut and links,
 *   post box addresses, e-mail addresses and long keys taken out. The last [KEEP] are kept. The
 *   handler is the first thing the app sets up and passes the crash on to the one before it
 *   (Android's, which shows its dialog and ends the process).
 * - Freezes (ANR) and native crashes never reach that handler: at the next start, Android 11+'s
 *   own records of how the process ended (`getHistoricalProcessExitReasons`) are read once, and
 *   a report is written for each new one (an ANR's report has the main thread's stack). The
 *   records of the last few crashes, freezes and memory kills are summarised in Diagnostics.
 * - The You tab shows "StreamShield stopped unexpectedly last time" for the newest report until
 *   it is dismissed.
 */
object CrashReports {
    const val DIR = "crash"
    const val KEEP = 3
    const val MAX_MESSAGE = 300
    const val MAX_FRAMES = 40
    const val MAX_CAUSES = 5
    const val MAX_REPORT_CHARS = 16_000
    /** Diagnostics lists this many of Android's exit records. */
    const val EXITS_SHOWN = 5

    private const val PREFS = "crash_reports"
    private const val KEY_DISMISSED = "dismissed_at"
    private const val KEY_EXITS_SEEN = "exits_seen_at"
    private const val TITLE = "StreamShield stopped unexpectedly"
    private val FILE_NAME = Regex("^crash-(\\d+)\\.txt$")

    /**
     * The post box in use, to take out of reports. A copy of the address, kept up to date by the
     * ViewModel: a plain string, so it holds nothing of the ViewModel once that is gone, and a
     * crash later in the process (a worker, the playback service) still leaves the address out.
     * Any `*.workers.dev` address is taken out anyway.
     */
    @Volatile
    var postBox: String? = null

    /**
     * Sets the handler up (idempotent: a second call replaces the first, it does not stack).
     * Called from `Application.attachBaseContext`, before Android starts the content providers
     * (WorkManager's start-up among them), when `applicationContext` is still null: then the
     * context itself is kept (it is the Application).
     */
    fun install(context: Context) {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        val previous = (current as? Handler)?.previous ?: current
        Thread.setDefaultUncaughtExceptionHandler(Handler(context.applicationContext ?: context, previous))
    }

    /** Writes the report, then hands the crash on: the process still ends as it would have. */
    internal class Handler(
        private val context: Context,
        val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        private val handling = AtomicBoolean(false)

        override fun uncaughtException(thread: Thread, error: Throwable) {
            // Once: a second thread failing meanwhile (or the report itself) writes nothing more.
            if (handling.compareAndSet(false, true)) {
                try {
                    write(context, thread.name, error, System.currentTimeMillis())
                } catch (_: Throwable) {
                    // A report is not worth a second crash.
                }
            }
            val next = previous
            if (next != null) {
                next.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
        }
    }

    fun dir(context: Context): File = File(context.noBackupFilesDir, DIR)

    /** Writes a report for [error] and keeps the newest [KEEP]; returns the file. */
    fun write(context: Context, threadName: String, error: Throwable, now: Long): File {
        val text = reportText(header(context), threadName, error, now, postBox)
        return save(context, now, text)
    }

    private fun save(context: Context, at: Long, text: String): File {
        val dir = dir(context).apply { mkdirs() }
        val file = File(dir, "crash-$at.txt")
        file.writeText(text)
        prune(dir)
        return file
    }

    /** Keeps the newest [KEEP] reports. */
    internal fun prune(dir: File) {
        reportFiles(dir).drop(KEEP).forEach { it.second.delete() }
    }

    /** Report files with their times, newest first. */
    private fun reportFiles(dir: File): List<Pair<Long, File>> =
        dir.listFiles().orEmpty()
            .mapNotNull { f -> FILE_NAME.find(f.name)?.groupValues?.get(1)?.toLongOrNull()?.let { it to f } }
            .sortedByDescending { it.first }

    private fun header(context: Context): String = try {
        AppReport.header(AppReport.info(context), AppReport.settingsSnapshot, AppReport.updatesSnapshot)
    } catch (_: Throwable) {
        "StreamShield ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), commit ${BuildConfig.GIT_COMMIT}"
    }

    /**
     * A report's text: what and when, the [header], then the stack trace of [error] and its
     * causes (at most [MAX_FRAMES] lines each, [MAX_CAUSES] causes, messages cut to
     * [MAX_MESSAGE] and [redact]ed); at most [MAX_REPORT_CHARS] in all.
     */
    fun reportText(header: String, threadName: String, error: Throwable, now: Long, postBox: String? = null): String {
        val text = buildString {
            append(TITLE).append('\n')
            append("What: ").append(summary(error)).append('\n')
            append("When: ").append(stamp(now)).append('\n')
            // Redacted too: OkHttp names its threads after the request ("OkHttp https://<host>/...").
            append("Thread: ").append(redact(threadName.take(200), postBox).take(60)).append('\n')
            append('\n').append(header).append('\n').append('\n')
            var current: Throwable? = error
            var depth = 0
            val seen = HashSet<Throwable>()
            while (current != null && depth <= MAX_CAUSES && seen.add(current)) {
                if (depth > 0) append("Caused by: ")
                append(current.javaClass.name)
                val message = current.message
                if (!message.isNullOrBlank()) append(": ").append(redact(cut(message), postBox))
                append('\n')
                val frames = current.stackTrace
                frames.take(MAX_FRAMES).forEach { append("\tat ").append(it).append('\n') }
                if (frames.size > MAX_FRAMES) append("\t... ").append(frames.size - MAX_FRAMES).append(" more\n")
                current = current.cause
                depth++
            }
        }
        return if (text.length <= MAX_REPORT_CHARS) text else text.take(MAX_REPORT_CHARS) + "\n... (cut)\n"
    }

    /**
     * One line: the deepest cause's class and where in the app it was thrown
     * ("IllegalStateException at MainActivity.kt:123").
     */
    fun summary(error: Throwable): String {
        var root = error
        var depth = 0
        // Deeper than the report's causes: the root is what failed first.
        while (depth < 20) {
            val next = root.cause ?: break
            if (next === root) break
            root = next
            depth++
        }
        fun ours(t: Throwable) = t.stackTrace.firstOrNull { it.className.startsWith("com.example.") }
        val frame = ours(root) ?: ours(error) ?: root.stackTrace.firstOrNull()
        val where = frame?.let { f -> if (f.fileName != null && f.lineNumber >= 0) "${f.fileName}:${f.lineNumber}" else f.className.substringAfterLast('.') }
        return root.javaClass.simpleName.ifEmpty { root.javaClass.name } + (if (where != null) " at $where" else "")
    }

    private fun cut(message: String): String =
        if (message.length <= MAX_MESSAGE) message else message.take(MAX_MESSAGE) + "…"

    /** Hosts whose names say nothing about the person (the address after them is still dropped). */
    private val PLAIN_HOSTS = listOf(
        "youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "google.com", "googleapis.com",
        "gstatic.com", "github.com", "githubusercontent.com", "sponsor.ajay.app", "cloudflare.com"
    )
    private val URL = Regex("\\b[a-zA-Z][a-zA-Z0-9+.-]*://([^/\\s\"'<>?#:]+)[^\\s\"'<>]*")
    private val WORKERS_DEV = Regex("\\b[A-Za-z0-9.-]+\\.workers\\.dev\\b")
    private val QUOTED_HOST = Regex("(resolve host|connect to|host) \"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")
    /** Key- and token-like runs: 32+ letters, digits, - and _, with both letters and digits. */
    private val LONG_VALUE = Regex("(?<![A-Za-z0-9_-])(?=[A-Za-z_-]*[0-9])(?=[0-9_-]*[A-Za-z])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9_-])")
    /**
     * UUID-shaped values, a common form for ids and tokens (this installation's id,
     * [com.example.data.InstallId], is one), also one made only of digits or only of letters,
     * which [LONG_VALUE] would leave.
     */
    private val UUID_VALUE = Regex("(?<![A-Za-z0-9_-])[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}(?![A-Za-z0-9_-])")
    /**
     * A file on the phone's storage or in an app's data: its name can be a song's or video's
     * title ("/storage/emulated/0/Music/<title>.m4a: open failed: ENOENT"). Titles contain
     * spaces, brackets and commas, but never ':' or quotes (OfflineStorage replaces them), so a
     * path runs to ": ", a quote or the line's end; taking a little too much is the safe side.
     */
    private val FILE_PATH = Regex(
        "(?<![A-Za-z0-9_.-])/(?:storage|sdcard|mnt|data/(?:user(?:_de)?|data|media))/(?:(?!: )[^\"'<>\\r\\n])*"
    )
    /** The kind of file ("…/<title>.m4a (Permission denied)" → ".m4a"). */
    private val EXTENSION = Regex("\\.[A-Za-z0-9]{1,5}(?=\\s|$)")

    private fun plainHost(host: String): Boolean {
        val h = host.lowercase()
        return PLAIN_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    /**
     * Takes out of an exception's message what could say who the person is or open their
     * things: files on the phone (only the kind of file is kept: "<file>.m4a"), links (only a
     * known host's name is kept, never the rest), the post box ([postBox] and any workers.dev
     * address), e-mail addresses and key-like values.
     */
    fun redact(text: String, postBox: String? = null): String {
        var out = FILE_PATH.replace(text) { m ->
            val name = m.value.trimEnd().substringAfterLast('/')
            "<file>" + (EXTENSION.findAll(name).lastOrNull()?.value ?: "")
        }
        // Then links: a post box's whole address (its path too) goes with its link.
        out = URL.replace(out) { m ->
            val host = m.groupValues[1]
            if (plainHost(host)) "https://$host/…" else "<link>"
        }
        val box = postBox?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
            URL.find(url)?.groupValues?.get(1) ?: url.substringBefore('/')
        }?.takeIf { it.length >= 4 }
        if (box != null) out = out.replace(box, "<post box>", ignoreCase = true)
        out = WORKERS_DEV.replace(out, "<post box>")
        out = QUOTED_HOST.replace(out) { m ->
            val host = m.groupValues[2]
            if (plainHost(host) || host.startsWith("<")) m.value else "${m.groupValues[1]} \"<host>\""
        }
        out = EMAIL.replace(out, "<e-mail>")
        out = UUID_VALUE.replace(out, "<long value>")
        out = LONG_VALUE.replace(out, "<long value>")
        return out
    }

    private fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))

    /** "Dec 24, 10:02" for Diagnostics' lines. */
    fun shortTime(at: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(at))

    /** The reports kept on this phone, newest first. */
    fun saved(context: Context): List<CrashReport> = reportFiles(dir(context)).mapNotNull { (at, file) ->
        val text = try {
            file.readText().take(MAX_REPORT_CHARS + 32)
        } catch (_: Exception) {
            return@mapNotNull null
        }
        val summary = text.lineSequence().firstOrNull { it.startsWith("What: ") }?.removePrefix("What: ")?.trim()
        CrashReport(at, summary?.ifEmpty { null } ?: "unknown", text)
    }

    /**
     * At start, off the main thread: notes freezes and native crashes Android recorded since the
     * last start (a report each), and returns what the card and Diagnostics show. The first time
     * it only notes where Android's records end, so old ones are not reported as new.
     */
    fun load(context: Context): CrashState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val exits = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AndroidExits.read(context, prefs) else emptyList()
        val reports = saved(context)
        val dismissed = prefs.getLong(KEY_DISMISSED, 0L)
        return CrashState(notice = reports.firstOrNull()?.takeIf { it.at > dismissed }, reports = reports, exits = exits)
    }

    /** "Dismiss" on the card: it comes back only for a newer report. */
    fun dismiss(context: Context, at: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (at > prefs.getLong(KEY_DISMISSED, 0L)) prefs.edit().putLong(KEY_DISMISSED, at).apply()
    }

    /**
     * Android 11+'s records of how the process ended. Apart from the rest, so the crash handler's
     * class never refers to ApplicationExitInfo on older Androids.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private object AndroidExits {
        /** The notable records for Diagnostics; writes a report for each new freeze or native crash. */
        fun read(context: Context, prefs: SharedPreferences): List<AppExit> {
            val records = try {
                context.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(context.packageName, 0, 16).orEmpty()
            } catch (_: Exception) {
                emptyList()
            }
            val known = prefs.contains(KEY_EXITS_SEEN)
            val seen = prefs.getLong(KEY_EXITS_SEEN, 0L)
            if (known) {
                records
                    .filter { it.timestamp > seen && (it.reason == ApplicationExitInfo.REASON_ANR || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) }
                    .sortedByDescending { it.timestamp }
                    .take(KEEP)
                    .forEach { info ->
                        try {
                            save(context, info.timestamp, reportText(context, info))
                        } catch (_: Exception) {
                            // Left to Diagnostics' list.
                        }
                    }
            }
            val newest = records.maxOfOrNull { it.timestamp } ?: 0L
            if (!known || newest > seen) prefs.edit().putLong(KEY_EXITS_SEEN, maxOf(newest, seen)).apply()
            return records
                .filter { exitLabel(it.reason) != null }
                .sortedByDescending { it.timestamp }
                .take(EXITS_SHOWN)
                .map { AppExit(it.timestamp, it.reason, it.importance, it.description.orEmpty()) }
        }

        /** A freeze's report carries the main thread's stack from Android's trace. */
        private fun reportText(context: Context, info: ApplicationExitInfo): String {
            val exit = AppExit(info.timestamp, info.reason, info.importance, info.description.orEmpty())
            val main = if (info.reason == ApplicationExitInfo.REASON_ANR) {
                try {
                    info.traceInputStream?.use { stream ->
                        // A trace of every thread can be large; the main thread comes early.
                        val bytes = ByteArray(256 * 1024)
                        var read = 0
                        while (read < bytes.size) {
                            val n = stream.read(bytes, read, bytes.size - read)
                            if (n < 0) break
                            read += n
                        }
                        anrMainThread(String(bytes, 0, read, Charsets.UTF_8))
                    }
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            return exitReportText(header(context), exit, main, postBox)
        }
    }

    /** The text of a report for an exit record (pure, for tests). */
    fun exitReportText(header: String, exit: AppExit, mainThread: String?, postBox: String? = null): String {
        val text = buildString {
            append(TITLE).append('\n')
            append("What: ").append(exitLabel(exit.reason) ?: "stopped").append(", ").append(where(exit.importance)).append('\n')
            append("When: ").append(stamp(exit.at)).append('\n')
            if (exit.description.isNotBlank()) append("Android's note: ").append(redact(cut(exit.description), postBox)).append('\n')
            append('\n').append(header).append('\n')
            if (!mainThread.isNullOrBlank()) {
                append('\n').append("Main thread when Android stopped it:\n").append(mainThread).append('\n')
            }
        }
        return if (text.length <= MAX_REPORT_CHARS) text else text.take(MAX_REPORT_CHARS) + "\n... (cut)\n"
    }

    /** The `"main"` thread's part of an ANR trace (at most [maxLines] lines), or null. */
    fun anrMainThread(trace: String, maxLines: Int = 60): String? {
        val lines = trace.lines()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (start < 0) return null
        return lines.drop(start).takeWhile { it.isNotBlank() }.take(maxLines).joinToString("\n")
    }

    /** The kinds of exit Diagnostics lists, in words; null for ordinary ones (closed, updated). */
    @SuppressLint("InlinedApi")
    fun exitLabel(reason: Int): String? = when (reason) {
        // Constants from Android 11's ApplicationExitInfo, copied in at build time: only records
        // from Android 11+ carry them.
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "closed by Android for memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "closed for using too much CPU or battery"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        else -> null
    }

    private fun where(importance: Int): String =
        if (importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "on screen" else "in the background"

    /** "Dec 24, 10:02 · not responding (ANR), on screen" (Diagnostics). */
    fun exitLine(exit: AppExit): String =
        "${shortTime(exit.at)} · ${exitLabel(exit.reason) ?: "stopped"}, ${where(exit.importance)}"
}
