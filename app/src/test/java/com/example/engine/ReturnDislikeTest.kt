package com.example.engine

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ShieldPreferencesState
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * "Show dislike count" (Return YouTube Dislike, December 2026): reading the service's answers
 * (trimmed copies of real ones, 2026-12-25), what is cached and for how long, backing off after
 * 429, the videos the player page asks about, the setting (off by default, in backups) and the
 * page config.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReturnDislikeTest {

    /** An OkHttp client that answers with [code] and [body] (per video id if [bodies] has it), and keeps the requests. */
    private class FakeServer(var code: Int = 200, var body: String = RICK, var fail: Boolean = false) {
        val requests = mutableListOf<Request>()
        val bodies = HashMap<String, String>()
        var retryAfter: String? = null
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            requests += chain.request()
            if (fail) throw IOException("offline")
            val id = chain.request().url.queryParameter("videoId").orEmpty()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("x")
                .apply { retryAfter?.let { header("Retry-After", it) } }
                .body((bodies[id] ?: body).toResponseBody("application/json".toMediaType()))
                .build()
        }).build()
    }

    private var clock = 1_767_000_000_000L
    private fun client(server: FakeServer) = ReturnDislikeClient(server.client, "https://ryd.test", now = { clock })

    @Test
    fun `real answers give the estimate, not the raw votes`() {
        assertEquals(DislikeLookup(524_443L), ReturnDislikeClient.parse(RICK, "dQw4w9WgXcQ"))
        assertEquals(DislikeLookup(454_101L), ReturnDislikeClient.parse(ZOO, "jNQXAC9IVRw"))
        assertEquals(DislikeLookup(6_305_222L), ReturnDislikeClient.parse(DESPACITO, "kJQP7kiw5Fk"))
        // A new Short with no votes of the service's own users yet still has an estimate.
        assertEquals(DislikeLookup(40L), ReturnDislikeClient.parse(NEW_SHORT, "Ojd94fXbJTg"))
    }

    @Test
    fun `no data is not zero`() {
        // An id the service has never seen: 200 with 0 / 0 and rawDislikes null.
        assertEquals(DislikeLookup.NO_DATA, ReturnDislikeClient.parse(UNKNOWN, "aaaaaaaaaaa"))
        assertEquals(DislikeLookup.NO_DATA, ReturnDislikeClient.parse(RICK.replace("\"deleted\":false", "\"deleted\":true"), "dQw4w9WgXcQ"))
        // Votes counted, and none of them dislikes: a real 0.
        assertEquals(DislikeLookup(0L), ReturnDislikeClient.parse(UNKNOWN.replace("\"rawDislikes\":null", "\"rawDislikes\":0"), "aaaaaaaaaaa"))
        // An estimate without the service's own votes (its archive of YouTube's old counts) is shown.
        assertEquals(DislikeLookup(1200L), ReturnDislikeClient.parse(UNKNOWN.replace("\"dislikes\":0", "\"dislikes\":1200"), "aaaaaaaaaaa"))
    }

    @Test
    fun `answers that cannot be used fail`() {
        assertTrue(ReturnDislikeClient.parse("not json", "dQw4w9WgXcQ").failed)
        assertTrue(ReturnDislikeClient.parse("", "dQw4w9WgXcQ").failed)
        assertTrue(ReturnDislikeClient.parse(RICK, "jNQXAC9IVRw").failed)          // another video's
        assertTrue(ReturnDislikeClient.parse("{\"id\":\"dQw4w9WgXcQ\"}", "dQw4w9WgXcQ").failed)
        assertTrue(ReturnDislikeClient.parse("{\"id\":\"dQw4w9WgXcQ\",\"dislikes\":null}", "dQw4w9WgXcQ").failed)
        assertTrue(ReturnDislikeClient.parse("{\"id\":\"dQw4w9WgXcQ\",\"dislikes\":-3,\"rawDislikes\":1}", "dQw4w9WgXcQ").failed)
        assertTrue(ReturnDislikeClient.parse("{\"id\":\"dQw4w9WgXcQ\",\"dislikes\":\"many\",\"rawDislikes\":1}", "dQw4w9WgXcQ").failed)
    }

    @Test
    fun `the request names only the video`() {
        assertEquals("https://returnyoutubedislikeapi.com/votes?videoId=dQw4w9WgXcQ", ReturnDislikeClient.lookupUrl("dQw4w9WgXcQ"))
        val server = FakeServer()
        assertEquals(DislikeLookup(524_443L), client(server).lookup("dQw4w9WgXcQ"))
        val request = server.requests.single()
        assertEquals("GET", request.method)
        assertEquals("https://ryd.test/votes?videoId=dQw4w9WgXcQ", request.url.toString())
        assertEquals("StreamShield/1.0", request.header("User-Agent"))
        assertNull(request.header("Cookie"))
    }

    @Test
    fun `an id that is not a video id is never sent`() {
        val server = FakeServer()
        val c = client(server)
        for (bad in listOf("", "bad", "dQw4w9WgXcQ&x=1", "dQw4w9WgXc", "dQw4w9WgXcQQ", "../votes?id")) {
            assertEquals(DislikeLookup.NO_DATA, c.lookup(bad))
        }
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `answers are kept an hour`() {
        val server = FakeServer()
        val c = client(server)
        c.lookup("dQw4w9WgXcQ")
        clock += ReturnDislikeClient.CACHE_MS - 1
        assertEquals(DislikeLookup(524_443L), c.lookup("dQw4w9WgXcQ"))
        assertEquals(1, server.requests.size)
        clock += 1
        c.lookup("dQw4w9WgXcQ")
        assertEquals(2, server.requests.size)
        // "No data" is an answer too: kept.
        server.bodies["aaaaaaaaaaa"] = UNKNOWN
        assertEquals(DislikeLookup.NO_DATA, c.lookup("aaaaaaaaaaa"))
        assertEquals(DislikeLookup.NO_DATA, c.lookup("aaaaaaaaaaa"))
        assertEquals(3, server.requests.size)
    }

    @Test
    fun `at most 100 videos are kept, the least recently used go`() {
        // "No data" for any video (an answer without its id).
        val server = FakeServer(body = "{\"likes\":0,\"rawDislikes\":null,\"dislikes\":0,\"deleted\":false}")
        val c = client(server)
        val ids =(0 until ReturnDislikeClient.CACHE_SIZE + 1).map { "v" + it.toString().padStart(10, '0') }
        ids.take(ReturnDislikeClient.CACHE_SIZE).forEach { c.lookup(it) }
        c.lookup(ids[0])                  // used again: kept
        c.lookup(ids.last())              // the 101st: the least recently used (ids[1]) goes
        assertEquals(ReturnDislikeClient.CACHE_SIZE + 1, server.requests.size)
        c.lookup(ids[0])
        assertEquals(ReturnDislikeClient.CACHE_SIZE + 1, server.requests.size)
        c.lookup(ids[1])
        assertEquals(ReturnDislikeClient.CACHE_SIZE + 2, server.requests.size)
    }

    @Test
    fun `errors fail and are not kept`() {
        for (code in listOf(400, 404, 500, 503)) {
            val server = FakeServer(code = code)
            val c = client(server)
            assertTrue(c.lookup("dQw4w9WgXcQ").failed)
            assertTrue(c.lookup("dQw4w9WgXcQ").failed)
            assertEquals("asked again after $code", 2, server.requests.size)
        }
        val offline = FakeServer(fail = true)
        val c = client(offline)
        assertTrue(c.lookup("dQw4w9WgXcQ").failed)
        offline.fail = false
        assertEquals(DislikeLookup(524_443L), c.lookup("dQw4w9WgXcQ"))
    }

    @Test
    fun `429 stops every lookup for a while`() {
        val server = FakeServer(code = 429)
        server.bodies["kJQP7kiw5Fk"] = DESPACITO
        val c = client(server)
        assertTrue(c.lookup("dQw4w9WgXcQ").failed)
        server.code = 200
        // Not even another video is asked about for 2 minutes.
        clock += ReturnDislikeClient.BACKOFF_MS - 1
        assertTrue(c.lookup("jNQXAC9IVRw").failed)
        assertEquals(1, server.requests.size)
        clock += 1
        assertEquals(DislikeLookup(524_443L), c.lookup("dQw4w9WgXcQ"))
        assertEquals(2, server.requests.size)

        // The service's own Retry-After.
        server.code = 429
        server.retryAfter = "30"
        assertTrue(c.lookup("jNQXAC9IVRw").failed)
        server.code = 200
        clock += 29_999
        assertTrue(c.lookup("kJQP7kiw5Fk").failed)
        clock += 1
        assertFalse(c.lookup("kJQP7kiw5Fk").failed)
        assertEquals(4, server.requests.size)
    }

    @Test
    fun `retry after is read within limits`() {
        assertEquals(ReturnDislikeClient.BACKOFF_MS, ReturnDislikeClient.backoffMs(null))
        assertEquals(ReturnDislikeClient.BACKOFF_MS, ReturnDislikeClient.backoffMs("soon"))
        assertEquals(ReturnDislikeClient.BACKOFF_MS, ReturnDislikeClient.backoffMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(1000L, ReturnDislikeClient.backoffMs("0"))
        assertEquals(45_000L, ReturnDislikeClient.backoffMs(" 45 "))
        assertEquals(ReturnDislikeClient.MAX_BACKOFF_MS, ReturnDislikeClient.backoffMs("86400"))
    }

    @Test
    fun `only video pages are asked about`() {
        val id = "dQw4w9WgXcQ"
        assertEquals(id, ReturnDislikeClient.videoPageId("https://m.youtube.com/watch?v=$id&t=60", id))
        assertEquals(id, ReturnDislikeClient.videoPageId("https://www.youtube.com/watch?v=$id", id))
        assertEquals(id, ReturnDislikeClient.videoPageId("https://m.youtube.com/live/$id", id))
        // YouTube Music, a Short opened in the player page, other pages, nothing loaded.
        assertNull(ReturnDislikeClient.videoPageId("https://music.youtube.com/watch?v=$id", id))
        assertNull(ReturnDislikeClient.videoPageId("https://m.youtube.com/shorts/$id", id))
        assertNull(ReturnDislikeClient.videoPageId("https://m.youtube.com/results?search_query=x", id))
        assertNull(ReturnDislikeClient.videoPageId("about:blank", id))
        assertNull(ReturnDislikeClient.videoPageId("", id))
        assertNull(ReturnDislikeClient.videoPageId("https://evil.example/watch?v=$id", id))
        assertNull(ReturnDislikeClient.videoPageId("https://m.youtube.com/watch?v=x", "x"))
    }

    @Test
    fun `the page call`() {
        assertEquals("setDislikes(\"dQw4w9WgXcQ\", 524443)", DislikeCount("dQw4w9WgXcQ", 524_443L).pageCall())
        assertEquals("setDislikes(\"aaaaaaaaaaa\", null)", DislikeCount("aaaaaaaaaaa", null).pageCall())
        // A failed lookup reaches the page as "none known" (its like count waits for an answer).
        assertEquals("setDislikes(\"aaaaaaaaaaa\", null)", DislikeCount("aaaaaaaaaaa", null, failed = true).pageCall())
    }

    @Test
    fun `off by default, stored and in backups`() = runBlocking {
        val repo = UserPreferencesRepository(ApplicationProvider.getApplicationContext<Context>())
        assertFalse(ShieldPreferencesState().returnDislikeEnabled)
        repo.setReturnDislikeEnabled(false)
        assertFalse(repo.preferencesFlow.first().returnDislikeEnabled)
        repo.setReturnDislikeEnabled(true)
        val p = repo.preferencesFlow.first()
        assertTrue(p.returnDislikeEnabled)
        assertTrue(repo.toBackupJson(p).getBoolean("returnDislikeEnabled"))
        assertFalse(repo.toBackupJson(p.copy(returnDislikeEnabled = false)).getBoolean("returnDislikeEnabled"))

        repo.restoreFromBackup(JSONObject().put("returnDislikeEnabled", false))
        assertFalse(repo.preferencesFlow.first().returnDislikeEnabled)
        repo.restoreFromBackup(JSONObject().put("returnDislikeEnabled", true))
        assertTrue(repo.preferencesFlow.first().returnDislikeEnabled)
        // A backup from before the setting leaves it as it is.
        repo.restoreFromBackup(JSONObject())
        assertTrue(repo.preferencesFlow.first().returnDislikeEnabled)
        repo.setReturnDislikeEnabled(false)
    }

    @Test
    fun `the pages are told`() {
        val off = ShieldPreferencesState()
        val on = off.copy(returnDislikeEnabled = true)
        // The pages' config is made again when the setting changes.
        assertFalse(off.sameExceptCounts(on))
        fun config(p: ShieldPreferencesState, role: String) = JSONObject(AdBlockShieldEngine.configJson(p, inPip = false, role = role))
        assertFalse(config(off, "player").getBoolean("returnDislike"))
        assertFalse(config(off, "shorts").getBoolean("returnDislike"))
        assertTrue(config(on, "player").getBoolean("returnDislike"))
        assertTrue(config(on, "shorts").getBoolean("returnDislike"))
        // The browse page shows no video.
        assertFalse(config(on, "browse").getBoolean("returnDislike"))
    }

    companion object {
        // Trimmed copies of the service's answers (GET /votes?videoId=..., 2026-12-25).
        const val RICK = "{\"id\":\"dQw4w9WgXcQ\",\"dateCreated\":\"2022-04-09T22:01:38.222268Z\",\"likes\":19599733," +
            "\"rawDislikes\":6780,\"rawLikes\":131827,\"dislikes\":524443,\"rating\":4.895758613917907,\"viewCount\":1849346995,\"deleted\":false}"
        const val ZOO = "{\"id\":\"jNQXAC9IVRw\",\"likes\":20207992,\"rawDislikes\":5210,\"rawLikes\":160233,\"dislikes\":454101," +
            "\"rating\":4.91,\"viewCount\":452000000,\"deleted\":false}"
        const val DESPACITO = "{\"id\":\"kJQP7kiw5Fk\",\"likes\":56912823,\"rawDislikes\":20051,\"rawLikes\":183447,\"dislikes\":6305222," +
            "\"rating\":4.6,\"viewCount\":9200000000,\"deleted\":false}"
        const val NEW_SHORT = "{\"id\":\"Ojd94fXbJTg\",\"dateCreated\":\"2026-12-24T13:05:11.439052Z\",\"likes\":1593,\"rawDislikes\":0," +
            "\"rawLikes\":1,\"dislikes\":40,\"rating\":4.902020820575627,\"viewCount\":77921,\"deleted\":false}"
        const val UNKNOWN = "{\"id\":\"aaaaaaaaaaa\",\"dateCreated\":\"2026-12-25T11:08:48.812221Z\",\"likes\":0,\"rawDislikes\":null," +
            "\"rawLikes\":null,\"dislikes\":0,\"rating\":0,\"viewCount\":0,\"deleted\":false}"
    }
}
