package com.example.diagnostics

import android.net.TrafficStats
import android.os.Process
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Data received this session, for Settings -> Diagnostics ("Data this session: app downloads
 * X MB, pages and the rest Y MB"; the owner's "music data saver", 27 Dec 2026).
 *
 * - App downloads: every response body NewPipe's HTTP client received ([interceptor] on
 *   `NewPipeSupport.http`): its stream lookups and every file the app fetches itself (manual and
 *   smart downloads, the songs "Keep next songs ready" saves, download thumbnails), counted as the
 *   bytes are read, so a stopped or failed download counts what it fetched. Response headers are
 *   not counted here (they fall into "pages and the rest"; a few hundred bytes per request).
 * - The line is read once each time Diagnostics shows, off the main thread (TrafficStats asks
 *   Android's network stats service); it does not tick while the page stays open.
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

    /**
     * Counts response bodies as they are read, as a network interceptor: the bytes as they came
     * over the network (before OkHttp unzips them), and also those of a body that ended with a
     * read error (an EventListener's responseBodyEnd sees only bodies read to their end, so a
     * failed 512 KB block fell into "pages and the rest").
     */
    val interceptor: Interceptor = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val body = response.body ?: return@Interceptor response
        response.newBuilder().body(CountingBody(body)).build()
    }

    private class CountingBody(private val body: ResponseBody) : ResponseBody() {
        private val counted: BufferedSource by lazy {
            object : ForwardingSource(body.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n > 0) appBytes.addAndGet(n)
                    return n
                }
            }.buffer()
        }

        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength(): Long = body.contentLength()
        override fun source(): BufferedSource = counted
        override fun close() = body.close()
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

    /** Reads the app's received bytes from Android (tests put their own to see where it is read). */
    @Volatile internal var uidRxReader: () -> Long = ::readUidRx

    private fun uidRx(): Long = uidRxReader()

    private fun readUidRx(): Long = try {
        TrafficStats.getUidRxBytes(Process.myUid()).let { if (it == TrafficStats.UNSUPPORTED.toLong()) -1L else it }
    } catch (_: Exception) {
        -1L
    }
}
