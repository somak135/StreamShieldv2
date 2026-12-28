package com.example.offline

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.download.AudioCandidate
import com.example.download.Container
import com.example.download.DownloadPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The up-next cache's worker ([UpNextCache]) with a source of its own instead of NewPipe and
 * YouTube ([UpNextCache.SongSource]): a fetch stopped and a new one started at once on the same
 * song, a move from Wi-Fi to mobile data (3 ahead instead of 4), and songs that can never be saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpNextCacheTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val ids = listOf("upSong00001", "upSong00002", "upSong00003", "upSong00004", "upSong00005")

    private fun song(i: Int, durationSec: Int = 200) = QueueSong(ids[i], "Song $i", "Artist", "UCartist", durationSec)

    private val plan = DownloadPlan(
        video = null,
        audio = AudioCandidate("https://example.invalid/videoplayback?itag=251", 160_000, "opus", Container.WEBM, true),
        container = Container.WEBM,
        label = ""
    )

    /**
     * Answers every lookup with [plan] (or what [lookups] says), and downloads as [downloads] says;
     * records each lookup and each download's file.
     */
    private class FakeSource(
        val lookups: (String) -> UpNextCache.SongSource.Found,
        val downloads: (call: Int, url: String, part: File, stop: () -> Boolean) -> Unit
    ) : UpNextCache.SongSource {
        val looked: MutableList<String> = Collections.synchronizedList(ArrayList())
        val parts: MutableList<File> = Collections.synchronizedList(ArrayList())

        override fun lookup(videoId: String): UpNextCache.SongSource.Found {
            looked += videoId
            return lookups(videoId)
        }

        override fun download(url: String, part: File, stop: () -> Boolean) {
            val call = synchronized(parts) { parts += part; parts.size - 1 }
            downloads(call, url, part, stop)
        }

        override fun loudness(videoId: String): SongLoudness.Reading? = null
    }

    private fun found(durationSec: Long = 200) = UpNextCache.SongSource.Found(durationSec, "YouTube title", "YouTube channel", plan)

    /** Waits for [done] (another thread does the work), at most [ms]. */
    private fun waitFor(ms: Long = 5_000, done: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            if (done()) return true
            Thread.sleep(10)
        }
        return done()
    }

    /** As RangeFetcher stops: CancellationException once [stop] is true. */
    private fun waitForStop(stop: () -> Boolean) {
        if (!waitFor { stop() }) throw IOException("never stopped")
        throw kotlinx.coroutines.CancellationException("Download stopped")
    }

    private val dir: File get() = UpNextCache.dirOf(context)

    @Before
    fun setUp() {
        UpNextCache.clearDir(context)
    }

    @After
    fun tearDown() {
        scope.cancel()
        UpNextCache.clearDir(context)
    }

    private fun UpNextCache.ask(upcoming: List<QueueSong>, ahead: Int = UpNextCache.WINDOW, download: Boolean = true) =
        update("currentSong", upcoming, emptyList(), download, ahead) { false }

    /**
     * Final check of 28 Dec 2026, 5b (a new radio saved nothing for 4 minutes, with no attempt
     * and no failure): under 1 GB free the cache stops without a trace. It now says so in its
     * stats (Diagnostics), and fetches again once there is room.
     */
    @Test
    fun lowSpaceIsShownAndPassesWithRoom() {
        val source = FakeSource({ found() }) { _, _, part, _ -> part.writeBytes(ByteArray(10)) }
        val cache = UpNextCache(context, scope, source)
        var free = UpNextCache.MIN_FREE_BYTES - 1
        cache.freeBytes = { free }
        cache.ask(listOf(song(0)))
        assertTrue("shown", waitFor { cache.stats.value.lowSpace })
        assertTrue("nothing looked up", source.looked.isEmpty())
        free = UpNextCache.MIN_FREE_BYTES * 2
        cache.ask(listOf(song(0)))
        assertTrue("saved once there is room", waitFor { cache.has(ids[0]) })
        assertFalse(cache.stats.value.lowSpace)
    }

    @Test
    fun aStoppedFetchLeavesTheNextFetchsFileAlone() {
        val oldGoesOn = CountDownLatch(1)
        val newWrote = CountDownLatch(1)
        val newGoesOn = CountDownLatch(1)
        val source = FakeSource({ found() }) { call, _, part, stop ->
            if (call == 0) {
                // The old worker, inside a read that does not see the stop (a dropped network).
                part.writeBytes(ByteArray(100) { 1 })
                oldGoesOn.await(5, TimeUnit.SECONDS)
                waitForStop(stop)
            } else {
                part.writeBytes(ByteArray(300) { 2 })
                newWrote.countDown()
                newGoesOn.await(5, TimeUnit.SECONDS)
            }
        }
        val cache = UpNextCache(context, scope, source)
        cache.ask(listOf(song(0)))
        assertTrue(waitFor { source.parts.size == 1 })
        // Offline for a moment: fetching stops; back at once: a new worker on the same song.
        cache.stopFetching()
        cache.ask(listOf(song(0)))
        assertTrue(newWrote.await(5, TimeUnit.SECONDS))
        // The old worker sees its stop now and cleans up after itself.
        oldGoesOn.countDown()
        assertTrue("old file deleted", waitFor { !source.parts[0].exists() })
        assertTrue("the new fetch's file is still there", source.parts[1].exists())
        newGoesOn.countDown()
        assertTrue(waitFor { cache.has(ids[0]) })
        assertEquals(300L, File(dir, "${ids[0]}.webm").length())
        assertEquals(0, cache.stats.value.failed)
    }

    @Test
    fun savedSongsFourAheadStayOnMobileData() {
        val cache = UpNextCache(context, scope, FakeSource({ found() }) { _, _, _, _ -> error("nothing to fetch") })
        val files = (0..3).map { i -> File(dir.apply { mkdirs() }, "${ids[i]}.webm").apply { writeBytes(ByteArray(10)) } }
        (0..3).forEach { cache.putForTests(song(it), files[it]) }
        cache.ask((0..3).map(::song), ahead = UpNextRule.MOBILE_AHEAD, download = false)
        (0..3).forEach { assertTrue(ids[it], cache.has(ids[it])) }
    }

    @Test
    fun aMoveToMobileDataKeepsTheFourthSongsBytes() {
        val startedAt = ConcurrentHashMap<Int, Long>()
        val source = FakeSource({ found() }) { call, _, part, stop ->
            startedAt[call] = if (part.exists()) part.length() else 0L
            if (call == 0) {
                part.writeBytes(ByteArray(1_000) { 4 })
                waitForStop(stop)
            } else {
                // Goes on from what the file holds, as RangeFetcher does.
                part.appendBytes(ByteArray(500) { 5 })
            }
        }
        val cache = UpNextCache(context, scope, source)
        val files = (0..2).map { i -> File(dir.apply { mkdirs() }, "${ids[i]}.webm").apply { writeBytes(ByteArray(10)) } }
        (0..2).forEach { cache.putForTests(song(it), files[it]) }
        // On Wi-Fi: the 4th song ahead is being fetched.
        cache.ask((0..3).map(::song), ahead = UpNextRule.ahead(com.example.data.NetworkKind.WIFI))
        assertTrue(waitFor { source.parts.size == 1 && source.parts[0].length() == 1_000L })
        // On mobile data: 3 ahead. The 4th song's fetch stops, its bytes are kept.
        cache.ask((0..3).map(::song), ahead = UpNextRule.ahead(com.example.data.NetworkKind.MOBILE))
        val kept = File(dir, UpNextCache.keptName(ids[3], 251))
        assertTrue("bytes kept", waitFor { kept.exists() })
        assertEquals(1_000L, kept.length())
        assertFalse(cache.has(ids[3]))
        (0..2).forEach { assertTrue(ids[it], cache.has(ids[it])) }
        assertTrue(dir.list()!!.none { it.endsWith(".part") })
        // Back on Wi-Fi: the fetch goes on from the kept bytes.
        cache.ask((0..3).map(::song))
        assertTrue(waitFor { cache.has(ids[3]) })
        assertEquals(1_000L, startedAt[1])
        assertEquals(1_500L, File(dir, "${ids[3]}.webm").length())
        assertFalse(kept.exists())
    }

    @Test
    fun keptBytesGoWhenTheSongIsNoLongerKept() {
        val source = FakeSource({ found() }) { _, _, part, stop ->
            part.writeBytes(ByteArray(1_000))
            waitForStop(stop)
        }
        val cache = UpNextCache(context, scope, source)
        val files = (0..2).map { i -> File(dir.apply { mkdirs() }, "${ids[i]}.webm").apply { writeBytes(ByteArray(10)) } }
        (0..2).forEach { cache.putForTests(song(it), files[it]) }
        cache.ask((0..3).map(::song))
        assertTrue(waitFor { source.parts.isNotEmpty() && source.parts[0].length() == 1_000L })
        cache.ask((0..3).map(::song), ahead = UpNextRule.MOBILE_AHEAD)
        val kept = File(dir, UpNextCache.keptName(ids[3], 251))
        assertTrue(waitFor { kept.exists() })
        // Another queue (a new radio): the 4th song is not among the kept ones any more.
        cache.ask(listOf(song(4)), download = false)
        assertFalse(kept.exists())
    }

    @Test
    fun songsThatCanNeverBeSavedAreNotLookedUpAgain() {
        val source = FakeSource({ id ->
            when (id) {
                ids[0] -> throw AgeRestrictedContentException("This age-restricted video cannot be watched.")
                ids[1] -> throw IOException("no connection")
                ids[2] -> found(durationSec = 45 * 60L)
                else -> found()
            }
        }) { _, _, part, _ -> part.writeBytes(ByteArray(10)) }
        val cache = UpNextCache(context, scope, source)
        // Song 3 is a 45-minute mix by the queue's own length: ruled out without a lookup.
        cache.ask(listOf(song(0), song(2), song(3, durationSec = 45 * 60), song(4)))
        assertTrue(waitFor { cache.has(ids[4]) })
        assertEquals(listOf(ids[0], ids[2], ids[4]), source.looked.toList())
        assertTrue(cache.neverSaved(ids[0]))
        assertTrue(cache.neverSaved(ids[2]))
        assertFalse(cache.neverSaved(ids[3]))
        // A network error is tried again later (after RETRY_AFTER_MS, as before).
        cache.ask(listOf(song(1)))
        assertTrue(waitFor { cache.stats.value.failed == 2 })
        assertEquals(ids[1], source.looked.last())
        assertFalse(cache.neverSaved(ids[1]))
    }

    @Test
    fun pickSkipsWhatCannotBeSavedAndRetriesFailures() {
        val now = 100_000_000L
        val window = listOf(song(0), song(1, durationSec = 21 * 60), song(2), song(3))
        fun pick(failures: Map<String, Long> = emptyMap(), never: Set<String> = emptySet(), saved: Set<String> = emptySet()) =
            UpNextCache.pick(window, now, { it in saved }, { false }, failures, never)?.videoId
        assertEquals(ids[0], pick())
        assertEquals(ids[2], pick(never = setOf(ids[0])))
        assertEquals(ids[2], pick(saved = setOf(ids[0])))
        // A failure is tried again after RETRY_AFTER_MS, a song that can never be saved is not.
        assertEquals(ids[2], pick(failures = mapOf(ids[0] to now - 60_000L)))
        assertEquals(ids[0], pick(failures = mapOf(ids[0] to now - UpNextCache.RETRY_AFTER_MS - 1)))
        assertEquals(ids[3], pick(never = setOf(ids[0], ids[2])))
        assertNull(pick(never = setOf(ids[0], ids[2], ids[3])))
        assertTrue(UpNextCache.lastsForSession(AgeRestrictedContentException("x")))
        assertFalse(UpNextCache.lastsForSession(org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException("bot")))
        assertFalse(UpNextCache.lastsForSession(IOException("x")))
    }
}
