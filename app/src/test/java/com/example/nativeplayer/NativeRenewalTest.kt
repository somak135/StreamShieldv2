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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    /** A latch that never opens fails the test with a thread dump instead of hanging the run (review tests-4). */
    @get:Rule val hangGuard = com.example.testing.HangGuard(limitMs = 60_000)

    private val clen = 4_000_000L
    private val dur = 250.0
    /** Bytes inside the trial minute of the stand-in streams. */
    private val trialBytes = (clen * 60 / dur).toLong()

    private fun address(itag: Int, name: String) =
        "https://rr1---sn-test.googlevideo.com/videoplayback?itag=$itag&c=WEB&clen=$clen&dur=$dur&src=$name"

    private val content = ByteArray(clen.toInt()) { (it % 251).toByte() }

    /** Requests seen: "<src> <first>-<last> -> <code>". */
    private val seen = Collections.synchronizedList(ArrayList<String>())

    /** Addresses refused whatever the range (another network than the address was made for). */
    private val refusedNow = Collections.synchronizedSet(HashSet<String>())

    /** Refused answers whose body was closed so far (the wait for a renewal must not hold one open). */
    private val refusedOpen = AtomicInteger()

    /** A media server: addresses with src=limited* are served only inside the trial minute. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val src = request.url.queryParameter("src").orEmpty()
        val (first, last) = request.header("Range")!!.removePrefix("bytes=").split('-').map { it.toLong() }
        val limited = src.startsWith("limited")
        val code = if ((limited && last >= trialBytes) || src in refusedNow) 403 else 206
        seen += "$src $first-$last -> $code"
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 206) "Partial Content" else "Forbidden")
        if (code == 206) {
            val end = minOf(last, clen - 1)
            builder.header("Content-Range", "bytes $first-$end/$clen")
                .body(content.copyOfRange(first.toInt(), end.toInt() + 1).toResponseBody("audio/webm".toMediaType()))
        } else {
            refusedOpen.incrementAndGet()
            builder.body(object : okhttp3.ResponseBody() {
                private val inner = ByteArray(0).toResponseBody(null)
                override fun contentType() = inner.contentType()
                override fun contentLength() = inner.contentLength()
                override fun source() = inner.source()
                override fun close() {
                    refusedOpen.decrementAndGet()
                    inner.close()
                }
            })
        }
        builder.build()
    }.build()

    /** Waits until the stand-in server has seen [n] requests. */
    private fun awaitSeen(n: Int) {
        val until = System.currentTimeMillis() + 5_000
        while (seen.size < n) {
            assertTrue("${seen.size} of $n requests", System.currentTimeMillis() < until)
            Thread.sleep(5)
        }
    }

    /** Waits until [t] waits (for a renewal another thread started). */
    private fun awaitWaiting(t: Thread) {
        val until = System.currentTimeMillis() + 5_000
        while (t.state != Thread.State.TIMED_WAITING && t.state != Thread.State.WAITING) {
            assertTrue("${t.name} never waited: ${t.state}", System.currentTimeMillis() < until)
            Thread.sleep(5)
        }
    }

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
            release.await(10, TimeUnit.SECONDS)
            listOf(address(248, "fresh"), address(251, "fresh"))
        })
        var forAudio: String? = null
        var forVideo: String? = null
        try {
            val t = thread { forAudio = book.renewAfterRefusal(audio) }
            assertTrue("the renewal started", inside.await(5, TimeUnit.SECONDS))
            val t2 = thread { forVideo = book.renewAfterRefusal(video) }
            // The second stream really waits for the running renewal (not "renewed already" later).
            awaitWaiting(t2)
            release.countDown()
            t.join(5_000)
            t2.join(5_000)
        } finally {
            release.countDown()
        }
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
        assertEquals(NativeStreamAddresses.Ahead.SERVED, book.checkAhead(client, audio, gapMs = 0L))
        assertEquals(2, n.get())
        assertEquals(address(251, "fresh"), book.current(audio))
        assertEquals(listOf("limited", "limitedagain", "fresh"), seen.map { it.substringBefore(' ') })
        // Served in full: nothing renewed.
        seen.clear()
        val good = NativeStreamAddresses("abcdefghijk", listOf(address(251, "fresh")), extract = { fail(); emptyList() })
        assertEquals(NativeStreamAddresses.Ahead.SERVED, good.checkAhead(client, address(251, "fresh"), gapMs = 0L))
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
            release.await(10, TimeUnit.SECONDS)
            listOf(address(251, "fresh"))
        })
        // Media3 cancels a load (a seek, a stop) by interrupting its thread.
        var got: String? = "unset"
        try {
            val loader = thread { got = book.renewAfterRefusal(audio) }
            assertTrue("the renewal started", inside.await(5, TimeUnit.SECONDS))
            loader.interrupt()
            loader.join(5_000)
            assertNull(got)
        } finally {
            release.countDown()
        }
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
        assertEquals(NativeStreamAddresses.Ahead.SERVED, book.checkAhead(client, audio, gapMs = 300L))
        val ms = (System.nanoTime() - t0) / 1_000_000
        // Two renewals limited again: two pauses before the third (more than the player may wait for).
        assertTrue("$ms ms", ms >= 600L)
        assertEquals(3, n.get())
        assertEquals(address(251, "fresh"), book.current(audio))
    }

    /**
     * Review data-2: the budget was never given back, so the third move to another network in one
     * video (each refuses the address it was made for) fell back to the page. An address served
     * past the first minute is not limited: the budget starts again.
     */
    @Test
    fun theBudgetStartsAgainOnceServedPastTheMinute() {
        val audio = address(251, "net0")
        val n = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { listOf(address(251, "net${n.incrementAndGet()}")) })
        repeat(NativeStreamAddresses.MAX_RENEWALS + 1) { i ->
            // The network changed: the address in use is refused from now on.
            refusedNow += "net$i"
            val bytes = readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
            assertArrayEquals("move $i", content.copyOfRange(3_000_000, clen.toInt()), bytes)
        }
        assertEquals(NativeStreamAddresses.MAX_RENEWALS + 1, n.get())
        // Served only inside the first minute does not count: the budget stays spent.
        val limited = NativeStreamAddresses("abcdefghijk", listOf(address(251, "a0")), extract = { listOf(address(251, "a${n.incrementAndGet()}")) })
        repeat(NativeStreamAddresses.PLAYER_RENEWALS) { assertTrue(limited.renewAfterRefusal(limited.current(audio)) != null) }
        limited.served(limited.current(audio), trialBytes / 2)
        assertNull(limited.renewAfterRefusal(limited.current(audio)))
        limited.served(limited.current(audio), clen - 1)
        assertTrue(limited.renewAfterRefusal(limited.current(audio)) != null)
    }

    /**
     * Review data-2: a renewal whose extraction got no answer (the network switching) counted
     * against the budget, and the read ended as "HTTP 403", which hands the video to the page.
     * Now it is a network error (the player waits for the network) and is not counted.
     */
    @Test
    fun aRenewalWithoutAnAnswerIsANetworkErrorAndNotCounted() {
        val audio = address(251, "limited")
        val offline = java.util.concurrent.atomic.AtomicBoolean(true)
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            if (offline.get()) throw IOException("no network")
            listOf(address(251, "fresh"))
        })
        repeat(NativeStreamAddresses.MAX_RENEWALS + 1) {
            try {
                readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
                fail("read without a network")
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                fail("ended as HTTP ${e.responseCode}, not as a network error")
            } catch (e: HttpDataSource.HttpDataSourceException) {
                assertEquals(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, e.reason)
            }
        }
        // No other user agent was tried meanwhile: one refused request per read.
        assertEquals(NativeStreamAddresses.MAX_RENEWALS + 1, seen.size)
        offline.set(false)
        assertEquals(address(251, "fresh"), book.renewAfterRefusal(audio))
    }

    /**
     * Verifier of the round 2 fixes, P4 (data-2 partly): an extraction failing offline with an
     * error that is not an IOException, and a renewal slower than the wait, end as network errors
     * (not "HTTP 403" after the other user agent), and the failure offline is not counted.
     */
    @Test
    fun aSlowOrOfflineRenewalIsANetworkError() {
        val audio = address(251, "limited")
        val offline = java.util.concurrent.atomic.AtomicBoolean(true)
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            if (offline.get()) throw IllegalStateException("wrapped network failure")
            listOf(address(251, "fresh"))
        }, online = { !offline.get() })
        repeat(NativeStreamAddresses.MAX_RENEWALS + 1) {
            assertTrue(book.renew(audio) is NativeStreamAddresses.Renewed.NoNetwork)
        }
        offline.set(false)
        assertEquals("not counted", address(251, "fresh"), book.renewAfterRefusal(audio))
        // Slower than the wait: the read ends as a network error, one refused request (no other agent).
        val gate = CountDownLatch(1)
        val slow = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            gate.await(20, TimeUnit.SECONDS)
            listOf(address(251, "fresh"))
        }, renewWaitMs = 200L)
        seen.clear()
        try {
            readAll(ChunkedStreamDataSource(client, slow), audio, from = 3_000_000L)
            fail("read while the renewal runs")
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            fail("ended as HTTP ${e.responseCode}, not as a network error")
        } catch (e: HttpDataSource.HttpDataSourceException) {
            assertEquals(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, e.reason)
        } finally {
            gate.countDown()
        }
        assertEquals(1, seen.size)
    }

    private class ReCaptchaException : Exception("confirm you're not a bot")

    /**
     * Review data-3: a renewal stopped by YouTube's bot check was "no same stream": the video fell
     * back as "HTTP 403" (no pause of native extractions), and more extractions followed. Now the
     * book stops renewing, says so, and no other request is made.
     */
    @Test
    fun theBotCheckEndsTheRenewals() {
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            extractions.incrementAndGet()
            throw ReCaptchaException()
        })
        assertEquals(NativeStreamAddresses.Ahead.BOT_CHECK, book.checkAhead(client, audio, gapMs = 0L))
        assertTrue(book.botCheck)
        try {
            readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
            fail("read past a refused address")
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            assertEquals(403, e.responseCode)
        }
        assertEquals("no extraction after the bot check", 1, extractions.get())
        assertEquals(NativeStreamAddresses.Renewed.BotCheck, book.renew(audio))
        // The check, then the player's refused request, and no other user agent.
        assertEquals(seen.toString(), 2, seen.size)
    }

    /**
     * Review data-5: the check ahead renewed at once, also for an open left after a few seconds.
     * It checks at once (1 KB) but renews only once allowed (the video played a while), and an
     * open that ends meanwhile renews nothing.
     */
    @Test
    fun theCheckAheadRenewsOnlyOnceAllowed() {
        val audio = address(251, "limited")
        val extractions = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            extractions.incrementAndGet()
            listOf(address(251, "fresh"))
        }, waitToRenewAhead = true)
        var ahead: NativeStreamAddresses.Ahead? = null
        val t = thread { ahead = book.checkAhead(client, audio, gapMs = 0L) }
        awaitSeen(1)
        awaitWaiting(t)
        assertEquals("checked", 1, seen.size)
        assertEquals("not renewed yet", 0, extractions.get())
        book.allowRenewalsAhead()
        t.join(5_000)
        assertEquals(NativeStreamAddresses.Ahead.SERVED, ahead)
        assertEquals(1, extractions.get())
        // Left before it played a while: nothing renewed.
        val left = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { extractions.incrementAndGet(); emptyList() }, waitToRenewAhead = true)
        val t2 = thread { ahead = left.checkAhead(client, audio, gapMs = 0L) }
        awaitSeen(3)
        awaitWaiting(t2)
        left.close()
        t2.join(5_000)
        assertEquals(NativeStreamAddresses.Ahead.UNKNOWN, ahead)
        assertEquals(1, extractions.get())
    }

    /**
     * Verifier P1: the player's own refusal lets the check ahead renew too (the video is at the
     * limited part; an open past the minute never plays a second to allow it otherwise).
     */
    @Test
    fun aRefusalOfThePlayersRequestLetsTheCheckAheadRenew() {
        val audio = address(251, "limited")
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { emptyList() }, waitToRenewAhead = true)
        assertTrue(!book.renewalsAheadAllowed)
        book.renew(audio)
        assertTrue("allowed after the player's refusal", book.renewalsAheadAllowed)
        // The check ahead's own refusal does not.
        val other = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { emptyList() }, waitToRenewAhead = true)
        other.renew(audio, forPlayer = false)
        assertTrue(!other.renewalsAheadAllowed)
    }

    /** Review data-4: the check ahead says when the addresses stay limited (the player hands the video over then). */
    @Test
    fun theCheckAheadSaysWhenTheAddressesStayLimited() {
        val audio = address(251, "limited")
        val n = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { listOf(address(251, "limited${n.incrementAndGet()}")) })
        assertEquals(NativeStreamAddresses.Ahead.LIMITED, book.checkAhead(client, audio, gapMs = 0L))
        assertEquals(NativeStreamAddresses.MAX_RENEWALS, n.get())
        // A fresh extraction without the same file: limited too.
        val other = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            listOf("https://rr1---sn-test.googlevideo.com/videoplayback?itag=251&c=WEB&clen=3999999&dur=$dur&src=fresh")
        })
        assertEquals(NativeStreamAddresses.Ahead.LIMITED, other.checkAhead(client, audio, gapMs = 0L))
    }

    /**
     * Review data-7: the stall watchdog's wait restarted on the check ahead's renewals too, which do
     * nothing for a stream the player waits on. Only renewals a player request waited for count.
     */
    @Test
    fun onlyRenewalsThePlayerWaitedForCountForTheWatchdog() {
        val audio = address(251, "limited")
        val n = AtomicInteger()
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            listOf(address(251, if (n.incrementAndGet() == 1) "limitedagain" else "fresh"))
        })
        assertEquals(NativeStreamAddresses.Ahead.SERVED, book.checkAhead(client, audio, gapMs = 0L))
        assertEquals(2, book.renewed)
        assertEquals(0, book.renewedForPlayer)
        val player = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = { listOf(address(251, "fresh")) })
        readAll(ChunkedStreamDataSource(client, player), audio, from = 3_000_000L)
        assertEquals(1, player.renewedForPlayer)
    }

    /** Review data-6: the refused answer is closed before the wait for the renewal (its connection back in the pool). */
    @Test
    fun theRefusedAnswerIsClosedBeforeTheWait() {
        val audio = address(251, "limited")
        var openDuringRenewal = -1
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            openDuringRenewal = refusedOpen.get()
            listOf(address(251, "fresh"))
        })
        readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
        assertEquals(0, openDuringRenewal)
    }

    /** Review data-6: a load cancelled while it waits for a renewal asks nothing more (no other user agent). */
    @Test
    fun aCancelledWaitAsksNothingMore() {
        val audio = address(251, "limited")
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val book = NativeStreamAddresses("abcdefghijk", listOf(audio), extract = {
            inside.countDown()
            release.await(10, TimeUnit.SECONDS)
            listOf(address(251, "fresh"))
        })
        var error: Throwable? = null
        try {
            val loader = thread {
                try {
                    readAll(ChunkedStreamDataSource(client, book), audio, from = 3_000_000L)
                } catch (e: Throwable) {
                    error = e
                }
            }
            assertTrue(inside.await(5, TimeUnit.SECONDS))
            loader.interrupt()
            loader.join(5_000)
        } finally {
            release.countDown()
        }
        assertTrue("$error", error is java.io.InterruptedIOException)
        assertEquals(seen.toString(), 1, seen.size)
    }

    /** Review tests-3: the player's media sources read from the open's book and do not retry a refused address. */
    @Test
    fun thePlayersSourcesUseTheBookAndThePolicy() {
        val book = NativeStreamAddresses("abcdefghijk", listOf(address(251, "x")), extract = { emptyList() })
        val factory = NativeVideoPlayer.sourceFactory(client, book)
        val policy = factory.javaClass.getDeclaredField("loadErrorHandlingPolicy").apply { isAccessible = true }.get(factory)
        assertTrue("$policy", policy is NativeLoadErrorPolicy)
    }
}
