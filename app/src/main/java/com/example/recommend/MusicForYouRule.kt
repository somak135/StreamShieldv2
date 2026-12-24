package com.example.recommend

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Where a music "For you" song came from: YouTube Music's queue after a song (from the page), a
 * fetched radio or "You might also like" list, uploads of artists you listen to, uploads of
 * similar artists.
 */
enum class MusicSource { UP_NEXT, RELATED, ARTIST, SIMILAR_ARTIST }

/** A candidate song. 0 / "" = unknown. */
data class MusicSong(
    val videoId: String,
    val title: String,
    /** Artist (or channel) name as YouTube shows it. */
    val artist: String,
    val channelId: String,
    val durationSec: Int,
    val viewCount: Long,
    /** Upload time (ms), when known (artist uploads). */
    val publishedAt: Long,
    val isShort: Boolean,
    val source: MusicSource
) {
    val artistKey: String get() = MusicForYouRule.artistKey(artist, channelId)
}

/** A song played in the app (or saved to a playlist), as the rule sees it. */
data class SongPlay(
    val videoId: String,
    val channelId: String,
    val artist: String,
    /** Part of the song listened to, 0..1. */
    val listenedFraction: Float,
    val lastPlayedAt: Long,
    val playCount: Int,
    val liked: Boolean,
    val saved: Boolean
) {
    val artistKey: String get() = MusicForYouRule.artistKey(artist, channelId)
}

/** The candidate songs, by source (see [MusicForYouRule]). */
data class MusicCandidates(
    /** Seed song id -> YouTube Music's queue after it. */
    val upNext: Map<String, List<MusicSong>> = emptyMap(),
    /** Seed song id -> its radio and "You might also like" songs (fetched). */
    val related: Map<String, List<MusicSong>> = emptyMap(),
    /** Recent uploads of the artists listened to most. */
    val artistUploads: List<MusicSong> = emptyList(),
    /** Recent uploads of similar artists ([MusicForYouRule.similarArtists]). */
    val similarUploads: List<MusicSong> = emptyList()
)

/** What the user did, as the rule needs it. */
data class MusicSignals(
    val plays: List<SongPlay>,
    /** Artist key -> when each of the artist's songs was disliked (ms). */
    val dislikedArtists: Map<String, List<Long>> = emptyMap(),
    /** Artist key -> when each of the artist's songs was marked "Not interested" (ms). */
    val notInterestedArtists: Map<String, List<Long>> = emptyMap(),
    /** Artist key -> number of the artist's songs skipped at once ([ForYouRule.isQuickExit]). */
    val skippedArtists: Map<String, Int> = emptyMap(),
    val impressions: Map<String, Impression> = emptyMap(),
    /** "Not interested", disliked, skipped at once. */
    val excludedIds: Set<String> = emptySet(),
    val hiddenChannels: Set<String> = emptySet()
)

/** A candidate with its score (after the impression discount). */
data class ScoredSong(
    val song: MusicSong,
    val score: Double,
    val sources: Set<MusicSource>,
    val impressions: Int,
    /** The numbers the score was made of (logged with what the tab shows, for learning). */
    val features: Map<String, Double> = emptyMap(),
    /** The interest it belongs to (0 = the strongest; -1 = none). */
    val interest: Int = -1,
    /** By an artist never listened to. */
    val newArtist: Boolean = false
)

/** Scored candidates and each interest's share of the places. */
data class RankedSongs(val songs: List<ScoredSong>, val shares: Map<Int, Double>)

/**
 * The Music tab's "For you" rule (songs), as agreed (version 6, December 2026: skips, the plays
 * read and what the learning counts; version 5 earlier in December; version 1 was agreed in
 * November). It follows Home's rule ([ForYouRule], version 7) with music sources:
 *
 * Listened fraction: the time actually played (all plays added up, seeks not counted, other
 * devices' included) divided by the length; for songs played before the app logged plays, the
 * furthest point reached. As Home's, this phone's plays are read for the last 90 days: for a song
 * first played before then, the larger of that time and the furthest point reached.
 *
 * Seeds: songs played in the app in the last 60 days for at least half their length, liked or
 * saved; strength = (listened fraction x clock x (1 + ln(play count)) + 1 if liked + 0.5 if
 * saved), where clock = half of 0.5^(days ago / 2) plus half of 0.5^(days ago / 45), x 1.5 if
 * played in the last 3 hours. The 30 strongest form the seed pool. With fewer than 3 seeds (a new
 * listener), the first songs of YouTube Music's own home (signed out; when it shows fewer than 6
 * songs, then the first songs of its first 2 playlists, taking turns) fill the pool up to 6, at
 * strength 1 (0.5 next to songs of your own).
 *
 * Skipped at once: songs played in the last 30 days for less than 30 seconds and less than a
 * quarter, neither liked nor saved (as Home's quick exits); not a song first played before the 90
 * days of plays read, nor one whose play was interrupted (a call or another app's sound, or it
 * stopped by itself with the screen off; a skip from the lock screen is a skip) or stalled in its
 * first 30 seconds (version 6, [PlayInterruptions]).
 *
 * Candidates: A. YouTube Music's queue ("Up next") after a seed song, kept from the page when the
 * song was played (its radio, album or playlist; no requests to YouTube); B. YouTube Music's radio
 * for a seed (one light request, [YouTubeMusicHome.radio]): each refresh fetches it for up to 8
 * pool seeds that have none from the last 24 hours, drawn at random in proportion to strength (5
 * more when loading more), and for up to 3 of the strongest seeds the song's "Related" page (a
 * week): its "You might also like" songs; C. uploads (60 days) of the 5 artists with the highest
 * listening score (sum over their songs of listened fraction x 0.5^(days ago / 30) x (1 + ln(play
 * count)), at least 1.0), not hidden and with fewer than 2 disliked songs, from their channels'
 * RSS feeds; S. uploads (60 days) of up to 6 similar artists (the Related pages' "Similar
 * artists", never listened to, not hidden, with fewer than 2 disliked songs, ranked by the sum of
 * seed strength x place weight, [similarArtists]).
 *
 * Relevance: the walk of Home's rule over the songs YouTube Music relates: a seed and each song of
 * its queue, radio and "You might also like" list (place weight 1 / sqrt(1 + place)), a song and
 * its artist (0.5 each time the song is met: a seed, each list it is in, each upload, so a song
 * met m times is tied to its artist by 0.5 x m). A place is counted in the list as the app keeps
 * it: the radio and "You might also like" taking turns (radio first), repeats left out (a song
 * this rule removes still takes its place). R = 2.5 x the song's share / the highest share among
 * candidates.
 *
 * Score = R + C + S + popularity + artist (A and B, queue and radio songs, have no points of their
 * own: they score through R, popularity and artist), where C = 1.5 x 0.5^(age in days / 14); S = 1 x
 * 0.5^(age / 14); popularity = 0.25 x min(1, log10(1 + views) / 7); artist = listening score
 * (+ 1 per liked song, at most 3) scaled 0..1 by the highest, - the artist's rejections (below) -
 * 0.15 per song skipped at once, kept within -1..1. A song shown on screen in k lists of the last
 * 3 days without being opened scores x 0.6^k. Songs scoring 0 or less are left out.
 *
 * Rejections (version 5, as Home's version 6): each song of the artist disliked or marked "Not
 * interested" takes 0.25 x 0.5^(days since / 90) off the artist (half after about 3 months), all of
 * them together at most 0.5 ([rejectionPenalty]). The song itself never shows again, but only an
 * artist with 2 or more disliked songs is no longer followed (C) or suggested as similar (S)
 * ([leftOutByDislikes]). Version 4 took 0.5 off per dislike and 0.25 per "Not interested", with no
 * fading and no limit, and left an artist out of C and S after one dislike.
 *
 * Removed: songs played for at least half their length in the last 14 days (they are in Speed
 * dial), "Not interested", disliked, skipped at once, hidden channels (by channel id or artist),
 * Shorts, anything shorter than 60 s or longer than 15 min (mixes, compilations, talk).
 *
 * Interests: as Home's (seeds of the same artist, or one listing the other, or sharing at least 2
 * listed songs, are one interest).
 *
 * Order: places follow the pattern O O O N ([RecOrder.MUSIC_PATTERN]): 1 in 4 a song by an artist
 * new to you, the others the best song of the interest furthest below its share; within each, a
 * random order weighted by score (score / 0.35 + a Gumbel(0, 1) draw, highest first). No artist
 * more than twice in any 20 consecutive songs. Up to 200 songs; Quick picks shows 32 (8 columns
 * of 4) and 20 more each time it is swiped to the end.
 *
 * Learning (version 4): as Home's, with its own model of what makes a good pick for you here (a
 * song opened from Quick picks and listened to at least halfway, or liked). A rejected pick counts
 * twice as much as one passed over (version 5, three times before). What it counts (version 6) is
 * as Home's version 7 ([ForYouRule], [RecRanker]): only songs tapped in Quick picks itself are its
 * openings (New releases, Forgotten favorites and Speed dial taps are not), from the same list and
 * page.
 *
 * Artists are matched by name ("- Topic" removed, case ignored): YouTube Music's queue names the
 * artist, while played songs often belong to the artist's auto-generated "- Topic" channel.
 */
object MusicForYouRule {
    const val LISTENED_FRACTION = 0.5f
    const val MIN_SONG_SEC = 60
    const val MAX_SONG_SEC = 15 * 60

    // Seeds and fetching
    const val SEED_DAYS = 60
    const val SEED_POOL = 30
    const val SESSION_HOURS = 3
    const val SESSION_BOOST = 1.5
    const val RELATED_FETCHES_PER_REFRESH = 8
    const val RELATED_FETCHES_PER_EXTEND = 5
    const val RELATED_PAGES = 3
    /** Fewer seeds than this: YouTube Music's home songs fill the pool. */
    const val MIN_SEEDS = 3
    const val NEW_LISTENER_SEEDS = 6
    const val ARTISTS = 5
    const val ARTIST_MIN = 1.0
    const val SIMILAR_ARTISTS = 6
    const val RECENT_DAYS = 14

    // Scores
    const val RELEVANCE_WEIGHT = 2.5
    const val UPLOAD_WEIGHT = 1.5
    const val SIMILAR_WEIGHT = 1.0
    const val UPLOAD_DAYS = 60
    const val UPLOAD_HALF_LIFE_DAYS = 14.0
    const val LISTEN_HALF_LIFE_DAYS = 30.0
    const val IMPRESSION_FACTOR = 0.6
    const val IMPRESSION_DAYS = 3
    const val DISLIKE_PENALTY = 0.25
    const val NOT_INTERESTED_PENALTY = 0.25
    /** Dislikes and "Not interested" together lower an artist by at most this much. */
    const val REJECTION_CAP = 0.5
    /** A dislike or "Not interested" counts half after this many days (about 3 months). */
    const val REJECTION_HALF_LIFE_DAYS = 90.0
    /** An artist with this many disliked songs is no longer followed (C) or similar (S). */
    const val DISLIKES_TO_LEAVE_OUT = 2
    const val SKIP_PENALTY = 0.15

    // Order
    const val TEMPERATURE = 0.35
    const val ARTIST_WINDOW = 20
    const val MAX_PER_WINDOW = 2
    const val MAX_LIST = 200
    const val FIRST_PAGE = 32
    const val PAGE = 20

    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24 * HOUR_MS
    private val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")

    /** Key for "same artist": the name without " - Topic", lower case; else the channel id. */
    fun artistKey(artist: String, channelId: String): String {
        val name = artist.trim().removeSuffix(" - Topic").trim().lowercase()
        return name.ifBlank { channelId }
    }

    fun decay(ageMs: Long, halfLifeDays: Double): Double =
        0.5.pow(ageMs.coerceAtLeast(0L).toDouble() / DAY_MS / halfLifeDays)

    /** Listened fraction x 0.5^(days ago / 30) x (1 + ln(play count)): an artist's listening score. */
    fun listenWeight(p: SongPlay, now: Long): Double =
        p.listenedFraction * decay(now - p.lastPlayedAt, LISTEN_HALF_LIFE_DAYS) * (1.0 + ln(p.playCount.coerceAtLeast(1).toDouble()))

    // ---- seeds ----------------------------------------------------------------------------

    fun seedStrength(p: SongPlay, now: Long): Double {
        val base = p.listenedFraction * ForYouRule.clock(now - p.lastPlayedAt) * (1.0 + ln(p.playCount.coerceAtLeast(1).toDouble())) +
            (if (p.liked) 1.0 else 0.0) + (if (p.saved) 0.5 else 0.0)
        return if (now - p.lastPlayedAt <= SESSION_HOURS * HOUR_MS) base * SESSION_BOOST else base
    }

    /** The seed pool, strongest first. */
    fun seedPool(plays: List<SongPlay>, now: Long): List<Pair<SongPlay, Double>> =
        plays.asSequence()
            .filter { now - it.lastPlayedAt <= SEED_DAYS * DAY_MS }
            .filter { it.listenedFraction >= LISTENED_FRACTION || it.liked || it.saved }
            .distinctBy { it.videoId }
            .map { it to seedStrength(it, now) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(SEED_POOL)
            .toList()

    /**
     * Up to [count] pool seeds without a recent related list ([hasFresh]), drawn without
     * replacement with probability proportional to strength (key ln(strength) + Gumbel).
     */
    fun seedsToFetch(
        pool: List<Pair<SongPlay, Double>>,
        hasFresh: (String) -> Boolean,
        count: Int,
        random: Random
    ): List<SongPlay> =
        pool.filter { !hasFresh(it.first.videoId) }
            .map { it.first to ln(it.second) + gumbel(random) }
            .sortedByDescending { it.second }
            .take(count)
            .map { it.first }

    /**
     * The pool topped up for a new listener: with fewer than [MIN_SEEDS] seeds, YouTube Music's
     * home songs ([homeSongs], in the page's order) up to [NEW_LISTENER_SEEDS], at strength 1
     * (0.5 when the listener has seeds of their own).
     */
    fun withNewListenerSeeds(pool: List<Pair<SongPlay, Double>>, homeSongs: List<MusicSong>, now: Long): List<Pair<SongPlay, Double>> {
        if (pool.size >= MIN_SEEDS || homeSongs.isEmpty()) return pool
        val have = pool.mapTo(HashSet()) { it.first.videoId }
        val strength = if (pool.isEmpty()) 1.0 else 0.5
        val extra = homeSongs.asSequence()
            .filter { it.videoId !in have && !it.isShort }
            .distinctBy { it.videoId }
            .take(NEW_LISTENER_SEEDS - pool.size)
            .map { SongPlay(it.videoId, it.channelId, it.artist, 0f, now, 0, liked = false, saved = false) to strength }
            .toList()
        return pool + extra
    }

    // ---- artists ----------------------------------------------------------------------------

    /** Listening scores by artist key (no like bonus). */
    fun listeningScores(plays: List<SongPlay>, now: Long): Map<String, Double> {
        val scores = HashMap<String, Double>()
        for (p in plays) {
            val key = p.artistKey
            if (key.isBlank()) continue
            scores[key] = (scores[key] ?: 0.0) + listenWeight(p, now)
        }
        return scores
    }

    /**
     * Each rejection (dislike or "Not interested") counted by its age, 0.5^(days since /
     * [REJECTION_HALF_LIFE_DAYS]), added up per artist key ([times]: when each was given).
     */
    fun fadedCounts(times: Map<String, List<Long>>, now: Long): Map<String, Double> =
        times.mapValues { (_, list) -> list.sumOf { decay(now - it, REJECTION_HALF_LIFE_DAYS) } }

    /**
     * What an artist's rejections take off it: [DISLIKE_PENALTY] per disliked song and
     * [NOT_INTERESTED_PENALTY] per "Not interested" one, each counted by its age ([fadedCounts]),
     * at most [REJECTION_CAP] together.
     */
    fun rejectionPenalty(disliked: Double, notInterested: Double): Double =
        min(REJECTION_CAP, DISLIKE_PENALTY * disliked + NOT_INTERESTED_PENALTY * notInterested)

    /**
     * Artists no longer followed (C) or suggested as similar (S): [DISLIKES_TO_LEAVE_OUT] or more
     * disliked songs ([disliked]: artist key -> when each was disliked).
     */
    fun leftOutByDislikes(disliked: Map<String, List<Long>>): Set<String> =
        disliked.filterValues { it.size >= DISLIKES_TO_LEAVE_OUT }.keys

    /**
     * Artist scores within -1..1 (see the rule); [disliked] and [notInterested] are faded counts
     * ([fadedCounts]).
     */
    fun artistAffinity(
        plays: List<SongPlay>,
        disliked: Map<String, Double>,
        now: Long,
        notInterested: Map<String, Double> = emptyMap(),
        skipped: Map<String, Int> = emptyMap()
    ): Map<String, Double> {
        val raw = HashMap(listeningScores(plays, now))
        plays.filter { it.liked && it.artistKey.isNotBlank() }
            .groupingBy { it.artistKey }.eachCount()
            .forEach { (key, n) -> raw[key] = (raw[key] ?: 0.0) + min(n, 3) }
        val max = raw.values.maxOrNull()?.takeIf { it > 0 }
        val out = HashMap<String, Double>()
        if (max != null) raw.forEach { (key, v) -> out[key] = (v / max).coerceIn(0.0, 1.0) }
        for (key in disliked.keys + notInterested.keys + skipped.keys) {
            val penalty = rejectionPenalty(disliked[key] ?: 0.0, notInterested[key] ?: 0.0) + SKIP_PENALTY * (skipped[key] ?: 0)
            out[key] = ((out[key] ?: 0.0) - penalty).coerceIn(-1.0, 1.0)
        }
        return out
    }

    /**
     * Channels whose uploads are followed (source C): the artists with the highest listening
     * scores, at least [ARTIST_MIN], neither hidden nor [leftOutByDislikes] ([disliked]: artist
     * key -> when each song was disliked); each by the channel id most of their played songs have.
     */
    fun followedArtists(
        plays: List<SongPlay>,
        hidden: Set<String>,
        disliked: Map<String, List<Long>>,
        now: Long,
        count: Int = ARTISTS
    ): List<String> {
        val channels = HashMap<String, HashMap<String, Int>>()
        for (p in plays) {
            if (!CHANNEL_ID.matches(p.channelId)) continue
            channels.getOrPut(p.artistKey) { HashMap() }.merge(p.channelId, 1, Int::plus)
        }
        val leftOut = leftOutByDislikes(disliked)
        return listeningScores(plays, now).entries
            .filter { (key, s) -> s >= ARTIST_MIN && key !in leftOut && channels.containsKey(key) }
            .sortedByDescending { it.value }
            .mapNotNull { (key, _) -> channels[key]?.maxByOrNull { it.value }?.key }
            .filter { it !in hidden }
            .distinct()
            .take(count)
    }

    /**
     * Similar artists (source S): the "Similar artists" of the seeds' Related pages ([similar],
     * seed id -> artists as (channel id, name), in the page's order), not listened to, hidden or
     * [leftOutByDislikes] ([exclude]: artist keys and channel ids), ranked by the sum of seed
     * strength x place weight; their channel ids.
     */
    fun similarArtists(
        similar: Map<String, List<Pair<String, String>>>,
        strength: Map<String, Double>,
        exclude: Set<String>,
        count: Int = SIMILAR_ARTISTS
    ): List<String> {
        val score = HashMap<String, Double>()
        for ((seed, artists) in similar) {
            val w = strength[seed] ?: continue
            artists.forEachIndexed { rank, (id, name) ->
                if (!CHANNEL_ID.matches(id) || id in exclude || artistKey(name, id) in exclude) return@forEachIndexed
                score[id] = (score[id] ?: 0.0) + w * RecGraph.rankWeight(rank)
            }
        }
        return score.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(count)
            .map { it.key }
    }

    // ---- scoring --------------------------------------------------------------------------

    /** Songs played for at least half their length in the last [RECENT_DAYS] days. */
    fun recentlyPlayed(plays: List<SongPlay>, now: Long): Set<String> =
        plays.filter { it.listenedFraction >= LISTENED_FRACTION && now - it.lastPlayedAt <= RECENT_DAYS * DAY_MS }
            .mapTo(HashSet()) { it.videoId }

    fun isExcluded(s: MusicSong, excludedIds: Set<String>, hiddenChannels: Set<String>): Boolean =
        s.videoId in excludedIds ||
            (s.channelId.isNotBlank() && s.channelId in hiddenChannels) ||
            (s.artistKey.isNotBlank() && s.artistKey in hiddenChannels) ||
            s.isShort || s.title.contains("#shorts", ignoreCase = true) ||
            (s.durationSec in 1 until MIN_SONG_SEC) || s.durationSec > MAX_SONG_SEC

    /** Scores every candidate (merged across sources); see the rule above. */
    fun score(
        candidates: MusicCandidates,
        signals: MusicSignals,
        seeds: List<Pair<SongPlay, Double>>,
        now: Long
    ): List<ScoredSong> = rank(candidates, signals, seeds, now).songs

    /** Scores every candidate and works out the interests' shares; see the rule above. */
    fun rank(
        candidates: MusicCandidates,
        signals: MusicSignals,
        seeds: List<Pair<SongPlay, Double>>,
        now: Long
    ): RankedSongs {
        val excluded = signals.excludedIds + recentlyPlayed(signals.plays, now)
        val artist = artistAffinity(
            signals.plays, fadedCounts(signals.dislikedArtists, now), now, fadedCounts(signals.notInterestedArtists, now), signals.skippedArtists
        )
        val parts = HashMap<String, DoubleArray>()
        val listedIn = HashMap<String, HashSet<MusicSource>>()
        val songs = HashMap<String, MusicSong>()
        val strength = seeds.associate { it.first.videoId to it.second }
        val seedIds = strength.keys
        fun keep(s: MusicSong, source: MusicSource): Boolean {
            if (isExcluded(s, excluded, signals.hiddenChannels)) return false
            songs[s.videoId] = richer(songs[s.videoId], s)
            listedIn.getOrPut(s.videoId) { HashSet() }.add(source)
            parts.getOrPut(s.videoId) { DoubleArray(MusicSource.entries.size) }
            return true
        }

        val graph = RecGraph()
        fun attach(s: MusicSong) {
            if (s.artistKey.isNotBlank()) graph.edge(RecGraph.video(s.videoId), RecGraph.channel(s.artistKey), RecGraph.CHANNEL_EDGE)
        }
        for ((seed, _) in seeds) {
            graph.add(RecGraph.video(seed.videoId))
            if (seed.artistKey.isNotBlank()) graph.edge(RecGraph.video(seed.videoId), RecGraph.channel(seed.artistKey), RecGraph.CHANNEL_EDGE)
        }
        fun link(seedId: String, list: List<MusicSong>, source: MusicSource) {
            list.distinctBy { it.videoId }.forEachIndexed { rank, s ->
                if (s.videoId == seedId) return@forEachIndexed
                // Another seed is linked even when it is not a candidate (played lately).
                if (!keep(s, source) && s.videoId !in seedIds) return@forEachIndexed
                graph.edge(RecGraph.video(seedId), RecGraph.video(s.videoId), RecGraph.rankWeight(rank))
                attach(s)
            }
        }
        for ((seedId, list) in candidates.upNext) if (seedId in seedIds) link(seedId, list, MusicSource.UP_NEXT)
        for ((seedId, list) in candidates.related) if (seedId in seedIds) link(seedId, list, MusicSource.RELATED)

        fun uploads(list: List<MusicSong>, source: MusicSource, weight: Double) {
            for (s in list.distinctBy { it.videoId }) {
                if (s.publishedAt <= 0 || now - s.publishedAt > UPLOAD_DAYS * DAY_MS || !keep(s, source)) continue
                parts.getValue(s.videoId)[source.ordinal] += weight * decay(now - s.publishedAt, UPLOAD_HALF_LIFE_DAYS)
                attach(s)
            }
        }
        uploads(candidates.artistUploads, MusicSource.ARTIST, UPLOAD_WEIGHT)               // C
        uploads(candidates.similarUploads, MusicSource.SIMILAR_ARTIST, SIMILAR_WEIGHT)     // S

        val walk = graph.ppr(seeds.associate { RecGraph.video(it.first.videoId) to it.second })
        // A seed (a favourite not played lately) counts only what reaches it through the graph,
        // not the walk's returns to it.
        val totalStrength = strength.values.sum().takeIf { it > 0 } ?: 1.0
        fun reach(id: String): Double =
            ((walk[RecGraph.video(id)] ?: 0.0) - RecGraph.ALPHA * (strength[id] ?: 0.0) / totalStrength).coerceAtLeast(0.0)
        val candidateIds = parts.keys.toList()
        val maxWalk = candidateIds.maxOfOrNull { reach(it) }?.takeIf { it > 0 } ?: 1.0
        val lists = HashMap<String, HashSet<String>>()
        for (source in listOf(candidates.upNext, candidates.related)) {
            for ((seedId, list) in source) if (seedId in seedIds) list.mapTo(lists.getOrPut(seedId) { HashSet() }) { it.videoId }
        }
        val interestOf = RecGraph.interests(seeds.map { it.first.videoId to it.second }, seeds.associate { it.first.videoId to it.first.artistKey }, lists)
        val shares = RecGraph.shares(interestOf, strength)
        val interestWalks = interestOf.entries.groupBy({ it.value }, { it.key }).mapValues { (_, ids) ->
            graph.ppr(ids.associate { RecGraph.video(it) to (strength[it] ?: 0.0) })
        }
        val listenedArtists = signals.plays.filter { it.listenedFraction > 0f }.mapTo(HashSet()) { it.artistKey }

        val impressionWindow = IMPRESSION_DAYS * DAY_MS
        val out = ArrayList<ScoredSong>()
        for (id in candidateIds) {
            val p = parts.getValue(id)
            val s = songs.getValue(id)
            val relevance = RELEVANCE_WEIGHT * reach(id) / maxWalk
            val popularity = 0.25 * min(1.0, log10(1.0 + s.viewCount.coerceAtLeast(0L)) / 7.0)
            val raw = p.sum() + relevance + popularity + (artist[s.artistKey] ?: 0.0)
            val k = signals.impressions[id]?.takeIf { now - it.lastAt <= impressionWindow }?.count ?: 0
            val discounted = if (raw > 0) raw * IMPRESSION_FACTOR.pow(k) else raw
            if (discounted <= 0) continue
            val sources = listedIn[id].orEmpty()
            val main = MusicSource.entries.filter { p[it.ordinal] > 0 }.maxByOrNull { p[it.ordinal] }
                ?.takeIf { p[it.ordinal] >= relevance }
                ?: listOf(MusicSource.UP_NEXT, MusicSource.RELATED).firstOrNull { it in sources } ?: sources.firstOrNull() ?: MusicSource.RELATED
            var interest = -1
            var best = 0.0
            for ((c, w) in interestWalks) {
                val x = w[RecGraph.video(id)] ?: 0.0
                if (x > best) {
                    best = x
                    interest = c
                }
            }
            val newArtist = s.artistKey.isNotBlank() && s.artistKey !in listenedArtists
            val features = mapOf(
                "rel" to relevance,
                "art" to p[MusicSource.ARTIST.ordinal],
                "sim" to p[MusicSource.SIMILAR_ARTIST.ordinal],
                "next" to if (MusicSource.UP_NEXT in sources) 1.0 else 0.0,
                "pop" to popularity,
                "artist" to (artist[s.artistKey] ?: 0.0),
                "imp" to k.toDouble(),
                "new" to if (newArtist) 1.0 else 0.0,
                "score" to discounted
            )
            out += ScoredSong(s.copy(source = main), discounted, sources, k, features, interest, newArtist)
        }
        return RankedSongs(out, shares)
    }

    /** Of two copies of a song from different lists, the one that knows more. */
    private fun richer(a: MusicSong?, b: MusicSong): MusicSong {
        if (a == null) return b
        fun known(s: MusicSong) = (if (s.durationSec > 0) 1 else 0) + (if (s.viewCount > 0) 1 else 0) +
            (if (s.publishedAt > 0) 1 else 0) + (if (s.channelId.isNotBlank()) 1 else 0) + (if (s.artist.isNotBlank()) 1 else 0)
        return if (known(b) > known(a)) b else a
    }

    // ---- order ----------------------------------------------------------------------------

    fun gumbel(random: Random): Double = RecOrder.gumbel(random)

    /**
     * Orders [scored] as the rule says. [listed] are songs already in the list (left out; the
     * last of them count for the artist spacing); [shares]: each interest's share of the places.
     */
    fun order(
        scored: List<ScoredSong>,
        random: Random,
        listed: List<MusicSong> = emptyList(),
        max: Int = MAX_LIST,
        shares: Map<Int, Double> = emptyMap()
    ): List<MusicSong> {
        val listedIds = listed.mapTo(HashSet()) { it.videoId }
        val slotted = scored.filter { it.song.videoId !in listedIds }.map { s ->
            Slotted(
                item = s.song,
                id = s.song.videoId,
                score = s.score,
                group = s.song.artistKey,
                interest = if (shares.isEmpty()) 0 else s.interest,
                kind = if (s.newArtist) SlotKind.NEW else SlotKind.OTHER
            )
        }
        return RecOrder.order(
            slotted, random, TEMPERATURE, RecOrder.MUSIC_PATTERN, shares,
            ARTIST_WINDOW, MAX_PER_WINDOW, max, listed.takeLast(ARTIST_WINDOW - 1).map { it.artistKey }
        )
    }
}
