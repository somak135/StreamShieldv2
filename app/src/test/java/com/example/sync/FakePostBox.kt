package com.example.sync

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * The post box of SPEC 5, in memory, behind an OkHttp interceptor: spaces, delta batches,
 * snapshot groups, devices and rendezvous. Tests can take a client offline, damage a stored
 * blob, store a batch twice, or put the whole post box back to an older copy ([save] /
 * [restore]: a database that was lost and restored, SPEC 7).
 */
class FakePostBox(private val clock: () -> Long) {

    class Batch(
        val id: Long,
        val device: String,
        val kind: String,
        var blob: String,
        val at: Long,
        val group: String? = null,
        val part: Int = 0,
        val parts: Int = 0,
        val base: Long = 0
    ) {
        fun copy() = Batch(id, device, kind, blob, at, group, part, parts, base)
    }

    class Space(val tokenHash: String) {
        val batches = ArrayList<Batch>()
        var snapshotGroup: String? = null
        val devices = LinkedHashMap<String, LongArray>()

        fun copy(): Space = Space(tokenHash).also { s ->
            batches.mapTo(s.batches) { it.copy() }
            s.snapshotGroup = snapshotGroup
            devices.forEach { (id, times) -> s.devices[id] = times.copyOf() }
        }
    }

    /** The whole post box at one moment ([save]), to [restore] later. */
    class Saved internal constructor(val spaces: Map<String, Space>, val nextId: Long)

    val spaces = HashMap<String, Space>()
    /** Blob characters a space may hold (the real post box: 50 MB); tests make it small to fill it. */
    var spaceLimit = 50_000_000L
    /** One counter for the whole post box: ids are never reused, even when a space is made again (SPEC 5). */
    private var nextId = 1L
    /** False: batch answers leave `last` out, as a post box built before SPEC 7's lost-database rule. */
    var answersLast = true
    /** Set: batch answers give this as `last` (a broken post box), whatever was given out. */
    var lastOverride: Long? = null
    /** Set: this device's batch lists get 503 (a pull that fails after the space was made). */
    var refuseListsFrom: String? = null
    /**
     * True (as the real post box): a snapshot whose `base` is above every batch id stored, in any
     * space, is refused (400 `bad_request`; a base is a device's cursor). False: stored whatever
     * its base, as a post box that does not check it (SPEC 5 does not yet say it must).
     */
    var checksSnapshotBase = true
    private val rendezvous = HashMap<String, String>()
    var requests = 0
        private set
    /** The `after` of every batch list asked for, in order (0: a device reading from the start). */
    val afters: MutableList<Long> = java.util.Collections.synchronizedList(ArrayList())

    /** The highest batch id ever given out (SPEC 5, `last`). */
    val last: Long get() = synchronized(this) { nextId - 1 }

    fun save(): Saved = synchronized(this) { Saved(spaces.mapValues { it.value.copy() }, nextId) }

    /**
     * The post box as it was at [saved]: batches stored since are gone and their ids are given out
     * again, as after a database restored from an older copy (SPEC 7).
     */
    fun restore(saved: Saved) = synchronized(this) {
        spaces.clear()
        saved.spaces.forEach { (id, space) -> spaces[id] = space.copy() }
        nextId = saved.nextId
    }

    /** An OkHttp client for one device; [online] false makes every call fail as with no network. */
    fun client(online: () -> Boolean = { true }): OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        if (!online()) throw IOException("offline")
        handle(chain.request())
    }).build()

    /** Whether a device answered the join code waiting at [rid] (and the new device has not read it yet). */
    fun answered(rid: String): Boolean = synchronized(this) { rendezvous.containsKey(rid) }

    fun deltas(spaceId: String): List<Batch> = synchronized(this) { spaces[spaceId]?.batches?.filter { it.kind == "delta" }.orEmpty() }

    /** Damages a stored blob (one character in the middle). */
    fun damage(spaceId: String, id: Long) = synchronized(this) {
        val b = spaces.getValue(spaceId).batches.first { it.id == id }
        val chars = b.blob.toCharArray()
        val i = chars.size / 2
        chars[i] = if (chars[i] == 'A') 'B' else 'A'
        b.blob = String(chars)
    }

    /** Stores a copy of a delta batch again under a new id (a retried upload). */
    fun duplicate(spaceId: String, id: Long) = synchronized(this) {
        val space = spaces.getValue(spaceId)
        val b = space.batches.first { it.id == id }
        space.batches += Batch(nextId++, b.device, b.kind, b.blob, clock())
    }

    @Synchronized
    private fun handle(request: Request): Response {
        requests++
        val path = request.url.encodedPath
        val method = request.method
        val body = request.body?.let { Buffer().also { buffer -> it.writeTo(buffer) }.readUtf8() }.orEmpty()
        val segments = path.trim('/').split('/')
        try {
            if (path == "/v1/health" && method == "GET") return answer(request, 200, JSONObject().put("ok", true).put("v", 1))
            if (segments.size == 3 && segments[0] == "v1" && segments[1] == "rendezvous") {
                val rid = segments[2]
                return when (method) {
                    "PUT" -> {
                        if (body.length > 4096) return error(request, 413, "too_large")
                        if (rendezvous.containsKey(rid)) return error(request, 409, "exists")
                        val o = JSONObject(body)
                        if (o.optString("pub").isEmpty() || o.optString("blob").isEmpty()) return error(request, 400, "bad_request")
                        rendezvous[rid] = body
                        answer(request, 201, JSONObject().put("ok", true))
                    }
                    "GET" -> rendezvous.remove(rid)?.let { answer(request, 200, JSONObject(it)) } ?: error(request, 404, "not_found")
                    else -> error(request, 405, "method")
                }
            }
            if (segments.size < 3 || segments[0] != "v1" || segments[1] != "spaces") return error(request, 404, "not_found")
            val spaceId = segments[2]
            val token = request.header("Authorization")?.removePrefix("Bearer ")?.takeIf { it.isNotEmpty() }
                ?: return error(request, 401, "unauthorized")
            val device = request.header("X-Device").orEmpty()
            val hash = SyncCrypto.tokenHash(token)
            if (segments.size == 3 && method == "PUT") {
                val existing = spaces[spaceId]
                return when {
                    existing == null -> {
                        spaces[spaceId] = Space(hash).also { touch(it, device) }
                        answer(request, 201, JSONObject().put("ok", true))
                    }
                    existing.tokenHash == hash -> {
                        touch(existing, device)
                        answer(request, 200, JSONObject().put("ok", true))
                    }
                    else -> error(request, 409, "exists")
                }
            }
            val space = spaces[spaceId] ?: return error(request, 404, "no_space")
            if (space.tokenHash != hash) return error(request, 401, "unauthorized")
            touch(space, device)
            val what = segments.getOrNull(3)
            // As the real post box (limits.js MAX_BATCH_BODY): the request body, in bytes, before it is read.
            if (what == "batches" && method == "POST" && body.toByteArray(Charsets.UTF_8).size > MAX_BATCH_BODY) {
                return error(request, 413, "too_large")
            }
            return when {
                what == "batches" && method == "POST" -> postBatch(request, space, device, JSONObject(body))
                what == "batches" && method == "GET" && device == refuseListsFrom -> error(request, 503, "unavailable")
                what == "batches" && method == "GET" -> listBatches(request, space)
                what == "snapshot" && method == "GET" -> snapshot(request, space)
                what == "devices" && method == "GET" -> answer(request, 200, JSONObject().put("devices", JSONArray().apply {
                    space.devices.forEach { (id, times) -> put(JSONObject().put("device", id).put("first", times[0]).put("last", times[1])) }
                }))
                else -> error(request, 404, "not_found")
            }
        } catch (e: org.json.JSONException) {
            return error(request, 400, "bad_request")
        }
    }

    private fun touch(space: Space, device: String) {
        if (device.isEmpty()) return
        val times = space.devices.getOrPut(device) { longArrayOf(clock(), clock()) }
        times[1] = clock()
    }

    private fun postBatch(request: Request, space: Space, device: String, o: JSONObject): Response {
        val kind = o.optString("kind")
        val blob = o.optString("blob")
        if (blob.isEmpty() || (kind != "delta" && kind != "snapshot")) return error(request, 400, "bad_request")
        if (blob.length > 1_500_000) return error(request, 413, "too_large")
        if (kind == "snapshot" && o.optInt("parts") > 4) return error(request, 413, "too_large")
        // As sync/server's postSnapshotPart: never above the largest batch id stored (MAX(id) FROM batches).
        if (kind == "snapshot" && checksSnapshotBase && o.getLong("base") > spaces.values.maxOf { s -> s.batches.maxOfOrNull { it.id } ?: 0L }) {
            return error(request, 400, "bad_request")
        }
        // A snapshot part counts what completing its group would delete (deltas up to its base,
        // other groups), so a full space can still be compacted (SPEC 5).
        val freed = if (kind != "snapshot") 0L else {
            val base = o.getLong("base")
            val group = o.getString("group")
            space.batches.filter { (it.kind == "delta" && it.id <= base) || (it.kind == "snapshot" && it.group != group) }.sumOf { it.blob.length.toLong() }
        }
        if (space.batches.sumOf { it.blob.length.toLong() } - freed + blob.length > spaceLimit) return error(request, 507, "space_full")
        val id = nextId++
        if (kind == "delta") {
            space.batches += Batch(id, device, kind, blob, clock())
        } else {
            val group = o.getString("group")
            val parts = o.getInt("parts")
            val base = o.getLong("base")
            space.batches += Batch(id, device, kind, blob, clock(), group, o.getInt("part"), parts, base)
            val received = space.batches.filter { it.group == group }.map { it.part }.toSet()
            if (received == (0 until parts).toSet()) {
                // Complete: the space's latest snapshot; older deltas and groups go.
                space.snapshotGroup = group
                space.batches.removeAll { (it.kind == "delta" && it.id <= base) || (it.kind == "snapshot" && it.group != group) }
            }
        }
        return answer(request, 200, JSONObject().put("id", id))
    }

    private fun listBatches(request: Request, space: Space): Response {
        val after = request.url.queryParameter("after")?.toLongOrNull() ?: 0L
        afters += after
        val limit = (request.url.queryParameter("limit")?.toIntOrNull() ?: 100).coerceIn(1, 200)
        val deltas = space.batches.filter { it.kind == "delta" }.sortedBy { it.id }
        val after2 = deltas.filter { it.id > after }
        val page = after2.take(limit)
        val root = JSONObject()
            .put("batches", JSONArray().apply {
                page.forEach { put(JSONObject().put("id", it.id).put("device", it.device).put("kind", it.kind).put("blob", it.blob).put("at", it.at)) }
            })
            .put("more", after2.size > limit)
            .put("oldest", deltas.firstOrNull()?.id ?: JSONObject.NULL)
            .put("snapshot", snapshotInfo(space) ?: JSONObject.NULL)
        if (answersLast) root.put("last", lastOverride ?: (nextId - 1))
        return answer(request, 200, root)
    }

    private fun snapshotInfo(space: Space): JSONObject? {
        val group = space.snapshotGroup ?: return null
        val parts = space.batches.filter { it.group == group }
        return JSONObject().put("group", group).put("base", parts.first().base).put("parts", parts.first().parts)
    }

    private fun snapshot(request: Request, space: Space): Response {
        val group = space.snapshotGroup ?: return error(request, 404, "no_snapshot")
        val parts = space.batches.filter { it.group == group }.sortedBy { it.part }
        return answer(request, 200, JSONObject().put("group", group).put("base", parts.first().base).put("parts", JSONArray().apply {
            parts.forEach { put(JSONObject().put("part", it.part).put("device", it.device).put("blob", it.blob)) }
        }))
    }

    private fun answer(request: Request, code: Int, body: JSONObject): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("x")
            .header("Access-Control-Allow-Origin", "*")
            .body(body.toString().toResponseBody("application/json".toMediaType()))
            .build()

    private fun error(request: Request, code: Int, error: String) = answer(request, code, JSONObject().put("error", error))

    companion object {
        /** The longest blob (SPEC 5) and the longest batch request body (the blob plus 1,000). */
        const val MAX_BLOB = 1_500_000
        const val MAX_BATCH_BODY = MAX_BLOB + 1_000
    }
}
