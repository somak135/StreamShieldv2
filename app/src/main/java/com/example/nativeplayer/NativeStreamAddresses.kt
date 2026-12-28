package com.example.nativeplayer

import android.os.SystemClock
import android.util.Log
import com.example.download.NewPipeSupport
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The stream addresses of one native open, and their renewal (found 27 Dec 2026 with the test
 * builds' request log, NativeNetLog).
 *
 * About one extraction in four (19-32 % per round of 22 opens; NewPipe's visionOS client, which
 * sends no PO token; NewPipe's issue 13824) gives addresses YouTube serves only for the first
 * minute of the video: a range that ends before about 60 s of media is answered (206), anything
 * after it is refused with 403, from either user agent, as `&range=` or POST, at once and later.
 * It holds for the picture and the sound of that extraction alike. A fresh extraction of the same
 * video made seconds later was served in full (8 of 8); one made at once was limited again more
 * often (about 2 in 5).
 * Before this, the sound's first 1 MiB request (64 s of Opus) crossed that minute, Media3 tried
 * the refused address 4 times over 3 s, and the open fell back to the page after 6-7 s.
 *
 * So the open's addresses live here: the data sources ([ChunkedStreamDataSource]) read the
 * current address of their stream ([current]), and a refused one is renewed by one fresh
 * extraction for both streams at once ([renewAfterRefusal]; one at a time, the others wait for
 * it), matched by itag and size ([NativeAddressRule.keyOf]: the same file, so byte positions
 * still hold). [checkAhead] finds a limited extraction at the start, with one small request past
 * the first minute, and renews it while the first minute plays, so the player rarely waits.
 * At most [MAX_RENEWALS] renewals per open, [PLAYER_RENEWALS] of them while the player waits; after
 * that a refusal ends in the fallback to the page, at once ([NativeLoadErrorPolicy]).
 *
 * Thread-safe (Media3's loader threads and an IO thread).
 */
class NativeStreamAddresses(
    private val videoId: String,
    initial: List<String>,
    /** Blocking: a fresh extraction's progressive addresses (picture and sound). */
    private val extract: () -> List<String>,
    private val maxRenewals: Int = MAX_RENEWALS,
    private val runner: java.util.concurrent.Executor = RUNNER
) {
    private val lock = Any()
    /** The address each stream was opened with ([NativeAddressRule.keyOf]) -> its current address. */
    private val current = HashMap<String, String>()
    private var renewing: CountDownLatch? = null
    private var renewals = 0
    /** Renewals the player's own refusals started (it waits for each: [PLAYER_RENEWALS]). */
    private var playerRenewals = 0
    @Volatile private var closed = false

    /** Renewals done (Diagnostics and logcat). */
    @Volatile var renewed = 0
        private set

    init {
        for (url in initial) current[NativeAddressRule.keyOf(url)] = url
    }

    /** The address to read [url]'s stream from now (the opened one until renewed). */
    fun current(url: String): String = synchronized(lock) { current[NativeAddressRule.keyOf(url)] } ?: url

    /** The open ended: no more renewals (one under way finishes and is dropped). */
    fun close() {
        closed = true
    }

    /**
     * Blocking: YouTube refused [refused]; returns the stream's address to try instead, or null
     * when there is none (no renewals left, the fresh extraction failed or lacks the same file, or
     * the waiting thread was interrupted: Media3 cancels a load that way on a seek or a stop).
     * Renewed since [refused] was read: the newer address at once. The renewal runs on [runner],
     * not on the asking thread, so a cancelled load does not cut it short.
     */
    fun renewAfterRefusal(refused: String, forPlayer: Boolean = true): String? {
        val key = NativeAddressRule.keyOf(refused)
        val wait: CountDownLatch
        synchronized(lock) {
            val now = current[key]
            if (now != null && now != refused) return now
            val running = renewing
            if (running != null) {
                wait = running
            } else {
                if (closed || renewals >= maxRenewals || (forPlayer && playerRenewals >= PLAYER_RENEWALS)) return null
                if (forPlayer) playerRenewals++
                renewals++
                wait = CountDownLatch(1)
                renewing = wait
                runner.execute { renewNow(wait) }
            }
        }
        try {
            if (!wait.await(RENEW_WAIT_S, TimeUnit.SECONDS)) return null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        }
        return synchronized(lock) { current[key]?.takeIf { it != refused } }
    }

    private fun renewNow(done: CountDownLatch) {
        val t0 = SystemClock.elapsedRealtime()
        var matched = emptyMap<String, String>()
        try {
            val fresh = try {
                if (closed) emptyList() else extract()
            } catch (e: Exception) {
                Log.i(TAG, "Native video: $videoId renewing the addresses failed (${e.javaClass.simpleName})")
                emptyList()
            }
            synchronized(lock) {
                matched = NativeAddressRule.match(current.keys, fresh)
                if (matched.isNotEmpty() && !closed) {
                    current.putAll(matched)
                    renewed++
                }
            }
        } finally {
            synchronized(lock) { renewing = null }
            done.countDown()
        }
        Log.i(TAG, "Native video: $videoId addresses renewed in ${SystemClock.elapsedRealtime() - t0} ms" +
            if (matched.isEmpty()) " (no same stream)" else "")
    }

    /**
     * Blocking, off the main thread: asks for 1 KB of [soundUrl]'s stream past the first minute
     * ([NativeAddressRule.checkRange]); refused, the addresses are renewed and the renewed one is
     * checked the same way, while renewals are left. A renewal that is limited again waits
     * [gapMs] before the next (the first minute still plays meanwhile; fresh extractions made
     * seconds apart were limited less often than ones made at once). True when the current
     * addresses were served (or the video is too short to tell), false when they stay refused.
     */
    fun checkAhead(client: OkHttpClient, soundUrl: String, gapMs: Long = RENEW_GAP_MS): Boolean {
        var url = current(soundUrl)
        var tries = 0
        while (!closed) {
            val range = NativeAddressRule.checkRange(url) ?: return true
            val code = try {
                client.newCall(
                    Request.Builder().url(url)
                        .header("User-Agent", if (NewPipeSupport.isVisionOsUrl(url)) NewPipeSupport.visionOsUserAgent() else NewPipeSupport.USER_AGENT)
                        .header("Accept", "*/*")
                        .header("Range", range)
                        .build()
                ).execute().use { it.code }
            } catch (_: Exception) {
                return true   // no answer: nothing learned; the player's own requests tell
            }
            NativeNetLog.note("$videoId check ahead $range -> $code")
            if (!NativeAddressRule.refused(code)) return true
            Log.i(TAG, "Native video: $videoId addresses limited to the first minute (HTTP $code past it), renewing")
            if (tries++ > 0 && gapMs > 0) {
                try { Thread.sleep(gapMs) } catch (_: InterruptedException) { return false }
                // The player may have renewed meanwhile (its own refusal): check that one.
                val now = current(url)
                if (now != url) { url = now; continue }
            }
            url = renewAfterRefusal(url, forPlayer = false) ?: return false
        }
        return true
    }

    companion object {
        private const val TAG = "StreamShield"

        /**
         * Fresh extractions per open, at most. About one extraction in five to three was limited
         * (27 Dec 2026, more often right after another one of the same video), so 4 leave about
         * 1 open in 100 to 1 in 30 limited; that one falls back to the page at the minute.
         */
        const val MAX_RENEWALS = 4

        /**
         * Renewals a refusal of the player's own request may start (it waits for each, about 1.5 s;
         * found 27 Dec 2026: fresh extractions made at once after a limited one were often limited
         * too, once four in a row): after these the open falls back to the page at once rather than
         * keep the video waiting. The check ahead, while the first minute plays, has all of
         * [MAX_RENEWALS], with [RENEW_GAP_MS] between them.
         */
        const val PLAYER_RENEWALS = 2

        /** A request waits this long for the renewal (s; an extraction takes 1-2 s). */
        const val RENEW_WAIT_S = 15L

        /** The check ahead's pause between two renewals (ms). */
        const val RENEW_GAP_MS = 3_000L

        /** Renewals run here (blocking network calls; daemon threads, idle ones end after 60 s). */
        val RUNNER: java.util.concurrent.Executor =
            java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "native-renew").apply { isDaemon = true } }
    }
}

/** The pure parts of [NativeStreamAddresses] and the data source's request size (tested on the JVM). */
object NativeAddressRule {
    /** The trial YouTube serves of a limited address (s; measured 56 s served, 62 s refused). */
    const val TRIAL_S = 60

    /** The check asks for the byte at this time (s), or at the end of a shorter video. */
    const val CHECK_AT_S = 90

    /** One request covers at most this much of the stream's time (s), well inside the trial. */
    const val REQUEST_S = 30

    /** One request's size: at most 1 MiB, at least 256 KB. */
    const val MAX_REQUEST_BYTES = 1L shl 20
    const val MIN_REQUEST_BYTES = 256L * 1024L

    /** The same file of a stream in two extractions: its itag and size. */
    fun keyOf(url: String): String = "itag=${param(url, "itag")}&clen=${param(url, "clen")}"

    /** Answers that mean the address is refused (renew it). */
    fun refused(code: Int): Boolean = code == 403 || code == 410

    /** For each of [keys], the [fresh] address of the same file (itag and size); missing ones are left out. */
    fun match(keys: Collection<String>, fresh: List<String>): Map<String, String> {
        val byKey = fresh.associateBy { keyOf(it) }
        return keys.mapNotNull { k -> byKey[k]?.let { k to it } }.toMap()
    }

    /**
     * The byte range of one request for a stream of [clen] bytes and [durSec] seconds: about
     * [REQUEST_S] of its time, so the first requests stay inside a limited address's first minute
     * and the sound starts while it is renewed (a 1 MiB request is 64 s of Opus at 130 kbps).
     * Unknown size or length: 1 MiB.
     */
    fun requestBytes(clen: Long, durSec: Double): Long {
        if (clen <= 0 || durSec <= 0.0) return MAX_REQUEST_BYTES
        val perSecond = clen / durSec
        return (perSecond * REQUEST_S).toLong().coerceIn(MIN_REQUEST_BYTES, MAX_REQUEST_BYTES)
    }

    fun requestBytes(url: String): Long =
        requestBytes(param(url, "clen").toLongOrNull() ?: -1L, param(url, "dur").toDoubleOrNull() ?: -1.0)

    /**
     * The Range header of the check past the first minute: 1 KB at [CHECK_AT_S] (by the average
     * bitrate), or null when the stream is too short to have anything past the trial worth a check
     * (under [TRIAL_S] + 5 s) or its size or length is unknown.
     */
    fun checkRange(url: String): String? {
        val clen = param(url, "clen").toLongOrNull() ?: return null
        val dur = param(url, "dur").toDoubleOrNull() ?: return null
        if (clen < 4096 || dur < TRIAL_S + 5) return null
        val at = minOf(CHECK_AT_S.toDouble(), dur - 2.0)
        val start = (clen * (at / dur)).toLong().coerceIn(0L, clen - 1024L)
        return "bytes=$start-${start + 1023}"
    }

    private fun param(url: String, name: String): String =
        url.substringAfter('?', "").split('&').firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "").orEmpty()
}
