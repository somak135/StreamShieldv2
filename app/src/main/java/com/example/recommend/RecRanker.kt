package com.example.recommend

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The ranking learned from your own reactions (recommendation rules, version 6 / 5): a Bayesian
 * logistic regression that predicts "opened from the list and watched (or listened to) most of
 * it" from the numbers each pick's score was made of ([RecLog] keeps them with what was shown).
 *
 * The prior is the agreed hand-made rule: each score part's weight is centred on 1 (the rule adds
 * them up), the impression count on -0.5 (the rule's x 0.6 per showing), new-to-you, recency and
 * the place in the list on 0; so with little data the ranking is the rule's, and it moves only as
 * evidence builds up (prior sd [PRIOR_SD]). The place in the list is a nuisance variable: picks
 * near the top get opened more for being there; it is learned and then left out when scoring.
 * Fitted by Newton's method (maximum a posteriori); its uncertainty (the inverse Hessian, Laplace)
 * gives Thompson sampling: each new list ranks with weights drawn from that posterior, so a part
 * the model is unsure about is sometimes tried, and learned about.
 *
 * Labels: a pick is good (1) when it was opened from the list within a day of being shown and a
 * play of it began within [OPEN_PLAY_MS] of the opening that lasted at least half its length or
 * [GOOD_SEC] seconds, or it was liked; otherwise 0. An opened pick is judged [OPEN_PLAY_MS] after
 * the opening, one not opened [SETTLE_MS] after it was shown. "Not interested",
 * "Don't recommend channel" or a dislike after it was shown weigh [FEEDBACK_WEIGHT]; an opening
 * left at once weighs [FOOLED_WEIGHT].
 *
 * A rejection weighs 2 (version 6 / 5; it was 3): it says more than a pick passed over, but it
 * is one reaction to one video, which the rule already acts on (the video is left out and its
 * channel lowered, [ForYouRule.rejectionPenalty]); at 3 a single rejection outweighed the
 * evidence of three ignored picks and pulled the weights of everything that pick had.
 */
class RecRanker(
    /** Feature names, in the model's order (the intercept comes first, unnamed). */
    val names: List<String>,
    /** The prior mean of each feature's weight. */
    private val priorMean: Map<String, Double>,
    /** The prior mean of the intercept: about logit of the usual open rate. */
    private val interceptMean: Double = INTERCEPT_MEAN
) {
    data class Row(val x: DoubleArray, val y: Int, val weight: Double)

    /** A play from the play log, as labelling needs it. */
    data class Play(val videoId: String, val startedAt: Long, val listenedSec: Int, val durationSec: Int)

    /** What became of a pick that was shown. */
    enum class Outcome { PENDING, IGNORED, GOOD, OPENED_NOT_GOOD, LEFT_AT_ONCE, REJECTED }

    /** Labelled rows from what a list showed and what happened next ([outcomes]). */
    fun rows(outcomes: List<Pair<RecLog.Shown, Outcome>>): List<Row> = outcomes.mapNotNull { (s, o) ->
        val x = vector(s.features, s.position)
        when (o) {
            Outcome.PENDING -> null
            Outcome.GOOD -> Row(x, 1, 1.0)
            Outcome.IGNORED, Outcome.OPENED_NOT_GOOD -> Row(x, 0, 1.0)
            Outcome.LEFT_AT_ONCE -> Row(x, 0, FOOLED_WEIGHT)
            Outcome.REJECTED -> Row(x, 0, FEEDBACK_WEIGHT)
        }
    }

    data class Model(
        val names: List<String>,
        /** Intercept first, then [names]. */
        val theta: DoubleArray,
        /** Lower-triangular Cholesky factor of the posterior covariance (row-major, k x k). */
        val chol: DoubleArray,
        val rows: Int,
        val positives: Int,
        val fittedAt: Long
    )

    private val k: Int get() = names.size + 1

    fun priorMeans(): DoubleArray = DoubleArray(k) { i -> if (i == 0) interceptMean else priorMean[names[i - 1]] ?: 0.0 }

    private fun priorSd(i: Int): Double = if (i == 0) INTERCEPT_SD else PRIOR_SD

    /** A pick's feature vector: intercept 1, then [names] (missing = 0). */
    fun vector(features: Map<String, Double>, position: Int?): DoubleArray = DoubleArray(k) { i ->
        if (i == 0) 1.0 else {
            when (val name = names[i - 1]) {
                POSITION -> if (position == null) 0.0 else ln(1.0 + position.coerceAtLeast(0))
                RECENT -> features["age"]?.takeIf { it >= 0 }?.let { 0.5.pow(it / 7.0) } ?: 0.0
                else -> features[name]?.takeIf { it.isFinite() } ?: 0.0
            }
        }
    }

    /** The model with no data: the prior (the rule). */
    fun prior(now: Long): Model {
        val chol = DoubleArray(k * k)
        for (i in 0 until k) chol[i * k + i] = priorSd(i)
        return Model(names, priorMeans(), chol, 0, 0, now)
    }

    /** Maximum a posteriori fit (Newton's method) and the Laplace covariance. */
    fun fit(rows: List<Row>, now: Long, iterations: Int = 12): Model {
        if (rows.isEmpty()) return prior(now)
        val mu = priorMeans()
        val theta = mu.copyOf()
        var hessian = DoubleArray(k * k)
        repeat(iterations) {
            val grad = DoubleArray(k) { i -> -(theta[i] - mu[i]) / (priorSd(i) * priorSd(i)) }
            hessian = DoubleArray(k * k)
            for (i in 0 until k) hessian[i * k + i] = 1.0 / (priorSd(i) * priorSd(i))
            for (r in rows) {
                var eta = 0.0
                for (i in 0 until k) eta += theta[i] * r.x[i]
                val p = sigmoid(eta)
                val g = r.weight * (r.y - p)
                val h = r.weight * p * (1 - p)
                for (i in 0 until k) {
                    if (r.x[i] == 0.0) continue
                    grad[i] += g * r.x[i]
                    for (j in 0..i) hessian[i * k + j] += h * r.x[i] * r.x[j]
                }
            }
            for (i in 0 until k) for (j in 0 until i) hessian[j * k + i] = hessian[i * k + j]
            val step = solve(hessian, grad) ?: return@repeat
            var max = 0.0
            for (i in 0 until k) {
                theta[i] += step[i]
                max = maxOf(max, kotlin.math.abs(step[i]))
            }
            if (max < 1e-6) return@repeat
        }
        val covariance = invert(hessian) ?: return prior(now)
        val chol = cholesky(covariance) ?: return prior(now)
        return Model(names, theta, chol, rows.size, rows.count { it.y == 1 }, now)
    }

    /** Weights drawn from the posterior (Thompson sampling). */
    fun sample(model: Model, random: Random): DoubleArray {
        val z = DoubleArray(k) { gaussian(random) }
        val out = model.theta.copyOf()
        for (i in 0 until k) for (j in 0..i) out[i] += model.chol[i * k + j] * z[j]
        return out
    }

    /** A pick's ranking score with weights [theta]: the log-odds of a good pick (place left out). */
    fun score(theta: DoubleArray, features: Map<String, Double>): Double {
        val x = vector(features, position = null)
        var eta = 0.0
        for (i in 0 until k) eta += theta[i] * x[i]
        return eta
    }

    fun toJson(m: Model): JSONObject = JSONObject()
        .put("names", JSONArray(m.names))
        .put("theta", JSONArray(m.theta.toList()))
        .put("chol", JSONArray(m.chol.toList()))
        .put("rows", m.rows)
        .put("positives", m.positives)
        .put("at", m.fittedAt)

    /** A saved model, if it was made with these features. */
    fun fromJson(o: JSONObject): Model? = try {
        val n = o.getJSONArray("names")
        val saved = (0 until n.length()).map { n.getString(it) }
        if (saved != names) null else {
            val t = o.getJSONArray("theta")
            val c = o.getJSONArray("chol")
            if (t.length() != k || c.length() != k * k) null
            else Model(saved, DoubleArray(k) { t.getDouble(it) }, DoubleArray(k * k) { c.getDouble(it) }, o.optInt("rows"), o.optInt("positives"), o.optLong("at"))
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        const val POSITION = "logpos"
        const val RECENT = "recent"
        /** logit(0.03): about 3 in 100 picks shown get opened and watched. */
        const val INTERCEPT_MEAN = -3.5
        const val INTERCEPT_SD = 1.5
        const val PRIOR_SD = 0.5
        const val SETTLE_MS = 6L * 60 * 60 * 1000
        const val OPEN_WINDOW_MS = 24L * 60 * 60 * 1000
        const val OPEN_PLAY_MS = 10L * 60 * 1000
        const val GOOD_SEC = 10 * 60
        /** A rejected pick's weight (see the class: 2, not 3, so one rejection is not over-weighted). */
        const val FEEDBACK_WEIGHT = 2.0
        const val FOOLED_WEIGHT = 1.5
        /** Fewer labelled picks than this: the rule ranks alone. */
        const val MIN_ROWS = 30
        const val REFIT_MS = 6L * 60 * 60 * 1000

        /** Home's model: the parts of [ForYouRule]'s score (version 4). */
        fun home() = RecRanker(
            listOf("sub", "rel", "chup", "nb", "srch", "fresh", "pop", "chan", "imp", "new", RECENT, POSITION),
            mapOf("sub" to 1.0, "rel" to 1.0, "chup" to 1.0, "nb" to 1.0, "srch" to 1.0, "fresh" to 1.0, "pop" to 1.0, "chan" to 1.0, "imp" to -0.5)
        )

        /** The Music tab's model: the parts of [MusicForYouRule]'s score (version 3). */
        fun music() = RecRanker(
            listOf("rel", "art", "sim", "next", "pop", "artist", "imp", "new", POSITION),
            mapOf("rel" to 1.0, "art" to 1.0, "sim" to 1.0, "pop" to 1.0, "artist" to 1.0, "imp" to -0.5)
        )

        /**
         * What became of each shown pick (see the class): [opened] from the list, [plays] from the
         * play log, [rejected] video id -> when "Not interested" or a dislike was given, [liked].
         */
        fun outcomes(
            shown: List<RecLog.Shown>,
            opened: List<RecLog.Opened>,
            plays: List<Play>,
            rejected: Map<String, Long>,
            liked: Set<String>,
            now: Long
        ): List<Pair<RecLog.Shown, Outcome>> {
            val opens = opened.groupBy { it.id }.mapValues { (_, l) -> l.map { it.at }.sorted() }
            val playsOf = plays.groupBy { it.videoId }
            return shown.map { s ->
                val outcome = run {
                    rejected[s.id]?.let { if (it >= s.at) return@run Outcome.REJECTED }
                    val open = opens[s.id]?.firstOrNull { it >= s.at - SLACK_MS && it <= s.at + OPEN_WINDOW_MS }
                    // Not opened yet: it still may be (judged after SETTLE_MS); opened: its play may
                    // still go on (judged OPEN_PLAY_MS after the opening).
                    if (open == null) return@run if (now - s.at < SETTLE_MS) Outcome.PENDING else Outcome.IGNORED
                    if (now - open < OPEN_PLAY_MS) return@run Outcome.PENDING
                    val played = playsOf[s.id].orEmpty().filter { it.startedAt >= open - SLACK_MS && it.startedAt <= open + OPEN_PLAY_MS }
                    val listened = played.maxOfOrNull { it.listenedSec } ?: 0
                    val duration = played.maxOfOrNull { it.durationSec } ?: 0
                    val enough = if (duration > 0) minOf(GOOD_SEC.toDouble(), 0.5 * duration) else GOOD_SEC.toDouble()
                    when {
                        s.id in liked || listened >= enough -> Outcome.GOOD
                        listened < ForYouRule.QUICK_EXIT_SEC -> Outcome.LEFT_AT_ONCE
                        else -> Outcome.OPENED_NOT_GOOD
                    }
                }
                s to outcome
            }
        }

        /** An opening and its play may be logged a little apart. */
        private const val SLACK_MS = 60_000L

        fun sigmoid(x: Double): Double = if (x >= 0) 1.0 / (1.0 + exp(-x)) else exp(x) / (1.0 + exp(x))

        fun gaussian(random: Random): Double {
            val u = random.nextDouble().coerceIn(1e-12, 1.0)
            val v = random.nextDouble()
            return sqrt(-2.0 * ln(u)) * kotlin.math.cos(2 * Math.PI * v)
        }

        /** Solves A x = b (Gaussian elimination with partial pivoting); null if singular. */
        fun solve(a: DoubleArray, b: DoubleArray): DoubleArray? {
            val n = b.size
            val m = a.copyOf()
            val x = b.copyOf()
            for (col in 0 until n) {
                var pivot = col
                for (r in col + 1 until n) if (kotlin.math.abs(m[r * n + col]) > kotlin.math.abs(m[pivot * n + col])) pivot = r
                if (kotlin.math.abs(m[pivot * n + col]) < 1e-12) return null
                if (pivot != col) {
                    for (c in 0 until n) { val t = m[col * n + c]; m[col * n + c] = m[pivot * n + c]; m[pivot * n + c] = t }
                    val t = x[col]; x[col] = x[pivot]; x[pivot] = t
                }
                for (r in col + 1 until n) {
                    val f = m[r * n + col] / m[col * n + col]
                    if (f == 0.0) continue
                    for (c in col until n) m[r * n + c] -= f * m[col * n + c]
                    x[r] -= f * x[col]
                }
            }
            for (r in n - 1 downTo 0) {
                var s = x[r]
                for (c in r + 1 until n) s -= m[r * n + c] * x[c]
                x[r] = s / m[r * n + r]
            }
            return x
        }

        fun invert(a: DoubleArray): DoubleArray? {
            val n = sqrt(a.size.toDouble()).toInt()
            val out = DoubleArray(n * n)
            for (c in 0 until n) {
                val e = DoubleArray(n).also { it[c] = 1.0 }
                val col = solve(a, e) ?: return null
                for (r in 0 until n) out[r * n + c] = col[r]
            }
            return out
        }

        /** Lower-triangular L with L Lᵀ = a; null if not positive definite. */
        fun cholesky(a: DoubleArray): DoubleArray? {
            val n = sqrt(a.size.toDouble()).toInt()
            val l = DoubleArray(n * n)
            for (i in 0 until n) for (j in 0..i) {
                var s = a[i * n + j]
                for (p in 0 until j) s -= l[i * n + p] * l[j * n + p]
                if (i == j) {
                    if (s <= 0) return null
                    l[i * n + i] = sqrt(s)
                } else {
                    l[i * n + j] = s / l[j * n + j]
                }
            }
            return l
        }

    }
}
