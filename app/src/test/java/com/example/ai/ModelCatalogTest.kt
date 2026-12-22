package com.example.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Choosing the Gemini models: Google's pricing page, the key's list and what the phone saw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelCatalogTest {

    /** A section as Google's pricing page writes one (December 2026; made-up text and prices). */
    private fun section(name: String, id: String, free: Boolean, price: String, escaped: Boolean = false): String {
        val note = if (free) "" else "> **Note:** $name is not available on the Free tier. "
        val table = "<table><thead><tr><th>Feature</th><th>Free Tier</th><th>Paid Tier, per 1M tokens in USD</th></tr></thead>" +
            "<tbody><tr><th>Input price</th><th>${if (free) "Free of charge" else "Not available"}</th><th>$0.10</th></tr>" +
            "<tr><td>Output price (including thinking tokens)</td><td>${if (free) "Free of charge" else "Not available"}</td>" +
            "<td>$$price</td></tr></tbody></table>"
        val body = if (escaped) table.replace("<", "&lt;").replace(">", "&gt;") else table
        return "## $name {#$id}\n*[`$id`](/docs/models/$id)*\nA model. $note Standard $body\n"
    }

    private val page = "<html><head><script>var x = '## Fake {#gemini-fake} Output price Free of charge \$99';</script></head><body><pre>" +
        section("Gemini Carbon", "gemini-4-carbon", free = false, price = "20.00", escaped = true) +
        section("Gemini Helium", "gemini-helium", free = true, price = "7.50", escaped = true) +
        section("Gemini Hydrogen", "gemini-4-hydrogen", free = true, price = "7.50", escaped = true) +
        section("Gemini Live", "gemini-4-live", free = true, price = "4.50", escaped = true) +
        section("Gemini 3.8 Flash", "gemini-3.8-flash", free = true, price = "3.75", escaped = true) +
        section("Gemini 3.5 Flash-Lite", "gemini-3.5-flash-lite", free = true, price = "2.50", escaped = true) +
        "## Gemini Embedding {#gemini-embedding-2}\nNo output price here.\n" +
        "</pre></body></html>"

    private val keyModels = listOf(
        "gemini-4-carbon", "gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite",
        "gemini-3.8-flash-tts", "gemini-flash-latest"
    )

    @Test
    fun `the pricing page gives each model's free status and price`() {
        val priced = ModelCatalog.parsePricing(page).associateBy { it.id }
        assertEquals(6, priced.size)
        assertFalse(priced.getValue("gemini-4-carbon").free)
        assertEquals(20.0, priced.getValue("gemini-4-carbon").outputPrice, 0.0)
        assertTrue(priced.getValue("gemini-helium").free)
        assertEquals(2.5, priced.getValue("gemini-3.5-flash-lite").outputPrice, 0.0)
        assertNull(priced["gemini-fake"])
        // The Markdown copy Google serves to apps (tables not escaped) reads the same.
        val markdown = section("Gemini Helium", "gemini-helium", free = true, price = "7.50") +
            section("Gemini Neon", "gemini-4-neon", free = false, price = "15.00")
        assertEquals(
            listOf(ModelCatalog.Priced("gemini-helium", true, 7.5), ModelCatalog.Priced("gemini-4-neon", false, 15.0)),
            ModelCatalog.parsePricing(markdown)
        )
    }

    @Test
    fun `only free general models the key offers are candidates`() {
        val candidates = ModelCatalog.candidates(keyModels, ModelCatalog.parsePricing(page)).map { it.id }
        // Carbon is paid-only, Live is not a chat model and the key does not offer it anyway.
        assertEquals(listOf("gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite"), candidates)
        assertTrue(ModelCatalog.isGeneralChat("gemini-5-xenon"))
        listOf("gemini-3.8-flash-tts", "gemini-4-live", "gemini-3.1-pro-preview", "gemini-nano-banana-3", "gemini-robotics-er-2",
            "gemini-transcribe-1", "gemini-embedding-2", "gemma-4-31b-it").forEach { assertFalse(it, ModelCatalog.isGeneralChat(it)) }
    }

    @Test
    fun `the strongest free model answers first, the lightest writes suggestions`() {
        val candidates = ModelCatalog.candidates(keyModels, ModelCatalog.parsePricing(page))
        val order = ModelCatalog.order(candidates, emptyMap(), now = 1_000L)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-helium", "gemini-3.8-flash", "gemini-3.5-flash-lite"), order)
        assertEquals("gemini-3.5-flash-lite", ModelCatalog.lightest(candidates, order.first()))
        // Equal prices: the newer version first.
        val flashes = listOf(ModelCatalog.Candidate("gemini-3.6-flash", 3.75), ModelCatalog.Candidate("gemini-3.8-flash", 3.75))
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.6-flash"), ModelCatalog.order(flashes, emptyMap(), now = 1_000L))
        // Equal prices: the one less often busy first.
        val now = 10_000_000L
        val stats = mapOf("gemini-4-hydrogen" to ModelCatalog.Stats().busyAnswer(now).answered(300, 4000, now))
        assertEquals("gemini-helium", ModelCatalog.order(candidates, stats, now).first())
    }

    @Test
    fun `a mostly busy or always refusing model moves down, and comes back later`() {
        val candidates = listOf(ModelCatalog.Candidate("strong", 7.5), ModelCatalog.Candidate("medium", 3.75), ModelCatalog.Candidate("light", 2.5))
        val now = 100_000_000L
        var busy = ModelCatalog.Stats()
        repeat(5) { busy = busy.busyAnswer(now) }
        assertEquals(listOf("medium", "light", "strong"), ModelCatalog.order(candidates, mapOf("strong" to busy), now))
        // Busy answers are forgotten after a while.
        assertEquals("strong", ModelCatalog.order(candidates, mapOf("strong" to busy), now + ModelCatalog.BUSY_MEMORY_MS + 1).first())
        var refusing = ModelCatalog.Stats()
        repeat(3) { refusing = refusing.refusal(now) }
        assertEquals("medium", ModelCatalog.order(candidates, mapOf("strong" to refusing), now).first())
    }

    @Test
    fun `a model far hungrier than the next one swaps with it`() {
        val candidates = listOf(ModelCatalog.Candidate("strong", 7.5), ModelCatalog.Candidate("medium", 3.75))
        val now = 5_000_000L
        fun answers(tokens: Int) = (1..4).fold(ModelCatalog.Stats()) { s, _ -> s.answered(tokens, 3000, now) }
        assertEquals(listOf("medium", "strong"), ModelCatalog.order(candidates, mapOf("strong" to answers(3000), "medium" to answers(600)), now))
        // Twice the tokens is still a fair price for the stronger model.
        assertEquals(listOf("strong", "medium"), ModelCatalog.order(candidates, mapOf("strong" to answers(1200), "medium" to answers(600)), now))
    }

    @Test
    fun `a model that is gone leaves the candidates and the suggestions`() {
        val keys = GeminiKeyStore(org.robolectric.RuntimeEnvironment.getApplication())
        keys.setKey("made-up")
        val candidates = listOf(
            ModelCatalog.Candidate("gemini-4-hydrogen", 7.5), ModelCatalog.Candidate("gemini-3.1-flash-lite", 1.5),
            ModelCatalog.Candidate("gemini-2.5-flash-lite", 0.4)
        )
        keys.setModels("gemini-4-hydrogen", "gemini-2.5-flash-lite", 1L, listOf("gemini-3.1-flash-lite", "gemini-2.5-flash-lite"), candidates)
        keys.markGone("gemini-2.5-flash-lite", 2L)
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.1-flash-lite"), keys.candidates.map { it.id })
        assertEquals("gemini-3.1-flash-lite", keys.liteModel)
        assertEquals(mapOf("gemini-2.5-flash-lite" to 2L), keys.gone)
        // Another key starts afresh.
        keys.setKey("another")
        assertTrue(keys.gone.isEmpty() && keys.candidates.isEmpty())
    }

    @Test
    fun `results fade and survive storage`() {
        var s = ModelCatalog.Stats()
        repeat(30) { s = s.busyAnswer(1L) }
        repeat(30) { s = s.answered(500, 2000, 2L) }
        assertTrue(s.busyRate < 0.01)
        assertEquals(500.0, s.tokensPerAnswer!!, 0.001)
        val stored = ModelCatalog.statsFromJson(ModelCatalog.statsToJson(mapOf("m" to s)))
        assertEquals(s.answers, stored.getValue("m").answers, 1e-9)
        assertEquals(2L, stored.getValue("m").at)
        val candidates = listOf(ModelCatalog.Candidate("a", 1.5))
        assertEquals(candidates, ModelCatalog.candidatesFromJson(ModelCatalog.candidatesToJson(candidates)))
        assertTrue(ModelCatalog.statsFromJson("not json").isEmpty())
    }
}
