package com.example.ui

import com.example.data.FeedItemEntity

/**
 * The Shorts tab (the owner's request, December 2026): with "Hide Shorts" off, a fifth tab in the
 * middle of the bar (Home, Music, Shorts, Subscriptions, You; the owner's choice, the YouTube app
 * puts Shorts second) shows a feed of Shorts that keeps going as you swipe, YouTube's own Shorts
 * player (m.youtube.com/shorts) in a WebView of its own ([com.example.browser.ShortsPageController]),
 * made only when the tab is used. With "Hide Shorts" on, the tab is not there.
 */
object ShortsTab {
    /** YouTube's own Shorts feed (signed out: popular Shorts); the page picks the first one. */
    const val FEED_URL = "https://m.youtube.com/shorts"

    /** At most this many of the app's own Shorts go before YouTube's (shield.js takes 30). */
    const val QUEUE_MAX = 20

    /** Older subscription Shorts are not put first. */
    const val QUEUE_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

    /** Shorts remembered as seen (they are not put first again). */
    const val SEEN_MAX = 400

    /** The bottom tabs, left to right; Shorts is in the middle while [hideShorts] is off. */
    fun tabs(hideShorts: Boolean): List<AppTab> = AppTab.entries.filter { it != AppTab.SHORTS || !hideShorts }

    /**
     * The app's own Shorts for the start of the feed: Shorts from the subscriptions' feed that
     * were not seen in the tab nor disliked, newest first, from the last [QUEUE_MAX_AGE_MS].
     */
    fun startQueue(feed: List<FeedItemEntity>, seen: Set<String>, disliked: Set<String>, now: Long): List<String> =
        feed.asSequence()
            .filter { it.isShort && it.videoId !in seen && it.videoId !in disliked && now - it.publishedAt <= QUEUE_MAX_AGE_MS }
            .sortedByDescending { it.publishedAt }
            .map { it.videoId }
            .distinct()
            .take(QUEUE_MAX)
            .toList()

    /** Where the feed starts: [resumeId] (the Short left on), else the first of [queue], else YouTube's feed. */
    fun startUrl(queue: List<String>, resumeId: String? = null): String {
        val first = resumeId?.takeIf { SHORT_ID.matches(it) } ?: queue.firstOrNull()
        return if (first != null) "$FEED_URL/$first" else FEED_URL
    }

    /** A Short's page (m.youtube.com/shorts/<id>) or YouTube's Shorts feed (/shorts). */
    fun isShortsUrl(url: String): Boolean = SHORTS_PATH.containsMatchIn(url)

    /** The Short's id in a /shorts/<id> address, or null. */
    fun shortId(url: String): String? = SHORT_IN_URL.find(url)?.groupValues?.get(1)

    private val SHORT_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val SHORTS_PATH = Regex("^https?://(m\\.|www\\.)?youtube\\.com/shorts(/|$|\\?|#)")
    private val SHORT_IN_URL = Regex("^https?://(?:m\\.|www\\.)?youtube\\.com/shorts/([A-Za-z0-9_-]{11})")
}

/** What the app does to the Shorts page or to its player (videos, songs, downloads). */
enum class ShortsCommand { PLAY_SHORTS, PAUSE_SHORTS, PAUSE_PLAYER }

/**
 * One thing plays at a time, as in the YouTube app: the Shorts tab coming into view pauses a
 * video or song that plays (its mini-player waits, paused, on the other tabs), and Shorts play
 * only while the tab is in view (not behind a video, a page, Settings, in the background, with
 * the screen off or in picture-in-picture). A Short that played when the tab was left plays
 * again when it comes back; one paused stays paused. Whichever starts last wins: the player
 * started from the notification or a headset pauses the Short, and the reverse.
 */
class ShortsPlayback {
    private var active = false
    /** The Short played when the tab was left (a new page starts by itself). */
    private var resumeOnReturn = false

    /** The tab came into view ([active]) or went out of it. */
    fun onActiveChanged(active: Boolean, playerPlaying: Boolean, shortsPlaying: Boolean): List<ShortsCommand> {
        if (active == this.active) return emptyList()
        this.active = active
        return if (active) {
            buildList {
                if (playerPlaying) add(ShortsCommand.PAUSE_PLAYER)
                if (resumeOnReturn) add(ShortsCommand.PLAY_SHORTS)
            }
        } else {
            resumeOnReturn = shortsPlaying
            listOf(ShortsCommand.PAUSE_SHORTS)
        }
    }

    /** The app's player started playing (a video, a song, a download). */
    fun onPlayerStarted(): List<ShortsCommand> =
        if (active) listOf(ShortsCommand.PAUSE_SHORTS) else emptyList()

    /** A Short started playing (a tap on it, a swipe; out of view only by mistake: paused again). */
    fun onShortsStarted(playerPlaying: Boolean): List<ShortsCommand> = when {
        !active -> listOf(ShortsCommand.PAUSE_SHORTS)
        playerPlaying -> listOf(ShortsCommand.PAUSE_PLAYER)
        else -> emptyList()
    }

    /** The Shorts page was let go (a new one starts by itself). */
    fun onReleased() {
        resumeOnReturn = false
    }
}
