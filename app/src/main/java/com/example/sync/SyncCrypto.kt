package com.example.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A sealed blob could not be opened (wrong key, damaged or changed), or a key was invalid. */
class SyncCryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The keys a space's sync secret `S` gives (SPEC 1). [encKey] and [authToken] are secrets: never log them. */
class SyncKeys(val spaceId: String, val authToken: String, val encKey: ByteArray) {
    override fun toString(): String = "SyncKeys(spaceId=$spaceId)"
}

/**
 * The cryptography of sync (SPEC 1, 2 and 6): HKDF-SHA256, the space keys, AES-256-GCM sealing,
 * gzip and the ECDH P-256 key exchange used to join with a code. Uses only `javax.crypto` /
 * `java.security`, which Android has on every supported version.
 */
object SyncCrypto {
    private val SALT = "streamshield-sync-v1".toByteArray(Charsets.UTF_8)
    const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    /** Largest batch accepted after gunzip (a bomb guard; a real snapshot part is a few MB). */
    const val MAX_GUNZIP_BYTES = 64 * 1024 * 1024

    // ---- hashing and HKDF ---------------------------------------------------------------------

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // An empty HMAC key is valid in RFC 2104 but SecretKeySpec refuses it; HKDF's default
        // salt (HashLen zeros) is used instead, which gives the same result.
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(32) else key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** HKDF-SHA256 (RFC 5869): extract with [salt], expand with [info] to [length] bytes. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "bad HKDF length" }
        val prk = hmacSha256(salt, ikm)
        val out = ByteArrayOutputStream(length)
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            t = hmacSha256(prk, t + info + byteArrayOf(counter.toByte()))
            out.write(t, 0, minOf(t.size, length - out.size()))
            counter++
        }
        return out.toByteArray()
    }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun unhex(text: String): ByteArray {
        require(text.length % 2 == 0) { "odd hex length" }
        return ByteArray(text.length / 2) { i -> text.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** spaceId, authToken and encKey from the sync secret (SPEC 1). */
    fun deriveKeys(secret: ByteArray): SyncKeys {
        require(secret.size == 32) { "the sync secret is 32 bytes" }
        return SyncKeys(
            spaceId = SyncBase64.encodeUrl(hkdf(secret, SALT, "space".toByteArray(), 16)),
            authToken = SyncBase64.encodeUrl(hkdf(secret, SALT, "auth".toByteArray(), 32)),
            encKey = hkdf(secret, SALT, "enc".toByteArray(), 32)
        )
    }

    /** What the post box stores of a token: lower-hex SHA-256 of its UTF-8 text. */
    fun tokenHash(authToken: String): String = hex(sha256(authToken.toByteArray(Charsets.UTF_8)))

    fun randomBytes(count: Int, random: SecureRandom = SecureRandom()): ByteArray = ByteArray(count).also { random.nextBytes(it) }

    // ---- sealing ------------------------------------------------------------------------------

    /** `base64(nonce || AES-256-GCM(key, nonce, aad, plain))`, the tag at the end (SPEC 2). */
    fun seal(key: ByteArray, aad: ByteArray, plain: ByteArray, random: SecureRandom = SecureRandom()): String =
        sealWithNonce(key, aad, plain, randomBytes(NONCE_BYTES, random))

    /** [seal] with a given nonce; only tests use a fixed one. Never reuse a nonce with a key. */
    fun sealWithNonce(key: ByteArray, aad: ByteArray, plain: ByteArray, nonce: ByteArray): String {
        require(key.size == 32) { "AES-256 key expected" }
        require(nonce.size == NONCE_BYTES) { "12-byte nonce expected" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return SyncBase64.encode(nonce + cipher.doFinal(plain))
    }

    /** Reverses [seal]; throws [SyncCryptoException] if anything was changed or the key is wrong. */
    fun open(key: ByteArray, aad: ByteArray, sealed: String): ByteArray {
        val bytes = try {
            SyncBase64.decode(sealed)
        } catch (e: IllegalArgumentException) {
            throw SyncCryptoException("not base64", e)
        }
        if (bytes.size < NONCE_BYTES + TAG_BITS / 8) throw SyncCryptoException("too short")
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES))
            cipher.updateAAD(aad)
            cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES)
        } catch (e: Exception) {
            throw SyncCryptoException("cannot open", e)
        }
    }

    // ---- gzip ---------------------------------------------------------------------------------

    fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size / 4 + 64)
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    fun gunzip(bytes: ByteArray, maxBytes: Int = MAX_GUNZIP_BYTES): ByteArray = try {
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val out = ByteArrayOutputStream(bytes.size * 4)
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > maxBytes) throw SyncCryptoException("too large after gunzip")
            }
            out.toByteArray()
        }
    } catch (e: SyncCryptoException) {
        throw e
    } catch (e: Exception) {
        throw SyncCryptoException("not gzip", e)
    }

    // ---- ECDH P-256 (joining with a code, SPEC 6) ----------------------------------------------

    private val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    private val N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)

    /** The provider's own P-256 parameters (taken from a generated key, so the curve is named). */
    private val params: ECParameterSpec by lazy { (newKeyPair().public as ECPublicKey).params }

    fun newKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    /** The 65-byte uncompressed encoding `04 || X || Y`. */
    fun encodePublic(key: PublicKey): ByteArray {
        val w = (key as ECPublicKey).w
        return byteArrayOf(4) + unsigned32(w.affineX) + unsigned32(w.affineY)
    }

    /** Decodes and checks a 65-byte uncompressed P-256 point (it must lie on the curve). */
    fun decodePublic(bytes: ByteArray): PublicKey {
        if (bytes.size != 65 || bytes[0].toInt() != 4) throw SyncCryptoException("not an uncompressed P-256 key")
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        if (x >= P || y >= P) throw SyncCryptoException("coordinate out of range")
        // y² = x³ − 3x + b (mod p): refuses points of other curves (invalid-curve attacks).
        val left = y.multiply(y).mod(P)
        val right = x.multiply(x).multiply(x).subtract(x.multiply(BigInteger.valueOf(3))).add(B).mod(P)
        if (left != right) throw SyncCryptoException("point not on P-256")
        return try {
            KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
        } catch (e: Exception) {
            throw SyncCryptoException("bad public key", e)
        }
    }

    /** A private key from its 32-byte scalar (tests rebuild the vectors' fixed keys with it). */
    fun privateFromScalar(scalar: ByteArray): PrivateKey {
        val s = BigInteger(1, scalar)
        require(s.signum() > 0 && s < N) { "scalar out of range" }
        return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(s, params))
    }

    /** ECDH: the shared secret Z, the x coordinate (32 bytes). */
    fun sharedSecret(own: PrivateKey, other: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(own)
        agreement.doPhase(other, true)
        val z = agreement.generateSecret()
        return if (z.size == 32) z else unsigned32(BigInteger(1, z))
    }

    /** `k = HKDF-SHA256(ikm=Z, salt=UTF-8 rid, info="ss-join", L=32)`. */
    fun joinKey(sharedSecret: ByteArray, rid: String): ByteArray =
        hkdf(sharedSecret, rid.toByteArray(Charsets.UTF_8), "ss-join".toByteArray(), 32)

    fun joinAad(rid: String): ByteArray = "ss1-join|$rid".toByteArray(Charsets.UTF_8)

    /**
     * The check code both devices show when joining with a code (SPEC 6): six digits from
     * `HKDF-SHA256(ikm=Z, salt=UTF-8 rid, info="ss-join-check", L=4)` read as an unsigned
     * big-endian number mod 1,000,000. Someone who answered the join code first would have
     * given the new device another one.
     */
    fun checkCode(sharedSecret: ByteArray, rid: String): String {
        val c = hkdf(sharedSecret, rid.toByteArray(Charsets.UTF_8), "ss-join-check".toByteArray(Charsets.UTF_8), 4)
        val n = (((c[0].toLong() and 0xff) shl 24) or ((c[1].toLong() and 0xff) shl 16) or
            ((c[2].toLong() and 0xff) shl 8) or (c[3].toLong() and 0xff)) % 1_000_000
        return n.toString().padStart(6, '0')
    }

    /** A check code as shown: "752 218". */
    fun showCheckCode(code: String): String = if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code

    private fun unsigned32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size == 33 && raw[0].toInt() == 0 -> raw.copyOfRange(1, 33)
            raw.size < 32 -> ByteArray(32 - raw.size) + raw
            else -> throw SyncCryptoException("coordinate too large")
        }
    }
}
