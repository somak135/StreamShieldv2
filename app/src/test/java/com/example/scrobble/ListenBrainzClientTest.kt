package com.example.scrobble

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.BuildConfig
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The ListenBrainz client's requests and how it reads the answers (no network: an interceptor answers). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListenBrainzClientTest {

    private val requests = mutableListOf<Request>()
    private val bodies = mutableListOf<String>()

    private fun client(code: Int, body: String = "{}", headers: Map<String, String> = emptyMap(), fail: Boolean = false): ListenBrainzClient {
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            requests += request
            request.body?.let { b -> bodies += Buffer().also { b.writeTo(it) }.readUtf8() }
            if (fail) throw IOException("no network")
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("x")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }).build()
        return ListenBrainzClient(http, "http://10.0.2.2:8767", "StreamShield/test (Android)")
    }

    private val listen = Listen(1_766_664_000L, "Artist", "Song", 200, "music.youtube.com")

    @Test
    fun `the token check names the account, with the token in the header only`() {
        val token = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
        val valid = client(200, """{"code":200,"message":"Token valid.","valid":true,"user_name":"tester"}""")
        assertEquals(ListenBrainzClient.TokenCheck.Valid("tester"), valid.validate(token))
        val request = requests.single()
        assertEquals("http://10.0.2.2:8767/1/validate-token", request.url.toString())
        assertEquals("Token $token", request.header("Authorization"))
        assertEquals("StreamShield/test (Android)", request.header("User-Agent"))
        assertFalse(request.url.toString().contains(token))
        // ListenBrainz answers 200 with valid false for a token it does not know.
        assertEquals(ListenBrainzClient.TokenCheck.Invalid, client(200, """{"code":200,"message":"Token invalid.","valid":false}""").validate(token))
        assertEquals(ListenBrainzClient.TokenCheck.Invalid, client(401).validate(token))
        assertEquals(ListenBrainzClient.TokenCheck.Failed, client(503).validate(token))
        assertEquals(ListenBrainzClient.TokenCheck.Failed, client(200, fail = true).validate(token))
    }

    @Test
    fun `submitting posts the payload and reads each answer`() {
        assertEquals(ListenBrainzClient.Submit.Sent(), client(200, """{"status":"ok"}""").submit("t", ListenType.SINGLE, listOf(listen)))
        val request = requests.last()
        assertEquals("http://10.0.2.2:8767/1/submit-listens", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Token t", request.header("Authorization"))
        val body = JSONObject(bodies.last())
        assertEquals("single", body.getString("listen_type"))
        assertEquals(1_766_664_000L, body.getJSONArray("payload").getJSONObject(0).getLong("listened_at"))

        assertEquals(ListenBrainzClient.Submit.Rejected, client(400).submit("t", ListenType.SINGLE, listOf(listen)))
        assertEquals(ListenBrainzClient.Submit.SignedOut, client(401).submit("t", ListenType.SINGLE, listOf(listen)))
        assertEquals(ListenBrainzClient.Submit.Retry(30_000L), client(429, headers = mapOf("Retry-After" to "30")).submit("t", ListenType.SINGLE, listOf(listen)))
        assertEquals(ListenBrainzClient.Submit.Retry(4_000L), client(429, headers = mapOf("X-RateLimit-Reset-In" to "4")).submit("t", ListenType.SINGLE, listOf(listen)))
        assertEquals(ListenBrainzClient.Submit.Retry(-1L), client(502).submit("t", ListenType.SINGLE, listOf(listen)))
        assertEquals(ListenBrainzClient.Submit.Retry(-1L), client(200, fail = true).submit("t", ListenType.SINGLE, listOf(listen)))
        // Taken, but the window is used up: wait before the next call.
        assertEquals(
            ListenBrainzClient.Submit.Sent(9_000L),
            client(200, headers = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset-In" to "9")).submit("t", ListenType.IMPORT, listOf(listen, listen.copy(listenedAt = 1_766_664_500L)))
        )
    }

    @Test
    fun `a pasted token with characters a header cannot carry never crashes`() {
        val valid = """{"code":200,"message":"Token valid.","valid":true,"user_name":"tester"}"""
        // Invisible characters and line breaks copied with it are dropped, and the rest is sent.
        assertEquals(ListenBrainzClient.TokenCheck.Valid("tester"), client(200, valid).validate("abc\u200b"))
        assertEquals("Token abc", requests.last().header("Authorization"))
        assertEquals(ListenBrainzClient.TokenCheck.Valid("tester"), client(200, valid).validate("\uFEFFab-c\nd\u00A0"))
        assertEquals("Token ab-cd", requests.last().header("Authorization"))
        // Letters a token cannot hold (OkHttp throws on them): "unknown", nothing asked.
        val asked = requests.size
        for (bad in listOf("é", "tokén", "ab\u0007c", "🎵", "\u200b", " ")) {
            assertEquals(bad, ListenBrainzClient.TokenCheck.Invalid, client(200, valid).validate(bad))
            assertEquals(bad, ListenBrainzClient.Submit.SignedOut, client(200).submit(bad, ListenType.SINGLE, listOf(listen)))
        }
        assertEquals(asked, requests.size)
        assertEquals("0f1e2d3c-4b5a", ListenBrainzClient.cleanToken(" 0f1e2d3c-4b5a\r\n"))
        assertEquals(null, ListenBrainzClient.cleanToken("0f1e\u00e9"))
        assertEquals(null, ListenBrainzClient.cleanToken("\u200e"))
    }

    @Test
    fun `only test builds may talk to a stand-in`() {
        assertEquals("http://10.0.2.2:8767", ListenBrainzClient.apiBase("http://10.0.2.2:8767/", testBuild = true))
        assertEquals(ListenBrainzClient.BASE_URL, ListenBrainzClient.apiBase("http://10.0.2.2:8767", testBuild = false))
        assertEquals(ListenBrainzClient.BASE_URL, ListenBrainzClient.apiBase("", testBuild = true))
        assertEquals(ListenBrainzClient.BASE_URL, ListenBrainzClient.apiBase("ftp://x", testBuild = true))
        assertEquals("https://api.listenbrainz.org", ListenBrainzClient.BASE_URL)
        // The unit tests' build has none set.
        assertEquals("", BuildConfig.LISTENBRAINZ_BASE_URL)
    }

    @Test
    fun `the sender is one run with a network and a 5-minute backoff, idle while off`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        ListenBrainzWorker.resetForTest()
        ListenBrainzWorker.enqueue(context)
        ListenBrainzWorker.enqueue(context)   // pending already: not a second one
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ListenBrainzWorker.WORK_NAME).get()
        val job = infos.single()
        assertEquals(WorkInfo.State.ENQUEUED, job.state)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        assertTrue(job.periodicityInfo == null)
        // Turned off (or the token removed): the run is cancelled, and a later listen enqueues again.
        ListenBrainzWorker.cancel(context)
        assertEquals(WorkInfo.State.CANCELLED, WorkManager.getInstance(context).getWorkInfosForUniqueWork(ListenBrainzWorker.WORK_NAME).get().single().state)
        ListenBrainzWorker.enqueue(context)
        assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(ListenBrainzWorker.WORK_NAME).get().any { it.state == WorkInfo.State.ENQUEUED })
        ListenBrainzWorker.resetForTest()

        // ListenBrainz off (the default): the run sends nothing and ends.
        runBlocking {
            val worker = TestListenableWorkerBuilder<ListenBrainzWorker>(context).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
        }
        val spec = ListenBrainzWorker.request().workSpec
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.MINUTES.toMillis(5), spec.backoffDelayDuration)
    }
}
