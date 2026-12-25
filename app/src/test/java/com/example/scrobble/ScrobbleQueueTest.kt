package com.example.scrobble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * The listens waiting for ListenBrainz: kept in order, written in batches, capped, cleared with
 * the history; and what the sender does with each of ListenBrainz's answers (a fake client).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScrobbleQueueTest {

    private val dir: File = Files.createTempDirectory("lbq").toFile()
    private val file = File(dir, "queue.jsonl")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var addedRuns = 0

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun queue(delayMs: Long = 60_000L) = ScrobbleQueue(file, scope, delayMs) { addedRuns++ }

    private fun listen(i: Int) = Listen(1_766_600_000L + i, "Artist $i", "Song $i", 200, if (i % 2 == 0) "music.youtube.com" else "")

    @Test
    fun `listens wait in order, once each, and are written in one batch`() {
        val q = queue()
        q.add(listen(1))
        q.add(listen(2))
        q.add(listen(1))   // the same play again: kept once
        assertEquals(listOf(listen(1), listen(2)), q.peek(50))
        assertEquals(2, q.size.value)
        // Not written per listen: nothing on disk until the delayed write (or saveNow).
        assertFalse(file.exists())
        q.saveNow()
        assertTrue(file.exists())
        assertEquals(2, file.readLines().size)
        assertEquals(1, addedRuns)   // the sender is started once, after the write
        // Read back by a new process.
        val again = queue()
        assertEquals(listOf(listen(1), listen(2)), again.peek(50))
        assertEquals(2, again.count())
    }

    @Test
    fun `the write comes a moment after the last change`() {
        val q = queue(delayMs = 50L)
        q.add(listen(1))
        // The sender is started after the write.
        var waits = 0
        while (addedRuns == 0 && waits++ < 300) Thread.sleep(10)
        assertTrue(file.exists())
        assertEquals(1, addedRuns)
        // Taking listens out does not start the sender again.
        q.remove(listOf(listen(1)))
        q.saveNow()
        assertFalse(file.exists())
        assertEquals(1, addedRuns)
    }

    @Test
    fun `at most 5000 wait, the oldest go first`() {
        val q = queue()
        repeat(ScrobbleQueue.MAX + 3) { q.add(listen(it)) }
        assertEquals(ScrobbleQueue.MAX, q.count())
        assertEquals(listen(3), q.peek(1).single())
        q.saveNow()
        assertEquals(ScrobbleQueue.MAX, queue().count())
    }

    @Test
    fun `clearing the history clears what waits`() {
        val q = queue()
        (1..4).forEach { q.add(listen(it)) }
        q.saveNow()
        q.clearBefore((1_766_600_003L) * 1000)
        assertEquals(listOf(listen(3), listen(4)), q.peek(50))
        q.clear()
        assertEquals(0, q.count())
        assertEquals(0, q.size.value)
        assertFalse(file.exists())
        assertEquals(0, queue().count())
    }

    @Test
    fun `a broken line is skipped`() {
        file.writeText(ScrobbleQueue.toLine(listen(1)) + "\nnot json\n{\"at\":5}\n" + ScrobbleQueue.toLine(listen(2)) + "\n")
        assertEquals(listOf(listen(1), listen(2)), queue().peek(10))
    }

    // ---- the sender, with a fake ListenBrainz ----

    private class FakeListenBrainz(val answers: MutableList<ListenBrainzClient.Submit>) {
        val calls = mutableListOf<Pair<ListenType, List<Listen>>>()
        fun submit(type: ListenType, listens: List<Listen>): ListenBrainzClient.Submit {
            calls += type to listens
            return if (answers.isEmpty()) ListenBrainzClient.Submit.Sent() else answers.removeAt(0)
        }
    }

    private fun send(q: ScrobbleQueue, fake: FakeListenBrainz, sleeps: MutableList<Long>): ListenBrainzSender.Outcome = runBlocking {
        ListenBrainzSender(q, fake::submit) { sleeps += it }.sendAll()
    }

    @Test
    fun `batches of at most 50, at least 1100 ms apart`() {
        val q = queue()
        (1..120).forEach { q.add(listen(it)) }
        val fake = FakeListenBrainz(mutableListOf())
        val sleeps = mutableListOf<Long>()
        assertEquals(ListenBrainzSender.Outcome.DONE, send(q, fake, sleeps))
        assertEquals(listOf(50, 50, 20), fake.calls.map { it.second.size })
        assertTrue(fake.calls.all { it.first == ListenType.IMPORT })
        assertEquals(listOf(1_100L, 1_100L), sleeps)
        assertEquals(0, q.count())
        // One waiting listen goes as "single".
        q.add(listen(500))
        val one = FakeListenBrainz(mutableListOf())
        send(q, one, mutableListOf())
        assertEquals(ListenType.SINGLE, one.calls.single().first)
    }

    @Test
    fun `ListenBrainz's rate limit is waited for`() {
        val q = queue()
        (1..60).forEach { q.add(listen(it)) }
        val fake = FakeListenBrainz(mutableListOf(ListenBrainzClient.Submit.Sent(waitMs = 7_000L)))
        val sleeps = mutableListOf<Long>()
        send(q, fake, sleeps)
        assertEquals(listOf(7_000L), sleeps)
    }

    @Test
    fun `400 drops only the refused listen`() {
        val q = queue()
        (1..3).forEach { q.add(listen(it)) }
        val fake = FakeListenBrainz(
            mutableListOf(
                ListenBrainzClient.Submit.Rejected,   // the batch of 3
                ListenBrainzClient.Submit.Sent(),     // 1 alone
                ListenBrainzClient.Submit.Rejected,   // 2 alone: dropped
                ListenBrainzClient.Submit.Sent()      // 3 alone
            )
        )
        val sleeps = mutableListOf<Long>()
        assertEquals(ListenBrainzSender.Outcome.DONE, send(q, fake, sleeps))
        assertEquals(listOf(3, 1, 1, 1), fake.calls.map { it.second.size })
        assertEquals(listOf(listen(2)), fake.calls[2].second)
        assertEquals(0, q.count())
        assertEquals(3, sleeps.size)
        assertTrue(sleeps.all { it >= 1_100L })
    }

    @Test
    fun `turned off during a run, nothing more goes out`() {
        val q = queue()
        (1..120).forEach { q.add(listen(it)) }
        val fake = FakeListenBrainz(mutableListOf())
        var allowed = true
        val outcome = runBlocking {
            // Turned off while the first batch was on its way.
            ListenBrainzSender(q, { type, listens -> fake.submit(type, listens).also { allowed = false } }, stillAllowed = { allowed }, sleep = { }).sendAll()
        }
        assertEquals(ListenBrainzSender.Outcome.STOPPED, outcome)
        assertEquals(1, fake.calls.size)
        // The first 50 went; the rest stays for when it is on again.
        assertEquals(70, q.count())
        assertEquals(listen(51), q.peek(1).single())
        // Not allowed from the start (signed out, another token): no call at all.
        val none = FakeListenBrainz(mutableListOf())
        assertEquals(ListenBrainzSender.Outcome.STOPPED, runBlocking { ListenBrainzSender(q, none::submit, stillAllowed = { false }, sleep = { }).sendAll() })
        assertTrue(none.calls.isEmpty())
        assertEquals(70, q.count())
    }

    @Test
    fun `401 stops and keeps everything`() {
        val q = queue()
        (1..3).forEach { q.add(listen(it)) }
        val fake = FakeListenBrainz(mutableListOf(ListenBrainzClient.Submit.SignedOut))
        assertEquals(ListenBrainzSender.Outcome.SIGNED_OUT, send(q, fake, mutableListOf()))
        assertEquals(1, fake.calls.size)
        assertEquals(3, q.count())
    }

    @Test
    fun `429 and server errors keep the queue for later`() {
        val q = queue()
        (1..3).forEach { q.add(listen(it)) }
        // No hint, or a long one: WorkManager's backoff (from 5 minutes).
        assertEquals(ListenBrainzSender.Outcome.RETRY, send(q, FakeListenBrainz(mutableListOf(ListenBrainzClient.Submit.Retry())), mutableListOf()))
        assertEquals(ListenBrainzSender.Outcome.RETRY, send(q, FakeListenBrainz(mutableListOf(ListenBrainzClient.Submit.Retry(120_000L))), mutableListOf()))
        assertEquals(3, q.count())
        // A short wait ListenBrainz asked for is waited here, then sending goes on.
        val sleeps = mutableListOf<Long>()
        val fake = FakeListenBrainz(mutableListOf(ListenBrainzClient.Submit.Retry(5_000L)))
        assertEquals(ListenBrainzSender.Outcome.DONE, send(q, fake, sleeps))
        assertEquals(listOf(5_000L), sleeps)
        assertEquals(0, q.count())
        // But not for ever.
        (1..3).forEach { q.add(listen(it)) }
        val busy = FakeListenBrainz(MutableList(10) { ListenBrainzClient.Submit.Retry(1_000L) })
        assertEquals(ListenBrainzSender.Outcome.RETRY, send(q, busy, mutableListOf()))
        assertEquals(ListenBrainzSender.SHORT_RETRIES + 1, busy.calls.size)
        assertEquals(3, q.count())
    }
}
