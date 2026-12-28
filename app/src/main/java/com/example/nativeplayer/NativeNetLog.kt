package com.example.nativeplayer

import android.util.Log
import com.example.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Test builds only (debug, or made with -PwebviewDebug=true): one logcat line per stream request
 * of the native player ("Native net: ..."), to find which request YouTube refuses. A line names
 * the stream by its itag and client, the media server's host (its first label), the range, the
 * answer and how long it took, plus how many requests and bytes that address has had in this
 * process. Never the whole address: its signature and token parameters are left out, and nothing
 * names the video's title.
 */
object NativeNetLog {
    private const val TAG = "StreamShield"

    val enabled: Boolean = BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG

    private class Seen(val tag: String, val first: Long) {
        val requests = AtomicInteger()
        @Volatile var bytes = 0L
    }

    private val seen = ConcurrentHashMap<String, Seen>()
    private val numbers = AtomicInteger()

    private fun seenFor(url: String): Seen = seen.getOrPut(url.substringBefore("&range=")) {
        if (seen.size > 64) seen.clear()
        Seen("s${numbers.incrementAndGet()}", System.currentTimeMillis())
    }

    /** One request and its answer ([code] -1: no answer, [error] its exception's name). */
    fun request(url: String, range: String, userAgent: String, code: Int, ms: Long, error: String? = null, headers: String = "") {
        if (!enabled) return
        val s = seenFor(url)
        val n = s.requests.incrementAndGet()
        val age = (System.currentTimeMillis() - s.first) / 1000
        val agent = if (userAgent.contains("visionOS", ignoreCase = true) || userAgent.contains("AppleTV", ignoreCase = true)) "client UA" else "desktop UA"
        Log.i(TAG, "Native net: ${s.tag} ${describe(url)} req#$n (${s.bytes / 1024} KB before, ${age}s after first) range=$range $agent -> " +
            (if (code >= 0) "$code" else "no answer ($error)") + " in ${ms}ms" + if (headers.isNotEmpty()) " [$headers]" else "")
    }

    fun bytes(url: String, n: Int) {
        if (!enabled) return
        seenFor(url).bytes += n
    }

    fun note(text: String) {
        if (enabled) Log.i(TAG, "Native net: $text")
    }

    /**
     * The safe part of a stream address: host's first label, itag, client (`c`), mime, size,
     * length, and which of the tokens it carries (by name only). Pure, tested.
     */
    fun describe(url: String): String {
        val host = url.substringAfter("://", "").substringBefore('/').substringBefore('.')
        val params = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        fun p(name: String) = params[name].orEmpty()
        val expire = p("expire").toLongOrNull()?.let { (it - System.currentTimeMillis() / 1000) / 60 }
        val flags = listOf("n", "pot", "sig", "lsig", "cpn", "ip", "sabr", "rqh", "range", "rn").filter { params.containsKey(it) }
        return "itag=${p("itag")} c=${p("c")} host=$host mime=${p("mime").replace("%2F", "/")} clen=${p("clen")} dur=${p("dur")}" +
            " expire=${expire ?: "?"}min has=${flags.joinToString(",")}"
    }

    /**
     * Every parameter's name (sorted), with the values of the few that carry no signature, token
     * or address: which experiments and which signed parameters an address has.
     */
    fun params(url: String): String {
        val params = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val shown = setOf("rqh", "fexp", "sparams", "lsparams", "vprv", "svpuc", "ctier", "pcm2", "txp", "source", "gir", "clen", "dur", "lmt")
        return params.keys.sorted().joinToString("&") { k -> if (k in shown) "$k=${params[k].orEmpty().replace("%2C", ",").take(200)}" else k }
    }

    /** The answer's headers worth reading on a refusal (no cookies). */
    fun headers(h: okhttp3.Headers): String =
        h.names().filter { !it.equals("set-cookie", true) && !it.equals("alt-svc", true) }
            .joinToString("; ") { "$it: ${h[it].orEmpty().take(80)}" }
}
