package com.example.imports

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
        val notFound = ChannelLookup.resolveInto(c, ChannelResolver { address ->
            synchronized(asked) { asked += address }
            when (address) {
                "https://www.youtube.com/@NASA" -> nasa
                "https://www.youtube.com/user/marquesbrownlee" -> mkbhd
                "https://www.youtube.com/@broken" -> error("no answer")
                "https://www.youtube.com/@notachannel" -> "PLnotachannel"
                else -> null
            }
        })
        assertEquals(5, asked.size)
        assertEquals(3, notFound)
        assertEquals(mapOf(nasa to "NASA (file)", mkbhd to "MKBHD"), c.subscriptions)
        assertEquals(3, c.skipped[SkipReason.CHANNEL_WITHOUT_ID])
        assertTrue(c.channelAddresses.isEmpty())
        assertEquals(0, c.summary().channelsToLookUp)
    }

    @Test
    fun `a channel the file also has by id stays one subscription`() = runBlocking {
        val c = collector("https://www.youtube.com/@NASA" to "")
        c.add(ImportItem.Subscription(nasa, "NASA"))
        assertEquals(0, ChannelLookup.resolveInto(c, ChannelResolver { nasa }))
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
        val notFound = ChannelLookup.resolveInto(c, ChannelResolver { address ->
            calls.incrementAndGet()
            most.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
            delay(2)
            running.decrementAndGet()
            "UC" + address.substringAfter("@ch").padStart(22, '0')
        })
        assertEquals(300, calls.get())
        assertTrue("at most 4 at a time (${most.get()})", most.get() <= ChannelLookup.CONCURRENCY)
        assertEquals(5, notFound)
        assertEquals(300, c.subscriptions.size)
        assertEquals(5, c.skipped[SkipReason.CHANNEL_WITHOUT_ID])
    }

    @Test
    fun `a stopped import asks nothing more`() = runBlocking {
        val c = collector("https://www.youtube.com/@NASA" to "NASA")
        var calls = 0
        assertEquals(1, ChannelLookup.resolveInto(c, ChannelResolver { calls++; nasa }) { true })
        assertEquals(0, calls)
        assertTrue(c.subscriptions.isEmpty())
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
            "Imported 4 subscriptions (12 older videos left out for sync; 2 channels not found on YouTube)",
            ImportTexts.done(ImportResult(subscriptionsAdded = 4, historyLeftOut = 12, channelsNotFound = 2))
        )
        assertEquals(
            ImportResult(subscriptionsAdded = 4, channelsNotFound = 2),
            ImportWorker.resultOf(with(ImportWorker) { ImportResult(subscriptionsAdded = 4, channelsNotFound = 2).toData() })
        )
    }
}
