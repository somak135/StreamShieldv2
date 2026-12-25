package com.example.ui

import com.example.data.ShieldPreferencesState
import com.example.data.WebVideoState
import com.example.lyrics.LyricsPlayer
import com.example.lyrics.LyricsSong

/** Which songs have a Lyrics button, and what is looked up for them. */
object LyricsAvailability {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /**
     * The Lyrics button: a song in YouTube Music's page (the Music tab) or a downloaded song
     * (the player for downloads), while "Synced lyrics" is on. Videos on m.youtube.com have none.
     */
    fun canOpen(video: WebVideoState, source: PlaybackSource, prefs: ShieldPreferencesState): Boolean =
        prefs.syncedLyrics && VIDEO_ID.matches(video.videoId) &&
            if (source == PlaybackSource.OFFLINE) video.isMusic else video.isMusicPage

    /**
     * The song to look up, and which player it plays in. Null while its details are not known
     * yet: on YouTube Music the address changes before the new song's player data has come (its
     * length is 0 until then), and the old song's title must not be looked up under the new id.
     */
    fun songOf(video: WebVideoState, source: PlaybackSource): Pair<LyricsSong?, LyricsPlayer> {
        val player = if (source == PlaybackSource.OFFLINE) LyricsPlayer.OFFLINE else LyricsPlayer.WEB
        if (!VIDEO_ID.matches(video.videoId) || video.title.isBlank()) return null to player
        val song = when (player) {
            LyricsPlayer.OFFLINE -> if (video.isMusic) LyricsSong(video.videoId, video.title, video.channel, video.lengthSec.takeIf { it > 0 } ?: video.durationSec) else null
            LyricsPlayer.WEB -> if (video.isMusicPage && video.lengthSec > 0) LyricsSong(video.videoId, video.title, video.channel, video.lengthSec) else null
        }
        return song to player
    }
}
