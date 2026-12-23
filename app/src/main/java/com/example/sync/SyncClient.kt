package com.example.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** The post box answered with an error (`{"error": code}`, SPEC 5). */
class SyncHttpException(val status: Int, val code: String) : IOException("post box answered $status $code")

/**
 * The post box HTTP API (SPEC 5). Blocking calls: run them off the main thread. Network
 * failures throw [IOException], error answers [SyncHttpException]. Nothing secret is logged.
 *
 * Request bodies are written with [SyncJson], not org.json: Android's org.json writes '/' as
 * '\/', and a sealed blob (standard base64) has about one '/' in 64 characters, so a blob near
 * the 1,500,000-character limit made a body over the post box's 1,501,000-byte limit (413).
 */
class SyncClient(serverUrl: String, private val http: OkHttpClient) {
    private val base = serverUrl.trimEnd('/')

    /** Who is asking: the space and its token, and this device. */
    class Auth(val spaceId: String, val authToken: String, val deviceId: String) {
        override fun toString() = "Auth(spaceId=$spaceId)"
    }

    class BatchInfo(val id: Long, val device: String, val kind: String, val blob: String, val at: Long)
    class SnapshotInfo(val group: String, val base: Long, val parts: Int)
    /**
     * One answer of `GET batches`. [last] is the highest batch id the post box has ever given
     * out (SPEC 5), or null from a post box that does not say it (built before SPEC 7's "lost
     * database" rule) or says something that is not a number.
     */
    class BatchPage(val batches: List<BatchInfo>, val more: Boolean, val oldest: Long?, val snapshot: SnapshotInfo?, val last: Long? = null)
    class SnapshotPart(val part: Int, val device: String, val blob: String)
    class Snapshot(val group: String, val base: Long, val parts: List<SnapshotPart>)
    class DeviceInfo(val device: String, val first: Long, val last: Long)
    class Rendezvous(val pub: String, val blob: String)

    fun health(): Boolean = runCatching { JSONObject(call("GET", "/v1/health", null, null).second).optBoolean("ok") }.getOrDefault(false)

    /** Creates the space; true if it was new (201), false if it existed with this token (200). */
    fun createSpace(auth: Auth): Boolean = call("PUT", "/v1/spaces/${auth.spaceId}", auth, emptyMap()).first == 201

    /** Stores a delta batch; returns its id. */
    fun postDelta(auth: Auth, blob: String): Long =
        JSONObject(call("POST", "/v1/spaces/${auth.spaceId}/batches", auth, linkedMapOf("kind" to SyncCodec.KIND_DELTA, "blob" to blob)).second)
            .getLong("id")

    /** Stores one part of a snapshot group; returns its id. */
    fun postSnapshotPart(auth: Auth, blob: String, group: String, part: Int, parts: Int, base: Long): Long {
        val body = linkedMapOf("kind" to SyncCodec.KIND_SNAPSHOT, "blob" to blob, "group" to group, "part" to part, "parts" to parts, "base" to base)
        return JSONObject(call("POST", "/v1/spaces/${auth.spaceId}/batches", auth, body).second).getLong("id")
    }

    fun batches(auth: Auth, after: Long, limit: Int): BatchPage {
        val root = JSONObject(call("GET", "/v1/spaces/${auth.spaceId}/batches?after=$after&limit=$limit", auth, null).second)
        val list = root.optJSONArray("batches") ?: JSONArray()
        val batches = (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            BatchInfo(o.optLong("id"), o.optString("device"), o.optString("kind", SyncCodec.KIND_DELTA), o.optString("blob"), o.optLong("at"))
        }
        val snapshot = root.optJSONObject("snapshot")?.let { SnapshotInfo(it.optString("group"), it.optLong("base"), it.optInt("parts")) }
        val oldest = if (root.isNull("oldest")) null else root.optLong("oldest")
        // Not optLong: a missing or broken value must not read as 0, which would start everything again.
        val last = (root.opt("last") as? Number)?.toLong()
        return BatchPage(batches, root.optBoolean("more"), oldest, snapshot, last)
    }

    /** The latest complete snapshot, or null if there is none. */
    fun snapshot(auth: Auth): Snapshot? {
        val text = try {
            call("GET", "/v1/spaces/${auth.spaceId}/snapshot", auth, null).second
        } catch (e: SyncHttpException) {
            if (e.status == 404 && e.code == "no_snapshot") return null
            throw e
        }
        val root = JSONObject(text)
        val list = root.optJSONArray("parts") ?: JSONArray()
        val parts = (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            SnapshotPart(o.optInt("part"), o.optString("device"), o.optString("blob"))
        }
        return Snapshot(root.optString("group"), root.optLong("base"), parts)
    }

    fun devices(auth: Auth): List<DeviceInfo> {
        val list = JSONObject(call("GET", "/v1/spaces/${auth.spaceId}/devices", auth, null).second).optJSONArray("devices") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            DeviceInfo(o.optString("device"), o.optLong("first"), o.optLong("last"))
        }
    }

    fun putRendezvous(rid: String, pub: String, blob: String) {
        call("PUT", "/v1/rendezvous/$rid", null, linkedMapOf("pub" to pub, "blob" to blob))
    }

    /** The rendezvous body once it is there, else null (404 `not_found`). */
    fun getRendezvous(rid: String): Rendezvous? {
        val text = try {
            call("GET", "/v1/rendezvous/$rid", null, null).second
        } catch (e: SyncHttpException) {
            if (e.status == 404) return null
            throw e
        }
        val root = JSONObject(text)
        return Rendezvous(root.optString("pub"), root.optString("blob"))
    }

    /** One request; returns (status, body) for 2xx, throws otherwise. */
    private fun call(method: String, path: String, auth: Auth?, body: Map<String, Any?>?): Pair<Int, String> {
        val builder = Request.Builder().url(base + path)
        if (auth != null) {
            builder.header("Authorization", "Bearer ${auth.authToken}")
            builder.header("X-Device", auth.deviceId)
        }
        val requestBody = body?.let { SyncJson.write(it) }?.toRequestBody(JSON)
        builder.method(method, requestBody ?: if (method == "PUT" || method == "POST") ByteArray(0).toRequestBody(JSON) else null)
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val code = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty().ifEmpty { "http_${response.code}" }
                throw SyncHttpException(response.code, code)
            }
            return response.code to text
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
