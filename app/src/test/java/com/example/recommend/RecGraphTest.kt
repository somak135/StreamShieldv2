package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/** The recommendation graph, interests, the place order, and the version 4 / 3 rule parts. */
class RecGraphTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour
    private val now = 1_000L * day

    // ---- the walk -------------------------------------------------------------------------------

    @Test
    fun `the walk favours what is close to the seeds and sums to one`() {
        val g = RecGraph()
        g.edge("v:s", "v:a", 1.0)
        g.edge("v:a", "v:b", 1.0)
        g.edge("v:b", "v:c", 1.0)
        val p = g.ppr(mapOf("v:s" to 1.0))
        assertEquals(1.0, p.values.sum(), 1e-9)
        assertTrue(p.getValue("v:a") > p.getValue("v:b"))
        assertTrue(p.getValue("v:b") > p.getValue("v:c"))
    }

    @Test
    fun `a video listed by two seeds beats one listed once, first places weigh more`() {
        val g = RecGraph()
        g.edge("v:s1", "v:both", RecGraph.rankWeight(0))
        g.edge("v:s2", "v:both", RecGraph.rankWeight(0))
        g.edge("v:s1", "v:once", RecGraph.rankWeight(0))
        g.edge("v:s2", "v:late", RecGraph.rankWeight(9))
        g.edge("v:s2", "v:early", RecGraph.rankWeight(0))
        val p = g.ppr(mapOf("v:s1" to 1.0, "v:s2" to 1.0))
        assertTrue(p.getValue("v:both") > p.getValue("v:once"))
        assertTrue(p.getValue("v:early") > p.getValue("v:late"))
        assertEquals(1.0, RecGraph.rankWeight(0), 1e-12)
        assertEquals(1 / sqrt(10.0), RecGraph.rankWeight(9), 1e-12)
    }

    @Test
    fun `a new upload reaches the seeds through its channel`() {
        val g = RecGraph()
        g.edge("v:seed", "c:UCa", RecGraph.CHANNEL_EDGE)
        g.edge("v:upload", "c:UCa", RecGraph.CHANNEL_EDGE)
        g.edge("v:stranger", "c:UCb", RecGraph.CHANNEL_EDGE)
        val p = g.ppr(mapOf("v:seed" to 1.0))
        assertTrue((p["v:upload"] ?: 0.0) > 0.0)
        assertEquals(0.0, p["v:stranger"] ?: 0.0, 0.0)
    }

    @Test
    fun `no seeds in the graph, no walk`() {
        val g = RecGraph()
        g.edge("v:a", "v:b", 1.0)
        assertTrue(g.ppr(mapOf("v:unknown" to 1.0)).isEmpty())
    }

    // ---- interests --------------------------------------------------------------------------------

    @Test
    fun `seeds of one channel, listing each other or sharing two videos are one interest`() {
        val seeds = listOf("a1" to 3.0, "a2" to 1.0, "b1" to 2.0, "b2" to 2.0, "c" to 1.0, "d1" to 0.5, "d2" to 0.5)
        val groupOf = mapOf("a1" to "UCa", "a2" to "UCa", "b1" to "UCb1", "b2" to "UCb2", "c" to "UCc", "d1" to "UCd1", "d2" to "UCd2")
        val lists = mapOf(
            "b1" to setOf("x", "y", "z"), "b2" to setOf("x", "y"),       // share 2
            "c" to setOf("x"),                                           // shares 1 only
            "d1" to setOf("d2")                                          // lists the other
        )
        val i = RecGraph.interests(seeds, groupOf, lists)
        assertEquals(i["a1"], i["a2"])
        assertEquals(i["b1"], i["b2"])
        assertEquals(i["d1"], i["d2"])
        assertFalse(i["c"] == i["b1"])
        // Strongest first: b (4) before a (4)? equal: a (3 + 1) and b (2 + 2) tie; then c (1), d (1).
        assertEquals(setOf(0, 1), setOf(i.getValue("a1"), i.getValue("b1")))
    }

    @Test
    fun `interests past six share the last, shares follow strength to the power 0_7`() {
        val seeds = (1..9).map { "s$it" to it.toDouble() }
        val i = RecGraph.interests(seeds, seeds.associate { it.first to "UC${it.first}" }, emptyMap())
        assertEquals(0, i["s9"])
        assertEquals(5, i["s4"])
        assertEquals(5, i["s1"])
        val shares = RecGraph.shares(mapOf("a" to 0, "b" to 1), mapOf("a" to 4.0, "b" to 1.0))
        val expected = 4.0.pow(0.7) / (4.0.pow(0.7) + 1.0)
        assertEquals(expected, shares.getValue(0), 1e-9)
        assertEquals(1.0, shares.values.sum(), 1e-9)
    }

    // ---- the order of places -------------------------------------------------------------------------

    private fun item(id: String, kind: SlotKind, interest: Int = 0, score: Double = 1.0, group: String = "g$id") =
        Slotted(id, id, score, group, interest, kind)

    @Test
    fun `every third place a subscription, one in four new, the rest by interest`() {
        val items = (1..30).map { item("o$it", SlotKind.OTHER) } + (1..30).map { item("s$it", SlotKind.SUBSCRIPTION) } +
            (1..30).map { item("n$it", SlotKind.NEW) }
        val out = RecOrder.order(items, Random(3), 0.35, RecOrder.HOME_PATTERN, emptyMap(), 20, 2, 48)
        val kinds = out.map { it.first() }
        for (i in kinds.indices) {
            when (RecOrder.HOME_PATTERN[i % 12]) {
                'S' -> assertEquals("place $i", 's', kinds[i])
                'N' -> assertEquals("place $i", 'n', kinds[i])
                else -> assertEquals("place $i", 'o', kinds[i])
            }
        }
        assertEquals(12, kinds.count { it == 'n' })     // 1 in 4 of 48
        assertEquals(16, kinds.count { it == 's' })     // 1 in 3
    }

    @Test
    fun `a kind with nothing left gives its places to the others`() {
        val items = (1..10).map { item("o$it", SlotKind.OTHER) }
        val out = RecOrder.order(items, Random(1), 0.35, RecOrder.HOME_PATTERN, emptyMap(), 20, 2, 50)
        assertEquals(10, out.size)
        val music = RecOrder.order((1..8).map { item("n$it", SlotKind.NEW) }, Random(1), 0.35, RecOrder.MUSIC_PATTERN, emptyMap(), 20, 2, 50)
        assertEquals(8, music.size)
    }

    @Test
    fun `interests get places in proportion to their shares`() {
        val items = (1..60).map { item("a$it", SlotKind.OTHER, interest = 0) } + (1..60).map { item("b$it", SlotKind.OTHER, interest = 1) }
        val out = RecOrder.order(items, Random(5), 0.35, RecOrder.MUSIC_PATTERN, mapOf(0 to 0.75, 1 to 0.25), 20, 2, 40)
        val a = out.count { it.startsWith("a") }
        assertEquals(30, a)             // 0.75 of 40, kept close at every point
        val first8 = out.take(8).count { it.startsWith("a") }
        assertTrue(first8 in 5..7)
    }

    @Test
    fun `channel spacing still holds`() {
        val items = (1..4).map { item("same$it", SlotKind.OTHER, score = 5.0, group = "UCsame") } + (1..40).map { item("o$it", SlotKind.NEW) }
        val out = RecOrder.order(items, Random(2), 0.35, RecOrder.MUSIC_PATTERN, emptyMap(), 20, 2, 44)
        assertEquals(44, out.size)
        assertTrue(out[0].startsWith("same"))       // the best still lead
        for (start in 0..out.size - 20) assertTrue(out.subList(start, start + 20).count { it.startsWith("same") } <= 2)
    }

    // ---- version 4 / 3 rule parts ------------------------------------------------------------------

    private fun video(id: String, channel: String, name: String = "Channel $channel") =
        ForYouVideo(id, "Video $id", channel, name, 600, 0, now - day, "", false, ForYouSource.RELATED)

    @Test
    fun `neighbour channels are in the lists of two seeds, not known, not Topic`() {
        val a = "UC" + "a".repeat(22)
        val b = "UC" + "b".repeat(22)
        val c = "UC" + "c".repeat(22)
        val known = "UC" + "k".repeat(22)
        val topic = "UC" + "t".repeat(22)
        val related = mapOf(
            "s1" to listOf(video("1", a), video("2", b), video("3", known), video("4", topic, "Band - Topic"), video("5", c)),
            "s2" to listOf(video("6", b), video("7", a), video("8", known), video("9", topic, "Band - Topic")),
            "s3" to listOf(video("10", c))
        )
        val chosen = ForYouRule.neighbourChannels(related, mapOf("s1" to 1.0, "s2" to 1.0, "s3" to 0.1), setOf(known))
        // a and b: in two seeds' lists each (first and second place, equal); c: in s1 (5th) and s3 (weak).
        assertEquals(setOf(a, b, c), chosen.toSet())
        assertEquals(c, chosen.last())
        val one = ForYouRule.neighbourChannels(mapOf("s1" to related.getValue("s1")), mapOf("s1" to 1.0), emptySet())
        assertTrue(one.isEmpty())
    }

    @Test
    fun `similar artists not listened to, by seed strength and place`() {
        val x = "UC" + "x".repeat(22)
        val y = "UC" + "y".repeat(22)
        val heard = "UC" + "h".repeat(22)
        val similar = mapOf(
            "s1" to listOf(heard to "Heard", y to "Why", x to "Ex"),
            "s2" to listOf(x to "Ex")
        )
        val out = MusicForYouRule.similarArtists(similar, mapOf("s1" to 1.0, "s2" to 1.0), setOf(heard, "why"))
        assertEquals(listOf(x), out)
    }

    @Test
    fun `quick exits are short, not liked, settled and recent`() {
        val t = now - 2 * hour
        assertTrue(ForYouRule.isQuickExit(10, 0.05f, t, liked = false, saved = false, now = now))
        assertFalse(ForYouRule.isQuickExit(40, 0.05f, t, liked = false, saved = false, now = now))       // 40 s
        assertFalse(ForYouRule.isQuickExit(10, 0.3f, t, liked = false, saved = false, now = now))        // a 30-second clip
        assertFalse(ForYouRule.isQuickExit(10, 0.05f, t, liked = true, saved = false, now = now))
        assertFalse(ForYouRule.isQuickExit(10, 0.05f, now - 5 * 60_000L, liked = false, saved = false, now = now))   // may still play
        assertFalse(ForYouRule.isQuickExit(10, 0.05f, now - 31 * day, liked = false, saved = false, now = now))
    }

    @Test
    fun `engagement counts 40 minutes of a long video fully`() {
        fun w(fraction: Float, sec: Int) = WatchSignal("v", "UC1", "C", fraction, now, false, false, false, sec)
        assertEquals(0.2, ForYouRule.engagement(w(0.2f, 60)), 1e-6)
        assertEquals(0.5, ForYouRule.engagement(w(0.2f, 20 * 60)), 1e-9)
        assertEquals(1.0, ForYouRule.engagement(w(0.3f, 90 * 60)), 1e-9)
    }

    @Test
    fun `quick exits lower their channel and new channels are marked`() {
        val sub = "UC" + "s".repeat(22)
        val user = UserSignals(
            watches = listOf(WatchSignal("w", "UCwatched", "W", 1f, now - day, false, false, false)),
            subscribed = setOf(sub), starred = emptySet(),
            quickExitChannels = mapOf("UCleft" to 2)
        )
        val seeds = listOf(user.watches[0] to 1.0)
        val candidates = ForYouCandidates(related = mapOf("w" to listOf(
            video("fromWatched", "UCwatched"), video("fromSub", sub), video("fromNew", "UCnew"), video("fromLeft", "UCleft")
        )))
        val r = ForYouRule.score(candidates, user, seeds, now).associateBy { it.video.videoId }
        assertFalse(r.getValue("fromWatched").newChannel)
        assertFalse(r.getValue("fromSub").newChannel)
        assertTrue(r.getValue("fromNew").newChannel)
        assertEquals(-0.3, r.getValue("fromLeft").features.getValue("chan"), 1e-9)
    }

    @Test
    fun `this week's topic videos and neighbour uploads add their points`() {
        val user = UserSignals(emptyList(), emptySet(), emptySet())
        val candidates = ForYouCandidates(
            neighbourUploads = listOf(video("nb", "UCnb").copy(publishedAt = now)),
            fresh = listOf("chess" to listOf(video("f0", "UCf0"), video("f1", "UCf1")))
        )
        val r = ForYouRule.score(candidates, user, emptyList(), now).associateBy { it.video.videoId }
        assertEquals(1.0, r.getValue("nb").score, 1e-9)
        assertEquals(0.8, r.getValue("f0").score, 1e-9)
        assertEquals(0.4, r.getValue("f1").score, 1e-9)
        assertEquals(ForYouSource.NEIGHBOUR, r.getValue("nb").video.source)
        assertEquals(ForYouSource.FRESH, r.getValue("f0").video.source)
    }

    @Test
    fun `a favourite not played lately comes back, by what links to it`() {
        fun play(id: String, daysAgo: Long) = SongPlay(id, "", "Artist $id", 1f, now - daysAgo * day, 3, false, false)
        val old = play("oldFav", 30)
        val recent = play("recentFav", 3)
        val seeds = listOf(old to 1.0, recent to 1.0, play("s", 1) to 1.0)
        fun song(id: String) = MusicSong(id, "Song $id", "Artist $id", "", 200, 0, 0, false, MusicSource.UP_NEXT)
        val candidates = MusicCandidates(upNext = mapOf("s" to listOf(song("oldFav"), song("recentFav"), song("other"))))
        val signals = MusicSignals(plays = listOf(old, recent))
        val r = MusicForYouRule.score(candidates, signals, seeds, now).associateBy { it.song.videoId }
        assertTrue("oldFav" in r)               // played 30 days ago: may come back
        assertFalse("recentFav" in r)           // played 3 days ago: in Speed dial
        // Only what reaches it through the graph counts, not the walk's returns to it.
        assertTrue(r.getValue("oldFav").features.getValue("rel") <= 2.5 + 1e-9)
        assertFalse(r.getValue("oldFav").newArtist)
        assertTrue(r.getValue("other").newArtist)
    }
}
