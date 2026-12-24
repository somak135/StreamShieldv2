package com.example.sync

/**
 * How two versions of one record combine (SPEC 3). Pure functions; commutative, associative and
 * idempotent, so batches can arrive in any order, twice, or inside a snapshot.
 *
 * - Last writer wins: the larger `u`, then the larger `d` (plain string comparison).
 * - Two live `watch` versions combine field by field (see [mergeWatch]); a tombstone wins or
 *   loses like any record, and a live version that beats a tombstone is taken as it is.
 * - `clear` records are ordinary last-writer-wins records; [covers] says what they remove.
 *
 * Equal `(u, d)` normally means the same version. Should two devices still hold different
 * contents for one version, the tie is broken by the content (sorted-key JSON), so every device
 * still picks the same one.
 *
 * One exception to associativity is in SPEC 3 itself: a live watch that beats a removal is
 * taken as it is, so when a removal falls between two watches, whether the older watch's counts
 * survive depends on whether it was combined in before the removal arrived. The winner, its
 * position and whether the video is in the history agree either way; counts can differ until a
 * newer version is sent (they then take the larger per device everywhere).
 */
object SyncMerge {

    /** `watch` fields combined from both versions rather than taken from the newer one. */
    private val WATCH_COMBINED = setOf("f", "f0", "m", "short", "plays", "heard", "ti", "ci", "cn")

    /** Positive if [a] is the newer version, negative if [b] is, 0 if they are the same. */
    fun compare(a: SyncRecord, b: SyncRecord): Int {
        if (a.u != b.u) return a.u.compareTo(b.u)
        val byDevice = a.d.compareTo(b.d)
        if (byDevice != 0) return byDevice
        if (a.x != b.x) return if (a.x) -1 else 1
        return versionText(a).compareTo(versionText(b))
    }

    /** The part of a record that belongs to its version (a watch's combined fields excluded). */
    private fun versionText(r: SyncRecord): String =
        if (r.t == SyncTypes.WATCH && !r.x) SyncJson.canonical(r.toJson().filterKeys { it !in WATCH_COMBINED }) else r.canonical

    /** The merged record of [local] (null: nothing known yet) and [incoming] (same `t` and `k`). */
    fun merge(local: SyncRecord?, incoming: SyncRecord): SyncRecord {
        if (local == null) return incoming
        require(local.t == incoming.t && local.k == incoming.k) { "different records" }
        val order = compare(local, incoming)
        val winner = if (order >= 0) local else incoming
        val loser = if (order >= 0) incoming else local
        if (winner.t == SyncTypes.WATCH && !winner.x && !loser.x) return mergeWatch(winner, loser, tie = order == 0)
        return winner
    }

    /**
     * Two live watches: `p`, `n`, `l`, `u`, `d` from the newer ([w]); `f` the larger; `f0` the
     * smaller non-zero; `m` either; `short` either (written only when true, absent otherwise);
     * `plays` and `heard` the larger count per device; `ti`, `ci`,
     * `cn` the newer's unless empty (two copies of one version: the larger). Unknown fields follow
     * the newer, as in last-writer-wins (falling back to an older version's would depend on the
     * order versions arrive in).
     */
    private fun mergeWatch(w: SyncRecord, o: SyncRecord, tie: Boolean): SyncRecord {
        val body = LinkedHashMap<String, Any?>(w.body)
        if (has(w, o, "f")) body["f"] = if (o.double("f") > w.double("f")) o.body["f"] else w.body["f"] ?: 0L
        if (has(w, o, "f0")) {
            val a = w.long("f0")
            val b = o.long("f0")
            body["f0"] = when {
                a == 0L -> b
                b == 0L -> a
                else -> minOf(a, b)
            }
        }
        if (has(w, o, "m")) body["m"] = w.bool("m") || o.bool("m")
        if (has(w, o, "short")) {
            if (w.bool("short") || o.bool("short")) body["short"] = true else body.remove("short")
        }
        for (field in listOf("plays", "heard")) {
            if (!has(w, o, field)) continue
            val merged = LinkedHashMap<String, Long>(w.counts(field))
            for ((device, n) in o.counts(field)) merged[device] = maxOf(merged[device] ?: n, n)
            body[field] = merged.toSortedMap()
        }
        for (field in listOf("ti", "ci", "cn")) {
            if (!has(w, o, field)) continue
            body[field] = if (tie) maxOf(w.str(field), o.str(field)) else w.str(field).ifEmpty { o.str(field) }
        }
        return SyncRecord(w.t, w.k, w.u, w.d, false, body)
    }

    private fun has(a: SyncRecord, b: SyncRecord, field: String) = field in a.body || field in b.body

    /** True if [clear] (a live `clear` record) removes [record]: same type, older `u`. */
    fun covers(clear: SyncRecord, record: SyncRecord): Boolean =
        clear.t == SyncTypes.CLEAR && !clear.x && record.t == clear.k && record.u < clear.u
}
