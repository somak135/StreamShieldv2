package com.example.ai

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.test.core.app.ApplicationProvider
import com.example.engine.AdBlockShieldEngine
import com.example.ui.components.ASK_SPARKLE_PATH
import com.example.ui.components.AskSparkleIcon
import com.example.ui.components.answerText
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Ask about this video": prompts, answers, timestamps and the Gemini client (a pretend server). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AskTest {

    private val transcript = VideoTranscript(
        "en",
        listOf(4_220L to "This is a 3.", 6_060L to "It's sloppily written", 21_000L to "Your brain sees it.", 3_725_000L to "The end.")
    )

    @Test
    fun `transcript is timed lines joined into pieces`() {
        assertEquals(
            "[0:04] This is a 3. It's sloppily written\n[0:21] Your brain sees it.\n[1:02:05] The end.\n",
            AskPrompts.transcriptText(transcript)
        )
    }

    @Test
    fun `rules carry the video, the transcript and the follow-up marker`() {
        val text = AskPrompts.systemText("Neural networks", "3Blue1Brown", "About layers", transcript)
        assertTrue(text.contains("Title: Neural networks"))
        assertTrue(text.contains("Channel: 3Blue1Brown"))
        assertTrue(text.contains("[0:04] This is a 3."))
        assertTrue(text.contains(AskPrompts.FOLLOW_UPS_MARKER))
        assertTrue(AskPrompts.systemText("T", "", "", null).contains("There is no transcript"))
    }

    @Test
    fun `answers and suggestions are in the chosen language, whatever the video's`() {
        // An English video's Arabic dub captions (auto-dubbed videos, December 2026) made Arabic
        // suggestions and a Chinese answer: the language (Settings → Ask) is now said outright.
        val arabic = VideoTranscript("ar", listOf(0L to "مرحبا"))
        val text = AskPrompts.systemText("Huge Damage Scaling!", "", "", arabic, language = "Bengali")
        assertTrue(text.contains("Always write in Bengali (answers and follow-up questions), even when the video"))
        assertTrue(text.contains("the user's question is in another language"))
        assertTrue(text.contains("only when the user explicitly asks for one in the chat"))
        assertTrue(text.contains("Transcript (Arabic)"))
        assertTrue(text.contains("in the language of your answer"))
        assertTrue(AskPrompts.systemText("T", "", "", null).contains("Always write in English"))
        assertTrue(AskPrompts.suggestionsPrompt("Bengali").contains("in Bengali (even if the video is in another language)"))
        assertFalse(AskPrompts.suggestionsPrompt().contains("video's language"))
        assertEquals("Portuguese", AskPrompts.languageName("pt-BR"))
        assertEquals("Hebrew", AskPrompts.languageName("iw"))
        assertEquals("", AskPrompts.languageName(""))
    }

    @Test
    fun `the language choices start with English, and odd stored values fall back to it`() {
        assertEquals("English", AskPrompts.DEFAULT_LANGUAGE)
        assertEquals("English", AskPrompts.LANGUAGES.first().name)
        assertEquals(AskPrompts.LANGUAGES.size, AskPrompts.LANGUAGES.map { it.name }.toSet().size)
        assertTrue(AskPrompts.LANGUAGES.all { it.name.isNotBlank() && it.native.isNotBlank() })
        assertEquals("Bengali", AskPrompts.language("bengali "))
        assertEquals("Chinese (Traditional)", AskPrompts.language("Chinese (Traditional)"))
        assertEquals("English", AskPrompts.language("Klingon"))
        assertEquals("English", AskPrompts.language(null))
        assertEquals("English", AskPrompts.language(""))
    }

    @Test
    fun `follow-ups are split off, also a marker still arriving`() {
        val (answer, followUps) = AskPrompts.splitFollowUps("Summary (0:04-2:42).\n<<<FOLLOWUPS>>>\n- What is a neuron?\n2. Why layers?\n")
        assertEquals("Summary (0:04-2:42).", answer)
        assertEquals(listOf("What is a neuron?", "Why layers?"), followUps)
        assertEquals("Almost done." to emptyList<String>(), AskPrompts.splitFollowUps("Almost done.\n<<<FOLL"))
    }

    @Test
    fun `suggestions are three clean questions`() {
        assertEquals(
            listOf("What is a neural network?", "Why use layers?", "How does it learn?"),
            AskPrompts.parseSuggestions("1. What is a neural network?\n- \"Why use layers?\"\n\nHow does it learn?\nOne more?")
        )
        // An intro line is no suggestion.
        assertEquals(
            listOf("Why use layers?", "How does it learn?"),
            AskPrompts.parseSuggestions("Here are 3 questions:\nWhy use layers?\nHow does it learn?")
        )
    }

    @Test
    fun `suggestions are written again after the language changes, until something is asked`() {
        val keys = GeminiKeyStore(ApplicationProvider.getApplicationContext())
        keys.setKey("test-key")
        var language = "English"
        var written = 0
        val client = GeminiClient(fake { request ->
            if (!request.url.toString().endsWith(":generateContent")) return@fake 404 to "{}"
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            written++
            val lang = if (body.contains("in Bengali (even")) "bn" else "en"
            200 to "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"First $lang?\\nSecond $lang?\\nThird $lang?\"}]}}]}"
        })
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
        val ask = AskController(scope, keys, client, language = { language }) {}
        ask.open("abc123def45", "A video", "A channel")
        ask.onPageVideo("{\"videoId\":\"abc123def45\",\"lang\":\"en\",\"lines\":[[0,\"Hello\"]]}")
        waitUntil { ask.state.value.suggestions.isNotEmpty() }
        assertEquals("First en?", ask.state.value.suggestions.first())

        // Settings → Ask → Bengali, then the same video's ✦ again: written again in Bengali.
        ask.close()
        language = "Bengali"
        ask.open("abc123def45", "A video", "A channel")
        waitUntil { ask.state.value.suggestions.firstOrNull() == "First bn?" }
        assertEquals(2, written)

        // Once something was asked, the suggestions are no longer shown, so not written again.
        ask.ask("Why?")
        ask.close()
        language = "English"
        ask.open("abc123def45", "A video", "A channel")
        waitUntil { false }
        assertEquals(2, written)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    /** Runs the main thread's queued work until [condition] holds (at most about a second). */
    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 1500
        while (!condition() && System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    @Test
    fun `clock times to seconds`() {
        assertEquals(163, AskPrompts.seconds("2:43"))
        assertEquals(3730, AskPrompts.seconds("1:02:10"))
        assertNull(AskPrompts.seconds("2:73"))
        assertNull(AskPrompts.seconds("abc"))
    }

    @Test
    fun `the page's report is read`() {
        val withReason = AskPrompts.parsePageVideo("{\"videoId\":\"v1\",\"lines\":[],\"how\":\"no caption request within 8 s, 8.1 s\",\"lengthSeconds\":1228}")!!
        assertNull(withReason.transcript)
        assertEquals("no caption request within 8 s, 8.1 s", withReason.captionNote)
        assertEquals(1228, withReason.lengthSeconds)
        val page = AskPrompts.parsePageVideo(
            JSONObject().put("videoId", "abc").put("lang", "en").put("title", "T").put("channel", "C")
                .put("lines", org.json.JSONArray().put(org.json.JSONArray().put(1000).put("Hi")).put(org.json.JSONArray().put(2000).put(" ")))
                .toString()
        )!!
        assertEquals("abc", page.videoId)
        assertEquals("T", page.title)
        assertEquals(listOf(1000L to "Hi"), page.transcript!!.lines)
        assertNull(AskPrompts.parsePageVideo("{\"videoId\":\"x\",\"lines\":[]}")!!.transcript)
    }

    @Test
    fun `answer text has bold, bullets and times that jump the video`() {
        val seeks = ArrayList<Int>()
        val text = answerText("Intro (0:04-2:42).\n\n- **Layers:** stack up (2:43-5:31)", Color.Blue) { seeks += it }
        assertTrue(text.text.contains("•  Layers: stack up (2:43-5:31)"))
        assertFalse(text.text.contains("**"))
        val links = text.getLinkAnnotations(0, text.length).map { it.item }
        assertEquals(2, links.size)
        (links[1] as LinkAnnotation.Clickable).linkInteractionListener!!.onClick(links[1])
        assertEquals(listOf(163), seeks)

        // Times as models also write them; sub-bullets; headings; a blank line is no empty line.
        val other = answerText("## Key points\n\nIt starts here (0:04, 1:43).\n- **Walkthrough:**\n  - one example at 2:43", Color.Blue) {}
        assertEquals(3, other.getLinkAnnotations(0, other.length).size)
        assertTrue(other.text.startsWith("Key points"))
        assertTrue(other.text.contains("◦  one example at 2:43"))
        assertFalse(other.text.contains("\n\n"))

        // *Italic* titles show in italics without their stars; a lone star or 2 * 3 stays as it is.
        val italic = answerText("He plays *Slay the Spire 2* (0:34). 2 * 3 = 6, and a * alone.", Color.Blue) {}
        assertEquals("He plays Slay the Spire 2 (0:34). 2 * 3 = 6, and a * alone.", italic.text)
        assertEquals(1, italic.getLinkAnnotations(0, italic.length).size)
        assertTrue(italic.spanStyles.any { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic &&
            italic.text.substring(it.start, it.end) == "Slay the Spire 2" })
    }

    @Test
    fun `the app's sparkle is the one the page draws under videos`() {
        val script = AdBlockShieldEngine.shieldScript(ApplicationProvider.getApplicationContext<Context>())
        assertTrue(script.contains("var ASK_ICON = '$ASK_SPARKLE_PATH';"))
        assertEquals(24f, AskSparkleIcon.viewportWidth, 0f)
        assertEquals(1, AskSparkleIcon.root.size)
    }

    @Test
    fun `models are picked from the key's list`() {
        val names = listOf(
            "gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.8-flash-preview-09-2026",
            "gemini-3.8-flash-image", "gemini-2.5-flash-lite", "gemini-flash-latest", "gemini-3-pro"
        )
        assertEquals("gemini-3.8-flash" to "gemini-3.5-flash-lite", GeminiClient.pickModels(names))
        // The free Gemini 4 models come first (the paid-only Neon is never picked).
        assertEquals("gemini-helium" to "gemini-3.5-flash-lite", GeminiClient.pickModels(names + listOf("gemini-4-neon", "gemini-4-hydrogen", "gemini-helium")))
        assertEquals("gemini-4-hydrogen" to "gemini-3.5-flash-lite", GeminiClient.pickModels(names + listOf("gemini-4-neon", "gemini-4-hydrogen")))
        // Asked in turn when the main one is busy: the other free one, then the newest Flash.
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.8-flash"),
            GeminiClient.pickFallbacks(names + listOf("gemini-4-neon", "gemini-4-hydrogen", "gemini-helium"), "gemini-helium", "gemini-3.5-flash-lite"))
        assertEquals(GeminiClient.DEFAULT_MODEL to GeminiClient.DEFAULT_LITE_MODEL, GeminiClient.pickModels(emptyList()))
    }

    @Test
    fun `errors become words for the user`() {
        assertEquals(GeminiClient.Kind.BAD_KEY, GeminiClient.errorFor(400, "{\"error\":{\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}").kind)
        assertEquals(false, GeminiClient.errorFor(400, "{\"error\":{\"status\":\"INVALID_ARGUMENT\",\"details\":[{\"reason\":\"API_KEY_INVALID\"}]}}").notYetActive)
        // A key of the new kind ("AQ."), wrong or not switched on yet (Google's answer, Dec 2026).
        val newKind = GeminiClient.errorFor(401, "{\"error\":{\"code\":401,\"message\":\"API key not valid. Please pass a valid API key.\",\"status\":\"UNAUTHENTICATED\",\"details\":[{\"reason\":\"ACCESS_TOKEN_TYPE_UNSUPPORTED\"}]}}")
        assertEquals(GeminiClient.Kind.BAD_KEY, newKind.kind)
        assertEquals(true, newKind.notYetActive)
        assertEquals(GeminiClient.Kind.LIMIT, GeminiClient.errorFor(429, "{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\"}}").kind)
        // Google's answer when the model is overloaded (December 2026).
        assertEquals(GeminiClient.Kind.BUSY, GeminiClient.errorFor(503, "{\"error\":{\"code\":503,\"message\":\"This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.\",\"status\":\"UNAVAILABLE\"}}").kind)
        assertEquals(GeminiClient.Kind.BUSY, GeminiClient.errorFor(500, "").kind)
        assertEquals(GeminiClient.Kind.MODEL_GONE, GeminiClient.errorFor(404, "").kind)
        assertEquals(GeminiClient.Kind.NOT_ALLOWED, GeminiClient.errorFor(403, "").kind)
        assertEquals(GeminiClient.Kind.OTHER, GeminiClient.errorFor(400, "{\"error\":{\"status\":\"INVALID_ARGUMENT\"}}").kind)
    }

    @Test
    fun `a streamed answer arrives piece by piece, the key in a header`() {
        var seenKey = ""
        var seenUrl = ""
        var seenBody = ""
        val client = GeminiClient(fake { request ->
            seenKey = request.header("x-goog-api-key").orEmpty()
            seenUrl = request.url.toString()
            seenBody = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            200 to "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hello \"}]}}]}\n\n" +
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"(thinking)\"},{\"text\":\"world\"}]}}]}\n\n"
        })
        val pieces = ArrayList<String>()
        val answer = client.stream("KEY123", "gemini-x-flash", "rules", listOf(GeminiClient.Turn(true, "Hi")), "https://www.youtube.com/watch?v=abc") { pieces += it }
        assertEquals("Hello world", answer)
        assertEquals(listOf("Hello ", "Hello world"), pieces)
        assertEquals("KEY123", seenKey)
        assertFalse(seenUrl.contains("KEY123"))
        assertTrue(seenUrl.endsWith("/models/gemini-x-flash:streamGenerateContent?alt=sse"))
        val body = JSONObject(seenBody)
        assertEquals("https://www.youtube.com/watch?v=abc",
            body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getJSONObject("fileData").getString("fileUri"))
        assertEquals("MEDIA_RESOLUTION_LOW", body.getJSONObject("generationConfig").getString("mediaResolution"))
        assertEquals("low", body.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
    }

    @Test
    fun `a long video is watched at fewer frames a second, or without if refused`() {
        assertNull(GeminiClient.videoFps(60))
        assertEquals(0.24, GeminiClient.videoFps(1228)!!, 1e-9)
        assertEquals(0.04, GeminiClient.videoFps(7200)!!, 1e-9)
        val bodies = ArrayList<JSONObject>()
        val client = GeminiClient(fake { request ->
            bodies += JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            if (bodies.size == 1) 400 to "{\"error\":{\"code\":400,\"message\":\"Invalid value for video_metadata.fps.\",\"status\":\"INVALID_ARGUMENT\"}}"
            else 200 to "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Seen\"}]}}]}\n\n"
        })
        assertEquals("Seen", client.stream("KEY", "gemini-4-hydrogen", "rules", listOf(GeminiClient.Turn(true, "Hi")), "https://www.youtube.com/watch?v=abc", 0.24) {})
        val first = bodies[0].getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0)
        assertEquals(0.24, first.getJSONObject("videoMetadata").getDouble("fps"), 1e-9)
        assertFalse(bodies[1].getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).has("videoMetadata"))
    }

    @Test
    fun `a model that refuses the thinking setting is asked again without it`() {
        val bodies = ArrayList<JSONObject>()
        val client = GeminiClient(fake { request ->
            bodies += JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            if (bodies.size == 1) 400 to "{\"error\":{\"code\":400,\"message\":\"Thinking level is not supported for this model.\",\"status\":\"INVALID_ARGUMENT\"}}"
            else 200 to "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Fine\"}]}}]}\n\n"
        })
        assertEquals("Fine", client.stream("KEY", "gemini-flash-latest", "rules", listOf(GeminiClient.Turn(true, "Hi"))) {})
        assertEquals(2, bodies.size)
        assertTrue(bodies[0].getJSONObject("generationConfig").has("thinkingConfig"))
        assertFalse(bodies[1].getJSONObject("generationConfig").has("thinkingConfig"))
        // Gemini 2.x took a token budget instead: nothing is sent.
        assertFalse(GeminiClient.thinkingLevelFor("gemini-2.5-flash"))
        assertTrue(GeminiClient.thinkingLevelFor("gemini-3.8-flash-lite"))
    }

    @Test
    fun `a used-up free limit is reported as such`() {
        val client = GeminiClient(fake { 429 to "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}" })
        try {
            client.stream("KEY", "m", "rules", listOf(GeminiClient.Turn(true, "Hi"))) {}
            fail("expected an error")
        } catch (e: GeminiClient.GeminiException) {
            assertEquals(GeminiClient.Kind.LIMIT, e.kind)
            assertEquals(GeminiClient.LIMIT_TEXT, e.message)
        }
    }

    @Test
    fun `the key's models come from its list`() {
        val client = GeminiClient(fake {
            200 to "{\"models\":[{\"name\":\"models/gemini-3.8-flash\",\"supportedGenerationMethods\":[\"generateContent\"]}," +
                "{\"name\":\"models/text-embedding\",\"supportedGenerationMethods\":[\"embedContent\"]}]}"
        })
        assertEquals(listOf("gemini-3.8-flash"), client.listModels("KEY"))
    }

    /** An OkHttp client whose every request is answered by [answer] (HTTP code to body). */
    private fun fake(answer: (okhttp3.Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val (code, body) = answer(chain.request())
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("x")
                .body(body.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }).build()
}
