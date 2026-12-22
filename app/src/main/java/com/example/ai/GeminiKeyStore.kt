package com.example.ai

import android.content.Context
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
    /** The [GeminiClient.PICK_RULE] the models were picked with (an older rule: pick again). */
    val modelsRule: Int get() = prefs.getInt(MODELS_RULE, 0)

    fun setKey(value: String) {
        val clean = value.trim()
        prefs.edit().putString(KEY, clean).remove(MODEL).remove(LITE_MODEL).remove(FALLBACKS).remove(MODELS_AT).apply()
        _hasKey.value = clean.isNotBlank()
    }

    fun setModels(model: String, lite: String, now: Long, fallbacks: List<String> = emptyList()) {
        prefs.edit().putString(MODEL, model).putString(LITE_MODEL, lite).putLong(MODELS_AT, now)
            .putString(FALLBACKS, fallbacks.joinToString(",")).putInt(MODELS_RULE, GeminiClient.PICK_RULE).apply()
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
    }
}
