package com.example.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** One message of an Ask conversation. */
data class AskMessage(
    val id: Long,
    val fromUser: Boolean,
    /** The user's question (or a suggestion's label), or the answer so far (follow-ups taken out). */
    val text: String,
    /** The user picked one of the suggestions (shown as "Selected", as in YouTube). */
    val fromSuggestion: Boolean = false,
    val streaming: Boolean = false,
    val followUps: List<String> = emptyList(),
    /** Why the answer failed, in words for the user. */
    val error: String = ""
)

/** What the Ask sheet shows. */
data class AskUiState(
    val open: Boolean = false,
    val videoId: String = "",
    /** The three questions about this video (YouTube's video-specific suggestions). */
    val suggestions: List<String> = emptyList(),
    val suggestionsLoading: Boolean = false,
    val messages: List<AskMessage> = emptyList(),
    /** An answer is being written. */
    val busy: Boolean = false,
    /** No Gemini key yet: the sheet points to Settings. */
    val needsKey: Boolean = false
)

/**
 * "Ask about this video" (the app's optional Gemini feature, as YouTube's Ask): one session per
 * video while the app runs (YouTube keeps the conversation when the panel is closed and opened
 * again; a new video starts afresh), the video's captions from the page, three suggested
 * questions, streamed answers with follow-up questions. Nothing is stored on disk.
 *
 * Main thread, except the network calls (on [Dispatchers.IO]).
 */
class AskController(
    private val scope: CoroutineScope,
    private val keys: GeminiKeyStore,
    private val gemini: GeminiClient = GeminiClient(),
    /** The language to write in (Settings → Ask), read at each request. */
    private val language: () -> String = { AskPrompts.DEFAULT_LANGUAGE },
    /** Asks the player page for a video's captions (reported back to [onPageVideo]). */
    private val requestTranscript: (String) -> Unit
) {
    private val _state = MutableStateFlow(AskUiState())
    val state: StateFlow<AskUiState> = _state.asStateFlow()

    /** The result of the last key check, for Settings (empty: not checked). */
    private val _keyStatus = MutableStateFlow("")
    val keyStatus: StateFlow<String> = _keyStatus.asStateFlow()

    private class Session(val videoId: String) {
        var title = ""
        var channel = ""
        var description = ""
        var transcript: VideoTranscript? = null
        var transcriptAsked = false
        val transcriptReady = CompletableDeferred<Unit>()
        var suggestions: List<String> = emptyList()
        var suggestionsLoading = false
        var suggestionsTried = false
        /** The language the suggestions were written in (Settings → Ask may change it). */
        var suggestionsLanguage = ""
        var messages: List<AskMessage> = emptyList()
        var job: Job? = null
        /** When the ✦ was first tapped, and how long after it the page reported (0: not yet). */
        var openedAt = 0L
        var reportedAfter = 0L
        /** How getting the captions went, in the page's words; the video's length. */
        var captionNote = ""
        var lengthSeconds = 0
    }

    private val sessions = LinkedHashMap<String, Session>()
    private val ids = AtomicLong(1)

    /** The ✦ button was tapped on [videoId] ([title] and [channel] as the app knows them). */
    fun open(videoId: String, title: String, channel: String) {
        val session = session(videoId)
        if (session.openedAt == 0L) session.openedAt = System.currentTimeMillis()
        if (session.title.isBlank()) session.title = title
        if (session.channel.isBlank()) session.channel = channel
        if (!session.transcriptAsked) {
            session.transcriptAsked = true
            requestTranscript(videoId)
            // A page that never answers: go on without captions (Gemini watches the video).
            scope.launch {
                kotlinx.coroutines.delay(TRANSCRIPT_WAIT_MS)
                session.transcriptReady.complete(Unit)
            }
        }
        publish(session, open = true)
        loadSuggestions(session)
    }

    fun close() {
        _state.update { it.copy(open = false) }
    }

    /** The feature was turned off: close and forget every conversation. */
    fun clear() {
        sessions.values.forEach { it.job?.cancel() }
        sessions.clear()
        _state.value = AskUiState()
    }

    /** Another video is playing: the sheet of the previous one closes (its conversation is kept). */
    fun onVideoChanged(videoId: String) {
        val now = _state.value
        if (now.open && videoId.isNotBlank() && videoId != now.videoId) close()
    }

    /** The page's report for Ask (any thread). */
    fun onPageVideo(json: String) {
        val page = AskPrompts.parsePageVideo(json) ?: return
        scope.launch(Dispatchers.Main) {
            val session = sessions[page.videoId] ?: return@launch
            if (page.title.isNotBlank()) session.title = page.title
            if (page.channel.isNotBlank()) session.channel = page.channel
            if (page.description.isNotBlank()) session.description = page.description
            if (page.transcript != null) session.transcript = page.transcript
            if (page.captionNote.isNotBlank()) session.captionNote = page.captionNote
            if (page.lengthSeconds > 0) session.lengthSeconds = page.lengthSeconds
            if (session.reportedAfter == 0L && session.openedAt > 0) session.reportedAfter = (System.currentTimeMillis() - session.openedAt).coerceAtLeast(1)
            android.util.Log.i("StreamShield", "Ask ${page.videoId}: page reported " + (page.transcript?.let { "captions, ${it.lines.size} lines" } ?: "no captions") + " (${page.captionNote})")
            session.transcriptReady.complete(Unit)
            loadSuggestions(session)
        }
    }

    /** A question: typed, a suggestion ([fixed] for YouTube's three), or a follow-up. */
    fun ask(text: String, fixed: AskPrompts.Fixed? = null, fromSuggestion: Boolean = fixed != null) {
        val videoId = _state.value.videoId
        val session = sessions[videoId] ?: return
        val question = text.trim()
        if (question.isEmpty() || session.job?.isActive == true) return
        if (!keys.hasKey.value) {
            publish(session)
            return
        }
        val user = AskMessage(ids.getAndIncrement(), fromUser = true, text = fixed?.label ?: question, fromSuggestion = fromSuggestion)
        val answer = AskMessage(ids.getAndIncrement(), fromUser = false, text = "", streaming = true)
        // Earlier turns as Gemini needs them (a suggestion's full prompt, answers without follow-ups).
        val history = session.messages.filter { it.error.isEmpty() && it.text.isNotBlank() }.map {
            GeminiClient.Turn(it.fromUser, AskPrompts.Fixed.entries.firstOrNull { f -> it.fromUser && it.fromSuggestion && f.label == it.text }?.prompt ?: it.text)
        }
        val turns = history + GeminiClient.Turn(true, fixed?.prompt ?: question)
        session.messages = session.messages + user + answer
        publish(session)
        session.job = scope.launch {
            val waitStarted = System.currentTimeMillis()
            withTimeoutOrNull(TRANSCRIPT_WAIT_MS) { session.transcriptReady.await() }
            val system = AskPrompts.systemText(session.title, session.channel, session.description, session.transcript, language())
            val videoUrl = if (session.transcript == null) "https://www.youtube.com/watch?v=${session.videoId}" else null
            android.util.Log.i(
                "StreamShield",
                "Ask ${session.videoId}: " + (session.transcript?.let { "captions (${it.language}, ${it.lines.size} lines)" } ?: "no captions, Gemini watches the video") +
                    ", waited ${System.currentTimeMillis() - waitStarted} ms"
            )
            val waited = System.currentTimeMillis() - waitStarted
            val steps = java.util.Collections.synchronizedList(ArrayList<String>())
            var lastShown = 0L
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    answerWithFallbacks(system, turns, videoUrl, GeminiClient.videoFps(session.lengthSeconds), steps) { soFar ->
                        val now = System.currentTimeMillis()
                        if (now - lastShown >= STREAM_UI_MS) {
                            lastShown = now
                            val (shown, _) = AskPrompts.splitFollowUps(soFar)
                            // Only while it is still being written (a late piece must not cut the final text).
                            scope.launch(Dispatchers.Main) { updateAnswer(session, answer.id) { if (it.streaming) it.copy(text = shown) else it } }
                        }
                    }
                }
            }
            result.onSuccess { full ->
                val (shown, followUps) = AskPrompts.splitFollowUps(full)
                updateAnswer(session, answer.id) {
                    it.copy(text = shown, streaming = false, followUps = followUps,
                        error = if (shown.isBlank()) GeminiClient.OTHER_TEXT else "")
                }
            }.onFailure { e ->
                if (e !is GeminiClient.GeminiException) android.util.Log.w("StreamShield", "Ask failed: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
                val message = (e as? GeminiClient.GeminiException)?.message ?: GeminiClient.OTHER_TEXT
                updateAnswer(session, answer.id) { it.copy(streaming = false, error = message) }
            }
            // For Settings → Diagnostics: what was asked (the kind, not the words), whether the
            // captions were there, and each model tried with its time.
            val what = fixed?.label ?: if (fromSuggestion) "Suggested question" else "Typed question"
            val captions = session.transcript?.let { "captions (" + (if (it.language.isNotBlank()) "${it.language}, " else "") + "${it.lines.size} lines" + captionsReady(session) + ")" }
                ?: ((if (session.reportedAfter > 0) "no captions (${session.captionNote.ifBlank { "the page found none" }})" else "captions not ready in time") +
                    ": Gemini watched the video" + (if (session.lengthSeconds > 0) " (${AskPrompts.clock(session.lengthSeconds * 1000L)})" else ""))
            addTrace(
                "$what · $captions" + (if (waited >= 500) ", waited ${seconds(waited)} for them" else "") +
                    " · ${seconds(System.currentTimeMillis() - waitStarted)} in all: " + steps.joinToString("; ") +
                    (if (result.isFailure) " → not answered" else "")
            )
        }
    }

    private fun captionsReady(session: Session): String =
        if (session.reportedAfter > 0) ", ready ${seconds(session.reportedAfter)} after ✦" else ""

    /** The last answers' timings, newest first (Settings → Diagnostics). */
    private val _trace = MutableStateFlow(keys.trace)
    val trace: StateFlow<List<String>> = _trace.asStateFlow()

    private fun addTrace(line: String) {
        val stamp = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val lines = (listOf("$stamp $line") + _trace.value).take(TRACE_SIZE)
        _trace.value = lines
        keys.saveTrace(lines)
    }

    /** Saves the user's key and checks it (Settings). */
    fun setKey(key: String) {
        keys.setKey(key)
        if (key.isBlank()) _keyStatus.value = "" else checkKey()
    }

    private var checkJob: Job? = null

    /**
     * Checks the key and picks the models from its list (Settings → Check key). Google switches a
     * just-made key on within about a minute and refuses it until then, so a refused key of the
     * new kind is checked again a few times before it is called wrong.
     */
    fun checkKey() {
        val key = keys.key
        checkJob?.cancel()
        if (key.isBlank()) {
            _keyStatus.value = ""
            return
        }
        _keyStatus.value = CHECKING
        checkJob = scope.launch {
            var tries = 0
            while (true) {
                val result = try {
                    val main = withContext(Dispatchers.IO) { pickModels(key) }
                    "Key works · using $main"
                } catch (e: GeminiClient.GeminiException) {
                    if (e.notYetActive && tries < NEW_KEY_RETRIES) null
                    // Here the user is in Settings already.
                    else if (e.kind == GeminiClient.Kind.BAD_KEY) BAD_KEY_STATUS
                    else e.message ?: GeminiClient.OTHER_TEXT
                }
                if (result != null) {
                    _keyStatus.value = result
                    break
                }
                tries++
                _keyStatus.value = WAITING_FOR_KEY
                delay(NEW_KEY_RETRY_MS)
            }
            _state.update { it.copy(needsKey = !keys.hasKey.value) }
        }
    }

    // Blocking (IO): the answer. The models are asked in the order [ModelCatalog.order] gives
    // (the strongest free one first, balanced by what this phone saw) while they answer "high
    // demand" (503, often on the free tier in December 2026; refused in about half a second),
    // their free limit is reached, or they refuse the request (another may take it); a model
    // that is gone is skipped and the models are picked again next time. Every result is noted
    // ([GeminiKeyStore.recordStats]). All busy: the lightest once more, a moment later.
    private fun answerWithFallbacks(
        system: String,
        turns: List<GeminiClient.Turn>,
        videoUrl: String?,
        videoFps: Double?,
        steps: MutableList<String>,
        onText: (String) -> Unit
    ): String {
        val key = keys.key
        val pickStarted = System.currentTimeMillis()
        refreshModelsIfOld(key)
        (System.currentTimeMillis() - pickStarted).let { if (it >= 500) steps += "models picked again ${seconds(it)}" }
        val models = modelOrder()
        var refusal: GeminiClient.GeminiException? = null
        var anyBusy = false
        // One model asked; its result noted in [steps] (and the model's stats by the caller).
        fun attempt(model: String): String {
            val started = System.currentTimeMillis()
            var usage: GeminiClient.Usage? = null
            try {
                val text = gemini.stream(key, model, system, turns, videoUrl, videoFps, onUsage = { u ->
                    usage = u
                    keys.recordStats(model) { it.answered(u.thoughts + u.answer, u.ms, System.currentTimeMillis()) }
                }, onText = onText)
                steps += "$model answered in ${seconds(System.currentTimeMillis() - started)}" +
                    (usage?.let { " (first words ${seconds(it.firstMs)}, thinking ${it.thoughts} tokens)" } ?: "")
                return text
            } catch (e: GeminiClient.GeminiException) {
                val took = System.currentTimeMillis() - started
                steps += "$model " + when (e.kind) {
                    GeminiClient.Kind.BUSY -> when {
                        took >= 10_000 -> "no answer in ${seconds(took)}"
                        took >= 1_000 -> "busy (${seconds(took)})"
                        else -> "busy"
                    }
                    GeminiClient.Kind.LIMIT -> "free limit reached"
                    GeminiClient.Kind.MODEL_GONE -> "gone"
                    GeminiClient.Kind.OFFLINE -> "connection failed after ${seconds(took)}"
                    else -> "refused (${e.detail.take(60).ifBlank { e.kind.name.lowercase() }})"
                }
                throw e
            }
        }
        for (model in models) {
            try {
                return attempt(model)
            } catch (e: GeminiClient.GeminiException) {
                val now = System.currentTimeMillis()
                when (e.kind) {
                    GeminiClient.Kind.BUSY, GeminiClient.Kind.LIMIT -> {
                        anyBusy = true
                        keys.recordStats(model) { it.busyAnswer(now) }
                    }
                    GeminiClient.Kind.MODEL_GONE -> {
                        keys.markGone(model, now)
                        if (keys.candidates.isEmpty()) keys.forgetModels()
                    }
                    // The same for every model: no use asking the next one.
                    GeminiClient.Kind.NO_KEY, GeminiClient.Kind.BAD_KEY, GeminiClient.Kind.OFFLINE -> throw e
                    else -> {
                        if (refusal == null) refusal = e
                        keys.recordStats(model) { it.refusal(now) }
                    }
                }
                android.util.Log.i("StreamShield", "Ask: $model ${e.kind.name.lowercase()}, trying the next model")
            }
        }
        if (!anyBusy) throw refusal ?: GeminiClient.GeminiException(GeminiClient.Kind.OTHER, GeminiClient.OTHER_TEXT)
        Thread.sleep(BUSY_RETRY_MS)
        steps += "all busy, waited ${seconds(BUSY_RETRY_MS)}"
        return attempt(keys.liteModel)
    }

    // The models in the order they are asked: ranked again before each answer from Google's prices
    // (read weekly) and this phone's results; the built-in choice when the price list was never read.
    private fun modelOrder(): List<String> {
        val candidates = keys.candidates
        if (candidates.isEmpty()) return (listOf(keys.model) + keys.fallbacks + keys.liteModel).distinct()
        return (ModelCatalog.order(candidates, keys.stats, System.currentTimeMillis()) + keys.liteModel).distinct()
    }

    // Blocking (IO): models picked by an older rule or more than a week ago (Google adds and
    // retires models often) are picked again; a failure keeps the old ones.
    private fun refreshModelsIfOld(key: String) {
        if (keys.modelsRule == GeminiClient.PICK_RULE && System.currentTimeMillis() - keys.modelsCheckedAt < MODELS_MAX_AGE_MS) return
        runCatching { pickModels(key) }
    }

    /**
     * Blocking (IO): picks the models from the key's list and Google's pricing page (free or not,
     * paid price as the strength measure; [ModelCatalog]); returns the one that answers first.
     * Without the pricing page: the candidates read before (still offered by the key), else the
     * built-in choice ([GeminiClient.pickModels]). Throws what listing the key's models throws.
     */
    private fun pickModels(key: String): String {
        val now = System.currentTimeMillis()
        // Models that answered "no longer available" stay out for a while, though still listed.
        val gone = keys.gone.filterValues { now - it < GONE_MEMORY_MS }.keys
        val names = gemini.listModels(key).filter { it !in gone }
        val priced = runCatching { ModelCatalog.parsePricing(gemini.fetchPricing()) }
            .onFailure { android.util.Log.w("StreamShield", "Gemini price list not read: ${it.javaClass.simpleName}") }
            .getOrDefault(emptyList())
        val candidates = ModelCatalog.candidates(names, priced).ifEmpty { keys.candidates.filter { it.id in names } }
        if (candidates.isEmpty()) {
            val (main, lite) = GeminiClient.pickModels(names)
            val fallbacks = GeminiClient.pickFallbacks(names, main, lite)
            keys.setModels(main, lite, now, fallbacks)
            android.util.Log.i("StreamShield", "Gemini models (built-in choice): $main, then ${fallbacks.joinToString()}, $lite")
            return main
        }
        val order = ModelCatalog.order(candidates, keys.stats, now)
        val lite = ModelCatalog.lightest(candidates, order.first()) ?: order.last()
        keys.setModels(order.first(), lite, now, order.drop(1), candidates)
        // Model names and Google's prices only (no key).
        android.util.Log.i(
            "StreamShield",
            "Gemini models (Google's free list, ${priced.size} priced): " + candidates.joinToString { "${it.id} \$${it.price}" } +
                "; order " + order.joinToString() + "; light $lite"
        )
        return order.first()
    }

    // Blocking (IO): the suggested questions, from the lightest model; busy, refusing or gone, the
    // next lightest (at most [SUGGEST_TRIES] models: suggestions are not worth much of the allowance).
    private fun suggestWithFallbacks(system: String, language: String): String {
        val models = (listOf(keys.liteModel) + modelOrder().reversed()).distinct().take(SUGGEST_TRIES)
        var last: GeminiClient.GeminiException? = null
        for (model in models) {
            try {
                return gemini.generate(keys.key, model, system, AskPrompts.suggestionsPrompt(language))
            } catch (e: GeminiClient.GeminiException) {
                val now = System.currentTimeMillis()
                when (e.kind) {
                    GeminiClient.Kind.NO_KEY, GeminiClient.Kind.BAD_KEY, GeminiClient.Kind.OFFLINE -> throw e
                    GeminiClient.Kind.MODEL_GONE -> keys.markGone(model, now)
                    GeminiClient.Kind.BUSY, GeminiClient.Kind.LIMIT -> keys.recordStats(model) { it.busyAnswer(now) }
                    else -> keys.recordStats(model) { it.refusal(now) }
                }
                last = e
            }
        }
        throw last ?: GeminiClient.GeminiException(GeminiClient.Kind.OTHER, GeminiClient.OTHER_TEXT)
    }

    private fun loadSuggestions(session: Session) {
        // The language changed in Settings since they were written, and nothing was asked yet:
        // write them again (a kept session would otherwise show the old language all day).
        if (session.suggestionsTried && !session.suggestionsLoading && session.messages.isEmpty() &&
            session.suggestionsLanguage != language()
        ) {
            session.suggestionsTried = false
            session.suggestions = emptyList()
        }
        if (session.suggestionsTried || session.suggestionsLoading || !keys.hasKey.value) return
        session.suggestionsLoading = true
        publish(session)
        scope.launch {
            withTimeoutOrNull(TRANSCRIPT_WAIT_MS) { session.transcriptReady.await() }
            // Without captions, the suggestions come from the title and description only (watching
            // the video for them would use a lot of the free allowance).
            val lang = language()
            val system = AskPrompts.systemText(session.title, session.channel, session.description, session.transcript, lang)
            val text = runCatching {
                withContext(Dispatchers.IO) {
                    refreshModelsIfOld(keys.key)
                    suggestWithFallbacks(system, lang)
                }
            }.getOrDefault("")
            session.suggestions = AskPrompts.parseSuggestions(text)
            session.suggestionsLanguage = lang
            session.suggestionsLoading = false
            session.suggestionsTried = true
            publish(session)
        }
    }

    private fun updateAnswer(session: Session, id: Long, change: (AskMessage) -> AskMessage) {
        session.messages = session.messages.map { if (it.id == id) change(it) else it }
        publish(session)
    }

    private fun session(videoId: String): Session {
        sessions[videoId]?.let { return it }
        val created = Session(videoId)
        sessions[videoId] = created
        // Conversations of a few recent videos are kept (going back to a video finds it).
        while (sessions.size > MAX_SESSIONS) {
            val oldest = sessions.keys.first()
            sessions.remove(oldest)?.job?.cancel()
        }
        return created
    }

    /** Shows [session] in the sheet if it is the one open (or [open] opens it). */
    private fun publish(session: Session, open: Boolean = false) {
        val now = _state.value
        if (!open && now.videoId != session.videoId) return
        _state.value = AskUiState(
            open = open || now.open,
            videoId = session.videoId,
            suggestions = session.suggestions,
            suggestionsLoading = session.suggestionsLoading,
            messages = session.messages,
            // From the messages, not the job: the last update is made from inside the job.
            busy = session.messages.any { it.streaming },
            needsKey = !keys.hasKey.value
        )
    }

    companion object {
        const val CHECKING = "Checking…"
        const val WAITING_FOR_KEY = "New keys take up to a minute to work. Checking again…"
        const val BAD_KEY_STATUS = "Key not accepted. Copy it again with Google AI Studio's Copy button."
        /** A refused new-kind key is checked again this many times, this far apart (~1 minute). */
        const val NEW_KEY_RETRIES = 3
        const val NEW_KEY_RETRY_MS = 20_000L
        /** Both models busy: the main one is asked again after this wait (Google: "try again later"). */
        const val BUSY_RETRY_MS = 2_500L
        const val MODELS_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        /** A model that answered "no longer available" is left out this long. */
        const val GONE_MEMORY_MS = 30L * 24 * 60 * 60 * 1000
        const val SUGGEST_TRIES = 4
        /** Answers kept in Settings → Diagnostics. */
        const val TRACE_SIZE = 6

        /** "3.4 s" (Diagnostics). */
        fun seconds(ms: Long): String = String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
        /** How long an answer waits for the page's captions before Gemini watches the video. */
        const val TRANSCRIPT_WAIT_MS = 12_000L
        /** The sheet is updated at most this often while an answer streams in. */
        const val STREAM_UI_MS = 80L
        const val MAX_SESSIONS = 5
    }
}
