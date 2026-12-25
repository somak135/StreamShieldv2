package com.example.recommend

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Where a "For you" video came from: subscriptions, related lists, related of related, uploads of
 * watched channels, uploads of neighbour channels ([ForYouRule.neighbourChannels]), recent
 * searches, and this week's videos on your topics.
 */
enum class ForYouSource { SUBSCRIPTION, RELATED, RELATED_DEEP, CHANNEL, SEARCH, NEIGHBOUR, FRESH }

/** A candidate video. 0 / "" = unknown. */
data class ForYouVideo(
    val videoId: String,
    val title: String,
    val channelId: String,
    val channelName: String,
    val durationSec: Int,
    val viewCount: Long,
    /** Upload time (ms), when known. */
    val publishedAt: Long,
    /** YouTube's own "2 weeks ago" text, used when [publishedAt] is unknown. */
    val publishedText: String,
    val isShort: Boolean,
    val source: ForYouSource
) {
    /** Key for "same channel": the channel id when known, else the channel name. */
    val channelKey: String get() = channelId.ifBlank { channelName.trim().lowercase() }
}

/** One watched (or saved) video, as the rule sees it. */
data class WatchSignal(
    val videoId: String,
    val channelId: String,
    val channelName: String,
    val watchedFraction: Float,
    val lastWatchedAt: Long,
    val isMusic: Boolean,
    val liked: Boolean,
    val saved: Boolean,
    /** Seconds actually played (all plays), 0 when not logged. */
    val watchedSec: Int = 0,
    /** A YouTube Short: its like counts half ([ForYouRule.SHORT_WEIGHT], version 8); a save counts in full. */
    val isShort: Boolean = false
) {
    val channelKey: String get() = channelId.ifBlank { channelName.trim().lowercase() }
}

/** One disliked video of a channel: when ([at], ms) and whether it was a Short (counts half, version 8). */
data class Dislike(val at: Long, val isShort: Boolean = false) {
    /** How much it counts: [ForYouRule.SHORT_WEIGHT] for a Short, else 1. */
    val weight: Double get() = ForYouRule.feedbackWeight(isShort)
}

/** How many lists (generations) showed a video on screen without it being opened. */
data class Impression(val count: Int, val lastAt: Long)

/** The candidate videos, by source (see [ForYouRule]). */
data class ForYouCandidates(
    /** New uploads of subscribed channels. */
    val uploads: List<ForYouVideo> = emptyList(),
    /** Seed video id -> YouTube's related videos for it. */
    val related: Map<String, List<ForYouVideo>> = emptyMap(),
    /** Related video id -> its own related videos ("related of related"). */
    val deep: Map<String, List<ForYouVideo>> = emptyMap(),
    /** Recent uploads of watched channels that are not subscribed. */
    val channelUploads: List<ForYouVideo> = emptyList(),
    /** Recent searches, newest first, with their results in YouTube's order. */
    val searches: List<Pair<String, List<ForYouVideo>>> = emptyList(),
    /** Recent uploads of neighbour channels ([ForYouRule.neighbourChannels]). */
    val neighbourUploads: List<ForYouVideo> = emptyList(),
    /** Your strongest topics, with YouTube's results of this week for each, in order. */
    val fresh: List<Pair<String, List<ForYouVideo>>> = emptyList()
)

/** What the user did, as the rule needs it. */
data class UserSignals(
    /** Non-music watches, likes and saves. */
    val watches: List<WatchSignal>,
    val subscribed: Set<String>,
    val starred: Set<String>,
    /** Channel key -> each of the channel's disliked videos (when, and whether it was a Short). */
    val dislikedChannels: Map<String, List<Dislike>> = emptyMap(),
    /** Channel key -> when each of the channel's videos was marked "Not interested" (ms). */
    val notInterestedChannels: Map<String, List<Long>> = emptyMap(),
    /** Channel key -> number of the channel's videos opened and left at once ([ForYouRule.isQuickExit]). */
    val quickExitChannels: Map<String, Int> = emptyMap(),
    val impressions: Map<String, Impression> = emptyMap(),
    /** Watched at least [ForYouRule.WATCHED_FRACTION], "Not interested", disliked, quick exits. */
    val excludedIds: Set<String> = emptySet(),
    /** "Don't recommend channel": channel ids (or channel keys). */
    val hiddenChannels: Set<String> = emptySet()
)

/** A candidate with its score (after the impression discount). */
data class ScoredVideo(
    val video: ForYouVideo,
    val score: Double,
    val sources: Set<ForYouSource>,
    val starred: Boolean,
    val impressions: Int,
    /** The numbers the score was made of (logged with what Home shows, for learning). */
    val features: Map<String, Double> = emptyMap(),
    /** The interest it belongs to (0 = the strongest; -1 = none). */
    val interest: Int = -1,
    /** From a channel never watched and not subscribed to. */
    val newChannel: Boolean = false
) {
    val isSubscriptionUpload: Boolean get() = ForYouSource.SUBSCRIPTION in sources
}

/** Scored candidates and each interest's share of the places. */
data class RankedVideos(val videos: List<ScoredVideo>, val shares: Map<Int, Double>)

/**
 * The "For you" rule (videos; songs stay in the Music tab), as agreed (version 8, 24 December
 * 2026: likes and dislikes of Shorts count half; version 7, December 2026: quick exits,
 * the plays read and what the learning counts; version 6 earlier in December; version 2 was
 * reviewed in November):
 *
 * Watched fraction: the time actually played (all plays added up, seeks not counted, other
 * devices' included) divided by the length; for videos played before the app logged plays, the
 * furthest point reached. This phone's plays are read for the last 90 days ([PLAY_LOG_DAYS]; the
 * play log itself is kept): for a video first watched before then, the larger of that time and
 * the furthest point reached ([watchedFraction]).
 * Engagement = the larger of the watched fraction and minutes played / 40 (at most 1), so 40
 * minutes of a long video count fully.
 *
 * Seeds: non-music videos of the last 90 days watched at least 50 % or 20 minutes, liked or
 * saved; strength = (engagement + 1 if liked (0.5 for a Short, see Shorts) + 0.5 if saved) x
 * clock, where clock = half of
 * 0.5^(days ago / 2) plus half of 0.5^(days ago / 45) (this week's interests and lasting ones),
 * x 1.5 if watched in the last 3 hours. The 40 strongest form the seed pool. A video the player
 * page opens hands its related list over (no request); each refresh fetches YouTube's related
 * list for up to 12 pool seeds that have none from the last 24 hours, drawn at random in
 * proportion to strength; loading more at the end fetches 6 more. A related list is one light
 * request (m.youtube's own, [RelatedLists]).
 *
 * Quick exits: videos opened in the last 30 days and played less than 30 seconds and less than a
 * quarter, neither liked nor saved, last opened more than 10 minutes ago ([isQuickExit]). Not a
 * quick exit (version 7, December 2026): a video first watched before the 90 days of plays read
 * (its time played is not all known), and one whose play in those 30 days was interrupted (a call
 * or another app's sound took the audio, or it stopped by itself with the screen off) or stalled
 * in its first 30 seconds ([PlayInterruptions]: not a slow start, but one left while still
 * starting). A video that never played has no play and is not one either. Leaving the app, or a
 * skip or pause from the lock screen, is not an interruption.
 *
 * Candidates: A. new uploads of subscribed channels (30 days); B. the seeds' related videos;
 * C. related videos of the 4 best-scoring B videos not expanded in the last 24 hours (2 more when
 * loading more); D. uploads (30 days) of the 5 channels with the highest watch score (sum of
 * watched fraction x 0.5^(days ago / 30), at least 1.0) that are not subscribed or hidden and
 * have fewer than 2 disliked videos (a Short counts half); N. uploads (30 days) of up to 8
 * neighbour channels: channels never watched, not subscribed or hidden, with fewer than 2 disliked
 * videos (a Short counts half), found in the related
 * lists of at least 2 seeds, ranked by the sum of seed strength x place weight
 * ([neighbourChannels]); E. results of the 2 most recent searches (14 days); F. YouTube's videos
 * of this week for your 2 strongest topics (the creators' keywords of what you watched, as Home's
 * topic chips), 20 each.
 *
 * Relevance: a walk over what YouTube relates ([RecGraph]): a seed and each video of its related
 * list (place weight 1 / sqrt(1 + place)), a related video and its own list, a video and its
 * channel (0.5 each time the video is met: a seed, each list it is in, each upload, search or
 * this-week result, so a video met m times is tied to its channel by 0.5 x m); the walk starts at
 * the seeds in proportion to strength and goes back to them with probability 0.25 at each step
 * (personalized PageRank, 20 steps). R = 2.5 x the video's share / the highest share among
 * candidates. A place in a related list is counted in the list as the app keeps it: live streams,
 * the video itself and repeats are already out (a video this rule removes still takes its place).
 *
 * Score = A + R + D + N + E + F + popularity + channel, where A = 3 x 0.5^(age in days / 7);
 * D = 1.5 x 0.5^(age / 7); N = 1 x 0.5^(age / 7); E = 1 (newest search) or 0.7 (second) x
 * (1 - position / number of results); F = 0.8 x (1 - position / number of results); popularity =
 * 0.25 x min(1, log10(1 + views) / 7); channel = channel score scaled 0..1 (watched fraction x
 * 0.5^(days ago / 30) per watched video, + 2 if subscribed, + 2 more if starred, + 1 per liked
 * video (0.5 per liked Short), at most 3) - the channel's rejections (below) - 0.15 per quick
 * exit, kept within -1..1.
 * B and C (related videos) have no points of their own: a related video scores through R,
 * popularity and channel (plus A, D, N, E or F when it is also in those lists).
 * A video shown on screen in k lists of the last 3 days without being opened scores x 0.6^k.
 * On screen means on For you itself: a video passed over in Home's other chips (Recent, New to
 * you, Watched, a topic) does not count (the owner's choice, 24 December 2026).
 * Videos scoring 0 or less are left out.
 *
 * Rejections (version 6, "softer dislikes"): each video of the channel disliked or marked "Not
 * interested" takes 0.25 x 0.5^(days since / 90) off the channel (half after about 3 months; a
 * disliked Short half of that, see Shorts), all of them together at most 0.5
 * ([rejectionPenalty]). The video itself never shows again (see Removed), but one dislike no
 * longer keeps its channel out: only a channel with 2 or more disliked videos (a Short counts
 * half) is no longer followed (D) or suggested as a neighbour (N) ([leftOutByDislikes]).
 * Version 5 took 0.5 off per dislike and 0.25 per "Not interested", with no fading and no limit,
 * and left a channel out of D and N after one dislike.
 *
 * Shorts (version 8, 24 December 2026, the owner's decision: "Yes, count them. But make the
 * contribution from like/dislike in a short be half of that in a non-short video."): a Short
 * liked, disliked or saved in the app (in the Shorts tab, or while the player page shows it at a
 * /shorts/ address) counts like any video, its like and dislike at half the weight
 * ([SHORT_WEIGHT]). A liked Short adds 0.5 to its strength as a seed instead of 1; a saved Short
 * adds 0.5 as a saved video does (the decision names likes and dislikes only); whether it is a
 * seed at all is decided as for any video. A liked Short adds 0.5 to its channel's score instead
 * of 1 (likes together still at most 3). A disliked Short takes 0.125 x 0.5^(days since / 90) off
 * its channel instead of 0.25 (the limit of 0.5 for all rejections together stays), and counts as
 * half a disliked video towards the 2 that leave a channel out of D and N: 2 disliked Shorts count
 * as one video, so 4 Shorts, or 1 video and 2 Shorts, leave a channel out ([leftOutByDislikes]).
 * "Not interested" and quick exits are not likes or dislikes and stay as they are. A video is a
 * Short when the library marks it as one (from the Shorts tab, a /shorts/ address in the player
 * page, or a subscription upload the channel's feed links as /shorts/); the mark stays. Shorts
 * are still never candidates (see Removed).
 *
 * Removed: watched at least 50 %, "Not interested", disliked, quick exits, channels marked "Don't
 * recommend channel", Shorts, live streams, "- Topic" (auto-generated music) channels.
 *
 * Interests: seeds of the same channel, or one of which lists the other, or whose related lists
 * share at least 2 videos, are one interest; interests are ranked by their seeds' total strength
 * (the 6th and later share one); each takes a share of the places in proportion to that strength
 * to the power 0.7. A candidate belongs to the interest whose seeds' walk reaches it most (none
 * if no walk reaches it).
 *
 * Order: up to 4 uploads of the last 48 hours from subscribed channels first (starred channels
 * first, then newest; not after 2 lists showed them unopened). Then places follow the pattern
 * O O S N O S N O S N O S ([RecOrder.HOME_PATTERN]): every third place a subscription upload,
 * 1 in 4 a video from a channel new to you (never watched, not subscribed), the others the best
 * video of the interest furthest below its share; a place with nothing of its kind goes to the
 * others. Within each, a random order weighted by score (score / 0.35 + a Gumbel(0, 1) draw,
 * highest first). No channel more than twice in any 20 consecutive videos. Up to 200 videos; Home
 * shows 30 and 20 more each time the end is reached.
 *
 * Learning (version 5): once [RecRanker.MIN_ROWS] picks shown on Home can be judged (shown 6
 * hours ago or more), the order uses, instead of the score above, the log-odds that a pick is
 * opened and watched most of the way, from a Bayesian logistic regression on the score's parts
 * whose prior is this rule ([RecRanker], [RecLearner]); each new list draws its weights from
 * what was learned (Thompson sampling). Which videos are candidates, the interests, the pattern
 * of places and the spacing stay as above. A pick rejected ("Not interested", a dislike) after it
 * was shown counts twice as much there as a pick passed over ([RecRanker.FEEDBACK_WEIGHT];
 * version 6, three times before).
 *
 * What the learning counts (version 7, December 2026; [RecRanker] has the details): an opening
 * counts only for the list and page it was tapped in, on For you itself or in a Home chip that
 * shows For you's videos (a tap there matches the pick's showing on For you; what those chips
 * show is not logged, so a pick seen only there teaches nothing; a pick queued from those lists
 * counts as opened from the list it was queued from when it plays from the queue, the owner's
 * decision of 25 December 2026); a rejection only within a day after the pick was shown, and
 * "Don't recommend channel" then counts against the
 * channel's picks shown in the day before it; "left at once" is under 30 seconds and under a
 * quarter, like a quick exit; a like makes a pick good only if given within a day after it was
 * shown; other devices' playing within a day counts; an opening that never started, or was
 * interrupted or stalled in its first 30 seconds, is not counted (unless it was played again
 * within a day: then all of that counts). The place logged with a pick is its place when its
 * page was made.
 */
object ForYouRule {
    const val WATCHED_FRACTION = 0.5f
    /** Below this a known duration is a Short. */
    const val MIN_VIDEO_SEC = 60

    // Seeds and fetching
    const val SEED_DAYS = 90
    const val SEED_POOL = 40
    const val SEED_MIN_SEC = 20 * 60
    const val FULL_ENGAGEMENT_SEC = 40 * 60
    const val SHORT_HALF_LIFE_DAYS = 2.0
    const val LONG_HALF_LIFE_DAYS = 45.0
    const val SESSION_HOURS = 3
    const val SESSION_BOOST = 1.5
    const val SEED_FETCHES_PER_REFRESH = 12
    const val SEED_FETCHES_PER_EXTEND = 6
    const val DEEP_FETCHES = 4
    const val DEEP_FETCHES_PER_EXTEND = 2
    const val WATCHED_CHANNELS = 5
    const val WATCHED_CHANNEL_MIN = 1.0
    const val NEIGHBOUR_CHANNELS = 8
    const val NEIGHBOUR_MIN_SEEDS = 2
    const val SEARCH_QUERIES = 2
    const val SEARCH_DAYS = 14
    const val FRESH_TOPICS = 2

    // Quick exits
    const val QUICK_EXIT_SEC = 30
    const val QUICK_EXIT_FRACTION = 0.25f
    const val QUICK_EXIT_DAYS = 30
    const val QUICK_EXIT_SETTLE_MIN = 10

    /** This phone's plays are read for this many days (the play log itself is kept). */
    const val PLAY_LOG_DAYS = 90

    // Scores
    const val UPLOAD_DAYS = 30
    const val CHANNEL_HALF_LIFE_DAYS = 30.0
    const val FRESH_HALF_LIFE_DAYS = 7.0
    const val RELEVANCE_WEIGHT = 2.5
    const val NEIGHBOUR_WEIGHT = 1.0
    const val TOPIC_WEIGHT = 0.8
    const val IMPRESSION_FACTOR = 0.6
    const val IMPRESSION_DAYS = 3
    const val DISLIKE_PENALTY = 0.25
    const val NOT_INTERESTED_PENALTY = 0.25
    /** Dislikes and "Not interested" together lower a channel by at most this much. */
    const val REJECTION_CAP = 0.5
    /** A dislike or "Not interested" counts half after this many days (about 3 months). */
    const val REJECTION_HALF_LIFE_DAYS = 90.0
    /** A channel with this many disliked videos is no longer followed (D) or a neighbour (N). */
    const val DISLIKES_TO_LEAVE_OUT = 2
    const val QUICK_EXIT_PENALTY = 0.15
    /** Likes add at most this much to a channel's score. */
    const val MAX_LIKE_POINTS = 3.0
    /** A Short's like or dislike counts this much of a video's (version 8, the owner's decision). */
    const val SHORT_WEIGHT = 0.5

    // Order
    const val TEMPERATURE = 0.35
    const val PIN_HOURS = 48
    const val MAX_PINNED = 4
    const val PIN_MAX_IMPRESSIONS = 2
    const val SUBSCRIPTION_EVERY = 3
    const val CHANNEL_WINDOW = 20
    const val MAX_PER_WINDOW = 2
    const val MAX_LIST = 200
    const val FIRST_PAGE = 30
    const val PAGE = 20

    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24 * HOUR_MS
    private val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")

    fun decay(ageMs: Long, halfLifeDays: Double): Double =
        0.5.pow(ageMs.coerceAtLeast(0L).toDouble() / DAY_MS / halfLifeDays)

    /** Half of a 2-day and half of a 45-day half-life: this week's interests and lasting ones. */
    fun clock(ageMs: Long): Double =
        0.5 * decay(ageMs, SHORT_HALF_LIFE_DAYS) + 0.5 * decay(ageMs, LONG_HALF_LIFE_DAYS)

    /**
     * The watched fraction (0..1): [listenedSec] (time actually played, from the play log) / the
     * length when the log has the video ([logged]), else [furthest] (the furthest point reached).
     * When the plays read may not be all of them ([allPlaysRead] false: first watched before the
     * [PLAY_LOG_DAYS] read), the larger of the two.
     */
    fun watchedFraction(listenedSec: Int, durationSec: Int, furthest: Float, logged: Boolean, allPlaysRead: Boolean = true): Float {
        if (!logged || durationSec <= 0) return furthest.coerceIn(0f, 1f)
        val played = (listenedSec.toFloat() / durationSec).coerceIn(0f, 1f)
        return if (allPlaysRead) played else maxOf(played, furthest.coerceIn(0f, 1f))
    }

    /** How much a like or dislike of a video counts: [SHORT_WEIGHT] for a Short, else 1 (version 8). */
    fun feedbackWeight(isShort: Boolean): Double = if (isShort) SHORT_WEIGHT else 1.0

    /** The larger of the watched fraction and minutes played / 40, at most 1. */
    fun engagement(w: WatchSignal): Double =
        maxOf(w.watchedFraction.toDouble(), min(1.0, w.watchedSec.toDouble() / FULL_ENGAGEMENT_SEC))

    /**
     * Opened and left at once: played less than [QUICK_EXIT_SEC] seconds and less than
     * [QUICK_EXIT_FRACTION] (play log), neither liked nor saved, opened in the last
     * [QUICK_EXIT_DAYS] days but not in the last [QUICK_EXIT_SETTLE_MIN] minutes (it may still play).
     * Not when a play of it then was [interrupted] (audio taken, stopped with the screen off) or stalled in its
     * first 30 s, nor when not all its plays were read ([allPlaysRead], see [watchedFraction]).
     */
    fun isQuickExit(
        listenedSec: Int,
        fraction: Float,
        lastOpenedAt: Long,
        liked: Boolean,
        saved: Boolean,
        now: Long,
        interrupted: Boolean = false,
        allPlaysRead: Boolean = true
    ): Boolean =
        !liked && !saved && !interrupted && allPlaysRead && listenedSec < QUICK_EXIT_SEC && fraction < QUICK_EXIT_FRACTION &&
            now - lastOpenedAt <= QUICK_EXIT_DAYS * DAY_MS && now - lastOpenedAt >= QUICK_EXIT_SETTLE_MIN * 60_000L

    // ---- channels -------------------------------------------------------------------------

    /**
     * Raw channel scores (before scaling), keyed by channel key: + 1 per liked video, 0.5 per liked
     * Short ([feedbackWeight]), at most [MAX_LIKE_POINTS] for likes together.
     */
    fun rawChannelScores(
        watches: List<WatchSignal>,
        subscribed: Set<String>,
        starred: Set<String>,
        now: Long
    ): Map<String, Double> {
        val scores = HashMap<String, Double>()
        val likes = HashMap<String, Double>()
        for (w in watches) {
            val key = w.channelKey
            if (key.isBlank()) continue
            scores[key] = (scores[key] ?: 0.0) + w.watchedFraction * decay(now - w.lastWatchedAt, CHANNEL_HALF_LIFE_DAYS)
            if (w.liked) likes[key] = (likes[key] ?: 0.0) + feedbackWeight(w.isShort)
        }
        likes.forEach { (key, n) -> scores[key] = (scores[key] ?: 0.0) + min(n, MAX_LIKE_POINTS) }
        subscribed.forEach { id -> scores[id] = (scores[id] ?: 0.0) + 2.0 }
        starred.forEach { id -> if (id in subscribed) scores[id] = (scores[id] ?: 0.0) + 2.0 }
        return scores
    }

    /** Channel scores scaled to 0..1 by the highest one. */
    fun channelScores(raw: Map<String, Double>): Map<String, Double> {
        val max = raw.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyMap()
        return raw.mapValues { (_, v) -> (v / max).coerceIn(0.0, 1.0) }
    }

    /**
     * Each rejection ("Not interested"; dislikes: [fadedDislikes]) counted by its age, 0.5^(days
     * since / [REJECTION_HALF_LIFE_DAYS]), added up per channel key ([times]: when each was given).
     */
    fun fadedCounts(times: Map<String, List<Long>>, now: Long): Map<String, Double> =
        times.mapValues { (_, list) -> list.sumOf { decay(now - it, REJECTION_HALF_LIFE_DAYS) } }

    /**
     * Each disliked video counted by its age, as [fadedCounts], and by its weight (a Short half,
     * [Dislike.weight]; version 8), added up per channel key.
     */
    fun fadedDislikes(disliked: Map<String, List<Dislike>>, now: Long): Map<String, Double> =
        disliked.mapValues { (_, list) -> list.sumOf { it.weight * decay(now - it.at, REJECTION_HALF_LIFE_DAYS) } }

    /**
     * What a channel's rejections take off it: [DISLIKE_PENALTY] per disliked video and
     * [NOT_INTERESTED_PENALTY] per "Not interested" one, each counted by its age ([fadedCounts];
     * a disliked Short by half, [fadedDislikes]), at most [REJECTION_CAP] together, so a few
     * rejections lower a channel without burying it.
     */
    fun rejectionPenalty(disliked: Double, notInterested: Double): Double =
        min(REJECTION_CAP, DISLIKE_PENALTY * disliked + NOT_INTERESTED_PENALTY * notInterested)

    /**
     * Channels no longer followed (D) or suggested as neighbours (N): [DISLIKES_TO_LEAVE_OUT] or
     * more disliked videos ([disliked]: channel key -> its disliked videos), a disliked Short
     * counting half (version 8: two Shorts count as one video). One dislike may be about that
     * video only. Not faded by age.
     */
    fun leftOutByDislikes(disliked: Map<String, List<Dislike>>): Set<String> =
        disliked.filterValues { list -> list.sumOf { it.weight } >= DISLIKES_TO_LEAVE_OUT - 1e-9 }.keys

    /**
     * Scaled channel scores minus the channel's rejections ([rejectionPenalty]; [disliked] and
     * [notInterested] are faded counts, [fadedDislikes] and [fadedCounts]) and [QUICK_EXIT_PENALTY]
     * per quick exit, within -1..1.
     */
    fun channelAffinity(
        scaled: Map<String, Double>,
        disliked: Map<String, Double>,
        notInterested: Map<String, Double> = emptyMap(),
        quickExits: Map<String, Int> = emptyMap()
    ): Map<String, Double> {
        val out = HashMap(scaled)
        for (key in disliked.keys + notInterested.keys + quickExits.keys) {
            val penalty = rejectionPenalty(disliked[key] ?: 0.0, notInterested[key] ?: 0.0) +
                QUICK_EXIT_PENALTY * (quickExits[key] ?: 0)
            out[key] = ((out[key] ?: 0.0) - penalty).coerceIn(-1.0, 1.0)
        }
        return out
    }

    /**
     * Channels to follow without a subscription (source D): the highest watch scores (watches
     * only, no subscription or like bonus), at least [WATCHED_CHANNEL_MIN]; not subscribed,
     * hidden or [leftOutByDislikes] ([disliked]: channel key -> its disliked videos).
     */
    fun watchedChannels(
        watches: List<WatchSignal>,
        subscribed: Set<String>,
        hidden: Set<String>,
        disliked: Map<String, List<Dislike>>,
        now: Long,
        count: Int = WATCHED_CHANNELS
    ): List<String> {
        val scores = HashMap<String, Double>()
        for (w in watches) {
            if (!CHANNEL_ID.matches(w.channelId)) continue
            scores[w.channelId] = (scores[w.channelId] ?: 0.0) +
                w.watchedFraction * decay(now - w.lastWatchedAt, CHANNEL_HALF_LIFE_DAYS)
        }
        val leftOut = leftOutByDislikes(disliked)
        return scores.entries
            .filter { (id, s) -> s >= WATCHED_CHANNEL_MIN && id !in subscribed && id !in hidden && id !in leftOut }
            .sortedByDescending { it.value }
            .take(count)
            .map { it.key }
    }

    /**
     * Neighbour channels (source N): channels in the seeds' related lists ([related], seed id ->
     * list) that are not in [exclude] (watched, subscribed, hidden, [leftOutByDislikes]), found in
     * the lists of at least [NEIGHBOUR_MIN_SEEDS] seeds, ranked by the sum of seed strength x
     * place weight.
     */
    fun neighbourChannels(
        related: Map<String, List<ForYouVideo>>,
        strength: Map<String, Double>,
        exclude: Set<String>,
        count: Int = NEIGHBOUR_CHANNELS
    ): List<String> {
        val score = HashMap<String, Double>()
        val seeds = HashMap<String, HashSet<String>>()
        for ((seed, list) in related) {
            val w = strength[seed] ?: continue
            list.forEachIndexed { rank, v ->
                val id = v.channelId
                if (!CHANNEL_ID.matches(id) || id in exclude || v.channelName.trim().endsWith(" - Topic")) return@forEachIndexed
                score[id] = (score[id] ?: 0.0) + w * RecGraph.rankWeight(rank)
                seeds.getOrPut(id) { HashSet() }.add(seed)
            }
        }
        return score.entries
            .filter { (seeds[it.key]?.size ?: 0) >= NEIGHBOUR_MIN_SEEDS }
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(count)
            .map { it.key }
    }

    // ---- seeds ----------------------------------------------------------------------------

    /** (Engagement + 1 if liked (a Short's like half, version 8) + 0.5 if saved) x clock, x 1.5 in the session. */
    fun seedStrength(w: WatchSignal, now: Long): Double {
        val base = (engagement(w) + (if (w.liked) feedbackWeight(w.isShort) else 0.0) + (if (w.saved) 0.5 else 0.0)) * clock(now - w.lastWatchedAt)
        return if (now - w.lastWatchedAt <= SESSION_HOURS * HOUR_MS) base * SESSION_BOOST else base
    }

    /** The seed pool, strongest first. */
    fun seedPool(watches: List<WatchSignal>, now: Long): List<Pair<WatchSignal, Double>> =
        watches.asSequence()
            .filter { !it.isMusic && now - it.lastWatchedAt <= SEED_DAYS * DAY_MS }
            .filter { it.watchedFraction >= WATCHED_FRACTION || it.watchedSec >= SEED_MIN_SEC || it.liked || it.saved }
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
        pool: List<Pair<WatchSignal, Double>>,
        hasFresh: (String) -> Boolean,
        count: Int,
        random: Random
    ): List<WatchSignal> =
        pool.filter { !hasFresh(it.first.videoId) }
            .map { it.first to ln(it.second) + gumbel(random) }
            .sortedByDescending { it.second }
            .take(count)
            .map { it.first }

    /** Related videos (B) with the best scores whose own related lists are not recent. */
    fun deepParents(scored: List<ScoredVideo>, hasFresh: (String) -> Boolean, count: Int = DEEP_FETCHES): List<String> =
        scored.asSequence()
            .filter { ForYouSource.RELATED in it.sources && !hasFresh(it.video.videoId) }
            .sortedByDescending { it.score }
            .take(count)
            .map { it.video.videoId }
            .toList()

    // ---- scoring --------------------------------------------------------------------------

    /** Videos that never show up: see the rule above. */
    fun isExcluded(v: ForYouVideo, excludedIds: Set<String>, hiddenChannels: Set<String>): Boolean =
        v.videoId in excludedIds ||
            (v.channelKey.isNotBlank() && v.channelKey in hiddenChannels) ||
            (v.channelId.isNotBlank() && v.channelId in hiddenChannels) ||
            v.isShort || (v.durationSec in 1 until MIN_VIDEO_SEC) ||
            v.title.contains("#shorts", ignoreCase = true) ||
            v.channelName.trim().endsWith(" - Topic")

    /** Scores every candidate (merged across sources); see the rule above. */
    fun score(
        candidates: ForYouCandidates,
        user: UserSignals,
        seeds: List<Pair<WatchSignal, Double>>,
        now: Long
    ): List<ScoredVideo> = rank(candidates, user, seeds, now).videos

    /** Scores every candidate and works out the interests' shares; see the rule above. */
    fun rank(
        candidates: ForYouCandidates,
        user: UserSignals,
        seeds: List<Pair<WatchSignal, Double>>,
        now: Long
    ): RankedVideos {
        val channel = channelAffinity(
            channelScores(rawChannelScores(user.watches, user.subscribed, user.starred, now)),
            fadedDislikes(user.dislikedChannels, now),
            fadedCounts(user.notInterestedChannels, now),
            user.quickExitChannels
        )
        val parts = HashMap<String, DoubleArray>()
        val listedIn = HashMap<String, HashSet<ForYouSource>>()
        val videos = HashMap<String, ForYouVideo>()
        fun keep(v: ForYouVideo, source: ForYouSource): Boolean {
            if (isExcluded(v, user.excludedIds, user.hiddenChannels)) return false
            videos[v.videoId] = richer(videos[v.videoId], v)
            listedIn.getOrPut(v.videoId) { HashSet() }.add(source)
            parts.getOrPut(v.videoId) { DoubleArray(ForYouSource.entries.size) }
            return true
        }
        fun add(v: ForYouVideo, source: ForYouSource, value: Double) {
            if (value <= 0 || !keep(v, source)) return
            parts.getValue(v.videoId)[source.ordinal] += value
        }
        fun recentUpload(v: ForYouVideo) = v.publishedAt > 0 && now - v.publishedAt <= UPLOAD_DAYS * DAY_MS

        // The graph of what YouTube relates, and the walk from the seeds.
        val graph = RecGraph()
        val strength = seeds.associate { it.first.videoId to it.second }
        val seedIds = strength.keys
        for ((seed, _) in seeds) {
            graph.add(RecGraph.video(seed.videoId))
            if (seed.channelKey.isNotBlank()) graph.edge(RecGraph.video(seed.videoId), RecGraph.channel(seed.channelKey), RecGraph.CHANNEL_EDGE)
        }
        fun attach(v: ForYouVideo) {
            if (v.channelKey.isNotBlank()) graph.edge(RecGraph.video(v.videoId), RecGraph.channel(v.channelKey), RecGraph.CHANNEL_EDGE)
        }
        fun link(parent: String, list: List<ForYouVideo>, source: ForYouSource) {
            list.distinctBy { it.videoId }.forEachIndexed { rank, v ->
                if (v.videoId == parent) return@forEachIndexed
                if (v.videoId !in seedIds && !keep(v, source)) return@forEachIndexed
                graph.edge(RecGraph.video(parent), RecGraph.video(v.videoId), RecGraph.rankWeight(rank))
                attach(v)
            }
        }
        for ((seedId, list) in candidates.related) if (seedId in seedIds) link(seedId, list, ForYouSource.RELATED)
        for ((parent, list) in candidates.deep) link(parent, list, ForYouSource.RELATED_DEEP)

        fun uploads(list: List<ForYouVideo>, source: ForYouSource, weight: Double) {
            for (v in list.distinctBy { it.videoId }) {
                if (!recentUpload(v)) continue
                add(v, source, weight * decay(now - v.publishedAt, FRESH_HALF_LIFE_DAYS))
                if (v.videoId in parts) attach(v)
            }
        }
        uploads(candidates.uploads, ForYouSource.SUBSCRIPTION, 3.0)          // A
        uploads(candidates.channelUploads, ForYouSource.CHANNEL, 1.5)        // D
        uploads(candidates.neighbourUploads, ForYouSource.NEIGHBOUR, NEIGHBOUR_WEIGHT)   // N
        // E. recent searches
        candidates.searches.take(SEARCH_QUERIES).forEachIndexed { qi, (_, list) ->
            val weight = if (qi == 0) 1.0 else 0.7
            val n = list.size
            list.forEachIndexed { i, v ->
                add(v, ForYouSource.SEARCH, weight * (1.0 - i.toDouble() / n))
                if (v.videoId in parts) attach(v)
            }
        }
        // F. this week's videos on your topics
        candidates.fresh.take(FRESH_TOPICS).forEach { (_, list) ->
            val n = list.size
            list.forEachIndexed { i, v ->
                add(v, ForYouSource.FRESH, TOPIC_WEIGHT * (1.0 - i.toDouble() / n))
                if (v.videoId in parts) attach(v)
            }
        }

        // Relevance: the walk from all seeds; interests: the walk from each interest's seeds.
        val walk = graph.ppr(seeds.associate { RecGraph.video(it.first.videoId) to it.second })
        val candidateIds = parts.keys.filter { it !in seedIds }
        val maxWalk = candidateIds.maxOfOrNull { walk[RecGraph.video(it)] ?: 0.0 }?.takeIf { it > 0 } ?: 1.0
        val lists = candidates.related.filterKeys { it in seedIds }.mapValues { (_, l) -> l.mapTo(HashSet()) { it.videoId } }
        val interestOf = RecGraph.interests(seeds.map { it.first.videoId to it.second }, seeds.associate { it.first.videoId to it.first.channelKey }, lists)
        val shares = RecGraph.shares(interestOf, strength)
        val interestWalks = interestOf.entries.groupBy({ it.value }, { it.key }).mapValues { (_, ids) ->
            graph.ppr(ids.associate { RecGraph.video(it) to (strength[it] ?: 0.0) })
        }
        val watchedChannels = user.watches.filter { it.watchedFraction > 0f || it.watchedSec > 0 }.mapTo(HashSet()) { it.channelKey }

        val impressionWindow = IMPRESSION_DAYS * DAY_MS
        val out = ArrayList<ScoredVideo>()
        for (id in candidateIds) {
            val p = parts.getValue(id)
            val v = videos.getValue(id)
            val relevance = RELEVANCE_WEIGHT * (walk[RecGraph.video(id)] ?: 0.0) / maxWalk
            val popularity = 0.25 * min(1.0, log10(1.0 + v.viewCount.coerceAtLeast(0L)) / 7.0)
            val raw = p.sum() + relevance + popularity + (channel[v.channelKey] ?: 0.0)
            val k = user.impressions[id]?.takeIf { now - it.lastAt <= impressionWindow }?.count ?: 0
            val discounted = if (raw > 0) raw * IMPRESSION_FACTOR.pow(k) else raw
            if (discounted <= 0) continue
            val sources = listedIn[id].orEmpty()
            // The source that counted most: a source's own points, else the list it came from.
            val main = ForYouSource.entries.filter { p[it.ordinal] > 0 }.maxByOrNull { p[it.ordinal] }
                ?.takeIf { p[it.ordinal] >= relevance }
                ?: sources.firstOrNull { it == ForYouSource.RELATED } ?: sources.firstOrNull() ?: ForYouSource.RELATED
            var interest = -1
            var best = 0.0
            for ((c, w) in interestWalks) {
                val x = w[RecGraph.video(id)] ?: 0.0
                if (x > best) {
                    best = x
                    interest = c
                }
            }
            val newChannel = v.channelKey.isNotBlank() && v.channelKey !in watchedChannels &&
                v.channelKey !in user.subscribed && v.channelId !in user.subscribed
            val ageDays = if (v.publishedAt > 0) (now - v.publishedAt).coerceAtLeast(0L).toDouble() / DAY_MS else -1.0
            val features = mapOf(
                "sub" to p[ForYouSource.SUBSCRIPTION.ordinal],
                "rel" to relevance,
                "chup" to p[ForYouSource.CHANNEL.ordinal],
                "nb" to p[ForYouSource.NEIGHBOUR.ordinal],
                "srch" to p[ForYouSource.SEARCH.ordinal],
                "fresh" to p[ForYouSource.FRESH.ordinal],
                "pop" to popularity,
                "chan" to (channel[v.channelKey] ?: 0.0),
                "imp" to k.toDouble(),
                "new" to if (newChannel) 1.0 else 0.0,
                "age" to ageDays,
                "score" to discounted
            )
            out += ScoredVideo(v.copy(source = main), discounted, sources, v.channelKey in user.starred, k, features, interest, newChannel)
        }
        return RankedVideos(out, shares)
    }

    /** Of two copies of a video from different lists, the one that knows more. */
    private fun richer(a: ForYouVideo?, b: ForYouVideo): ForYouVideo {
        if (a == null) return b
        fun known(v: ForYouVideo) = (if (v.durationSec > 0) 1 else 0) + (if (v.viewCount > 0) 1 else 0) +
            (if (v.publishedAt > 0) 1 else 0) + (if (v.channelId.isNotBlank()) 1 else 0)
        return if (known(b) > known(a)) b else a
    }

    // ---- order ----------------------------------------------------------------------------

    /** A Gumbel(0, 1) draw. */
    fun gumbel(random: Random): Double = RecOrder.gumbel(random)

    /**
     * Orders [scored] as the rule says. [listed] are videos already in the list (left out; the
     * last of them count for the channel spacing); [pin] puts fresh subscription uploads first;
     * [shares]: each interest's share of the places (none: one interest).
     */
    fun order(
        scored: List<ScoredVideo>,
        now: Long,
        random: Random,
        listed: List<ForYouVideo> = emptyList(),
        pin: Boolean = true,
        max: Int = MAX_LIST,
        shares: Map<Int, Double> = emptyMap()
    ): List<ForYouVideo> {
        val listedIds = listed.mapTo(HashSet()) { it.videoId }
        val pool = scored.filter { it.video.videoId !in listedIds }

        val out = ArrayList<ForYouVideo>()
        val placed = ArrayList<ForYouVideo>(listed.takeLast(CHANNEL_WINDOW - 1))
        fun allowed(v: ForYouVideo): Boolean {
            val key = v.channelKey
            if (key.isBlank()) return true
            val window = placed.subList((placed.size - (CHANNEL_WINDOW - 1)).coerceAtLeast(0), placed.size)
            return window.count { it.channelKey == key } < MAX_PER_WINDOW
        }

        // Fresh subscription uploads first (also within the channel spacing).
        val pinnedIds = HashSet<String>()
        if (pin) {
            pool.filter {
                it.isSubscriptionUpload && it.video.publishedAt > 0 &&
                    now - it.video.publishedAt <= PIN_HOURS * HOUR_MS && it.impressions < PIN_MAX_IMPRESSIONS
            }
                .sortedWith(compareByDescending<ScoredVideo> { it.starred }.thenByDescending { it.video.publishedAt })
                .forEach { p ->
                    if (pinnedIds.size < MAX_PINNED && out.size < max && allowed(p.video)) {
                        out.add(p.video)
                        placed.add(p.video)
                        pinnedIds.add(p.video.videoId)
                    }
                }
        }
        val slotted = pool.filter { it.video.videoId !in pinnedIds }.map { s ->
            Slotted(
                item = s.video,
                id = s.video.videoId,
                score = s.score,
                group = s.video.channelKey,
                interest = if (shares.isEmpty()) 0 else s.interest,
                kind = when {
                    s.isSubscriptionUpload -> SlotKind.SUBSCRIPTION
                    s.newChannel -> SlotKind.NEW
                    else -> SlotKind.OTHER
                }
            )
        }
        out += RecOrder.order(
            slotted, random, TEMPERATURE, RecOrder.HOME_PATTERN, shares,
            CHANNEL_WINDOW, MAX_PER_WINDOW, max - out.size, placed.map { it.channelKey }
        )
        return out
    }
}
