package com.example.browser

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * YouTube's temporary lists (TemporaryList): the 303's Location names list=TLGG..., an id YouTube
 * does not know makes it name none (the batch is halved to find it), and a consent page or no
 * answer gives no list. Answers come from a fake interceptor that plays YouTube's part.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TemporaryListTest {

    private val list = "TLGGzGbEh0dHiuMyNjEyMjAyNg"

    /** YouTube's watch_videos: a list for known ids, a watch page of the first id when one is unknown. */
    private class FakeYouTube(
        val unknown: Set<String> = emptySet(),
        val answer: ((List<String>) -> Pair<Int, String?>)? = null,
        val fail: Boolean = false
    ) : Interceptor {
        // Requests come from several threads at once (the halves are asked together).
        val asked: MutableList<List<String>> = java.util.Collections.synchronizedList(ArrayList())
        val titles: MutableList<String?> = java.util.Collections.synchronizedList(ArrayList())

        override fun intercept(chain: Interceptor.Chain): Response {
            val url = chain.request().url
            val ids = url.queryParameter("video_ids").orEmpty().split(',').filter { it.isNotEmpty() }
            synchronized(this) {
                asked.add(ids)
                titles.add(url.queryParameter("title"))
            }
            if (fail) throw IOException("offline")
            val (code, location) = answer?.invoke(ids)
                ?: if (ids.any { it in unknown }) 303 to "https://www.youtube.com/watch?v=${ids.first()}"
                else 303 to "https://www.youtube.com/watch?v=${ids.first()}&list=TLGGzGbEh0dHiuMyNjEyMjAyNg"
            val b = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body("".toResponseBody(null))
            if (location != null) b.header("Location", location)
            return b.build()
        }
    }

    private fun client(fake: FakeYouTube, maxRequests: Int = 40) = TemporaryListClient(
        OkHttpClient.Builder().followRedirects(false).addInterceptor(fake).build(), maxRequests
    )

    private fun ids(n: Int) = (1..n).map { "song" + it.toString().padStart(7, '0') }

    @Test
    fun `location answers are read`() {
        assertEquals(TemporaryList.Answer.Made(list), TemporaryList.read(303, "https://www.youtube.com/watch?v=song0000001&list=$list"))
        assertEquals(TemporaryList.Answer.Made(list), TemporaryList.read(302, "/watch?v=song0000001&list=$list"))
        assertEquals(TemporaryList.Answer.NoList, TemporaryList.read(303, "https://www.youtube.com/watch?v=song0000001"))
        // Another kind of list, a consent page, a sign-in page, no redirect at all: no list.
        assertEquals(TemporaryList.Answer.NoList, TemporaryList.read(303, "https://www.youtube.com/watch?v=song0000001&list=PLabc"))
        assertEquals(TemporaryList.Answer.Unavailable, TemporaryList.read(303, "https://consent.youtube.com/m?continue=x"))
        assertEquals(TemporaryList.Answer.Unavailable, TemporaryList.read(302, "https://accounts.youtube.com/x"))
        assertEquals(TemporaryList.Answer.Unavailable, TemporaryList.read(303, "https://example.com/watch?list=$list"))
        assertEquals(TemporaryList.Answer.Unavailable, TemporaryList.read(200, null))
        assertEquals(list, TemporaryList.listIdFrom("https://www.youtube.com/watch?v=a&list=$list"))
        assertNull(TemporaryList.listIdFrom("https://www.youtube.com/watch?v=a&list=RDAMVMabc"))
        assertNull(TemporaryList.listIdFrom(null))
    }

    @Test
    fun `the request names the songs and the title`() {
        val url = TemporaryList.requestUrl(ids(60), "My Mix & more")
        assertTrue(url.startsWith("https://www.youtube.com/watch_videos?video_ids="))
        assertEquals(50, url.toHttpUrl().queryParameter("video_ids")!!.split(',').size)
        assertTrue(url.contains("title=My%20Mix%20%26%20more"))
        assertTrue(!TemporaryList.requestUrl(ids(2), " ").contains("title="))
    }

    @Test
    fun `a list of known songs takes one request`() = runBlocking {
        val fake = FakeYouTube()
        val made = client(fake).make(ids(3), "Road trip")!!
        assertEquals(list, made.listId)
        assertEquals(ids(3), made.ids)
        assertEquals(emptyList<String>(), made.dropped)
        assertEquals(1, fake.asked.size)
        assertEquals("Road trip", fake.titles[0])
    }

    @Test
    fun `unknown songs are found by halving and left out`() = runBlocking {
        val all = ids(8)
        val fake = FakeYouTube(unknown = setOf(all[2], all[6]))
        val made = client(fake).make(all, "Mix")!!
        assertEquals(listOf(all[2], all[6]), made.dropped)
        assertEquals(all - setOf(all[2], all[6]), made.ids)
        // The last request is the list itself, named; the probes carry no title.
        assertEquals(made.ids, fake.asked.last())
        assertEquals("Mix", fake.titles.last())
        assertTrue(fake.titles.drop(1).dropLast(1).all { it == null })
        assertTrue(fake.asked.size <= 12)
    }

    @Test
    fun `one unknown song anywhere in fifty is found`() = runBlocking {
        val all = ids(50)
        for (bad in all) {
            val fake = FakeYouTube(unknown = setOf(bad))
            val made = client(fake).make(all, "Mix")!!
            assertEquals(listOf(bad), made.dropped)
            assertEquals(all - bad, made.ids)
            // The first try, 2 per halving (6 rounds), the list.
            assertTrue("${fake.asked.size} requests for $bad", fake.asked.size <= 14)
        }
    }

    @Test
    fun `two unknown songs in fifty are both found`() = runBlocking {
        // Before (one request at a time, 12 at most), 2 unknown ids in 50 gave no list in 1160 of
        // the 1225 placements, and the songs went unchecked to get_queue, which then added none.
        val all = ids(50)
        var placements = 0
        for (i in all.indices) for (j in i + 1 until all.size) {
            if ((i * 50 + j) % 7 != 0) continue
            placements++
            val unknown = setOf(all[i], all[j])
            val fake = FakeYouTube(unknown = unknown)
            val made = client(fake).make(all, "Mix")!!
            assertEquals(all - unknown, made.ids)
            assertEquals(unknown, made.dropped.toSet())
            assertTrue(fake.asked.size <= 42)
        }
        assertTrue(placements > 150)
    }

    @Test
    fun `songs found before are not asked about again`() = runBlocking {
        val all = ids(10)
        val fake = FakeYouTube(unknown = setOf(all[3]))
        val lists = client(fake)
        lists.make(all, "Mix")!!
        val asked = fake.asked.size
        // Played again: the unknown song is left out at once, one request makes the list.
        val again = lists.make(all, "Mix")!!
        assertEquals(asked + 1, fake.asked.size)
        assertEquals(all - all[3], again.ids)
        assertEquals(listOf(all[3]), again.dropped)
        assertTrue(lists.isUnknown(all[3]))
    }

    @Test
    fun `songs for the queue are checked fifty at a time`() = runBlocking {
        // One removed song after place 50 of a long list: get_queue would refuse them all.
        val rest = ids(120).drop(50)
        val bad = rest[30]
        val fake = FakeYouTube(unknown = setOf(bad))
        val lists = client(fake)
        assertEquals(rest - bad, lists.knownAmong(rest))
        // Each batch asked unnamed; none holds more than 50.
        assertTrue(fake.asked.all { it.size <= 50 })
        assertTrue(fake.titles.all { it == null })
        // Known now: asked again, nothing is requested.
        val asked = fake.asked.size
        assertEquals(rest - bad, lists.knownAmong(rest + bad))
        assertEquals(asked, fake.asked.size)
        // No answer at all (a consent page): null, so the caller decides.
        assertNull(client(FakeYouTube(answer = { 303 to "https://consent.youtube.com/m?continue=x" })).knownAmong(ids(3)))
        // Unchecked ids lose only those found unknown before.
        assertEquals(ids(3), lists.withoutUnknown(ids(3) + bad))
    }

    @Test
    fun `no list for other reasons gives none`() = runBlocking {
        // A consent page (users in the EU).
        assertNull(client(FakeYouTube(answer = { 303 to "https://consent.youtube.com/m?continue=x" })).make(ids(3), "Mix"))
        // No answer.
        assertNull(client(FakeYouTube(fail = true)).make(ids(3), "Mix"))
        // Every song unknown.
        assertNull(client(FakeYouTube(unknown = ids(2).toSet())).make(ids(2), "Mix"))
        // Too many requests to find the unknown ones (none settled as known).
        val all = ids(16)
        assertNull(client(FakeYouTube(unknown = all.filterIndexed { i, _ -> i % 2 == 0 }.toSet()), maxRequests = 4).make(all, "Mix"))
        // Nothing to ask about.
        assertNull(client(FakeYouTube()).make(listOf("not an id"), "Mix"))
    }

    @Test
    fun `only the first fifty distinct songs are asked for`() = runBlocking {
        val fake = FakeYouTube()
        val made = client(fake).make(ids(70) + ids(3), "Long")!!
        assertEquals(50, made.ids.size)
        assertEquals(ids(50), fake.asked[0])
    }
}
