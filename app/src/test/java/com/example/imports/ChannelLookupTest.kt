package com.example.imports

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * NewPipe's subscriptions saved as /user/ or /@ addresses: recognised by the readers, looked up
 * on YouTube when the import runs (a fake resolver here), at most 300 per import, 4 at a time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChannelLookupTest {
    private val nasa = "UCLA_DiR1FfKNvjuUpBHmylQ"
    private val mkbhd = "UCBJycsmduvYEL83R_U4JriQ"

    @Test
    fun `channel addresses saved by name are recognised`() {
        assertEquals("https://www.youtube.com/user/somebody", YouTubeRefs.channelAddress("https://www.youtube.com/user/somebody"))
        assertEquals("https://www.youtube.com/@NASA", YouTubeRefs.channelAddress("https://m.youtube.com/@NASA/videos"))
        assertEquals("https://www.youtube.com/@NASA", YouTubeRefs.channelAddress("http://youtube.com/@NASA?app=desktop"))
        assertEquals("https://www.youtube.com/c/Kurzgesagt", YouTubeRefs.channelAddress("/c/Kurzgesagt"))
        assertNull(YouTubeRefs.channelAddress("https://www.youtube.com/channel/$nasa"))
        assertNull(YouTubeRefs.channelAddress("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YouTubeRefs.channelAddress("https://soundcloud.com/@someone"))
        assertNull(YouTubeRefs.channelAddress(""))
    }

    @Test
    fun `NewPipe's reader keeps ids, looks up names and counts the rest`() {
        assertEquals(nasa, (NewPipeDbImport.subscription("https://www.youtube.com/channel/$nasa", "NASA") as ImportItem.Subscription).channelId)
        val byName = NewPipeDbImport.subscription("https://www.youtube.com/@NASA", "NASA") as ImportItem.ChannelByAddress
        assertEquals("https://www.youtube.com/@NASA" to "NASA", byName.address to byName.name)
        assertEquals(SkipReason.CHANNEL_WITHOUT_ID, (NewPipeDbImport.subscription("https://www.youtube.com/feed/x", "X") as ImportItem.Skip).reason)
    }

    private fun collector(vararg addresses: Pair<String, String>) = ImportCollector().apply {
        for ((address, name) in addresses) add(ImportItem.ChannelByAddress(address, name))
    }

    @Test
    fun `those that resolve become subscriptions with the file's name, the rest are counted`() = runBlocking {
        val c = collector(
            "https://www.youtube.com/@NASA" to "NASA (file)",
            "https://www.youtube.com/@nasa" to "",   // the same handle in other letters: asked once
            "https://www.youtube.com/user/marquesbrownlee" to "MKBHD",
            "https://www.youtube.com/@missing" to "Missing",
            "https://www.youtube.com/@broken" to "Broken",
            "https://www.youtube.com/@notachannel" to "Odd"
        )
        val asked = ArrayList<String>()
        val left = ChannelLookup.resolveInto(c, ChannelResolver { address ->
            synchronized(asked) { asked += address }
            when (address) {
                "https://www.youtube.com/@NASA" -> nasa
                "https://www.youtube.com/user/marquesbrownlee" -> mkbhd
                "https://www.youtube.com/@broken" -> error("no answer")
                "https://www.youtube.com/@notachannel" -> "PLnotachannel"
                else -> null
            }
        }, retryAfterMs = 0)
        // The one without an answer was asked once more.
        assertEquals(6, asked.size)
        assertEquals(2, asked.count { it == "https://www.youtube.com/@broken" })
        assertEquals(ChannelLookup.LeftOut(notFound = 2, notLookedUp = 1), left)
        assertEquals(mapOf(nasa to "NASA (file)", mkbhd to "MKBHD"), c.subscriptions)
        assertEquals(3, c.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        assertTrue(c.channelAddresses.isEmpty())
        assertEquals(0, c.summary().channelsToLookUp)
    }

    @Test
    fun `a channel the file also has by id stays one subscription`() = runBlocking {
        val c = collector("https://www.youtube.com/@NASA" to "")
        c.add(ImportItem.Subscription(nasa, "NASA"))
        assertEquals(ChannelLookup.LeftOut(), ChannelLookup.resolveInto(c, ChannelResolver { nasa }))
        assertEquals(mapOf(nasa to "NASA"), c.subscriptions)
    }

    @Test
    fun `at most 300 are looked up per import, 4 at a time`() = runBlocking {
        val c = collector(*Array(305) { "https://www.youtube.com/@ch$it" to "Ch $it" })
        val summary = c.summary()
        assertEquals(300, summary.channelsToLookUp)
        assertEquals(5, summary.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        assertFalse(summary.isEmpty)
        val running = AtomicInteger()
        val most = AtomicInteger()
        val calls = AtomicInteger()
        val left = ChannelLookup.resolveInto(c, ChannelResolver { address ->
            calls.incrementAndGet()
            most.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
            delay(2)
            running.decrementAndGet()
            "UC" + address.substringAfter("@ch").padStart(22, '0')
        })
        assertEquals(300, calls.get())
        assertTrue("at most 4 at a time (${most.get()})", most.get() <= ChannelLookup.CONCURRENCY)
        assertEquals(ChannelLookup.LeftOut(overLimit = 5), left)
        assertEquals(300, c.subscriptions.size)
        assertEquals(5, c.skipped[SkipReason.CHANNEL_WITHOUT_ID])
    }

    @Test
    fun `a stopped import asks nothing more`() = runBlocking {
        val c = collector("https://www.youtube.com/@NASA" to "NASA")
        var calls = 0
        assertEquals(ChannelLookup.LeftOut(notLookedUp = 1), ChannelLookup.resolveInto(c, ChannelResolver { calls++; nasa }) { true })
        assertEquals(0, calls)
        assertTrue(c.subscriptions.isEmpty())
    }

    @Test
    fun `no answer is not called not found, and is asked once more`() = runBlocking {
        // No connection: every lookup throws.
        val few = collector("https://www.youtube.com/@NASA" to "NASA", "https://www.youtube.com/user/x" to "X")
        var calls = 0
        val offline = ChannelResolver { calls++; throw java.net.UnknownHostException("no connection") }
        assertEquals(ChannelLookup.LeftOut(notLookedUp = 2), ChannelLookup.resolveInto(few, offline, retryAfterMs = 0))
        assertEquals(4, calls)
        assertEquals(2, few.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        // Many, and none answered at all: not asked a second time (it would only wait again).
        val many = collector(*Array(10) { "https://www.youtube.com/@ch$it" to "Ch $it" })
        calls = 0
        assertEquals(ChannelLookup.LeftOut(notLookedUp = 10), ChannelLookup.resolveInto(many, offline, retryAfterMs = 0))
        assertEquals(10, calls)
        // A dropped answer among others: the second try finds it.
        val some = collector(*Array(6) { "https://www.youtube.com/@ch$it" to "Ch $it" })
        val tried = HashSet<String>()
        val flaky = ChannelResolver { address ->
            if (synchronized(tried) { tried.add(address) } && address.endsWith("@ch3")) throw java.io.IOException("HTTP 503")
            "UC" + address.substringAfter("@ch").padStart(22, '0')
        }
        assertEquals(ChannelLookup.LeftOut(), ChannelLookup.resolveInto(some, flaky, retryAfterMs = 0))
        assertEquals(6, some.subscriptions.size)
    }

    @Test
    fun `YouTube's lookup - 404 is not found, other answers and none throw`() = runBlocking {
        fun answering(code: Int?, body: String = ""): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            if (code == null) throw java.net.UnknownHostException("no connection")
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody(null)).build()
        }.build()
        val ok = """{"endpoint":{"browseEndpoint":{"browseId":"$nasa"}}}"""
        assertEquals(nasa, InnerTubeChannelResolver(answering(200, ok)) { "2.20251222" }.resolve("https://www.youtube.com/@NASA"))
        assertNull(InnerTubeChannelResolver(answering(404)) { "2.20251222" }.resolve("https://www.youtube.com/user/nobody"))
        for (code in listOf(429, 503, null)) {
            val thrown = try {
                InnerTubeChannelResolver(answering(code)) { "2.20251222" }.resolve("https://www.youtube.com/@NASA")
                false
            } catch (_: java.io.IOException) {
                true
            }
            assertTrue("HTTP $code", thrown)
        }
    }

    @Test
    fun `YouTube's answer gives the channel id`() {
        val ok = """{"responseContext":{},"endpoint":{"commandMetadata":{"webCommandMetadata":{"webPageType":"WEB_PAGE_TYPE_CHANNEL"}},""" +
            """"browseEndpoint":{"browseId":"$nasa","params":"EgC4AQCSAwDyBgQKAjIA"}}}"""
        assertEquals(nasa, InnerTubeChannelResolver.parse(ok))
        assertNull(InnerTubeChannelResolver.parse("""{"error":{"code":404,"status":"NOT_FOUND"}}"""))
        assertNull(InnerTubeChannelResolver.parse("""{"endpoint":{"watchEndpoint":{"videoId":"dQw4w9WgXcQ"}}}"""))
        assertNull(InnerTubeChannelResolver.parse("not json"))
    }

    @Test
    fun `the summary and the banner say what happens to channels saved by name`() {
        val summary = ImportSummary(sources = listOf(ImportSource.NEWPIPE), subscriptions = 2, channelsToLookUp = 3)
        val body = ImportTexts.body(summary, 0)
        assertTrue(body, body.startsWith("Found: 5 subscriptions."))
        assertTrue(body, body.contains("3 subscriptions are saved by the channel's name: StreamShield looks them up on YouTube while importing"))
        assertTrue(ImportTexts.body(summary.copy(channelsToLookUp = 1), 0).contains("1 subscription is saved by the channel's name"))
        assertEquals(
            "Imported 4 subscriptions (1 channel not found on YouTube)",
            ImportTexts.done(ImportResult(subscriptionsAdded = 4, channelsNotFound = 1))
        )
        assertEquals(
            "Imported 4 subscriptions (12 videos from the last 90 days left out for sync; 2 channels not found on YouTube)",
            ImportTexts.done(ImportResult(subscriptionsAdded = 4, historyLeftOut = 12, channelsNotFound = 2))
        )
        assertEquals(
            "Imported 1 subscription (2 channels not found on YouTube; 40 channels could not be looked up: " +
                "import the file again on a connection; 5 channels past the 300 looked up per import)",
            ImportTexts.done(ImportResult(subscriptionsAdded = 1, channelsNotFound = 2, channelsNotLookedUp = 40, channelsOverLimit = 5))
        )
        assertEquals(
            "Imported 4 subscriptions (1 channel could not be looked up: import the file again on a connection)",
            ImportTexts.done(ImportResult(subscriptionsAdded = 4, channelsNotLookedUp = 1))
        )
        // Nothing else in the file, and its channels left out: not "everything was already here".
        assertEquals(
            "Import finished: nothing new added (2 channels could not be looked up: import the file again on a connection)",
            ImportTexts.done(ImportResult(channelsNotLookedUp = 2))
        )
        assertEquals("Import finished: everything was already here", ImportTexts.done(ImportResult()))
        val all = ImportResult(subscriptionsAdded = 4, channelsNotFound = 2, channelsNotLookedUp = 3, channelsOverLimit = 1)
        assertEquals(all, ImportWorker.resultOf(with(ImportWorker) { all.toData() }))
    }
}
