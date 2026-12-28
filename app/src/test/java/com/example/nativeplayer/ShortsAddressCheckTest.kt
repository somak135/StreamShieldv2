package com.example.nativeplayer

import com.example.download.Container
import com.example.download.VideoCandidate
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smoke test of 28 Dec 2026 (item 2): a Short opened as /watch?v= with an empty library played
 * natively (NewPipe's isShortFormContent is false for a lookup by id). YouTube's `/shorts/<id>`
 * answers 200 for a Short and 303 to `/watch?v=<id>` for another video (measured with curl from
 * the PC: 0SV9XFtqNAo 200, IHZwWFHWa-w 303).
 */
class ShortsAddressCheckTest {

    private fun video(height: Int, width: Int) = VideoCandidate("https://x/$height", height, 30, "vp9", 1, Container.WEBM, true, width = width)

    @Test
    fun onlyUprightVideosOfUpToThreeMinutesAreAsked() {
        val upright = listOf(video(1280, 720), video(1920, 1080))
        val square = listOf(video(720, 720))
        val landscape = listOf(video(1080, 1920), video(720, 1280))
        assertTrue(ShortsAddressRule.worthAsking(upright, 59))
        assertTrue(ShortsAddressRule.worthAsking(upright, 180))
        assertTrue(ShortsAddressRule.worthAsking(square, 120))
        assertFalse("longer than a Short", ShortsAddressRule.worthAsking(upright, 200))
        assertFalse("landscape", ShortsAddressRule.worthAsking(landscape, 30))
        assertTrue("shape not known", ShortsAddressRule.worthAsking(listOf(video(720, 0)), 30))
    }

    @Test
    fun theAnswersMeanWhatYouTubeSays() {
        assertEquals(true, ShortsAddressRule.answer(200, null, "0SV9XFtqNAo"))
        assertEquals(false, ShortsAddressRule.answer(303, "https://www.youtube.com/watch?v=IHZwWFHWa-w", "IHZwWFHWa-w"))
        assertEquals(false, ShortsAddressRule.answer(302, "/watch?v=IHZwWFHWa-w", "IHZwWFHWa-w"))
        assertNull("a consent page", ShortsAddressRule.answer(302, "https://consent.youtube.com/m?continue=x", "IHZwWFHWa-w"))
        assertNull("another video", ShortsAddressRule.answer(303, "https://www.youtube.com/watch?v=aircAruvnKk", "IHZwWFHWa-w"))
        assertNull(ShortsAddressRule.answer(500, null, "IHZwWFHWa-w"))
    }

    @Test
    fun noClearAnswerLeavesAnUprightShortVideoToThePage() {
        val upright = listOf(video(1280, 720))
        assertTrue(ShortsAddressRule.isShort(false, upright, 40) { null })
        assertTrue(ShortsAddressRule.isShort(false, upright, 40) { true })
        assertFalse(ShortsAddressRule.isShort(false, upright, 40) { false })
        assertTrue("NewPipe said so", ShortsAddressRule.isShort(true, upright, 400) { error("not asked") })
        assertFalse("landscape: never asked", ShortsAddressRule.isShort(false, listOf(video(720, 1280)), 40) { error("not asked") })
    }

    @Test
    fun oneHeadWithoutCookiesAndTheAnswerKept() {
        val requests = ArrayList<Request>()
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor { chain ->
                val r = chain.request()
                synchronized(requests) { requests += r }
                val short = r.url.encodedPath == "/shorts/0SV9XFtqNAo"
                Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
                    .code(if (short) 200 else 303).message("x")
                    .apply { if (!short) header("Location", "https://www.youtube.com/watch?v=${r.url.pathSegments.last()}") }
                    .body(ByteArray(0).toResponseBody(null)).build()
            }.build()
        val check = ShortsAddressCheck(client)
        assertNull(check.cached("0SV9XFtqNAo"))
        assertEquals(true, check.ask("0SV9XFtqNAo"))
        assertEquals(false, check.ask("IHZwWFHWa-w"))
        assertEquals(true, check.ask("0SV9XFtqNAo"))
        assertEquals("kept: asked once each", 2, requests.size)
        assertEquals(true, check.cached("0SV9XFtqNAo"))
        assertTrue(requests.all { it.method == "HEAD" && it.header("Cookie") == null })
        assertEquals("https://www.youtube.com/shorts/0SV9XFtqNAo", requests[0].url.toString())
    }

    @Test
    fun theAppsClientNeitherFollowsRedirectsNorKeepsCookies() {
        val c = ShortsAddressCheck.defaultClient
        assertFalse(c.followRedirects)
        assertFalse(c.followSslRedirects)
        assertEquals(okhttp3.CookieJar.NO_COOKIES, c.cookieJar)
        assertEquals(ShortsAddressCheck.TIMEOUT_MS.toInt(), c.callTimeoutMillis)
    }

    @Test
    fun noAnswerIsNotKept() {
        var fail = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (fail) throw java.io.IOException("offline")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(ByteArray(0).toResponseBody(null)).build()
        }.build()
        val check = ShortsAddressCheck(client)
        assertNull(check.ask("0SV9XFtqNAo"))
        assertNull(check.cached("0SV9XFtqNAo"))
        fail = false
        assertEquals(true, check.ask("0SV9XFtqNAo"))
    }
}
