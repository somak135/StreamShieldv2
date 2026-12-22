package com.example.ai

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's Gemini API key and the models picked for it, in a SharedPreferences file of their
 * own ([FILE]) that is left out of Android's backups and device transfers (res/xml backup rules)
 * and is not part of the app's own backup file: the key stays on this phone. It is never logged.
 */
class GeminiKeyStore(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _hasKey = MutableStateFlow(key.isNotBlank())
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    val key: String get() = prefs.getString(KEY, "").orEmpty()
    /** The model answers come from (picked from the key's model list, see [GeminiClient.pickModels]). */
    val model: String get() = prefs.getString(MODEL, "").orEmpty().ifBlank { GeminiClient.DEFAULT_MODEL }
    /** A lighter model, tried when the main one's free limit is reached. */
    val liteModel: String get() = prefs.getString(LITE_MODEL, "").orEmpty().ifBlank { GeminiClient.DEFAULT_LITE_MODEL }
    val modelsCheckedAt: Long get() = prefs.getLong(MODELS_AT, 0L)
    /** Other models to ask when the main one is busy, in order (the light one comes last). */
    val fallbacks: List<String> get() = prefs.getString(FALLBACKS, "").orEmpty().split(',').filter { it.isNotBlank() }
    /** The free general models this key may use, with Google's prices ([ModelCatalog.candidates]); empty when the price list could not be read. */
    val candidates: List<ModelCatalog.Candidate> get() = ModelCatalog.candidatesFromJson(prefs.getString(CANDIDATES, "[]").orEmpty())
    /** What this phone saw of each model ([ModelCatalog.Stats]). */
    val stats: Map<String, ModelCatalog.Stats> get() = ModelCatalog.statsFromJson(prefs.getString(STATS, "{}").orEmpty())

    /** Models that answered "not found" / "no longer available" (404), with when: left out for a while. */
    val gone: Map<String, Long> get() = try {
        val o = JSONObject(prefs.getString(GONE, "{}").orEmpty())
        o.keys().asSequence().associateWith { o.optLong(it) }
    } catch (_: Exception) {
        emptyMap()
    }

    /**
     * [model] is gone for this key (Google still listed gemini-2.5-flash-lite as free in December
     * 2026, but it answered "no longer available to new users"): it leaves the candidates, and
     * if it wrote the suggestions, the next cheapest model does.
     */
    @Synchronized
    fun markGone(model: String, now: Long) {
        val left = candidates.filter { it.id != model }
        val edit = prefs.edit()
            .putString(GONE, JSONObject(gone + (model to now)).toString())
            .putString(CANDIDATES, ModelCatalog.candidatesToJson(left))
        if (liteModel == model) ModelCatalog.lightest(left, this.model)?.let { edit.putString(LITE_MODEL, it) }
        edit.apply()
    }

    /** The last answers' timings for Settings → Diagnostics (newest first; no question or answer text). */
    val trace: List<String> get() = try {
        val a = org.json.JSONArray(prefs.getString(TRACE, "[]").orEmpty())
        (0 until a.length()).map { a.optString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    fun saveTrace(lines: List<String>) {
        prefs.edit().putString(TRACE, org.json.JSONArray(lines).toString()).apply()
    }

    /** Notes a model's result (any thread). */
    @Synchronized
    fun recordStats(model: String, change: (ModelCatalog.Stats) -> ModelCatalog.Stats) {
        val all = stats.toMutableMap()
        all[model] = change(all[model] ?: ModelCatalog.Stats())
        prefs.edit().putString(STATS, ModelCatalog.statsToJson(all)).apply()
    }

    /** The [GeminiClient.PICK_RULE] the models were picked with (an older rule: pick again). */
    val modelsRule: Int get() = prefs.getInt(MODELS_RULE, 0)

    fun setKey(value: String) {
        val clean = value.trim()
        // Another key may be another project, with its own models and limits: start afresh.
        prefs.edit().putString(KEY, clean).remove(MODEL).remove(LITE_MODEL).remove(FALLBACKS).remove(MODELS_AT)
            .remove(CANDIDATES).remove(STATS).remove(GONE).apply()
        _hasKey.value = clean.isNotBlank()
    }

    fun setModels(
        model: String,
        lite: String,
        now: Long,
        fallbacks: List<String> = emptyList(),
        candidates: List<ModelCatalog.Candidate> = emptyList()
    ) {
        prefs.edit().putString(MODEL, model).putString(LITE_MODEL, lite).putLong(MODELS_AT, now)
            .putString(FALLBACKS, fallbacks.joinToString(",")).putInt(MODELS_RULE, GeminiClient.PICK_RULE)
            .putString(CANDIDATES, ModelCatalog.candidatesToJson(candidates)).apply()
    }

    /** A model is gone: pick them again before the next answer. */
    fun forgetModels() {
        prefs.edit().remove(MODELS_AT).apply()
    }

    companion object {
        /** Excluded in res/xml/backup_rules.xml and data_extraction_rules.xml: keep in step. */
        const val FILE = "gemini_key"
        private const val KEY = "key"
        private const val MODEL = "model"
        private const val LITE_MODEL = "lite_model"
        private const val MODELS_AT = "models_at"
        private const val MODELS_RULE = "models_rule"
        private const val FALLBACKS = "fallbacks"
        private const val CANDIDATES = "candidates"
        private const val STATS = "model_stats"
        private const val GONE = "gone_models"
        private const val TRACE = "ask_trace"
    }
}
