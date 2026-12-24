package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10
import kotlin.math.pow
import kotlin.random.Random

/** The Home tab's "For you" rule, version 2 (pure Kotlin, no Android). */
class ForYouRuleTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour
    private val now = 1_000L * day

    private fun video(
        id: String,
        channel: String = "UC$id",
        source: ForYouSource = ForYouSource.RELATED,
        hoursOld: Long = 24,
        duration: Int = 600,
        views: Long = 0,
        title: String = "Video $id",
        channelName: String = "Channel $channel",
        isShort: Boolean = false
    ) = ForYouVideo(id, title, channel, channelName, duration, views, now - hoursOld * hour, "", isShort, source)

    private fun watch(id: String, channel: String, fraction: Float = 1f, hoursAgo: Long = 24, liked: Boolean = false, music: Boolean = false) =
        WatchSignal(id, channel, "Channel $channel", fraction, now - hoursAgo * hour, music, liked, saved = false)

    private fun scored(v: ForYouVideo, score: Double, impressions: Int = 0, starred: Boolean = false) =
        ScoredVideo(v, score, setOf(v.source), starred, impressions)

    /** Disliked videos (not Shorts) at these times. */
    private fun dislikes(vararg at: Long) = at.map { Dislike(it) }

    // ---- channels and seeds ------------------------------------------------------------------

    @Test
    fun `channel score adds watch time, subscription, star and likes`() {
        val raw = ForYouRule.rawChannelScores(
            listOf(watch("a", "UC1", 1f, 0, liked = true), watch("b", "UC1", 0.5f, 30 * 24)),
            subscribed = setOf("UC1", "UC2"),
            starred = setOf("UC2"),
            now = now
        )
        // UC1: 1.0 (now) + 0.5 x 0.5 (30 days) + 1 like + 2 subscribed
        assertEquals(1.0 + 0.25 + 1.0 + 2.0, raw.getValue("UC1"), 1e-9)
        assertEquals(4.0, raw.getValue("UC2"), 1e-9)
        val scaled = ForYouRule.channelScores(raw)
        assertEquals(1.0, scaled.getValue("UC1"), 1e-9)
        assertEquals(4.0 / 4.25, scaled.getValue("UC2"), 1e-9)
    }

    @Test
    fun `each disliked video lowers the channel by 0_25, at most 0_5 in all`() {
        val a = ForYouRule.channelAffinity(mapOf("UC1" to 0.8, "UC2" to 0.2), mapOf("UC1" to 1.0, "UC2" to 5.0, "UC3" to 1.0))
        assertEquals(0.55, a.getValue("UC1"), 1e-9)
        assertEquals(-0.3, a.getValue("UC2"), 1e-9)
        assertEquals(-0.25, a.getValue("UC3"), 1e-9)
    }

    @Test
    fun `seed pool keeps the strongest, boosts the last 3 hours, skips music and old`() {
        val watches = listOf(
            watch("now", "UC1", 0.6f, hoursAgo = 1),
            watch("day", "UC1", 1f, hoursAgo = 24),
            watch("half", "UC2", 0.4f, hoursAgo = 24),        // under 50 %, not liked
            watch("old", "UC3", 1f, hoursAgo = 91 * 24),      // older than 90 days
            watch("song", "UC4", 1f, hoursAgo = 2, music = true),
            watch("liked", "UC5", 0.1f, hoursAgo = 48, liked = true),
            watch("long", "UC6", 0.3f, hoursAgo = 72).copy(watchedSec = 25 * 60)   // 25 minutes of a long video
        )
        val pool = ForYouRule.seedPool(watches, now)
        assertEquals(listOf("now", "day", "liked", "long"), pool.map { it.first.videoId })
        // (0.6) x clock x 1.5; clock = half of 0.5^(days / 2) + half of 0.5^(days / 45).
        assertEquals(0.6 * ForYouRule.clock(hour) * 1.5, pool[0].second, 1e-6)   // 0.6f is a float
        assertEquals(1.0 * ForYouRule.clock(day), pool[1].second, 1e-6)
        assertEquals(1.1 * ForYouRule.clock(2 * day), pool[2].second, 1e-6)
        assertEquals(25.0 / 40.0 * ForYouRule.clock(3 * day), pool[3].second, 1e-6)
        assertEquals(0.5 * 0.5 + 0.5 * 0.5.pow(2.0 / 45), ForYouRule.clock(2 * day), 1e-12)
    }

    @Test
    fun `seeds to fetch skip seeds with a recent list and favour strong seeds`() {
        val pool = listOf(watch("strong", "UC1") to 4.0, watch("weak", "UC2") to 1.0, watch("cached", "UC3") to 9.0)
        val random = Random(7)
        var strongFirst = 0
        repeat(2000) {
            val picked = ForYouRule.seedsToFetch(pool, hasFresh = { it == "cached" }, count = 1, random = random)
            assertEquals(1, picked.size)
            assertFalse(picked[0].videoId == "cached")
            if (picked[0].videoId == "strong") strongFirst++
        }
        // Probability 4 / (4 + 1) = 0.8.
        assertEquals(0.8, strongFirst / 2000.0, 0.04)
    }

    @Test
    fun `watched channels have a high watch score and are not subscribed, hidden or disliked twice`() {
        val a = "UC" + "a".repeat(22)
        val b = "UC" + "b".repeat(22)
        val c = "UC" + "c".repeat(22)
        val d = "UC" + "d".repeat(22)
        val e = "UC" + "e".repeat(22)
        val watches = listOf(
            watch("1", a, hoursAgo = 1), watch("2", a, hoursAgo = 1), watch("3", b), watch("4", b),
            watch("5", c), watch("6", c), watch("7", d, 0.5f),   // d: 0.5 < 1.0
            watch("8", e), watch("9", e)
        )
        val disliked = mapOf(c to dislikes(now - day, now - 2 * day), e to dislikes(now - day))
        val chosen = ForYouRule.watchedChannels(watches, subscribed = setOf(b), hidden = emptySet(), disliked = disliked, now = now)
        // c has 2 disliked videos: left out; e has one: still followed.
        assertEquals(listOf(a, e), chosen)
    }

    // ---- scores ------------------------------------------------------------------------------

    @Test
    fun `score sums the sources, relevance, popularity and channel, and leaves out excluded videos`() {
        val user = UserSignals(
            watches = listOf(watch("s1", "UCx"), watch("s2", "UCy")),
            subscribed = setOf("UCsub"),
            starred = emptySet(),
            excludedIds = setOf("gone")
        )
        val seeds = listOf(watch("s1", "UCx") to 2.0, watch("s2", "UCy") to 1.0)
        val candidates = ForYouCandidates(
            uploads = listOf(video("up", "UCsub", ForYouSource.SUBSCRIPTION, hoursOld = 7 * 24)),
            related = mapOf(
                "s1" to listOf(video("both"), video("one"), video("gone"), video("short", isShort = true)),
                "s2" to listOf(video("both"))
            ),
            deep = mapOf("both" to listOf(video("deep1")), "one" to listOf(video("deep1"), video("deep2"))),
            channelUploads = listOf(video("ch", "UCch", ForYouSource.CHANNEL, hoursOld = 0)),
            searches = listOf("q1" to listOf(video("q0"), video("q1")), "q2" to listOf(video("p0")))
        )
        val result = ForYouRule.score(candidates, user, seeds, now).associateBy { it.video.videoId }
        assertFalse("gone" in result)
        assertFalse("short" in result)
        // Not linked to the seeds: no relevance. Channels: UCsub (2) is the top raw score.
        assertEquals(3.0 * 0.5 + 1.0, result.getValue("up").score, 1e-9)
        assertEquals(1.5, result.getValue("ch").score, 1e-9)
        assertEquals(1.0, result.getValue("q0").score, 1e-9)
        assertEquals(0.5, result.getValue("q1").score, 1e-9)
        assertEquals(0.7, result.getValue("p0").score, 1e-9)
        // Listed first by both seeds: the most relevant (2.5); fewer or weaker links, less.
        assertEquals(2.5, result.getValue("both").score, 1e-9)
        val one = result.getValue("one").score
        val deep1 = result.getValue("deep1").score
        val deep2 = result.getValue("deep2").score
        assertTrue("one $one", one in 0.5..2.4)
        assertTrue("deep1 $deep1 under one $one", deep1 < one)
        assertTrue("deep1 $deep1 over deep2 $deep2", deep1 > deep2 && deep2 > 0)
        assertEquals(setOf(ForYouSource.RELATED), result.getValue("both").sources)
        assertEquals(ForYouSource.RELATED, result.getValue("both").video.source)
        assertEquals(setOf(ForYouSource.RELATED_DEEP), result.getValue("deep2").sources)
    }

    @Test
    fun `popularity adds at most 0_25, impressions discount, disliked channels sink`() {
        val user = UserSignals(
            watches = emptyList(), subscribed = emptySet(), starred = emptySet(),
            dislikedChannels = mapOf("UCbad" to dislikes(now - hour)),
            impressions = mapOf(
                "seen2" to Impression(2, now - 2 * day),
                "seenOld" to Impression(5, now - 4 * day)   // older than 3 days: forgotten
            )
        )
        // Each listed first by a seed of its own: equally relevant (2.5).
        val ids = listOf("popular", "some", "seen2", "seenOld", "bad")
        val seeds = ids.map { watch("s$it", "UCs$it") to 1.0 }
        val candidates = ForYouCandidates(related = mapOf(
            "spopular" to listOf(video("popular", views = 10_000_000)), "ssome" to listOf(video("some", views = 1000)),
            "sseen2" to listOf(video("seen2")), "sseenOld" to listOf(video("seenOld")), "sbad" to listOf(video("bad", "UCbad"))
        ))
        val result = ForYouRule.score(candidates, user, seeds, now).associateBy { it.video.videoId }
        assertEquals(2.5 + 0.25, result.getValue("popular").score, 1e-9)
        assertEquals(2.5 + 0.25 * log10(1001.0) / 7.0, result.getValue("some").score, 1e-9)
        assertEquals(2.5 * 0.36, result.getValue("seen2").score, 1e-9)
        assertEquals(2, result.getValue("seen2").impressions)
        assertEquals(2.5, result.getValue("seenOld").score, 1e-9)
        // One dislike an hour ago: 0.25 x 0.5^(1 / 24 / 90).
        assertEquals(2.5 - 0.25 * 0.5.pow(1.0 / 24 / 90), result.getValue("bad").score, 1e-9)
    }

    // ---- order -------------------------------------------------------------------------------

    @Test
    fun `fresh subscription uploads come first, starred first, at most 4, not after 2 impressions`() {
        val list = listOf(
            scored(video("old", "UC1", ForYouSource.SUBSCRIPTION, hoursOld = 72), 3.0),
            scored(video("new1", "UC2", ForYouSource.SUBSCRIPTION, hoursOld = 1), 1.0),
            scored(video("new2", "UC3", ForYouSource.SUBSCRIPTION, hoursOld = 5), 1.0, starred = true),
            scored(video("new3", "UC4", ForYouSource.SUBSCRIPTION, hoursOld = 10), 1.0),
            scored(video("new4", "UC5", ForYouSource.SUBSCRIPTION, hoursOld = 20), 1.0),
            scored(video("new5", "UC6", ForYouSource.SUBSCRIPTION, hoursOld = 30), 1.0),
            scored(video("seen", "UC7", ForYouSource.SUBSCRIPTION, hoursOld = 2), 1.0, impressions = 2),
            scored(video("rel"), 9.0)
        )
        val out = ForYouRule.order(list, now, Random(1)).map { it.videoId }
        assertEquals(listOf("new2", "new1", "new3", "new4"), out.take(4))
        assertTrue(out.containsAll(listOf("old", "new5", "seen", "rel")))
        assertEquals(8, out.size)
    }

    @Test
    fun `every third place is a subscription upload while both groups last`() {
        val subs = (1..10).map { scored(video("s$it", "UCs$it", ForYouSource.SUBSCRIPTION, hoursOld = 100), 1.0) }
        val rel = (1..20).map { scored(video("r$it", "UCr$it"), 1.0) }
        val out = ForYouRule.order(subs + rel, now, Random(3))
        out.forEachIndexed { i, v ->
            val expectSub = i % 3 == 2
            assertEquals("place $i", expectSub, v.source == ForYouSource.SUBSCRIPTION)
        }
    }

    @Test
    fun `no channel more than twice in 20 consecutive videos, also across listed ones`() {
        val many = (1..10).map { scored(video("a$it", "UCa"), 5.0) } + (1..100).map { scored(video("o$it", "UCo$it"), 1.0) }
        val out = ForYouRule.order(many, now, Random(5))
        for (i in out.indices) {
            val window = out.subList(maxOf(0, i - 19), i + 1)
            assertTrue("window ending at $i", window.count { it.channelKey == "UCa" } <= 2)
        }
        // Continuing a list: the last listed videos count.
        val listed = out.take(20)
        val more = ForYouRule.order(many, now, Random(6), listed = listed, pin = false)
        assertTrue(more.none { v -> listed.any { it.videoId == v.videoId } })
        val joined = listed + more
        for (i in joined.indices) {
            val window = joined.subList(maxOf(0, i - 19), i + 1)
            assertTrue("joined window ending at $i", window.count { it.channelKey == "UCa" } <= 2)
        }
    }

    @Test
    fun `refreshes differ, but a clearly better video usually stays near the top`() {
        val best = scored(video("best", "UCbest"), 4.0)
        val rest = (1..40).map { scored(video("v$it", "UCv$it"), 1.0 + (it % 5) * 0.1) }
        var bestInTop5 = 0
        val firsts = HashSet<List<String>>()
        repeat(200) { seed ->
            val out = ForYouRule.order(listOf(best) + rest, now, Random(seed)).map { it.videoId }
            if (out.indexOf("best") < 5) bestInTop5++
            firsts.add(out.take(10))
        }
        assertTrue("best in the top 5 in $bestInTop5 of 200", bestInTop5 >= 190)
        assertTrue("first 10 should vary between refreshes", firsts.size > 150)
    }

    @Test
    fun `an impression discount lets unseen videos overtake`() {
        val user = UserSignals(emptyList(), emptySet(), emptySet(), impressions = mapOf("shown" to Impression(1, now - hour)))
        val seeds = listOf(watch("s", "UCs") to 1.0, watch("t", "UCt") to 1.0)
        val candidates = ForYouCandidates(related = mapOf(
            "s" to listOf(video("shown"), video("fresh")),
            "t" to listOf(video("fresh"), video("shown"))
        ))
        val s = ForYouRule.score(candidates, user, seeds, now)
        var freshFirst = 0
        repeat(500) { seed -> if (ForYouRule.order(s, now, Random(seed)).first().videoId == "fresh") freshFirst++ }
        // Scores 2.5 vs 2.5 x 0.6 = 1.5: P(fresh first) = 1 / (1 + e^(-1.0 / 0.35)) = 0.946.
        assertEquals(0.946, freshFirst / 500.0, 0.04)
    }

    // ---- version 3 (December 2026) ------------------------------------------------------------

    @Test
    fun `watched fraction is the time actually played when the log has the video`() {
        // Jumped to the end of a 10-minute video after 2 minutes: furthest point 1.0, played 0.2.
        assertEquals(0.2f, ForYouRule.watchedFraction(120, 600, 1f, logged = true), 1e-6f)
        // Watched twice (two plays added up), capped at 1.
        assertEquals(1f, ForYouRule.watchedFraction(900, 600, 1f, logged = true), 1e-6f)
        // Played before the app logged plays: the furthest point reached.
        assertEquals(0.7f, ForYouRule.watchedFraction(0, 600, 0.7f, logged = false), 1e-6f)
        // No known length: the furthest point.
        assertEquals(0.4f, ForYouRule.watchedFraction(120, 0, 0.4f, logged = true), 1e-6f)
    }

    @Test
    fun `not interested and a dislike each lower the channel by 0_25, together at most 0_5`() {
        val scaled = mapOf("UC1" to 0.8, "UC2" to 0.8)
        val a = ForYouRule.channelAffinity(scaled, disliked = mapOf("UC1" to 1.0, "UC3" to 1.0), notInterested = mapOf("UC2" to 1.0, "UC3" to 2.0))
        assertEquals(0.55, a.getValue("UC1"), 1e-9)
        assertEquals(0.55, a.getValue("UC2"), 1e-9)
        assertEquals(-0.5, a.getValue("UC3"), 1e-9)
        val many = ForYouRule.channelAffinity(emptyMap(), emptyMap(), notInterested = mapOf("UC4" to 9.0))
        assertEquals(-0.5, many.getValue("UC4"), 1e-9)
        // Quick exits are not rejections: they still add up beyond the limit (within -1..1).
        val left = ForYouRule.channelAffinity(emptyMap(), mapOf("UC5" to 4.0), quickExits = mapOf("UC5" to 2))
        assertEquals(-0.8, left.getValue("UC5"), 1e-9)
    }

    @Test
    fun `not interested in a video scores its channel's other videos lower`() {
        val user = UserSignals(
            watches = listOf(watch("w", "UC1", 1f, 48)),
            subscribed = emptySet(),
            starred = emptySet(),
            notInterestedChannels = mapOf("UC1" to listOf(now))
        )
        val plain = UserSignals(listOf(watch("w", "UC1", 1f, 48)), emptySet(), emptySet())
        val candidates = ForYouCandidates(related = mapOf("w" to listOf(video("x", channel = "UC1"))))
        val seeds = ForYouRule.seedPool(user.watches, now)
        val lowered = ForYouRule.score(candidates, user, seeds, now).single().score
        val before = ForYouRule.score(candidates, plain, seeds, now).single().score
        assertEquals(0.25, before - lowered, 1e-9)
    }

    @Test
    fun `a hidden channel is left out by id or, without an id, by name`() {
        val withId = video("a", channel = "UC1")
        val noId = video("b", channel = "", channelName = "Some Channel")
        assertTrue(ForYouRule.isExcluded(withId, emptySet(), setOf("UC1")))
        assertTrue(ForYouRule.isExcluded(noId, emptySet(), setOf("some channel")))
        assertFalse(ForYouRule.isExcluded(noId, emptySet(), setOf("UC1")))
    }

    @Test
    fun `scored videos carry the parts of their score`() {
        val user = UserSignals(listOf(watch("w", "UC1", 1f, 48)), emptySet(), emptySet())
        val candidates = ForYouCandidates(related = mapOf("w" to listOf(video("x", channel = "UC2", views = 1_000_000))))
        val s = ForYouRule.score(candidates, user, ForYouRule.seedPool(user.watches, now), now).single()
        assertEquals(2.5, s.features.getValue("rel"), 1e-9)
        assertEquals(0.25 * 6.0 / 7.0, s.features.getValue("pop"), 1e-3)
        assertEquals(1.0, s.features.getValue("new"), 1e-9)
        assertEquals(1.0, s.features.getValue("age"), 1e-9)
        assertEquals(s.score, s.features.getValue("score"), 1e-9)
        assertTrue(s.newChannel)
        assertEquals(0, s.interest)
    }

    // ---- version 6 (December 2026): softer dislikes ------------------------------------------

    @Test
    fun `a rejection counts half after 90 days`() {
        val faded = ForYouRule.fadedCounts(
            mapOf("UC1" to listOf(now, now - 90 * day, now - 180 * day), "UC2" to listOf(now + hour)),
            now
        )
        assertEquals(1.0 + 0.5 + 0.25, faded.getValue("UC1"), 1e-9)
        // A time a little ahead of the clock counts in full, not more.
        assertEquals(1.0, faded.getValue("UC2"), 1e-9)
        assertEquals(0.25, ForYouRule.rejectionPenalty(1.0, 0.0), 1e-9)
        assertEquals(0.5, ForYouRule.rejectionPenalty(1.0, 1.0), 1e-9)
        assertEquals(0.5, ForYouRule.rejectionPenalty(3.0, 2.0), 1e-9)
        assertEquals(0.375, ForYouRule.rejectionPenalty(1.0, 0.5), 1e-9)
    }

    @Test
    fun `dislikes lower a channel's other videos by 0_25 each, fading, at most 0_5`() {
        val ids = listOf("once", "thrice", "old", "mixed", "plain")
        val seeds = ids.map { watch("s$it", "UCs$it") to 1.0 }
        val candidates = ForYouCandidates(related = ids.associate { "s$it" to listOf(video(it, "UC$it")) })
        val user = UserSignals(
            watches = emptyList(), subscribed = emptySet(), starred = emptySet(),
            dislikedChannels = mapOf(
                "UConce" to dislikes(now),
                "UCthrice" to dislikes(now, now - day, now - 2 * day),
                "UCold" to dislikes(now - 90 * day),
                "UCmixed" to dislikes(now)
            ),
            notInterestedChannels = mapOf("UCmixed" to listOf(now, now))
        )
        val result = ForYouRule.score(candidates, user, seeds, now).associate { it.video.videoId to it.score }
        val plain = result.getValue("plain")
        assertEquals(2.5, plain, 1e-9)
        assertEquals(0.25, plain - result.getValue("once"), 1e-9)
        assertEquals(0.5, plain - result.getValue("thrice"), 1e-9)
        assertEquals(0.125, plain - result.getValue("old"), 1e-9)
        assertEquals(0.5, plain - result.getValue("mixed"), 1e-9)
    }

    @Test
    fun `one dislike no longer keeps a channel from being a neighbour, two do`() {
        val once = "UC" + "o".repeat(22)
        val twice = "UC" + "t".repeat(22)
        val disliked = mapOf(once to dislikes(now - day), twice to dislikes(now - 200 * day, now - 300 * day), "UCx" to dislikes())
        // Old dislikes count: the number of disliked videos, not their age, keeps a channel out.
        assertEquals(setOf(twice), ForYouRule.leftOutByDislikes(disliked))
        val related = mapOf(
            "s1" to listOf(video("a1", once), video("b1", twice)),
            "s2" to listOf(video("a2", once), video("b2", twice))
        )
        val neighbours = ForYouRule.neighbourChannels(related, mapOf("s1" to 1.0, "s2" to 1.0), ForYouRule.leftOutByDislikes(disliked))
        assertEquals(listOf(once), neighbours)
    }

    // ---- version 8 (24 December 2026): a Short's like and dislike count half -----------------

    /** A video or Short liked, saved or watched a day ago, side by side. */
    private fun signal(id: String, channel: String, liked: Boolean = false, saved: Boolean = false, short: Boolean = false, fraction: Float = 0f) =
        WatchSignal(id, channel, "Channel $channel", fraction, now - 24 * hour, false, liked, saved, isShort = short)

    @Test
    fun `a liked Short adds half as much to its strength as a seed, a save as much`() {
        val clock = ForYouRule.clock(24 * hour)
        assertEquals(1.0 * clock, ForYouRule.seedStrength(signal("v", "UC1", liked = true), now), 1e-9)
        assertEquals(0.5 * clock, ForYouRule.seedStrength(signal("s", "UC1", liked = true, short = true), now), 1e-9)
        // The decision names likes and dislikes: a save adds 0.5 for a Short as for a video.
        assertEquals(0.5 * clock, ForYouRule.seedStrength(signal("v", "UC1", saved = true), now), 1e-9)
        assertEquals(0.5 * clock, ForYouRule.seedStrength(signal("s", "UC1", saved = true, short = true), now), 1e-9)
        assertEquals(1.5 * clock, ForYouRule.seedStrength(signal("v", "UC1", liked = true, saved = true), now), 1e-9)
        assertEquals(1.0 * clock, ForYouRule.seedStrength(signal("s", "UC1", liked = true, saved = true, short = true), now), 1e-9)
        // Watching counts as for any video: only the like is halved.
        assertEquals((1.0 + 0.5) * clock, ForYouRule.seedStrength(signal("s", "UC1", liked = true, short = true, fraction = 1f), now), 1e-9)
        // A liked or saved Short is a seed as a liked or saved video is (1.5, 1.0, 0.5 here).
        val pool = ForYouRule.seedPool(
            listOf(
                signal("t", "UC3", saved = true, short = true),
                signal("s", "UC2", liked = true, saved = true, short = true),
                signal("v", "UC1", liked = true, saved = true)
            ),
            now
        )
        assertEquals(listOf("v", "s", "t"), pool.map { it.first.videoId })
    }

    @Test
    fun `a liked Short adds 0_5 to its channel, likes together at most 3`() {
        val raw = ForYouRule.rawChannelScores(
            listOf(
                signal("v1", "UCvideo", liked = true),
                signal("s1", "UCshort", liked = true, short = true),
                signal("v2", "UCmixed", liked = true), signal("s2", "UCmixed", liked = true, short = true),
                signal("s3", "UCmixed", liked = true, short = true)
            ) + (1..7).map { signal("m$it", "UCmany", liked = true, short = true) },
            subscribed = emptySet(), starred = emptySet(), now = now
        )
        assertEquals(1.0, raw.getValue("UCvideo"), 1e-9)
        assertEquals(0.5, raw.getValue("UCshort"), 1e-9)
        assertEquals(2.0, raw.getValue("UCmixed"), 1e-9)
        // 7 liked Shorts would be 3.5: likes add at most 3, as before.
        assertEquals(3.0, raw.getValue("UCmany"), 1e-9)
    }

    @Test
    fun `a disliked Short lowers its channel half as much, fading, within the same limit`() {
        val faded = ForYouRule.fadedDislikes(
            mapOf(
                "UCvideo" to listOf(Dislike(now)),
                "UCshort" to listOf(Dislike(now, isShort = true)),
                "UColdShort" to listOf(Dislike(now - 90 * day, isShort = true)),
                "UCboth" to listOf(Dislike(now), Dislike(now - 90 * day, isShort = true))
            ),
            now
        )
        assertEquals(1.0, faded.getValue("UCvideo"), 1e-9)
        assertEquals(0.5, faded.getValue("UCshort"), 1e-9)
        assertEquals(0.25, faded.getValue("UColdShort"), 1e-9)
        assertEquals(1.25, faded.getValue("UCboth"), 1e-9)

        // In the score: 0.25 off for a disliked video, 0.125 for a disliked Short, at most 0.5 in all.
        val ids = listOf("video", "short", "twoShorts", "manyShorts", "plain")
        val seeds = ids.map { watch("s$it", "UCs$it") to 1.0 }
        val candidates = ForYouCandidates(related = ids.associate { "s$it" to listOf(video(it, "UC$it")) })
        val user = UserSignals(
            watches = emptyList(), subscribed = emptySet(), starred = emptySet(),
            dislikedChannels = mapOf(
                "UCvideo" to listOf(Dislike(now)),
                "UCshort" to listOf(Dislike(now, isShort = true)),
                "UCtwoShorts" to List(2) { Dislike(now, isShort = true) },
                "UCmanyShorts" to List(6) { Dislike(now, isShort = true) }
            )
        )
        val result = ForYouRule.score(candidates, user, seeds, now).associate { it.video.videoId to it.score }
        val plain = result.getValue("plain")
        assertEquals(0.25, plain - result.getValue("video"), 1e-9)
        assertEquals(0.125, plain - result.getValue("short"), 1e-9)
        assertEquals(0.25, plain - result.getValue("twoShorts"), 1e-9)
        assertEquals(0.5, plain - result.getValue("manyShorts"), 1e-9)
    }

    @Test
    fun `two disliked Shorts count as one disliked video towards leaving a channel out`() {
        fun ch(c: Char) = "UC" + c.toString().repeat(22)
        val disliked = mapOf(
            ch('a') to listOf(Dislike(now, isShort = true)),                               // 0.5
            ch('b') to List(2) { Dislike(now, isShort = true) },                           // 1
            ch('c') to List(3) { Dislike(now, isShort = true) },                           // 1.5
            ch('d') to List(4) { Dislike(now - 300 * day, isShort = true) },               // 2: out, however old
            ch('e') to listOf(Dislike(now)) + List(2) { Dislike(now, isShort = true) },   // 2: out
            ch('f') to listOf(Dislike(now), Dislike(now, isShort = true)),                 // 1.5
            ch('g') to listOf(Dislike(now), Dislike(now))                                  // 2: out, as before
        )
        assertEquals(setOf(ch('d'), ch('e'), ch('g')), ForYouRule.leftOutByDislikes(disliked))
        // Neither followed (D) nor a neighbour (N).
        val watches = disliked.keys.map { watch("w$it", it, 1f, hoursAgo = 0) }
        assertEquals(setOf(ch('a'), ch('b'), ch('c'), ch('f')), ForYouRule.watchedChannels(watches, emptySet(), emptySet(), disliked, now).toSet())
        val related = mapOf(
            "s1" to disliked.keys.mapIndexed { i, c -> video("x$i", c) },
            "s2" to disliked.keys.mapIndexed { i, c -> video("y$i", c) }
        )
        val neighbours = ForYouRule.neighbourChannels(related, mapOf("s1" to 1.0, "s2" to 1.0), ForYouRule.leftOutByDislikes(disliked))
        assertEquals(setOf(ch('a'), ch('b'), ch('c'), ch('f')), neighbours.toSet())
    }
}
