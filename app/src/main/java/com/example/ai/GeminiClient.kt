package com.example.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Google's Gemini API (generativelanguage.googleapis.com, REST), with the user's own key: no SDK,
 * so the app stays small. Answers are streamed (server-sent events) so they appear as they are
 * written, as in YouTube's "Ask". The key goes in a header, never in an address or a log.
 *
 * Model names change often (December 2026: newer ones than many guides list), so none is fixed:
 * [pickModels] chooses from the key's own model list (Settings → Check key), the newest stable
 * "Flash" and "Flash-Lite"; until then the "-latest" aliases are used.
 */
class GeminiClient(private val http: OkHttpClient = DEFAULT_HTTP) {

    /** A turn of the conversation: the user's or the model's text. */
    data class Turn(val fromUser: Boolean, val text: String)

    /**
     * Why a request failed, in words for the user. [notYetActive]: Google refused a key of the
     * new kind ("AQ.", since May 2026) as unauthenticated, which a key made in the last minute
     * also gets until Google has switched it on.
     */
    class GeminiException(val kind: Kind, message: String, val notYetActive: Boolean = false) : Exception(message)

    enum class Kind { NO_KEY, BAD_KEY, LIMIT, NOT_ALLOWED, MODEL_GONE, OFFLINE, OTHER }

    /** The key's models that can answer (names without "models/"); throws [GeminiException]. */
    fun listModels(key: String): List<String> {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        val names = ArrayList<String>()
        var page = ""
        repeat(5) {
            val url = "$BASE/models?pageSize=200" + if (page.isNotBlank()) "&pageToken=$page" else ""
            val json = execute(Request.Builder().url(url).header(KEY_HEADER, key).get().build())
            val models = json.optJSONArray("models") ?: JSONArray()
            for (i in 0 until models.length()) {
                val m = models.optJSONObject(i) ?: continue
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if ("generateContent" in methods) names += m.optString("name").removePrefix("models/")
            }
            page = json.optString("nextPageToken")
            if (page.isBlank()) return names
        }
        return names
    }

    /**
     * Streams an answer: [systemText] (the video and the rules), the conversation [turns] (the
     * last one the user's question). [videoUrl]: when the video has no captions, Gemini watches
     * it from its YouTube address (given with the first question). [onText] gets the text so far.
     */
    fun stream(
        key: String,
        model: String,
        systemText: String,
        turns: List<Turn>,
        videoUrl: String? = null,
        onText: (String) -> Unit
    ): String {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        val body = requestBody(systemText, turns, videoUrl, maxTokens = 2048)
        val request = Request.Builder()
            .url("$BASE/models/$model:streamGenerateContent?alt=sse")
            .header(KEY_HEADER, key)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        val out = StringBuilder()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw errorFor(response.code, response.body?.string().orEmpty())
                val source = response.body?.source() ?: throw GeminiException(Kind.OTHER, OTHER_TEXT)
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    val delta = SseParser.text(line) ?: continue
                    out.append(delta)
                    onText(out.toString())
                }
            }
        } catch (e: IOException) {
            if (out.isNotEmpty()) return out.toString()
            throw GeminiException(Kind.OFFLINE, OFFLINE_TEXT)
        }
        return out.toString()
    }

    /** One short answer, not streamed (the suggested questions). */
    fun generate(key: String, model: String, systemText: String, prompt: String, videoUrl: String? = null): String {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        val body = requestBody(systemText, listOf(Turn(true, prompt)), videoUrl, maxTokens = 512)
        val json = execute(
            Request.Builder()
                .url("$BASE/models/$model:generateContent")
                .header(KEY_HEADER, key)
                .post(body.toString().toRequestBody(JSON_TYPE))
                .build()
        )
        return SseParser.textOf(json)
    }

    private fun requestBody(systemText: String, turns: List<Turn>, videoUrl: String?, maxTokens: Int): JSONObject {
        val contents = JSONArray()
        turns.forEachIndexed { i, turn ->
            val parts = JSONArray()
            // The video itself, with the first question (Gemini watches it from its address).
            if (i == 0 && turn.fromUser && videoUrl != null) {
                parts.put(JSONObject().put("fileData", JSONObject().put("fileUri", videoUrl)))
            }
            parts.put(JSONObject().put("text", turn.text))
            contents.put(JSONObject().put("role", if (turn.fromUser) "user" else "model").put("parts", parts))
        }
        val config = JSONObject().put("maxOutputTokens", maxTokens).put("temperature", 0.4)
        // A video watched from its address: a frame every second at low resolution is enough and
        // uses about a third of the tokens (the free tier counts them).
        if (videoUrl != null) config.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            .put("contents", contents)
            .put("generationConfig", config)
    }

    private fun execute(request: Request): JSONObject {
        try {
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw errorFor(response.code, text)
                return try { JSONObject(text) } catch (_: Exception) { throw GeminiException(Kind.OTHER, OTHER_TEXT) }
            }
        } catch (e: IOException) {
            throw GeminiException(Kind.OFFLINE, OFFLINE_TEXT)
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val KEY_HEADER = "x-goog-api-key"
        const val DEFAULT_MODEL = "gemini-flash-latest"
        const val DEFAULT_LITE_MODEL = "gemini-flash-lite-latest"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        const val NO_KEY_TEXT = "Add your Gemini key in Settings → Ask (AI)."
        const val BAD_KEY_TEXT = "Your Gemini key isn't working. Check it in Settings → Ask (AI)."
        const val NEW_KEY_TEXT = "Google hasn't accepted your Gemini key. A key made in the last minute may not work yet; otherwise check it in Settings → Ask (AI)."
        const val LIMIT_TEXT = "Gemini's free limit is reached for now. Try again a little later."
        const val NOT_ALLOWED_TEXT = "Gemini isn't available for this key or this video."
        const val OFFLINE_TEXT = "No connection. Try again when you're online."
        const val OTHER_TEXT = "Gemini couldn't answer this time. Try again."

        private val DEFAULT_HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                // Streaming: pauses between pieces (and the video being watched) can be long.
                .readTimeout(90, TimeUnit.SECONDS)
                .build()
        }

        /** The user-facing failure for an HTTP [code] and Google's error [body]. */
        fun errorFor(code: Int, body: String): GeminiException {
            val error = try { JSONObject(body).optJSONObject("error") } catch (_: Exception) { null }
            val status = error?.optString("status").orEmpty()
            val text = body.lowercase()
            return when {
                // Google's new keys ("AQ.") are refused with 401 UNAUTHENTICATED, also while a
                // just-made key is being switched on (up to a minute); old ones ("AIza") with 400.
                code == 401 -> GeminiException(Kind.BAD_KEY, NEW_KEY_TEXT, notYetActive = true)
                "api_key_invalid" in text || "api key not valid" in text -> GeminiException(Kind.BAD_KEY, BAD_KEY_TEXT)
                code == 429 || status == "RESOURCE_EXHAUSTED" -> GeminiException(Kind.LIMIT, LIMIT_TEXT)
                code == 404 || status == "NOT_FOUND" -> GeminiException(Kind.MODEL_GONE, OTHER_TEXT)
                code == 403 || status == "PERMISSION_DENIED" || status == "FAILED_PRECONDITION" -> GeminiException(Kind.NOT_ALLOWED, NOT_ALLOWED_TEXT)
                else -> GeminiException(Kind.OTHER, OTHER_TEXT)
            }
        }

        /**
         * From the key's model list: the newest stable "Flash" and "Flash-Lite" (a version number
         * in the name, no preview/experimental or special-purpose model), else the aliases.
         */
        fun pickModels(names: List<String>): Pair<String, String> {
            val pattern = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash(-lite)?(-\\d{3})?$")
            data class Candidate(val name: String, val version: Double, val lite: Boolean)
            val candidates = names.mapNotNull { name ->
                val m = pattern.matchEntire(name) ?: return@mapNotNull null
                Candidate(name, m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null, m.groupValues[2].isNotEmpty())
            }
            val main = candidates.filter { !it.lite }.maxWithOrNull(compareBy<Candidate>({ it.version }, { it.name.length }))?.name
                ?: DEFAULT_MODEL.takeIf { it in names || names.isEmpty() } ?: DEFAULT_MODEL
            val lite = candidates.filter { it.lite }.maxWithOrNull(compareBy<Candidate>({ it.version }, { it.name.length }))?.name
                ?: DEFAULT_LITE_MODEL
            return main to lite
        }
    }
}

/** Gemini's streamed answer: "data: {json}" lines, each with the next piece of text. */
object SseParser {
    fun text(line: String): String? {
        if (!line.startsWith("data:")) return null
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return null
        return try {
            textOf(JSONObject(payload)).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /** The answer text of a response (its first candidate's parts, thoughts left out). */
    fun textOf(json: JSONObject): String {
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: return ""
        val out = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            out.append(p.optString("text"))
        }
        return out.toString()
    }
}
