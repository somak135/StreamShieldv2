package com.example.recommend

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A small graph of what YouTube relates (videos or songs, and their channels or artists), for the
 * recommendation rules. Nodes are keys ("v:<id>" for a video, "c:<key>" for a channel); edges are
 * undirected and weighted: a seed and each video of its related list ([rankWeight]: the first
 * places weigh more), and a video and its channel. Adding an edge again adds to its weight: the
 * rules tie a video to its channel ([CHANNEL_EDGE]) each time they meet it, so a video met m times
 * is tied by 0.5 x m.
 *
 * [ppr] is personalized PageRank: where a walk that starts at the seeds (in proportion to their
 * strength), and at each step goes back to them with probability [ALPHA], else to a neighbour in
 * proportion to the edge weights, spends its time. A video listed by several seeds, or close to
 * them through several paths (a related video of a related video, another video of a channel the
 * seeds come from), gets more than one listed once; it generalizes the old "sum of the strengths
 * of the seeds listing it" to the whole graph (Pinterest's Pixie works the same way).
 */
class RecGraph {
    private val ids = HashMap<String, Int>()
    private val keys = ArrayList<String>()
    private val edges = ArrayList<HashMap<Int, Double>>()

    val size: Int get() = keys.size

    fun has(key: String): Boolean = ids.containsKey(key)

    private fun node(key: String): Int = ids.getOrPut(key) {
        keys.add(key)
        edges.add(HashMap())
        keys.size - 1
    }

    /** Adds [weight] to the edge between [a] and [b] (both made nodes). */
    fun edge(a: String, b: String, weight: Double) {
        if (a == b || weight <= 0.0 || !weight.isFinite()) return
        val i = node(a)
        val j = node(b)
        edges[i].merge(j, weight, Double::plus)
        edges[j].merge(i, weight, Double::plus)
    }

    /** Makes [key] a node (without edges), so a walk may start there. */
    fun add(key: String) {
        node(key)
    }

    /**
     * Personalized PageRank from [restart] (key -> weight, normalized here), by power iteration;
     * every node's share, summing to 1. A node without edges sends the walk back to the start.
     */
    fun ppr(restart: Map<String, Double>, alpha: Double = ALPHA, iterations: Int = ITERATIONS): Map<String, Double> {
        val n = keys.size
        val r = DoubleArray(n)
        var total = 0.0
        for ((k, w) in restart) {
            val i = ids[k] ?: continue
            if (w > 0.0 && w.isFinite()) {
                r[i] += w
                total += w
            }
        }
        if (total <= 0.0) return emptyMap()
        for (i in 0 until n) r[i] /= total
        val out = DoubleArray(n) { i -> edges[i].values.sum() }
        var p = r.copyOf()
        repeat(iterations) {
            val next = DoubleArray(n)
            for (i in 0 until n) next[i] = alpha * r[i]
            var dangling = 0.0
            for (i in 0 until n) {
                val pi = p[i]
                if (pi == 0.0) continue
                if (out[i] <= 0.0) {
                    dangling += pi
                    continue
                }
                val f = (1 - alpha) * pi / out[i]
                for ((j, w) in edges[i]) next[j] += f * w
            }
            if (dangling > 0.0) for (i in 0 until n) next[i] += (1 - alpha) * dangling * r[i]
            p = next
        }
        val result = HashMap<String, Double>(n * 2)
        for (i in 0 until n) if (p[i] > 0.0) result[keys[i]] = p[i]
        return result
    }

    companion object {
        /** Chance per step of going back to the seeds (higher: closer to the seeds). */
        const val ALPHA = 0.25
        const val ITERATIONS = 20
        /** A video and its channel, each time a rule meets the video (a related list's first place weighs 1). */
        const val CHANNEL_EDGE = 0.5
        /** Interests beyond this many share the last one. */
        const val MAX_INTERESTS = 6
        /** Two seeds' lists sharing this many videos make them one interest. */
        const val SHARED_FOR_INTEREST = 2

        fun video(id: String) = "v:$id"
        fun channel(key: String) = "c:$key"

        /** Weight of the place [rank] (0 = first) in a related list: 1, 0.71, 0.58, 0.5 ... */
        fun rankWeight(rank: Int): Double = 1.0 / sqrt(1.0 + rank.coerceAtLeast(0))

        /**
         * The seeds grouped into interests (seed id -> interest; 0 = the strongest). Two seeds
         * are one interest when they have the same channel (or artist) ([groupOf]), one's list
         * has the other, or their lists ([lists]) share at least [SHARED_FOR_INTEREST] videos.
         * Interests are ranked by their seeds' total strength; those past [MAX_INTERESTS] - 1
         * share the last one.
         */
        fun interests(seeds: List<Pair<String, Double>>, groupOf: Map<String, String>, lists: Map<String, Set<String>>): Map<String, Int> {
            val ids = seeds.map { it.first }.distinct()
            if (ids.isEmpty()) return emptyMap()
            val parent = IntArray(ids.size) { it }
            fun find(i: Int): Int {
                var x = i
                while (parent[x] != x) {
                    parent[x] = parent[parent[x]]
                    x = parent[x]
                }
                return x
            }
            fun union(a: Int, b: Int) {
                val ra = find(a)
                val rb = find(b)
                if (ra != rb) parent[rb] = ra
            }
            for (a in ids.indices) for (b in a + 1 until ids.size) {
                val ga = groupOf[ids[a]].orEmpty()
                val la = lists[ids[a]].orEmpty()
                val lb = lists[ids[b]].orEmpty()
                val joined = (ga.isNotBlank() && ga == groupOf[ids[b]]) ||
                    ids[b] in la || ids[a] in lb ||
                    la.count { it in lb } >= SHARED_FOR_INTEREST
                if (joined) union(a, b)
            }
            val strength = seeds.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.second } }
            val byRoot = ids.indices.groupBy { find(it) }
            val ranked = byRoot.values.sortedByDescending { members -> members.sumOf { strength[ids[it]] ?: 0.0 } }
            val out = HashMap<String, Int>()
            ranked.forEachIndexed { rank, members ->
                val interest = rank.coerceAtMost(MAX_INTERESTS - 1)
                members.forEach { out[ids[it]] = interest }
            }
            return out
        }

        /**
         * Each interest's share of the places: its seeds' strength to the power 0.7, normalized
         * (a strong interest gets more places, a small one still some).
         */
        fun shares(interestOf: Map<String, Int>, strength: Map<String, Double>): Map<Int, Double> {
            val total = HashMap<Int, Double>()
            interestOf.forEach { (seed, c) -> total[c] = (total[c] ?: 0.0) + (strength[seed] ?: 0.0) }
            val powered = total.mapValues { (_, w) -> w.coerceAtLeast(0.0).pow(SHARE_POWER) }
            val sum = powered.values.sum().takeIf { it > 0 } ?: return emptyMap()
            return powered.mapValues { (_, w) -> w / sum }
        }

        const val SHARE_POWER = 0.7
    }
}

/** Where a place in a list goes (see [RecOrder]). */
enum class SlotKind { OTHER, SUBSCRIPTION, NEW }

/** A candidate as [RecOrder] sees it: [group] is the channel / artist key ("" = none). */
data class Slotted<T>(
    val item: T,
    val id: String,
    val score: Double,
    val group: String,
    val interest: Int,
    val kind: SlotKind
)

/**
 * The order of a recommendation list: places follow [pattern] (O = the best of an interest, S = a
 * subscription upload, N = a channel or artist new to you); a place whose kind has nothing left
 * goes to the next kind that has. O places go to the interest furthest below its share
 * ([shares]; a candidate of no interest, -1, counts as an interest of [UNPLACED_SHARE]). Within a
 * kind (and interest), a random order weighted by score: score / [temperature] + a Gumbel(0, 1)
 * draw, highest first, which picks in turn with probability proportional to
 * e^(score / temperature). No [group] more than [maxPerWindow] times in any [window] consecutive
 * places ([placedGroups]: the groups of the places before, oldest first).
 */
object RecOrder {
    /** "1 in 4 places for channels new to you" (agreed December 2026); every third a subscription. */
    const val HOME_PATTERN = "OOSNOSNOSNOS"
    const val MUSIC_PATTERN = "OOON"
    const val UNPLACED_SHARE = 0.1

    fun gumbel(random: Random): Double {
        val u = random.nextDouble().coerceIn(1e-12, 1 - 1e-12)
        return -ln(-ln(u))
    }

    fun <T> order(
        items: List<Slotted<T>>,
        random: Random,
        temperature: Double,
        pattern: String,
        shares: Map<Int, Double>,
        window: Int,
        maxPerWindow: Int,
        max: Int,
        placedGroups: List<String> = emptyList(),
        startSlot: Int = 0
    ): List<T> {
        fun weighted(list: List<Slotted<T>>): ArrayDeque<Slotted<T>> =
            ArrayDeque(list.map { it to it.score / temperature + gumbel(random) }.sortedByDescending { it.second }.map { it.first })

        val subs = weighted(items.filter { it.kind == SlotKind.SUBSCRIPTION })
        val fresh = weighted(items.filter { it.kind == SlotKind.NEW })
        val byInterest = items.filter { it.kind == SlotKind.OTHER }.groupBy { it.interest }.mapValues { weighted(it.value) }
        val placedPerInterest = HashMap<Int, Int>()
        var placedOthers = 0

        val out = ArrayList<T>()
        val groups = ArrayList<String>(placedGroups.takeLast(window - 1))
        fun allowed(s: Slotted<T>): Boolean {
            if (s.group.isBlank()) return true
            val from = (groups.size - (window - 1)).coerceAtLeast(0)
            var n = 0
            for (i in from until groups.size) if (groups[i] == s.group) n++
            return n < maxPerWindow
        }
        fun takeAllowed(queue: ArrayDeque<Slotted<T>>): Slotted<T>? {
            val i = queue.indexOfFirst { allowed(it) }
            return if (i >= 0) queue.removeAt(i) else null
        }
        fun takeOther(): Slotted<T>? {
            val open = byInterest.filterValues { it.isNotEmpty() }.keys
            if (open.isEmpty()) return null
            val target = open.associateWith { c -> if (c < 0) UNPLACED_SHARE else (shares[c] ?: 0.0) }
            val sum = target.values.sum()
            // The interest furthest below its share first (equal shares when none are known).
            val ranked = open.sortedByDescending { c ->
                val t = if (sum > 0) target.getValue(c) / sum else 1.0 / open.size
                t - (placedPerInterest[c] ?: 0).toDouble() / (placedOthers + 1)
            }
            for (c in ranked) {
                val s = takeAllowed(byInterest.getValue(c)) ?: continue
                placedPerInterest[c] = (placedPerInterest[c] ?: 0) + 1
                placedOthers++
                return s
            }
            return null
        }
        fun takeAnyFirst(): Slotted<T>? {
            // Nothing fits the spacing (only one or two channels left): take the next anyway.
            subs.removeFirstOrNull()?.let { return it }
            fresh.removeFirstOrNull()?.let { return it }
            for (q in byInterest.values) q.removeFirstOrNull()?.let { return it }
            return null
        }

        var slot = startSlot
        while (out.size < max) {
            val next = when (pattern[slot % pattern.length]) {
                'S' -> takeAllowed(subs) ?: takeOther() ?: takeAllowed(fresh)
                'N' -> takeAllowed(fresh) ?: takeOther() ?: takeAllowed(subs)
                else -> takeOther() ?: takeAllowed(fresh) ?: takeAllowed(subs)
            } ?: takeAnyFirst() ?: break
            out.add(next.item)
            groups.add(next.group)
            slot++
        }
        return out
    }
}
