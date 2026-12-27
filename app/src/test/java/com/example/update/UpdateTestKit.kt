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
