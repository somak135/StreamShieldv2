package com.example.offline

/** A song that plays without a connection: in the up-next cache, or a smart or own download. */
data class LocalSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val channelId: String,
    val durationSec: Int,
    /** In the up-next cache (else a smart or own download). */
    val cached: Boolean,
    /** Rank at the last smart-download refresh (lower is better); [Int.MAX_VALUE] for others. */
    val smartRank: Int = Int.MAX_VALUE
) {
    val artistKey: String get() = artistKeyOf(artist, channelId)
}

/** "Artist - Topic" and "artist" are the same artist; else the channel id. */
fun artistKeyOf(artist: String, channelId: String): String =
    artist.trim().removeSuffix(" - Topic").trim().lowercase().ifBlank { channelId }

/** Why the app switched to downloaded songs. */
enum class FallbackTrigger { NONE, NO_CONNECTION, NOT_STARTING, STALLED }

/**
 * Where YouTube Music starts again when the user taps Play or Next while downloaded songs stand
 * in and the connection is back ([FallbackRule.userReturn]): [startSec] into [videoId];
 * [inQueue]: the song is in YouTube Music's queue from the switch (its list goes along).
 */
data class ReturnTarget(val videoId: String, val startSec: Int, val inQueue: Boolean)

/** What the online player (YouTube Music) is doing, as the switch needs it. */
data class WebSnapshot(
    val isMusicPage: Boolean,
    val isPlaying: Boolean,
    /** Paused by the user (page controls or the app's buttons). */
    val userPaused: Boolean,
    /** Waiting for data since (ms since 1970), 0 if not. */
    val stallAt: Long
)

/**
 * When the connection is gone, YouTube Music's songs are replaced by downloaded ones, as agreed:
 *
 * Switch (only on YouTube Music, not after the user paused, at most once per song):
 * - a song ended (or the next one is not playing) and Android reports no working internet: after
 *   [END_OFFLINE_MS];
 * - the next song has not started [START_TIMEOUT_MS] after the previous one stopped;
 * - the song is waiting for data for [STALL_ONLINE_MS] ([STALL_OFFLINE_MS] with no internet).
 *
 * Order of the downloaded songs: the songs after the current one in YouTube Music's queue that
 * are available (its own order); then songs YouTube lists with the current one (its Up next and
 * related lists); then songs by the current song's artist; then smart downloads by rank, then
 * the other downloads. Songs played in the last [RECENT_HOURS] hours are left out of the last
 * three groups. A stalled song that is in the cache continues first, from where it was.
 *
 * Back to YouTube Music: once the connection has worked for [RETURN_STABLE_MS] (and at least
 * that long after the switch), the downloaded song that is playing finishes, then YouTube Music
 * continues its queue after the last of its songs that played. If the switch happened while
 * Android still reported a connection (a weak signal), the connection must have dropped and come
 * back since, or [RETURN_WEAK_MS] have passed, so the app does not go back and forth.
 *
 * Meanwhile YouTube Music's page stays on its song (shield.js holds it: paused, its queue does
 * not move on), and its song screen is never shown over the downloaded song ([coversSongScreen]).
 * A tap on Play or Next once the connection is back ([userMayReturn]) goes back at once
 * ([userReturn]), without the 20 s waits above; they are for going back by itself.
 */
object FallbackRule {
    const val END_OFFLINE_MS = 1_500L
    const val START_TIMEOUT_MS = 10_000L
    const val STALL_ONLINE_MS = 10_000L
    const val STALL_OFFLINE_MS = 5_000L
    const val RETURN_STABLE_MS = 20_000L
    const val RETURN_WEAK_MS = 5 * 60_000L
    const val RECENT_HOURS = 2
    const val MAX_SONGS = 40

    /**
     * [notPlayingSince]: when YouTube Music stopped playing while playback was expected (ms since
     * 1970, 0 if it plays or nothing is expected). [now] in the same clock.
     */
    fun trigger(now: Long, online: Boolean, web: WebSnapshot, notPlayingSince: Long): FallbackTrigger {
        if (!web.isMusicPage || web.userPaused) return FallbackTrigger.NONE
        if (web.isPlaying) {
            if (web.stallAt <= 0) return FallbackTrigger.NONE
            val limit = if (online) STALL_ONLINE_MS else STALL_OFFLINE_MS
            return if (now - web.stallAt >= limit) FallbackTrigger.STALLED else FallbackTrigger.NONE
        }
        if (notPlayingSince <= 0) return FallbackTrigger.NONE
        val waited = now - notPlayingSince
        return when {
            !online && waited >= END_OFFLINE_MS -> FallbackTrigger.NO_CONNECTION
            waited >= START_TIMEOUT_MS -> FallbackTrigger.NOT_STARTING
            else -> FallbackTrigger.NONE
        }
    }

    /**
     * Downloaded songs to play after [currentId] (see the rule). [queueAfter]: YouTube Music's
     * queue after the current song, in order; [listedWith]: songs YouTube lists with it;
     * [recentlyPlayed]: played in the last [RECENT_HOURS] hours.
     */
    fun order(
        currentId: String,
        currentArtistKey: String,
        queueAfter: List<String>,
        listedWith: Set<String>,
        available: List<LocalSong>,
        recentlyPlayed: Set<String>,
        max: Int = MAX_SONGS
    ): List<LocalSong> {
        val byId = LinkedHashMap<String, LocalSong>()
        // One entry per song; a cached copy and a download of the same song are the same song.
        for (s in available) if (s.videoId !in byId || (!s.cached && byId.getValue(s.videoId).cached)) byId[s.videoId] = s
        byId.remove(currentId)
        val out = LinkedHashMap<String, LocalSong>()
        fun add(s: LocalSong) {
            if (out.size < max) out.putIfAbsent(s.videoId, s)
        }
        queueAfter.forEach { id -> byId[id]?.let(::add) }
        val rest = byId.values.filter { it.videoId !in recentlyPlayed }
        rest.filter { it.videoId in listedWith }.forEach(::add)
        if (currentArtistKey.isNotBlank()) rest.filter { it.artistKey == currentArtistKey }.forEach(::add)
        rest.sortedWith(compareBy<LocalSong> { it.smartRank }.thenBy { it.title.lowercase() }).forEach(::add)
        return out.values.toList()
    }

    /**
     * Whether YouTube Music may take over again (after the downloaded song that is playing).
     * [onlineChangedAt]: when [online] last changed; [startedAt]: when the switch happened; all
     * in the same clock as [now].
     */
    fun mayReturn(now: Long, online: Boolean, onlineChangedAt: Long, startedAt: Long): Boolean {
        if (!online || now - onlineChangedAt < RETURN_STABLE_MS || now - startedAt < RETURN_STABLE_MS) return false
        return onlineChangedAt > startedAt || now - startedAt >= RETURN_WEAK_MS
    }

    /**
     * Whether a tap on Play or Next goes back to YouTube Music at once ([userReturn]): only when
     * the connection is back, that is Android reports one and it was gone at the switch
     * ([offlineAtSwitch]) or dropped and came back since. A switch on a weak signal (Android
     * reporting a connection all along) leaves the taps to the downloads player, as YouTube Music
     * was just failing there, until [RETURN_WEAK_MS] have passed (as [mayReturn]). Same clock for
     * [now], [onlineChangedAt] and [startedAt]; none of [mayReturn]'s 20 s waits.
     */
    fun userMayReturn(now: Long, online: Boolean, onlineChangedAt: Long, startedAt: Long, offlineAtSwitch: Boolean): Boolean =
        online && (offlineAtSwitch || onlineChangedAt > startedAt || now - startedAt >= RETURN_WEAK_MS)

    /**
     * YouTube Music not playing [videoId] while the switch to downloaded songs should watch it
     * (the timer behind [trigger]'s "not starting"): a song it moved on to that has not started
     * ([positionSec] <= 1), a song that ended while autoplay goes on ([autoplayGoesOn]), or the
     * song the user just went back to at a tap ([returningTo]), wherever it starts. A song paused
     * in the middle (a call, another app's sound) is left alone. [lastPlayedId]: the last song
     * YouTube Music played.
     */
    fun expectsPlayback(
        videoId: String,
        lastPlayedId: String,
        positionSec: Int,
        reachedEnd: Boolean,
        autoplayGoesOn: Boolean,
        returningTo: String
    ): Boolean = when {
        returningTo.isNotBlank() && videoId == returningTo -> true
        videoId != lastPlayedId -> positionSec <= 1
        reachedEnd -> autoplayGoesOn
        else -> false
    }

    /**
     * At the switch: YouTube Music's song screen was what the user saw (the player open full
     * size, or YouTube Music's page in the Music tab on a song's page). It would go on showing
     * the song the page was held at, so the downloads player covers it, showing the song that
     * plays.
     */
    fun coversSongScreen(playerExpanded: Boolean, musicTab: Boolean, musicPageShown: Boolean, songPage: Boolean): Boolean =
        playerExpanded || (musicTab && musicPageShown && songPage)

    /** A song this close to its end (ms) is not resumed on YouTube Music: the next one plays. */
    const val RESUME_END_MARGIN_MS = 5_000L

    /**
     * The user tapped Play ([next] false) or Next while downloaded songs stand in, and the
     * connection works again: where YouTube Music starts, at once. Play: the downloaded song that
     * was playing ([currentId]), at [positionMs] (whole seconds), unless it ended or is within
     * [RESUME_END_MARGIN_MS] of its end ([durationMs], 0 if not known); then, and for Next, the
     * first song of YouTube Music's [queue] after the last one that played ([played], with the
     * current one). null: nothing to go back to (the offline player handles the tap as before).
     */
    fun userReturn(
        next: Boolean,
        currentId: String,
        positionMs: Long,
        durationMs: Long,
        ended: Boolean,
        queue: List<String>,
        played: Collection<String>
    ): ReturnTarget? {
        val nearEnd = durationMs > 0 && positionMs >= durationMs - RESUME_END_MARGIN_MS
        if (!next && currentId.isNotBlank() && !ended && !nearEnd) {
            return ReturnTarget(currentId, (positionMs.coerceAtLeast(0L) / 1000L).toInt(), currentId in queue)
        }
        val id = queue.getOrNull(resumeIndex(queue, played + currentId)) ?: return null
        return ReturnTarget(id, 0, true)
    }

    /** Where YouTube Music continues: the first queue song after the last one that played. */
    fun resumeIndex(queue: List<String>, played: Collection<String>): Int {
        val last = played.maxOfOrNull { queue.indexOf(it) } ?: -1
        return last + 1
    }
}
