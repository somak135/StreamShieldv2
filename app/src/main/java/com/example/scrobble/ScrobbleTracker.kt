package com.example.scrobble

/**
 * ListenBrainz's side of the listening log (StreamShieldViewModel's play log consumer; one
 * thread): the play being counted, when it started (`listened_at`), the song as last reported
 * and how long it was really listened to. Apart from the log's own rows (one per player session,
 * for smart downloads and recommendations), because for ListenBrainz:
 * - a play goes on when another player takes the same song over near where it was
 *   ([ScrobbleRule.continues]: downloaded songs standing in for YouTube Music, and back), so a
 *   long song is not sent twice and a song split by the switch still counts, with its first start;
 * - a song played again from its start after its end (repeat-one) is a new play
 *   ([ScrobbleRule.repeats]), counted again after its own threshold.
 */
class ScrobbleTracker {
    /** When the play started, ms since 1970 (the listen's `listened_at`). */
    var startedAt = 0L
        private set
    /** The song as last reported; null when the play is not a song. */
    var song: SongPlay? = null
        private set
    /** Done with "Send what's playing now" for this play. */
    var announced = false
    /** Done with the listen for this play (kept for sending, or nothing to send). */
    var scrobbled = false

    private var videoId = ""
    private var listened = 0
    private var lastPosition = 0
    private var lastAt = 0L

    /** Seconds really listened to in this play (seeks and repeats left out). */
    val listenedSec: Int get() = listened

    /**
     * A player started [videoId] at [positionSec] ([atMs], ms since 1970). True when it continues
     * the play before (the same song, taken over near where it was): its start, listening and
     * listen are kept. Otherwise a new play starts, not announced or counted yet.
     */
    fun start(videoId: String, atMs: Long, positionSec: Int, song: SongPlay?): Boolean {
        // A song both times: the same video opened in the normal player, or downloaded there, is not a song.
        val sameSong = videoId == this.videoId && song != null && this.song != null
        val continues = ScrobbleRule.continues(sameSong, lastPosition, lastAt, positionSec, atMs)
        this.videoId = videoId
        lastPosition = positionSec
        lastAt = atMs
        if (continues) {
            this.song = song
        } else {
            startedAt = atMs
            listened = 0
            this.song = song
            scrobbled = false
            announced = false
        }
        return continues
    }

    /**
     * The current play is at [positionSec] of [durationSec] ([nowMs]). Steps of at most
     * [MAX_STEP_SEC] count as listening (a bigger jump is a seek); a jump from the end back to the
     * start begins a new play. True when the play now counts and its listen is still to be made.
     */
    fun progress(positionSec: Int, durationSec: Int, song: SongPlay?, nowMs: Long): Boolean {
        val step = positionSec - lastPosition
        if (step in 1..MAX_STEP_SEC) {
            listened += step
        } else if (ScrobbleRule.repeats(lastPosition, positionSec, durationSec)) {
            startedAt = nowMs - positionSec * 1000L
            listened = positionSec.coerceIn(0, MAX_STEP_SEC)
            scrobbled = false
            announced = false
        }
        lastPosition = positionSec
        lastAt = nowMs
        if (song != null) this.song = song
        val s = this.song ?: return false
        return !scrobbled && !s.short && ScrobbleRule.counts(durationSec, listened)
    }

    companion object {
        /** As the listening log: progress comes every ~15-20 s while playing. */
        const val MAX_STEP_SEC = 45
    }
}
