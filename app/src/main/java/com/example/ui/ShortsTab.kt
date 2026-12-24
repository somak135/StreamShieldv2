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
 * The app's player (a video, a song or a download) as [ShortsPlayback] needs it: [playing] now,
 * and [goesOn]: it has something loaded that plays or would go on by itself (autoplay of the next
 * video, YouTube Music's next song), i.e. it was not paused by the person.
 */
data class ShortsPlayerNow(val playing: Boolean, val goesOn: Boolean = playing) {
    companion object {
        /** From the player's state: loaded and playing, or loaded and not paused by the person. */
        fun of(videoId: String, playing: Boolean, userPaused: Boolean): ShortsPlayerNow =
            ShortsPlayerNow(playing, videoId.isNotBlank() && (playing || !userPaused))
    }
}

/**
 * One thing plays at a time, as in the YouTube app. Two separate inputs:
 * - the Shorts tab coming into view ([update]'s `shown`: the tab tapped, a video minimized over
 *   it, a channel page closed): the app's player pauses if it plays or would go on by itself
 *   (its mini-player waits, paused, on the other tabs; a video that just ended does not autoplay
 *   the next one behind the Short), and a Short that played when the tab was left plays again;
 * - the app around it (`visible`: on screen, not in picture-in-picture, no Settings over it).
 *   Leaving pauses the Short; coming back plays it again only if it played when left and the
 *   player is not playing now. Coming back never pauses the player: a song started from the lock
 *   screen, the notification, a headset or a car while the app was away goes on, and so does a
 *   video expanded from picture-in-picture.
 * Shorts play only while both hold. Whichever starts last wins: the player started from the
 * notification or a headset pauses the Short, and a Short started pauses the player.
 */
class ShortsPlayback {
    private var shown = false
    private var visible = false
    /** The Short played when the tab was left (a new page starts by itself). */
    private var resumeOnReturn = false

    private val active get() = shown && visible

    /** The tab's page came into view or went ([shown]), or the app around it ([visible]). */
    fun update(shown: Boolean, visible: Boolean, player: ShortsPlayerNow, shortsPlaying: Boolean): List<ShortsCommand> {
        val wasActive = active
        val cameIntoView = shown && !this.shown
        this.shown = shown
        this.visible = visible
        return buildList {
            if (cameIntoView && player.goesOn) add(ShortsCommand.PAUSE_PLAYER)
            if (active && !wasActive) {
                if (resumeOnReturn && (cameIntoView || !player.playing)) add(ShortsCommand.PLAY_SHORTS)
                resumeOnReturn = false
            } else if (!active && wasActive) {
                resumeOnReturn = shortsPlaying
                add(ShortsCommand.PAUSE_SHORTS)
            }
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
