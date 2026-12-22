package com.example.data

/**
 * Sleep protection, as agreed (November 2026), for YouTube, YouTube Music and downloaded songs:
 *
 * - Sleep timer: playback pauses after the chosen minutes, or when the video / song playing when
 *   it was set ends (the next one starting counts as its end).
 * - "Still watching?": when nothing in the app was touched for the chosen time
 *   ([STILL_WATCHING_CHOICES]: off, 30 min, 45 min (the default), 1 h, 1 h 30 min, 2 h; chosen by
 *   the owner, December 2026) and something is playing, the app asks (time spent paused counts
 *   too). Keys in the app and the notification, lock-screen, headset and PiP buttons count as
 *   touches. Without an answer, and without any touch since it asked, playback pauses after
 *   [ANSWER_MS]. With the screen off, in another app or in PiP the question cannot be seen, so
 *   playback simply pauses a minute after the chosen time.
 *
 * All times are elapsed realtime (ms).
 */
object SleepRule {
    const val ANSWER_MS = 60_000L
    const val MINUTE_MS = 60_000L

    /** "Still watching?" choices in minutes, 0 = off (Settings → Playback). */
    val STILL_WATCHING_CHOICES = listOf(0, 30, 45, 60, 90, 120)

    /** Until a choice is made (the agreed 45 min). */
    const val STILL_WATCHING_DEFAULT_MIN = 45

    /** The shortest time kept from a backup edited by hand: a few minutes would ask all the time. */
    const val STILL_WATCHING_SHORTEST_MIN = 15

    /** A stored or restored "Still watching?" time: off (0 or less), else at least 15 minutes. */
    fun clampStillWatching(minutes: Int): Int =
        if (minutes <= 0) 0 else minutes.coerceAtLeast(STILL_WATCHING_SHORTEST_MIN)

    /** Time to ask "Still watching?": on, playing, not asking yet, and no activity for [minutes]. */
    fun shouldAsk(now: Long, lastActivityAt: Long, minutes: Int, playing: Boolean, asking: Boolean): Boolean =
        minutes > 0 && playing && !asking && now - lastActivityAt >= minutes * MINUTE_MS

    /** The question's time is up: pause unless someone touched the app after it was asked. */
    fun pauseUnanswered(now: Long, deadline: Long, askedAt: Long, lastActivityAt: Long): Boolean =
        deadline > 0 && now >= deadline && lastActivityAt <= askedAt

    /** The minutes left on a timer ending at [endsAt], rounded up (at least 1). */
    fun minutesLeft(now: Long, endsAt: Long): Int =
        (((endsAt - now).coerceAtLeast(0L) + MINUTE_MS - 1) / MINUTE_MS).toInt().coerceAtLeast(1)

    /** An end-of-video timer set for [timerVideoId] is due: it ended, or another one is playing. */
    fun endReached(timerVideoId: String, videoId: String, ended: Boolean): Boolean =
        timerVideoId.isNotBlank() && videoId.isNotBlank() && (videoId != timerVideoId || ended)
}
