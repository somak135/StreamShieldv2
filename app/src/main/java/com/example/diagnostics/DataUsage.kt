package com.example.diagnostics

import android.net.TrafficStats
import android.os.Process
import okhttp3.Call
import okhttp3.EventListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Data received this session, for Settings -> Diagnostics ("Data this session: app downloads
 * X MB, pages and the rest Y MB"; the owner's "music data saver", 27 Dec 2026).
 *
 * - App downloads: every response body NewPipe's HTTP client received ([listener] on
 *   `NewPipeSupport.http`): its stream lookups and every file the app fetches itself (manual and
 *   smart downloads, the songs "Keep next songs ready" saves, download thumbnails), counted as the
 *   bytes are read, so a stopped download counts what it fetched.
 * - Pages and the rest: everything else the app's process received since it started
 *   (TrafficStats for the app's uid, less the app downloads): mostly the YouTube and YouTube Music
 *   pages (WebView fetches in the app's process), plus the app's smaller requests (lists, feeds,
 *   pictures, lyrics, sync).
 *
 * Counted from the process start ([start]); nothing is stored.
 */
object DataUsage {
    private val appBytes = AtomicLong(0L)
    @Volatile private var startRx = -1L

    /** At process start (Application.onCreate): the app's received bytes so far. */
    fun start() {
        if (startRx < 0) startRx = uidRx()
    }

    /** Counts response bodies as they are read. */
    val listener: EventListener = object : EventListener() {
        override fun responseBodyEnd(call: Call, byteCount: Long) {
            if (byteCount > 0) appBytes.addAndGet(byteCount)
        }
    }

    /** Bytes the app's own downloads received this session. */
    fun appDownloadBytes(): Long = appBytes.get()

    /** All bytes the app's process received since [start], or -1 when Android does not say. */
    fun totalBytes(): Long {
        val now = uidRx()
        if (now < 0 || startRx < 0) return -1L
        return (now - startRx).coerceAtLeast(0L)
    }

    /** The Diagnostics line. */
    fun line(): String = line(appDownloadBytes(), totalBytes())

    internal fun line(app: Long, total: Long): String {
        val pages = if (total < 0) "?" else mb((total - app).coerceAtLeast(0L))
        return "app downloads ${mb(app)}, pages and the rest $pages"
    }

    internal fun mb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb < 10) String.format(Locale.US, "%.1f MB", mb) else String.format(Locale.US, "%.0f MB", mb)
    }

    private fun uidRx(): Long = try {
        TrafficStats.getUidRxBytes(Process.myUid()).let { if (it == TrafficStats.UNSUPPORTED.toLong()) -1L else it }
    } catch (_: Exception) {
        -1L
    }
}
