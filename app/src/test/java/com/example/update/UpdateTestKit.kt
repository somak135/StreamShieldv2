package com.example.update

import android.os.Looper
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.robolectric.Shadows.shadowOf
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/* Helpers shared by the update tests. */

/** Runs the main looper until [condition] holds or [timeoutMs] pass. */
internal fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(20)
    }
}

/** The "APK" the fake GitHub serves. */
internal val apkBytes = ByteArray(5000) { (it % 251).toByte() }

/** [apkBytes]' SHA-256, worked out here rather than by the code under test. */
private val apkSha256 = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }

/** A `version.json` for build [code] that describes [apkBytes]. */
internal fun versionJson(code: Int = 42, notes: String = "Build $code") =
    """{"versionCode":$code,"commit":"170f2ff","builtAt":"2026-12-23T03:21:22Z",""" +
        """"notes":"$notes","size":${apkBytes.size},"sha256":"$apkSha256"}"""

/** Answers by address; anything else is a 404. Records what was asked for. */
internal class FakeGitHub {
    val routes = ConcurrentHashMap<String, Pair<Int, ByteArray>>()
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** An address whose answer waits for this latch (a slow GitHub). */
    @Volatile var slow: Pair<String, CountDownLatch>? = null
    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val url = chain.request().url.toString()
        asked += url
        slow?.let { (address, latch) -> if (address == url) latch.await(5, TimeUnit.SECONDS) }
        val (code, body) = routes[url] ?: (404 to "Not Found".toByteArray())
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody()).build()
    }).build()
}

/**
 * Android's DownloadManager for the tests: [start] downloads through [client] (a [FakeGitHub]'s)
 * on a thread of its own, into [dir]. [hold] keeps new downloads running until counted down.
 */
internal class FakeDownloads(private val client: OkHttpClient, private val dir: java.io.File) : UpdateDownloads {
    class Entry(val url: String, val code: Int, val sdk: Int, val file: java.io.File) {
        @Volatile var download = UpdateDownload(UpdateDownload.State.WAITING)
    }

    val entries = ConcurrentHashMap<Long, Entry>()
    val removed: MutableList<Long> = Collections.synchronizedList(mutableListOf())
    val started: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile var hold: CountDownLatch? = null
    /** Thrown by [start] instead (Android's download manager off, no storage). */
    @Volatile var failStart: Exception? = null
    /** [query] throws (a binder failure: no answer, not "removed"). */
    @Volatile var failQuery = false
    /** What had been removed when each download started (the old one must go first). */
    val removedAtStart: MutableList<List<Long>> = Collections.synchronizedList(mutableListOf())
    private val next = java.util.concurrent.atomic.AtomicLong(100)

    override fun start(url: String, code: Int, sdk: Int): Long {
        failStart?.let { throw it }
        removedAtStart += removed.toList()
        val id = next.incrementAndGet()
        val entry = Entry(url, code, sdk, java.io.File(dir, "$id-${UpdateInstallRule.fileName(code)}"))
        entry.download = UpdateDownload(UpdateDownload.State.RUNNING, total = -1L)
        entries[id] = entry
        started += url
        Thread {
            hold?.await(10, TimeUnit.SECONDS)
            entry.download = try {
                client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) {
                        UpdateDownload(UpdateDownload.State.FAILED, reason = r.code)
                    } else {
                        val bytes = r.body!!.bytes()
                        entry.file.writeBytes(bytes)
                        UpdateDownload(UpdateDownload.State.DONE, bytes.size.toLong(), bytes.size.toLong(), fileName = UpdateInstallRule.fileName(code))
                    }
                }
            } catch (_: java.io.IOException) {
                UpdateDownload(UpdateDownload.State.FAILED, reason = android.app.DownloadManager.ERROR_HTTP_DATA_ERROR)
            }
        }.start()
        return id
    }

    override fun query(id: Long): UpdateDownload? {
        if (failQuery) throw IllegalStateException("binder failure")
        return entries[id]?.download
    }

    override fun open(id: Long): java.io.InputStream? =
        entries[id]?.takeIf { it.download.state == UpdateDownload.State.DONE }?.file?.inputStream()

    override fun remove(id: Long) {
        removed += id
        entries.remove(id)?.file?.delete()
    }

    override fun contentUri(id: Long): android.net.Uri? = entries[id]?.let { android.net.Uri.fromFile(it.file) }

    /** Download [id]'s file deleted behind the download manager's back: it still says finished. */
    fun deleteFileOnly(id: Long) {
        entries[id]?.file?.delete()
    }

    /** The person removed download [id] (its notification's Cancel, or Files). */
    fun deleteByPerson(id: Long) {
        entries.remove(id)?.file?.delete()
    }

    fun only(): Pair<Long, Entry> = entries.entries.single().let { it.key to it.value }
}
