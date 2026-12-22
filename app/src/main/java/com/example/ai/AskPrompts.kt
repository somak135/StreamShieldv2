package com.example.ai

import org.json.JSONObject
import java.util.Locale

/** A video's captions as the page read them: start (ms) and text of each line. */
data class VideoTranscript(val language: String, val lines: List<Pair<Long, String>>)

/**
 * What "Ask about this video" sends to Gemini and how its answers are read: the transcript in a
 * compact timed form, the rules (cite moments as time ranges, short Markdown, the user's
 * language, follow-up questions after a marker), YouTube's three fixed suggestions, and the
 * time ranges in answers that jump the video (as in YouTube's Ask).
 */
object AskPrompts {

    /** YouTube's fixed suggestions (Ask, December 2026), with what is actually asked. */
    enum class Fixed(val label: String, val prompt: String) {
        SUMMARIZE("Summarize the video", "Summarize the video."),
        QUIZ(
            "Quiz me",
            "Quiz me on this video: 5 multiple-choice questions, each with options A to D. " +
                "Put the answers at the end, each with the moment of the video that explains it."
        ),
        FLASHCARDS(
            "Learn with flashcards",
            "Make 8 flashcards from this video, each as \"**Front:** ...\" then \"Back: ...\" " +
                "(the words Front and Back in the language you write in), with the moment of the video it comes from."
        )
    }

    const val FOLLOW_UPS_MARKER = "<<<FOLLOWUPS>>>"

    /** The transcript as "[m:ss] text" lines, joined into pieces of about [chunkMs]. */
    fun transcriptText(transcript: VideoTranscript, chunkMs: Long = 15_000L): String {
        val out = StringBuilder()
        var chunkStart = -1L
        val chunk = StringBuilder()
        fun flush() {
            if (chunk.isNotBlank()) out.append('[').append(clock(chunkStart)).append("] ").append(chunk.toString().trim()).append('\n')
            chunk.setLength(0)
            chunkStart = -1L
        }
        for ((ms, text) in transcript.lines) {
            val clean = text.replace('\n', ' ').trim()
            if (clean.isEmpty()) continue
            if (chunkStart >= 0 && ms - chunkStart >= chunkMs) flush()
            if (chunkStart < 0) chunkStart = ms
            chunk.append(clean).append(' ')
        }
        flush()
        return out.toString()
    }

    /** A language Ask can write in: its English name (what the prompts say) and its own name. */
    data class Language(val name: String, val native: String)

    /**
     * Settings → Ask → Language (owner's choice, December 2026: English by default; another
     * language only when asked for in the chat). Answers used to follow "the video's language",
     * and auto-dubbed videos (whose captions came from a dub) got Arabic and Chinese answers.
     */
    const val DEFAULT_LANGUAGE = "English"

    val LANGUAGES = listOf(
        Language("English", "English"),
        Language("Arabic", "العربية"),
        Language("Bengali", "বাংলা"),
        Language("Chinese (Simplified)", "简体中文"),
        Language("Chinese (Traditional)", "繁體中文"),
        Language("Dutch", "Nederlands"),
        Language("French", "Français"),
        Language("German", "Deutsch"),
        Language("Gujarati", "ગુજરાતી"),
        Language("Hebrew", "עברית"),
        Language("Hindi", "हिन्दी"),
        Language("Indonesian", "Bahasa Indonesia"),
        Language("Italian", "Italiano"),
        Language("Japanese", "日本語"),
        Language("Kannada", "ಕನ್ನಡ"),
        Language("Korean", "한국어"),
        Language("Malayalam", "മലയാളം"),
        Language("Marathi", "मराठी"),
        Language("Persian", "فارسی"),
        Language("Polish", "Polski"),
        Language("Portuguese", "Português"),
        Language("Punjabi", "ਪੰਜਾਬੀ"),
        Language("Russian", "Русский"),
        Language("Spanish", "Español"),
        Language("Swedish", "Svenska"),
        Language("Tamil", "தமிழ்"),
        Language("Telugu", "తెలుగు"),
        Language("Thai", "ไทย"),
        Language("Turkish", "Türkçe"),
        Language("Ukrainian", "Українська"),
        Language("Urdu", "اردو"),
        Language("Vietnamese", "Tiếng Việt")
    )

    /** One of [LANGUAGES] by its English name (a stored or restored value), else [DEFAULT_LANGUAGE]. */
    fun language(name: String?): String =
        LANGUAGES.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }?.name ?: DEFAULT_LANGUAGE

    /** A caption language code ("ar", "pt-BR") in English words, or the code itself. */
    fun languageName(code: String): String {
        if (code.isBlank()) return ""
        val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
        return if (name.isBlank() || name.equals(code, ignoreCase = true)) code else name
    }

    /** The rules and the video (title, channel, description and the transcript if there is one). */
    fun systemText(
        title: String,
        channel: String,
        description: String,
        transcript: VideoTranscript?,
        language: String = DEFAULT_LANGUAGE
    ): String {
        val video = buildString {
            append("Title: ").append(title.ifBlank { "(unknown)" }).append('\n')
            if (channel.isNotBlank()) append("Channel: ").append(channel).append('\n')
            if (description.isNotBlank()) append("Description:\n").append(description.take(3000)).append('\n')
            if (transcript != null) {
                append("Transcript (").append(languageName(transcript.language).ifBlank { "captions" }).append("), each line with its start time:\n")
                append(transcriptText(transcript))
            } else {
                append("There is no transcript: watch the video given with the first question.\n")
            }
        }
        // An example request for another language than the chosen one.
        val example = if (language == "Spanish") "French" else "Spanish"
        return """
            You are "Ask about this video" in a YouTube app. You answer questions about the one video described below.
            Base your answers on the video. If it does not cover something, say so briefly; you may add a little general knowledge, marked as such.
            Cite the moments you rely on as time ranges in parentheses, like (2:43-5:31), or (1:02:10) for a single moment, using the video's times.
            Be concise: a short overview, then bullet points ("- ") with **bold** labels when that helps. Use only **bold** and bullet points: no headings, tables or links.
            Always write in $language (answers and follow-up questions), even when the video, its title, its transcript or the user's question is in another language. Use another language only when the user explicitly asks for one in the chat (for example "answer in $example"), and then keep to it for the rest of the conversation.
            After the answer, write a line with exactly $FOLLOW_UPS_MARKER and then 2 or 3 short follow-up questions the user might ask next, one per line, in the language of your answer, without numbers or bullets.

            $video
        """.trimIndent()
    }

    /** Asks for three short questions about this video (YouTube's video-specific suggestions), in [language]. */
    fun suggestionsPrompt(language: String = DEFAULT_LANGUAGE): String =
        "Write 3 short questions (at most 8 words each) that a viewer might want to ask about this video. " +
            "One per line, no numbering, no quotes, in $language (even if the video is in another language). " +
            "Do not write anything else."

    fun parseSuggestions(text: String): List<String> =
        text.lines()
            .map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("^\\d+[.)]\\s*"), "").trim().trim('"') }
            // Not an intro line such as "Here are 3 questions:".
            .filter { it.length in 3..90 && it != FOLLOW_UPS_MARKER && !it.endsWith(':') && !it.endsWith('：') }
            .take(3)

    /** An answer (so far) without the follow-up part, and the follow-up questions once there. */
    fun splitFollowUps(text: String): Pair<String, List<String>> {
        val at = text.indexOf(FOLLOW_UPS_MARKER)
        if (at < 0) {
            // While streaming, a marker that has only partly arrived is not shown.
            val partial = (FOLLOW_UPS_MARKER.length - 1 downTo 3).firstOrNull { text.endsWith(FOLLOW_UPS_MARKER.take(it)) }
            return (if (partial != null) text.dropLast(partial) else text).trimEnd() to emptyList()
        }
        val answer = text.substring(0, at).trimEnd()
        val followUps = text.substring(at + FOLLOW_UPS_MARKER.length).lines()
            .map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("^\\d+[.)]\\s*"), "").trim() }
            .filter { it.length in 3..120 }
            .take(3)
        return answer to followUps
    }

    /**
     * A time like 2:43 or 1:02:10, alone or as a range (2:43-5:31), anywhere in an answer: the
     * prompt asks for "(2:43-5:31)", but models also write "(0:04, 1:43)" or "at 2:43".
     */
    val TIME_RANGE = Regex("(?<![\\d:])(\\d{1,2}(?::\\d{2}){1,2})(?:\\s*[-–]\\s*(\\d{1,2}(?::\\d{2}){1,2}))?(?![\\d:])")

    /** Seconds of a clock time ("2:43", "1:02:10"), or null. */
    fun seconds(clock: String): Int? {
        val parts = clock.split(':').map { it.toIntOrNull() ?: return null }
        if (parts.size !in 2..3 || parts.drop(1).any { it >= 60 }) return null
        return parts.fold(0) { total, p -> total * 60 + p }
    }

    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** What the page sent for Ask: the video and its captions (null if it has none). */
    data class PageVideo(
        val videoId: String,
        val title: String,
        val channel: String,
        val description: String,
        val transcript: VideoTranscript?,
        /** How getting the captions went (the page's words, for the log and Diagnostics). */
        val captionNote: String = "",
        val lengthSeconds: Int = 0
    )

    /** The page's report ({videoId, lang, lines: [[ms, text]], title, channel, description}), or null. */
    fun parsePageVideo(json: String): PageVideo? = try {
        val o = JSONObject(json)
        val id = o.optString("videoId")
        val lines = o.optJSONArray("lines")
        val list = if (lines == null) emptyList() else (0 until lines.length()).mapNotNull { i ->
            val line = lines.optJSONArray(i) ?: return@mapNotNull null
            line.optLong(0) to line.optString(1)
        }.filter { it.second.isNotBlank() }
        if (id.isBlank()) null else PageVideo(
            id, o.optString("title"), o.optString("channel"), o.optString("description"),
            if (list.isEmpty()) null else VideoTranscript(o.optString("lang"), list),
            o.optString("how"), o.optInt("lengthSeconds")
        )
    } catch (_: Exception) {
        null
    }
}
