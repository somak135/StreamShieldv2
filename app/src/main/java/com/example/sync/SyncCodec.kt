package com.example.sync

import com.example.BuildConfig
import java.net.URI
import java.util.TreeMap

/**
 * A batch's content (SPEC 2): `{"v":1,"device":..,"name":..,"at":..,"records":[..]}`, and in a
 * snapshot part also `"names"`.
 */
class SyncBatch(
    val v: Int,
    val device: String,
    val name: String,
    val at: Long,
    val records: List<SyncRecord>,
    /** Records in the batch that could not be read (no `t`, `k`, `u` or `d`); they are skipped. */
    val unreadable: Int = 0,
    /**
     * The device names the sender knew (device id → name, the sender's own included), which a
     * snapshot part carries so names outlive the deltas that brought them (SPEC 2). Empty when
     * the batch has none; entries that are not a non-blank text are left out.
     */
    val names: Map<String, String> = emptyMap()
)

/** A sealed batch could not be used: damaged / wrong key ([newerVersion] false) or from a newer app. */
class SyncBatchException(message: String, val newerVersion: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

/** Batches to and from their sealed form, and the QR payloads (SPEC 2 and 6). */
object SyncCodec {
    const val VERSION = 1
    const val KIND_DELTA = "delta"
    const val KIND_SNAPSHOT = "snapshot"

    fun batchAad(spaceId: String, deviceId: String, kind: String): ByteArray =
        "ss1|$spaceId|$deviceId|$kind".toByteArray(Charsets.UTF_8)

    /** Batch JSON; [names] (device id → name) is given for snapshot parts only (SPEC 2). */
    fun encodeBatch(deviceId: String, name: String, at: Long, records: List<SyncRecord>, names: Map<String, String>? = null): ByteArray {
        val root = LinkedHashMap<String, Any?>()
        root["v"] = VERSION
        root["device"] = deviceId
        root["name"] = name
        root["at"] = at
        if (names != null) root["names"] = TreeMap(names)
        root["records"] = records.map { it.toJson() }
        return SyncJson.write(root).toByteArray(Charsets.UTF_8)
    }

    /** Parses batch JSON; throws [SyncBatchException] for a newer `v` or a broken batch. */
    fun decodeBatch(json: ByteArray): SyncBatch {
        val root = try {
            SyncJson.parseObject(String(json, Charsets.UTF_8))
        } catch (e: SyncJson.ParseException) {
            throw SyncBatchException("batch is not JSON", cause = e)
        }
        val v = SyncJson.long(root["v"])?.toInt() ?: throw SyncBatchException("batch has no version")
        if (v > VERSION) throw SyncBatchException("batch from a newer version", newerVersion = true)
        if (v < 1) throw SyncBatchException("bad batch version")
        val list = root["records"] as? List<*> ?: throw SyncBatchException("batch has no records")
        val records = list.mapNotNull { SyncRecord.fromJson(it) }
        val names = LinkedHashMap<String, String>()
        (root["names"] as? Map<*, *>)?.forEach { (id, name) ->
            if (id is String && id.isNotBlank() && name is String && name.isNotBlank()) names[id] = name
        }
        return SyncBatch(
            v = v,
            device = root["device"] as? String ?: "",
            name = root["name"] as? String ?: "",
            at = SyncJson.long(root["at"]) ?: 0L,
            records = records,
            unreadable = list.size - records.size,
            names = names
        )
    }

    /** `seal(encKey, aad, gzip(JSON))`. */
    fun sealBatch(keys: SyncKeys, deviceId: String, kind: String, json: ByteArray): String =
        SyncCrypto.seal(keys.encKey, batchAad(keys.spaceId, deviceId, kind), SyncCrypto.gzip(json))

    /** Opens, gunzips and parses a sealed batch made by [deviceId]. */
    fun openBatch(keys: SyncKeys, deviceId: String, kind: String, sealed: String): SyncBatch {
        val plain = try {
            SyncCrypto.gunzip(SyncCrypto.open(keys.encKey, batchAad(keys.spaceId, deviceId, kind), sealed))
        } catch (e: SyncCryptoException) {
            throw SyncBatchException("batch cannot be opened", cause = e)
        }
        return decodeBatch(plain)
    }

    // ---- QR payloads (SPEC 6) -----------------------------------------------------------------

    private const val PREFIX = "ss-sync:1:"

    sealed class Qr {
        /** An existing device's invitation: the post box and the secret itself. */
        class Invite(val serverUrl: String, val secret: ByteArray) : Qr()

        /** A new device's join code: where it waits ([rid]) and its public key. */
        class Join(val serverUrl: String, val rid: String, val publicKey: ByteArray) : Qr()
    }

    fun inviteQr(serverUrl: String, secret: ByteArray): String {
        require(secret.size == 32) { "the sync secret is 32 bytes" }
        return PREFIX + "invite:" + SyncBase64.encodeUrl(serverUrl.toByteArray(Charsets.UTF_8)) + ":" + SyncBase64.encodeUrl(secret)
    }

    fun joinQr(serverUrl: String, rid: String, publicKey: ByteArray): String {
        require(publicKey.size == 65) { "uncompressed P-256 key expected" }
        return PREFIX + "join:" + SyncBase64.encodeUrl(serverUrl.toByteArray(Charsets.UTF_8)) + ":" + rid + ":" + SyncBase64.encodeUrl(publicKey)
    }

    /** Reads a scanned QR text; null if it is not a valid StreamShield sync code. */
    fun parseQr(text: String): Qr? {
        val s = text.trim()
        if (!s.startsWith(PREFIX)) return null
        val parts = s.removePrefix(PREFIX).split(':')
        return try {
            when {
                parts.size == 3 && parts[0] == "invite" -> {
                    val url = decodeUrl(parts[1]) ?: return null
                    val secret = SyncBase64.decodeUrl(parts[2])
                    if (secret.size != 32) return null
                    Qr.Invite(url, secret)
                }
                parts.size == 4 && parts[0] == "join" -> {
                    val url = decodeUrl(parts[1]) ?: return null
                    val rid = parts[2]
                    if (!isRid(rid)) return null
                    val pub = SyncBase64.decodeUrl(parts[3])
                    if (pub.size != 65 || pub[0].toInt() != 4) return null
                    Qr.Join(url, rid, pub)
                }
                else -> null
            }
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** A rendezvous id: base64url, short enough for a URL path. */
    fun isRid(rid: String): Boolean = rid.length in 8..64 && SyncBase64.isUrl(rid)

    private fun decodeUrl(part: String): String? {
        val url = String(SyncBase64.decodeUrl(part), Charsets.UTF_8)
        return url.takeIf { isServerUrl(it) }
    }

    /** An http(s) address with a host: what a code may carry ([isAllowedServerUrl] decides if it can be used). */
    fun isServerUrl(url: String): Boolean = try {
        val uri = URI(url)
        (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrEmpty()
    } catch (e: Exception) {
        false
    }

    /**
     * Test builds (debug, or made with -PwebviewDebug=true) may reach a post box on the PC over
     * plain http; only their network security config allows it (`network_security_config_local`).
     */
    val LOCAL_HTTP_ALLOWED: Boolean = BuildConfig.DEBUG || BuildConfig.WEBVIEW_DEBUG

    /** The PC as an emulator sees it, and a post box reached through `adb reverse`. */
    private val LOCAL_HOSTS = setOf("10.0.2.2", "localhost", "127.0.0.1")

    /** Said when a post box address is not https (Android refuses plain http). */
    const val HTTPS_ONLY = "The post box address must start with https://"

    /**
     * A post box address this app can use: https with a host; plain http only to the PC in
     * test builds ([allowLocalHttp]). Android's network rules refuse every other http address, so
     * saving one would only fail later as "no connection".
     */
    fun isAllowedServerUrl(url: String, allowLocalHttp: Boolean = LOCAL_HTTP_ALLOWED): Boolean = try {
        val uri = URI(url.trim())
        val host = uri.host
        when {
            host.isNullOrEmpty() -> false
            uri.scheme == "https" -> true
            uri.scheme == "http" -> allowLocalHttp && host.lowercase() in LOCAL_HOSTS
            else -> false
        }
    } catch (e: Exception) {
        false
    }

    // ---- join payload (SPEC 6) ----------------------------------------------------------------

    /** What a scanning device sends the new device: the secret, the post box and its own name. */
    class JoinPayload(val secret: ByteArray, val serverUrl: String, val from: String)

    fun encodeJoinPayload(p: JoinPayload): ByteArray {
        val root = LinkedHashMap<String, Any?>()
        root["s"] = SyncBase64.encodeUrl(p.secret)
        root["url"] = p.serverUrl
        root["from"] = p.from
        return SyncJson.write(root).toByteArray(Charsets.UTF_8)
    }

    fun decodeJoinPayload(json: ByteArray): JoinPayload? = try {
        val root = SyncJson.parseObject(String(json, Charsets.UTF_8))
        val secret = SyncBase64.decodeUrl(root["s"] as? String ?: "")
        val url = root["url"] as? String ?: ""
        if (secret.size != 32 || !isServerUrl(url)) null else JoinPayload(secret, url, root["from"] as? String ?: "")
    } catch (e: Exception) {
        null
    }
}
