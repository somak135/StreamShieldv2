package com.example.sync

/** Record types and their fields (SPEC 3). */
object SyncTypes {
    const val WATCH = "watch"
    const val SUB = "sub"
    const val FB = "fb"
    const val PL = "pl"
    const val PLI = "pli"
    const val SEARCH = "search"
    const val CLEAR = "clear"

    /** Types this version understands; others are kept as they came and sent on unchanged. */
    val KNOWN = setOf(WATCH, SUB, FB, PL, PLI, SEARCH, CLEAR)

    /** Types a `clear` record can name. */
    val CLEARABLE = setOf(WATCH, SEARCH)

    /** The built-in playlists' ids (never deleted). */
    const val WATCH_LATER = "WATCH_LATER"
    const val LIKED = "LIKED"
    val BUILT_IN_PLAYLISTS = setOf(WATCH_LATER, LIKED)

    /** Fields of each type that this version reads; any other field is "unknown" and kept. */
    val FIELDS: Map<String, Set<String>> = mapOf(
        WATCH to setOf("p", "n", "f", "f0", "l", "m", "plays", "heard", "ti", "ci", "cn", "short"),
        SUB to setOf("name", "at"),
        FB to setOf("tt", "at"),
        PL to setOf("name", "kind", "at"),
        PLI to setOf("pos", "at", "ti", "ci", "cn", "n", "m", "short"),
        SEARCH to setOf("at"),
        CLEAR to emptySet()
    )

    /**
     * Known fields written only when `true` (SPEC 3: `short`, the video is a YouTube Short);
     * absent means not known to be one, and any other value counts as absent. Only for the types
     * whose [FIELDS] name them; for other types they are unknown fields like any.
     */
    val FLAGS: Set<String> = setOf("short")

    /** True if [field] is one of [FLAGS] for type [t]. */
    fun isFlag(t: String, field: String): Boolean = field in FLAGS && field in FIELDS[t].orEmpty()

    /** The 5 header fields every record has. */
    val HEADER = setOf("t", "k", "u", "d", "x")
}

/**
 * One version of one record (SPEC 3): type [t], key [k], version time [u] and device [d],
 * tombstone flag [x], and every other field in [body] (known and unknown alike, as parsed JSON
 * values, see [SyncJson]). Immutable; two records are equal when their [canonical] JSON is.
 */
class SyncRecord(
    val t: String,
    val k: String,
    val u: Long,
    val d: String,
    val x: Boolean,
    val body: Map<String, Any?> = emptyMap()
) {
    /** The record as a JSON object (header first, then the body). */
    fun toJson(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>(body.size + 5)
        map["t"] = t
        map["k"] = k
        map["u"] = u
        map["d"] = d
        map["x"] = x
        for ((key, value) in body) if (key !in SyncTypes.HEADER) map[key] = value
        return map
    }

    /** Sorted-key JSON: equal records give equal text. */
    val canonical: String by lazy { SyncJson.canonical(toJson()) }

    val id: String get() = "$t|$k"

    fun str(name: String): String = body[name] as? String ?: ""
    fun long(name: String): Long = SyncJson.long(body[name]) ?: SyncJson.double(body[name])?.toLong() ?: 0L
    fun double(name: String): Double = SyncJson.double(body[name]) ?: 0.0
    fun bool(name: String): Boolean = body[name] == true

    /** A map field of device id → number (`plays`, `heard`); other entries are dropped. */
    fun counts(name: String): Map<String, Long> {
        val map = body[name] as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        for ((key, value) in map) {
            val n = SyncJson.long(value) ?: SyncJson.double(value)?.toLong() ?: continue
            out[key.toString()] = n
        }
        return out
    }

    /** Body fields this version does not read for this type (kept and sent on). */
    fun unknownFields(): Map<String, Any?> {
        val known = SyncTypes.FIELDS[t] ?: return body
        return body.filterKeys { it !in known && it !in SyncTypes.HEADER }
    }

    fun with(u: Long = this.u, d: String = this.d, x: Boolean = this.x, body: Map<String, Any?> = this.body) =
        SyncRecord(t, k, u, d, x, body)

    override fun equals(other: Any?): Boolean = other is SyncRecord && other.canonical == canonical
    override fun hashCode(): Int = canonical.hashCode()
    override fun toString(): String = "SyncRecord($t|$k u=$u d=$d x=$x)"

    companion object {
        /** A record from a parsed JSON object, or null if it lacks `t`, `k`, `u` or `d`. */
        fun fromJson(value: Any?): SyncRecord? {
            val map = value as? Map<*, *> ?: return null
            val t = map["t"] as? String ?: return null
            val k = map["k"] as? String ?: return null
            val u = SyncJson.long(map["u"]) ?: return null
            val d = map["d"] as? String ?: return null
            if (t.isEmpty() || k.isEmpty() || d.isEmpty()) return null
            val x = map["x"] == true
            val body = LinkedHashMap<String, Any?>()
            for ((key, v) in map) {
                val name = key?.toString() ?: continue
                if (name !in SyncTypes.HEADER) body[name] = v
            }
            return SyncRecord(t, k, u, d, x, body)
        }

        fun tombstone(t: String, k: String, u: Long, d: String) = SyncRecord(t, k, u, d, true)

        fun pliKey(playlistId: String, videoId: String) = "$playlistId|$videoId"

        /** `<playlist id>|<video id>` split at the first `|`, or null. */
        fun splitPliKey(key: String): Pair<String, String>? {
            val i = key.indexOf('|')
            if (i <= 0 || i == key.length - 1) return null
            return key.substring(0, i) to key.substring(i + 1)
        }

        fun fbKey(type: String, targetId: String) = "$type:$targetId"

        /** `<TYPE>:<target id>` split at the first `:`, or null. */
        fun splitFbKey(key: String): Pair<String, String>? {
            val i = key.indexOf(':')
            if (i <= 0 || i == key.length - 1) return null
            return key.substring(0, i) to key.substring(i + 1)
        }
    }
}
