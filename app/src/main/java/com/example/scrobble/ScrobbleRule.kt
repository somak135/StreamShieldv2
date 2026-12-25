package com.example.scrobble

import org.json.JSONArray
import org.json.JSONObject

/** One play for ListenBrainz: a song played long enough ([ScrobbleRule.counts]). */
data class Listen(
    /** When the song started playing, in Unix seconds (ListenBrainz's `listened_at`). */
    val listenedAt: Long,
    val artist: String,
    val track: String,
    val durationSec: Int,
    /** Where it played: [ScrobbleRule.SERVICE_YOUTUBE_MUSIC], or "" for a downloaded song. */
    val service: String = ""
)

/**
 * A song as the listening log sees it (StreamShieldViewModel's play log): its title and channel
 * as the player shows them, whether it is a downloaded song and whether it is a Short.
 */
data class SongPlay(val title: String, val channel: String, val offline: Boolean, val short: Boolean)

/** ListenBrainz's `listen_type`s. */
enum class ListenType(val key: String) { SINGLE("single"), IMPORT("import"), PLAYING_NOW("playing_now") }

/**
 * Which plays go to ListenBrainz, and when one counts (the owner's decisions, 25 Dec 2026):
 * - songs only, so the public record stays right: songs on YouTube Music's page, and downloaded
 *   songs from YouTube Music's side of the app ([com.example.data.WebVideoState.isListenBrainzSong],
 *   [com.example.data.OfflineItemEntity.fromMusicTab]): downloaded in the Music tab; the up-next
 *   cache (YouTube Music's own queue, with the names it shows there, as a play on its page; a song
 *   whose title or artist the queue left blank, named from YouTube instead, only on an
 *   "Artist - Topic" channel: [com.example.offline.UpNextCache.named]); and smart downloads that
 *   are YouTube Music songs, those on YouTube's "Artist - Topic" channel ([isArtTrackChannel]: its
 *   Art Tracks, the songs YouTube Music plays, carry the song's own title; not "Various Artists -
 *   Topic", whose songs would go out under the artist "Various Artists"). Never videos played in
 *   the normal player (music videos included), never a music video downloaded there, never a music
 *   video a smart download picked (from the library's music, YouTube's related lists or a music
 *   channel's uploads; saved as "Artist - Song (Official Video)" by an artist's or label's
 *   channel): their YouTube title and channel are not a song's title and artist (the owner's
 *   decisions of 25 Dec 2026). Never Shorts;
 * - [MIN_DURATION_SEC] to [MAX_DURATION_SEC] long (DJ sets, podcasts and long mixes filed as
 *   music are left out);
 * - a play counts once half the song, or [CAP_SEC] (4 minutes), was really listened to,
 *   whichever comes first (ListenBrainz's own rule, as Last.fm's); seeks do not count
 *   (the listening log's `listened`);
 * - at most one listen per play; `listened_at` is when the play started;
 * - one play goes on when another player takes the same song over near where it was (downloaded
 *   songs standing in for YouTube Music, and back: [continues]); a song played again from the
 *   start after its end (repeat) is a new play, counted again after its own threshold
 *   ([repeats]; the design note's "a repeated song counts again after its own full threshold");
 * - the artist without YouTube's " - Topic"; the title as YouTube Music shows it (its page's
 *   player data; a download made in the Music tab keeps the names from there,
 *   [com.example.download.OfflineDownloader.keptNames]; a smart download carries YouTube's, as
 *   NewPipe reads them, which for an Art Track are the song's title and its artist's channel);
 * - sent: artist, title, start, length, `submission_client` "StreamShield" and, for songs played
 *   on YouTube Music, `music_service` "music.youtube.com". Never the YouTube link (`origin_url`),
 *   never a `recording_msid` (the server gives those out, clients do not send them).
 */
object ScrobbleRule {
    const val MIN_DURATION_SEC = 30
    const val MAX_DURATION_SEC = 15 * 60
    const val CAP_SEC = 4 * 60
    const val CLIENT = "StreamShield"
    const val SERVICE_YOUTUBE_MUSIC = "music.youtube.com"
    /** ListenBrainz refuses a `listened_at` before this (1 October 2002). */
    const val MIN_LISTENED_AT = 1_033_430_400L
    /** Titles and names are cut to this (a listen may be at most 10,240 bytes). */
    const val MAX_TEXT = 500

    /** A play of this kind and length may be sent at all. */
    fun eligible(song: Boolean, short: Boolean, durationSec: Int): Boolean =
        song && !short && durationSec in MIN_DURATION_SEC..MAX_DURATION_SEC

    /** Seconds of listening after which a song of [durationSec] counts: half of it, at most 4 minutes. */
    fun thresholdSec(durationSec: Int): Int = minOf((durationSec + 1) / 2, CAP_SEC)

    /** A play of a song of [durationSec] listened to for [listenedSec] counts as a listen. */
    fun counts(durationSec: Int, listenedSec: Int): Boolean =
        durationSec in MIN_DURATION_SEC..MAX_DURATION_SEC && listenedSec >= thresholdSec(durationSec)

    /** A new play of the same song this soon after its last report may continue that play. */
    const val CONTINUE_MS = 10 * 60_000L
    /** How far before / after the last reported place a continuing player may start (reports come every ~15 s). */
    const val CONTINUE_BACK_SEC = 5
    const val CONTINUE_AHEAD_SEC = 60
    /** A repeat goes from the song's last [REPEAT_EDGE_SEC] back to its first. */
    const val REPEAT_EDGE_SEC = 30

    /**
     * A play that starts at [positionSec] ([atMs]) continues the one before: the same song
     * ([sameSong]), taken over near where it was last reported ([lastPositionSec], [lastAtMs])
     * rather than started again from the beginning (songs always start at 0:00).
     */
    fun continues(sameSong: Boolean, lastPositionSec: Int, lastAtMs: Long, positionSec: Int, atMs: Long): Boolean =
        sameSong && positionSec > 0 &&
            positionSec >= lastPositionSec - CONTINUE_BACK_SEC && positionSec <= lastPositionSec + CONTINUE_AHEAD_SEC &&
            atMs - lastAtMs in 0..CONTINUE_MS

    /** The song went from its end back to its start ([lastPositionSec] → [positionSec]): played again. */
    fun repeats(lastPositionSec: Int, positionSec: Int, durationSec: Int): Boolean =
        durationSec > 0 && lastPositionSec >= durationSec - REPEAT_EDGE_SEC && positionSec in 0..REPEAT_EDGE_SEC &&
            lastPositionSec - positionSec >= durationSec / 2

    /** "Artist - Topic" (YouTube's channels for an artist's songs) is the artist. */
    fun cleanArtist(name: String): String = name.trim().replace(TOPIC_SUFFIX, "").trim()

    /** How the name of YouTube's channel for an artist's songs ends ("Artist - Topic"). */
    const val TOPIC_CHANNEL_END = " - Topic"

    /**
     * YouTube's Topic channel for compilations' songs: an Art Track there has the song's title, but
     * its "artist" would be "Various Artists", which is no artist for ListenBrainz.
     */
    const val VARIOUS_ARTISTS_CHANNEL = "Various Artists - Topic"

    /**
     * [channel] is YouTube's channel for one artist's songs ("Artist - Topic"), where its Art Tracks
     * are: the songs YouTube Music plays, titled with the song's own title, the channel naming the
     * artist. Not [VARIOUS_ARTISTS_CHANNEL]. A smart download is a song for ListenBrainz only then
     * (SmartDownloads when it is chosen, OfflineDownloader when it is saved under NewPipe's names),
     * and so is an up-next song whose names YouTube Music's queue did not give
     * ([com.example.offline.UpNextCache.named]). Exact, as YouTube names those channels; a music
     * video's channel (the artist's own, a label's, "ArtistVEVO") is not one. The same test in
     * SQL is [ART_TRACK_CHANNEL_SQL]: change the two together.
     */
    fun isArtTrackChannel(channel: String): Boolean =
        channel.endsWith(TOPIC_CHANNEL_END) && channel != VARIOUS_ARTISTS_CHANNEL

    /**
     * [isArtTrackChannel] in SQL, on `offline_items.channelName` (`GLOB` is exact and
     * case-sensitive, as [String.endsWith]), 1 or 0: [com.example.data.OfflineDao.markSmartSongs]
     * and MIGRATION_9_10 mark smart downloads with it.
     */
    const val ART_TRACK_CHANNEL_SQL =
        "(channelName GLOB '*$TOPIC_CHANNEL_END' AND channelName <> '$VARIOUS_ARTISTS_CHANNEL')"

    private val TOPIC_SUFFIX = Regex("(^|\\s)-\\s*Topic$")

    /**
     * The listen for a song titled [title] by [channel], started at [startedAtMs] (ms since 1970),
     * [durationSec] long; null when it has no title or artist, or started before ListenBrainz's
     * earliest date (a clock that was wrong).
     */
    fun listenOf(title: String, channel: String, startedAtMs: Long, durationSec: Int, offline: Boolean): Listen? {
        val track = title.trim().take(MAX_TEXT)
        val artist = cleanArtist(channel).take(MAX_TEXT)
        val at = startedAtMs / 1000
        if (track.isEmpty() || artist.isEmpty() || at < MIN_LISTENED_AT) return null
        return Listen(at, artist, track, durationSec, if (offline) "" else SERVICE_YOUTUBE_MUSIC)
    }

    /** One listen as ListenBrainz takes it; "playing now" has no `listened_at`. */
    fun listenJson(listen: Listen, type: ListenType): JSONObject {
        val info = JSONObject()
            .put("duration_ms", listen.durationSec * 1000L)
            .put("submission_client", CLIENT)
        if (listen.service.isNotEmpty()) info.put("music_service", listen.service)
        val metadata = JSONObject()
            .put("artist_name", listen.artist)
            .put("track_name", listen.track)
            .put("additional_info", info)
        val item = JSONObject()
        if (type != ListenType.PLAYING_NOW) item.put("listened_at", listen.listenedAt)
        return item.put("track_metadata", metadata)
    }

    /** The body of `POST /1/submit-listens`, oldest listen first. */
    fun submitBody(type: ListenType, listens: List<Listen>): String {
        val payload = JSONArray()
        listens.sortedBy { it.listenedAt }.forEach { payload.put(listenJson(it, type)) }
        return JSONObject().put("listen_type", type.key).put("payload", payload).toString()
    }

    /** [ListenType.SINGLE] for one listen, [ListenType.IMPORT] for several (sent later, in a batch). */
    fun typeFor(count: Int): ListenType = if (count == 1) ListenType.SINGLE else ListenType.IMPORT
}
