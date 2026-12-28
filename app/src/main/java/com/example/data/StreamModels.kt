package com.example.data

import android.net.Uri
import java.util.Locale
import kotlin.math.roundToInt

val PLAYBACK_SPEED_PRESETS = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)

/** Playback state of the YouTube page, as reported by the injected shield script. */
data class WebVideoState(
    val videoId: String = "",
    val url: String = "",
    val title: String = "",
    val channel: String = "",
    val durationSec: Int = 0,
    val isPlaying: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** Milliseconds from navigation until the video's data was loaded (metadata), or -1. */
    val loadMs: Int = -1,
    /** Milliseconds from navigation to the first frame, or -1 until the video has started. */
    val startMs: Int = -1,
    /** Milliseconds the player spent in an ad state while starting this video. */
    val adMs: Int = 0,
    /** Ad entries removed from YouTube's responses for this video. */
    val adsPruned: Int = 0,
    /** In PiP: pause calls from the page that were refused, and pauses that came from the browser. */
    val pipBlockedPauses: Int = 0,
    val pipSystemPauses: Int = 0,
    /** In PiP: times playback stalled waiting for data (live streams run dry when this grows). */
    val pipStalls: Int = 0,
    /** From the player response's videoDetails (empty / 0 until it has been seen). */
    val channelId: String = "",
    val lengthSec: Int = 0,
    val viewCount: Long = 0L,
    /** YouTube category, e.g. "Music". */
    val category: String = "",
    /** Playback position: exact while paused, in 10 s steps while playing. */
    val positionSec: Int = 0,
    /**
     * The exact position for the media notification (service.SessionPosition): [anchorMs] at
     * [anchorAt] (ms since 1970), moving at [anchorRate] from there (0: paused, waiting for data
     * or in an ad). Changed only when playback jumps (play, pause, seek, speed, a new video), so
     * steady playback reports nothing new. -1: not known.
     */
    val anchorMs: Long = -1L,
    val anchorAt: Long = 0L,
    val anchorRate: Float = 0f,
    /**
     * A stream that is live now (the player response's videoDetails.isLive; a finished stream is
     * an ordinary video): no position in the notification, and its media duration is the live
     * window (often an hour), not a length.
     */
    val isLive: Boolean = false,
    val ended: Boolean = false,
    /** The first frame of this video has been drawn (the opening placeholder can go). */
    val frameShown: Boolean = false,
    /** YouTube's 17 s player timers that were shortened while this video started. */
    val timersBoosted: Int = 0,
    /** Taps on the page's play/pause button that the page missed and the app applied. */
    val tapFixes: Int = 0,
    /** What was on top at the tapped point the last time (diagnostics). */
    val tapFixTop: String = "",
    /**
     * The last time the page moved on to the next video while the app was hidden, and how:
     * "page" (opened the next video's page), "queue" (YouTube Music's next track), "player" (the
     * page's next track), "none" (nothing to play next), "app queue" (the app opens the next
     * video of its play queue). Empty if it has not happened.
     */
    val autoAdvance: String = "",
    val autoAdvanceAt: Long = 0L,
    /** Waiting for data since (ms since 1970); 0 if not waiting. */
    val stallAt: Long = 0L,
    /** Paused by the user (the page's own controls or the app's buttons). */
    val pageUserPaused: Boolean = false,
    /**
     * The video's page was loaded (by the app, a link or a reload), not reached inside YouTube's
     * page; then the times below count from the page's start (ms; -1: not yet): YouTube's
     * scripts ready (DOMContentLoaded), its play/pause control built, the title / list under
     * the video drawn.
     */
    val freshLoad: Boolean = false,
    val domMs: Int = -1,
    val controlsMs: Int = -1,
    val pageMs: Int = -1,
    /**
     * Video quality (Settings → Diagnostics, [VideoQuality.diagnosticsLine]): what the page asked
     * YouTube for (its level name; blank: left to YouTube), whether that was the lowest while only
     * the sound plays, YouTube's own quality now (player.getPlaybackQuality(); blank on Shorts,
     * on YouTube Music while no song is in its player) and how often playback waited for data soon after a switch to the lowest;
     * [qualityReleased]: the chosen quality was left to YouTube because the connection did not keep
     * up; [lastLowQuality] / [lastLowMs]: the last time only the sound played on the page (the
     * level and how long; blank / 0: not yet).
     */
    val qualityAsked: String = "",
    val qualityLow: Boolean = false,
    val qualityNow: String = "",
    val qualityLowStalls: Int = 0,
    val qualityReleased: Boolean = false,
    val lastLowQuality: String = "",
    val lastLowMs: Long = 0,
    /**
     * YouTube Music's audio format, "itag|codec|kbps" (shield.js musicAudioFormat, e.g.
     * "251|opus|138"), for Diagnostics ([com.example.diagnostics.MusicAudio]); blank elsewhere.
     */
    val musicAudio: String = "",
    /**
     * The video's picture from its player response, the one nearest 480 px on its shorter side
     * (shield.js `artFrom`): a square album cover for YouTube Music's songs, 16:9 for videos. The
     * lock screen's and notification's cover for songs (service.CoverRule). "" when not known.
     */
    val artUrl: String = "",
    /**
     * A download ([isOffline]) made in the Music tab, or an up-next song, named as YouTube Music
     * names it ([OfflineItemEntity.fromMusicTab]): Download on it keeps those names. Always false
     * on the pages.
     */
    val fromMusicTab: Boolean = false,
    /**
     * A download's player means to play (ExoPlayer's playWhenReady while ready or buffering),
     * though [isPlaying] may be false for a moment: a seek (SponsorBlock's skip of a song's last
     * seconds, the notification's seek bar), data still coming, a call holding the sound. The
     * playback service stays "playing", and so in the foreground, through these, as it does for
     * the page, whose [isPlaying] (not paused) counts a seek as playing (and [adPlaying] an ad
     * being skipped): from the background
     * Android 12+ does not let it back into the foreground, and Android 17 then mutes the app and
     * cuts its network (found 27 Dec 2026). Downloads and the native video player (experiment)
     * only; the page's own reports leave it false.
     */
    val playRequested: Boolean = false,
    /**
     * The page plays (or loads to play) an ad that ad blocking is skipping (shield.js `ad`).
     * [isPlaying] is false then: it is about the video itself (history, progress, play logs,
     * autoplay, the queue). The playback service counts the ad as playing, so a hidden app stays
     * in the foreground through it (Android 12+ does not let it back from the background; Android
     * 17 then mutes the app and cuts its network). With ad blocking off, an ad that plays is
     * [isPlaying] already. Set by the page's reports only.
     */
    val adPlaying: Boolean = false
) {
    /**
     * Best known duration: the player response's length, else the media element's. 0 for a
     * stream live now: it has no length (and so no resume point or "Continue watching").
     */
    val bestDurationSec: Int get() = if (isLive) 0 else if (lengthSec > 0) lengthSec else durationSec

    val isMusicPage: Boolean get() = url.startsWith("https://music.youtube.com")

    val isMusic: Boolean get() = isMusicPage || category.equals("Music", ignoreCase = true)

    /** A downloaded item in the app's own player (its address is `offline:<item id>`). */
    val isOffline: Boolean get() = url.startsWith(OFFLINE_URL_PREFIX)

    /**
     * A song, for the music widget: one on YouTube Music's page, or a music download in the app's
     * player (wherever it was downloaded). Not a video in the normal player, music videos
     * included.
     */
    val isSong: Boolean get() = videoId.isNotBlank() && (isMusicPage || (isOffline && category.equals("Music", ignoreCase = true)))

    companion object {
        /**
         * What the app's player (OfflinePlayerController) reports for the download [item], in the
         * web player's shape: the address `offline:<item id>`, "Music" for a music download and
         * whether it was made in the Music tab ([fromMusicTab]; never for a smart download, whose
         * mark only test build 51 set).
         */
        fun ofDownload(
            item: OfflineItemEntity,
            durationSec: Int,
            positionSec: Int,
            isPlaying: Boolean,
            ended: Boolean,
            videoWidth: Int = 0,
            videoHeight: Int = 0,
            anchorMs: Long = -1L,
            anchorAt: Long = 0L,
            anchorRate: Float = 0f,
            playRequested: Boolean = isPlaying
        ) = WebVideoState(
            videoId = item.videoId,
            url = OFFLINE_URL_PREFIX + item.id,
            title = item.title,
            channel = item.channelName,
            durationSec = durationSec,
            isPlaying = isPlaying,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            channelId = item.channelId,
            lengthSec = durationSec,
            category = if (item.isMusic) "Music" else "",
            positionSec = positionSec,
            anchorMs = anchorMs,
            anchorAt = anchorAt,
            anchorRate = anchorRate,
            ended = ended,
            fromMusicTab = item.fromMusicTab && !item.isSmart,
            playRequested = playRequested
        )
    }
}

/** The address [WebVideoState.url] has while a download plays (OfflinePlayerController). */
const val OFFLINE_URL_PREFIX = "offline:"

fun extractYouTubeVideoId(url: String): String? {
    if (url.isBlank()) return null
    return try {
        val uri = Uri.parse(url)
        val vParam = uri.getQueryParameter("v")
        if (!vParam.isNullOrBlank()) {
            return vParam
        }
        val path = uri.path ?: ""
        when {
            path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore("/")
            path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore("/")
            path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore("/")
            uri.host?.contains("youtu.be") == true -> path.removePrefix("/").substringBefore("/")
            else -> null
        }?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

fun formatSpeedBadge(speed: Float): String {
    val hundredths = (speed * 100f).roundToInt()
    return if (hundredths % 10 == 0) {
        String.format(Locale.US, "%.1fx", hundredths / 100f)
    } else {
        String.format(Locale.US, "%.2fx", hundredths / 100f)
    }
}

fun formatCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.0fk", count / 1_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fk", count / 1_000.0)
    else -> count.toString()
}

/** Medium-quality thumbnail (320x180) for a video id; served without an API key. */
fun thumbnailUrl(videoId: String): String = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"

fun watchUrl(videoId: String, startSec: Int = 0): String =
    if (startSec > 5) "https://m.youtube.com/watch?v=$videoId&t=${startSec}s" else "https://m.youtube.com/watch?v=$videoId"

fun formatDuration(totalSec: Int): String {
    if (totalSec <= 0) return ""
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

/** "3 hours ago", "2 days ago", ... */
fun formatAgo(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    if (epochMs <= 0L) return ""
    val minutes = ((now - epochMs) / 60_000L).coerceAtLeast(0L)
    fun unit(n: Long, name: String) = if (n == 1L) "1 $name ago" else "$n ${name}s ago"
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> unit(minutes, "minute")
        minutes < 60 * 24 -> unit(minutes / 60, "hour")
        minutes < 60 * 24 * 30 -> unit(minutes / (60 * 24), "day")
        minutes < 60 * 24 * 365 -> unit(minutes / (60 * 24 * 30), "month")
        else -> unit(minutes / (60 * 24 * 365), "year")
    }
}

/**
 * A setting's length of time, as YouTube writes it: "45 min", "1 hr", "1 hr 30 min" (its sleep
 * timer's short labels, for a value at the end of a row), or with [long] "45 minutes", "1 hour",
 * "1 hour 30 minutes" (its break reminder's, for a list of choices). 0 or less is "Off".
 */
fun durationLabel(minutes: Int, long: Boolean = false): String {
    if (minutes <= 0) return "Off"
    val h = minutes / 60
    val m = minutes % 60
    val hours = if (!long) "$h hr" else if (h == 1) "1 hour" else "$h hours"
    val mins = if (!long) "$m min" else if (m == 1) "1 minute" else "$m minutes"
    return when {
        h == 0 -> mins
        m == 0 -> hours
        else -> "$hours $mins"
    }
}

private val YOUTUBE_LINK = Regex(
    """(?i)\b((?:https?://)?(?:[a-z0-9-]+\.)*(?:youtube\.com|youtu\.be)/[^\s<>"']*)"""
)

/**
 * Finds a YouTube link in [text] (a pasted URL, or a message shared from another app such as
 * "watch this https://youtu.be/abc?si=x") and returns the URL to load in the player page, or null
 * if there is none. youtu.be short links become m.youtube.com watch URLs (keeping a start time);
 * other youtube.com links are moved to m.youtube.com, except YouTube Music links.
 */
fun youTubeLinkOrNull(text: String): String? {
    val raw = YOUTUBE_LINK.find(text)?.groupValues?.get(1)?.trimEnd('.', ',', ')', '!', '?') ?: return null
    val url = if (raw.startsWith("http", ignoreCase = true)) raw else "https://$raw"
    val uri = try { Uri.parse(url) } catch (_: Exception) { return null }
    val host = uri.host?.lowercase() ?: return null
    return when {
        host == "youtu.be" -> {
            val id = uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
            val t = uri.getQueryParameter("t")
            if (t.isNullOrBlank()) "https://m.youtube.com/watch?v=$id" else "https://m.youtube.com/watch?v=$id&t=$t"
        }
        host == "music.youtube.com" -> url.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        host == "youtube.com" || host.endsWith(".youtube.com") ->
            uri.buildUpon().scheme("https").authority("m.youtube.com").build().toString()
        else -> null
    }
}

/**
 * True for a YouTube (not YouTube Music) page that is a video: /watch, /shorts/, /live/<id>,
 * /embed/. These get the full video page (no tabs); every other page keeps the app's tabs.
 */
fun isYouTubeVideoPage(url: String): Boolean {
    val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
    val host = uri.host?.lowercase() ?: return false
    if (host == "music.youtube.com" || !(host == "youtube.com" || host.endsWith(".youtube.com"))) return false
    val path = uri.path.orEmpty()
    return path == "/watch" || path.startsWith("/shorts/") || path.startsWith("/embed/") ||
        (path.startsWith("/live/") && path.length > "/live/".length)
}

private val BROWSE_PATH = Regex("^/(@|channel/|c/|user/|results|hashtag/|playlist|feed/|source/)")

/** A YouTube (not YouTube Music) page that belongs in the browse page: results, channels, playlists. */
fun isYouTubeBrowsePage(url: String): Boolean {
    val uri = try { Uri.parse(url) } catch (_: Exception) { return false }
    val host = uri.host?.lowercase() ?: return false
    if (host == "music.youtube.com" || !(host == "youtube.com" || host.endsWith(".youtube.com"))) return false
    return BROWSE_PATH.containsMatchIn(uri.path.orEmpty())
}
