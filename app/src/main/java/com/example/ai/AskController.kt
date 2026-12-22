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
        var messages: List<AskMessage> = emptyList()
        var job: Job? = null
    }

    private val sessions = LinkedHashMap<String, Session>()
    private val ids = AtomicLong(1)

    /** The ✦ button was tapped on [videoId] ([title] and [channel] as the app knows them). */
    fun open(videoId: String, title: String, channel: String) {
        val session = session(videoId)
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
            android.util.Log.i("StreamShield", "Ask ${page.videoId}: page reported " + (page.transcript?.let { "captions, ${it.lines.size} lines" } ?: "no captions"))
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
            val system = AskPrompts.systemText(session.title, session.channel, session.description, session.transcript)
            val videoUrl = if (session.transcript == null) "https://www.youtube.com/watch?v=${session.videoId}" else null
            android.util.Log.i(
                "StreamShield",
                "Ask ${session.videoId}: " + (session.transcript?.let { "captions (${it.language}, ${it.lines.size} lines)" } ?: "no captions, Gemini watches the video") +
                    ", waited ${System.currentTimeMillis() - waitStarted} ms"
            )
            var lastShown = 0L
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    answerWithFallbacks(system, turns, videoUrl) { soFar ->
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
        }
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
                    val names = withContext(Dispatchers.IO) { gemini.listModels(key) }
                    val (main, lite) = GeminiClient.pickModels(names)
                    // Model names only (no key): which ones this key offers, and which were picked.
                    android.util.Log.i("StreamShield", "Gemini models: $main, $lite picked from ${names.sorted().joinToString()}")
                    keys.setModels(main, lite, System.currentTimeMillis(), GeminiClient.pickFallbacks(names, main, lite))
                    "Key works · answers from $main"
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

    // Blocking (IO): the answer. Each model the key has is asked in turn (the main one, the other
    // free ones, the light one) while they answer "high demand" (503, often on the free tier in
    // December 2026; the answer comes in about half a second) or their free limit is reached; a
    // model that is gone is skipped and the models are picked again next time. All busy: the
    // light one once more, a moment later.
    private fun answerWithFallbacks(
        system: String,
        turns: List<GeminiClient.Turn>,
        videoUrl: String?,
        onText: (String) -> Unit
    ): String {
        val key = keys.key
        refreshModelsIfOld(key)
        val models = (listOf(keys.model) + keys.fallbacks + keys.liteModel).distinct()
        for (model in models) {
            try {
                return gemini.stream(key, model, system, turns, videoUrl, onText)
            } catch (e: GeminiClient.GeminiException) {
                when (e.kind) {
                    GeminiClient.Kind.BUSY, GeminiClient.Kind.LIMIT -> Unit
                    GeminiClient.Kind.MODEL_GONE -> keys.forgetModels()
                    else -> throw e
                }
                android.util.Log.i("StreamShield", "Ask: $model ${e.kind.name.lowercase()}, trying the next model")
            }
        }
        Thread.sleep(BUSY_RETRY_MS)
        return gemini.stream(key, keys.liteModel, system, turns, videoUrl, onText)
    }

    // Blocking (IO): models picked by an older rule or more than a week ago (Google adds and
    // retires models often) are picked again from the key's list; a failure keeps the old ones.
    private fun refreshModelsIfOld(key: String) {
        val now = System.currentTimeMillis()
        if (keys.modelsRule == GeminiClient.PICK_RULE && now - keys.modelsCheckedAt < MODELS_MAX_AGE_MS) return
        runCatching { gemini.listModels(key) }.onSuccess { names ->
            val (main, lite) = GeminiClient.pickModels(names)
            val fallbacks = GeminiClient.pickFallbacks(names, main, lite)
            keys.setModels(main, lite, now, fallbacks)
            android.util.Log.i("StreamShield", "Gemini models picked again: $main, then ${fallbacks.joinToString()}, $lite")
        }
    }

    private fun loadSuggestions(session: Session) {
        if (session.suggestionsTried || session.suggestionsLoading || !keys.hasKey.value) return
        session.suggestionsLoading = true
        publish(session)
        scope.launch {
            withTimeoutOrNull(TRANSCRIPT_WAIT_MS) { session.transcriptReady.await() }
            // Without captions, the suggestions come from the title and description only (watching
            // the video for them would use a lot of the free allowance).
            val system = AskPrompts.systemText(session.title, session.channel, session.description, session.transcript)
            val text = runCatching {
                withContext(Dispatchers.IO) {
                    refreshModelsIfOld(keys.key)
                    try {
                        gemini.generate(keys.key, keys.liteModel, system, AskPrompts.SUGGESTIONS_PROMPT)
                    } catch (e: GeminiClient.GeminiException) {
                        // The light model busy or used up: the main one writes them.
                        if (e.kind != GeminiClient.Kind.BUSY && e.kind != GeminiClient.Kind.LIMIT) throw e
                        gemini.generate(keys.key, keys.model, system, AskPrompts.SUGGESTIONS_PROMPT)
                    }
                }
            }.getOrDefault("")
            session.suggestions = AskPrompts.parseSuggestions(text)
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
        const val WAITING_FOR_KEY = "Google hasn't switched this key on yet (a new key takes up to a minute). Checking again…"
        const val BAD_KEY_STATUS = "Google didn't accept this key. Copy it again in Google AI Studio with its Copy button."
        /** A refused new-kind key is checked again this many times, this far apart (~1 minute). */
        const val NEW_KEY_RETRIES = 3
        const val NEW_KEY_RETRY_MS = 20_000L
        /** Both models busy: the main one is asked again after this wait (Google: "try again later"). */
        const val BUSY_RETRY_MS = 2_500L
        const val MODELS_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        /** How long an answer waits for the page's captions before Gemini watches the video. */
        const val TRANSCRIPT_WAIT_MS = 12_000L
        /** The sheet is updated at most this often while an answer streams in. */
        const val STREAM_UI_MS = 80L
        const val MAX_SESSIONS = 5
    }
}
