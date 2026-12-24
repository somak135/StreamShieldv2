package com.example.sync

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * The phone's DNS, then Cloudflare's DNS over HTTPS when the phone cannot find a name. Found with
 * a new post box (December 2026): its workers.dev address was looked up seconds after Cloudflare
 * made it, before it was published; Android then remembered "no such name" for as long as
 * workers.dev's DNS says (up to 30 minutes), while the post box answered everywhere else.
 * Cloudflare's resolver gives the address as soon as it exists.
 *
 * Used only for sync's own calls (the post box, Cloudflare's API during setup) and only after the
 * phone's lookup failed, so it tells Cloudflare only names the phone could not find: a post box
 * there runs on Cloudflare anyway. Offline, both fail as before.
 */
class FallbackDns(
    private val system: Dns = Dns.SYSTEM,
    /** Asks the DNS-over-HTTPS service (JSON API); resolves that service with the phone's DNS. */
    private val doh: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val endpoint: String = ENDPOINT
) : Dns {

    override fun lookup(hostname: String): List<InetAddress> {
        try {
            return system.lookup(hostname)
        } catch (e: UnknownHostException) {
            val found = try {
                ask(hostname, A) + ask(hostname, AAAA)
            } catch (other: IOException) {
                emptyList()
            }
            if (found.isEmpty()) throw e
            return found
        }
    }

    /** The addresses of [hostname] of one record type (1 = A, 28 = AAAA) from the JSON API. */
    private fun ask(hostname: String, type: Int): List<InetAddress> {
        val url = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("name", hostname)
            .addQueryParameter("type", if (type == A) "A" else "AAAA")
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        doh.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val root = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull() ?: return emptyList()
            if (root.optInt("Status", -1) != 0) return emptyList()
            val answers = root.optJSONArray("Answer") ?: return emptyList()
            return (0 until answers.length()).mapNotNull { i ->
                val answer = answers.optJSONObject(i) ?: return@mapNotNull null
                if (answer.optInt("type") != type) return@mapNotNull null
                val ip = answer.optString("data")
                // Only an address literal: never a name to look up again.
                val literal = if (type == A) IPV4.matches(ip) else ip.contains(':') && IPV6.matches(ip)
                if (!literal) return@mapNotNull null
                runCatching { InetAddress.getByAddress(hostname, InetAddress.getByName(ip).address) }.getOrNull()
            }
        }
    }

    companion object {
        const val ENDPOINT = "https://cloudflare-dns.com/dns-query"
        private const val A = 1
        private const val AAAA = 28
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        private val IPV6 = Regex("""[0-9a-fA-F:.]+""")
    }
}
