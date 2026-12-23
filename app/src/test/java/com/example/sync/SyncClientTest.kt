package com.example.sync

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Random

/**
 * The request bodies [SyncClient] sends (SPEC 5). Robolectric runs Android's own org.json,
 * which writes '/' as '\/': a body built with it outgrew the post box's body limit for blobs
 * the spec allows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncClientTest {

    private val box = FakePostBox { 1_767_000_000_000L }
    private val bodies = ArrayList<String>()

    /** The pretend post box, with every request body noted on the way. */
    private val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        chain.request().body?.let { body -> bodies += Buffer().also { body.writeTo(it) }.readUtf8() }
        chain.proceed(chain.request())
    }).apply { box.client().interceptors.forEach { addInterceptor(it) } }.build()

    private val keys = SyncCrypto.deriveKeys(ByteArray(32) { it.toByte() })
    private val auth = SyncClient.Auth(keys.spaceId, keys.authToken, "deviceAAAAAAAAAAAAAAAA")
    private val client = SyncClient("https://sync.test", http)

    /** Standard base64 of [chars] characters, as a sealed blob is: about one character in 64 is '/'. */
    private fun blob(chars: Int): String = SyncBase64.encode(ByteArray(chars / 4 * 3).also { Random(chars.toLong()).nextBytes(it) })

    @Test
    fun `the largest blob the spec allows fits in a request, slashes and all`() {
        assertTrue(client.createSpace(auth))
        assertEquals("{}", bodies.last())
        for (chars in listOf(1_480_000, FakePostBox.MAX_BLOB)) {
            val blob = blob(chars)
            assertEquals(chars, blob.length)
            assertTrue("slashes: ${blob.count { it == '/' }}", blob.count { it == '/' } > 20_000)
            assertTrue(client.postDelta(auth, blob) > 0)
            assertEquals("""{"kind":"delta","blob":"$blob"}""", bodies.last())
            val id = client.postSnapshotPart(auth, blob, "grpAAAAAAAAAAAAAAAAAAA", 0, 2, 1)
            assertTrue(id > 0)
            assertEquals("""{"kind":"snapshot","blob":"$blob","group":"grpAAAAAAAAAAAAAAAAAAA","part":0,"parts":2,"base":1}""", bodies.last())
            assertTrue(bodies.last().toByteArray(Charsets.UTF_8).size <= FakePostBox.MAX_BATCH_BODY)
        }
    }

    @Test
    fun `a rendezvous body keeps its slashes as they are`() {
        val sealed = blob(200)
        assertTrue(sealed.contains('/'))
        client.putRendezvous("cmVuZGV6dm91cy1pZC0x", "cHVibGljLWtleQ", sealed)
        assertEquals("""{"pub":"cHVibGljLWtleQ","blob":"$sealed"}""", bodies.last())
        assertFalse(bodies.last().contains("\\/"))
        val back = client.getRendezvous("cmVuZGV6dm91cy1pZC0x")!!
        assertEquals(sealed, back.blob)
    }
}
