package com.example.nativeplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Addresses YouTube serves only for the first minute (found 27 Dec 2026): the native player's data
 * source renews them once and reads on from the fresh ones; Media3 does not retry a refused one.
 * No network: a stand-in media server behind an OkHttp interceptor.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeRenewalTest {
    private val clen = 4_000_000L
    private val dur = 250.0
    /** Bytes inside the trial minute of the stand-in streams. */
    private val trialBytes = (clen * 60 / dur).toLong()

    private fun address(itag: Int, name: String) =
        "https://rr1---sn-test.googlevideo.com/videoplayback?itag=$itag&c=WEB&clen=$clen&dur=$dur&src=$name"

    private val content = ByteArray(clen.toInt()) { (it % 251).toByte() }

    /** Requests seen: "<src> <first>-<last> -> <code>". */
    private val seen = Collections.synchronizedList(ArrayList<String>())

    /** A media server: addresses with src=limited* are served only inside the trial minute. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val src = request.url.queryParameter("src").orEmpty()
        val (first, last) = request.header("Range")!!.removePrefix("bytes=").split('-').map { it.toLong() }
        val limited = src.startsWith("limited")
        val code = if (limited && last >= trialBytes) 403 else 206
        seen += "$src $first-$last -> $code"
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 206) "Partial Content" else "Forbidden")
        if (code == 206) {
            val end = minOf(last, clen - 1)
            builder.header("Content-Range", "bytes $first-$end/$clen")
                .body(content.copyOfRange(first.toInt(), end.toInt() + 1).toResponseBody("audio/webm".toMediaType()))
        } else {
            builder.body(ByteArray(0).toResponseBody(null))
        }
        builder.build()
    }.build()

    private fun readAll(source: ChunkedStreamDataSource, url: String, from: Long = 0L): ByteArray {
        val out = ByteArrayOutputStream()
        source.open(DataSpec.Builder().setUri(Uri.parse(url)).setPosition(from).build())
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    @Test
    fun aStreamLimitedToTheFirstMinuteIsRenewedAndReadToTheEnd() {
        val video = address(248, "limited")
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(video, audio), extract = {
            extractions.incrementAndGet()
            listOf(address(248, "fresh"), address(251, "fresh"))
        })
        val bytes = readAll(ChunkedStreamDataSource(client, book), audio)
        assertArrayEquals(content, bytes)
        assertEquals(1, extractions.get())
        // The first requests stayed inside the minute (about 30 s each), the refused one was asked
        // again from the fresh address at the same place, and the rest came from there.
        assertTrue(seen.toString(), seen[0].startsWith("limited 0-") && seen[0].endsWith("206"))
        val refused = seen.indexOfFirst { it.endsWith("403") }
        assertTrue(seen.toString(), refused > 0)
        assertEquals(seen[refused].replace("limited", "fresh").replace("403", "206"), seen[refused + 1])
        assertTrue(seen.drop(refused + 1).all { it.startsWith("fresh") && it.endsWith("206") })
        // The picture's address was renewed with it (one extraction for both).
        assertEquals(address(248, "fresh"), book.current(video))
        assertEquals(1, book.renewed)
    }

    @Test
    fun aSeekPastTheMinuteOpensFromTheRenewedAddress() {
        val audio = address(251, "limited")
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { listOf(address(251, "fresh")) })
        val bytes = readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
        assertArrayEquals(content.copyOfRange(3_000_000, clen.toInt()), bytes)
        assertEquals(listOf("limited", "fresh"), seen.take(2).map { it.substringBefore(' ') })
        // A later open (Media3 opens again after a seek) reads the fresh address at once.
        seen.clear()
        readAll(ChunkedStreamDataSource(client, book), audio, from = 2_000_000L)
        assertTrue(seen.toString(), seen.all { it.startsWith("fresh") })
    }

    @Test
    fun withoutRenewalsLeftARefusalEndsAtOnceForTheFallback() {
        val audio = address(251, "limited")
        // The fresh extractions are limited too: after the renewals the player may wait for, the 403 stands.
        val n = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { listOf(address(251, "limited${n.incrementAndGet()}")) })
        try {
            readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
            fail("read past a refused address")
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            assertEquals(403, e.responseCode)
        }
        assertEquals(NativeStreamAddresses.PLAYER_RENEWALS, n.get())
        // Each fresh address asked once, then the other user agent once on the last one.
        assertEquals(NativeStreamAddresses.PLAYER_RENEWALS + 2, seen.size)
        // Media3 does not try the refused address again: the page's player takes over now.
        val info = LoadErrorHandlingPolicy.LoadErrorInfo(
            LoadEventInfo(1L, DataSpec(Uri.parse(audio)), 0L), MediaLoadData(C.DATA_TYPE_MEDIA),
            HttpDataSource.InvalidResponseCodeException(403, "Forbidden", null, emptyMap(), DataSpec(Uri.parse(audio)), ByteArray(0)), 1
        )
        assertEquals(C.TIME_UNSET, NativeLoadErrorPolicy().getRetryDelayMsFor(info))
        val network = LoadErrorHandlingPolicy.LoadErrorInfo(
            LoadEventInfo(1L, DataSpec(Uri.parse(audio)), 0L), MediaLoadData(C.DATA_TYPE_MEDIA), IOException("reset"), 1
        )
        assertNotEquals(C.TIME_UNSET, NativeLoadErrorPolicy().getRetryDelayMsFor(network))
    }

    @Test
    fun aFreshExtractionWithoutTheSameFileRenewsNothing() {
        val audio = address(251, "limited")
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            listOf("https://rr1---sn-test.googlevideo.com/videoplayback?itag=251&c=WEB&clen=3999999&dur=$dur&src=fresh")
        })
        assertNull(book.renewAfterRefusal(audio))
        assertEquals(audio, book.current(audio))
        assertEquals(0, book.renewed)
    }

    @Test
    fun twoStreamsRefusedTogetherWaitForOneExtraction() {
        val video = address(248, "limited")
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val book = NativeStreamAddresses("abcdefghijk", listOf(video, audio), extract = {
            extractions.incrementAndGet()
            inside.countDown()
            release.await()
            listOf(address(248, "fresh"), address(251, "fresh"))
        })
        var forAudio: String? = null
        val t = thread { forAudio = book.renewAfterRefusal(audio) }
        inside.await()
        var forVideo: String? = null
        val t2 = thread { forVideo = book.renewAfterRefusal(video) }
        Thread.sleep(100)
        release.countDown()
        t.join(5_000)
        t2.join(5_000)
        assertEquals(1, extractions.get())
        assertEquals(address(251, "fresh"), forAudio)
        assertEquals(address(248, "fresh"), forVideo)
        // A refusal of the old address after the renewal gets the fresh one without extracting.
        assertEquals(address(251, "fresh"), book.renewAfterRefusal(audio))
        assertEquals(1, extractions.get())
    }

    @Test
    fun aClosedOpenRenewsNothing() {
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            extractions.incrementAndGet()
            listOf(address(251, "fresh"))
        })
        book.close()
        assertNull(book.renewAfterRefusal(audio))
        assertEquals(0, extractions.get())
    }

    @Test
    fun theCheckAheadFindsALimitedExtractionAndRenewsItBeforeThePlayerGetsThere() {
        val audio = address(251, "limited")
        val n = AtomicInteger()
        // The first fresh extraction is limited as well; the second is served in full.
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            listOf(address(251, if (n.incrementAndGet() == 1) "limitedagain" else "fresh"))
        })
        assertTrue(book.checkAhead(client, audio, gapMs = 0L))
        assertEquals(2, n.get())
        assertEquals(address(251, "fresh"), book.current(audio))
        assertEquals(listOf("limited", "limitedagain", "fresh"), seen.map { it.substringBefore(' ') })
        // Served in full: nothing renewed.
        seen.clear()
        val good = NativeStreamAddresses("abcdefghijk", listOf(address(251, "fresh")), extract = { fail(); emptyList() })
        assertTrue(good.checkAhead(client, address(251, "fresh"), gapMs = 0L))
        assertEquals(1, seen.size)
    }

    @Test
    fun aCancelledLoadDoesNotCutTheRenewalShort() {
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            extractions.incrementAndGet()
            inside.countDown()
            release.await()
            listOf(address(251, "fresh"))
        })
        // Media3 cancels a load (a seek, a stop) by interrupting its thread.
        var got: String? = "unset"
        val loader = thread { got = book.renewAfterRefusal(audio) }
        inside.await()
        loader.interrupt()
        loader.join(5_000)
        assertNull(got)
        release.countDown()
        // The renewal finished anyway: the next load reads the fresh address without another one.
        assertEquals(address(251, "fresh"), book.renewAfterRefusal(audio))
        assertEquals(1, extractions.get())
    }

    @Test
    fun theCheckAheadPausesBetweenRenewals() {
        val audio = address(251, "limited")
        val n = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            listOf(address(251, if (n.incrementAndGet() < 3) "limited$n" else "fresh"))
        })
        val t0 = System.nanoTime()
        assertTrue(book.checkAhead(client, audio, gapMs = 300L))
        val ms = (System.nanoTime() - t0) / 1_000_000
        // Two renewals limited again: two pauses before the third (more than the player may wait for).
        assertTrue("$ms ms", ms >= 600L)
        assertEquals(3, n.get())
        assertEquals(address(251, "fresh"), book.current(audio))
    }
}
