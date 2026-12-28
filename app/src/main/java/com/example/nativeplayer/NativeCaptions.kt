package com.example.nativeplayer

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/*
 * YouTube's captions in the native video player (28 Dec 2026, the owner: "yt's subtitles are wanted
 * in native player too").
 *
 * Where they come from. Partly adapted from Flow (github.com/Flow-Tube/Flow, GPL-3.0, commit
 * 5939851: player/stream/CaptionTrackResolver.kt and player/datasource/GoogleVideoRequestPolicy.kt):
 * the caption list of the player response the streams came from (here NewPipe's, which reads it
 * from the same VISIONOS answer as the streams: no extra request for the list) and each track's
 * signed `timedtext` address fetched as it is, with no Origin / Referer and no PO token. The
 * `pot` token that made the page's own caption address answer 200 with an empty body (AGENTS
 * "Ask about this video") belongs to the web player's addresses only. Measured from the PC on
 * 28 Dec 2026: the IOS client's caption addresses gave real cues for dQw4w9WgXcQ (manual 4.0 KB,
 * auto 14.8 KB), aircAruvnKk (manual 27.3 KB) and IHZwWFHWa-w (auto json3 320 KB), 0.16-0.29 s
 * each; the VISIONOS client's for dQw4w9WgXcQ the same (manual 4.0 KB, auto 14.8 KB; its next two
 * player requests from the PC got the bot check, as AGENTS notes). Flow asks for srv3 and draws it
 * itself; here WebVTT (`fmt=vtt`, as Flow does for automatic tracks), which Media3 reads, cleaned
 * first ([NativeCaptionRule.cleanVtt]).
 */

/**
 * Which caption track the native player shows, and how its text is cleaned. Pure; tested on the
 * JVM.
 *
 * The track: the original sound's language (the audio stream the player chose, else the
 * automatic track's language, which YouTube makes from the original sound), its hand-made track
 * first, else its automatic one (AGENTS `pickCaptionTrack`, the Ask feature's rule); never a dub's
 * transcript (`variant=timing-optimized`, as Flow tells them apart) or a machine translation
 * (`tlang=`). With no track in that language, a hand-made one in the phone's language, else the
 * first hand-made one; else none (an automatic track in another language is a dub's).
 */
object NativeCaptionRule {
    /** One of YouTube's caption tracks (NewPipe's SubtitlesStream). */
    data class Track(val language: String, val auto: Boolean, val url: String)

    /** The track to show for a video with [tracks], whose original sound is in [originalLanguage] (blank: unknown). */
    fun pick(tracks: List<Track>, originalLanguage: String, phoneLanguage: String): Track? {
        val usable = tracks.filter { it.url.isNotBlank() && it.language.isNotBlank() && !isDubTranscript(it.url) && !isTranslation(it.url) }
        if (usable.isEmpty()) return null
        val original = base(originalLanguage).ifEmpty { usable.firstOrNull { it.auto }?.let { base(it.language) }.orEmpty() }
        if (original.isNotEmpty()) {
            inLanguage(usable.filter { !it.auto }, originalLanguage, original)?.let { return it }
            inLanguage(usable.filter { it.auto }, originalLanguage, original)?.let { return it }
        }
        val phone = base(phoneLanguage)
        if (phone.isNotEmpty() && phone != original) inLanguage(usable.filter { !it.auto }, phoneLanguage, phone)?.let { return it }
        // Last, the first hand-made track (a creator who captioned only in another language).
        return usable.firstOrNull { !it.auto }
    }

    /** Of [tracks] in the language [base], the one whose whole tag is [tag] first. */
    private fun inLanguage(tracks: List<Track>, tag: String, base: String): Track? {
        val same = tracks.filter { base(it.language) == base }
        return same.firstOrNull { it.language.equals(tag, ignoreCase = true) } ?: same.firstOrNull()
    }

    /** "en-US" → "en" (also "pt_BR", "zh-Hans"). */
    fun base(tag: String): String = tag.substringBefore('-').substringBefore('_').trim().lowercase()

    private fun isDubTranscript(url: String) = url.contains("variant=timing-optimized")
    private fun isTranslation(url: String) = Regex("[?&]tlang=").containsMatchIn(url)

    /** The track's address asking for WebVTT (NewPipe's ends in `&fmt=ttml`). */
    fun vttUrl(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return "$url?fmt=vtt"
        val kept = url.substring(q + 1).split('&').filter { it.isNotEmpty() && !it.startsWith("fmt=") && !it.startsWith("tlang=") }
        return url.substring(0, q) + "?" + (kept + "fmt=vtt").joinToString("&")
    }

    /**
     * YouTube's WebVTT made plain for Media3's parser and Android's caption style: the header's
     * "Kind:" / "Language:" lines and every cue's settings (`align:start position:0%`, which put
     * automatic captions at the left edge) go, and so do the word times and `<c>` tags inside
     * automatic captions (`We're<00:00:19.039><c> no</c>`), blank lines inside a cue and the
     * 10 ms cues YouTube puts between two lines of automatic captions (they only repeat the line
     * before). What is left are the cues as YouTube shows them, a rolling two lines for automatic
     * captions. Null when nothing is left (an empty answer is no captions, not an empty track).
     */
    fun cleanVtt(text: String): String? {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = StringBuilder("WEBVTT\n")
        var cues = 0
        var i = 0
        // Skip the header: up to the first blank line.
        while (i < lines.size && lines[i].isNotBlank()) i++
        while (i < lines.size) {
            val line = lines[i]
            val arrow = line.indexOf("-->")
            if (arrow < 0) { i++; continue }
            val start = parseTime(line.substring(0, arrow).trim())
            val endPart = line.substring(arrow + 3).trim()
            val endText = endPart.substringBefore(' ').substringBefore('\t')
            val end = parseTime(endText)
            i++
            val body = ArrayList<String>()
            while (i < lines.size && lines[i].isNotEmpty()) {
                val t = stripTags(lines[i]).trim()
                if (t.isNotEmpty()) body += t
                i++
            }
            if (start == null || end == null || end - start < MIN_CUE_MS || body.isEmpty()) continue
            out.append('\n').append(line.substring(0, arrow).trim()).append(" --> ").append(endText).append('\n')
            body.forEach { out.append(it).append('\n') }
            cues++
        }
        return if (cues == 0) null else out.toString()
    }

    /** Cues shorter than this are YouTube's in-between cues of automatic captions (ms). */
    const val MIN_CUE_MS = 50L

    private val TAG = Regex("<[^>]*>")

    private fun stripTags(s: String): String = s.replace(TAG, "")

    /** "00:01:02.345" or "01:02.345" in ms, else null. */
    fun parseTime(s: String): Long? {
        val parts = s.split(':')
        if (parts.size !in 2..3) return null
        return try {
            val sec = parts.last().toDouble()
            val min = parts[parts.size - 2].toLong()
            val hours = if (parts.size == 3) parts[0].toLong() else 0L
            (hours * 3_600_000L) + (min * 60_000L) + (sec * 1000.0).toLong()
        } catch (_: NumberFormatException) {
            null
        }
    }

    /**
     * Captions shown when a video opens: YouTube's own CC choice (the page's last `cc` report, or
     * the native CC button, which saves it the same way) or Android's caption setting.
     */
    fun shownAtOpen(pageChoice: Boolean, systemOn: Boolean): Boolean = pageChoice || systemOn
}

/**
 * One open's caption track ([NativeCaptionRule.pick]) and its text, fetched once (at most
 * [TRIES] tries [RETRY_MS] apart, each at most [CALL_TIMEOUT_MS]) the first time it is needed:
 * when captions show at the start, or later when the CC button turns them on. Nothing is fetched
 * for a video whose captions are off. Playback does not wait for it (Media3's
 * CompositeSequenceableLoader counts only the picture's and sound's buffers when there are any);
 * the short limits only keep a failed fetch from taking long to hand the video to the page. A
 * caption answer takes 0.16-0.29 s (measured 28 Dec 2026).
 */
class NativeCaptionSource(
    val track: NativeCaptionRule.Track,
    private val client: OkHttpClient,
    private val videoId: String
) {
    @Volatile
    private var text: ByteArray? = null
    private val lock = Any()

    /** What the last fetch gave, for logcat and the sweep ("12 cues, 4.0 KB in 0.2 s", "empty answer"...). */
    @Volatile
    var outcome: String = "not fetched"
        private set

    /** The last fetch found no captions (an empty answer, an error); false before any fetch and after one that worked. */
    @Volatile
    var failed: Boolean = false
        private set

    /**
     * The last failure was YouTube's answer (an empty answer, no cues, an HTTP error status, 429):
     * this open asks no more. A failure without an answer (no network) may be asked again after
     * [NETWORK_HOLD_MS] ([recoverable]).
     */
    @Volatile
    private var answered = false
    @Volatile
    private var failedAt = 0L

    /** The last failure was an HTTP status refusing the address itself (403, 404, 410: a signed address expired). */
    @Volatile
    var addressRefused: Boolean = false
        private set

    /** It failed without an answer from YouTube (no network): asking again may give the text. */
    val recoverable: Boolean get() = failed && !answered

    /**
     * The cleaned WebVTT (blocking; throws IOException when YouTube gave none). A failure is
     * remembered for the open (review of the native polish, finding 2: the CC check and Media3's
     * text track both asked, so a failed fetch made twice the requests): after an answer that
     * gave no captions, nothing more is asked; after no answer, not again for [NETWORK_HOLD_MS]
     * unless [again] (the CC check with the network up: the user turned captions on).
     */
    fun fetch(again: Boolean = false): ByteArray {
        text?.let { return it }
        synchronized(lock) {
            text?.let { return it }
            if (failed && (answered || (!again && android.os.SystemClock.elapsedRealtime() - failedAt < NETWORK_HOLD_MS))) {
                throw IOException("$outcome (failed before, not asked again)")
            }
            var last: IOException? = null
            for (attempt in 0 until TRIES) {
                // Refused a moment ago (this video or another): nothing more is asked.
                if (NativeCaptionLimit.active(System.currentTimeMillis())) {
                    if (last !is Refused) outcome = "HTTP 429 (refused a moment ago, not asked)"
                    last = Refused()
                    break
                }
                if (attempt > 0) Thread.sleep(RETRY_MS)
                try {
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    val raw = get(NativeCaptionRule.vttUrl(track.url))
                    val cleaned = NativeCaptionRule.cleanVtt(raw) ?: throw Answered(if (raw.isBlank()) "empty answer" else "no cues")
                    val bytes = cleaned.toByteArray(Charsets.UTF_8)
                    val cues = cleaned.split("-->").size - 1
                    outcome = "$cues cues, ${raw.length / 1024} KB in ${android.os.SystemClock.elapsedRealtime() - t0} ms"
                    android.util.Log.i("StreamShield", "Native video: $videoId captions ${track.language}${if (track.auto) " (auto)" else ""}: $outcome")
                    failed = false
                    answered = false
                    addressRefused = false
                    text = bytes
                    return bytes
                } catch (e: IOException) {
                    last = e
                    outcome = e.message ?: e.javaClass.simpleName
                    // An address YouTube refuses stays refused: no second try.
                    if (e is Answered && e.code in REFUSED_ADDRESS) break
                }
            }
            failed = true
            answered = last is Answered
            addressRefused = (last as? Answered)?.code in REFUSED_ADDRESS
            failedAt = android.os.SystemClock.elapsedRealtime()
            android.util.Log.i("StreamShield", "Native video: $videoId captions ${track.language} failed ($outcome)")
            throw last ?: IOException("captions")
        }
    }

    private fun get(url: String): String {
        // As Flow (GoogleVideoRequestPolicy.captionHeaders): no browser headers on a caption address.
        val request = Request.Builder().url(url).header("Accept", "*/*").build()
        val call = client.newCall(request)
        call.timeout().timeout(CALL_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            if (response.code == 429) {
                // Google's "Sorry..." page for the whole address: no second try (Flow found it
                // hardens as tries go on), and no native captions for a while (NativeCaptionLimit).
                NativeCaptionLimit.refused(System.currentTimeMillis())
                throw Refused()
            }
            if (!response.isSuccessful) throw Answered("HTTP ${response.code}", response.code)
            return response.body?.string().orEmpty()
        }
    }

    /** YouTube answered, with no captions ([code]: the HTTP status, 0 for an answer without cues). */
    private open class Answered(message: String, val code: Int = 0) : IOException(message)

    /** YouTube refused caption requests from this address (HTTP 429). */
    private class Refused : Answered("HTTP 429", 429)

    /** Media3 reads the text through this (the fetch runs on its loader thread, when the text track is selected). */
    @OptIn(UnstableApi::class)
    fun dataSourceFactory(): DataSource.Factory = DataSource.Factory { CaptionDataSource(this) }

    companion object {
        const val TRIES = 2
        const val RETRY_MS = 500L
        const val CALL_TIMEOUT_MS = 3_500L

        /** A fetch that got no answer (no network) is not asked again for this long (ms). */
        const val NETWORK_HOLD_MS = 15_000L

        private val REFUSED_ADDRESS = setOf(403, 404, 410)
    }
}

/**
 * YouTube's caption address refused this phone's address (HTTP 429 with Google's "Sorry..." page;
 * seen on 28 Dec 2026 from the PC and the emulator behind it after about 20 caption requests in
 * ten minutes, also for addresses that had answered minutes before). For [REFUSED_MS] after one,
 * a video opened with captions wanted stays on the page's player (whose own player shows them,
 * NativeVideoRule `captionsRefused`) instead of starting natively and handing over a few seconds
 * later, and nothing more is asked. In memory only.
 */
object NativeCaptionLimit {
    /** How long a refusal keeps captioned videos on the page's player (ms). */
    const val REFUSED_MS = 30 * 60_000L

    @Volatile
    private var until = 0L

    fun refused(now: Long) {
        until = now + REFUSED_MS
    }

    /** Caption requests are refused now. */
    fun active(now: Long): Boolean = now < until

    fun resetForTests() {
        until = 0L
    }
}

/** Serves [NativeCaptionSource]'s cleaned text to Media3's single-sample source. */
@OptIn(UnstableApi::class)
private class CaptionDataSource(private val source: NativeCaptionSource) : BaseDataSource(/* isNetwork = */ true) {
    private var bytes: ByteArray? = null
    private var position = 0
    private var uri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val b = source.fetch()
        bytes = b
        position = dataSpec.position.toInt().coerceIn(0, b.size)
        transferStarted(dataSpec)
        return (b.size - position).toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val b = bytes ?: return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        if (position >= b.size) return C.RESULT_END_OF_INPUT
        val n = minOf(length, b.size - position)
        System.arraycopy(b, position, buffer, offset, n)
        position += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (bytes != null) {
            bytes = null
            transferEnded()
        }
        uri = null
    }
}
