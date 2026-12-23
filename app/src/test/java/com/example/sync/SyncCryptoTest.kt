package com.example.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigInteger
import java.security.SecureRandom

/** Keys, sealing, batches and joining with a code, against sync/test-vectors.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncCryptoTest {

    private fun hex(value: Any?) = SyncCrypto.unhex(value as String)

    @Test
    fun `vectors keys derive spaceId authToken and encKey`() {
        val v = TestVectors.obj("keys")
        val keys = SyncCrypto.deriveKeys(hex(v["secretHex"]))
        assertEquals(v["spaceId"], keys.spaceId)
        assertEquals(22, keys.spaceId.length)
        assertEquals(v["authToken"], keys.authToken)
        assertEquals(v["authTokenSha256Hex"], SyncCrypto.tokenHash(keys.authToken))
        assertEquals(v["encKeyHex"], SyncCrypto.hex(keys.encKey))
    }

    @Test
    fun `hkdf matches RFC 5869 test case 1`() {
        val okm = SyncCrypto.hkdf(
            ByteArray(22) { 0x0b },
            SyncCrypto.unhex("000102030405060708090a0b0c"),
            SyncCrypto.unhex("f0f1f2f3f4f5f6f7f8f9"),
            42
        )
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", SyncCrypto.hex(okm))
    }

    @Test
    fun `vectors seal opens and seals back to the same text`() {
        val v = TestVectors.obj("seal")
        val key = hex(v["keyHex"])
        val aad = (v["aad"] as String).toByteArray()
        val sealed = v["sealedBase64"] as String
        val plain = SyncCrypto.open(key, aad, sealed)
        assertEquals(v["plaintext"], String(plain, Charsets.UTF_8))
        val nonce = SyncBase64.decode(sealed).copyOfRange(0, 12)
        assertEquals(sealed, SyncCrypto.sealWithNonce(key, aad, plain, nonce))
    }

    @Test
    fun `open fails on any change, wrong aad or wrong key`() {
        val v = TestVectors.obj("seal")
        val key = hex(v["keyHex"])
        val aad = (v["aad"] as String).toByteArray()
        val sealed = v["sealedBase64"] as String
        val bytes = SyncBase64.decode(sealed)
        for (i in listOf(0, 12, bytes.size / 2, bytes.size - 1)) {
            val changed = bytes.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertOpenFails(key, aad, SyncBase64.encode(changed))
        }
        assertOpenFails(key, "ss1|other|devA|delta".toByteArray(), sealed)
        assertOpenFails(ByteArray(32), aad, sealed)
        assertOpenFails(key, aad, "not base64!")
        assertOpenFails(key, aad, SyncBase64.encode(ByteArray(10)))
    }

    private fun assertOpenFails(key: ByteArray, aad: ByteArray, sealed: String) {
        try {
            SyncCrypto.open(key, aad, sealed)
            fail("opened a changed blob")
        } catch (e: SyncCryptoException) {
        }
    }

    @Test
    fun `seal uses a fresh nonce each time and opens`() {
        val key = SyncCrypto.randomBytes(32)
        val a = SyncCrypto.seal(key, byteArrayOf(1), "hello".toByteArray())
        val b = SyncCrypto.seal(key, byteArrayOf(1), "hello".toByteArray())
        assertNotEquals(a, b)
        assertEquals("hello", String(SyncCrypto.open(key, byteArrayOf(1), b)))
    }

    @Test
    fun `vectors batch opens gunzips and parses`() {
        val v = TestVectors.obj("batch")
        val keys = SyncKeys(v["spaceId"] as String, "", hex(v["keyHex"]))
        val aad = SyncCodec.batchAad(keys.spaceId, v["device"] as String, v["kind"] as String)
        assertEquals(v["aad"], String(aad))
        val json = SyncCrypto.gunzip(SyncCrypto.open(keys.encKey, aad, v["sealedBase64"] as String))
        assertEquals(v["plaintext"], String(json, Charsets.UTF_8))

        val batch = SyncCodec.openBatch(keys, v["device"] as String, v["kind"] as String, v["sealedBase64"] as String)
        assertEquals(1, batch.v)
        assertEquals("devB", batch.device)
        assertEquals("Test laptop", batch.name)
        assertEquals(1767000500000L, batch.at)
        val r = batch.records.single()
        assertEquals("watch", r.t)
        assertEquals("dQw4w9WgXcQ", r.k)
        assertEquals(1767000400000L, r.u)
        assertEquals(750L, r.long("p"))
        assertEquals(0.625, r.double("f"), 0.0)
        assertEquals(mapOf("devB" to 2L), r.counts("plays"))
        assertEquals("A channel", r.str("cn"))
        // The same batch, sealed again by us, opens to the same records.
        val again = SyncCodec.sealBatch(keys, "devB", "delta", SyncCodec.encodeBatch("devB", "Test laptop", 1767000500000L, batch.records))
        assertEquals(batch.records, SyncCodec.openBatch(keys, "devB", "delta", again).records)
        // Another device's or kind's AAD does not open it.
        try {
            SyncCodec.openBatch(keys, "devA", "delta", v["sealedBase64"] as String)
            fail("opened with another device id")
        } catch (e: SyncBatchException) {
            assertTrue(!e.newerVersion)
        }
    }

    @Test
    fun `vectors join derives the shared key and opens the payload`() {
        val v = TestVectors.obj("join")
        val rid = v["rid"] as String
        val joinerPrivate = hex(v["joinerPrivateHex"])
        val scannerPrivate = hex(v["scannerPrivateHex"])
        // The public keys in the vectors belong to the fixed private keys.
        assertEquals(v["joinerPublicB64u"], SyncBase64.encodeUrl(P256.publicFor(joinerPrivate)))
        assertEquals(v["scannerPublicB64u"], SyncBase64.encodeUrl(P256.publicFor(scannerPrivate)))

        val joinerPub = SyncCrypto.decodePublic(SyncBase64.decodeUrl(v["joinerPublicB64u"] as String))
        val scannerPub = SyncCrypto.decodePublic(SyncBase64.decodeUrl(v["scannerPublicB64u"] as String))
        assertEquals(v["joinerPublicB64u"], SyncBase64.encodeUrl(SyncCrypto.encodePublic(joinerPub)))
        val z1 = SyncCrypto.sharedSecret(SyncCrypto.privateFromScalar(joinerPrivate), scannerPub)
        val z2 = SyncCrypto.sharedSecret(SyncCrypto.privateFromScalar(scannerPrivate), joinerPub)
        assertEquals(v["sharedSecretHex"], SyncCrypto.hex(z1))
        assertArrayEquals(z1, z2)
        val key = SyncCrypto.joinKey(z1, rid)
        assertEquals(v["keyHex"], SyncCrypto.hex(key))
        assertEquals(v["aad"], String(SyncCrypto.joinAad(rid)))
        // The check code both devices show (SPEC 6).
        assertEquals("ss-join-check", v["checkInfo"])
        assertEquals(v["checkCode"], SyncCrypto.checkCode(z1, rid))
        assertEquals(v["checkCode"], SyncCrypto.checkCode(z2, rid))
        assertEquals(v["checkShown"], SyncCrypto.showCheckCode(SyncCrypto.checkCode(z1, rid)))
        assertNotEquals(v["checkCode"], SyncCrypto.checkCode(z1, rid + "x"))

        val plain = SyncCrypto.open(key, SyncCrypto.joinAad(rid), v["sealedBase64"] as String)
        assertEquals(v["payload"], String(plain, Charsets.UTF_8))
        val payload = SyncCodec.decodeJoinPayload(plain)!!
        assertEquals("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", SyncCrypto.hex(payload.secret))
        assertEquals("https://sync.example.workers.dev", payload.serverUrl)
        assertEquals("Test phone", payload.from)

        // QR texts.
        assertEquals(v["joinQr"], SyncCodec.joinQr(payload.serverUrl, rid, SyncBase64.decodeUrl(v["joinerPublicB64u"] as String)))
        assertEquals(v["inviteQr"], SyncCodec.inviteQr(payload.serverUrl, payload.secret))
    }

    @Test
    fun `fresh key pairs agree and points off the curve are refused`() {
        val a = SyncCrypto.newKeyPair(SecureRandom())
        val b = SyncCrypto.newKeyPair(SecureRandom())
        val pubA = SyncCrypto.encodePublic(a.public)
        assertEquals(65, pubA.size)
        assertEquals(4, pubA[0].toInt())
        val za = SyncCrypto.sharedSecret(a.private, SyncCrypto.decodePublic(SyncCrypto.encodePublic(b.public)))
        val zb = SyncCrypto.sharedSecret(b.private, SyncCrypto.decodePublic(pubA))
        assertArrayEquals(za, zb)
        assertEquals(32, za.size)
        val off = pubA.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        try {
            SyncCrypto.decodePublic(off)
            fail("accepted a point off the curve")
        } catch (e: SyncCryptoException) {
        }
        try {
            SyncCrypto.decodePublic(pubA.copyOf(33))
            fail("accepted a short key")
        } catch (e: SyncCryptoException) {
        }
    }

    @Test
    fun `base64 follows RFC 4648`() {
        val cases = listOf("" to "", "f" to "Zg==", "fo" to "Zm8=", "foo" to "Zm9v", "foob" to "Zm9vYg==", "fooba" to "Zm9vYmE=", "foobar" to "Zm9vYmFy")
        for ((plain, encoded) in cases) {
            assertEquals(encoded, SyncBase64.encode(plain.toByteArray()))
            assertEquals(plain, String(SyncBase64.decode(encoded)))
            assertEquals(encoded.trimEnd('='), SyncBase64.encodeUrl(plain.toByteArray()))
            assertEquals(plain, String(SyncBase64.decodeUrl(encoded.trimEnd('='))))
        }
        val all = ByteArray(256) { it.toByte() }
        assertArrayEquals(all, SyncBase64.decodeUrl(SyncBase64.encodeUrl(all)))
        assertArrayEquals(all, SyncBase64.decode(SyncBase64.encode(all)))
        assertTrue(SyncBase64.encodeUrl(all).none { it == '+' || it == '/' || it == '=' })
        for (bad in listOf("Zg=", "Z", "Zm9v!", "Zh==")) {
            try {
                SyncBase64.decode(bad)
                fail("decoded $bad")
            } catch (e: IllegalArgumentException) {
            }
        }
        for (bad in listOf("Zg==", "Zm+v", "Z")) {
            try {
                SyncBase64.decodeUrl(bad)
                fail("decoded $bad as base64url")
            } catch (e: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun `gzip round trips and refuses a bomb`() {
        val text = "watch ".repeat(10_000).toByteArray()
        val packed = SyncCrypto.gzip(text)
        assertTrue(packed.size < text.size / 10)
        assertArrayEquals(text, SyncCrypto.gunzip(packed))
        try {
            SyncCrypto.gunzip(packed, maxBytes = 1000)
            fail("unpacked past the limit")
        } catch (e: SyncCryptoException) {
        }
        try {
            SyncCrypto.gunzip("plain".toByteArray())
            fail("unpacked plain text")
        } catch (e: SyncCryptoException) {
        }
    }

    /** P-256 scalar multiplication, only to check the vectors' public keys independently. */
    private object P256 {
        private val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        private val a = p - BigInteger.valueOf(3)
        private val g = BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16) to
            BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)

        private fun add(q: Pair<BigInteger, BigInteger>?, r: Pair<BigInteger, BigInteger>?): Pair<BigInteger, BigInteger>? {
            if (q == null) return r
            if (r == null) return q
            val lambda = if (q == r) {
                (q.first.pow(2) * BigInteger.valueOf(3) + a) * (q.second * BigInteger.TWO).modInverse(p)
            } else {
                if (q.first == r.first) return null
                (r.second - q.second) * (r.first - q.first).modInverse(p)
            }.mod(p)
            val x = (lambda.pow(2) - q.first - r.first).mod(p)
            val y = (lambda * (q.first - x) - q.second).mod(p)
            return x to y
        }

        fun publicFor(scalar: ByteArray): ByteArray {
            val k = BigInteger(1, scalar)
            var result: Pair<BigInteger, BigInteger>? = null
            for (i in k.bitLength() - 1 downTo 0) {
                result = add(result, result)
                if (k.testBit(i)) result = add(result, g)
            }
            val (x, y) = result!!
            fun fixed(v: BigInteger) = v.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
            return byteArrayOf(4) + fixed(x) + fixed(y)
        }
    }
}
