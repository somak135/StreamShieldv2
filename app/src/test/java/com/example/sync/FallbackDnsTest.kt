package com.example.sync

import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * [FallbackDns]: the phone's DNS first; Cloudflare's DNS over HTTPS only when the phone cannot
 * find the name (a new post box looked up too early), never a name in an answer, and the phone's
 * error when both fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FallbackDnsTest {
    private val asked = mutableListOf<String>()
    private var answers: Map<String, String> = emptyMap()   // "name A" → JSON
    private var offline = false

    private val doh = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        if (offline) throw IOException("offline")
        val url = chain.request().url
        val key = "${url.queryParameter("name")} ${url.queryParameter("type")}"
        asked += key
        assertEquals("application/dns-json", chain.request().header("Accept"))
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body((answers[key] ?: """{"Status":3}""").toResponseBody("application/dns-json".toMediaType())).build()
    }).build()

    private fun dns(system: Dns) = FallbackDns(system = system, doh = doh)
    private val failing = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = throw UnknownHostException("no such name: $hostname")
    }
    private val host = "streamshield-sync.ss-abc.workers.dev"

    @Test
    fun `the phone's answer is used when it has one, without asking anyone else`() {
        val mine = listOf(InetAddress.getByAddress(host, byteArrayOf(10, 0, 0, 1)))
        assertEquals(mine, dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = mine
        }).lookup(host))
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a name the phone cannot find is asked of DNS over HTTPS, A and AAAA`() {
        answers = mapOf(
            "$host A" to """{"Status":0,"Answer":[{"name":"$host","type":1,"data":"104.21.40.186"},{"name":"$host","type":5,"data":"elsewhere.example"}]}""",
            "$host AAAA" to """{"Status":0,"Answer":[{"name":"$host","type":28,"data":"2606:4700:3031::ac43:9c4b"}]}"""
        )
        val found = dns(failing).lookup(host)
        assertEquals(listOf("104.21.40.186", "2606:4700:3031:0:0:0:ac43:9c4b"), found.map { it.hostAddress })
        assertEquals(host, found.first().hostName)
        assertEquals(listOf("$host A", "$host AAAA"), asked)
    }

    @Test
    fun `no answer anywhere, or offline - the phone's own error`() {
        for (off in listOf(false, true)) {
            offline = off
            try {
                dns(failing).lookup(host)
                fail("expected UnknownHostException")
            } catch (e: UnknownHostException) {
                assertEquals("no such name: $host", e.message)
            }
        }
    }

    @Test
    fun `only address literals are taken from an answer`() {
        answers = mapOf("$host A" to """{"Status":0,"Answer":[{"type":1,"data":"not-an-ip.example"},{"type":1,"data":"1.2.3.4"}]}""")
        assertEquals(listOf("1.2.3.4"), dns(failing).lookup(host).map { it.hostAddress })
    }
}
