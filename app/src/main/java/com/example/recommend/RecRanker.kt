package com.example.recommend

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The ranking learned from your own reactions (recommendation rules, version 7 / 6): a Bayesian
 * logistic regression that predicts "opened from the list and watched (or listened to) most of
 * it" from the numbers each pick's score was made of ([RecLog] keeps them with what was shown).
 *
 * The prior is the agreed hand-made rule: each score part's weight is centred on 1 (the rule adds
 * them up), the impression count on -0.5 (the rule's x 0.6 per showing), new-to-you, recency and
 * the place in the list on 0; so with little data the ranking is the rule's, and it moves only as
 * evidence builds up (prior sd [PRIOR_SD]). The place in the list is a nuisance variable: picks
 * near the top get opened more for being there; it is learned and then left out when scoring.
 *
 * Fitted by Newton's method (maximum a posteriori): at most [MAX_ITERATIONS] steps, stopping once
 * a full Newton step changes no weight by [STEP_TOLERANCE] or more; a step that would raise the
 * negative log-posterior is halved until it does not. Its uncertainty is the inverse Hessian at
 * the final estimate (Laplace), which gives Thompson sampling: each new list ranks with weights
 * drawn from that posterior, so a part the model is unsure about is sometimes tried, and learned
 * about. When a solve or inversion fails, the fit gives nothing ([fit] returns null) and
 * [RecLearner] keeps the last model it had.
 *
 * Labels (version 7 / 6, December 2026; [outcomes]). An opening counts for a pick only when it
 * was opened from the same list (generation), page and surface ([RecLog.Opened]), within a day
 * of being shown. Surfaces: the Music tab's Quick picks count only taps in Quick picks (Music's
 * other shelves are lists of their own); Home's For you counts taps on its videos in For you and
 * in Home's chips that show them (Recent, New to you, Watched and the topics show For you
 * filtered; what those chips show is not logged, by the owner's choice of 24 December 2026, so
 * such a tap counts only against the pick's showing on For you). A pick queued from one of those
 * lists (Play next / Add to queue) is logged as opened from it when it plays from the queue,
 * with that surface and the list, page and place it had when it was queued (a newer list made
 * in between does not take it): queuing it is choosing it (the owner's decision, 25 December
 * 2026). Like any opening it counts only within a day of the showing, so a pick played from a
 * queue kept longer is judged as passed over. Openings logged before lists were (no list, page
 * or surface; for up to 90 days after the update) match by video id within a day, for any
 * surface, as they did then. Then, in this order:
 * - rejected (weight [FEEDBACK_WEIGHT]): "Not interested" or a dislike of the pick within
 *   [REJECT_WINDOW_MS] (24 h) after it was shown, counted once: against the latest showing of the
 *   video at or before it (the card it was given on; earlier showings are judged as usual); or
 *   "Don't recommend channel" for its channel within 24 h after it was shown (matched by the hash
 *   of the channel key; every pick of the channel shown in that day);
 * - not opened: judged [SETTLE_MS] after it was shown (passed over, 0);
 * - opened: judged [OPEN_PLAY_MS] after the opening. Good (1) when liked within a day after it
 *   was shown, or played at least half its length or [GOOD_SEC] seconds: the play on this phone
 *   that began within [OPEN_PLAY_MS] of the opening (the longest), plus what other devices played
 *   of it within a day after the opening (sync); left at once (0, weight [FOOLED_WEIGHT]) when
 *   played less than 30 s and less than a quarter of its length (as a quick exit,
 *   [ForYouRule.isQuickExit]); else opened, not good (0).
 * - no label at all: the video never started, or a play shorter than 30 s was interrupted (a call
 *   or another app's sound took the audio, or it stopped by itself with the screen off) or stalled
 *   ([Play.flags], [PlayInterruptions]) in its first 30 s; if it was played again within a day
 *   (here, also within minutes, without trouble or for 30 s or more; or on another device), it is
 *   judged by everything played of it in that day instead. Leaving the app, or a skip or pause
 *   from the lock screen, is not an interruption.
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

    /**
     * The rows to fit, flat: [n] rows of [width] numbers each in [x] (intercept first), their
     * labels [y] and weights [w]. Read straight from the log ([RecLog.readCompact]) or made from
     * [Row]s; both fit alike.
     */
    class Design(val n: Int, val width: Int, val x: DoubleArray, val y: IntArray, val w: DoubleArray)

    /** A play from the play log, as labelling needs it; [flags]: [INTERRUPTED], [FAILED]. */
    data class Play(val videoId: String, val startedAt: Long, val listenedSec: Int, val durationSec: Int, val flags: Int = 0)

    /** Seconds of a video another device played (sync), and when they last grew (ms). */
    data class Heard(val sec: Int, val durationSec: Int, val at: Long)

    /** What labelling needs besides the log, read from the library at each fit. */
    class Evidence(
        val plays: List<Play> = emptyList(),
        /** Video id -> when each "Not interested" or dislike was given. */
        val rejected: Map<String, List<Long>> = emptyMap(),
        /** [RecLog.channelHash] of a channel (or artist) key -> when "Don't recommend channel" was given. */
        val hiddenChannels: Map<Long, List<Long>> = emptyMap(),
        /** Video id -> when it was liked. */
        val liked: Map<String, Long> = emptyMap(),
        /** Video id -> what other devices played of it. */
        val heard: Map<String, List<Heard>> = emptyMap()
    ) {
        internal val playsOf: Map<String, List<Play>> by lazy { plays.groupBy { it.videoId } }
    }

    /** What became of a pick that was shown. */
    enum class Outcome { PENDING, IGNORED, GOOD, OPENED_NOT_GOOD, LEFT_AT_ONCE, REJECTED, NO_LABEL }

    /** Labelled rows from what a list showed and what happened next ([outcomes]). */
    fun rows(outcomes: List<Pair<RecLog.Shown, Outcome>>): List<Row> = outcomes.mapNotNull { (s, o) ->
        val (y, w) = label(o) ?: return@mapNotNull null
        Row(vector(s.features, s.position), y, w)
    }

    /** The rows of [shown] (compact) with their [outcomes], as [rows] makes them. */
    fun design(shown: RecLog.ShownRows, outcomes: Array<Outcome>): Design {
        var n = 0
        for (o in outcomes) if (label(o) != null) n++
        val x = DoubleArray(n * k)
        val y = IntArray(n)
        val w = DoubleArray(n)
        var r = 0
        for (i in 0 until shown.size) {
            val (yi, wi) = label(outcomes[i]) ?: continue
            System.arraycopy(shown.x, i * shown.width, x, r * k, k)
            y[r] = yi
            w[r] = wi
            r++
        }
        return Design(n, k, x, y, w)
    }

    /** [Row]s as a [Design]. */
    fun design(rows: List<Row>): Design {
        val x = DoubleArray(rows.size * k)
        rows.forEachIndexed { r, row -> System.arraycopy(row.x, 0, x, r * k, k) }
        return Design(rows.size, k, x, IntArray(rows.size) { rows[it].y }, DoubleArray(rows.size) { rows[it].weight })
    }

    data class Model(
        val names: List<String>,
        /** Intercept first, then [names]. */
        val theta: DoubleArray,
        /** Lower-triangular Cholesky factor of the posterior covariance (row-major, k x k). */
        val chol: DoubleArray,
        val rows: Int,
        val positives: Int,
        val fittedAt: Long,
        /** Newton steps the fit took (not saved). */
        val iterations: Int = 0
    )

    private val k: Int get() = names.size + 1

    /** Numbers per row: the intercept and [names]. */
    val width: Int get() = k

    /** Where each logged feature goes in a row (names the model reads as they are). */
    private val slots: Map<String, Int> = names.withIndex()
        .filter { it.value != POSITION && it.value != RECENT }
        .associate { it.value to it.index + 1 }
    private val recentSlot = names.indexOf(RECENT).let { if (it < 0) -1 else it + 1 }
    private val positionSlot = names.indexOf(POSITION).let { if (it < 0) -1 else it + 1 }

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

    /** The logged feature names the vector reads ([vector]): its names as they are, and "age" (recency). */
    private val logKeys: Array<String> = (slots.keys + AGE).toTypedArray()

    /** [logKeys]' index of a logged feature name; -1 if the model does not read it. */
    internal fun logKey(name: String): Int = logKeys.indexOf(name)

    /** As [logKey], for the name line[start, end) (not made into a string). */
    internal fun logKey(line: String, start: Int, end: Int): Int {
        val length = end - start
        for (k in logKeys.indices) {
            val name = logKeys[k]
            if (name.length == length && line.regionMatches(start, name, 0, length)) return k
        }
        return -1
    }

    /**
     * One logged feature ([logKey]) into [row] (a vector being read, intercept 1 and the rest 0
     * to start), as [vector] reads it from a map: the last value of a name counts.
     */
    internal fun put(row: DoubleArray, logKey: Int, value: Double) {
        val slot = logSlots[logKey]
        if (slot == AGE_SLOT) {
            if (recentSlot >= 0) row[recentSlot] = if (value >= 0) 0.5.pow(value / 7.0) else 0.0
            return
        }
        row[slot] = if (value.isFinite()) value else 0.0
    }

    /** Each of [logKeys]' place in the vector ([AGE_SLOT]: "age", read into [RECENT]). */
    private val logSlots = IntArray(logKeys.size) { k -> if (logKeys[k] == AGE) AGE_SLOT else slots.getValue(logKeys[k]) }

    /** The place in the list into [row], after its features ([put]). */
    internal fun finish(row: DoubleArray, position: Int) {
        if (positionSlot >= 0) row[positionSlot] = ln(1.0 + position.coerceAtLeast(0))
    }

    /** The model with no data: the prior (the rule). */
    fun prior(now: Long): Model {
        val chol = DoubleArray(k * k)
        for (i in 0 until k) chol[i * k + i] = priorSd(i)
        return Model(names, priorMeans(), chol, 0, 0, now)
    }

    /** Maximum a posteriori fit and the Laplace covariance (see the class); null if it failed. */
    fun fit(rows: List<Row>, now: Long, maxIterations: Int = MAX_ITERATIONS, tolerance: Double = STEP_TOLERANCE): Model? =
        fit(design(rows), now, maxIterations, tolerance)

    /** As [fit] for [Row]s, from a [Design]. */
    fun fit(d: Design, now: Long, maxIterations: Int = MAX_ITERATIONS, tolerance: Double = STEP_TOLERANCE): Model? {
        if (d.n == 0) return prior(now)
        val mu = priorMeans()
        val precision = DoubleArray(k) { 1.0 / (priorSd(it) * priorSd(it)) }
        val theta = mu.copyOf()
        val grad = DoubleArray(k)
        val hessian = DoubleArray(k * k)
        val trial = DoubleArray(k)
        var loss = objective(d, theta, mu, precision)
        var iterations = 0
        while (iterations < maxIterations) {
            gradientAndHessian(d, theta, mu, precision, grad, hessian)
            val step = solve(hessian, grad) ?: return null
            if (step.any { !it.isFinite() }) return null
            var largest = 0.0
            for (i in 0 until k) largest = maxOf(largest, abs(step[i]))
            // Halve a step that would raise the negative log-posterior (rounding aside).
            var scale = 1.0
            var accepted = false
            for (h in 0 until MAX_HALVINGS) {
                for (i in 0 until k) trial[i] = theta[i] + scale * step[i]
                val next = objective(d, trial, mu, precision)
                if (next.isFinite() && next <= loss + 1e-12 * (1.0 + abs(loss))) {
                    loss = next
                    accepted = true
                    break
                }
                scale *= 0.5
            }
            if (!accepted) break   // no step lowers it: at the optimum as far as numbers go
            System.arraycopy(trial, 0, theta, 0, k)
            iterations++
            // Converged: a full Newton step this small. (A halved step says nothing about it:
            // after many halvings the change made is tiny however far the optimum still is.)
            if (scale == 1.0 && largest < tolerance) break
        }
        // The covariance at the final estimate.
        gradientAndHessian(d, theta, mu, precision, grad, hessian)
        val covariance = invert(hessian) ?: return null
        val chol = cholesky(covariance) ?: return null
        if (theta.any { !it.isFinite() } || chol.any { !it.isFinite() }) return null
        var positives = 0
        for (r in 0 until d.n) if (d.y[r] == 1) positives++
        return Model(names, theta, chol, d.n, positives, now, iterations)
    }

    /** The negative log-posterior (up to a constant) at [theta]. */
    private fun objective(d: Design, theta: DoubleArray, mu: DoubleArray, precision: DoubleArray): Double {
        var sum = 0.0
        for (i in 0 until k) sum += 0.5 * precision[i] * (theta[i] - mu[i]) * (theta[i] - mu[i])
        for (r in 0 until d.n) {
            val o = r * k
            var eta = 0.0
            for (i in 0 until k) eta += theta[i] * d.x[o + i]
            // log(1 + e^eta) - y eta, computed without overflow.
            val softplus = if (eta > 0) eta + ln1p(exp(-eta)) else ln1p(exp(eta))
            sum += d.w[r] * (softplus - d.y[r] * eta)
        }
        return sum
    }

    /** The log-posterior's gradient and its negative Hessian at [theta], into [grad] and [hessian]. */
    private fun gradientAndHessian(d: Design, theta: DoubleArray, mu: DoubleArray, precision: DoubleArray, grad: DoubleArray, hessian: DoubleArray) {
        hessian.fill(0.0)
        for (i in 0 until k) {
            grad[i] = -(theta[i] - mu[i]) * precision[i]
            hessian[i * k + i] = precision[i]
        }
        for (r in 0 until d.n) {
            val o = r * k
            var eta = 0.0
            for (i in 0 until k) eta += theta[i] * d.x[o + i]
            val p = sigmoid(eta)
            val g = d.w[r] * (d.y[r] - p)
            val h = d.w[r] * p * (1 - p)
            for (i in 0 until k) {
                val xi = d.x[o + i]
                if (xi == 0.0) continue
                grad[i] += g * xi
                for (j in 0..i) hessian[i * k + j] += h * xi * d.x[o + j]
            }
        }
        for (i in 0 until k) for (j in 0 until i) hessian[j * k + i] = hessian[i * k + j]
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

    /**
     * The openings of one list, for matching ([match]): only those tapped on the list's own
     * [surface] ([countsFor]; or logged before surfaces were), by video id, oldest first.
     */
    class Openings(opened: List<RecLog.Opened>, surface: String) {
        private val byId: Map<String, List<RecLog.Opened>> = opened
            .filter { countsFor(it.surface, surface) }
            .groupBy { it.id }
            .mapValues { (_, l) -> l.sortedBy { it.at } }

        /**
         * The opening of a pick shown at [at] in list [generation], page [page]: from the same
         * list and page (when both were logged; older openings by id alone), within a day.
         */
        fun match(id: String, at: Long, generation: Int, page: Int): RecLog.Opened? =
            byId[id]?.firstOrNull { o ->
                o.at >= at - SLACK_MS && o.at <= at + OPEN_WINDOW_MS &&
                    (o.generation < 0 || (o.generation == generation && (o.page < 0 || page < 0 || o.page == page)))
            }

        /** All of them (the list's own openings). */
        val all: List<RecLog.Opened> get() = byId.values.flatten()

        companion object {
            /**
             * A tap on [tapped] is an opening of the list whose own surface is [list]: the same
             * surface, or Home's chips for For you (Recent, New to you, Watched and the topics
             * show For you's videos; Music's other shelves are lists of their own), or a line
             * from before surfaces.
             */
            fun countsFor(tapped: String, list: String): Boolean =
                tapped.isEmpty() || tapped == list || (list == RecLog.SURFACE_HOME && tapped == RecLog.SURFACE_HOME_CHIP)
        }
    }

    /**
     * When the rejected videos were shown ([outcome], (a)): a rejection counts once, against the
     * latest showing of the video at or before it (the card it was given on).
     */
    class Showings private constructor(private val times: Map<String, LongArray>) {
        /** [id] was shown again after [at], up to and including [until]. */
        fun shownAgain(id: String, at: Long, until: Long): Boolean {
            val t = times[id] ?: return false
            for (s in t) if (s > at && s <= until) return true
            return false
        }

        companion object {
            val NONE = Showings(emptyMap())

            /** The [count] showings ([id], [at]) of the videos in [rejected]. */
            fun of(count: Int, rejected: Set<String>, id: (Int) -> String, at: (Int) -> Long): Showings {
                if (rejected.isEmpty()) return NONE
                val lists = HashMap<String, ArrayList<Long>>()
                for (i in 0 until count) {
                    val v = id(i)
                    if (v in rejected) lists.getOrPut(v) { ArrayList(2) }.add(at(i))
                }
                return Showings(lists.mapValues { (_, l) -> l.toLongArray() })
            }
        }
    }

    companion object {
        const val POSITION = "logpos"
        const val RECENT = "recent"
        /** The logged feature [RECENT] is made from (days since upload; -1 = unknown). */
        private const val AGE = "age"
        private const val AGE_SLOT = -2
        /** logit(0.03): about 3 in 100 picks shown get opened and watched. */
        const val INTERCEPT_MEAN = -3.5
        const val INTERCEPT_SD = 1.5
        const val PRIOR_SD = 0.5
        const val SETTLE_MS = 6L * 60 * 60 * 1000
        const val OPEN_WINDOW_MS = 24L * 60 * 60 * 1000
        const val OPEN_PLAY_MS = 10L * 60 * 1000
        const val GOOD_SEC = 10 * 60
        /** A rejection counts against a pick only this long after it was shown. */
        const val REJECT_WINDOW_MS = 24L * 60 * 60 * 1000
        /** A like makes a pick good only this long after it was shown. */
        const val LIKE_WINDOW_MS = 24L * 60 * 60 * 1000
        /** An interrupted opening is judged if the video is played again within this. */
        const val RESUME_WINDOW_MS = 24L * 60 * 60 * 1000
        /** Other devices' playing counts toward an opening within this after it. */
        const val OTHER_DEVICES_WINDOW_MS = 24L * 60 * 60 * 1000
        /** A rejected pick's weight (see the class: 2, not 3, so one rejection is not over-weighted). */
        const val FEEDBACK_WEIGHT = 2.0
        const val FOOLED_WEIGHT = 1.5
        /** Fewer labelled picks than this: the rule ranks alone. */
        const val MIN_ROWS = 30
        const val REFIT_MS = 6L * 60 * 60 * 1000
        const val MAX_ITERATIONS = 25
        const val STEP_TOLERANCE = 1e-6
        private const val MAX_HALVINGS = 30

        /** [Play.flags]: paused in the first 30 s by a call or another app's sound, or by itself with the screen off ([PlayInterruptions]). */
        const val INTERRUPTED = 1
        /** [Play.flags]: the play stalled (waiting for data) in its first 30 s, or was left while still starting ([PlayInterruptions]). */
        const val FAILED = 2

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

        /** A label's y and weight; null = no row ([Outcome.PENDING], [Outcome.NO_LABEL]). */
        private fun label(o: Outcome): Pair<Int, Double>? = when (o) {
            Outcome.PENDING, Outcome.NO_LABEL -> null
            Outcome.GOOD -> 1 to 1.0
            Outcome.IGNORED, Outcome.OPENED_NOT_GOOD -> 0 to 1.0
            Outcome.LEFT_AT_ONCE -> 0 to FOOLED_WEIGHT
            Outcome.REJECTED -> 0 to FEEDBACK_WEIGHT
        }

        /**
         * What became of each shown pick (see the class): [opened] from the list ([surface]: the
         * list's own, [RecLog.SURFACE_HOME] or [RecLog.SURFACE_QUICK_PICKS]), [evidence] from
         * the library.
         */
        fun outcomes(
            shown: List<RecLog.Shown>,
            opened: List<RecLog.Opened>,
            evidence: Evidence,
            now: Long,
            surface: String
        ): List<Pair<RecLog.Shown, Outcome>> {
            val opens = Openings(opened, surface)
            val showings = Showings.of(shown.size, evidence.rejected.keys, { shown[it].id }, { shown[it].at })
            return shown.map { s -> s to outcome(s.id, s.at, s.generation, s.page, s.channel, opens, evidence, now, showings) }
        }

        /** As [outcomes], for what was shown read compactly. */
        fun outcomes(shown: RecLog.ShownRows, opens: Openings, evidence: Evidence, now: Long): Array<Outcome> {
            val showings = Showings.of(shown.size, evidence.rejected.keys, { shown.ids[it] }, { shown.at[it] })
            return Array(shown.size) { i ->
                outcome(shown.ids[i], shown.at[i], shown.generation[i], shown.page[i], shown.channel[i], opens, evidence, now, showings)
            }
        }

        /** One pick shown at [at] (see the class); [showings]: when the rejected videos were shown. */
        fun outcome(
            id: String,
            at: Long,
            generation: Int,
            page: Int,
            channel: Long,
            opens: Openings,
            ev: Evidence,
            now: Long,
            showings: Showings = Showings.NONE
        ): Outcome {
            // (a) A rejection within a day after it was shown, if this was its latest showing
            // then; (b) its channel hidden then.
            ev.rejected[id]?.let { times ->
                if (times.any { it >= at && it <= at + REJECT_WINDOW_MS && !showings.shownAgain(id, at, it) }) return Outcome.REJECTED
            }
            if (channel != 0L) {
                ev.hiddenChannels[channel]?.let { times -> if (times.any { it >= at && it <= at + REJECT_WINDOW_MS }) return Outcome.REJECTED }
            }
            // Not opened yet: it still may be (judged after SETTLE_MS); opened: its play may
            // still go on (judged OPEN_PLAY_MS after the opening).
            val open = opens.match(id, at, generation, page)
                ?: return if (now - at < SETTLE_MS) Outcome.PENDING else Outcome.IGNORED
            if (now - open.at < OPEN_PLAY_MS) return Outcome.PENDING
            // (e) Liked after it was shown, within a day.
            ev.liked[id]?.let { if (it >= at && it <= at + LIKE_WINDOW_MS) return Outcome.GOOD }
            val plays = ev.playsOf[id].orEmpty()
            val own = plays.filter { it.startedAt >= open.at - SLACK_MS && it.startedAt <= open.at + OPEN_PLAY_MS }
            // (f) It never started.
            if (own.isEmpty()) return Outcome.NO_LABEL
            // (g) Other devices' playing within a day after the opening.
            val heard = ev.heard[id].orEmpty().filter { it.at >= open.at - SLACK_MS && it.at <= open.at + OTHER_DEVICES_WINDOW_MS }
            val other = heard.sumOf { it.sec }
            val duration = maxOf(own.maxOf { it.durationSec }, heard.maxOfOrNull { it.durationSec } ?: 0)
            val longest = own.maxOf { it.listenedSec }
            // (d), (f) Interrupted or stalled in its first 30 s and left then: judged only by
            // what was played of it within a day, if it was played again: a play without
            // trouble or of 30 s or more (also one within minutes), or on another device.
            val troubled = own.any { it.flags and (INTERRUPTED or FAILED) != 0 }
            if (troubled && longest < ForYouRule.QUICK_EXIT_SEC) {
                val day = plays.filter { it.startedAt >= open.at - SLACK_MS && it.startedAt <= open.at + RESUME_WINDOW_MS }
                val resumed = other > 0 ||
                    day.any { it.flags and (INTERRUPTED or FAILED) == 0 || it.listenedSec >= ForYouRule.QUICK_EXIT_SEC }
                if (!resumed) return if (now - open.at < RESUME_WINDOW_MS) Outcome.PENDING else Outcome.NO_LABEL
                return judged(day.sumOf { it.listenedSec } + other, duration)
            }
            return judged(longest + other, duration)
        }

        /** Played [listened] seconds of [duration] (0 = unknown): good, left at once (c) or neither. */
        private fun judged(listened: Int, duration: Int): Outcome {
            val enough = if (duration > 0) minOf(GOOD_SEC.toDouble(), 0.5 * duration) else GOOD_SEC.toDouble()
            return when {
                listened >= enough -> Outcome.GOOD
                listened < ForYouRule.QUICK_EXIT_SEC && (duration <= 0 || listened < ForYouRule.QUICK_EXIT_FRACTION * duration) -> Outcome.LEFT_AT_ONCE
                else -> Outcome.OPENED_NOT_GOOD
            }
        }

        /** An opening and its play may be logged a little apart. */
        const val SLACK_MS = 60_000L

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
                for (r in col + 1 until n) if (abs(m[r * n + col]) > abs(m[pivot * n + col])) pivot = r
                if (!(abs(m[pivot * n + col]) >= 1e-12)) return null   // also refuses NaN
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
                    if (!(s > 0)) return null   // also refuses NaN
                    l[i * n + i] = sqrt(s)
                } else {
                    l[i * n + j] = s / l[j * n + j]
                }
            }
            return l
        }

    }
}
