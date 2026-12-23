package com.example.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** JSON, batches and QR payloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncCodecTest {

    @Test
    fun `json reads and writes values, canonical text sorts keys`() {
        val text = """{"b":[1,2.5,-3e2,true,false,null],"a":"x\"y\\z\u00e9\n","c":{"z":1,"y":{}}}"""
        val value = SyncJson.parse(text)
        @Suppress("UNCHECKED_CAST")
        val map = value as Map<String, Any?>
        assertEquals(listOf(1L, 2.5, -300.0, true, false, null), map["b"])
        assertEquals("x\"y\\zé\n", map["a"])
        assertEquals(SyncJson.canonical(value), SyncJson.canonical(SyncJson.parse(SyncJson.write(value))))
        assertEquals("""{"a":"x\"y\\zé\n","b":[1,2.5,-300,true,false,null],"c":{"y":{},"z":1}}""", SyncJson.canonical(value))
        assertEquals(SyncJson.canonical(mapOf("n" to 3L)), SyncJson.canonical(mapOf("n" to 3.0)))
        assertEquals("1.0E-7", SyncJson.write(1e-7))
        assertEquals("\"\\u0001\"", SyncJson.write("\u0001"))
        for (bad in listOf("", "{", "{\"a\"}", "[1,]", "01", "1.", "\"\\x\"", "tru", "{} x", "\"a\nb\"")) {
            try {
                SyncJson.parse(bad)
                fail("parsed $bad")
            } catch (e: SyncJson.ParseException) {
            }
        }
        assertEquals(Long.MAX_VALUE, SyncJson.parse(Long.MAX_VALUE.toString()))
        assertTrue(SyncJson.parse("123456789012345678901234567890") is Double)
    }

    @Test
    fun `batches round trip, skip unreadable records and refuse a newer version`() {
        val records = listOf(
            SyncRecord("sub", "UCx", 5, "dev", false, mapOf("name" to "N", "at" to 5L)),
            SyncRecord("later", "k", 6, "dev", true, mapOf("what" to listOf(1L)))
        )
        val json = SyncCodec.encodeBatch("dev", "Phone", 7, records)
        val batch = SyncCodec.decodeBatch(json)
        assertEquals(1, batch.v)
        assertEquals("dev", batch.device)
        assertEquals("Phone", batch.name)
        assertEquals(7L, batch.at)
        assertEquals(records, batch.records)

        val partly = SyncCodec.decodeBatch("""{"v":1,"device":"d","name":"","at":1,"records":[{"t":"sub","k":"a","u":1,"d":"d"},{"t":"sub"},5]}""".toByteArray())
        assertEquals(1, partly.records.size)
        assertEquals(2, partly.unreadable)
        assertTrue(!partly.records[0].x)

        try {
            SyncCodec.decodeBatch("""{"v":2,"device":"d","records":[]}""".toByteArray())
            fail("read a newer batch")
        } catch (e: SyncBatchException) {
            assertTrue(e.newerVersion)
        }
        for (bad in listOf("nope", """{"device":"d","records":[]}""", """{"v":1,"device":"d"}""")) {
            try {
                SyncCodec.decodeBatch(bad.toByteArray())
                fail("read $bad")
            } catch (e: SyncBatchException) {
                assertTrue(!e.newerVersion)
            }
        }
    }

    @Test
    fun `snapshot parts carry the device names the sender knows`() {
        val names = mapOf("devB" to "Laptop B", "devA" to "Phone A")
        val json = SyncCodec.encodeBatch("devA", "Phone A", 7, emptyList(), names)
        assertTrue(String(json).contains(""""names":{"devA":"Phone A","devB":"Laptop B"}"""))
        assertEquals(names, SyncCodec.decodeBatch(json).names)
        // Deltas carry none; a batch without names reads as none.
        assertFalse(String(SyncCodec.encodeBatch("devA", "Phone A", 7, emptyList())).contains("names"))
        assertEquals(emptyMap<String, String>(), SyncCodec.decodeBatch(SyncCodec.encodeBatch("devA", "Phone A", 7, emptyList())).names)
        // Anything that is not a name is left out; the batch itself is still read.
        val odd = SyncCodec.decodeBatch(
            """{"v":1,"device":"d","name":"P","at":1,"names":{"a":"Tablet","b":5,"c":"","":"x","e":null},"records":[]}""".toByteArray()
        )
        assertEquals(mapOf("a" to "Tablet"), odd.names)
        assertEquals(emptyMap<String, String>(), SyncCodec.decodeBatch("""{"v":1,"device":"d","names":[1],"records":[]}""".toByteArray()).names)
    }

    @Test
    fun `vectors QR codes parse and bad ones are refused`() {
        val v = TestVectors.obj("join")
        val invite = SyncCodec.parseQr(v["inviteQr"] as String) as SyncCodec.Qr.Invite
        assertEquals("https://sync.example.workers.dev", invite.serverUrl)
        assertEquals("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", SyncCrypto.hex(invite.secret))
        val join = SyncCodec.parseQr(" " + v["joinQr"] as String + "\n") as SyncCodec.Qr.Join
        assertEquals("https://sync.example.workers.dev", join.serverUrl)
        assertEquals(v["rid"], join.rid)
        assertArrayEquals(SyncBase64.decodeUrl(v["joinerPublicB64u"] as String), join.publicKey)

        val url = SyncBase64.encodeUrl("https://sync.example.workers.dev".toByteArray())
        val secret = SyncBase64.encodeUrl(ByteArray(32))
        val pub = v["joinerPublicB64u"] as String
        for (bad in listOf(
            "", "hello", "ss-sync:2:invite:$url:$secret", "ss-sync:1:invite:$url", "ss-sync:1:invite:$url:${SyncBase64.encodeUrl(ByteArray(31))}",
            "ss-sync:1:invite:${SyncBase64.encodeUrl("ftp://x".toByteArray())}:$secret", "ss-sync:1:invite:$url:$secret=",
            "ss-sync:1:join:$url:short:$pub", "ss-sync:1:join:$url:cmVuZGV6dm91cy1pZC0x:${pub.dropLast(2)}",
            "ss-sync:1:join:$url:cmVuZGV6dm91cy1pZC0x:$pub:extra", "ss-sync:1:other:$url:$secret"
        )) {
            assertNull(bad, SyncCodec.parseQr(bad))
        }
    }

    @Test
    fun `join payload round trips and refuses a bad secret or address`() {
        val p = SyncCodec.JoinPayload(ByteArray(32) { it.toByte() }, "https://x.example", "My phone")
        val back = SyncCodec.decodeJoinPayload(SyncCodec.encodeJoinPayload(p))!!
        assertArrayEquals(p.secret, back.secret)
        assertEquals(p.serverUrl, back.serverUrl)
        assertEquals(p.from, back.from)
        assertNull(SyncCodec.decodeJoinPayload("""{"s":"AAAA","url":"https://x.example"}""".toByteArray()))
        assertNull(SyncCodec.decodeJoinPayload("""{"s":"${SyncBase64.encodeUrl(ByteArray(32))}","url":"x"}""".toByteArray()))
        assertNull(SyncCodec.decodeJoinPayload("nope".toByteArray()))
    }

    @Test
    fun `post box addresses are https, plain http only to the PC in test builds`() {
        assertTrue(SyncCodec.isAllowedServerUrl("https://sync.example.workers.dev", allowLocalHttp = false))
        assertTrue(SyncCodec.isAllowedServerUrl(" https://sync.example.dev/ ", allowLocalHttp = false))
        assertFalse(SyncCodec.isAllowedServerUrl("http://sync.example.dev", allowLocalHttp = true))
        assertFalse(SyncCodec.isAllowedServerUrl("http://10.0.2.2:8787", allowLocalHttp = false))
        for (local in listOf("http://10.0.2.2:8787", "http://localhost:8787", "http://127.0.0.1:8787/", "http://LOCALHOST")) {
            assertTrue(local, SyncCodec.isAllowedServerUrl(local, allowLocalHttp = true))
        }
        for (bad in listOf("", "sync.example.dev", "ftp://sync.example.dev", "https://", "http://10.0.2.3:8787")) {
            assertFalse(bad, SyncCodec.isAllowedServerUrl(bad, allowLocalHttp = true))
        }
        // Unit tests run the debug build, which may use a post box on the PC.
        assertTrue(SyncCodec.LOCAL_HTTP_ALLOWED)
        // A code may carry any http(s) address; whether it can be used is decided when it is.
        assertTrue(SyncCodec.isServerUrl("http://sync.example.dev"))
    }
}
