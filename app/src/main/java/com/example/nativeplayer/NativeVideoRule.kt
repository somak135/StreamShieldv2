package com.example.nativeplayer

/**
 * The native video player experiment, Stage 0 (Settings → Diagnostics → "Native video player
 * (experiment)", off by default; the owner's go-ahead of 27 Dec 2026 for "its first stage"): an
 * ordinary video the app opens in the player page plays in the app's own ExoPlayer on a
 * SurfaceView over the page's video area, and YouTube's page below it keeps the title, buttons,
 * description, comments and related videos (shield.js strips that video's streams, so the page's
 * player neither plays nor downloads it). Whenever the native path cannot play, the page's own
 * player takes over at the same point ([NativeFallbackRule]).
 *
 * This rule decides, when the app opens a video, whether it may go native at all. Only an
 * ordinary YouTube video page qualifies; everything the native player of Stage 0 cannot match
 * stays on the page's player, which already does it:
 * - Shorts (the Shorts tab and `/shorts/` pages), YouTube Music songs and the downloads player;
 * - a mix or playlist (`list=`: the page knows the next item, the native player does not yet);
 * - videos waiting in the app's play queue (the queue's end-of-video handling reads the page);
 * - captions turned on in YouTube's player (the native player has none yet);
 * - a video that fell back to the page in the last day ([FALLBACK_MEMORY_MS]: it would flap);
 * - every video for a while after YouTube's bot check stopped the extraction ([WALL_PAUSE_MS]:
 *   more requests from the same address could bring the check onto the page too).
 * Live streams are known only after the extraction (NewPipe's stream type) and fall back then;
 * the page also never strips a stream it sees is live (shield.js `stripForNative`).
 *
 * Pure (no Android state), so it is tested on the JVM. The reasons are short words for
 * Diagnostics and logcat; null means the video may play natively.
 */
object NativeVideoRule {
    /** A video that fell back is left to the page this long (ms). */
    const val FALLBACK_MEMORY_MS = 24 * 60 * 60_000L

    /** After YouTube's bot check stopped an extraction, nothing is extracted for this long (ms). */
    const val WALL_PAUSE_MS = 2 * 60 * 60_000L

    /**
     * Why [url] stays on the page's player (null: it may go native). [on]: the experiment's
     * switch; [queued]: videos wait in the app's play queue; [captionsOn]: the page's last report
     * said YouTube's captions are chosen; [lastFallbackAt]: when this video last fell back (ms,
     * null: never); [wallUntil]: extraction paused after a bot check until then (ms).
     */
    fun webReason(
        on: Boolean,
        url: String,
        queued: Boolean,
        captionsOn: Boolean,
        lastFallbackAt: Long?,
        wallUntil: Long,
        now: Long
    ): String? {
        if (!on) return "off"
        val host = hostOf(url)
        if (host == "music.youtube.com") return "YouTube Music"
        if (host !in VIDEO_HOSTS) return "not a video page"
        val path = pathOf(url)
        if (path.startsWith("/shorts/")) return "Short"
        if (path != "/watch") return "not a video page"
        if (videoIdOf(url) == null) return "not a video page"
        if (!paramOf(url, "list").isNullOrBlank()) return "playlist or mix"
        if (queued) return "queue"
        if (captionsOn) return "captions on"
        if (lastFallbackAt != null && now - lastFallbackAt in 0 until FALLBACK_MEMORY_MS) return "fell back today"
        if (now < wallUntil) return "bot check"
        return null
    }

    /** The video id of a watch address (11 characters), or null. */
    fun videoIdOf(url: String): String? = paramOf(url, "v")?.takeIf { ID.matches(it) }

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val VIDEO_HOSTS = setOf("m.youtube.com", "www.youtube.com", "youtube.com")

    // Parsed by hand: android.net.Uri is a stub in JVM unit tests.
    private fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').lowercase()

    private fun pathOf(url: String): String {
        val rest = url.substringAfter("://", "")
        val slash = rest.indexOf('/')
        if (slash < 0) return "/"
        return rest.substring(slash).substringBefore('?').substringBefore('#')
    }

    private fun paramOf(url: String, name: String): String? {
        val query = url.substringBefore('#').substringAfter('?', "")
        if (query.isEmpty()) return null
        return query.split('&').firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "")
    }

    /** "https://m.youtube.com/watch?v=<id>" with the time to start at (seconds; none at 0). */
    fun watchUrl(videoId: String, startSec: Int): String =
        "https://m.youtube.com/watch?v=$videoId" + if (startSec > 0) "&t=${startSec}s" else ""
}

/**
 * When the native player gives up and the page's player takes over (Stage 0; the critique of the
 * design asked for a watchdog besides errors: YouTube has cut some token-free clients about a
 * minute into a video). The causes are short words, counted in Diagnostics.
 */
object NativeFallbackRule {
    /** Waiting for data longer than this with the network up gives up (ms). */
    const val STALL_MS = 8_000L

    /** What kind of error the player reported (from PlaybackException's code and cause). */
    enum class ErrorKind { HTTP, DECODER, NETWORK, SOURCE, OTHER }

    /**
     * True when playback has waited for data since [waitingSince] (ms; 0: not waiting) for
     * longer than [STALL_MS] while the phone has a network: the native path is not getting the
     * video (a refused or cut stream), so the page tries. Offline the wait goes on: the page could
     * not do better, and ExoPlayer goes on by itself when the connection is back.
     */
    fun stalled(waitingSince: Long, now: Long, online: Boolean): Boolean =
        waitingSince > 0L && online && now - waitingSince > STALL_MS

    /** The cause of a player error for Diagnostics ("HTTP 403", "decoder", "network", ...). */
    fun errorCause(kind: ErrorKind, httpStatus: Int = 0): String = when (kind) {
        ErrorKind.HTTP -> if (httpStatus > 0) "HTTP $httpStatus" else "HTTP"
        ErrorKind.DECODER -> "decoder"
        ErrorKind.NETWORK -> "network"
        ErrorKind.SOURCE -> "stream"
        ErrorKind.OTHER -> "player error"
    }

    /** The cause of a failed extraction, from the exception's simple class name. */
    fun extractionCause(exceptionName: String): String = when {
        isWall(exceptionName) -> "bot check"
        exceptionName.contains("AgeRestricted") -> "age restricted"
        exceptionName.isBlank() -> "extraction"
        else -> "extraction: $exceptionName"
    }

    /** YouTube asked to confirm "not a bot" (NewPipe's ReCaptcha / SignInConfirmNotBot exceptions). */
    fun isWall(exceptionName: String): Boolean = exceptionName.contains("ReCaptcha") || exceptionName.contains("NotBot")
}

/**
 * The videos that fell back recently and the pause after a bot check, in memory for as long as
 * the process lives ([NativeVideoRule.FALLBACK_MEMORY_MS], [NativeVideoRule.WALL_PAUSE_MS]).
 * Main thread only.
 */
class NativeFallbackMemory(private val maxVideos: Int = 200) {
    private val fellBack = LinkedHashMap<String, Long>()
    var wallUntil = 0L
        private set

    fun lastFallbackAt(videoId: String): Long? = fellBack[videoId]

    fun noteFallback(videoId: String, cause: String, now: Long) {
        fellBack.remove(videoId)
        fellBack[videoId] = now
        while (fellBack.size > maxVideos) fellBack.remove(fellBack.keys.first())
        if (cause == "bot check") wallUntil = now + NativeVideoRule.WALL_PAUSE_MS
    }
}
