package com.example.offline

import com.example.data.NetworkKind

/**
 * When "Keep next songs ready" saves songs, and how many (the owner's "music data saver", 27 Dec
 * 2026):
 * - only once the song playing has played [LISTEN_FIRST_MS] (30 s of actual playing, pauses not
 *   counted), so skipping through songs saves nothing;
 * - [UpNextCache.WINDOW] (4) songs ahead on Wi-Fi, [MOBILE_AHEAD] (3) on mobile data (the owner:
 *   "keep the count 3"). Songs already saved further ahead stay (a move from Wi-Fi to mobile data
 *   deletes nothing it already fetched); only fetching stops at 3. A 4th song still being fetched
 *   at the move stops, and its bytes are kept: its fetch goes on from them later (back on Wi-Fi,
 *   or once it is 3 ahead), so nothing fetched is fetched twice.
 */
object UpNextRule {
    const val LISTEN_FIRST_MS = 30_000L
    const val MOBILE_AHEAD = 3

    /** How many of the next songs are fetched on [kind]. */
    fun ahead(kind: NetworkKind): Int = if (kind == NetworkKind.MOBILE) MOBILE_AHEAD else UpNextCache.WINDOW

    /** Saving may start: the song playing has played long enough. */
    fun listenedEnough(heardMs: Long): Boolean = heardMs >= LISTEN_FIRST_MS
}

/**
 * How long the song playing has actually played (ms), from the players' state reports, which come
 * only when something changes: a play is counted up to now while it lasts. A new song starts at 0.
 * Main thread only.
 */
class ListenClock {
    private var id = ""
    private var heard = 0L
    private var playing = false
    private var playingSince = 0L

    /** A state report: [videoId] is playing or not at [now] (ms). */
    fun note(videoId: String, playing: Boolean, now: Long) {
        if (videoId.isBlank()) return
        if (videoId != id) {
            id = videoId
            heard = 0L
            this.playing = playing
            playingSince = now
            return
        }
        if (playing && !this.playing) {
            playingSince = now
        } else if (!playing && this.playing) {
            heard += (now - playingSince).coerceAtLeast(0L)
        }
        this.playing = playing
    }

    /**
     * Another player took over at [now] (a video on the page, the user's own download): the song
     * no longer plays, whatever it last reported (it may never report its pause). Its time so far
     * is kept, and it counts again from its next "playing".
     */
    fun stop(now: Long) {
        if (playing) heard += (now - playingSince).coerceAtLeast(0L)
        playing = false
    }

    /** How long [videoId] has played by [now]; 0 for any other song. */
    fun heardMs(videoId: String, now: Long): Long {
        if (videoId.isBlank() || videoId != id) return 0L
        return heard + if (playing) (now - playingSince).coerceAtLeast(0L) else 0L
    }
}
