package com.example.widget

import android.content.Context

/**
 * What the home-screen music widget shows: the last song played (songs only: YouTube Music's
 * page and downloaded songs) and whether it plays. Written by the app when the song or its play
 * state changes; [updatedAt] and [pid] say which process wrote it, so a state left by a process
 * that has died (swiped away, killed) is not shown as playing ([MusicWidgetRule.aliveHere]).
 */
data class MusicWidgetState(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    /** The downloaded song's item id; "" for a song on YouTube Music. */
    val offlineId: String = "",
    val playing: Boolean = false,
    /** Commands can reach the player (the playback service holds this song). */
    val live: Boolean = false,
    /** When this was written (ms since 1970). */
    val updatedAt: Long = 0L,
    /** The process that wrote it. */
    val pid: Int = 0
) {
    val hasSong: Boolean get() = videoId.isNotBlank()

    /** Same song and play state (what decides whether the widget is drawn again). */
    fun sameAs(other: MusicWidgetState): Boolean =
        videoId == other.videoId && title == other.title && artist == other.artist && offlineId == other.offlineId &&
            playing == other.playing && live == other.live
}

/**
 * [MusicWidgetState] in a small SharedPreferences file of its own ([FILE]), left out of backups
 * (a widget's last song means nothing on another phone).
 */
class MusicWidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(): MusicWidgetState = MusicWidgetState(
        videoId = prefs.getString(VIDEO, "").orEmpty(),
        title = prefs.getString(TITLE, "").orEmpty(),
        artist = prefs.getString(ARTIST, "").orEmpty(),
        offlineId = prefs.getString(OFFLINE, "").orEmpty(),
        playing = prefs.getBoolean(PLAYING, false),
        live = prefs.getBoolean(LIVE, false),
        updatedAt = prefs.getLong(AT, 0L),
        pid = prefs.getInt(PID, 0)
    )

    /** [now]: written at once (the process may end right after: a swipe from Recents). */
    fun write(state: MusicWidgetState, now: Boolean = false) {
        val edit = prefs.edit()
            .putString(VIDEO, state.videoId)
            .putString(TITLE, state.title)
            .putString(ARTIST, state.artist)
            .putString(OFFLINE, state.offlineId)
            .putBoolean(PLAYING, state.playing)
            .putBoolean(LIVE, state.live)
            .putLong(AT, state.updatedAt)
            .putInt(PID, state.pid)
        if (now) edit.commit() else edit.apply()
    }

    companion object {
        /** Excluded in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "music_widget"
        private const val VIDEO = "video"
        private const val TITLE = "title"
        private const val ARTIST = "artist"
        private const val OFFLINE = "offline"
        private const val PLAYING = "playing"
        private const val LIVE = "live"
        private const val AT = "at"
        private const val PID = "pid"
    }
}

/**
 * How the widget looks for a [MusicWidgetState] (the owner's decisions, 25 Dec 2026): songs only;
 * previous / play-pause / next while the app's player holds the song; when the app was swiped
 * away or ended, the last song with Play, which opens the app and plays it, and previous / next
 * dimmed; before any song, a line saying songs show here.
 */
object MusicWidgetRule {
    const val EMPTY_TITLE = "No song yet"
    const val EMPTY_SUBTITLE = "Songs you play in StreamShield show here"

    data class Look(
        val title: String,
        val subtitle: String,
        val hasSong: Boolean,
        /** The buttons reach a player now: previous and next work, play/pause goes to it. */
        val live: Boolean,
        /** Shows Pause (else Play). */
        val playing: Boolean,
        /** The song whose picture is shown ("" for none). */
        val artKey: String
    )

    /**
     * [state] was written by this process since it started ([pid], [processStartedAt] in ms
     * since 1970), so its player may still be there. A state from a process that has died is
     * never "playing" (nothing tells the widget when a process is killed).
     */
    fun aliveHere(state: MusicWidgetState, pid: Int, processStartedAt: Long): Boolean =
        state.pid == pid && state.updatedAt >= processStartedAt

    /** The artist shown for a song on [channel]: "Artist - Topic" (YouTube's channel for an artist's songs) is "Artist". */
    fun artistOf(channel: String): String = channel.trim().replace(TOPIC_SUFFIX, "").trim()

    private val TOPIC_SUFFIX = Regex("(^|\\s)-\\s*Topic$")

    /**
     * [alive]: [aliveHere]; [serviceRunning]: the playback service runs in this process;
     * [playersHere]: the app's players listen for commands in this process. Android stops a
     * paused song's service about a minute after the app went to the background (it is no longer
     * in the foreground then), while the app and its players are still there: the buttons still
     * reach them (Play starts the service again, MusicWidget.onButton), so the widget stays live.
     */
    fun look(state: MusicWidgetState, alive: Boolean, serviceRunning: Boolean, playersHere: Boolean = false): Look {
        if (!state.hasSong) return Look(EMPTY_TITLE, EMPTY_SUBTITLE, hasSong = false, live = false, playing = false, artKey = "")
        val live = state.live && alive && (serviceRunning || playersHere)
        return Look(
            title = state.title.ifBlank { "Song" },
            subtitle = state.artist,
            hasSong = true,
            live = live,
            playing = live && state.playing,
            artKey = state.videoId
        )
    }
}
