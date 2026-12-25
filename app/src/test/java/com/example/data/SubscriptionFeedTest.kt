package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Better Subscriptions, step 1 and 3: kinds from the channel feed and its Videos / Live playlists
 * ([ChannelClassifier]), the refresh's requests, and gone channels found only from definite answers
 * ([GoneRule]); the feed's limit counts what is shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SubscriptionFeedTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private var clock = 1_000_000_000_000L
    private lateinit var library: LibraryRepository
    private val chan = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val hour = 60 * 60_000L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        library = LibraryRepository(db.libraryDao()) { clock }
    }

    @After
    fun tearDown() = db.close()

    private fun item(id: String, at: Long, short: Boolean = false, channel: String = chan) =
        FeedItemEntity(id.padEnd(11, '0'), channel, "", "Title $id", at, 0, isShort = short)

    private fun feed(vararg items: FeedItemEntity, name: String = "Chan") =
        FeedResult.Ok(ChannelFeed(chan, name, items.map { it.copy(channelName = name) }))

    /** A fake of YouTube's feeds that counts what was asked. */
    private class FakeFeeds : FeedSource {
        var channel: FeedResult = FeedResult.Transient
        var uploads: FeedResult = FeedResult.Transient
        var live: FeedResult = FeedResult.NotFound
        val asked = ArrayList<String>()
        override suspend fun channel(channelId: String) = channel.also { asked += "channel" }
        override suspend fun uploads(channelId: String) = uploads.also { asked += "uploads" }
        override suspend fun live(channelId: String) = live.also { asked += "live" }
    }

    private class FakePages(var answer: GoneRule.Page = GoneRule.Page.Unknown) : ChannelPageSource {
        var asked = 0
        override suspend fun check(channelId: String): GoneRule.Page = answer.also { asked++ }
    }

    // ---- parsing ---------------------------------------------------------------------------

    @Test
    fun `a Videos playlist feed is read with the channel's name, not the playlist's`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
             <link rel="self" href="http://www.youtube.com/feeds/videos.xml?playlist_id=UULFBJycsmduvYEL83R_U4JriQ"/>
             <yt:playlistId>UULFBJycsmduvYEL83R_U4JriQ</yt:playlistId>
             <yt:channelId>UCBJycsmduvYEL83R_U4JriQ</yt:channelId>
             <title>Videos</title>
             <author><name>Marques Brownlee</name><uri>https://www.youtube.com/channel/UCBJycsmduvYEL83R_U4JriQ</uri></author>
             <entry>
              <yt:videoId>UuPoIBXOttw</yt:videoId>
              <title>OnePlus 16 Review But I Respect Your Time</title>
              <link rel="alternate" href="https://www.youtube.com/watch?v=UuPoIBXOttw"/>
              <author><name>Marques Brownlee</name></author>
              <published>2026-12-23T21:05:39+00:00</published>
              <media:group><media:community><media:statistics views="2644181"/></media:community></media:group>
             </entry>
            </feed>
        """.trimIndent()
        val feed = SubscriptionFeedClient.parse("UCBJycsmduvYEL83R_U4JriQ", xml)!!
        assertEquals("Marques Brownlee", feed.channelName)
        assertEquals("Marques Brownlee", feed.items.single().channelName)
        assertEquals(FeedKind.VIDEO, feed.items.single().kind)
        assertEquals(2644181L, feed.items.single().viewCount)
    }

    @Test
    fun `playlist feeds are the channel id without UC after the playlist's prefix`() {
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?playlist_id=UULFBJycsmduvYEL83R_U4JriQ",
            SubscriptionFeedClient.playlistUrl("UULF", "UCBJycsmduvYEL83R_U4JriQ")
        )
        assertEquals(null, SubscriptionFeedClient.playlistUrl("UULF", "not-a-channel"))
    }

    // ---- classification --------------------------------------------------------------------

    @Test
    fun `Shorts, videos and live streams are told apart from the three feeds`() {
        val short = item("short", 9, short = true)
        val video = item("video", 8)
        val stream = item("stream", 7)
        val fresh = item("fresh", 6)
        val older = item("older", 1)
        val rows = ChannelClassifier.classify(
            "Chan", listOf(short, video, stream, fresh),
            uploads = listOf(video, older), uploadIds = setOf(video.videoId, older.videoId),
            live = setOf(stream.videoId), stored = emptyList()
        ).associate { it.videoId to it.kind }
        assertEquals(FeedKind.SHORT, rows[short.videoId])
        assertEquals(FeedKind.VIDEO, rows[video.videoId])
        assertEquals(FeedKind.LIVE, rows[stream.videoId])
        // Neither in the Videos nor the Live playlist (a video the playlist has not listed yet).
        assertEquals(FeedKind.VIDEO, rows[fresh.videoId])
        // Older than the channel feed reaches: from the Videos playlist.
        assertEquals(FeedKind.VIDEO, rows[older.videoId])
        assertEquals(5, rows.size)
    }

    @Test
    fun `isShort always matches the Short kind, and the channel's name is everywhere`() {
        val rows = ChannelClassifier.classify(
            "Chan", listOf(item("short", 9, short = true), item("video", 8)),
            uploads = listOf(item("old", 1)), uploadIds = setOf(item("video", 8).videoId, item("old", 1).videoId),
            live = null, stored = emptyList()
        )
        assertTrue(rows.all { it.isShort == (it.kind == FeedKind.SHORT) })
        assertTrue(rows.all { it.channelName == "Chan" })
    }

    @Test
    fun `without an answer from the Live playlist an entry keeps the kind stored before`() {
        val stream = item("stream", 7)
        val rows = ChannelClassifier.classify(
            "Chan", listOf(stream, item("new", 8)), uploads = emptyList(), uploadIds = emptySet(), live = null,
            stored = listOf(stream.copy(kind = FeedKind.LIVE))
        ).associate { it.videoId to it.kind }
        assertEquals(FeedKind.LIVE, rows[stream.videoId])
        assertEquals(FeedKind.VIDEO, rows[item("new", 8).videoId])
    }

    @Test
    fun `without an answer from the Videos playlist the older videos stored before stay, its Shorts and streams do not`() {
        val olderVideo = item("oldvideo", 1)
        val oldShort = item("oldshort", 2, short = true).copy(kind = FeedKind.SHORT)
        val oldStream = item("oldstream", 3).copy(kind = FeedKind.LIVE)
        val rows = ChannelClassifier.classify(
            "Chan", listOf(item("video", 8)), uploads = null, uploadIds = emptySet(), live = null,
            stored = listOf(olderVideo, oldShort, oldStream)
        ).map { it.videoId }.toSet()
        assertEquals(setOf(item("video", 8).videoId, olderVideo.videoId), rows)
    }

    @Test
    fun `a Videos playlist that keeps failing keeps only as many older videos as it lists`() {
        // Each refresh the channel feed moves on by 5 entries and the Videos playlist answers 503.
        var stored = emptyList<FeedItemEntity>()
        for (refresh in 0 until 10) {
            val channel = (0 until 15).map { val upload = refresh * 5 + 15 - it; item("u%03d".format(upload), upload.toLong()) }
            stored = ChannelClassifier.classify("Chan", channel, uploads = null, uploadIds = emptySet(), live = null, stored = stored)
        }
        // The channel feed's 15 (uploads 46-60) and the 15 newest before them (31-45), not all 45 seen.
        assertEquals(15 + ChannelClassifier.KEEP_WITHOUT_ANSWER, stored.size)
        assertEquals(31L, stored.minOf { it.publishedAt })
    }

    @Test
    fun `after a 404 of the Videos playlist (no long videos) nothing older is kept, refresh after refresh`() {
        // A streamer's channel: no Videos playlist, and the Live playlist did not answer the time
        // a stream came in, so it was stored as a video.
        val stream = item("stream", 5)
        var stored = ChannelClassifier.classify("Chan", listOf(stream), uploads = emptyList(), uploadIds = emptySet(), live = null, stored = emptyList())
        assertEquals(listOf(FeedKind.VIDEO), stored.map { it.kind })
        repeat(3) { n ->
            // Off the channel feed's 15 entries now: it leaves the list, wrong kind and all.
            stored = ChannelClassifier.classify(
                "Chan", listOf(item("new$n", 10L + n)), uploads = emptyList(), uploadIds = emptySet(), live = null, stored = stored
            )
            assertEquals(listOf(item("new$n", 10L + n).videoId), stored.map { it.videoId })
        }
    }

    @Test
    fun `a refresh after a 404 of the Videos playlist does not keep a stream that left the channel feed`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds()
        val refresher = SubscriptionRefresher(library, feeds, FakePages()) { clock }
        val stream = item("stream", clock - 2 * hour)
        feeds.channel = feed(stream)
        feeds.uploads = FeedResult.NotFound
        feeds.live = FeedResult.Transient   // 503: the stream is stored as a video for now
        refresher.refreshAll()
        assertEquals(mapOf(stream.videoId to FeedKind.VIDEO), library.channelFeed(chan).associate { it.videoId to it.kind })
        clock += 2 * hour
        val next = item("next", clock - 1 * hour)
        feeds.channel = feed(next)
        feeds.live = FeedResult.Ok(ChannelFeed(chan, "Chan", listOf(next)))
        refresher.refreshAll()
        assertEquals(mapOf(next.videoId to FeedKind.LIVE), library.channelFeed(chan).associate { it.videoId to it.kind })
    }

    @Test
    fun `the Live playlist is asked only for entries that are neither, and not again for known streams`() {
        val video = item("video", 8)
        val stream = item("stream", 7)
        val channel = listOf(item("short", 9, short = true), video, stream)
        assertTrue(ChannelClassifier.needsLiveCheck(channel, setOf(video.videoId), emptyList()))
        assertFalse(ChannelClassifier.needsLiveCheck(channel, setOf(video.videoId, stream.videoId), emptyList()))
        assertFalse(ChannelClassifier.needsLiveCheck(channel, setOf(video.videoId), listOf(stream.copy(kind = FeedKind.LIVE))))
        // The Videos playlist did not answer: nothing to compare with.
        assertFalse(ChannelClassifier.needsLiveCheck(channel, null, emptyList()))
    }

    // ---- the refresh -----------------------------------------------------------------------

    @Test
    fun `a refresh stores the kinds and asks the Live playlist only when needed`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds()
        val refresher = SubscriptionRefresher(library, feeds, FakePages()) { clock }
        val short = item("short", clock - 1 * hour, short = true)
        val video = item("video", clock - 2 * hour)
        val stream = item("stream", clock - 3 * hour)
        val older = item("older", clock - 900 * hour)
        feeds.channel = feed(short, video, stream)
        feeds.uploads = feed(video, older)
        feeds.live = feed(stream)
        assertEquals(1, refresher.refreshAll().refreshed)
        assertEquals(listOf("channel", "uploads", "live"), feeds.asked)
        val kinds = library.channelFeed(chan).associate { it.videoId to it.kind }
        assertEquals(mapOf(short.videoId to 1, video.videoId to 0, stream.videoId to 2, older.videoId to 0), kinds)

        // Next time the stream is known: no Live request.
        feeds.asked.clear()
        refresher.refreshAll()
        assertEquals(listOf("channel", "uploads"), feeds.asked)
        assertEquals(FeedKind.LIVE, library.channelFeed(chan).first { it.videoId == stream.videoId }.kind)
    }

    @Test
    fun `the feed's limit counts videos when Shorts are hidden`() = runBlocking {
        library.subscribe(chan, "Chan")
        // 200 Shorts newer than 50 videos: with Shorts left out after a limit of 150, no video was left.
        val shorts = (1..200).map { FeedItemEntity("s%010d".format(it), chan, "Chan", "Short", clock - it, 0, isShort = true) }
        val videos = (1..50).map { FeedItemEntity("v%010d".format(it), chan, "Chan", "Video", clock - 1_000 - it, 0) }
        library.saveChannelFeed(chan, "Chan", shorts + videos)
        val hidden = library.feed(150, hideShorts = true).first()
        assertEquals(50, hidden.size)
        assertTrue(hidden.none { it.isShort })
        assertEquals(150, library.feed(150, hideShorts = false).first().size)
        assertEquals(250, library.feed().first().size)   // the default limit is 300
        assertEquals(300, LibraryRepository.FEED_LIMIT)
        // The Shorts are still known as Shorts (the player marks them so), whatever the list leaves out.
        assertEquals(shorts.map { it.videoId }.toSet(), library.feedShortIds().first())
    }

    @Test
    fun `a channel's rows and the newest uploads are read through indices`() = runBlocking {
        val plan = { sql: String ->
            val out = StringBuilder()
            db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { c ->
                while (c.moveToNext()) out.append(c.getString(c.columnCount - 1)).append('\n')
            }
            out.toString()
        }
        val byChannel = plan("SELECT * FROM feed_items WHERE channelId = 'UCaaaaaaaaaaaaaaaaaaaaaa'")
        assertTrue(byChannel, byChannel.contains("index_feed_items_channelId"))
        val delete = plan("DELETE FROM feed_items WHERE channelId = 'UCaaaaaaaaaaaaaaaaaaaaaa'")
        assertTrue(delete, delete.contains("index_feed_items_channelId"))
    }

    @Test
    fun `503s and timeouts are never misses, and a failure keeps the channel's videos`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds()
        val pages = FakePages(GoneRule.Page.Gone("This channel does not exist."))
        val refresher = SubscriptionRefresher(library, feeds, pages) { clock }
        feeds.channel = feed(item("video", clock))
        feeds.uploads = FeedResult.NotFound
        refresher.refreshAll()
        feeds.channel = FeedResult.Transient
        repeat(5) {
            clock += 7 * hour
            assertEquals(1, refresher.refreshAll().failed)
        }
        val sub = library.subscription(chan)!!
        assertEquals(0, sub.missStreak)
        assertTrue(sub.stale)
        assertFalse(sub.isGone)
        assertEquals(0, pages.asked)
        assertEquals(1, library.channelFeed(chan).size)
    }

    @Test
    fun `two 404s six hours apart are confirmed by the channel page before a channel counts as gone`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds().apply { channel = FeedResult.NotFound }
        val pages = FakePages(GoneRule.Page.Gone("This channel does not exist."))
        val refresher = SubscriptionRefresher(library, feeds, pages) { clock }
        refresher.refreshAll()
        clock += 1 * hour
        refresher.refreshAll()   // the same bad window: still one miss
        assertEquals(1, library.subscription(chan)!!.missStreak)
        assertEquals(0, pages.asked)
        clock += 6 * hour
        val result = refresher.refreshAll()
        assertEquals(1, pages.asked)
        assertEquals(listOf(chan), result.gone)
        assertEquals(0, result.failed)
        val sub = library.subscription(chan)!!
        assertTrue(sub.isGone)
        assertEquals("This channel does not exist.", sub.goneText)
        // Never unsubscribed automatically.
        assertEquals(1, library.allSubscriptions().size)

        // A gone channel's feed is not fetched again; its page is asked again after a week.
        feeds.asked.clear()
        clock += 24 * hour
        refresher.refreshAll()
        assertTrue(feeds.asked.isEmpty())
        assertEquals(1, pages.asked)
        clock += 7 * 24 * hour
        refresher.refreshAll()
        assertEquals(2, pages.asked)
        assertTrue(library.subscription(chan)!!.isGone)
    }

    @Test
    fun `a channel page that exists ends the misses, and a channel that comes back is refreshed`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds().apply { channel = FeedResult.NotFound }
        val pages = FakePages(GoneRule.Page.Exists)
        val refresher = SubscriptionRefresher(library, feeds, pages) { clock }
        refresher.refreshAll()
        clock += 7 * hour
        refresher.refreshAll()
        assertEquals(1, pages.asked)
        assertEquals(0, library.subscription(chan)!!.missStreak)
        assertFalse(library.subscription(chan)!!.isGone)

        // Gone, then back on YouTube at the weekly check: refreshed as before, mark cleared.
        library.setChannelHealth(chan, GoneRule.Health(gone = true, goneText = "This channel does not exist.", goneCheckedAt = clock))
        clock += 8 * 24 * hour
        feeds.channel = feed(item("video", clock))
        feeds.uploads = FeedResult.Transient
        assertEquals(1, refresher.refreshAll().refreshed)
        val sub = library.subscription(chan)!!
        assertFalse(sub.isGone)
        assertFalse(sub.stale)
        assertEquals(1, library.channelFeed(chan).size)
    }

    @Test
    fun `no answer from the channel page asks again six hours later, an answer at most daily`() = runBlocking {
        library.subscribe(chan, "Chan")
        val feeds = FakeFeeds().apply { channel = FeedResult.NotFound }
        val pages = FakePages(GoneRule.Page.Unknown)
        val refresher = SubscriptionRefresher(library, feeds, pages) { clock }
        refresher.refreshAll()
        clock += 6 * hour
        refresher.refreshAll()   // second miss: the page is asked, and does not answer
        assertEquals(1, pages.asked)
        clock += 1 * hour
        refresher.refreshAll()
        clock += 1 * hour
        refresher.refreshAll()
        assertEquals(1, pages.asked)   // not at every refresh (it used to be: ~150 KB each)
        clock += 4 * hour
        refresher.refreshAll()   // six hours after the try
        assertEquals(2, pages.asked)
        assertFalse(library.subscription(chan)!!.isGone)
        // A page saying the channel exists is remembered: no second look the same day.
        pages.answer = GoneRule.Page.Exists
        clock += 6 * hour
        refresher.refreshAll()
        assertEquals(3, pages.asked)
        clock += 7 * hour
        refresher.refreshAll()   // a miss again
        clock += 7 * hour
        refresher.refreshAll()   // second miss, but the page was asked less than a day ago
        assertEquals(3, pages.asked)
    }

    @Test
    fun `a gone channel whose page does not answer at its weekly look is asked again six hours later`() = runBlocking {
        library.subscribe(chan, "Chan")
        library.setChannelHealth(chan, GoneRule.Health(gone = true, goneText = "This channel does not exist.", goneCheckedAt = clock))
        val feeds = FakeFeeds()
        val pages = FakePages(GoneRule.Page.Unknown)
        val refresher = SubscriptionRefresher(library, feeds, pages) { clock }
        clock += GoneRule.RECHECK_MS
        refresher.refreshAll()
        clock += 1 * hour
        refresher.refreshAll()
        assertEquals(1, pages.asked)
        assertTrue(library.subscription(chan)!!.isGone)
        assertTrue(feeds.asked.isEmpty())
        clock += GoneRule.RETRY_MS
        refresher.refreshAll()
        assertEquals(2, pages.asked)
    }
}
