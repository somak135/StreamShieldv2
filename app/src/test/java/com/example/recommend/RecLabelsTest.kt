package com.example.recommend

import com.example.recommend.RecRanker.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the learned ranking counts (labels, version 7 / 6): openings matched to their own list,
 * page and surface (L1), and the corrections (a)-(g) (L3), on fixed timelines; and the same
 * corrections in the quick-exit rule.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecLabelsTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val now = 1_000L * day
    /** Shown two days ago: judged by now in every way. */
    private val t = now - 2 * day

    private fun shown(id: String, at: Long = t, g: Int = 5, pg: Int = 0, ch: Long = 0L) = RecLog.Shown(id, at, g, 0, emptyMap(), pg, ch)
    private fun open(id: String, at: Long = t + hour, g: Int = 5, pg: Int = 0, sf: String = RecLog.SURFACE_HOME) = RecLog.Opened(id, at, g, pg, 0, sf)
    private fun play(id: String, sec: Int, at: Long = t + hour + 5_000, dur: Int = 600, flags: Int = 0) = RecRanker.Play(id, at, sec, dur, flags)

    private fun outcomes(
        shown: List<RecLog.Shown>,
        opened: List<RecLog.Opened>,
        evidence: RecRanker.Evidence,
        surface: String = RecLog.SURFACE_HOME,
        at: Long = now
    ): List<Outcome> = RecRanker.outcomes(shown, opened, evidence, at, surface).map { it.second }

    // ---- L1: openings with context -------------------------------------------------------------

    @Test
    fun `an opening counts only for the list and page it came from`() {
        // Two lists showed the same video; it was opened from the second (generation 6).
        val picks = listOf(shown("videoAAAAAA", g = 5), shown("videoAAAAAA", at = t + minute, g = 6))
        val ev = RecRanker.Evidence(listOf(play("videoAAAAAA", 500)))
        assertEquals(listOf(Outcome.IGNORED, Outcome.GOOD), outcomes(picks, listOf(open("videoAAAAAA", g = 6)), ev))
        // Before L1 an opening had no list: both rows were good (older lines still match so).
        val legacy = RecLog.Opened("videoAAAAAA", t + hour)
        assertEquals(listOf(Outcome.GOOD, Outcome.GOOD), outcomes(picks, listOf(legacy), ev))
        // Another page of the same list does not match; a line logged before pages matches any.
        assertEquals(listOf(Outcome.IGNORED), outcomes(listOf(shown("videoAAAAAA", pg = 0)), listOf(open("videoAAAAAA", pg = 1)), ev))
        assertEquals(listOf(Outcome.GOOD), outcomes(listOf(shown("videoAAAAAA", pg = -1)), listOf(open("videoAAAAAA", pg = 1)), ev))
    }

    @Test
    fun `quick picks learn only from taps in quick picks`() {
        val picks = listOf(shown("songAAAAAAA"))
        val ev = RecRanker.Evidence(listOf(play("songAAAAAAA", 200, dur = 240)))
        val fromNewReleases = open("songAAAAAAA", sf = RecLog.SURFACE_NEW_RELEASES)
        assertEquals(listOf(Outcome.IGNORED), outcomes(picks, listOf(fromNewReleases), ev, RecLog.SURFACE_QUICK_PICKS))
        val fromQuickPicks = open("songAAAAAAA", sf = RecLog.SURFACE_QUICK_PICKS)
        assertEquals(listOf(Outcome.GOOD), outcomes(picks, listOf(fromQuickPicks), ev, RecLog.SURFACE_QUICK_PICKS))
        // Home: a For you video opened in a chip that shows For you's videos (Recent, New to
        // you) is an opening of For you, as it was before surfaces were logged.
        assertEquals(listOf(Outcome.GOOD), outcomes(picks, listOf(open("songAAAAAAA", sf = RecLog.SURFACE_HOME_CHIP)), ev))
        // But not of Quick picks, nor a Music shelf's tap of For you.
        assertEquals(listOf(Outcome.IGNORED), outcomes(picks, listOf(open("songAAAAAAA", sf = RecLog.SURFACE_HOME_CHIP)), ev, RecLog.SURFACE_QUICK_PICKS))
        assertEquals(listOf(Outcome.IGNORED), outcomes(picks, listOf(open("songAAAAAAA", sf = RecLog.SURFACE_FORGOTTEN)), ev))
    }

    // ---- L3: label corrections -------------------------------------------------------------------

    @Test
    fun `a - a rejection counts only within a day after the pick was shown`() {
        val picks = listOf(shown("videoAAAAAA"), shown("videoBBBBBB"), shown("videoCCCCCC"))
        val ev = RecRanker.Evidence(
            listOf(play("videoCCCCCC", 500)),
            rejected = mapOf(
                "videoAAAAAA" to listOf(t + 3 * hour),       // the same day: rejected
                "videoBBBBBB" to listOf(t + 30 * hour),      // later: just passed over
                "videoCCCCCC" to listOf(t - hour)            // before it was shown
            )
        )
        val out = outcomes(picks, listOf(open("videoCCCCCC")), ev)
        assertEquals(listOf(Outcome.REJECTED, Outcome.IGNORED, Outcome.GOOD), out)
    }

    @Test
    fun `a - a rejection counts once, against the latest showing before it`() {
        // Three lists of the day showed it; "Not interested" was given on the third's card.
        val picks = listOf(
            shown("videoAAAAAA", at = t, g = 5),
            shown("videoAAAAAA", at = t + 2 * hour, g = 6),
            shown("videoAAAAAA", at = t + 4 * hour, g = 7),
            shown("videoAAAAAA", at = t + 6 * hour, g = 8)     // shown after it (left out anyway)
        )
        val ev = RecRanker.Evidence(rejected = mapOf("videoAAAAAA" to listOf(t + 5 * hour)))
        val out = outcomes(picks, emptyList(), ev)
        assertEquals(listOf(Outcome.IGNORED, Outcome.IGNORED, Outcome.REJECTED, Outcome.IGNORED), out)
        // One row of weight 2, not three.
        val rows = RecRanker.home().rows(picks.zip(out))
        assertEquals(1, rows.count { it.weight == RecRanker.FEEDBACK_WEIGHT })
        // The compact path counts it the same way.
        val r = RecRanker.home()
        val compact = RecLog.ShownRows(
            picks.size, r.width, picks.map { it.id }.toTypedArray(), picks.map { it.at }.toLongArray(),
            picks.map { it.generation }.toIntArray(), IntArray(picks.size), IntArray(picks.size), LongArray(picks.size),
            DoubleArray(picks.size * r.width)
        )
        assertEquals(out, RecRanker.outcomes(compact, RecRanker.Openings(emptyList(), RecLog.SURFACE_HOME), ev, now).toList())
    }

    @Test
    fun `b - don't recommend channel weighs against the channel's picks of the day before`() {
        val ch = RecLog.channelHash("UCchannelAAAAAAAAAAAAAAA")
        val other = RecLog.channelHash("UCchannelBBBBBBBBBBBBBBB")
        val hiddenAt = t + 5 * hour
        val picks = listOf(
            shown("videoAAAAAA", ch = ch),                        // shown 5 h before: rejected
            shown("videoBBBBBB", at = hiddenAt - 2 * day, ch = ch), // 2 days before: not
            shown("videoCCCCCC", ch = other),                     // another channel
            shown("videoDDDDDD", at = hiddenAt + hour, ch = ch)   // shown after it (left out anyway)
        )
        val ev = RecRanker.Evidence(hiddenChannels = mapOf(ch to listOf(hiddenAt)))
        val out = outcomes(picks, emptyList(), ev)
        assertEquals(listOf(Outcome.REJECTED, Outcome.IGNORED, Outcome.IGNORED, Outcome.IGNORED), out)
        val rows = RecRanker.home().rows(picks.zip(out))
        assertEquals(RecRanker.FEEDBACK_WEIGHT, rows.first().weight, 0.0)
    }

    @Test
    fun `c - left at once needs under 30 s and under a quarter`() {
        val picks = listOf(shown("videoAAAAAA"), shown("songAAAAAAA"), shown("videoUNKNOWN"))
        val ev = RecRanker.Evidence(
            listOf(
                play("videoAAAAAA", 20, dur = 600),    // 20 s of 10 min: left at once
                play("songAAAAAAA", 20, dur = 60),     // a third of a short clip: not
                play("videoUNKNOWN", 20, dur = 0)      // length unknown: under 30 s is enough
            )
        )
        val out = outcomes(picks, picks.map { open(it.id) }, ev)
        assertEquals(listOf(Outcome.LEFT_AT_ONCE, Outcome.OPENED_NOT_GOOD, Outcome.LEFT_AT_ONCE), out)
    }

    @Test
    fun `d - an interrupted opening is judged only if it was played again within a day`() {
        val opened = t + hour
        val picks = listOf(shown("videoAAAAAA"), shown("videoBBBBBB"), shown("videoCCCCCC"))
        val ev = RecRanker.Evidence(
            listOf(
                // A call took the audio after 10 s; never played again.
                play("videoAAAAAA", 10, flags = RecRanker.INTERRUPTED),
                // Stopped by itself with the screen off after 8 s; played again 3 hours later
                // for 400 s of 600.
                play("videoBBBBBB", 8, flags = RecRanker.INTERRUPTED),
                play("videoBBBBBB", 400, at = opened + 3 * hour),
                // Interrupted, but it had played 45 s first: judged as usual.
                play("videoCCCCCC", 45, flags = RecRanker.INTERRUPTED)
            )
        )
        val out = outcomes(picks, picks.map { open(it.id, at = opened) }, ev)
        assertEquals(listOf(Outcome.NO_LABEL, Outcome.GOOD, Outcome.OPENED_NOT_GOOD), out)
        // Within the day it may still be played again: not judged yet.
        assertEquals(Outcome.PENDING, outcomes(picks.take(1), listOf(open("videoAAAAAA", at = opened)), ev, at = opened + 2 * hour).single())
        // Not counted at all.
        assertTrue(RecRanker.home().rows(picks.take(1).zip(out.take(1))).isEmpty())
        // Without the flag the same 10 s is a pick left at once.
        val plain = RecRanker.Evidence(listOf(play("videoAAAAAA", 10)))
        assertEquals(Outcome.LEFT_AT_ONCE, outcomes(picks.take(1), listOf(open("videoAAAAAA", at = opened)), plain).single())
    }

    @Test
    fun `d - played again within minutes counts as played again`() {
        val opened = t + hour
        val pick = listOf(shown("videoAAAAAA"))
        val open = listOf(open("videoAAAAAA", at = opened))
        // A call after 10 s; played again 5 minutes later and left after 6 s: left at once.
        val short = RecRanker.Evidence(
            listOf(
                play("videoAAAAAA", 10, flags = RecRanker.INTERRUPTED),
                play("videoAAAAAA", 6, at = opened + 5 * minute)
            )
        )
        assertEquals(Outcome.LEFT_AT_ONCE, outcomes(pick, open, short).single())
        // Played again 5 minutes later for 400 s of 600: good.
        val long = RecRanker.Evidence(
            listOf(
                play("videoAAAAAA", 10, flags = RecRanker.INTERRUPTED),
                play("videoAAAAAA", 400, at = opened + 5 * minute)
            )
        )
        assertEquals(Outcome.GOOD, outcomes(pick, open, long).single())
        // Played again but stalled again after 5 s: still nothing to judge.
        val twice = RecRanker.Evidence(
            listOf(
                play("videoAAAAAA", 10, flags = RecRanker.INTERRUPTED),
                play("videoAAAAAA", 5, at = opened + 2 * minute, flags = RecRanker.FAILED)
            )
        )
        assertEquals(Outcome.NO_LABEL, outcomes(pick, open, twice).single())
        // Played again 3 hours later for 300 s, a stall in its first seconds: judged by it.
        val later = RecRanker.Evidence(
            listOf(
                play("videoAAAAAA", 10, flags = RecRanker.INTERRUPTED),
                play("videoAAAAAA", 300, at = opened + 3 * hour, flags = RecRanker.FAILED)
            )
        )
        assertEquals(Outcome.GOOD, outcomes(pick, open, later).single())
    }

    @Test
    fun `e - a like makes a pick good only within a day after it was shown`() {
        val picks = listOf(shown("videoAAAAAA"), shown("videoBBBBBB"), shown("videoCCCCCC"))
        val ev = RecRanker.Evidence(
            picks.map { play(it.id, 5) },
            liked = mapOf(
                "videoAAAAAA" to t + 2 * hour,      // liked after watching: good
                "videoBBBBBB" to t - 30 * day,      // liked long before it was shown
                "videoCCCCCC" to t + 3 * day        // liked days later
            )
        )
        val out = outcomes(picks, picks.map { open(it.id) }, ev)
        assertEquals(listOf(Outcome.GOOD, Outcome.LEFT_AT_ONCE, Outcome.LEFT_AT_ONCE), out)
    }

    @Test
    fun `f - an opening that never started or stalled gets no label`() {
        val picks = listOf(shown("videoAAAAAA"), shown("videoBBBBBB"), shown("videoCCCCCC"))
        val ev = RecRanker.Evidence(
            listOf(
                // videoAAAAAA: opened, no play at all (network error, bot check).
                play("videoBBBBBB", 6, flags = RecRanker.FAILED),     // stalled after 6 s
                play("videoCCCCCC", 6)                                 // left after 6 s
            )
        )
        val out = outcomes(picks, picks.map { open(it.id) }, ev)
        assertEquals(listOf(Outcome.NO_LABEL, Outcome.NO_LABEL, Outcome.LEFT_AT_ONCE), out)
        assertEquals(1, RecRanker.home().rows(picks.zip(out)).size)
    }

    @Test
    fun `g - playing on another device within a day counts`() {
        val opened = t + hour
        val picks = listOf(shown("videoAAAAAA"), shown("videoBBBBBB"))
        val ev = RecRanker.Evidence(
            picks.map { play(it.id, 12, at = opened + 5_000) },
            heard = mapOf(
                // Went on on the laptop 2 hours later: 400 s.
                "videoAAAAAA" to listOf(RecRanker.Heard(400, 600, opened + 2 * hour)),
                // The laptop played it 3 days later: not this opening's play.
                "videoBBBBBB" to listOf(RecRanker.Heard(400, 600, opened + 3 * day))
            )
        )
        val out = outcomes(picks, picks.map { open(it.id, at = opened) }, ev)
        assertEquals(listOf(Outcome.GOOD, Outcome.LEFT_AT_ONCE), out)
    }

    @Test
    fun `quick exits leave out interrupted plays and videos whose plays are not all read`() {
        val opened = now - day
        assertTrue(ForYouRule.isQuickExit(10, 0.05f, opened, liked = false, saved = false, now = now))
        assertFalse(ForYouRule.isQuickExit(10, 0.05f, opened, liked = false, saved = false, now = now, interrupted = true))
        assertFalse(ForYouRule.isQuickExit(10, 0.05f, opened, liked = false, saved = false, now = now, allPlaysRead = false))
    }

    @Test
    fun `the watched fraction of a video first watched before the plays read takes the furthest point too`() {
        // 60 s of 600 read; it had been watched to the end before (furthest point 1.0).
        assertEquals(0.1f, ForYouRule.watchedFraction(60, 600, 1.0f, logged = true), 1e-6f)
        assertEquals(1.0f, ForYouRule.watchedFraction(60, 600, 1.0f, logged = true, allPlaysRead = false), 1e-6f)
        // Time played counts when it is the larger (seeks do not move the furthest point back).
        assertEquals(0.5f, ForYouRule.watchedFraction(300, 600, 0.2f, logged = true, allPlaysRead = false), 1e-6f)
        // Not in the plays read at all: the furthest point, as before.
        assertEquals(0.7f, ForYouRule.watchedFraction(0, 600, 0.7f, logged = false), 1e-6f)
    }

    @Test
    fun `channel hashes are stable 64-bit and blank keys have none`() {
        val h = RecLog.channelHash("UCchannelAAAAAAAAAAAAAAA")
        assertEquals(h, RecLog.channelHash("UCchannelAAAAAAAAAAAAAAA"))
        assertTrue(h != RecLog.channelHash("UCchannelBBBBBBBBBBBBBBB"))
        assertEquals(h, RecLog.parseHash(java.lang.Long.toHexString(h)))
        assertEquals(0L, RecLog.channelHash(" "))
        // FNV-1a 64 of "a" (a published test value).
        assertEquals("af63dc4c8601ec8c", java.lang.Long.toHexString(RecLog.channelHash("a")))
    }
}
