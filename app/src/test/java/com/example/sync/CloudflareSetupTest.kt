package com.example.sync

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.URLDecoder

/**
 * "This is my first device" without a post box: [CloudflareSetup] against a fake of Cloudflare's
 * API (the calls wrangler 4.177 makes): a brand-new account, one that has the post box already,
 * a taken workers.dev name, an email not confirmed, a wrong key or one missing a permission, no
 * connection, and an address that takes a while. The key goes only into the Authorization header.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudflareSetupTest {

    private val key = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-Kk"
    private val modules = CloudflareSetup.MODULE_FILES.map { CloudflareSetup.Module(it, "// $it\nexport default {};\n") }

    /** A fake of the parts of Cloudflare's API the setup uses; its fields say what it holds. */
    inner class FakeCloudflare {
        val accounts = mutableListOf("acc1" to "Somebody's Account")
        val databases = mutableMapOf<String, String>()          // name → uuid
        var subdomain: String? = null
        val takenNames = mutableSetOf<String>()
        var script: Map<String, String>? = null                 // part name → body
        var scriptMetadata: JSONObject? = null
        var schedules: JSONArray? = null
        var enabledOnWorkersDev: JSONObject? = null
        var enableApiDate: String? = null
        /** Path (start) → error answered for it: HTTP status and Cloudflare code. */
        val failures = mutableMapOf<String, Pair<Int, Int>>()
        var offline = false
        val requests = mutableListOf<String>()
        val leaks = mutableListOf<String>()

        private fun ok(result: Any?) = JSONObject().put("success", true).put("errors", JSONArray()).put("messages", JSONArray()).put("result", result ?: JSONObject.NULL)
        private fun error(code: Int, message: String) =
            JSONObject().put("success", false).put("errors", JSONArray().put(JSONObject().put("code", code).put("message", message))).put("result", JSONObject.NULL)

        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            if (offline) throw IOException("offline")
            val path = req.url.encodedPath.removePrefix("/client/v4") + (req.url.encodedQuery?.let { "?$it" } ?: "")
            requests += "${req.method} $path"
            assertEquals("Bearer $key", req.header("Authorization"))
            val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            if (key in req.url.toString() || key in body) leaks += path
            val (status, json) = handle(req.method, path, body, req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("x")
                .body(json.toString().toResponseBody("application/json".toMediaType())).build()
        }).build()

        private fun handle(method: String, path: String, body: String, req: okhttp3.Request): Pair<Int, JSONObject> {
            failures.entries.firstOrNull { path.startsWith(it.key) }?.let { (_, f) ->
                return f.first to error(f.second, "failure ${f.second}")
            }
            val acc = "/accounts/acc1"
            return when {
                method == "GET" && path.startsWith("/accounts?") ->
                    200 to ok(JSONArray().apply { accounts.forEach { (id, name) -> put(JSONObject().put("id", id).put("name", name)) } })
                method == "GET" && path.startsWith("$acc/d1/database?") -> {
                    val name = URLDecoder.decode(Regex("name=([^&]*)").find(path)!!.groupValues[1], "UTF-8")
                    200 to ok(JSONArray().apply { databases[name]?.let { put(JSONObject().put("uuid", it).put("name", name)) } })
                }
                method == "POST" && path == "$acc/d1/database" -> {
                    val name = JSONObject(body).getString("name")
                    val uuid = "uuid-${databases.size + 1}"
                    databases[name] = uuid
                    200 to ok(JSONObject().put("uuid", uuid).put("name", name))
                }
                method == "PUT" && path == "$acc/workers/scripts/streamshield-sync?excludeScript=true" -> {
                    script = parts(req, body)
                    scriptMetadata = JSONObject(script!!.getValue("metadata"))
                    200 to ok(JSONObject().put("id", "streamshield-sync"))
                }
                // As Cloudflare answered a new account (December 2026): no cron without a subdomain.
                method == "PUT" && path == "$acc/workers/scripts/streamshield-sync/schedules" && subdomain == null ->
                    403 to error(10063, "You need a workers.dev subdomain in order to proceed. Please go to the dashboard and open the Workers menu.")
                method == "PUT" && path == "$acc/workers/scripts/streamshield-sync/schedules" -> {
                    schedules = JSONArray(body)
                    200 to ok(JSONObject().put("schedules", schedules))
                }
                method == "GET" && path == "$acc/workers/subdomain" ->
                    subdomain?.let { 200 to ok(JSONObject().put("subdomain", it)) } ?: (404 to error(10007, "This account has no workers.dev subdomain"))
                method == "PUT" && path == "$acc/workers/subdomain" -> {
                    val name = JSONObject(body).getString("subdomain")
                    if (name in takenNames) 409 to error(10031, "taken")
                    else {
                        subdomain = name
                        200 to ok(JSONObject().put("subdomain", name))
                    }
                }
                method == "POST" && path == "$acc/workers/scripts/streamshield-sync/subdomain" -> {
                    enabledOnWorkersDev = JSONObject(body)
                    enableApiDate = req.header("Cloudflare-Workers-Script-Api-Date")
                    200 to ok(JSONObject().put("enabled", true))
                }
                else -> 404 to error(7003, "no route $method $path")
            }
        }

        /** The multipart form's parts: name → body (and each module's content type is checked). */
        private fun parts(req: okhttp3.Request, body: String): Map<String, String> {
            val type = req.body!!.contentType()!!
            assertEquals("multipart", type.type)
            val boundary = type.parameter("boundary")!!
            return body.split("--$boundary").drop(1).dropLast(1).associate { part ->
                val (head, content) = part.trimStart('\r', '\n').split("\r\n\r\n", limit = 2)
                val name = Regex("name=\"([^\"]+)\"").find(head)!!.groupValues[1]
                if (name != "metadata") {
                    assertTrue(head, head.contains("filename=\"$name\""))
                    assertTrue(head, head.contains("Content-Type: application/javascript+module"))
                }
                name to content.removeSuffix("\r\n")
            }
        }
    }

    private val cf = FakeCloudflare()
    private val healthChecks = mutableListOf<String>()
    private var answersAfter = 0
    private val steps = mutableListOf<CloudflareSetup.Step>()

    private fun setup(waitMs: Long = 20_000L) = CloudflareSetup(
        http = cf.client,
        modules = modules,
        sleep = {},
        reachable = { url -> healthChecks += url; healthChecks.size > answersAfter },
        waitForAddressMs = waitMs,
        checkEveryMs = 5_000L
    )

    private fun failsWith(reason: CloudflareSetupException.Reason, message: String? = null, block: () -> Unit): CloudflareSetupException {
        try {
            block()
        } catch (e: CloudflareSetupException) {
            assertEquals(reason, e.reason)
            // The plain words first, then where it stopped ("(While …)").
            if (message != null) assertTrue(e.message, e.message!!.startsWith(message))
            assertFalse("the key in a message", e.message!!.contains(key) || e.detail.contains(key))
            assertFalse("the account id in a message", e.message!!.contains("acc1"))
            return e
        }
        fail("expected $reason")
        throw AssertionError()
    }

    @Test
    fun `a brand-new account - database, the post box with its binding and modules, its schedule, a new address, turned on`() {
        answersAfter = 2
        val result = setup().run("  $key\n") { steps += it }

        assertEquals(mapOf("streamshield-sync" to "uuid-1"), cf.databases)
        val metadata = cf.scriptMetadata!!
        assertEquals("index.js", metadata.getString("main_module"))
        assertEquals(CloudflareSetup.COMPATIBILITY_DATE, metadata.getString("compatibility_date"))
        val binding = metadata.getJSONArray("bindings").getJSONObject(0)
        assertEquals("DB", binding.getString("name"))
        assertEquals("d1", binding.getString("type"))
        assertEquals("uuid-1", binding.getString("database_id"))
        assertEquals(listOf("metadata") + CloudflareSetup.MODULE_FILES, cf.script!!.keys.toList())
        CloudflareSetup.MODULE_FILES.forEach { assertEquals("// $it\nexport default {};\n", cf.script!![it]) }
        assertEquals("[{\"cron\":\"17 3 * * *\"}]", cf.schedules.toString())
        assertTrue(cf.subdomain!!, Regex("ss-[a-z0-9]{8}").matches(cf.subdomain!!))
        assertEquals(true, cf.enabledOnWorkersDev!!.getBoolean("enabled"))
        assertEquals(false, cf.enabledOnWorkersDev!!.getBoolean("previews_enabled"))
        assertEquals("2025-08-01", cf.enableApiDate)

        val url = "https://streamshield-sync.${cf.subdomain}.workers.dev"
        assertEquals(CloudflareSetup.Result(url, "Somebody's Account", reachable = true, newDatabase = true), result)
        assertEquals(listOf(url, url, url), healthChecks)
        assertEquals(CloudflareSetup.Step.values().toList(), steps)
        assertEquals(emptyList<String>(), cf.leaks)
        // The account's address before the schedule (Cloudflare refuses a cron without one).
        val order = cf.requests.map { it.substringBefore('?') }
        assertTrue(order.toString(), order.indexOf("PUT /accounts/acc1/workers/subdomain") < order.indexOf("PUT /accounts/acc1/workers/scripts/streamshield-sync/schedules"))
    }

    @Test
    fun `run again on an account that has it - the database and address are kept, the post box updated`() {
        cf.databases["streamshield-sync"] = "uuid-old"
        cf.databases["something-else"] = "uuid-other"
        cf.subdomain = "somebody"
        val result = setup().run(key)
        assertEquals("https://streamshield-sync.somebody.workers.dev", result.url)
        assertFalse(result.newDatabase)
        assertEquals("uuid-old", cf.scriptMetadata!!.getJSONArray("bindings").getJSONObject(0).getString("database_id"))
        assertEquals(2, cf.databases.size)
        assertTrue(cf.requests.none { it.startsWith("POST /accounts/acc1/d1/database") || it.startsWith("PUT /accounts/acc1/workers/subdomain") })
    }

    @Test
    fun `a workers dev name someone has is skipped for another random one`() {
        val first = CloudflareSetup(cf.client, modules).randomSubdomain()
        assertTrue(Regex("ss-[a-z0-9]{8}").matches(first))
        // Every name the setup tries first is taken once: it tries again.
        var tries = 0
        val takingSetup = CloudflareSetup(
            http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.method == "PUT" && req.url.encodedPath.endsWith("/workers/subdomain") && tries++ == 0) {
                    cf.takenNames += JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).getString("subdomain")
                }
                chain.proceed(req)
            }).addInterceptor(cf.client.interceptors.first()).build(),
            modules = modules, sleep = {}, reachable = { true }
        )
        val result = takingSetup.run(key)
        assertEquals(1, cf.takenNames.size)
        assertFalse(cf.subdomain in cf.takenNames)
        assertTrue(result.url.contains(cf.subdomain!!))
    }

    @Test
    fun `an email not confirmed yet - said in plain words`() {
        cf.failures["/accounts/acc1/workers/scripts/streamshield-sync?"] = 403 to 10034
        val e = failsWith(CloudflareSetupException.Reason.CONFIRM_EMAIL, CloudflareSetup.CONFIRM_EMAIL_FIRST) { setup().run(key) }
        // Where it stopped and Cloudflare's answer, for the person to say and for the log.
        assertEquals("PUT workers/scripts/streamshield-sync: HTTP 403, code 10034 failure 10034", e.detail)
        assertTrue(e.message, e.message!!.endsWith("(While putting the post box online: PUT workers/scripts/streamshield-sync: HTTP 403, code 10034 failure 10034.)"))
    }

    @Test
    fun `a wrong or deleted key is refused at the first call`() {
        cf.failures["/accounts?"] = 401 to 9109
        failsWith(CloudflareSetupException.Reason.KEY_REFUSED, CloudflareSetup.KEY_REFUSED) { setup().run(key) }
        cf.failures["/accounts?"] = 400 to 6003
        failsWith(CloudflareSetupException.Reason.KEY_REFUSED) { setup().run(key) }
        assertEquals(2, cf.requests.size)
    }

    @Test
    fun `a key without the D1 or Workers permission says which to make`() {
        cf.failures["/accounts/acc1/d1/"] = 403 to 10000
        failsWith(CloudflareSetupException.Reason.MISSING_PERMISSION, CloudflareSetup.MISSING_PERMISSION) { setup().run(key) }
        cf.failures.clear()
        cf.failures["/accounts/acc1/workers/scripts/streamshield-sync/schedules"] = 403 to 10000
        failsWith(CloudflareSetupException.Reason.MISSING_PERMISSION) { setup().run(key) }
    }

    @Test
    fun `a key that reaches no account`() {
        cf.accounts.clear()
        failsWith(CloudflareSetupException.Reason.MISSING_PERMISSION, CloudflareSetup.NO_ACCOUNT) { setup().run(key) }
    }

    @Test
    fun `other refusals name Cloudflare's own words and code, never the key`() {
        cf.failures["/accounts/acc1/workers/scripts/streamshield-sync/subdomain"] = 500 to 10013
        failsWith(CloudflareSetupException.Reason.OTHER, "Cloudflare refused: failure 10013 (code 10013). Try again.") { setup().run(key) }
        cf.failures.clear()
        cf.failures["/accounts/acc1/d1/database?"] = 429 to 971
        failsWith(CloudflareSetupException.Reason.BUSY, CloudflareSetup.CLOUDFLARE_BUSY) { setup().run(key) }
    }

    @Test
    fun `no connection`() {
        cf.offline = true
        failsWith(CloudflareSetupException.Reason.NO_CONNECTION, CloudflareSetup.NO_CONNECTION) { setup().run(key) }
    }

    @Test
    fun `something that is not a key is refused without asking Cloudflare`() {
        for (text in listOf("", "   ", "hello", "https://dash.cloudflare.com/profile/api-tokens", "two words here and there and more")) {
            failsWith(CloudflareSetupException.Reason.KEY_REFUSED, CloudflareSetup.NOT_A_KEY) { setup().run(text) }
        }
        assertEquals(emptyList<String>(), cf.requests)
        assertTrue(CloudflareSetup.looksLikeKey(key))
    }

    @Test
    fun `a new address that does not answer within the wait - the post box is there all the same`() {
        answersAfter = 100
        val result = setup(waitMs = 20_000L).run(key)
        assertFalse(result.reachable)
        assertEquals(5, healthChecks.size)   // at once, then every 5 s for 20 s
        assertTrue(cf.enabledOnWorkersDev != null)
    }

    @Test
    fun `Cloudflare's page for the key has the permissions filled in`() {
        val page = CloudflareSetup.TOKEN_PAGE
        assertTrue(page.startsWith("https://dash.cloudflare.com/profile/api-tokens?"))
        val params = page.substringAfter('?').split('&').associate { p ->
            p.substringBefore('=') to URLDecoder.decode(p.substringAfter('='), "UTF-8")
        }
        val keys = JSONArray(params.getValue("permissionGroupKeys"))
        val wanted = (0 until keys.length()).map { keys.getJSONObject(it).let { k -> k.getString("key") to k.getString("type") } }.toSet()
        assertEquals(setOf("workers_scripts" to "edit", "d1" to "edit", "account_settings" to "read"), wanted)
        assertEquals("*", params["accountId"])
        assertEquals("all", params["zoneId"])
        assertEquals("StreamShield post box", params["name"])
        assertFalse(page.contains(' '))
    }

    @Test
    fun `Cloudflare wants its Workers page opened first - said, and the same key can be tried again`() {
        cf.failures["/accounts/acc1/workers/subdomain"] = 403 to 10063
        val e = failsWith(CloudflareSetupException.Reason.OPEN_WORKERS_PAGE, CloudflareSetup.OPEN_WORKERS_PAGE_FIRST) { setup().run(key) }
        assertTrue(e.keyStillGood)
        assertTrue(e.message, e.message!!.contains("(While giving it a web address: "))
        assertFalse(CloudflareSetupException(CloudflareSetupException.Reason.KEY_REFUSED, "x").keyStillGood)
        assertFalse(CloudflareSetupException(CloudflareSetupException.Reason.MISSING_PERMISSION, "x").keyStillGood)
    }
}
