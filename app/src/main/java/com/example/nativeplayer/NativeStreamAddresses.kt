package com.example.nativeplayer

import android.os.SystemClock
import android.util.Log
import com.example.download.NewPipeSupport
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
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
 * extraction for both streams at once ([renew]; one at a time, the others wait for it), matched
 * by itag and size ([NativeAddressRule.keyOf]: the same file, so byte positions still hold).
 * [checkAhead] finds a limited extraction at the start, with one small request past the first
 * minute, and renews it while the first minute plays, so the player rarely waits.
 *
 * The budget: at most [MAX_RENEWALS] renewals, [PLAYER_RENEWALS] of them while the player waits;
 * after that a refusal ends in the fallback to the page, at once ([NativeLoadErrorPolicy]). It is
 * for the first minute's limit, so it starts again once an address has been served past that
 * minute ([served]): a refusal later in the video (a move to another network, whose address the
 * stream address is bound to; an address past its expiry after a long pause) gets renewals of its
 * own. A renewal whose extraction got no answer (an IOException: the network) is not counted, and
 * the waiting request ends as a network error ([Renewed.NoNetwork]), which the player holds until
 * the network is back (NativeNetworkRule) instead of handing the video to the page.
 *
 * YouTube's bot check (AGENTS.md "YouTube's bot check"): a renewal it stops ([Renewed.BotCheck])
 * ends the renewals of this open ([botCheck]); the player then falls back with the cause "bot
 * check", which pauses all native extractions for a while (NativeFallbackMemory), as for an
 * extraction at the open. No renewal is tried again against it.
 *
 * Thread-safe (Media3's loader threads and an IO thread).
 */
class NativeStreamAddresses(
    private val videoId: String,
    initial: List<String>,
    /** Blocking: a fresh extraction's progressive addresses (picture and sound). */
    private val extract: () -> List<String>,
    private val maxRenewals: Int = MAX_RENEWALS,
    private val runner: java.util.concurrent.Executor = RUNNER,
    /**
     * The check ahead renews only once [allowRenewalsAhead] is called (the player: once the video
     * has played a few seconds, or at once for streams starting past the first minute,
     * NativePlaybackRule.renewAheadNow) or the player's own request was refused ([renew]); false:
     * at once (tests).
     */
    waitToRenewAhead: Boolean = false,
    /**
     * Android reports a working network (any thread). A renewal whose extraction failed while it
     * does not counts as no network whatever the error's type (NewPipe may wrap a network failure).
     */
    private val online: () -> Boolean = { true },
    /** How long a request waits for a renewal (ms; [RENEW_WAIT_S], shorter in tests). */
    private val renewWaitMs: Long = RENEW_WAIT_S * 1_000L
) {
    /** What a renewal after a refusal gave ([renew]). */
    sealed class Renewed {
        /** The stream's fresh address (the same file). */
        data class Address(val url: String) : Renewed()

        /**
         * None: no renewals left, the open ended, the fresh extraction lacks the same file, or the
         * wait ended by a thread interrupted (Media3 cancels a load that way).
         */
        object None : Renewed()

        /**
         * The extraction got no answer ([error]: an IOException, or any failure while offline): a
         * network matter, not counted against the budget. Also a renewal still running after
         * [RENEW_WAIT_S] (a network still settling hangs connects; verifier of the round 2 fixes,
         * P4): the request ends as a network error, which the player tries again once the renewal
         * is in, rather than reading the refused address with the other user agent and falling back.
         */
        data class NoNetwork(val error: IOException) : Renewed()

        /** YouTube's bot check stopped the extraction: no more renewals for this open. */
        object BotCheck : Renewed()
    }

    /** What the check ahead found ([checkAhead]). */
    enum class Ahead {
        /** The current addresses are served past the first minute (or the video is too short to tell). */
        SERVED,

        /** Still limited after the renewals it may make (or no fresh extraction had the same file). */
        LIMITED,

        /** YouTube's bot check stopped a renewal. */
        BOT_CHECK,

        /** Nothing learned (no answer, the open ended): the player's own requests tell. */
        UNKNOWN
    }

    /** One renewal under way; the threads that wait for it share it. */
    private class Renewal(val forPlayer: Boolean) {
        val done = CountDownLatch(1)

        /** A player request waits for it (its own refusal, or one that joined). */
        @Volatile var playerWaits = forPlayer
        @Volatile var outcome: Renewed = Renewed.None
    }

    private val lock = Any()
    /** The address each stream was opened with ([NativeAddressRule.keyOf]) -> its current address. */
    private val current = HashMap<String, String>()
    private var renewing: Renewal? = null
    private var renewals = 0
    /** Renewals the player's own refusals started (it waits for each: [PLAYER_RENEWALS]). */
    private var playerRenewals = 0
    @Volatile private var closed = false
    private val aheadAllowed = CountDownLatch(if (waitToRenewAhead) 1 else 0)

    /** Renewals done (Diagnostics and logcat). */
    @Volatile var renewed = 0
        private set

    /**
     * Renewals done that a player request waited for: the stall watchdog's wait starts again only
     * for these (the check ahead's own renewals do nothing for a stream the player waits on).
     */
    @Volatile var renewedForPlayer = 0
        private set

    /** YouTube's bot check stopped a renewal: no more renewals for this open. */
    @Volatile var botCheck = false
        private set

    init {
        for (url in initial) current[NativeAddressRule.keyOf(url)] = url
    }

    /**
     * A player request was refused for good ([refusedForGood]: no renewal or other user agent left;
     * the HTTP status). Called on a loader thread; the native player posts it to the main thread
     * and lets the page prepare while the buffer still plays (make-before-break, NativeSwitchRule):
     * Media3 itself reports the refused load only once the buffer has run out.
     */
    @Volatile
    var onRefusedForGood: ((code: Int) -> Unit)? = null

    /** A player request ends refused ([onRefusedForGood]); nothing after [close]. */
    fun refusedForGood(code: Int) {
        if (closed) return
        onRefusedForGood?.invoke(code)
    }

    /** The address to read [url]'s stream from now (the opened one until renewed). */
    fun current(url: String): String = synchronized(lock) { current[NativeAddressRule.keyOf(url)] } ?: url

    /** The open ended: no more renewals (one under way finishes and is dropped); a waiting check ahead ends. */
    fun close() {
        closed = true
        aheadAllowed.countDown()
    }

    /** The check ahead may renew now (the video has played a while: [checkAhead]). */
    fun allowRenewalsAhead() = aheadAllowed.countDown()

    /** The check ahead may renew ([allowRenewalsAhead] called, or it never had to wait). */
    val renewalsAheadAllowed: Boolean get() = aheadAllowed.count == 0L

    /**
     * Bytes up to [lastByte] of [url]'s stream were served. Past the first minute
     * ([NativeAddressRule.pastTrial]) the address is not one of the limited ones: the budget starts
     * again for refusals later in the video.
     */
    fun served(url: String, lastByte: Long) {
        if (!NativeAddressRule.pastTrial(url, lastByte)) return
        synchronized(lock) {
            if (renewals == 0 && playerRenewals == 0) return
            renewals = 0
            playerRenewals = 0
        }
        Log.i(TAG, "Native video: $videoId addresses served past the first minute, renewals free again")
    }

    /** [renew]'s fresh address, or null for any other outcome. */
    fun renewAfterRefusal(refused: String, forPlayer: Boolean = true): String? =
        (renew(refused, forPlayer) as? Renewed.Address)?.url

    /**
     * Blocking: YouTube refused [refused]; what to do instead ([Renewed]). Renewed since [refused]
     * was read: the newer address at once. The renewal runs on [runner], not on the asking thread,
     * so a cancelled load does not cut it short. [forPlayer]: the player's own request (it waits;
     * [PLAYER_RENEWALS]), not the check ahead.
     */
    fun renew(refused: String, forPlayer: Boolean = true): Renewed {
        val key = NativeAddressRule.keyOf(refused)
        val r: Renewal
        synchronized(lock) {
            if (botCheck) return Renewed.BotCheck
            val now = current[key]
            if (now != null && now != refused) return Renewed.Address(now)
            val running = renewing
            // The player's own request was refused: the video is at the limited part now, so the
            // check ahead may renew too (it waits for play otherwise: NativePlaybackRule.renewAheadNow).
            if (forPlayer) aheadAllowed.countDown()
            if (running != null) {
                if (forPlayer) running.playerWaits = true
                r = running
            } else {
                if (closed || renewals >= maxRenewals || (forPlayer && playerRenewals >= PLAYER_RENEWALS)) return Renewed.None
                if (forPlayer) playerRenewals++
                renewals++
                r = Renewal(forPlayer)
                renewing = r
                runner.execute { renewNow(r) }
            }
        }
        try {
            if (!r.done.await(renewWaitMs, TimeUnit.MILLISECONDS)) return Renewed.NoNetwork(IOException("renewal took over $renewWaitMs ms"))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return Renewed.None
        }
        synchronized(lock) { current[key]?.takeIf { it != refused } }?.let { return Renewed.Address(it) }
        return r.outcome
    }

    private fun renewNow(r: Renewal) {
        val t0 = SystemClock.elapsedRealtime()
        var matched = emptyMap<String, String>()
        try {
            val fresh = try {
                if (closed) emptyList() else extract()
            } catch (e: Exception) {
                val name = e.javaClass.simpleName
                when {
                    NativeFallbackRule.isWall(name) -> {
                        botCheck = true
                        r.outcome = Renewed.BotCheck
                    }
                    e is IOException || !online() -> {
                        // No answer: the network, not the addresses. Not counted.
                        r.outcome = Renewed.NoNetwork(e as? IOException ?: IOException(e))
                        synchronized(lock) {
                            renewals = (renewals - 1).coerceAtLeast(0)
                            if (r.forPlayer) playerRenewals = (playerRenewals - 1).coerceAtLeast(0)
                        }
                    }
                }
                Log.i(TAG, "Native video: $videoId renewing the addresses failed ($name)")
                emptyList()
            }
            synchronized(lock) {
                matched = NativeAddressRule.match(current.keys, fresh)
                if (matched.isNotEmpty() && !closed) {
                    current.putAll(matched)
                    renewed++
                    if (r.playerWaits) renewedForPlayer++
                }
            }
        } finally {
            synchronized(lock) { renewing = null }
            r.done.countDown()
        }
        Log.i(TAG, "Native video: $videoId addresses renewed in ${SystemClock.elapsedRealtime() - t0} ms" +
            if (matched.isEmpty()) " (no same stream)" else "")
    }

    /**
     * Blocking, off the main thread: asks for 1 KB of [soundUrl]'s stream past the first minute
     * ([NativeAddressRule.checkRange]). Refused, the addresses are renewed, once renewals ahead are
     * allowed ([allowRenewalsAhead]: a renewal is a whole extraction, about four requests, and an
     * open left within seconds never reaches the minute), and the renewed one is checked the same
     * way, while renewals are left. A renewal that is limited again waits [gapMs] before the next
     * (the first minute still plays meanwhile; fresh extractions made seconds apart were limited
     * less often than ones made at once). The answer is the player's to act on ([Ahead]).
     */
    fun checkAhead(client: OkHttpClient, soundUrl: String, gapMs: Long = RENEW_GAP_MS): Ahead {
        var url = current(soundUrl)
        var tries = 0
        while (!closed) {
            val range = NativeAddressRule.checkRange(url) ?: return Ahead.SERVED
            val code = try {
                client.newCall(
                    Request.Builder().url(url)
                        .header("User-Agent", if (NewPipeSupport.isVisionOsUrl(url)) NewPipeSupport.visionOsUserAgent() else NewPipeSupport.USER_AGENT)
                        .header("Accept", "*/*")
                        .header("Range", range)
                        .build()
                ).execute().use { it.code }
            } catch (_: Exception) {
                return Ahead.UNKNOWN   // no answer: nothing learned; the player's own requests tell
            }
            NativeNetLog.note("$videoId check ahead $range -> $code")
            if (!NativeAddressRule.refused(code)) {
                if (code in 200..299) served(url, range.substringAfterLast('-').toLongOrNull() ?: -1L)
                return Ahead.SERVED
            }
            Log.i(TAG, "Native video: $videoId addresses limited to the first minute (HTTP $code past it)" +
                if (renewalsAheadAllowed) ", renewing" else ", renewed once it has played a while")
            try {
                aheadAllowed.await()
                if (closed) return Ahead.UNKNOWN
                if (tries++ > 0 && gapMs > 0) Thread.sleep(gapMs)
            } catch (_: InterruptedException) {
                return Ahead.UNKNOWN
            }
            // The player may have renewed meanwhile (its own refusal): check that one.
            val now = current(url)
            if (now != url) { url = now; continue }
            when (val r = renew(url, forPlayer = false)) {
                is Renewed.Address -> url = r.url
                Renewed.BotCheck -> return Ahead.BOT_CHECK
                is Renewed.NoNetwork -> return Ahead.UNKNOWN
                Renewed.None -> return if (closed) Ahead.UNKNOWN else Ahead.LIMITED
            }
        }
        return Ahead.UNKNOWN
    }

    companion object {
        private const val TAG = "StreamShield"

        /**
         * Fresh extractions per open (until an address is served past the first minute: [served]),
         * at most. About one extraction in five to three was limited (27 Dec 2026, more often right
         * after another one of the same video), so 4 leave about 1 open in 100 to 1 in 30 limited;
         * the check ahead finds that one and the player hands it to the page ([Ahead.LIMITED]).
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
     * True when a range of [url]'s stream ending at [lastByte] reaches past the first minute and a
     * bit ([TRIAL_S] + 5 s, by the average bitrate): a limited address never serves that, so one
     * that did is not limited. Unknown size or length: false.
     */
    fun pastTrial(url: String, lastByte: Long): Boolean {
        val clen = param(url, "clen").toLongOrNull() ?: return false
        val dur = param(url, "dur").toDoubleOrNull() ?: return false
        if (clen <= 0 || dur <= 0.0 || lastByte < 0) return false
        return lastByte.toDouble() * dur / clen >= TRIAL_S + 5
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
