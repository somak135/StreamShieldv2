package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.random.Random

/** The Music tab's "For you" rule, version 1 (pure Kotlin, no Android). */
class MusicForYouRuleTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour
    private val now = 1_000L * day

    private fun song(
        id: String,
        artist: String = "Artist $id",
        channel: String = "",
        source: MusicSource = MusicSource.UP_NEXT,
        duration: Int = 200,
        daysOld: Long = 0,
        views: Long = 0,
        title: String = "Song $id"
    ) = MusicSong(id, title, artist, channel, duration, views, if (daysOld > 0) now - daysOld * day else 0L, false, source)

    private fun play(
        id: String,
        artist: String = "Artist $id",
        channel: String = "",
        fraction: Float = 1f,
        hoursAgo: Long = 24 * 20,
        plays: Int = 1,
        liked: Boolean = false,
        saved: Boolean = false
    ) = SongPlay(id, channel, artist, fraction, now - hoursAgo * hour, plays, liked, saved)

    private fun scoreOf(list: List<ScoredSong>, id: String) = list.firstOrNull { it.song.videoId == id }?.score

    // ---- artists and seeds -------------------------------------------------------------------

    @Test
    fun `artist key ignores the Topic suffix and case`() {
        assertEquals("coldplay", MusicForYouRule.artistKey("Coldplay - Topic", "UCx"))
        assertEquals("coldplay", MusicForYouRule.artistKey(" COLDPLAY ", "UCy"))
        assertEquals("UCz", MusicForYouRule.artistKey("", "UCz"))
    }

    @Test
    fun `seed strength grows with play count, likes, saves and a recent session`() {
        val clock = ForYouRule.clock(30 * day)
        val once = MusicForYouRule.seedStrength(play("a", hoursAgo = 30 * 24), now)
        assertEquals(clock, once, 1e-9)
        val often = MusicForYouRule.seedStrength(play("a", hoursAgo = 30 * 24, plays = 4), now)
        assertEquals(clock * (1 + ln(4.0)), often, 1e-9)
        val liked = MusicForYouRule.seedStrength(play("a", hoursAgo = 30 * 24, liked = true, saved = true), now)
        assertEquals(clock + 1.0 + 0.5, liked, 1e-9)
        val justNow = MusicForYouRule.seedStrength(play("a", hoursAgo = 1), now)
        assertEquals(ForYouRule.clock(hour) * 1.5, justNow, 1e-9)
    }

    @Test
    fun `seed pool keeps recent songs listened to at least half, liked or saved`() {
        val pool = MusicForYouRule.seedPool(
            listOf(
                play("full"),
                play("half", fraction = 0.5f),
                play("skipped", fraction = 0.2f),
                play("skippedLiked", fraction = 0.2f, liked = true),
                play("old", hoursAgo = 61 * 24)
            ),
            now
        ).map { it.first.videoId }.toSet()
        assertEquals(setOf("full", "half", "skippedLiked"), pool)
    }

    @Test
    fun `seeds to fetch skip seeds with a fresh related list`() {
        val pool = (1..10).map { play("s$it") to 1.0 }
        val picked = MusicForYouRule.seedsToFetch(pool, { it == "s1" || it == "s2" }, 4, Random(1))
        assertEquals(4, picked.size)
        assertTrue(picked.none { it.videoId == "s1" || it.videoId == "s2" })
    }

    @Test
    fun `followed artists use the channel of their played songs and a minimum score`() {
        val topic = "UC" + "t".repeat(22)
        val other = "UC" + "o".repeat(22)
        val plays = listOf(
            play("a", "Band - Topic", topic, hoursAgo = 1, plays = 3),
            play("b", "Band - Topic", topic, hoursAgo = 2),
            play("c", "Quiet", other, fraction = 0.5f, hoursAgo = 24 * 50)
        )
        assertEquals(listOf(topic), MusicForYouRule.followedArtists(plays, emptySet(), emptyMap(), now))
        // One disliked song: still followed; two: no longer.
        assertEquals(listOf(topic), MusicForYouRule.followedArtists(plays, emptySet(), mapOf("band" to listOf(now - day)), now))
        assertTrue(MusicForYouRule.followedArtists(plays, emptySet(), mapOf("band" to listOf(now - day, now - 2 * day)), now).isEmpty())
        assertTrue(MusicForYouRule.followedArtists(plays, setOf(topic), emptyMap(), now).isEmpty())
    }

    // ---- scoring -----------------------------------------------------------------------------

    @Test
    fun `songs listed by more and stronger seeds count more, queues and radios alike`() {
        val seeds = listOf(play("seedA") to 2.0, play("seedB") to 1.0)
        val candidates = MusicCandidates(
            upNext = mapOf("seedA" to listOf(song("x"), song("both")), "seedB" to listOf(song("both"))),
            related = mapOf("seedA" to listOf(song("r", source = MusicSource.RELATED)))
        )
        val scored = MusicForYouRule.score(candidates, MusicSignals(emptyList()), seeds, now)
        assertEquals(2.5, scoreOf(scored, "both")!!, 1e-9)
        // First in seedA's queue and first in its radio: the same.
        assertEquals(scoreOf(scored, "x")!!, scoreOf(scored, "r")!!, 1e-9)
        assertTrue(scoreOf(scored, "x")!! < 2.5)
        assertEquals(setOf(MusicSource.UP_NEXT), scored.first { it.song.videoId == "x" }.sources)
        assertEquals(setOf(MusicSource.RELATED), scored.first { it.song.videoId == "r" }.sources)
    }

    @Test
    fun `recently played, not interested, seeds and odd lengths are left out`() {
        val seeds = listOf(play("seed") to 1.0)
        val candidates = MusicCandidates(
            upNext = mapOf(
                "seed" to listOf(
                    song("seed"), song("recent"), song("olderPlay"), song("notInterested"),
                    song("long", duration = 16 * 60), song("short", duration = 30), song("unknown", duration = 0), song("ok")
                )
            )
        )
        val signals = MusicSignals(
            plays = listOf(play("recent", hoursAgo = 5 * 24), play("olderPlay", hoursAgo = 20 * 24)),
            excludedIds = setOf("notInterested")
        )
        val ids = MusicForYouRule.score(candidates, signals, seeds, now).map { it.song.videoId }.toSet()
        assertEquals(setOf("olderPlay", "unknown", "ok"), ids)
    }

    @Test
    fun `artist affinity joins Topic channels and artist names`() {
        val seeds = listOf(play("seed1") to 1.0, play("seed2") to 1.0)
        val candidates = MusicCandidates(upNext = mapOf(
            "seed1" to listOf(song("fav", artist = "Band")), "seed2" to listOf(song("new", artist = "Stranger"))
        ))
        val signals = MusicSignals(plays = listOf(play("old1", "Band - Topic", "UCt", hoursAgo = 30 * 24)))
        val scored = MusicForYouRule.score(candidates, signals, seeds, now)
        assertEquals(1.0, scoreOf(scored, "fav")!! - scoreOf(scored, "new")!!, 1e-9)
    }

    @Test
    fun `a disliked artist scores lower`() {
        val seeds = listOf(play("seed1") to 1.0, play("seed2") to 1.0)
        val candidates = MusicCandidates(upNext = mapOf(
            "seed1" to listOf(song("a", artist = "Loud")), "seed2" to listOf(song("b", artist = "Calm"))
        ))
        val scored = MusicForYouRule.score(candidates, MusicSignals(emptyList(), dislikedArtists = mapOf("loud" to listOf(now))), seeds, now)
        assertEquals(0.25, scoreOf(scored, "b")!! - scoreOf(scored, "a")!!, 1e-9)
    }

    @Test
    fun `artist uploads count for 60 days, halving every 14`() {
        val candidates = MusicCandidates(
            artistUploads = listOf(
                song("today", source = MusicSource.ARTIST, daysOld = 0),
                song("twoWeeks", source = MusicSource.ARTIST, daysOld = 14),
                song("tooOld", source = MusicSource.ARTIST, daysOld = 61)
            ).map { if (it.videoId == "today") it.copy(publishedAt = now) else it }
        )
        val scored = MusicForYouRule.score(candidates, MusicSignals(emptyList()), emptyList(), now)
        assertEquals(1.5, scoreOf(scored, "today")!!, 1e-9)
        assertEquals(0.75, scoreOf(scored, "twoWeeks")!!, 1e-9)
        assertEquals(null, scoreOf(scored, "tooOld"))
    }

    @Test
    fun `songs shown without being opened fade`() {
        val seeds = listOf(play("seed1") to 1.0, play("seed2") to 1.0)
        val candidates = MusicCandidates(upNext = mapOf("seed1" to listOf(song("a")), "seed2" to listOf(song("b"))))
        val signals = MusicSignals(emptyList(), impressions = mapOf("a" to Impression(2, now - day), "b" to Impression(2, now - 4 * day)))
        val scored = MusicForYouRule.score(candidates, signals, seeds, now)
        assertEquals(2.5 * 0.36, scoreOf(scored, "a")!!, 1e-6)
        assertEquals(2.5, scoreOf(scored, "b")!!, 1e-9)
    }

    @Test
    fun `popularity adds up to a quarter point`() {
        val seeds = listOf(play("seed1") to 1.0, play("seed2") to 1.0)
        val candidates = MusicCandidates(related = mapOf(
            "seed1" to listOf(song("hit", views = 10_000_000L)), "seed2" to listOf(song("niche"))
        ))
        val scored = MusicForYouRule.score(candidates, MusicSignals(emptyList()), seeds, now)
        assertEquals(0.25, scoreOf(scored, "hit")!! - scoreOf(scored, "niche")!!, 1e-6)
    }

    // ---- order ---------------------------------------------------------------------------------

    @Test
    fun `at most two songs of an artist in any twenty`() {
        val scored = (1..4).map { ScoredSong(song("a$it", artist = "Same"), 5.0, setOf(MusicSource.UP_NEXT), 0) } +
            (1..40).map { ScoredSong(song("o$it"), 1.0, setOf(MusicSource.UP_NEXT), 0) }
        val list = MusicForYouRule.order(scored, Random(7))
        assertEquals(44, list.size)
        assertEquals("Same", list[0].artist)                     // the best songs still lead
        for (start in 0..list.size - 20) {
            val window = list.subList(start, start + 20)
            assertTrue(window.count { it.artist == "Same" } <= 2)
        }
    }

    @Test
    fun `higher scores tend to come first and listed songs are left out`() {
        val scored = listOf(
            ScoredSong(song("top"), 4.0, setOf(MusicSource.UP_NEXT), 0),
            ScoredSong(song("low"), 0.1, setOf(MusicSource.UP_NEXT), 0)
        )
        var topFirst = 0
        repeat(200) { seed -> if (MusicForYouRule.order(scored, Random(seed)).first().videoId == "top") topFirst++ }
        assertTrue(topFirst > 190)
        val more = MusicForYouRule.order(scored, Random(1), listed = listOf(song("top")))
        assertEquals(listOf("low"), more.map { it.videoId })
        assertFalse(more.any { it.videoId == "top" })
    }

    // ---- version 2 (December 2026) ------------------------------------------------------------

    @Test
    fun `a new listener's pool is filled from YouTube Music's home`() {
        val home = listOf(song("h1"), song("h2"), song("h2"), song("h3"), song("h4"), song("h5"), song("h6"), song("h7"))
        val empty = MusicForYouRule.withNewListenerSeeds(emptyList(), home, now)
        assertEquals(listOf("h1", "h2", "h3", "h4", "h5", "h6"), empty.map { it.first.videoId })
        assertTrue(empty.all { it.second == 1.0 })
        // One song of their own: topped up to 6, home songs at half strength.
        val own = MusicForYouRule.seedPool(listOf(play("mine")), now)
        val one = MusicForYouRule.withNewListenerSeeds(own, home, now)
        assertEquals(6, one.size)
        assertEquals("mine", one.first().first.videoId)
        assertTrue(one.drop(1).all { it.second == 0.5 })
        // Three songs of their own: unchanged.
        val three = MusicForYouRule.seedPool(listOf(play("a"), play("b"), play("c")), now)
        assertEquals(three, MusicForYouRule.withNewListenerSeeds(three, home, now))
    }

    @Test
    fun `new listener seeds bring their radios into the list`() {
        val pool = MusicForYouRule.withNewListenerSeeds(emptyList(), listOf(song("h1")), now)
        val candidates = MusicCandidates(related = mapOf("h1" to listOf(song("r1", source = MusicSource.RELATED), song("r2", source = MusicSource.RELATED))))
        val scored = MusicForYouRule.score(candidates, MusicSignals(emptyList()), pool, now)
        assertEquals(setOf("r1", "r2"), scored.map { it.song.videoId }.toSet())
    }

    @Test
    fun `not interested lowers the artist a little`() {
        val plays = listOf(play("a", artist = "X", plays = 3), play("b", artist = "Y", plays = 3))
        val plain = MusicForYouRule.artistAffinity(plays, emptyMap(), now)
        val lowered = MusicForYouRule.artistAffinity(plays, emptyMap(), now, notInterested = mapOf("x" to 1.0))
        assertEquals(0.25, plain.getValue("x") - lowered.getValue("x"), 1e-9)
        assertEquals(plain.getValue("y"), lowered.getValue("y"), 1e-9)
    }

    @Test
    fun `a hidden artist is left out by name as well as by channel`() {
        assertTrue(MusicForYouRule.isExcluded(song("s", artist = "Some Artist - Topic"), emptySet(), setOf("some artist")))
        assertTrue(MusicForYouRule.isExcluded(song("s", channel = "UC1"), emptySet(), setOf("UC1")))
        assertFalse(MusicForYouRule.isExcluded(song("s", artist = "Other"), emptySet(), setOf("some artist")))
    }

    // ---- version 5 (December 2026): softer dislikes ------------------------------------------

    @Test
    fun `dislikes lower an artist by 0_25 each, fading over 90 days, at most 0_5 with not interested`() {
        val names = listOf("Once", "Thrice", "Old", "Mixed", "Plain")
        val seeds = names.map { play("seed$it") to 1.0 }
        val candidates = MusicCandidates(upNext = names.associate { "seed$it" to listOf(song(it.lowercase(), artist = it)) })
        val signals = MusicSignals(
            plays = emptyList(),
            dislikedArtists = mapOf(
                "once" to listOf(now),
                "thrice" to listOf(now, now - day, now - 2 * day),
                "old" to listOf(now - 90 * day),
                "mixed" to listOf(now)
            ),
            notInterestedArtists = mapOf("mixed" to listOf(now, now - 90 * day))
        )
        val scored = MusicForYouRule.score(candidates, signals, seeds, now)
        val plain = scoreOf(scored, "plain")!!
        assertEquals(2.5, plain, 1e-9)
        assertEquals(0.25, plain - scoreOf(scored, "once")!!, 1e-9)
        assertEquals(0.5, plain - scoreOf(scored, "thrice")!!, 1e-9)
        assertEquals(0.125, plain - scoreOf(scored, "old")!!, 1e-9)
        // 0.25 + 0.25 + 0.125 = 0.625, at most 0.5.
        assertEquals(0.5, plain - scoreOf(scored, "mixed")!!, 1e-9)
        assertEquals(0.375, MusicForYouRule.rejectionPenalty(1.0, 0.5), 1e-9)
    }

    @Test
    fun `an artist with one disliked song can still be suggested as similar, not with two`() {
        val once = "UC" + "o".repeat(22)
        val twice = "UC" + "t".repeat(22)
        val disliked = mapOf("once" to listOf(now - day), "twice" to listOf(now - 100 * day, now - 200 * day))
        assertEquals(setOf("twice"), MusicForYouRule.leftOutByDislikes(disliked))
        val similar = mapOf("seed" to listOf(once to "Once", twice to "Twice"))
        val picked = MusicForYouRule.similarArtists(similar, mapOf("seed" to 1.0), MusicForYouRule.leftOutByDislikes(disliked))
        assertEquals(listOf(once), picked)
    }
}
