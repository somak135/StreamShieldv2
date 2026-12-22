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

    /** What an answer cost: thinking and answer tokens (beyond the question), the time to its first words and in all. */
    data class Usage(val thoughts: Int, val answer: Int, val ms: Long, val firstMs: Long = 0L)

    /**
     * Why a request failed, in words for the user. [notYetActive]: Google refused a key of the
     * new kind ("AQ.", since May 2026) as unauthenticated, which a key made in the last minute
     * also gets until Google has switched it on.
     */
    class GeminiException(
        val kind: Kind,
        message: String,
        val notYetActive: Boolean = false,
        /** Google's own words, for deciding what to try next (never shown). */
        val detail: String = ""
    ) : Exception(message) {
        /** Google did not accept the thinking setting (a model without it): ask again without. */
        val thinkingRefused: Boolean get() = kind == Kind.OTHER && "thinking" in detail.lowercase()
        /** Google did not accept the video's frame rate: ask again without. */
        val fpsRefused: Boolean get() = kind == Kind.OTHER && Regex("fps|video_?metadata", RegexOption.IGNORE_CASE).containsMatchIn(detail)
    }

    enum class Kind { NO_KEY, BAD_KEY, LIMIT, BUSY, NOT_ALLOWED, MODEL_GONE, OFFLINE, OTHER }

    /** The key's models that can answer (names without "models/"); throws [GeminiException]. */
    fun listModels(key: String): List<String> {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        val names = ArrayList<String>()
        var page = ""
        repeat(5) {
            val url = "$BASE/models?pageSize=200" + if (page.isNotBlank()) "&pageToken=$page" else ""
            val json = execute(Request.Builder().url(url).header(KEY_HEADER, key).get().build(), "models")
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
        videoFps: Double? = null,
        onUsage: (Usage) -> Unit = {},
        onText: (String) -> Unit
    ): String {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        var thinkLess = true
        var fps = videoFps
        while (true) {
            try {
                return streamOnce(key, model, systemText, turns, videoUrl, thinkLess, fps, onUsage, onText)
            } catch (e: GeminiException) {
                when {
                    thinkLess && e.thinkingRefused -> thinkLess = false
                    fps != null && e.fpsRefused -> fps = null
                    else -> throw e
                }
            }
        }
    }

    /** Google's public pricing page ([ModelCatalog.PRICING_URL]); no key is sent. Throws IOException. */
    fun fetchPricing(): String {
        val request = Request.Builder().url(ModelCatalog.PRICING_URL).get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("pricing page: HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    private fun streamOnce(
        key: String,
        model: String,
        systemText: String,
        turns: List<Turn>,
        videoUrl: String?,
        thinkLess: Boolean,
        fps: Double?,
        onUsage: (Usage) -> Unit,
        onText: (String) -> Unit
    ): String {
        val started = System.currentTimeMillis()
        var firstText = 0L
        val body = requestBody(model, systemText, turns, videoUrl, maxTokens = ANSWER_TOKENS, thinkLess = thinkLess, fps = fps)
        val request = Request.Builder()
            .url("$BASE/models/$model:streamGenerateContent?alt=sse")
            .header(KEY_HEADER, key)
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        val out = StringBuilder()
        var lastData = ""
        val client = if (videoUrl != null) http else http.newBuilder().readTimeout(TEXT_WAIT_S, TimeUnit.SECONDS).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw failure(model, response.code, response.body?.string().orEmpty())
                val source = response.body?.source() ?: throw GeminiException(Kind.OTHER, OTHER_TEXT)
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) lastData = line
                    val delta = SseParser.text(line) ?: continue
                    if (firstText == 0L) firstText = System.currentTimeMillis() - started
                    out.append(delta)
                    onText(out.toString())
                }
            }
        } catch (e: IOException) {
            android.util.Log.w(LOG_TAG, "Gemini $model: connection ended (${e.javaClass.simpleName}) after ${out.length} chars")
            if (out.isNotEmpty()) return out.toString()
            // Asked, but no answer in time: the model is overloaded, not the phone offline.
            if (e is java.net.SocketTimeoutException && e.message?.contains("connect", ignoreCase = true) != true) {
                throw GeminiException(Kind.BUSY, BUSY_TEXT)
            }
            throw GeminiException(Kind.OFFLINE, OFFLINE_TEXT)
        }
        // How it went: time to the first words and in all, Google's finish reason and token
        // counts (never the key or the text).
        android.util.Log.i(
            LOG_TAG,
            "Gemini $model: ${out.length} chars, first after $firstText ms, all after ${System.currentTimeMillis() - started} ms, " +
                (if (videoUrl != null) "watching the video" + (fps?.let { " at $it fps" } ?: "") + ", " else "") + SseParser.why(lastData)
        )
        SseParser.usage(lastData)?.let { (thoughts, answer) -> onUsage(Usage(thoughts, answer, System.currentTimeMillis() - started, firstText)) }
        return out.toString()
    }

    /** One short answer, not streamed (the suggested questions). */
    fun generate(key: String, model: String, systemText: String, prompt: String, videoUrl: String? = null): String {
        if (key.isBlank()) throw GeminiException(Kind.NO_KEY, NO_KEY_TEXT)
        fun call(thinkLess: Boolean): JSONObject {
            val body = requestBody(model, systemText, listOf(Turn(true, prompt)), videoUrl, maxTokens = SHORT_TOKENS, thinkLess = thinkLess)
            return execute(
                Request.Builder()
                    .url("$BASE/models/$model:generateContent")
                    .header(KEY_HEADER, key)
                    .post(body.toString().toRequestBody(JSON_TYPE))
                    .build(),
                model
            )
        }
        val json = try { call(thinkLess = true) } catch (e: GeminiException) { if (e.thinkingRefused) call(thinkLess = false) else throw e }
        val text = SseParser.textOf(json)
        if (text.isBlank()) android.util.Log.w(LOG_TAG, "Gemini $model: empty answer, ${SseParser.why("data: $json")}")
        return text
    }

    private fun requestBody(
        model: String,
        systemText: String,
        turns: List<Turn>,
        videoUrl: String?,
        maxTokens: Int,
        thinkLess: Boolean,
        fps: Double? = null
    ): JSONObject {
        val contents = JSONArray()
        turns.forEachIndexed { i, turn ->
            val parts = JSONArray()
            // The video itself, with the first question (Gemini watches it from its address).
            if (i == 0 && turn.fromUser && videoUrl != null) {
                val video = JSONObject().put("fileData", JSONObject().put("fileUri", videoUrl))
                // A long video: fewer frames a second (each frame costs tokens; the sound is kept).
                if (fps != null) video.put("videoMetadata", JSONObject().put("fps", fps))
                parts.put(video)
            }
            parts.put(JSONObject().put("text", turn.text))
            contents.put(JSONObject().put("role", if (turn.fromUser) "user" else "model").put("parts", parts))
        }
        val config = JSONObject().put("maxOutputTokens", maxTokens).put("temperature", 0.4)
        // A video watched from its address: a frame every second at low resolution is enough and
        // uses about a third of the tokens (the free tier counts them).
        if (videoUrl != null) config.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
        // Newer models think before answering, by default at length: the answer then starts late
        // and the thinking counts against maxOutputTokens (a summary was cut off mid-sentence).
        // Answers about a video need little of it, as YouTube's quick answers show.
        if (thinkLess && thinkingLevelFor(model)) config.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            .put("contents", contents)
            .put("generationConfig", config)
    }

    /** [errorFor], with Google's reason in the log (its error answer; it never holds the key). */
    private fun failure(what: String, code: Int, body: String): GeminiException {
        val error = try { JSONObject(body).optJSONObject("error") } catch (_: Exception) { null }
        val message = error?.optString("message").orEmpty()
        android.util.Log.w(LOG_TAG, "Gemini $what: HTTP $code ${error?.optString("status").orEmpty()} ${message.take(300)}")
        val e = errorFor(code, body)
        return GeminiException(e.kind, e.message.orEmpty(), e.notYetActive, message)
    }

    private fun execute(request: Request, what: String): JSONObject {
        try {
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw failure(what, response.code, text)
                return try { JSONObject(text) } catch (_: Exception) { throw GeminiException(Kind.OTHER, OTHER_TEXT) }
            }
        } catch (e: IOException) {
            throw GeminiException(Kind.OFFLINE, OFFLINE_TEXT)
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        /** Room for an answer (and the little thinking left): a summary or a quiz fits easily. */
        const val ANSWER_TOKENS = 6144
        const val SHORT_TOKENS = 1024

        /**
         * Whether [model] takes `thinkingLevel` (Gemini 3 and later; 2.x models took a token
         * budget instead). Unknown names (aliases) get it too: a model that refuses it is asked
         * again without.
         */
        fun thinkingLevelFor(model: String): Boolean = !Regex("^gemini-[12](\\.|-)").containsMatchIn(model)
        private const val LOG_TAG = "StreamShield"
        private const val KEY_HEADER = "x-goog-api-key"
        const val DEFAULT_MODEL = "gemini-flash-latest"
        const val DEFAULT_LITE_MODEL = "gemini-flash-lite-latest"
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        const val NO_KEY_TEXT = "Add your Gemini key in Settings → Ask (AI)."
        const val BAD_KEY_TEXT = "Your Gemini key isn't working. Check it in Settings → Ask (AI)."
        const val NEW_KEY_TEXT = "Google hasn't accepted your Gemini key. A key made in the last minute may not work yet; otherwise check it in Settings → Ask (AI)."
        const val LIMIT_TEXT = "Gemini's free limit is reached for now. Try again a little later."
        const val BUSY_TEXT = "Gemini is busy right now. Try again in a moment."
        const val NOT_ALLOWED_TEXT = "Gemini isn't available for this key or this video."
        const val OFFLINE_TEXT = "No connection. Try again when you're online."
        const val OTHER_TEXT = "Gemini couldn't answer this time. Try again."

        private val DEFAULT_HTTP: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                // Streaming: pauses between pieces (and the video being watched) can be long.
                .readTimeout(VIDEO_WAIT_S, TimeUnit.SECONDS)
                .build()
        }

        /**
         * How long an answer may take to start: with the captions a model answers within seconds
         * (an overloaded one did not answer at all in 90 s, December 2026); watching a video
         * first takes longer.
         */
        const val TEXT_WAIT_S = 30L

        /** Frames Gemini looks at in a video it watches (fewer a second for a longer video). */
        const val MAX_VIDEO_FRAMES = 300

        /** The frame rate for a video of [lengthSeconds] (null: Google's own, 1 a second). */
        fun videoFps(lengthSeconds: Int): Double? {
            if (lengthSeconds <= MAX_VIDEO_FRAMES) return null
            return (Math.round(MAX_VIDEO_FRAMES * 100.0 / lengthSeconds) / 100.0).coerceAtLeast(0.01)
        }
        const val VIDEO_WAIT_S = 120L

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
                // "This model is currently experiencing high demand" (503, seen December 2026) and
                // other passing server trouble: another model, or the same a moment later, answers.
                code == 500 || code == 503 || code == 504 ||
                    status == "UNAVAILABLE" || status == "INTERNAL" || status == "DEADLINE_EXCEEDED" -> GeminiException(Kind.BUSY, BUSY_TEXT)
                code == 404 || status == "NOT_FOUND" -> GeminiException(Kind.MODEL_GONE, OTHER_TEXT)
                code == 403 || status == "PERMISSION_DENIED" || status == "FAILED_PRECONDITION" -> GeminiException(Kind.NOT_ALLOWED, NOT_ALLOWED_TEXT)
                else -> GeminiException(Kind.OTHER, OTHER_TEXT)
            }
        }

        /**
         * Only when Google's pricing page cannot be read ([ModelCatalog] picks the models
         * otherwise): Gemini 4 models that the free tier allowed in December 2026, best first
         * (Helium and Hydrogen "Free of charge"; Neon and Carbon "not available on the Free
         * tier"). A key without them gets the newest Flash.
         */
        val FREE_MAIN_MODELS = listOf("gemini-helium", "gemini-4-hydrogen")

        /** Raised when [pickModels] changes: models picked by an older rule are picked again. */
        const val PICK_RULE = 4

        /**
         * The models asked in turn when [main] is busy, before [lite]: the other free Gemini 4
         * models and the newest stable Flash that the key has.
         */
        fun pickFallbacks(names: List<String>, main: String, lite: String): List<String> {
            val flash = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash$")
            val newestFlash = names.mapNotNull { n -> flash.matchEntire(n)?.groupValues?.get(1)?.toDoubleOrNull()?.let { n to it } }
                .maxByOrNull { it.second }?.first
            return (FREE_MAIN_MODELS + listOfNotNull(newestFlash)).filter { it in names && it != main && it != lite }.distinct()
        }

        /**
         * From the key's model list: a free Gemini 4 model ([FREE_MAIN_MODELS]), else the newest
         * stable "Flash" (a version number in the name, no preview/experimental or special-purpose
         * model); and the newest stable "Flash-Lite" for quick work and as the fallback. Else the
         * aliases.
         */
        fun pickModels(names: List<String>): Pair<String, String> {
            val pattern = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash(-lite)?(-\\d{3})?$")
            data class Candidate(val name: String, val version: Double, val lite: Boolean)
            val candidates = names.mapNotNull { name ->
                val m = pattern.matchEntire(name) ?: return@mapNotNull null
                Candidate(name, m.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null, m.groupValues[2].isNotEmpty())
            }
            val main = FREE_MAIN_MODELS.firstOrNull { it in names }
                ?: candidates.filter { !it.lite }.maxWithOrNull(compareBy<Candidate>({ it.version }, { it.name.length }))?.name
                ?: DEFAULT_MODEL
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

    /** Thinking and answer tokens of a response's last piece (its usage), or null. */
    fun usage(dataLine: String): Pair<Int, Int>? {
        val json = try { JSONObject(dataLine.removePrefix("data:").trim()) } catch (_: Exception) { return null }
        val usage = json.optJSONObject("usageMetadata") ?: return null
        return usage.optInt("thoughtsTokenCount") to usage.optInt("candidatesTokenCount")
    }

    /** Why a response has no text, for the log: finish reason, block reason and token counts. */
    fun why(dataLine: String): String {
        val json = try { JSONObject(dataLine.removePrefix("data:").trim()) } catch (_: Exception) { return "no response" }
        val finish = json.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason").orEmpty()
        val blocked = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        val usage = json.optJSONObject("usageMetadata")
        val tokens = usage?.let {
            "prompt ${it.optInt("promptTokenCount")}, thoughts ${it.optInt("thoughtsTokenCount")}, answer ${it.optInt("candidatesTokenCount")}"
        }.orEmpty()
        return "finish=${finish.ifEmpty { "?" }}" + (if (blocked.isNotEmpty()) ", blocked=$blocked" else "") + ", $tokens"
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
