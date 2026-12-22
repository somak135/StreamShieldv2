package com.example.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Which Gemini models answer, chosen without a fixed list: Google adds and retires models often
 * and their names follow no pattern ("gemini-helium", "gemini-4-hydrogen").
 *
 * - **Free or not, and how strong:** Google's public pricing page ([PRICING_URL], no key sent)
 *   gives every model's free-tier status and its paid price; [parsePricing] reads it. The paid
 *   price per million output tokens is Google's own measure of how strong and heavy a model is,
 *   so among the free models the dearest one answers first.
 * - **Only what the key offers** and only general chat models ([isGeneralChat]: no speech, image,
 *   live, robotics or preview models), see [candidates].
 * - **Balanced by what this phone measures** ([Stats]): a model that is mostly busy ("high
 *   demand") moves down for a while, one that keeps refusing the requests moves down, and one
 *   that uses far more tokens than the next one for its answers swaps with it ([order]).
 * - The lightest free model writes the suggested questions ([lightest]).
 */
object ModelCatalog {
    /** Google's pricing page (redirects to aistudio.google.com; fetched weekly, no key). */
    const val PRICING_URL = "https://ai.google.dev/gemini-api/docs/pricing"

    /** A model on the pricing page: free on the free tier or not, paid price per 1M output tokens. */
    data class Priced(val id: String, val free: Boolean, val outputPrice: Double)

    /** A model this key may use for free, with its paid price (the strength measure). */
    data class Candidate(val id: String, val price: Double)

    /**
     * The models on Google's pricing page (December 2026: a section per model headed
     * "## Gemini Hydrogen {#gemini-4-hydrogen}", a note when it is "not available on the Free
     * tier", a table whose "Output price" row holds the free tier's cell, "Free of charge" or
     * "Not available", then the paid price). Works on the HTML page and on the Markdown copy
     * Google serves to apps; sections without an output price (embeddings) are left out.
     */
    fun parsePricing(page: String): List<Priced> {
        val text = page
            .replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
        val headings = Regex("## [^{#]{1,80}\\{#([a-z0-9.\\-]+)\\}").findAll(text).toList()
        val out = ArrayList<Priced>()
        headings.forEachIndexed { i, heading ->
            val id = heading.groupValues[1]
            if (!id.startsWith("gemini-") || out.any { it.id == id }) return@forEachIndexed
            val end = if (i + 1 < headings.size) headings[i + 1].range.first else text.length
            val section = text.substring(heading.range.last + 1, end)
            val row = OUTPUT_ROW.find(section) ?: return@forEachIndexed
            val price = row.groupValues[2].toDoubleOrNull() ?: return@forEachIndexed
            val free = row.groupValues[1].equals("Free of charge", ignoreCase = true) &&
                !NOT_FREE.containsMatchIn(section.take(2000))
            out += Priced(id, free, price)
        }
        return out
    }

    private val OUTPUT_ROW = Regex("Output price[^$]{0,200}?(Free of charge|Not available)[^$]{0,40}\\\$([0-9.]+)", RegexOption.IGNORE_CASE)
    private val NOT_FREE = Regex("not available on the Free tier", RegexOption.IGNORE_CASE)

    /** Model kinds that cannot answer a question about a video (or are not stable yet). */
    private val SPECIAL = Regex(
        "live|tts|transcribe|image|banana|robotics|embedding|decision|translate|audio|preview|exp|" +
            "customtools|computer-use|omni|lyria|veo|imagen|aqa|learnlm|deep-research|antigravity|nano"
    )

    /** A general chat model (the kind that answers questions), by its name. */
    fun isGeneralChat(id: String): Boolean = id.startsWith("gemini-") && !SPECIAL.containsMatchIn(id.removePrefix("gemini-"))

    /** The general chat models that are free and that this key offers ([keyModels]). */
    fun candidates(keyModels: List<String>, priced: List<Priced>): List<Candidate> =
        priced.filter { it.free && isGeneralChat(it.id) && it.id in keyModels }.map { Candidate(it.id, it.outputPrice) }

    /**
     * The order the models are asked in: the strongest (dearest) free model first; equals by
     * fewer busy answers, then the newer version, then fewer tokens per answer. A model mostly busy lately ([BUSY_MEMORY_MS],
     * at least [MIN_TRIES] tries, over [BUSY_RATE] busy) or that keeps refusing (never answering)
     * goes after the others. A model that spends more than [HUNGRY_RATIO] times the tokens of the
     * one after it (both with [MIN_ANSWERS] answers) swaps with it.
     */
    fun order(candidates: List<Candidate>, stats: Map<String, Stats>, now: Long): List<String> {
        fun busyRate(id: String): Double {
            val s = stats[id] ?: return 0.0
            return if (now - s.at < BUSY_MEMORY_MS) s.busyRate else 0.0
        }
        fun demoted(id: String): Boolean {
            val s = stats[id] ?: return false
            val busy = now - s.at < BUSY_MEMORY_MS && s.tries >= MIN_TRIES && s.busyRate > BUSY_RATE
            val refusing = s.refused >= MIN_TRIES - 1 && s.answers < 0.5
            return busy || refusing
        }
        val sorted = candidates.sortedWith(
            compareBy<Candidate>({ demoted(it.id) }, { -it.price }, { busyRate(it.id) }, { -version(it.id) }, { stats[it.id]?.tokensPerAnswer ?: 0.0 }, { it.id })
        ).map { it.id }.toMutableList()
        var i = 0
        while (i < sorted.size - 1) {
            val a = stats[sorted[i]]
            val b = stats[sorted[i + 1]]
            val hungry = a != null && b != null && a.answers >= MIN_ANSWERS && b.answers >= MIN_ANSWERS &&
                demoted(sorted[i]) == demoted(sorted[i + 1]) &&
                (a.tokensPerAnswer ?: 0.0) > HUNGRY_RATIO * (b.tokensPerAnswer ?: Double.MAX_VALUE)
            if (hungry) {
                sorted[i] = sorted[i + 1].also { sorted[i + 1] = sorted[i] }
                i += 2
            } else {
                i++
            }
        }
        return sorted
    }

    /** The version in a model's name ("gemini-3.8-flash" 3.8, "gemini-4-hydrogen" 4), 0 without one. */
    fun version(id: String): Double = Regex("^gemini-(\\d+(?:\\.\\d+)?)").find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    /** The cheapest free model (suggested questions, the last one asked), other than [main] if there is a choice. */
    fun lightest(candidates: List<Candidate>, main: String): String? =
        (candidates.filter { it.id != main }.ifEmpty { candidates }).minByOrNull { it.price }?.id

    const val BUSY_MEMORY_MS = 6L * 60 * 60 * 1000
    /** Faded counts: about four tries in a row. */
    const val MIN_TRIES = 3.0
    const val BUSY_RATE = 0.6
    const val MIN_ANSWERS = 3.0
    const val HUNGRY_RATIO = 2.5
    /** Each new result counts against the old ones decayed by this (about the last ten count). */
    const val DECAY = 0.85

    /**
     * What this phone saw of a model, with older results fading ([DECAY]): tries, busy answers
     * (503 "high demand", free limit reached), refusals (an error other than busy), answers, and
     * the tokens they spent beyond the question (thinking and answer) and time they took.
     */
    data class Stats(
        val tries: Double = 0.0,
        val busy: Double = 0.0,
        val refused: Double = 0.0,
        val answers: Double = 0.0,
        val tokens: Double = 0.0,
        val ms: Double = 0.0,
        val at: Long = 0L
    ) {
        val busyRate: Double get() = if (tries > 0) busy / tries else 0.0
        val tokensPerAnswer: Double? get() = if (answers > 0) tokens / answers else null

        private fun faded() = Stats(tries * DECAY, busy * DECAY, refused * DECAY, answers * DECAY, tokens * DECAY, ms * DECAY, at)
        fun answered(tokens: Int, ms: Long, now: Long) = faded().let {
            it.copy(tries = it.tries + 1, answers = it.answers + 1, tokens = it.tokens + tokens, ms = it.ms + ms, at = now)
        }
        fun busyAnswer(now: Long) = faded().let { it.copy(tries = it.tries + 1, busy = it.busy + 1, at = now) }
        fun refusal(now: Long) = faded().let { it.copy(tries = it.tries + 1, refused = it.refused + 1, at = now) }

        fun toJson(): JSONObject = JSONObject().put("t", tries).put("b", busy).put("r", refused)
            .put("a", answers).put("k", tokens).put("m", ms).put("at", at)

        companion object {
            fun fromJson(o: JSONObject) = Stats(
                o.optDouble("t", 0.0), o.optDouble("b", 0.0), o.optDouble("r", 0.0),
                o.optDouble("a", 0.0), o.optDouble("k", 0.0), o.optDouble("m", 0.0), o.optLong("at", 0L)
            )
        }
    }

    fun statsToJson(stats: Map<String, Stats>): String =
        JSONObject().also { o -> stats.forEach { (id, s) -> o.put(id, s.toJson()) } }.toString()

    fun statsFromJson(text: String): Map<String, Stats> = try {
        val o = JSONObject(text)
        o.keys().asSequence().associateWith { Stats.fromJson(o.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyMap()
    }

    fun candidatesToJson(list: List<Candidate>): String =
        JSONArray().also { a -> list.forEach { a.put(JSONObject().put("id", it.id).put("price", it.price)) } }.toString()

    fun candidatesFromJson(text: String): List<Candidate> = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Candidate(it.optString("id"), it.optDouble("price", 0.0)) } }
            .filter { it.id.isNotBlank() }
    } catch (_: Exception) {
        emptyList()
    }
}
