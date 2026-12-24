package com.example.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.exp
import kotlin.random.Random

/** The learned ranking: labels, the Bayesian fit with the rule as prior, Thompson sampling. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecRankerTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour
    private val now = 1_000L * day

    @Test
    fun `with no data the model is the rule`() {
        val r = RecRanker.home()
        val m = r.fit(emptyList(), now)!!
        assertEquals(0, m.rows)
        assertEquals(RecRanker.INTERCEPT_MEAN, m.theta[0], 0.0)
        val i = r.names.indexOf("rel") + 1
        assertEquals(1.0, m.theta[i], 0.0)
        assertEquals(-0.5, m.theta[r.names.indexOf("imp") + 1], 0.0)
        // Too few picks: the rule's own score ranks.
        val learner = RecLearner(androidx.test.core.app.ApplicationProvider.getApplicationContext(), r, "rec_model_test.json", music = false)
        assertNull(learner.scores(m, mapOf("a" to mapOf("rel" to 1.0)), Random(1)))
    }

    @Test
    fun `the prior keeps the rule's order of score parts`() {
        val r = RecRanker.home()
        val m = r.prior(now)
        val strong = r.score(m.theta, mapOf("rel" to 2.5, "pop" to 0.2))
        val weak = r.score(m.theta, mapOf("rel" to 0.5, "pop" to 0.2))
        val shown = r.score(m.theta, mapOf("rel" to 2.5, "pop" to 0.2, "imp" to 2.0))
        assertTrue(strong > weak)
        assertTrue(shown < strong)
        assertEquals(2.0, strong - weak, 1e-9)
    }

    @Test
    fun `evidence moves the weights from the prior toward the truth`() {
        // Truth: relevance matters twice as much as the rule says, searches not at all.
        val r = RecRanker.home()
        val random = Random(42)
        val rows = (1..4000).map {
            val rel = random.nextDouble() * 2.5
            val srch = if (random.nextDouble() < 0.3) random.nextDouble() else 0.0
            val x = r.vector(mapOf("rel" to rel, "srch" to srch), position = random.nextInt(30))
            val logit = -4.0 + 2.0 * rel + 0.0 * srch - 0.3 * x[r.names.indexOf(RecRanker.POSITION) + 1]
            val y = if (random.nextDouble() < 1 / (1 + exp(-logit))) 1 else 0
            RecRanker.Row(x, y, 1.0)
        }
        val m = r.fit(rows, now)!!
        val rel = m.theta[r.names.indexOf("rel") + 1]
        val srch = m.theta[r.names.indexOf("srch") + 1]
        val pos = m.theta[r.names.indexOf(RecRanker.POSITION) + 1]
        assertTrue("rel $rel", rel in 1.6..2.4)
        assertTrue("srch $srch", srch < 0.6)
        assertTrue("position $pos", pos < -0.1)
        assertEquals(4000, m.rows)
        // Position is learned but not used when ranking.
        val a = r.score(m.theta, mapOf("rel" to 1.0))
        assertEquals(m.theta[0] + rel, a, 1e-9)
    }

    @Test
    fun `thompson draws centre on what was learned and narrow with more data`() {
        val r = RecRanker.music()
        val i = r.names.indexOf("rel") + 1
        val prior = r.prior(now)
        val random = Random(7)
        val draws = (1..4000).map { r.sample(prior, random)[i] }
        assertEquals(1.0, draws.average(), 0.03)
        val sd = kotlin.math.sqrt(draws.map { (it - 1.0) * (it - 1.0) }.average())
        assertEquals(RecRanker.PRIOR_SD, sd, 0.03)
        val rows = (1..3000).map {
            val rel = random.nextDouble() * 2.5
            RecRanker.Row(r.vector(mapOf("rel" to rel), 0), if (random.nextDouble() < 1 / (1 + exp(4.0 - 1.5 * rel))) 1 else 0, 1.0)
        }
        val m = r.fit(rows, now)!!
        val after = (1..2000).map { r.sample(m, random)[i] }
        val sdAfter = kotlin.math.sqrt(after.map { (it - m.theta[i]) * (it - m.theta[i]) }.average())
        assertTrue("sd $sdAfter", sdAfter < 0.3)
    }

    @Test
    fun `outcomes of shown picks`() {
        fun shown(id: String, at: Long) = RecLog.Shown(id, at, 1, 0, emptyMap())
        val t = now - 2 * day
        val picks = listOf(
            shown("recent", now - hour),        // too recent to judge
            shown("ignored", t),
            shown("good", t),
            shown("shortSong", t),
            shown("left", t),
            shown("meh", t),
            shown("rejected", t),
            shown("liked", t),
            shown("openedLate", t),
            shown("openedNow", now - hour)       // opened 5 minutes ago: its play may go on
        )
        val opened = listOf("good", "shortSong", "left", "meh", "liked").map { RecLog.Opened(it, t + hour) } +
            RecLog.Opened("openedLate", t + 2 * day) + RecLog.Opened("openedNow", now - 5 * 60_000L)
        val plays = listOf(
            RecRanker.Play("good", t + hour + 5_000, 700, 1200),        // 700 s of 20 min: past 10 minutes
            RecRanker.Play("shortSong", t + hour, 110, 200),            // more than half of a short one
            RecRanker.Play("left", t + hour, 8, 900),
            RecRanker.Play("meh", t + hour, 200, 1200),
            RecRanker.Play("ignored", t + 3 * day, 900, 900)            // played later, not from the list
        )
        val evidence = RecRanker.Evidence(plays, rejected = mapOf("rejected" to listOf(t + hour)), liked = mapOf("liked" to t + 2 * hour))
        val out = RecRanker.outcomes(picks, opened, evidence, now, RecLog.SURFACE_HOME).associate { it.first.id to it.second }
        assertEquals(RecRanker.Outcome.PENDING, out["recent"])
        assertEquals(RecRanker.Outcome.IGNORED, out["ignored"])
        assertEquals(RecRanker.Outcome.GOOD, out["good"])
        assertEquals(RecRanker.Outcome.GOOD, out["shortSong"])
        assertEquals(RecRanker.Outcome.LEFT_AT_ONCE, out["left"])
        assertEquals(RecRanker.Outcome.OPENED_NOT_GOOD, out["meh"])
        assertEquals(RecRanker.Outcome.REJECTED, out["rejected"])
        assertEquals(RecRanker.Outcome.GOOD, out["liked"])
        assertEquals(RecRanker.Outcome.IGNORED, out["openedLate"])
        assertEquals(RecRanker.Outcome.PENDING, out["openedNow"])
        val rows = RecRanker.home().rows(out.map { (id, o) -> picks.first { it.id == id } to o })
        assertEquals(8, rows.size)
        assertEquals(3, rows.count { it.y == 1 })
        // A rejection weighs 2 (version 6 / 5; 3 before), a pick left at once 1.5, the rest 1.
        val rejected = RecRanker.home().rows(listOf(picks.first { it.id == "rejected" } to out.getValue("rejected"))).single()
        assertEquals(0, rejected.y)
        assertEquals(2.0, rejected.weight, 0.0)
        assertEquals(RecRanker.FEEDBACK_WEIGHT, rejected.weight, 0.0)
        val left = RecRanker.home().rows(listOf(picks.first { it.id == "left" } to out.getValue("left"))).single()
        assertEquals(1.5, left.weight, 0.0)
        assertEquals(listOf(1.0, 1.5, 2.0), rows.map { it.weight }.distinct().sorted())
    }

    @Test
    fun `a pick's vector reads recency from its age and the place as a log`() {
        val r = RecRanker.home()
        val x = r.vector(mapOf("age" to 7.0, "rel" to 2.0, "unknown" to 9.0), position = 3)
        assertEquals(1.0, x[0], 0.0)
        assertEquals(2.0, x[r.names.indexOf("rel") + 1], 0.0)
        assertEquals(0.5, x[r.names.indexOf(RecRanker.RECENT) + 1], 1e-12)
        assertEquals(kotlin.math.ln(4.0), x[r.names.indexOf(RecRanker.POSITION) + 1], 1e-12)
        assertEquals(0.0, r.vector(mapOf("age" to -1.0), null)[r.names.indexOf(RecRanker.RECENT) + 1], 0.0)
    }

    @Test
    fun `a model is saved and read back, only with the same features`() {
        val r = RecRanker.home()
        val m = r.fit(listOf(RecRanker.Row(r.vector(mapOf("rel" to 2.0), 0), 1, 1.0)), now)!!
        val back = r.fromJson(r.toJson(m))
        assertNotNull(back)
        assertEquals(m.theta.toList(), back!!.theta.toList())
        assertEquals(m.chol.toList(), back.chol.toList())
        assertEquals(1, back.positives)
        assertNull(RecRanker.music().fromJson(r.toJson(m)))
    }
}
