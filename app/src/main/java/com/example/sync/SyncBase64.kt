package com.example.sync

/**
 * Base64 for sync (SPEC 1): base64url without padding for ids, keys and QR codes, standard
 * base64 with padding for sealed blobs. Our own codec because `java.util.Base64` needs API 26
 * (minSdk is 24) and `android.util.Base64` would tie the pure parts to Android.
 *
 * Decoding is strict: characters outside the chosen alphabet, a wrong length or (for base64url)
 * padding fail with [IllegalArgumentException].
 */
object SyncBase64 {
    private const val STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val STD_INDEX = index(STD)
    private val URL_INDEX = index(URL)

    private fun index(alphabet: String): IntArray =
        IntArray(128) { -1 }.also { table -> alphabet.forEachIndexed { i, c -> table[c.code] = i } }

    /** Standard base64 with `=` padding (sealed blobs). */
    fun encode(bytes: ByteArray): String = encode(bytes, STD, pad = true)

    /** base64url without padding (ids, keys, QR codes). */
    fun encodeUrl(bytes: ByteArray): String = encode(bytes, URL, pad = false)

    fun decode(text: String): ByteArray {
        require(text.length % 4 == 0) { "bad base64 length" }
        val body = text.trimEnd('=')
        require(text.length - body.length <= 2) { "bad base64 padding" }
        return decode(body, STD_INDEX)
    }

    fun decodeUrl(text: String): ByteArray {
        require(!text.contains('=')) { "base64url without padding expected" }
        return decode(text, URL_INDEX)
    }

    /** True if [text] is non-empty base64url without padding. */
    fun isUrl(text: String): Boolean =
        text.isNotEmpty() && text.length % 4 != 1 && text.all { it.code < 128 && URL_INDEX[it.code] >= 0 }

    private fun encode(bytes: ByteArray, alphabet: String, pad: Boolean): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i + 3 <= bytes.size) {
            val n = (bytes[i].toInt() and 0xff shl 16) or (bytes[i + 1].toInt() and 0xff shl 8) or (bytes[i + 2].toInt() and 0xff)
            out.append(alphabet[n ushr 18]).append(alphabet[n ushr 12 and 63]).append(alphabet[n ushr 6 and 63]).append(alphabet[n and 63])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val n = bytes[i].toInt() and 0xff shl 16
                out.append(alphabet[n ushr 18]).append(alphabet[n ushr 12 and 63])
                if (pad) out.append("==")
            }
            2 -> {
                val n = (bytes[i].toInt() and 0xff shl 16) or (bytes[i + 1].toInt() and 0xff shl 8)
                out.append(alphabet[n ushr 18]).append(alphabet[n ushr 12 and 63]).append(alphabet[n ushr 6 and 63])
                if (pad) out.append('=')
            }
        }
        return out.toString()
    }

    private fun decode(body: String, table: IntArray): ByteArray {
        require(body.length % 4 != 1) { "bad base64 length" }
        val out = ByteArray(body.length * 3 / 4)
        var acc = 0
        var bits = 0
        var o = 0
        for (c in body) {
            val v = if (c.code < 128) table[c.code] else -1
            require(v >= 0) { "bad base64 character" }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[o++] = (acc ushr bits and 0xff).toByte()
            }
        }
        // Leftover bits must be zero (canonical encoding).
        require(acc and ((1 shl bits) - 1) == 0) { "bad base64 trailing bits" }
        return out
    }
}
