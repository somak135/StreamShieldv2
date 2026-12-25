package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Subscriptions fallback while YouTube's feeds are down (FeedFallbackRule): reading the
 * playlist pages (from real answers of 25 Dec 2026, trimmed), the times their words give, which
 * channels are read and how often, what is stored, and what the tab says.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeedFallbackTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StreamShieldDatabase
    private lateinit var library: LibraryRepository
    private var clock = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val nasa = "UCLA_DiR1FfKNvjuUpBHmylQ"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, StreamShieldDatabase::class.java).allowMainThreadQueries().build()
        library = LibraryRepository(db.libraryDao()) { clock }
    }

    @After
    fun tearDown() = db.close()

    private fun resource(name: String) = javaClass.classLoader!!.getResource("feeds/$name")!!.readText()

    // ---- reading the pages ---------------------------------------------------------------------

    @Test
    fun `all uploads page gives ids, titles, views, times and live words`() {
        val page = UploadsPageParser.parse(nasa, resource("mweb_uploads_nasa.json"))
        assertEquals("NASA", page.channelName)
        val e = page.entries!!.associateBy { it.videoId }
        assertEquals(listOf("0ZozwjqRTt4", "dQ9NDe3BaEk", "PhI1EBqEcmc", "-7rurBIgjgw", "Lbnb_HZP9io"), page.entries!!.map { it.videoId })
        val spacewalk = e.getValue("0ZozwjqRTt4")
        assertEquals("U.S. Spacewalk 102", spacewalk.title)
        assertEquals(278_000L, spacewalk.views)
        assertEquals("Streamed 14 hours ago", spacewalk.age)
        assertTrue(spacewalk.streamed)
        assertFalse(spacewalk.liveNow)
        assertEquals("1 day ago", e.getValue("dQ9NDe3BaEk").age)
        assertTrue("scheduled", e.getValue("PhI1EBqEcmc").upcoming)
        val live = e.getValue("-7rurBIgjgw")
        assertTrue(live.liveNow)
        assertEquals("", live.age)
        assertEquals(1_900_000L, e.getValue("Lbnb_HZP9io").views)
    }

    @Test
    fun `the Shorts page names its Shorts, a missing playlist is empty, junk is no answer`() {
        val shorts = UploadsPageParser.parse(nasa, resource("mweb_shorts_nasa.json"))
        assertEquals(listOf("dQ9NDe3BaEk", "k5Z7sFwFF7Q"), shorts.entries!!.map { it.videoId })
        assertEquals("Become a NASA Astronaut!", shorts.entries!![1].title)
        assertEquals(112_000L, shorts.entries!![1].views)
        assertEquals(emptyList<PageEntry>(), UploadsPageParser.parse(nasa, resource("mweb_no_playlist.json")).entries)
        assertNull(UploadsPageParser.parse(nasa, "{}").entries)
        assertNull(UploadsPageParser.parse(nasa, "<html>").entries)
        // Another channel's playlist header: its name is not taken.
        assertEquals("", UploadsPageParser.parse("UCaaaaaaaaaaaaaaaaaaaaaa", resource("mweb_uploads_nasa.json")).channelName)
    }

    @Test
    fun `view counts and time words`() {
        assertEquals(2_800_000L, UploadsPageParser.viewCount("2.8M views"))
        assertEquals(1_234L, UploadsPageParser.viewCount("1,234 views"))
        assertEquals(1L, UploadsPageParser.viewCount("1 view"))
        assertEquals(0L, UploadsPageParser.viewCount("No views"))
        assertNull(UploadsPageParser.viewCount("81 watching"))
        val now = clock
        // YouTube rounds down: "3 hours ago" is 3 to 4 hours, so 3.5 hours; seconds as they are.
        assertEquals(now - 3 * hour - 30 * minute, RelativeTime.estimate("3 hours ago", now))
        assertEquals(now - 36 * hour, RelativeTime.estimate("1 day ago", now))
        assertEquals(now - 14 * hour - 30 * minute, RelativeTime.estimate("Streamed 14 hours ago", now))
        assertEquals(now - 45_000L, RelativeTime.estimate("45 seconds ago", now))
        assertEquals(now - 45 * day, RelativeTime.estimate("1 month ago", now))
        assertNull(RelativeTime.estimate("81 watching", now))
        assertNull(RelativeTime.estimate("Scheduled for 12/28/26, 3:00 AM", now))
        assertEquals(now - 4 * hour, RelativeTime.earliest("3 hours ago", now))
        assertEquals(now - 2 * day, RelativeTime.earliest("1 day ago", now))
    }

    // ---- which channels ----------------------------------------------------------------------

    private fun sub(n: Int, refreshedAt: Long = 0L) =
        SubscriptionEntity("UC%022d".format(n), "Channel $n", 0L, refreshedAt, stale = true)

    @Test
    fun `starred first, then the most played, then the least recently read, with rotation places`() {
        val subs = (1..60).map { sub(it, refreshedAt = it * minute) }
        val starred = setOf(sub(50).channelId, sub(51).channelId)
        val played = mapOf(sub(40).channelId to 100L, sub(41).channelId to 900L)
        val picked = FeedFallbackRule.pick(subs, starred, played, emptyMap(), clock)
        assertEquals(FeedFallbackRule.MAX_CHANNELS, picked.size)
        assertEquals(listOf(50, 51, 41, 40, 1, 2).map { sub(it).channelId }, picked.take(6).map { it.channelId })
        // A channel whose page failed in the last half hour waits.
        val failed = mapOf(sub(1).channelId to clock - 10 * minute)
        assertFalse(FeedFallbackRule.pick(subs, starred, played, failed, clock).any { it.channelId == sub(1).channelId })
    }

    @Test
    fun `every channel comes round even when priority channels fill most places`() {
        var subs = (1..100).map { sub(it, refreshedAt = 1L) }
        val starred = subs.take(35).mapTo(HashSet()) { it.channelId }
        val seen = HashSet<String>()
        var t = clock
        repeat(4) {
            val picked = FeedFallbackRule.pick(subs, starred, emptyMap(), emptyMap(), t)
            assertTrue(picked.size <= FeedFallbackRule.MAX_CHANNELS)
            seen += picked.map { it.channelId }
            val ids = picked.mapTo(HashSet()) { it.channelId }
            subs = subs.map { if (it.channelId in ids) it.copy(lastRefreshedAt = t) else it }
            t += FeedFallbackRule.AUTO_GAP_MS
        }
        // 30 starred places and at least 10 rotation places each time: 40 + 3 x 10 after four runs.
        assertTrue("covered ${seen.size} of 100 in 4 runs", seen.size >= 70)
        repeat(4) {
            val picked = FeedFallbackRule.pick(subs, starred, emptyMap(), emptyMap(), t)
            seen += picked.map { it.channelId }
            val ids = picked.mapTo(HashSet()) { it.channelId }
            subs = subs.map { if (it.channelId in ids) it.copy(lastRefreshedAt = t) else it }
            t += FeedFallbackRule.AUTO_GAP_MS
        }
        assertEquals(100, seen.size)
    }

    // ---- what is stored ----------------------------------------------------------------------

    private fun row(id: String, at: Long, kind: Int = FeedKind.VIDEO) =
        FeedItemEntity(id.padEnd(11, '0'), nasa, "NASA", "Stored $id", at, 5, isShort = kind == FeedKind.SHORT, kind = kind)

    private fun entry(id: String, age: String, views: Long = 10, liveNow: Boolean = false, upcoming: Boolean = false, streamed: Boolean = false) =
        PageEntry(id.padEnd(11, '0'), "Title $id", views, age, liveNow, upcoming, streamed)

    @Test
    fun `stored times never move, new ones stay between their listed neighbours`() {
        val stored = listOf(row("old", clock - 5 * hour), row("older", clock - 30 * day))
        val rows = FeedFallbackRule.merge(
            nasa, "NASA", stored, clock,
            videos = listOf(
                entry("new", "2 hours ago"),
                // "1 day ago" would be 36 hours back, below the stored video it is listed above.
                entry("between", "1 day ago"),
                entry("old", "3 hours ago", views = 99),
                entry("upcoming", "", upcoming = true),
                entry("undated", "")
            )
        ).associateBy { it.videoId.trimEnd('0') }
        assertEquals(clock - 2 * hour - 30 * minute, rows.getValue("new").publishedAt)
        assertEquals(clock - 5 * hour, rows.getValue("old").publishedAt)
        assertEquals("the page's title and the larger view count", "Title old" to 99L, rows.getValue("old").title to rows.getValue("old").viewCount)
        val between = rows.getValue("between").publishedAt
        assertTrue(between < clock - 2 * hour - 30 * minute && between > clock - 5 * hour)
        assertTrue("an upcoming stream and an entry without a time are left out", "upcoming" !in rows && "undated" !in rows)
        assertTrue("stored rows stay", "older" in rows)
        assertTrue(rows.values.all { it.kind == FeedKind.VIDEO && it.channelName == "NASA" })
    }

    @Test
    fun `live rows, kinds with Shorts shown, and the cap`() {
        val stored = listOf(row("stream", clock - day, FeedKind.LIVE), row("short", clock - 2 * day, FeedKind.SHORT))
        val live = FeedFallbackRule.merge(
            nasa, "NASA", stored, clock, videos = emptyList(),
            live = listOf(entry("stream", "", liveNow = true), entry("newlive", "", liveNow = true), entry("past", "Streamed 3 hours ago"))
        ).associateBy { it.videoId.trimEnd('0') }
        assertEquals(clock - day, live.getValue("stream").publishedAt)
        assertTrue("a stream live now with no time is left out until it has one", "newlive" !in live)
        assertEquals(FeedKind.LIVE, live.getValue("past").kind)

        val all = listOf(entry("s1", "1 hour ago"), entry("v1", "2 hours ago"), entry("l1", "Streamed 3 hours ago", streamed = true), entry("short", "2 days ago"))
        val withShorts = FeedFallbackRule.merge(nasa, "NASA", stored, clock, all = all, shortIds = setOf("s1".padEnd(11, '0')))
            .associate { it.videoId.trimEnd('0') to it.kind }
        assertEquals(FeedKind.SHORT, withShorts["s1"])
        assertEquals(FeedKind.VIDEO, withShorts["v1"])
        assertEquals(FeedKind.LIVE, withShorts["l1"])
        assertEquals(FeedKind.SHORT, withShorts["short"])
        // The Shorts playlist did not answer: a new entry could be a Short, so it waits.
        val unknown = FeedFallbackRule.merge(nasa, "NASA", stored, clock, all = all, shortIds = null).associate { it.videoId.trimEnd('0') to it.kind }
        assertTrue("s1" !in unknown && "v1" !in unknown)
        assertEquals(FeedKind.LIVE, unknown["l1"])

        val many = (1..80).map { row("r%03d".format(it), clock - it * hour) }
        assertEquals(FeedFallbackRule.MAX_ROWS, FeedFallbackRule.merge(nasa, "NASA", many, clock, videos = emptyList()).size)
    }

    // ---- the refresh -------------------------------------------------------------------------

    /** YouTube's feeds: every channel feed answers [answer] (or [byChannel]'s). */
    private class Feeds(var answer: FeedResult = FeedResult.Transient, val byChannel: Map<String, FeedResult> = emptyMap()) : FeedSource {
        var asked = 0
        override suspend fun channel(channelId: String): FeedResult {
            asked++
            delay(1)
            return byChannel[channelId] ?: answer
        }
        override suspend fun uploads(channelId: String): FeedResult = FeedResult.NotFound
        override suspend fun live(channelId: String): FeedResult = FeedResult.NotFound
    }

    /** The playlist pages: each answers 11 KB with the same uploads, or nothing when [down]. */
    private class Pages(var down: Boolean = false) : UploadsPageSource {
        val asked = ArrayList<String>()
        var running = 0
        var most = 0
        private suspend fun answer(kind: String, channelId: String, entries: List<PageEntry>): PageAnswer {
            synchronized(asked) { asked += "$kind:$channelId" }
            running++
            most = maxOf(most, running)
            delay(5)
            running--
            return if (down) PageAnswer(null) else PageAnswer(entries, "Name of $channelId", 11_000)
        }

        override suspend fun videos(channelId: String) = answer("videos", channelId, listOf(PageEntry("v" + channelId.takeLast(10), "Video", 5, "2 hours ago")))
        override suspend fun live(channelId: String) = answer("live", channelId, listOf(PageEntry("l" + channelId.takeLast(10), "Stream", 5, "Streamed 3 hours ago", streamed = true)))
        override suspend fun all(channelId: String) = answer(
            "all", channelId,
            listOf(PageEntry("s" + channelId.takeLast(10), "Short", 5, "1 hour ago"), PageEntry("v" + channelId.takeLast(10), "Video", 5, "2 hours ago"))
        )
        override suspend fun shorts(channelId: String) = answer("shorts", channelId, listOf(PageEntry("s" + channelId.takeLast(10), "Short", 5)))
    }

    private class Nowhere : ChannelPageSource {
        override suspend fun check(channelId: String) = GoneRule.Page.Unknown
    }

    private suspend fun subscribe(n: Int) = "UC%022d".format(n).also { library.subscribe(it, "Channel $n") }

    @Test
    fun `feeds down - channels are read from their pages`() = runBlocking {
        val a = subscribe(1)
        val b = subscribe(2)
        val pages = Pages()
        val store = FeedFallbackStore.Memory()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages, store) { clock }
        val r = refresher.refreshAll(manual = false)
        assertEquals(2, r.fromPages)
        assertEquals(0, r.failed)
        assertEquals(22_000L, r.bytes)
        assertEquals("YouTube's feeds are down; 2 channels read from their pages", FeedRefreshText.message(r))
        assertEquals(setOf("videos:$a", "videos:$b"), pages.asked.toSet())
        val sub = library.subscription(a)!!
        assertFalse(sub.stale)
        assertEquals("Name of $a", sub.name)
        assertEquals(clock, sub.lastRefreshedAt)
        assertEquals(clock - 2 * hour - 30 * minute, library.channelFeed(a).single().publishedAt)
        assertEquals(FeedFallbackStatus(clock, false, 2, 2, 22_000L), store.read())
    }

    @Test
    fun `once feeds fail in a row and a second look fails too the rest are not asked`() = runBlocking {
        repeat(30) { subscribe(it + 1) }
        val feeds = Feeds()
        val r = SubscriptionRefresher(library, feeds, Nowhere(), Pages()) { clock }.refreshAll(manual = true)
        // The first 8 (and those already in flight), then one more as the second look.
        assertTrue("asked ${feeds.asked}", feeds.asked in FeedFallbackRule.DOWN_AFTER + 1..FeedFallbackRule.DOWN_AFTER + 4)
        assertEquals(30, r.feedsFailed)
        assertEquals(30 - feeds.asked, r.notAsked)
        assertTrue(r.feedsDown)
        assertEquals(30, r.fromPages)
        // A feed that answers now and then starts the count again: every feed is asked.
        val ok = (1..30).filter { it % 5 == 0 }.map { "UC%022d".format(it) }
        val up = Feeds(byChannel = ok.associateWith { FeedResult.Ok(ChannelFeed(it, "Some", emptyList())) })
        clock += 4 * hour
        SubscriptionRefresher(library, up, Nowhere(), Pages()) { clock }.refreshAll(manual = true)
        assertEquals(30, up.asked)
        // Without a page source every feed is asked, as before.
        val plain = Feeds()
        SubscriptionRefresher(library, plain, Nowhere()) { clock }.refreshAll(manual = true)
        assertEquals(30, plain.asked)
    }

    @Test
    fun `a burst of errors at the start - the second look finds the feeds back and asks them all`() = runBlocking {
        val ids = (1..30).map { subscribe(it) }
        // 503 for every request until the second look: the first request made after at least 8
        // errors with nothing in flight (the first ones' requests are all over by then).
        var calls = 0
        var errors = 0
        var inFlight = 0
        var back = false
        val bursty = object : FeedSource {
            override suspend fun channel(channelId: String): FeedResult {
                calls++
                if (errors >= FeedFallbackRule.DOWN_AFTER && inFlight == 0) back = true
                inFlight++
                delay(1)
                inFlight--
                if (back) return FeedResult.Ok(ChannelFeed(channelId, "Back", emptyList()))
                errors++
                return FeedResult.Transient
            }
            override suspend fun uploads(channelId: String): FeedResult = FeedResult.NotFound
            override suspend fun live(channelId: String): FeedResult = FeedResult.NotFound
        }
        val pages = Pages()
        val r = SubscriptionRefresher(library, bursty, Nowhere(), pages) { clock }.refreshAll(manual = true)
        assertTrue("errors $errors", back && errors in FeedFallbackRule.DOWN_AFTER until FeedFallbackRule.DOWN_AFTER + 4)
        assertEquals(0, r.notAsked)
        assertEquals(30, calls)
        assertEquals(30 - errors, r.refreshed)
        // Only the channels whose own feed failed were read from their pages.
        assertEquals(errors, r.fromPages)
        assertEquals(errors, pages.asked.size)
        assertFalse(r.feedsDown)
        assertEquals("Some feeds did not answer; $errors channels read from their pages", FeedRefreshText.message(r))
        assertTrue(ids.none { library.subscription(it)!!.stale })
    }

    @Test
    fun `feeds without any answer do not stop the others from being asked`() = runBlocking {
        repeat(20) { subscribe(it + 1) }
        val feeds = Feeds(FeedResult.Unreachable)
        val r = SubscriptionRefresher(library, feeds, Nowhere(), Pages()) { clock }.refreshAll(manual = true)
        assertEquals(20, feeds.asked)
        assertEquals(0, r.notAsked)
        assertFalse(r.feedsDown)
    }

    /** Pages on a phone without a connection: nothing answers at all. */
    private class NoConnection : UploadsPageSource {
        var asked = 0
        private fun none(): PageAnswer {
            asked++
            return PageAnswer(null, answered = false)
        }
        override suspend fun videos(channelId: String) = none()
        override suspend fun live(channelId: String) = none()
        override suspend fun all(channelId: String) = none()
        override suspend fun shorts(channelId: String) = none()
    }

    @Test
    fun `without a connection nothing counts as a try and YouTube is not blamed`() = runBlocking {
        val a = subscribe(1)
        val b = subscribe(2)
        clock += 2 * hour
        val before = FeedFallbackStatus(lastRunAt = clock - 4 * hour, channels = 2, read = 2, bytes = 22_000L)
        val store = FeedFallbackStore.Memory(before)
        val pages = NoConnection()
        // Android still reports a network (it has not noticed yet): the pages are tried, none answers.
        val r = SubscriptionRefresher(library, Feeds(FeedResult.Unreachable), Nowhere(), pages, store) { clock }.refreshAll(manual = false)
        assertEquals(2, pages.asked)
        assertTrue(r.offline)
        assertFalse(r.feedsDown)
        assertEquals("No connection: showing saved videos", FeedRefreshText.message(r))
        // The 3-hour limit and the channels' half-hour wait are untouched: the next refresh tries them first.
        assertEquals(before, store.read())
        assertTrue(library.subscription(a)!!.stale && library.subscription(b)!!.stale)

        // Android reports no network: the pages are not even tried.
        val idle = NoConnection()
        val off = SubscriptionRefresher(library, Feeds(FeedResult.Unreachable), Nowhere(), idle, store, online = { false }) { clock }
            .refreshAll(manual = true)
        assertEquals(0, idle.asked)
        assertTrue(off.offline)
        assertEquals("No connection: showing saved videos", FeedRefreshText.message(off))
        assertEquals(before, store.read())
        // Subscribing without a connection does not try the page either.
        assertFalse(SubscriptionRefresher(library, Feeds(FeedResult.Unreachable), Nowhere(), idle, store, online = { false }) { clock }.refreshOne(a, "One"))
        assertEquals(0, idle.asked)
    }

    @Test
    fun `a page reading leaves GoneRule's feed misses as they were`() = runBlocking {
        val a = subscribe(1)
        library.setChannelHealth(a, GoneRule.Health(missStreak = 1, firstMissAt = clock - day))
        clock += hour
        // A removed channel's Videos playlist answers "The playlist does not exist." (an empty list).
        val gone = object : UploadsPageSource {
            override suspend fun videos(channelId: String) = PageAnswer(emptyList(), "", 1_500)
            override suspend fun live(channelId: String) = PageAnswer(null)
            override suspend fun all(channelId: String) = PageAnswer(null)
            override suspend fun shorts(channelId: String) = PageAnswer(null)
        }
        val r = SubscriptionRefresher(library, Feeds(), Nowhere(), gone) { clock }.refreshAll(manual = true)
        assertEquals(1, r.fromPages)
        val sub = library.subscription(a)!!
        assertEquals(1, sub.missStreak)
        assertEquals(clock - hour - day, sub.firstMissAt)
        assertEquals(clock, sub.lastRefreshedAt)
        // A feed that answers still ends the run of misses.
        clock += hour
        SubscriptionRefresher(library, Feeds(FeedResult.Ok(ChannelFeed(a, "One", emptyList()))), Nowhere(), gone) { clock }.refreshAll(manual = true)
        assertEquals(0, library.subscription(a)!!.missStreak)
    }

    @Test
    fun `a 404 never goes to the pages`() = runBlocking {
        subscribe(1)
        val pages = Pages()
        val r = SubscriptionRefresher(library, Feeds(FeedResult.NotFound), Nowhere(), pages) { clock }.refreshAll(manual = true)
        assertTrue(pages.asked.isEmpty())
        assertEquals(1, r.failed)
        assertEquals("1 channel could not be refreshed (will retry)", FeedRefreshText.message(r))
    }

    @Test
    fun `the app's own refreshes read pages at most every 3 hours, a pull-down each time`() = runBlocking {
        val a = subscribe(1)
        val pages = Pages()
        val store = FeedFallbackStore.Memory()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages, store) { clock }
        refresher.refreshAll(manual = false)
        clock += hour
        val held = refresher.refreshAll(manual = false)
        assertTrue(held.held)
        assertEquals(1, pages.asked.size)
        assertTrue(library.subscription(a)!!.stale)
        assertEquals("YouTube's feeds are down; pull down to read channels from their pages", FeedRefreshText.message(held))
        val pulled = refresher.refreshAll(manual = true)
        assertEquals(1, pulled.fromPages)
        assertEquals(2, pages.asked.size)
        clock += 3 * hour
        refresher.refreshAll(manual = false)
        assertEquals(3, pages.asked.size)
    }

    @Test
    fun `at most 40 channels and 4 requests at a time, the rest next time`() = runBlocking {
        val ids = (1..50).map { subscribe(it) }
        val pages = Pages()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages, FeedFallbackStore.Memory()) { clock }
        val first = refresher.refreshAll(manual = true)
        assertEquals(40, first.fromPages)
        assertEquals(10, first.failed)
        assertEquals("YouTube's feeds are down; 40 channels read from their pages, 10 not refreshed yet", FeedRefreshText.message(first))
        assertTrue("in flight ${pages.most}", pages.most <= FeedFallbackRule.CONCURRENCY)
        // A pull-down soon after: the 40 just read are fresh (not read again, not counted failed).
        clock += 5 * minute
        val second = refresher.refreshAll(manual = true)
        assertEquals(10, second.fromPages)
        assertEquals(0, second.failed)
        assertEquals(50, pages.asked.toSet().size)
        assertTrue(ids.all { !library.subscription(it)!!.stale })
    }

    @Test
    fun `pages that do not answer keep the videos and wait half an hour`() = runBlocking {
        val a = subscribe(1)
        library.saveChannelFeed(a, "Channel 1", listOf(FeedItemEntity("keepme00000", a, "Channel 1", "Kept", clock - day, 1)))
        clock += 2 * hour
        val pages = Pages(down = true)
        val store = FeedFallbackStore.Memory()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages, store) { clock }
        val r = refresher.refreshAll(manual = true)
        assertEquals(1, r.pageFailures)
        assertEquals(1, r.failed)
        assertEquals("YouTube's feeds are down and the channels' pages did not answer; showing saved videos (will retry)", FeedRefreshText.message(r))
        assertEquals(listOf("keepme00000"), library.channelFeed(a).map { it.videoId })
        assertTrue(library.subscription(a)!!.stale)
        assertEquals(mapOf(a to clock), store.read().failedAt)
        clock += 10 * minute
        refresher.refreshAll(manual = true)
        assertEquals(1, pages.asked.size)
        clock += 25 * minute
        pages.down = false
        assertEquals(1, refresher.refreshAll(manual = true).fromPages)
        assertTrue(store.read().failedAt.isEmpty())
    }

    @Test
    fun `a page without any time words counts as no answer`() = runBlocking {
        val a = subscribe(1)
        val undated = object : UploadsPageSource {
            override suspend fun videos(channelId: String) = PageAnswer(listOf(PageEntry("v0000000001", "Video", 5, "712K views")), "N", 9_000)
            override suspend fun live(channelId: String) = PageAnswer(null)
            override suspend fun all(channelId: String) = PageAnswer(null)
            override suspend fun shorts(channelId: String) = PageAnswer(null)
        }
        assertFalse(FeedFallbackRule.understood(listOf(PageEntry("v0000000001", "Video", 5, "712K views"))))
        assertTrue(FeedFallbackRule.understood(emptyList()))
        assertTrue(FeedFallbackRule.understood(listOf(PageEntry("v0000000001", "Live", 5, "", liveNow = true))))
        val r = SubscriptionRefresher(library, Feeds(), Nowhere(), undated) { clock }.refreshAll(manual = true)
        assertEquals(0, r.fromPages)
        assertEquals(1, r.pageFailures)
        assertEquals(9_000L, r.bytes)
        assertTrue(library.subscription(a)!!.stale)
        assertTrue(library.channelFeed(a).isEmpty())
    }

    @Test
    fun `Shorts shown - all uploads and the Shorts playlist, streams only for streaming channels`() = runBlocking {
        val a = subscribe(1)
        val b = subscribe(2)
        library.saveChannelFeed(b, "Channel 2", listOf(FeedItemEntity("stream00000", b, "Channel 2", "Stream", clock - day, 1, kind = FeedKind.LIVE)))
        clock += hour
        val pages = Pages()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages) { clock }
        refresher.refreshAll(manual = true, hideShorts = true)
        assertEquals(setOf("videos:$a", "videos:$b", "live:$b"), pages.asked.toSet())
        clock += hour
        pages.asked.clear()
        refresher.refreshAll(manual = true, hideShorts = false)
        assertEquals(setOf("all:$a", "shorts:$a", "all:$b", "shorts:$b"), pages.asked.toSet())
        val kinds = library.channelFeed(a).associate { it.videoId.take(1) to it.kind }
        assertEquals(mapOf("s" to FeedKind.SHORT, "v" to FeedKind.VIDEO), kinds)
        assertTrue(library.channelFeed(a).first { it.kind == FeedKind.SHORT }.isShort)
    }

    @Test
    fun `some feeds failing is not called YouTube's feeds being down`() {
        val r = SubscriptionRefresher.Result(refreshed = 8, failed = 0, asked = 10, feedsFailed = 2, fromPages = 2)
        assertEquals("Some feeds did not answer; 2 channels read from their pages", FeedRefreshText.message(r))
        assertEquals(
            "YouTube's feeds are down; 1 channel read from its page",
            FeedRefreshText.message(r.copy(refreshed = 0, asked = 1, feedsFailed = 1, fromPages = 1, feedsDown = true))
        )
        assertNull(FeedRefreshText.message(SubscriptionRefresher.Result(refreshed = 3, failed = 0, asked = 3)))
        assertEquals("2 channels could not be refreshed (will retry)", FeedRefreshText.message(SubscriptionRefresher.Result(8, 2, asked = 10, feedsFailed = 2)))
        // Down, and no page was tried (none due): nothing about the pages.
        assertEquals(
            "YouTube's feeds are down; showing saved videos (will retry)",
            FeedRefreshText.message(SubscriptionRefresher.Result(0, 3, asked = 3, feedsFailed = 3, feedsDown = true))
        )
    }

    @Test
    fun `the clients tell an error answer from no answer at all`() = runBlocking {
        fun answering(code: Int?): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            if (code == null) throw java.net.UnknownHostException("no connection")
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body("".toResponseBody(null)).build()
        }.build()
        assertEquals(FeedResult.Transient, SubscriptionFeedClient(answering(503), tries = 1).channel(nasa))
        assertEquals(FeedResult.NotFound, SubscriptionFeedClient(answering(404), tries = 1).channel(nasa))
        assertEquals(FeedResult.Unreachable, SubscriptionFeedClient(answering(null), tries = 1).channel(nasa))
        assertTrue(FeedResult.Unreachable.failedForNow && FeedResult.Transient.failedForNow && !FeedResult.NotFound.failedForNow)
        val none = UploadsPageClient(answering(null)) { "2.20251222" }.videos(nasa)
        assertFalse(none.answered)
        assertNull(none.entries)
        val busy = UploadsPageClient(answering(503)) { "2.20251222" }.videos(nasa)
        assertTrue(busy.answered)
        assertNull(busy.entries)
        // Test builds' switch: every feed "down" without asking YouTube.
        try {
            FeedTestSwitch.feedsDown = true
            assertEquals(FeedResult.Transient, SubscriptionFeedClient(answering(null), tries = 1).channel(nasa))
        } finally {
            FeedTestSwitch.feedsDown = false
        }
    }

    @Test
    fun `subscribing while feeds are down reads the channel's page`() = runBlocking {
        val pages = Pages()
        val refresher = SubscriptionRefresher(library, Feeds(), Nowhere(), pages) { clock }
        val id = subscribe(7)
        assertTrue(refresher.refreshOne(id, "Seven"))
        assertEquals(listOf("videos:$id"), pages.asked)
        assertEquals(1, library.channelFeed(id).size)
    }

    @Test
    fun `without a page source a failing feed only keeps its videos, as before`() = runBlocking {
        val a = subscribe(1)
        val r = SubscriptionRefresher(library, Feeds(), Nowhere()) { clock }.refreshAll(manual = true)
        assertEquals(1, r.failed)
        assertEquals(0, r.fromPages)
        assertTrue(library.subscription(a)!!.stale)
    }

    @Test
    fun `play time per channel over 90 days comes from the play log`() = runBlocking {
        val a = subscribe(1)
        library.rememberVideo("vid00000001", "One", a, "Channel 1", 600, 0L, false)
        library.rememberVideo("vid00000002", "Two", "UCbbbbbbbbbbbbbbbbbbbbbb", "Other", 600, 0L, false)
        val plays = db.offlineDao()
        plays.insertPlay(PlayEventEntity(videoId = "vid00000001", startedAt = clock - day, listenedSec = 300, durationSec = 600, completed = false, isMusic = false))
        plays.insertPlay(PlayEventEntity(videoId = "vid00000001", startedAt = clock - 2 * day, listenedSec = 100, durationSec = 600, completed = false, isMusic = false))
        plays.insertPlay(PlayEventEntity(videoId = "vid00000002", startedAt = clock - 100 * day, listenedSec = 500, durationSec = 600, completed = false, isMusic = false))
        assertEquals(mapOf(a to 400L), library.channelPlaySecondsSince(clock - 90 * day))
    }

    @Test
    fun `Diagnostics line for the last use`() {
        val ui = com.example.ui.UploadAlertsUi(
            channels = 3,
            fallback = FeedFallbackStatus(lastRunAt = clock - 2 * hour, lastManual = true, channels = 40, read = 38, bytes = 452 * 1024L)
        )
        assertEquals("2 hours ago (pull-down): 38 of 40 channels, 452 KB", ui.fallbackLine(clock))
        assertEquals("Read from channel pages" to "2 hours ago (pull-down): 38 of 40 channels, 452 KB", ui.diagnostics(false, clock)[1])
        assertNull(com.example.ui.UploadAlertsUi().fallbackLine(clock))
    }
}
