package com.example.nativeplayer

import android.os.SystemClock
import com.example.download.NewPipeSupport
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Test builds only ([NativeNetLog.enabled]): after YouTube refused a stream address with both
 * user agents, asks the same address again in other ways, off the player's threads, and logs
 * each answer ("Native net: probe ..."), so a test run shows what a refused address still
 * answers: the same request again (at once and 5 s later), the range as `&range=` in the address,
 * NewPipe's player's POST, the first kilobyte, no user agent; and after the fallback a fresh
 * extraction's address for the same itag. At most [MAX_PER_PROCESS] refused addresses are probed.
 */
object NativeProbe {
    private const val MAX_PER_PROCESS = 12
    private val probed = AtomicInteger()
    private val done = java.util.Collections.synchronizedSet(HashSet<String>())
    private val executor = Executors.newSingleThreadExecutor()

    fun after(client: OkHttpClient, url: String, position: Long, last: Long) {
        if (!NativeNetLog.enabled) return
        val key = url.substringBefore("&range=")
        if (!done.add(key) || probed.incrementAndGet() > MAX_PER_PROCESS) return
        val tag = NativeNetLog.describe(url).substringBefore(" host=")
        executor.execute {
            val client2 = client.newBuilder().build()
            val vision = NewPipeSupport.visionOsUserAgent()
            fun run(name: String, build: () -> Request) {
                val t0 = SystemClock.elapsedRealtime()
                val result = try {
                    client2.newCall(build()).execute().use { r -> "${r.code} ${r.header("Content-Length") ?: "?"}B" }
                } catch (e: Exception) {
                    "no answer (${e.javaClass.simpleName})"
                }
                NativeNetLog.note("probe [$tag] $name -> $result in ${SystemClock.elapsedRealtime() - t0}ms")
            }
            fun get(ua: String?, range: String?, u: String = url) = Request.Builder().url(u).apply {
                if (ua != null) header("User-Agent", ua)
                header("Accept", "*/*")
                if (range != null) header("Range", range)
            }.build()
            val r = "bytes=$position-$last"
            run("again, client UA") { get(vision, r) }
            run("again, desktop UA") { get(NewPipeSupport.USER_AGENT, r) }
            run("&range= in address, client UA") { get(vision, null, "$url&range=$position-$last") }
            run("POST x\\0 &range=&rn=1, client UA") {
                Request.Builder().url("$url&range=$position-$last&rn=1").header("User-Agent", vision)
                    .post(byteArrayOf(0x78, 0).toRequestBody(null)).build()
            }
            run("first KB, client UA") { get(vision, "bytes=0-1023") }
            // Which sizes it still serves (from the start, and further in).
            for (kb in listOf(64, 128, 256, 384, 512, 640, 768, 896, 1000, 1023)) {
                run("first $kb KB, client UA") { get(vision, "bytes=0-${kb * 1024L - 1}") }
            }
            for (kb in listOf(256, 512, 1024)) {
                run("$kb KB from 1 MiB, client UA") { get(vision, "bytes=1048576-${1048576L + kb * 1024L - 1}") }
                run("$kb KB from 2 MiB, client UA") { get(vision, "bytes=2097152-${2097152L + kb * 1024L - 1}") }
            }
            run("open-ended from 0, client UA") { get(vision, "bytes=0-") }
            run("no range, client UA") { get(vision, null) }
            run("no user agent header") { Request.Builder().url(url).header("Range", r).build() }
            Thread.sleep(5_000)
            run("again 5 s later, client UA") { get(vision, r) }
        }
    }

    /**
     * After a 403 fallback: the refused extraction's picture address far into the file (does the
     * refusal cover the picture too?), then a fresh extraction's addresses for the same itags,
     * from the start and far into the file.
     */
    fun freshExtraction(client: OkHttpClient, videoId: String, refusedVideoUrl: String, itags: List<String>) {
        if (!NativeNetLog.enabled) return
        executor.execute {
            fun probe(label: String, u: String) {
                val clen = u.substringAfter("clen=", "").substringBefore('&').toLongOrNull() ?: -1L
                val ranges = listOf("first MB" to "bytes=0-1048575") +
                    (if (clen > 4_000_000L) listOf("64 KB at half" to "bytes=${clen / 2}-${clen / 2 + 65535}") else emptyList())
                for ((name, range) in ranges) {
                    val t1 = SystemClock.elapsedRealtime()
                    val code = try {
                        client.newCall(
                            Request.Builder().url(u).header("User-Agent", NewPipeSupport.visionOsUserAgent()).header("Range", range).build()
                        ).execute().use { it.code }
                    } catch (e: Exception) { -1 }
                    NativeNetLog.note("probe $label ${NativeNetLog.describe(u).substringBefore(" host=")} $name -> $code in ${SystemClock.elapsedRealtime() - t1}ms")
                }
            }
            probe("refused extraction's picture", refusedVideoUrl)
            val t0 = SystemClock.elapsedRealtime()
            val info = try {
                NewPipeSupport.streamInfo(videoId)
            } catch (e: Exception) {
                NativeNetLog.note("probe fresh extraction failed (${e.javaClass.simpleName})")
                return@execute
            }
            val ms = SystemClock.elapsedRealtime() - t0
            val urls = NewPipeSupport.videoCandidates(info).map { it.url } + NewPipeSupport.audioCandidates(info).map { it.url }
            for (itag in itags) {
                val u = urls.firstOrNull { it.contains("itag=$itag&") || it.endsWith("itag=$itag") } ?: continue
                NativeNetLog.note("probe fresh extraction (${ms}ms) params ${NativeNetLog.params(u)}")
                probe("fresh extraction", u)
            }
        }
    }
}
