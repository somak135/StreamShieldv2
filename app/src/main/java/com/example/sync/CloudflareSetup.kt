package com.example.sync

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Setting up a post box failed; [message] is in plain words for the screen (never the key).
 * [detail]: which call Cloudflare refused and how ("PUT workers/subdomain: HTTP 403, code 10000
 * Authentication error"), for the screen's last line and the log; never the key either.
 */
class CloudflareSetupException(val reason: Reason, message: String, cause: Throwable? = null, val detail: String = "") : IOException(message, cause) {
    enum class Reason { NO_CONNECTION, KEY_REFUSED, MISSING_PERMISSION, CONFIRM_EMAIL, OPEN_WORKERS_PAGE, BUSY, OTHER }

    /** Whether the same key can be tried again (the person fixes something on Cloudflare's side). */
    val keyStillGood: Boolean get() = reason != Reason.KEY_REFUSED && reason != Reason.MISSING_PERMISSION
}

/**
 * "This is my first device" without a post box (Settings → Sync): makes a post box in the
 * person's own Cloudflare account, with an API token ("key") they create on Cloudflare's page
 * ([TOKEN_PAGE], the permissions filled in) and paste into the app. StreamShield runs no server
 * of its own and builds no post box address in (other people use the app; each person's devices
 * sync through their own post box). Through Cloudflare's REST API, as wrangler 4.177 does:
 *
 * 1. the account (`GET /accounts`; the key's first account);
 * 2. the D1 database [NAME] (found by name, else made). The Worker makes its own tables on its
 *    first request (sync/server/src/schema.js), so nothing else is done to the database;
 * 3. the Worker [NAME] (multipart upload of the post box's modules, kept in assets/postbox
 *    equal to sync/server/src, with its D1 binding `DB`), its daily clean-up ([CRON]);
 * 4. the account's workers.dev subdomain (made with a random name when it has none; the address
 *    is then `https://streamshield-sync.<subdomain>.workers.dev`) and the Worker turned on there;
 * 5. the address answering `/v1/health`: a new subdomain can take a few minutes.
 *
 * Running it again (a second phone, after an app update) finds the database and updates the
 * Worker: the libraries in it stay. The key is used only for these calls: it is never stored
 * or logged, and afterwards the person can delete it on Cloudflare. Blocking: run it off the
 * main thread.
 */
class CloudflareSetup(
    private val http: OkHttpClient,
    /** The post box's modules, the first one its main module ([assetModules]). */
    private val modules: List<Module>,
    private val api: String = API,
    private val random: SecureRandom = SecureRandom(),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    /** Whether a post box answers at the address ([SyncClient.health]). */
    private val reachable: (String) -> Boolean = { url -> SyncClient(url, http).health() },
    /** How long to wait for a new address to answer before giving up for now. */
    private val waitForAddressMs: Long = 5 * 60_000L,
    private val checkEveryMs: Long = 5_000L,
    /** One line per stopped setup (never the key); the app's log by default. */
    private val log: (String) -> Unit = { line -> runCatching { android.util.Log.i("StreamShield", line) } }
) {
    /** One file of the post box (an ES module). */
    class Module(val name: String, val content: String)

    /** Where the setup is, for the screen. */
    enum class Step(val words: String, val where: String) {
        CHECKING_KEY("Checking the key…", "checking the key"),
        DATABASE("Making the post box's database…", "making the database"),
        UPLOADING("Putting the post box online…", "putting the post box online"),
        ADDRESS("Giving it a web address…", "giving it a web address"),
        WAITING("Waiting for the new address to work (this can take a few minutes)…", "waiting for the address")
    }

    /**
     * The post box is there. [reachable] false: its address did not answer within the wait (a new
     * workers.dev address can take longer); it is right all the same and will answer soon.
     */
    data class Result(val url: String, val accountName: String, val reachable: Boolean, val newDatabase: Boolean)

    fun run(key: String, progress: (Step) -> Unit = {}): Result {
        val token = key.trim()
        if (!looksLikeKey(token)) throw CloudflareSetupException(CloudflareSetupException.Reason.KEY_REFUSED, NOT_A_KEY)
        var step = Step.CHECKING_KEY
        try {
            return run(Calls(token)) { s ->
                step = s
                progress(s)
            }
        } catch (e: CloudflareSetupException) {
            // Which step and which call, with Cloudflare's code: the person can say it, the log
            // keeps it (never the key: it is only in the Authorization header).
            val where = "${step.where}" + (if (e.detail.isNotBlank()) ": ${e.detail}" else "")
            log("Post box setup stopped while $where (${e.reason})")
            throw CloudflareSetupException(e.reason, "${e.message} (While $where.)", e, e.detail)
        }
    }

    private fun run(calls: Calls, progress: (Step) -> Unit): Result {
        progress(Step.CHECKING_KEY)
        val accounts = calls.get("/accounts?per_page=50", checkingKey = true).optJSONArray("result") ?: JSONArray()
        val account = accounts.optJSONObject(0)
            ?: throw CloudflareSetupException(CloudflareSetupException.Reason.MISSING_PERMISSION, NO_ACCOUNT)
        val accountId = account.optString("id")
        val accountName = account.optString("name")
        val base = "/accounts/$accountId"

        progress(Step.DATABASE)
        val found = calls.get("$base/d1/database?name=$NAME&per_page=100").optJSONArray("result") ?: JSONArray()
        val existing = (0 until found.length()).mapNotNull { found.optJSONObject(it) }.firstOrNull { it.optString("name") == NAME }
        val databaseId = existing?.optString("uuid")?.takeIf { it.isNotBlank() }
            ?: calls.send("POST", "$base/d1/database", JSONObject().put("name", NAME).toString().toRequestBody(JSON))
                .optJSONObject("result")?.optString("uuid")?.takeIf { it.isNotBlank() }
            ?: throw CloudflareSetupException(CloudflareSetupException.Reason.OTHER, "Cloudflare did not say which database it made. Try again.")

        progress(Step.UPLOADING)
        val metadata = JSONObject()
            .put("main_module", modules.first().name)
            .put("compatibility_date", COMPATIBILITY_DATE)
            .put("bindings", JSONArray().put(JSONObject().put("name", BINDING).put("type", "d1").put("database_id", databaseId)))
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("metadata", metadata.toString())
        for (m in modules) form.addFormDataPart(m.name, m.name, m.content.toRequestBody(MODULE))
        calls.send("PUT", "$base/workers/scripts/$NAME?excludeScript=true", form.build())

        // The account's workers.dev subdomain before the schedule: Cloudflare refuses a cron on an
        // account without one (code 10063, found with a new account, December 2026).
        progress(Step.ADDRESS)
        val subdomain = accountSubdomain(calls, base)
        calls.send(
            "POST", "$base/workers/scripts/$NAME/subdomain",
            JSONObject().put("enabled", true).put("previews_enabled", false).toString().toRequestBody(JSON),
            mapOf("Cloudflare-Workers-Script-Api-Date" to "2025-08-01")
        )
        calls.send("PUT", "$base/workers/scripts/$NAME/schedules", JSONArray().put(JSONObject().put("cron", CRON)).toString().toRequestBody(JSON))
        val url = "https://$NAME.$subdomain.workers.dev"

        progress(Step.WAITING)
        val until = waitForAddressMs
        var waited = 0L
        var ok = reachable(url)
        while (!ok && waited < until) {
            sleep(checkEveryMs)
            waited += checkEveryMs
            ok = reachable(url)
        }
        return Result(url, accountName, ok, newDatabase = existing == null)
    }

    /** The account's workers.dev subdomain; made with a random name when it has none. */
    private fun accountSubdomain(calls: Calls, base: String): String {
        try {
            calls.get("$base/workers/subdomain").optJSONObject("result")?.optString("subdomain")?.takeIf { it.isNotBlank() }?.let { return it }
        } catch (e: CloudflareApiException) {
            if (NO_SUBDOMAIN !in e.codes) throw e.plain(checkingKey = false)
        }
        repeat(5) {
            val name = randomSubdomain()
            try {
                return calls.send("PUT", "$base/workers/subdomain", JSONObject().put("subdomain", name).toString().toRequestBody(JSON))
                    .optJSONObject("result")?.optString("subdomain")?.takeIf { it.isNotBlank() } ?: name
            } catch (e: CloudflareApiException) {
                if (SUBDOMAIN_TAKEN !in e.codes) throw e.plain(checkingKey = false)
            }
        }
        throw CloudflareSetupException(CloudflareSetupException.Reason.OTHER, "Cloudflare did not give the account a web address. Try again.")
    }

    /** "ss-" and 8 random letters and digits: a workers.dev name nobody is likely to have. */
    internal fun randomSubdomain(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return "ss-" + (1..8).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    /** An answer of Cloudflare's API that was not a success: its HTTP status and error codes. */
    private class CloudflareApiException(val call: String, val status: Int, val codes: Set<Int>, val firstMessage: String) : IOException("Cloudflare API $status $codes") {
        /** "PUT workers/subdomain: HTTP 403, code 10000 Authentication error" (no ids, no key). */
        val detail: String
            get() = "$call: HTTP $status" + (codes.firstOrNull()?.let { ", code $it" } ?: "") +
                (firstMessage.takeIf { it.isNotBlank() }?.let { " " + it.take(120) } ?: "")

        fun plain(checkingKey: Boolean): CloudflareSetupException = plainOf(checkingKey).let {
            CloudflareSetupException(it.reason, it.message ?: "", this, detail)
        }

        private fun plainOf(checkingKey: Boolean): CloudflareSetupException = when {
            CONFIRM_EMAIL in codes -> CloudflareSetupException(CloudflareSetupException.Reason.CONFIRM_EMAIL, CONFIRM_EMAIL_FIRST)
            NEEDS_SUBDOMAIN in codes -> CloudflareSetupException(CloudflareSetupException.Reason.OPEN_WORKERS_PAGE, OPEN_WORKERS_PAGE_FIRST)
            status == 429 -> CloudflareSetupException(CloudflareSetupException.Reason.BUSY, CLOUDFLARE_BUSY)
            // The first call refused: the key itself is wrong (mistyped, deleted, expired).
            checkingKey && (status == 400 || status == 401 || status == 403) ->
                CloudflareSetupException(CloudflareSetupException.Reason.KEY_REFUSED, KEY_REFUSED)
            status == 401 -> CloudflareSetupException(CloudflareSetupException.Reason.KEY_REFUSED, KEY_REFUSED)
            status == 403 || AUTHENTICATION_ERROR in codes ->
                CloudflareSetupException(CloudflareSetupException.Reason.MISSING_PERMISSION, MISSING_PERMISSION)
            else -> CloudflareSetupException(
                CloudflareSetupException.Reason.OTHER,
                "Cloudflare refused" + (firstMessage.takeIf { it.isNotBlank() }?.let { ": ${it.take(160)}" } ?: "") +
                    (codes.firstOrNull()?.let { " (code $it)" } ?: " (HTTP $status)") + ". Try again."
            )
        }
    }

    /** Calls with the key. The key goes only into the Authorization header. */
    private inner class Calls(private val token: String) {
        fun get(path: String, checkingKey: Boolean = false): JSONObject = send("GET", path, null, checkingKey = checkingKey)

        fun send(method: String, path: String, body: RequestBody?, headers: Map<String, String> = emptyMap(), checkingKey: Boolean = false): JSONObject {
            val request = Request.Builder()
                .url(api + path)
                .method(method, body)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            val response = try {
                http.newCall(request).execute()
            } catch (e: IOException) {
                throw CloudflareSetupException(CloudflareSetupException.Reason.NO_CONNECTION, NO_CONNECTION, e)
            }
            response.use {
                val text = try {
                    it.body?.string().orEmpty()
                } catch (e: IOException) {
                    throw CloudflareSetupException(CloudflareSetupException.Reason.NO_CONNECTION, NO_CONNECTION, e)
                }
                val json = runCatching { JSONObject(text) }.getOrNull()
                if (it.isSuccessful && json != null && json.optBoolean("success", true)) return json
                val errors = json?.optJSONArray("errors") ?: JSONArray()
                val codes = (0 until errors.length()).mapNotNull { i -> errors.optJSONObject(i)?.optInt("code")?.takeIf { c -> c != 0 } }.toSet()
                val message = errors.optJSONObject(0)?.optString("message").orEmpty()
                // The call without the account id and the query: "PUT workers/scripts/streamshield-sync".
                val call = method + " " + path.substringBefore('?').replace(Regex("^/accounts/[^/]+/?"), "").ifBlank { "accounts" }
                val error = CloudflareApiException(call, it.code, codes, message)
                // The subdomain calls handle their own codes ("none yet", "taken").
                if (path.endsWith("/workers/subdomain")) throw error
                throw error.plain(checkingKey)
            }
        }
    }

    companion object {
        const val API = "https://api.cloudflare.com/client/v4"
        /** The Worker's and the database's name (as in sync/server/wrangler.toml). */
        const val NAME = "streamshield-sync"
        const val BINDING = "DB"
        /** Must match sync/server/wrangler.toml (PostBoxBundleTest checks both). */
        const val COMPATIBILITY_DATE = "2026-12-01"
        const val CRON = "17 3 * * *"
        /** The post box's modules in assets/postbox, main module first (equal to sync/server/src). */
        val MODULE_FILES = listOf("index.js", "address.js", "limits.js", "schema.js", "migrations.js")

        /**
         * Cloudflare's page for a new API token with the permissions filled in (Cloudflare's
         * documented template link): Workers Scripts Edit (the Worker, its schedule and its
         * workers.dev address) and D1 Edit (the database); Account Settings Read is harmless and
         * part of Cloudflare's own Workers template. Opened in the phone's browser.
         */
        val TOKEN_PAGE: String = run {
            // Written out (not org.json): this runs when the class loads, also in plain JVM tests.
            val keys = """[{"key":"workers_scripts","type":"edit"},{"key":"d1","type":"edit"},{"key":"account_settings","type":"read"}]"""
            fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
            "https://dash.cloudflare.com/profile/api-tokens?permissionGroupKeys=${enc(keys)}" +
                "&accountId=${enc("*")}&zoneId=all&name=${enc("StreamShield post box")}"
        }

        /** Where the person deletes the key afterwards. */
        const val TOKENS_PAGE = "https://dash.cloudflare.com/profile/api-tokens"

        private val JSON = "application/json".toMediaType()
        private val MODULE = "application/javascript+module".toMediaType()

        /** Cloudflare's error codes used here. */
        private const val NO_SUBDOMAIN = 10007
        private const val SUBDOMAIN_TAKEN = 10031
        private const val CONFIRM_EMAIL = 10034
        /** "You need a workers.dev subdomain in order to proceed. Please go to the dashboard and open the Workers menu." */
        private const val NEEDS_SUBDOMAIN = 10063
        private const val AUTHENTICATION_ERROR = 10000

        /** A Cloudflare API token: one word of letters, digits and a few signs (today 40 characters). */
        fun looksLikeKey(text: String): Boolean = Regex("[A-Za-z0-9_\\-.]{20,200}").matches(text.trim())

        const val NOT_A_KEY = "That isn't a Cloudflare key. On Cloudflare's page, tap Copy next to the key, then Paste the key here."
        const val NO_CONNECTION = "No connection to Cloudflare. Check the internet connection and try again."
        const val KEY_REFUSED = "Cloudflare did not accept this key. Make a new one with Open Cloudflare and paste it."
        const val MISSING_PERMISSION =
            "This key is missing a permission StreamShield needs. Make a new one with Open Cloudflare: its page fills them in."
        const val NO_ACCOUNT = "This key can't reach a Cloudflare account. Make a new one with Open Cloudflare and paste it."
        const val CONFIRM_EMAIL_FIRST =
            "Cloudflare wants you to confirm your email first: tap the link in the email Cloudflare sent you, then paste the key again."
        const val CLOUDFLARE_BUSY = "Cloudflare is busy. Try again in a minute."
        const val OPEN_WORKERS_PAGE_FIRST =
            "Cloudflare wants you to open its Workers page once: tap Open the Workers page, then come back and tap Try again."

        /** Cloudflare's Workers page; opening it once gives a new account its workers.dev subdomain. */
        const val WORKERS_PAGE = "https://dash.cloudflare.com/?to=/:account/workers-and-pages"

        /** The post box's modules from the app's assets (assets/postbox). */
        fun assetModules(context: Context): List<Module> = MODULE_FILES.map { name ->
            Module(name, context.assets.open("postbox/$name").bufferedReader().use { it.readText() })
        }
    }
}
