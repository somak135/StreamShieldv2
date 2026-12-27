package com.example.service

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Which picture is a song's cover on the lock screen, in the media notification and in the music
 * widget ([SongCover]), and which part of it (the owner's request of 26 Dec 2026: "add song's
 * cover to lock screen player and notification"). Pure, so it is tested without Android.
 *
 * Sources, tried in this order until one loads:
 * 1. the page's artwork ([WebVideoState.artUrl], from the player response's thumbnails, the one
 *    nearest [WANT_PX]): YouTube Music gives songs (`MUSIC_VIDEO_TYPE_ATV`) a square album cover
 *    up to 544 px and music videos 16:9 pictures up to 853x480 (checked on the emulator, 26 Dec
 *    2026). Only addresses on YouTube's picture servers ([pageArtAllowed]) are taken.
 * 2. a downloaded song's saved picture (works offline; YouTube's 320x180 `mqdefault`).
 * 3. YouTube's `hqdefault` thumbnail by video id (480x360 with bars; Coil's disk cache when
 *    offline), as the widget always loaded.
 *
 * The cover is the whole picture when it is square, else the square in the middle of its 16:9
 * part ([cropRect]; YouTube shows songs as 16:9 videos with the cover in the middle).
 */
object CoverRule {
    /** The page picks the artwork whose shorter side is nearest this, from above. */
    const val WANT_PX = 480

    /** How good a request's best source is: a better one for the same song may replace a cover. */
    const val RANK_YOUTUBE = 0
    const val RANK_DOWNLOAD = 1
    const val RANK_PAGE = 2

    /** A cover to load for [videoId]: [sources] best first (addresses, or a file's absolute path). */
    data class Request(val videoId: String, val sources: List<String>, val rank: Int)

    /**
     * What the app tells the playback service about the cover: the song's [videoId] ("" for a
     * video or nothing: no cover), the page's artwork and the download's saved picture (its path).
     */
    data class Spec(val videoId: String = "", val pageArt: String = "", val savedFile: String? = null) {
        /** For the app's "has anything changed" check. */
        val key: String get() = if (videoId.isEmpty()) "" else "$videoId|$pageArt|${savedFile.orEmpty()}"

        companion object {
            val NONE = Spec()
        }
    }

    /** The square taken from a picture: [left], [top] and its [side] in source pixels. */
    data class Square(val left: Int, val top: Int, val side: Int)

    private val PAGE_ART_HOSTS = listOf(".ytimg.com", ".googleusercontent.com", ".ggpht.com")

    fun youtubeThumbnail(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    /**
     * An https address on YouTube's picture servers (the page could name anything). The host is
     * the one OkHttp (Coil's fetcher) would connect to: it also ends a host at `\` and `#`.
     */
    fun pageArtAllowed(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val parsed = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return false
        val host = parsed.host.lowercase()
        return PAGE_ART_HOSTS.any { host.endsWith(it) }
    }

    /**
     * The request for [videoId]: the page's [pageArt] (if allowed), the download's [savedFile]
     * (its path, or null when it is not a download) and YouTube's thumbnail. Null for no song.
     */
    fun request(videoId: String, pageArt: String, savedFile: String?): Request? {
        if (videoId.isBlank()) return null
        val art = pageArt.takeIf { pageArtAllowed(it) }
        val sources = listOfNotNull(art, savedFile?.takeIf { it.isNotBlank() }, youtubeThumbnail(videoId))
        val rank = when {
            art != null -> RANK_PAGE
            !savedFile.isNullOrBlank() -> RANK_DOWNLOAD
            else -> RANK_YOUTUBE
        }
        return Request(videoId, sources, rank)
    }

    /**
     * The cover's square in a [width] x [height] picture: all of a square picture (within 2 %),
     * else the square in the middle of its 16:9 part (hqdefault has black bars above and below).
     */
    fun cropRect(width: Int, height: Int): Square {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val longer = maxOf(w, h)
        val side = if ((longer - minOf(w, h)) * 50 <= longer) {
            minOf(w, h)
        } else {
            minOf(minOf(h, (w * 9 + 8) / 16), w).coerceAtLeast(1)
        }
        return Square((w - side) / 2, (h - side) / 2, side)
    }

    /** The cover's size in pixels: the square's own, at most [maxPx] (never enlarged). */
    fun outputSide(squareSide: Int, maxPx: Int): Int = squareSide.coerceIn(1, maxPx)

    /**
     * Whether a finished load may be kept: it is for the song wanted last ([wantedId]) and better
     * than the cover kept for that song ([keptId], [keptRank]). A slower load of the song before
     * never replaces the current song's cover, and a plain thumbnail arriving after the page's
     * artwork does not replace it.
     */
    fun keeps(loadedId: String, loadedRank: Int, wantedId: String, keptId: String?, keptRank: Int): Boolean {
        if (loadedId != wantedId) return false
        return keptId != loadedId || loadedRank > keptRank
    }

    /**
     * Whether a request starts a load: not when this song's cover is already kept at least as
     * good, nor when a load of it at least as good was tried already (a failure is not retried:
     * the widget asks at every drawing).
     */
    fun starts(request: Request, keptId: String?, keptRank: Int, triedId: String?, triedRank: Int): Boolean {
        if (keptId == request.videoId && keptRank >= request.rank) return false
        if (triedId == request.videoId && triedRank >= request.rank) return false
        return true
    }
}
